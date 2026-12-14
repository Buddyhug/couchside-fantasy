import { describe, expect, it } from 'vitest';
import { gameOf, hasWeek } from '../src/match/players.js';
import { week14Games } from './helpers/matchup.js';

describe("finding a player's game", () => {
  it("finds the game of either team, by the feed's abbreviation", () => {
    const games = week14Games();
    expect(gameOf(games, 'PHI', 14)?.id).toBe('990008');
    expect(gameOf(games, 'DAL', 14)?.id).toBe('990008');
    expect(gameOf(games, 'WSH', 14)?.id).toBe('990012');
  });

  it('finds nothing for a team on a bye, or for another week', () => {
    const games = week14Games();
    expect(gameOf(games, 'NYJ', 14)).toBeUndefined();
    expect(gameOf(games, 'PHI', 15)).toBeUndefined();
  });

  it('tells a week the feed has from one it has not got', () => {
    expect(hasWeek(week14Games(), 14)).toBe(true);
    expect(hasWeek(week14Games(), 15)).toBe(false);
    expect(hasWeek([], 14)).toBe(false);
  });
});
