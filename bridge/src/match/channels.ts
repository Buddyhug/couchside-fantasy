/**
 * Game ↔ channel matching (HANDOFF 4.3): which channels, on which sources, show each
 * game, from each source's channel list and the programs in its guide.
 *
 * A program is a candidate for a game when it's on between 30 minutes before kickoff and
 * 4 hours after. It scores:
 *   +3  both teams in the title or subtitle (+2 when one of them is only in the description)
 *   +1  a football or NFL category
 *   +1  the channel's group is a sports or NFL group
 *   +1  the channel's name says UHD or 4K
 *   −5  the title, subtitle or a category says pregame, postgame, highlights, replay or
 *       classic (HANDOFF's list), or RedZone, whip-around, college or NCAA: those name
 *       teams without being their game, and college teams share NFL nicknames
 * and is a match at 3 or more. Both teams have to be named, whatever the rest adds up to.
 * A team named only by its place or abbreviation ("Los Angeles at Dallas") could be
 * another sport's, so then the program also has to say football or NFL somewhere.
 */
import type { GuideChannel, GuideProgram } from '../epg/types.js';
import type { Game, TeamRef } from '../feed/types.js';
import { eventTiming } from './events.js';
import { indexOf, type GuideIndex, type Listed } from './guide-index.js';
import type { HomeMarket } from './market.js';
import { NFL_TEAMS } from './teams.js';

/** docs/bridge-api.md's ChannelMatch. */
export type ChannelMatch = {
  gameId: string;
  sourceId: string;
  channelId: string;
  channelNumber?: number;
  channelName: string;
  confidence: number;
  isManual: boolean;
  quality?: 'uhd' | 'hd' | 'sd';
};

/** One source's channels and guide, as the matcher reads them. */
export type SourceGuide = {
  sourceId: string;
  /** Source.priority: the lower number wins. */
  priority: number;
  channels: readonly GuideChannel[];
  programs: readonly GuideProgram[];
};

/** A channel picked by hand for a game (match.override). It always comes first. */
export type ChannelOverride = { gameId: string; sourceId: string; channelId: string };

/** How one program on one channel scored for a game, and why, for tuning and for npm run matches. */
export type Candidate = {
  sourceId: string;
  priority: number;
  channel: GuideChannel;
  program: GuideProgram;
  score: number;
  reasons: string[];
  accepted: boolean;
};

const MINUTE = 60_000;
/** Programs on from this long before kickoff... */
export const BEFORE_KICKOFF_MS = 30 * MINUTE;
/** ...to this long after are candidates (HANDOFF 4.3, step 1). */
export const AFTER_KICKOFF_MS = 240 * MINUTE;
/** The score a match needs (HANDOFF 4.3, step 4). */
export const ACCEPT_AT = 3;
/** Both teams in the title, a football category, a sports group and UHD. Confidence is a share of this. */
const TOP_SCORE = 6;
/** The most matches kept for one game: an IPTV provider can list the same game on dozens of local channels. */
const MAX_PER_GAME = 10;

const NOT_THE_GAME = /\b(?:pre-?game|post-?game|highlights?|replay|classic|red ?zone|whip-?around|college|NCAA)\b/i;
/**
 * Another sport's listing. Guides hold those too since the Sports tab (epg/sports.ts), and
 * some nicknames are shared: an NHL "Panthers at Jets" isn't the NFL's.
 */
