/**
 * Sports tab game ↔ channel matching (step 2 of the Sports tab plan): which channels on
 * your sources show each game of a league besides the NFL. It works like the NFL's
 * (match/channels.ts) and returns the same ChannelMatch, from the same guides:
 *
 * 1. Listings. A program on between 30 minutes before the start and the game's usual
 *    length after it, naming both teams and the sport:
 *      +3  both teams in the title or subtitle (+2 when one is only in the description)
 *      +1  the sport in a category; +1 a sports group; +1 a UHD channel
 *      −5  pregame, postgame, highlights, replay, classic and the like
 *    The sport has to be said somewhere (title, description, category): "Panthers at
 *    Rangers" could be hockey or a Carolina–Texas game in another sport. Words of another
 *    level of the sport take it out (college for the NBA, NFL for college football).
 * 2. Event channels named for the game ("NBA 05: Magic @ Suns 7:30 PM ET"), scored as at
 *    the start: +3, +1 when the name's date or time agrees, +1 group, +1 UHD. The sport has
 *    to be in the name or the group.
 * 3. Networks, last. ESPN lists where each game is on TV ("ESPN", "TNT", "NBA TV", or a
 *    team's local channel such as "MSG"). A channel called just that ("US: ESPN HD" yes,
 *    "ESPN2" or "FOX News" no) is a match, unless its own listing at the start says
 *    something else is on. For ABC, CBS, FOX and NBC, whose games air on each city's
 *    station, only your home market's station counts (HOME_MARKET), or one named for the
 *    network alone. These come after every listing match, with low confidence.
 *
 * A match needs 3 or more, as for the NFL. Each game keeps its best 10 channels.
 */
import { airtime, onBetween } from '../epg/nfl.js';
import type { GuideChannel, GuideProgram } from '../epg/types.js';
import type { SportsLeagueId } from '../sports/leagues.js';
import type { Broadcast, SportsGame, SportsTeam } from '../sports/types.js';
import { ACCEPT_AT, fromHome, order, toMatch, type Candidate, type ChannelMatch, type SourceGuide } from './channels.js';
import { EVENT_SHAPE, eventTiming } from './events.js';
import type { HomeMarket } from './market.js';

const MINUTE = 60_000;
const BEFORE_START_MS = 30 * MINUTE;
const TOP_SCORE = 6;
const MAX_PER_GAME = 10;
/** A network match's confidence: a guess from the channel's name, below any listing's. */
const NETWORK_CONFIDENCE = 0.35;

const NOT_THE_GAME = /\b(?:pre-?game|post-?game|pre-?match|post-?match|highlights?|replay|classic|encore|recap|preview|in 60|condensed|red ?zone|whip-?around)\b/i;
const SPORTS_GROUP = /\bsports?\b/i;
const UHD = /\b(?:4K|UHD)\b/i;
const NEVER = /(?!)/;

type Sport = {
  /** Says the sport or league. Required somewhere in the listing or event channel. */
  says: RegExp;
  /** Says another level of it: not this league's game. */
  other: RegExp;
  /** How long a game usually runs, for which listings are candidates. */
  lengthMs: number;
};

const SOCCER: Sport = {
  says: /\b(?:soccer|futbol|fútbol|football|Premier League|EPL|MLS|Champions League|UEFA|UCL)\b/i,
  other: /\b(?:NFL|college|NCAA|American football)\b/i,
  lengthMs: 150 * MINUTE,
};

