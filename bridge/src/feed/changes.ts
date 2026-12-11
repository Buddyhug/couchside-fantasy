import type { Game } from './types.js';

/**
 * One line for each game whose story moved on between two looks at the feed: kickoff,
 * a score, a new quarter, halftime, a drive reaching the red zone, the final. The
 * recorder and replay print these so you can see they're following the games. Clock
 * ticks and every new down are left out on purpose: they'd bury the rest.
 */
export function describeChanges(before: readonly Game[], after: readonly Game[]): string[] {
  const previous = new Map(before.map((g) => [g.id, g]));
  const lines: string[] = [];
  for (const game of after) {
    const was = previous.get(game.id);
    const what = was ? whatHappened(was, game) : null;
    if (what) lines.push(`${scoreline(game)} · ${what}`);
  }
  return lines;
}

/** "MIN 7 @ NE 3". */
export function scoreline(g: Game): string {
  return `${g.away.abbr} ${g.awayScore} @ ${g.home.abbr} ${g.homeScore}`;
}

function whatHappened(was: Game, now: Game): string | null {
  if (was.status !== now.status) {
    switch (now.status) {
      case 'live':
        return was.status === 'half' ? 'second half under way' : 'kickoff';
      case 'half':
        return 'halftime';
      case 'final':
        return now.quarter !== undefined && now.quarter > 4 ? 'final in overtime' : 'final';
      case 'pre':
        return 'postponed';
    }
  }
  if (was.homeScore !== now.homeScore || was.awayScore !== now.awayScore) {
    return `score, ${clockText(now)}`;
  }
  if (now.status === 'live' && now.quarter !== undefined && was.quarter !== now.quarter) {
    return `${quarterName(now.quarter)} under way`;
  }
  if (now.status === 'live' && now.redZone && !was.redZone) {
    const team = now.offense ? now[now.offense].abbr : 'Offense';
    return `${team} in the red zone, ${downText(now)}`;
  }
  return null;
}

function quarterName(quarter: number): string {
  return quarter > 4 ? 'overtime' : `Q${quarter}`;
}

function clockText(g: Game): string {
  if (g.status !== 'live' || g.quarter === undefined) return g.status;
  const q = g.quarter > 4 ? 'OT' : `Q${g.quarter}`;
  return g.clock ? `${q} ${g.clock}` : q;
}

function downText(g: Game): string {
  const nth = ['1st', '2nd', '3rd', '4th'][(g.down ?? 0) - 1];
  const down = nth && g.distance !== undefined ? `${nth} & ${g.distance}` : '';
  const spot = g.yardLine ? `at ${g.yardLine}` : '';
  return [down, spot].filter(Boolean).join(' ') || clockText(g);
}