const OTHER_SPORT = /\b(?:NHL|hockey|NBA|WNBA|basketball|MLB|baseball|soccer|MLS|Premier League)\b/i;
const FOOTBALL = /\b(?:NFL|football)\b/i;
const SPORTS_GROUP = /\b(?:sports?|NFL)\b/i;
const UHD = /\b(?:4K|UHD)\b/i;
const HD = /\b(?:FHD|HD|1080[pi]?|720p)\b/i;
const SD = /\bSD\b/i;
const FULL_HD = /\b(?:FHD|1080[pi]?)\b/i;
const HIGH_FRAME_RATE = /\b(?:60|50)\s?FPS\b/i;
/** A provider's spare copy of a channel: "(Backup)", "ALT", "Feed 2". */
const SPARE = /\b(?:backup|alt(?:ernate)?|feed\s?2|secondary)\b/i;
const NEVER = /(?!)/;

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * How listings name a team. A nickname or alias ("Bengals", "Niners") is sure; a place
 * ("Cincinnati") or an abbreviation ("CIN", matched in capitals only) could be someone else.
 */
type TeamWords = { sure: RegExp; unsure: RegExp[] };

function teamWords(ref: TeamRef): TeamWords {
  const team = NFL_TEAMS.find((t) => t.abbr === ref.abbr);
  // ESPN's names are its own text: an empty one would make a pattern that matches everything.
  const names = (team ? [team.nickname, ...team.aliases] : [ref.name]).map((n) => n.trim()).filter(Boolean);
  const abbr = ref.abbr.trim();
  return {
    sure: names.length > 0 ? new RegExp(`\\b(?:${names.map(escape).join('|')})\\b`, 'i') : NEVER,
    unsure: [...(team ? [new RegExp(`\\b${escape(team.place)}\\b`, 'i')] : []), ...(abbr ? [new RegExp(`\\b${escape(abbr)}\\b`)] : [])],
  };
}

function named(text: string | undefined, words: TeamWords): 'sure' | 'unsure' | undefined {
  if (!text) return undefined;
  if (words.sure.test(text)) return 'sure';
  return words.unsure.some((w) => w.test(text)) ? 'unsure' : undefined;
}

/** A program's score for a game, before the channel's part. Undefined when it doesn't name both teams. */
function programScore(program: GuideProgram, home: TeamWords, away: TeamWords): { score: number; reasons: string[] } | undefined {
  const headline = program.subTitle ? `${program.title} ${program.subTitle}` : program.title;
  const homeInTitle = named(headline, home);
  const awayInTitle = named(headline, away);
  const homeAnywhere = homeInTitle ?? named(program.desc, home);
  const awayAnywhere = awayInTitle ?? named(program.desc, away);
  if (!homeAnywhere || !awayAnywhere) return undefined;

  const footballCategory = (program.categories ?? []).some((c) => FOOTBALL.test(c));
  const saysFootball = footballCategory || FOOTBALL.test(headline) || (program.desc !== undefined && FOOTBALL.test(program.desc));
  if ((homeAnywhere === 'unsure' || awayAnywhere === 'unsure') && !saysFootball) return undefined;

  const reasons: string[] = [];
  let score: number;
  if (homeInTitle && awayInTitle) {
    score = 3;
    reasons.push('both teams in the title');
  } else {
    score = 2;
    reasons.push('both teams, one only in the description');
  }
  if (footballCategory) {
    score += 1;
    reasons.push('a football category');
  }
  const notTheGame =
    NOT_THE_GAME.exec(headline) ??
    (program.categories ?? []).map((c) => NOT_THE_GAME.exec(c)).find(Boolean) ??
    OTHER_SPORT.exec(headline) ??
    (program.categories ?? []).map((c) => OTHER_SPORT.exec(c)).find(Boolean);
  if (notTheGame) {
    score -= 5;
    reasons.push(`not the game itself ("${notTheGame[0]}")`);
  }
  return { score, reasons };
}

/** A channel's quality, from its name. */
export function qualityOf(name: string): ChannelMatch['quality'] {
  if (UHD.test(name)) return 'uhd';
  if (HD.test(name)) return 'hd';
  if (SD.test(name)) return 'sd';
  return undefined;
}

