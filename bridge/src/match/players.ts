import type { Game } from '../feed/types.js';

/**
 * Player → game (HANDOFF 4.1, `match/`): an NFL team's game in a week, found by the
 * game feed's abbreviation, or undefined when the team has none that week, a bye.
 * Yahoo's abbreviations are turned into the feed's when the roster is read
 * (yahoo/matchup.ts).
 */
export function gameOf(games: readonly Game[], nflTeam: string, week: number): Game | undefined {
  return games.find((g) => g.week === week && (g.home.abbr === nflTeam || g.away.abbr === nflTeam));
}

/**
 * Whether the feed has a week's games. ESPN's scoreboard holds one week, and around
 * the turn of the week it can be on another week than Yahoo. A team missing from a
 * week the feed hasn't got isn't on a bye: its game just isn't known.
 */
export function hasWeek(games: readonly Game[], week: number): boolean {
  return games.some((g) => g.week === week);
}
