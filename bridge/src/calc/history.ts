import { isStarter, type YahooMatchup, type YahooPlayer } from '../yahoo/matchup.js';
import type { WinPoint } from './types.js';

/** A Sunday has a few dozen scoring changes; this keeps the line bounded whatever happens. */
export const MAX_WIN_POINTS = 300;

/**
 * Why the score moved between two reads of a matchup, for the win-chance line (HANDOFF
 * 4.6): the one or two starters whose points moved most, such as "Stone +6.5, Lane −1.0".
 * Undefined when neither team's points moved, or the reads are of different weeks.
 */
export function scoringReason(before: YahooMatchup, after: YahooMatchup): string | undefined {
  if (before.week !== after.week) return undefined;
  if (before.me.points === after.me.points && before.opp.points === after.opp.points) return undefined;

  const was = new Map([...before.me.roster, ...before.opp.roster].map((p) => [p.id, p.points]));
  const moves = [...after.me.roster, ...after.opp.roster]
    .filter((p) => isStarter(p.slot))
    .map((p) => ({ player: p, delta: p.points - (was.get(p.id) ?? 0) }))
    .filter(({ delta }) => Math.abs(delta) >= 0.05)
    .sort((a, b) => Math.abs(b.delta) - Math.abs(a.delta))
    .slice(0, 2);
  if (moves.length === 0) return 'Points changed';
  return moves.map(({ player, delta }) => `${shortName(player)} ${signed(delta)}`).join(', ');
}

/** Adds a point to the line, keeping it to the last MAX_WIN_POINTS. */
export function addWinPoint(line: readonly WinPoint[], point: WinPoint): WinPoint[] {
  const next = [...line, point];
  return next.length > MAX_WIN_POINTS ? next.slice(next.length - MAX_WIN_POINTS) : next;
}

/** The line's first point: where the matchup stood when the bridge first read it. */
export function firstReason(status: YahooMatchup['status']): string {
  if (status === 'pre') return 'Before kickoff';
  return status === 'final' ? 'Final' : 'In progress';
}

const SUFFIXES = new Set(['jr', 'jr.', 'sr', 'sr.', 'ii', 'iii', 'iv', 'v']);

/** A player's last name, as the mockup shows them: "Ja'Marr Chase" → "Chase", "Marvin Harrison Jr." → "Harrison". A defense keeps its whole name. */
export function shortName(player: Pick<YahooPlayer, 'name' | 'pos'>): string {
  if (player.pos === 'DEF') return player.name;
  const words = player.name.trim().split(/\s+/);
  while (words.length > 1 && SUFFIXES.has(words.at(-1)!.toLowerCase())) words.pop();
  return words.at(-1) ?? player.name;
}

function signed(delta: number): string {
  const tenths = Math.round(Math.abs(delta) * 10 + 1e-9) / 10;
  return `${delta < 0 ? '−' : '+'}${tenths.toFixed(1)}`;
}