/** Any of the 32 teams' names, places and aliases; and their abbreviations, in capitals only. */
const ANY_TEAM = new RegExp(`\\b(?:${NFL_TEAMS.flatMap((t) => [t.nickname, t.place, ...t.aliases]).map(escape).join('|')})\\b`, 'i');
const ANY_ABBR = new RegExp(`\\b(?:${NFL_TEAMS.map((t) => escape(t.abbr)).join('|')})\\b`);
const namesATeam = (text: string) => ANY_TEAM.test(text) || ANY_ABBR.test(text);
const isNflTeam = (ref: TeamRef) => NFL_TEAMS.some((t) => t.abbr === ref.abbr);

/** The part of a guide that could show any of the 32 teams: a few hundred of a day's thousands of listings, so each game reads those alone. */
type NflPart = { listed: readonly Listed[]; events: readonly GuideChannel[] };

const NFL_PART = Symbol('the listings and event channels that name an NFL team');
function nflPart(index: GuideIndex): NflPart {
  return {
    listed: index.listed.filter(({ program: p }) => namesATeam(`${p.title} ${p.subTitle ?? ''} ${p.desc ?? ''}`)),
    events: index.events.filter((c) => namesATeam(c.name)),
  };
}

/**
 * Every program that names both teams and is on around the game's kickoff, scored, on
 * each channel that carries it, and every event channel named for the game: one
 * candidate per channel, its best. Accepted ones first.
 */
export function candidatesFor(game: Game, guides: readonly SourceGuide[], market?: HomeMarket): Candidate[] {
  const kickoff = Date.parse(game.kickoff);
  const home = teamWords(game.home);
  const away = teamWords(game.away);
  // The Pro Bowl's teams aren't among the 32: every listing is read for them.
  const usual = isNflTeam(game.home) && isNflTeam(game.away);
  const found: Candidate[] = [];

  for (const guide of guides) {
    const index = indexOf(guide);
    const { listed, events } = usual ? index.once(NFL_PART, nflPart) : index;
    const best = new Map<string, Candidate>();
    for (const { program, channels, start, stop } of listed) {
      const on = start < kickoff + AFTER_KICKOFF_MS && stop > kickoff - BEFORE_KICKOFF_MS;
      if (!on) continue;
      const scored = programScore(program, home, away);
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
        if (channel.guideIdBy) reasons.push(channel.guideIdBy === 'similar-name' ? "tied to the guide by a close name" : 'tied to the guide by its name');
        const before = best.get(channel.id);
        if (!before || score > before.score) {
          best.set(channel.id, { sourceId: guide.sourceId, priority: guide.priority, channel, program, score, reasons, accepted: score >= ACCEPT_AT });
        }
      }
    }
    for (const channel of events) {
      const event = eventCandidate(channel, game, kickoff, home, away);
      if (!event) continue;
      const before = best.get(channel.id);
      if (!before || event.score > before.score) best.set(channel.id, { sourceId: guide.sourceId, priority: guide.priority, channel, ...event, accepted: event.score >= ACCEPT_AT });
    }
    found.push(...best.values());
  }
  return bestFirst(found, market);
}

/**
 * A channel named for the game, such as "NFL 03: Rams @ Cowboys 1:00 PM ET" (match/events.ts),
 * scored as if its guide listed the game at kickoff: these usually have no listings.
 *   +3  both teams in the name, around "vs", "@" or "at"
 *   +1  the name gives a date or time, and it agrees with the kickoff
 *   +1  the channel's group is a sports or NFL group; +1 UHD, as for listings
 * A date or time that disagrees means another day's game: no candidate. So do pregame,
 * replay, college and the rest of the "not the game" words. A team named only by its place
 * or abbreviation needs the name or group to say NFL or football.
 */
