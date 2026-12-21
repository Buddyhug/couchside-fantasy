/**
 * A recorded game day's games and guides, put back together for the matcher, and its
 * report: each game's channels, so the matcher can be checked against a real Sunday
 * (HANDOFF §7, Phase 3: matching right for 90% of a Sunday's games).
 */
import { dayAndTime, printable } from '../cli/common.js';
import { automapGuideIds, isGuideChannelNames } from '../epg/automap.js';
import type { GuideChannel, GuideProgram } from '../epg/types.js';
import { ESPN_SCOREBOARD_SOURCE, normalizeEspnScoreboard } from '../feed/espn.js';
import type { Game } from '../feed/types.js';
import { isAnswer, type RecordingEntry, type RecordingHeader } from '../replay/recording.js';
import { AFTER_KICKOFF_MS, BEFORE_KICKOFF_MS, candidatesFor, matchChannels, type SourceGuide } from './channels.js';
import type { HomeMarket } from './market.js';

export type RecordedDay = {
  /** Every game the scoreboard showed, as last seen, by kickoff. */
  games: Game[];
  /** One per guide source, in the order the header lists them, which is their priority. */
  guides: SourceGuide[];
  /** The time the guide reads covered, from the first read's start to the last one's end. */
  covered?: { from: number; to: number };
  /** Guide reads that failed. */
  failures: number;
};

const GUIDE_SOURCE = /^guide:([^:]+):(channels|programs)$/;

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null && !Array.isArray(value);

/** Reads a recording's scoreboard and guide entries. Each source's programs from every read are put together. */
export async function recordedDay(header: RecordingHeader, entries: AsyncIterable<RecordingEntry>): Promise<RecordedDay> {
  const games = new Map<string, Game>();
  const channels = new Map<string, GuideChannel[]>();
  const programs = new Map<string, Map<string, GuideProgram>>();
  const guideNames = new Map<string, Map<string, Set<string>>>();
  let covered: RecordedDay['covered'];
  let failures = 0;

  for await (const entry of entries) {
    const guide = GUIDE_SOURCE.exec(entry.source);
    if (!isAnswer(entry)) {
      if (guide) failures++;
      continue;
    }
    if (entry.source === ESPN_SCOREBOARD_SOURCE) {
      try {
        for (const game of normalizeEspnScoreboard(entry.body).games) games.set(game.id, game);
      } catch {
        // An answer without games: the next one will have them.
      }
      continue;
    }
    if (!guide || !isObject(entry.body)) continue;
    const [, id = '', kind] = guide;
    const body = entry.body;
    if (kind === 'channels' && Array.isArray(body.channels)) {
      channels.set(id, body.channels as GuideChannel[]);
    } else if (kind === 'programs' && Array.isArray(body.programs)) {
      const byKey = programs.get(id) ?? new Map<string, GuideProgram>();
      for (const p of body.programs as GuideProgram[]) byKey.set(`${p.channel}|${p.start}|${p.title}`, p);
      programs.set(id, byKey);
      const names = guideNames.get(id) ?? new Map<string, Set<string>>();
      for (const c of (Array.isArray(body.channels) ? (body.channels as unknown[]) : []).filter(isGuideChannelNames)) {
        const set = names.get(c.id) ?? new Set<string>();
        for (const n of c.names) set.add(n);
        names.set(c.id, set);
      }
      guideNames.set(id, names);
      const window = isObject(body.window) ? body.window : {};
      const from = Date.parse(String(window.from));
      const to = Date.parse(String(window.to));
      if (Number.isFinite(from) && Number.isFinite(to)) {
        covered = covered ? { from: Math.min(covered.from, from), to: Math.max(covered.to, to) } : { from, to };
      }
    }
  }

  const ids = header.sources.flatMap((s) => {
    const guide = GUIDE_SOURCE.exec(s.id);
    return guide?.[1] && guide[2] === 'channels' ? [guide[1]] : [];
  });
  const guides = ids.map((id, i) => {
    // As the live bridge does: channels without a usable guide id get one from the guide's channel names.
    const named = [...(guideNames.get(id) ?? new Map<string, Set<string>>())].map(([gid, names]) => ({ id: gid, names: [...names] }));
    return { sourceId: id, priority: i + 1, channels: automapGuideIds(channels.get(id) ?? [], named).channels, programs: [...(programs.get(id)?.values() ?? [])] };
  });
  const day: RecordedDay = { games: [...games.values()].sort((a, b) => a.kickoff.localeCompare(b.kickoff)), guides, failures };
  if (covered) day.covered = covered;
  return day;
}

export type MatchReport = {
  lines: string[];
  /** Games the guides covered (their listings could be in them), and how many of them have a channel. */
  covered: number;
  matched: number;
  /** Games outside the time the guides covered, left out. */
  outside: number;
};

const MORE_SHOWN = 3;

/**
 * Each game the guides cover, with its channels, best first; for a game without any, the
 * listings that came closest and why they fell short. Provider text goes through printable().
 */
export function matchReport(day: RecordedDay, options: { why?: boolean; home?: HomeMarket } = {}): MatchReport {
  const lines: string[] = [];
  const { covered } = day;
  // A game is covered when the time the matcher looks at around its kickoff overlaps the guides' time.
  const inside = day.games.filter((g) => {
    const kickoff = Date.parse(g.kickoff);
    return covered !== undefined && kickoff - BEFORE_KICKOFF_MS < covered.to && kickoff + AFTER_KICKOFF_MS > covered.from;
  });
  let matched = 0;
  for (const game of inside) {
    lines.push(`${dayAndTime(Date.parse(game.kickoff))}  ${game.away.abbr} @ ${game.home.abbr}`);
    const matches = matchChannels([game], day.guides, [], options.home);
    const candidates = candidatesFor(game, day.guides, options.home);
    if (matches.length > 0) {
      matched++;
      matches.slice(0, 1 + MORE_SHOWN).forEach((m, i) => {
        const number = m.channelNumber === undefined ? '' : ` ${m.channelNumber}`;
        lines.push(`    ${i === 0 ? '' : 'also '}${printable(m.channelName)} (${m.sourceId}${number}, ${m.confidence})`);
      });
      if (matches.length > 1 + MORE_SHOWN) lines.push(`    and ${matches.length - 1 - MORE_SHOWN} more`);
      const best = candidates[0];
      if (options.why && best) lines.push(`    why: ${listing(best.program)}: ${printable(best.reasons.join(', '))}`);
    } else if (candidates.length > 0) {
      lines.push('    no channel found. Closest:');
      for (const c of candidates.slice(0, 2)) lines.push(`    ${printable(c.channel.name)}: ${listing(c.program)}, ${c.score}: ${printable(c.reasons.join(', '))}`);
    } else {
      lines.push('    no channel found: no listing names both teams around kickoff');
    }
  }
  return { lines, covered: inside.length, matched, outside: day.games.length - inside.length };
}

function listing(p: GuideProgram): string {
  return `"${printable(p.subTitle ? `${p.title}: ${p.subTitle}` : p.title)}"`;
}
