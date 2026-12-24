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
import type { GuideChannel, GuideProgram } from '../epg/types.js';
import type { SportsLeagueId } from '../sports/leagues.js';
import type { Broadcast, SportsGame, SportsTeam } from '../sports/types.js';
import { ACCEPT_AT, bestFirst, fromHome, toMatch, type Candidate, type ChannelMatch, type SourceGuide } from './channels.js';
import { eventTiming } from './events.js';
import { indexOf, type GuideIndex, type Listed } from './guide-index.js';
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

/** A listing that says a sport, with what every game of it asks of the listing already read. */
type SportListing = Listed & {
  /** The title and subtitle. */
  headline: string;
  /** The sport is in a category. */
  inCategory: boolean;
  /** The word that says it isn't the game itself ("Pregame"), if it has one. */
  notTheGame: string | undefined;
};

/** The listing read for a sport, or undefined when it doesn't say the sport, or says another level of it. */
function sportListing(listed: Listed, sport: Sport): SportListing | undefined {
  const { program } = listed;
  const categories = program.categories ?? [];
  const headline = program.subTitle ? `${program.title} ${program.subTitle}` : program.title;
  if (!sport.says.test([headline, program.desc ?? '', ...categories].join(' '))) return undefined;
  if (sport.other.test(headline) || categories.some((c) => sport.other.test(c))) return undefined;
  const notTheGame = NOT_THE_GAME.exec(headline) ?? categories.map((c) => NOT_THE_GAME.exec(c)).find(Boolean);
  return { ...listed, headline, inCategory: categories.some((c) => sport.says.test(c)), notTheGame: notTheGame?.[0] };
}

function programScore({ program, headline, inCategory, notTheGame }: SportListing, home: TeamWords, away: TeamWords): { score: number; reasons: string[] } | undefined {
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
  if (inCategory) {
    score += 1;
    reasons.push("the sport's category");
  }
  if (notTheGame) {
    score -= 5;
    reasons.push(`not the game itself ("${notTheGame}")`);
  }
  return { score, reasons };
}

/** Whether an event channel's name can be a game of this sport: it or its group says the sport, and no word rules it out. */
function eventOf(channel: GuideChannel, sport: Sport): boolean {
  if (NOT_THE_GAME.test(channel.name) || sport.other.test(channel.name)) return false;
  return sport.says.test(channel.name) || (channel.group !== undefined && sport.says.test(channel.group));
}