function eventCandidate(channel: GuideChannel, game: Game, kickoff: number, home: TeamWords, away: TeamWords): Pick<Candidate, 'program' | 'score' | 'reasons'> | undefined {
  if (NOT_THE_GAME.test(channel.name) || OTHER_SPORT.test(channel.name)) return undefined;
  const homeNamed = named(channel.name, home);
  const awayNamed = named(channel.name, away);
  if (!homeNamed || !awayNamed) return undefined;
  if ((homeNamed === 'unsure' || awayNamed === 'unsure') && !FOOTBALL.test(channel.name) && !(channel.group && FOOTBALL.test(channel.group))) return undefined;
  const timing = eventTiming(channel.name, kickoff);
  if (!timing.agrees) return undefined;

  let score = 3;
  const reasons = ["an event channel named for the game"];
  if (timing.hasDate || timing.hasTime) {
    score += 1;
    reasons.push(`its ${timing.hasDate && timing.hasTime ? 'date and time agree' : timing.hasDate ? 'date agrees' : 'time agrees'} with the kickoff`);
  }
  if (channel.group && SPORTS_GROUP.test(channel.group)) {
    score += 1;
    reasons.push('a sports group');
  }
  if (UHD.test(channel.name)) {
    score += 1;
    reasons.push('a UHD channel');
  }
  const program: GuideProgram = {
    channel: channel.guideId ?? `event:${channel.id}`,
    start: new Date(kickoff).toISOString(),
    stop: new Date(kickoff + AFTER_KICKOFF_MS).toISOString(),
    title: channel.name,
    categories: ['NFL'],
  };
  return { program, score, reasons };
}

/**
 * Each game's channels, best first (HANDOFF 4.3, step 5): a manual pick, then by source
 * priority, quality and confidence. Games no source shows have no matches.
 */
export function matchChannels(games: readonly Game[], guides: readonly SourceGuide[], overrides: readonly ChannelOverride[] = [], home?: HomeMarket): ChannelMatch[] {
  const matches: ChannelMatch[] = [];
  for (const game of games) {
    const picked = overrides.find((o) => o.gameId === game.id);
    const pickedChannel = picked ? guides.find((g) => g.sourceId === picked.sourceId)?.channels.find((c) => c.id === picked.channelId) : undefined;
    const forGame: ChannelMatch[] = [];
    if (picked && pickedChannel) forGame.push(toMatch(game.id, picked.sourceId, pickedChannel, 1, true));
    for (const candidate of candidatesFor(game, guides, home)) {
      if (!candidate.accepted || forGame.length >= MAX_PER_GAME) continue;
      if (picked && candidate.sourceId === picked.sourceId && candidate.channel.id === picked.channelId) continue;
      forGame.push(toMatch(game.id, candidate.sourceId, candidate.channel, Math.min(1, candidate.score / TOP_SCORE), false));
    }
    matches.push(...forGame);
  }
  return matches;
}

/** A ChannelMatch for one game's channel. */
export function toMatch(gameId: string, sourceId: string, channel: GuideChannel, confidence: number, isManual: boolean): ChannelMatch {
  const match: ChannelMatch = { gameId, sourceId, channelId: channel.id, channelName: channel.name, confidence: Math.round(confidence * 100) / 100, isManual };
  const number = channel.number === undefined ? NaN : Number(channel.number);
  if (Number.isFinite(number)) match.channelNumber = number;
  const quality = qualityOf(channel.name);
  if (quality) match.quality = quality;
  return match;
}

/** Dedicated pseudo-gameId for NFL RedZone shortcut matches. */
export const REDZONE_GAME_ID = 'redzone';

const REDZONE_RE = /\b(?:NFL\s*)?Red\s*Zone\b/i;
const COLLEGE_RE = /\b(?:college|NCAA)\b/i;

/**
 * Finds NFL RedZone channels across all configured guides, ranked by source priority
 * and stream quality (UHD > HD > SD), for the one-click RedZone shortcut.
 */