const SPORTS: Record<Exclude<SportsLeagueId, 'nfl'>, Sport> = {
  nba: { says: /\b(?:NBA|basketball)\b/i, other: /\b(?:college|NCAA|WNBA|G League)\b/i, lengthMs: 180 * MINUTE },
  nhl: { says: /\b(?:NHL|hockey)\b/i, other: /\b(?:college|NCAA|AHL)\b/i, lengthMs: 180 * MINUTE },
  mlb: { says: /\b(?:MLB|baseball)\b/i, other: /\b(?:college|NCAA)\b/i, lengthMs: 240 * MINUTE },
  ncaaf: { says: /\b(?:college football|NCAA|CFB|bowl|football)\b/i, other: /\b(?:NFL|basketball)\b/i, lengthMs: 270 * MINUTE },
  ncaab: { says: /\b(?:college basketball|NCAA|basketball)\b/i, other: /\b(?:NBA|WNBA|women'?s)\b/i, lengthMs: 150 * MINUTE },
  epl: SOCCER,
  mls: SOCCER,
  ucl: SOCCER,
};

/** Club names too common to settle which team a listing means on their own. */
const COMMON_NAMES = new Set(['united', 'city', 'fc', 'sc', 'cf', 'club', 'athletic', 'real', 'sporting', 'inter', 'state', 'town', 'county', 'rovers', 'wanderers']);

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

type TeamWords = { sure: RegExp; unsure: RegExp[] };

/**
 * How listings name a team: its full name ("Orlando Magic") or nickname ("Magic") is sure;
 * its place ("Orlando") or abbreviation ("ORL", capitals only) could be another team. A
 * club name like "United" alone is too common to count.
 */
function teamWords(team: SportsTeam): TeamWords {
  const sure = [team.displayName, team.name, team.location && team.name !== team.displayName ? `${team.location} ${team.name}` : '']
    .map((n) => n.trim())
    .filter((n) => n.length >= 3 && !COMMON_NAMES.has(n.toLowerCase()));
  const unsure: RegExp[] = [];
  const place = team.location?.trim();
  if (place && place.length >= 3 && !sure.some((n) => n.toLowerCase() === place.toLowerCase())) unsure.push(new RegExp(`\\b${escape(place)}\\b`, 'i'));
  const abbr = team.abbr.trim();
  if (abbr.length >= 2) unsure.push(new RegExp(`\\b${escape(abbr)}\\b`));
  return { sure: sure.length > 0 ? new RegExp(`\\b(?:${[...new Set(sure)].map(escape).join('|')})\\b`, 'i') : NEVER, unsure };
}

function named(text: string | undefined, words: TeamWords): 'sure' | 'unsure' | undefined {
  if (!text) return undefined;
  if (words.sure.test(text)) return 'sure';
  return words.unsure.some((w) => w.test(text)) ? 'unsure' : undefined;
}

function programScore(program: GuideProgram, sport: Sport, home: TeamWords, away: TeamWords): { score: number; reasons: string[] } | undefined {
  const headline = program.subTitle ? `${program.title} ${program.subTitle}` : program.title;
  const all = [headline, program.desc ?? '', ...(program.categories ?? [])].join(' ');
  if (!sport.says.test(all) || sport.other.test(headline) || (program.categories ?? []).some((c) => sport.other.test(c))) return undefined;
  const homeInTitle = named(headline, home);
  const awayInTitle = named(headline, away);
  const homeAnywhere = homeInTitle ?? named(program.desc, home);
  const awayAnywhere = awayInTitle ?? named(program.desc, away);
  if (!homeAnywhere || !awayAnywhere) return undefined;

  const reasons: string[] = [];
  let score: number;
  if (homeInTitle && awayInTitle) {
    score = 3;
    reasons.push('both teams in the title');
  } else {
    score = 2;
    reasons.push('both teams, one only in the description');
  }
  if ((program.categories ?? []).some((c) => sport.says.test(c))) {
    score += 1;
    reasons.push("the sport's category");
  }
  const notTheGame = NOT_THE_GAME.exec(headline) ?? (program.categories ?? []).map((c) => NOT_THE_GAME.exec(c)).find(Boolean);
  if (notTheGame) {
    score -= 5;
    reasons.push(`not the game itself ("${notTheGame[0]}")`);
  }
  return { score, reasons };
}

function eventScore(channel: GuideChannel, sport: Sport, start: number, home: TeamWords, away: TeamWords): { score: number; reasons: string[] } | undefined {
  if (NOT_THE_GAME.test(channel.name) || sport.other.test(channel.name)) return undefined;
  if (!sport.says.test(channel.name) && !(channel.group && sport.says.test(channel.group))) return undefined;
  if (!named(channel.name, home) || !named(channel.name, away)) return undefined;
  const timing = eventTiming(channel.name, start);
  if (!timing.agrees) return undefined;
  let score = 3;
  const reasons = ['an event channel named for the game'];
  if (timing.hasDate || timing.hasTime) {
    score += 1;
    reasons.push(`its ${timing.hasDate && timing.hasTime ? 'date and time agree' : timing.hasDate ? 'date agrees' : 'time agrees'} with the start`);
  }
  return { score, reasons };
}

/**
 * ESPN's network names, as channel names write them. A name not here stands for itself
 * ("MSG", "YES", "Sportsnet"). Streaming services aren't channels and are left out.
 */
const NETWORKS: Record<string, string[]> = {
  espn: ['espn'],
  espn2: ['espn2', 'espn 2'],
  espnu: ['espnu', 'espn u'],
  espnews: ['espnews', 'espn news'],
  abc: ['abc'],
  cbs: ['cbs'],
  fox: ['fox'],
  nbc: ['nbc'],
  nbcsn: ['nbcsn', 'nbc sports network'],
  'nbc sports network': ['nbcsn', 'nbc sports network'],
  tnt: ['tnt'],
  tbs: ['tbs'],
  trutv: ['trutv', 'tru tv'],
  fs1: ['fs1', 'fox sports 1'],
  fs2: ['fs2', 'fox sports 2'],
  cbssn: ['cbssn', 'cbs sports network', 'cbs sports net', 'cbs sports'],
  'cbs sports network': ['cbssn', 'cbs sports network', 'cbs sports net', 'cbs sports'],
  'nfl net': ['nfl network', 'nfl net', 'nfln'],
  'nfl network': ['nfl network', 'nfl net', 'nfln'],
  'nba tv': ['nba tv', 'nbatv'],
  'nhl net': ['nhl network', 'nhl net'],
  'nhl network': ['nhl network', 'nhl net'],
  'mlb net': ['mlb network', 'mlb net'],
  'mlb network': ['mlb network', 'mlb net'],
  'usa net': ['usa network', 'usa'],
  usa: ['usa network', 'usa'],
  btn: ['big ten network', 'btn', 'big ten'],
  'big ten network': ['big ten network', 'btn', 'big ten'],
  secn: ['sec network', 'secn'],
  'sec network': ['sec network', 'secn'],
  accn: ['acc network', 'accn'],
  'acc network': ['acc network', 'accn'],
  universo: ['universo', 'nbc universo'],
  telemundo: ['telemundo'],
  univision: ['univision'],
  unimas: ['unimas'],
  tudn: ['tudn'],
};
const STREAMING = /\b(?:espn\+|peacock|paramount\+|prime video|apple tv|mls season pass|league pass|max|youtube|dazn|fubo|victory\+|\w+\+)/i;
/** Broadcast networks whose games air on each city's own station. */
const OVER_THE_AIR = new Set(['abc', 'cbs', 'fox', 'nbc']);

const QUALITY_WORDS = /\b(?:4k|uhd|fhd|hd|sd|1080[pi]?|720p|60\s?fps|50\s?fps|backup|alt|east|west|feed|raw)\b/g;

/** A channel name as a network name: no country tag, quality or punctuation. "US: ESPN 4K 60FPS" → "espn". */
export function bareName(name: string): string {
  return name
    .toLowerCase()
    .replace(/^\s*(?:[[(]\s*(?:us|usa|u\.s\.|ca|uk)\s*[\])]\s*[:|\-–]?|(?:us|usa|u\.s\.|ca|uk)\s*[:|\-–])\s*/, '')
    .replace(QUALITY_WORDS, ' ')
    .replace(/[^\p{L}\p{N}+]+/gu, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

function networkAliases(broadcast: Broadcast): { aliases: string[]; overTheAir: boolean } | undefined {
  if (STREAMING.test(broadcast.name)) return undefined;
  const key = bareName(broadcast.name);
  if (!key) return undefined;
  return { aliases: NETWORKS[key] ?? [key], overTheAir: OVER_THE_AIR.has(key) };
}

type GameNetwork = { broadcast: Broadcast; aliases: string[]; /** Finds an over-the-air network in a station's name. */ station?: RegExp };

/** The networks showing a game that could be channels, worked out once per game. */
function networksOf(broadcasts: readonly Broadcast[]): GameNetwork[] {
  return broadcasts.flatMap((broadcast) => {
    const network = networkAliases(broadcast);
    if (!network) return [];
    const { aliases, overTheAir } = network;
    return [{ broadcast, aliases, ...(overTheAir ? { station: new RegExp(`\\b(?:${aliases.map(escape).join('|')})\\b`) } : {}) }];
  });
}

/** Whether a channel, by its bare name, carries one of the game's networks, and which. */
function networkOf(channel: GuideChannel, bare: string, networks: readonly GameNetwork[], market: HomeMarket | undefined): Broadcast | undefined {
  if (!bare) return undefined;
  for (const { broadcast, aliases, station } of networks) {
    if (aliases.includes(bare)) return broadcast;
    // A city's station: "FOX 5 New York", "WNYW FOX 5". Only your market's.
    if (station && market && station.test(bare) && fromHome(channel, market)) return broadcast;
  }
  return undefined;
}

/** Each source's guide grouped for lookups: its channels by guide id, and its programs by channel. */
type Indexed = {
  guide: SourceGuide;
  programsOf: Map<string, GuideProgram[]>;
  /** Each channel with its bare name and whether its name could be a game's (EVENT_SHAPE), worked out once for all the games. */
  channels: { channel: GuideChannel; bare: string; event: boolean }[];
  /** Programs on a channel the source has, with their times read. */
  listed: { program: GuideProgram; channels: GuideChannel[]; start: number; stop: number }[];
};

function indexGuides(guides: readonly SourceGuide[]): Indexed[] {
  return guides.map((guide) => {
    const carriers = new Map<string, GuideChannel[]>();
    for (const channel of guide.channels) {
      if (!channel.guideId) continue;
      const list = carriers.get(channel.guideId);
      if (list) list.push(channel);
      else carriers.set(channel.guideId, [channel]);
    }
    const programsOf = new Map<string, GuideProgram[]>();
    const listed: Indexed['listed'] = [];
    for (const program of guide.programs) {
      const list = programsOf.get(program.channel);
      if (list) list.push(program);
      else programsOf.set(program.channel, [program]);
      const channels = carriers.get(program.channel);
      if (channels) listed.push({ program, channels, ...airtime(program) });
    }
    const channels = guide.channels.map((channel) => ({ channel, bare: bareName(channel.name), event: EVENT_SHAPE.test(channel.name) }));
    return { guide, programsOf, channels, listed };
  });
}

/** A Candidate with whether it came from a network name (tier 3). */
type SportsCandidate = Candidate & { network: boolean };

/** Every channel that could show the game, scored, one per channel: its best. Accepted, then listings before networks, then the NFL's order. */
export function sportsCandidatesFor(game: SportsGame, guides: readonly SourceGuide[], market?: HomeMarket, indexed: Indexed[] = indexGuides(guides)): SportsCandidate[] {
  if (game.league === 'nfl') return [];
  const sport = SPORTS[game.league];
  const start = Date.parse(game.start);
  const home = teamWords(game.home);
  const away = teamWords(game.away);
  const found: SportsCandidate[] = [];

  const networks = networksOf(game.broadcasts);

  for (const { guide, programsOf, channels: named, listed: programs } of indexed) {
    const best = new Map<string, SportsCandidate>();
    const keep = (c: SportsCandidate) => {
      const before = best.get(c.channel.id);
      if (!before || (before.network && !c.network) || (before.network === c.network && c.score > before.score)) best.set(c.channel.id, c);
    };
    for (const { program, channels, start: from, stop: to } of programs) {
      const on = from < start + sport.lengthMs && to > start - BEFORE_START_MS;
      if (!on) continue;
      const scored = programScore(program, sport, home, away);
      if (!scored) continue;
      for (const channel of channels) {
        let score = scored.score;
        const reasons = [...scored.reasons];
        if (channel.group && SPORTS_GROUP.test(channel.group)) {
          score += 1;
          reasons.push('a sports group');
        }
        if (UHD.test(channel.name)) {
          score += 1;
          reasons.push('a UHD channel');
        }
        keep({ sourceId: guide.sourceId, priority: guide.priority, channel, program, score, reasons, accepted: score >= ACCEPT_AT, network: false });
      }
    }
    for (const { channel, bare, event: couldBeEvent } of named) {
      const program = (title: string): GuideProgram => ({
        channel: channel.guideId ?? `event:${channel.id}`,
        start: new Date(start).toISOString(),
        stop: new Date(start + sport.lengthMs).toISOString(),
        title,
      });
      const event = couldBeEvent ? eventScore(channel, sport, start, home, away) : undefined;
      if (event) {
        let score = event.score;
        if (channel.group && SPORTS_GROUP.test(channel.group)) {
          score += 1;
          event.reasons.push('a sports group');
        }
        if (UHD.test(channel.name)) {
          score += 1;
          event.reasons.push('a UHD channel');
        }
        keep({ sourceId: guide.sourceId, priority: guide.priority, channel, program: program(channel.name), score, reasons: event.reasons, accepted: score >= ACCEPT_AT, network: false });
        continue;
      }
      const network = networkOf(channel, bare, networks, market);
      if (!network) continue;
      // Its own listing at the start says what's on: a network match only stands when that's this game, or nothing is listed.
      const listed = channel.guideId ? (programsOf.get(channel.guideId) ?? []).filter((p) => onBetween(p, start, start + MINUTE)) : [];
      if (listed.length > 0 && !listed.some((p) => (programScore(p, sport, home, away)?.score ?? 0) >= ACCEPT_AT)) continue;
      const reasons = [`ESPN lists it on ${network.name}${network.market === 'national' ? '' : ` (${network.market} team's channel)`}`];
      keep({ sourceId: guide.sourceId, priority: guide.priority, channel, program: program(network.name), score: ACCEPT_AT, reasons, accepted: true, network: true });
    }
    found.push(...best.values());
  }
  if (market) {
    for (const c of found) if (fromHome(c.channel, market)) c.reasons.push(`your home market (${market.label})`);
  }
  return found.sort((a, b) => Number(b.accepted) - Number(a.accepted) || Number(a.network) - Number(b.network) || order(a, b, market));
}

/** Each game's channels, best first, for one league's games (the `sports` message's `matches`). The NFL's are in `matches`, not here. */
export function matchSportsGames(games: readonly SportsGame[], guides: readonly SourceGuide[], market?: HomeMarket): ChannelMatch[] {
  if (guides.length === 0) return [];
  const indexed = indexGuides(guides);
  const matches: ChannelMatch[] = [];
  for (const game of games) {
    if (game.status === 'final' || game.status === 'postponed') continue;
    let kept = 0;
    for (const c of sportsCandidatesFor(game, guides, market, indexed)) {
      if (!c.accepted || kept >= MAX_PER_GAME) continue;
      matches.push(toMatch(game.id, c.sourceId, c.channel, c.network ? NETWORK_CONFIDENCE : Math.min(1, c.score / TOP_SCORE), false));
      kept++;
    }
  }
  return matches;
}