function eventScore(channel: GuideChannel, start: number, home: TeamWords, away: TeamWords): { score: number; reasons: string[] } | undefined {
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

type GameNetwork = { broadcast: Broadcast; aliases: string[]; /** Its games air on each city's own station. */ overTheAir: boolean };

/** The networks showing a game that could be channels, worked out once per game. */
function networksOf(broadcasts: readonly Broadcast[]): GameNetwork[] {
  return broadcasts.flatMap((broadcast) => {
    const network = networkAliases(broadcast);
    return network ? [{ broadcast, ...network }] : [];
  });
}

/** A channel and its place in the source's list. */
type Placed = { channel: GuideChannel; at: number };

/** Adds to one of the lists in a map, starting it with the first. */
function addTo<K, V>(lists: Map<K, V[]>, key: K, value: V): void {
  const list = lists.get(key);
  if (list) list.push(value);
  else lists.set(key, [value]);
}

/** A guide's channels by the names networks go by. */
type NetworkPart = {
  /** Every channel by its bare name. */
  byName: ReadonlyMap<string, readonly Placed[]>;
  /** The channels with an over-the-air network in their name, "FOX 5 New York" and "FOX News" alike, by network. */
  stations: ReadonlyMap<string, readonly Placed[]>;
  /** The guide's listings by its own channel ids. */
  listingsOf: ReadonlyMap<string, readonly Listed[]>;
};

const NETWORK_PART = Symbol('channels by network name');
const STATION = new RegExp(`\\b(?:${[...OVER_THE_AIR].join('|')})\\b`, 'g');
function networkPart(index: GuideIndex): NetworkPart {
  const byName = new Map<string, Placed[]>();
  const stations = new Map<string, Placed[]>();
  const listingsOf = new Map<string, Listed[]>();
  index.channels.forEach((channel, at) => {
    const bare = bareName(channel.name);
    if (!bare) return;
    const placed = { channel, at };
    addTo(byName, bare, placed);
    for (const network of new Set(bare.match(STATION))) addTo(stations, network, placed);
  });
  for (const listing of index.listed) addTo(listingsOf, listing.program.channel, listing);
  return { byName, stations, listingsOf };
}

/** The over-the-air stations that are your home market's, by network. */
function homeStations(index: GuideIndex, market: HomeMarket): ReadonlyMap<string, readonly Placed[]> {
  const { stations } = index.once(NETWORK_PART, networkPart);
  return new Map([...stations].map(([network, placed]) => [network, placed.filter((p) => fromHome(p.channel, market))]));
}

/** The channels that carry one of the game's networks, and which, in the source's order. A channel two of them fit is the first's. */
function networkChannels(index: GuideIndex, networks: readonly GameNetwork[], market: HomeMarket | undefined): { channel: GuideChannel; network: Broadcast }[] {
  const { byName } = index.once(NETWORK_PART, networkPart);
  const found = new Map<number, { channel: GuideChannel; network: Broadcast }>();
  const add = (placed: readonly Placed[] | undefined, network: Broadcast) => {
    for (const { channel, at } of placed ?? []) if (!found.has(at)) found.set(at, { channel, network });
  };
  for (const { broadcast, aliases, overTheAir } of networks) {
    for (const alias of aliases) add(byName.get(alias), broadcast);
    // A city's station: "FOX 5 New York", "WNYW FOX 5". Only your market's.
    if (overTheAir && market) for (const alias of aliases) add(index.once(market, (i) => homeStations(i, market)).get(alias), broadcast);
  }
  return [...found].sort(([a], [b]) => a - b).map(([, channel]) => channel);
}

/** The part of a guide about one sport: its listings, and the channels that could be named for one of its games. */
type SportPart = { listings: readonly SportListing[]; events: readonly GuideChannel[] };

function sportPart(index: GuideIndex, sport: Sport): SportPart {
  return {
    listings: index.listed.flatMap((l) => sportListing(l, sport) ?? []),
    events: index.events.filter((c) => eventOf(c, sport)),
  };
}

/** A Candidate with whether it came from a network name (tier 3). */
type SportsCandidate = Candidate & { network: boolean };

/** Every channel that could show the game, scored, one per channel: its best. Accepted, then listings before networks, then the NFL's order. */
export function sportsCandidatesFor(game: SportsGame, guides: readonly SourceGuide[], market?: HomeMarket): SportsCandidate[] {
  if (game.league === 'nfl') return [];
  const sport = SPORTS[game.league];
  const start = Date.parse(game.start);
  const home = teamWords(game.home);
  const away = teamWords(game.away);
  const networks = networksOf(game.broadcasts);
  let during: { start: string; stop: string } | undefined;
  /** What a channel without a listing for the game is taken to show. */
  const standIn = (channel: GuideChannel, title: string): GuideProgram => {
    during ??= { start: new Date(start).toISOString(), stop: new Date(start + sport.lengthMs).toISOString() };
    return { channel: channel.guideId ?? `event:${channel.id}`, ...during, title };
  };
  const found: SportsCandidate[] = [];

  for (const guide of guides) {
    const index = indexOf(guide);
    const { listings, events } = index.once(sport, (i) => sportPart(i, sport));
    const best = new Map<string, SportsCandidate>();
    const keep = (c: SportsCandidate) => {
      const before = best.get(c.channel.id);
      if (!before || (before.network && !c.network) || (before.network === c.network && c.score > before.score)) best.set(c.channel.id, c);
    };
    for (const listing of listings) {
      const on = listing.start < start + sport.lengthMs && listing.stop > start - BEFORE_START_MS;
      if (!on) continue;
      const scored = programScore(listing, home, away);
      if (!scored) continue;
      for (const channel of listing.channels) {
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
        keep({ sourceId: guide.sourceId, priority: guide.priority, channel, program: listing.program, score, reasons, accepted: score >= ACCEPT_AT, network: false });
      }
    }
    /** Channels named for this game are never taken for a network's as well. */
    const namedForIt = new Set<GuideChannel>();
    for (const channel of events) {
      const event = eventScore(channel, start, home, away);
      if (!event) continue;
      namedForIt.add(channel);
      let score = event.score;
      if (channel.group && SPORTS_GROUP.test(channel.group)) {
        score += 1;
        event.reasons.push('a sports group');
      }
      if (UHD.test(channel.name)) {
        score += 1;
        event.reasons.push('a UHD channel');
      }
      keep({ sourceId: guide.sourceId, priority: guide.priority, channel, program: standIn(channel, channel.name), score, reasons: event.reasons, accepted: score >= ACCEPT_AT, network: false });
    }
    const { listingsOf } = index.once(NETWORK_PART, networkPart);
    for (const { channel, network } of networkChannels(index, networks, market)) {
      if (namedForIt.has(channel)) continue;
      // Its own listing at the start says what's on: a network match only stands when that's this game, or nothing is listed.
      const atStart = channel.guideId ? (listingsOf.get(channel.guideId) ?? []).filter((l) => l.start < start + MINUTE && l.stop > start) : [];
      const showsIt = (l: Listed) => {
        const listing = sportListing(l, sport);
        return listing !== undefined && (programScore(listing, home, away)?.score ?? 0) >= ACCEPT_AT;
      };
      if (atStart.length > 0 && !atStart.some(showsIt)) continue;
      const reasons = [`ESPN lists it on ${network.name}${network.market === 'national' ? '' : ` (${network.market} team's channel)`}`];
      keep({ sourceId: guide.sourceId, priority: guide.priority, channel, program: standIn(channel, network.name), score: ACCEPT_AT, reasons, accepted: true, network: true });
    }
    found.push(...best.values());
  }
  return bestFirst(found, market, (a, b) => Number(a.network) - Number(b.network));
}

/** Each game's channels, best first, for one league's games (the `sports` message's `matches`). The NFL's are in `matches`, not here. */
export function matchSportsGames(games: readonly SportsGame[], guides: readonly SourceGuide[], market?: HomeMarket): ChannelMatch[] {
  if (guides.length === 0) return [];
  const matches: ChannelMatch[] = [];
  for (const game of games) {
    if (game.status === 'final' || game.status === 'postponed') continue;
    let kept = 0;
    for (const c of sportsCandidatesFor(game, guides, market)) {
      if (!c.accepted || kept >= MAX_PER_GAME) continue;
      matches.push(toMatch(game.id, c.sourceId, c.channel, c.network ? NETWORK_CONFIDENCE : Math.min(1, c.score / TOP_SCORE), false));
      kept++;
    }
  }
  return matches;
}