export function findRedZoneMatches(guides: readonly SourceGuide[]): ChannelMatch[] {
  const found: Array<{ priority: number; channel: GuideChannel; sourceId: string }> = [];
  for (const guide of guides) {
    const redZoneGuideIds = new Set<string>();
    for (const p of guide.programs) {
      const title = p.subTitle ? `${p.title} ${p.subTitle}` : p.title;
      if (REDZONE_RE.test(title) && !COLLEGE_RE.test(title)) {
        redZoneGuideIds.add(p.channel);
      }
    }
    for (const ch of guide.channels) {
      const nameMatch = REDZONE_RE.test(ch.name) && !COLLEGE_RE.test(ch.name);
      const progMatch = ch.guideId !== undefined && redZoneGuideIds.has(ch.guideId);
      if (nameMatch || progMatch) {
        found.push({ priority: guide.priority, channel: ch, sourceId: guide.sourceId });
      }
    }
  }
  found.sort(
    (a, b) =>
      a.priority - b.priority ||
      streamRank(a.channel.name) - streamRank(b.channel.name) ||
      a.channel.name.localeCompare(b.channel.name),
  );
  const seen = new Set<string>();
  const out: ChannelMatch[] = [];
  for (const item of found) {
    const key = `${item.sourceId}|${item.channel.id}`;
    if (seen.has(key)) continue;
    seen.add(key);
    const match: ChannelMatch = {
      gameId: REDZONE_GAME_ID,
      sourceId: item.sourceId,
      channelId: item.channel.id,
      channelName: item.channel.name,
      confidence: 1,
      isManual: false,
    };
    const number = item.channel.number === undefined ? NaN : Number(item.channel.number);
    if (Number.isFinite(number)) match.channelNumber = number;
    const quality = qualityOf(item.channel.name);
    if (quality) match.quality = quality;
    out.push(match);
    if (out.length >= 5) break;
  }
  return out;
}

/**
 * How good a stream a channel's name promises, lower first (port plan feature 4, after
 * StreamForge's quality ranking): 4K, then 1080 or FHD, then HD or 720p, then a name that
 * says nothing (most providers' are HD), then SD. A 50 or 60 fps tag comes a little
 * ahead within its quality, and a provider's spare copy ("Backup", "ALT") a little behind.
 */
export function streamRank(name: string): number {
  const quality = qualityOf(name);
  const base = quality === 'uhd' ? 0 : quality === 'hd' ? (FULL_HD.test(name) ? 10 : 20) : quality === 'sd' ? 40 : 30;
  return base - (HIGH_FRAME_RATE.test(name) ? 1 : 0) + (SPARE.test(name) ? 5 : 0);
}

/** Whether a channel's name or group says it's from the home market. */
export function fromHome(channel: GuideChannel, home: HomeMarket): boolean {
  return home.test(channel.name) || (channel.group !== undefined && home.test(channel.group));
}

/**
 * Sorts a game's candidates, best first: the accepted ones, `first`'s order when it's given,
 * then source priority, the home market's channels (match/market.ts), quality, score, and
 * channel number and name, so the order never wobbles. Channels from the home market have it
 * said in their reasons.
 */
export function bestFirst<C extends Candidate>(found: readonly C[], home?: HomeMarket, first?: (a: C, b: C) => number): C[] {
  // What the order asks of a channel's name takes several patterns: each name is read once, not at every comparison.
  const read = found.map((candidate) => {
    const { channel } = candidate;
    const local = home !== undefined && fromHome(channel, home);
    if (local) candidate.reasons.push(`your home market (${home.label})`);
    const number = channel.number === undefined ? NaN : Number(channel.number);
    return { candidate, away: local ? 0 : 1, stream: streamRank(channel.name), number: Number.isFinite(number) ? number : Infinity };
  });
  read.sort(
    (a, b) =>
      Number(b.candidate.accepted) - Number(a.candidate.accepted) ||
      (first?.(a.candidate, b.candidate) ?? 0) ||
      a.candidate.priority - b.candidate.priority ||
      a.away - b.away ||
      a.stream - b.stream ||
      b.candidate.score - a.candidate.score ||
      a.number - b.number ||
      a.candidate.channel.name.localeCompare(b.candidate.channel.name),
  );
  return read.map((r) => r.candidate);
}
