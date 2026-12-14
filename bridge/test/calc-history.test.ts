import { describe, expect, it } from 'vitest';
import { addWinPoint, firstReason, MAX_WIN_POINTS, scoringReason, shortName } from '../src/calc/history.js';
import type { YahooMatchup } from '../src/yahoo/matchup.js';
import { fixtureMatchup } from './helpers/matchup.js';

/** The fixture matchup after a read in which these players' points moved by these amounts. */
function after(moves: Record<string, number>): YahooMatchup {
  const m = fixtureMatchup();
  for (const side of [m.me, m.opp]) {
    side.roster = side.roster.map((p) => (p.name in moves ? { ...p, points: p.points + moves[p.name]! } : p));
    side.points = side.roster.filter((p) => p.slot !== 'BN' && p.slot !== 'IR').reduce((s, p) => s + p.points, 0);
  }
  return m;
}

describe('the win-chance line', () => {
  it('names the starters whose points moved most', () => {
    expect(scoringReason(fixtureMatchup(), after({ 'Avery Stone': 6.5 }))).toBe('Stone +6.5');
    expect(scoringReason(fixtureMatchup(), after({ 'Jordan Lane': 1.2, 'Lee Foster': 4, Denver: -1 }))).toBe('Foster +4.0, Lane +1.2');
    expect(scoringReason(fixtureMatchup(), after({ Denver: -2 }))).toBe('Denver −2.0');
  });

  it('gives no reason when the score did not move, or the week changed', () => {
    expect(scoringReason(fixtureMatchup(), fixtureMatchup())).toBeUndefined();
    const nextWeek = after({ 'Avery Stone': 6 });
    nextWeek.week = 15;
    expect(scoringReason(fixtureMatchup(), nextWeek)).toBeUndefined();
  });

  it("leaves the bench out: its points don't count", () => {
    const benchOnly = after({ 'Jesse Park': 3 });
    expect(benchOnly.me.points).toBe(fixtureMatchup().me.points);
    expect(scoringReason(fixtureMatchup(), benchOnly)).toBeUndefined();
    expect(scoringReason(fixtureMatchup(), after({ 'Jesse Park': 3, 'Avery Stone': 1 }))).toBe('Stone +1.0');
  });

  it('says only that points changed when no starter accounts for it, as after a stat correction to the team', () => {
    const corrected = fixtureMatchup();
    corrected.me.points += 2;
    expect(scoringReason(fixtureMatchup(), corrected)).toBe('Points changed');
  });

  it('keeps the line to its last points', () => {
    let line = [{ at: '2026-12-13T18:00:00.000Z', value: 50, reason: firstReason('pre') }];
    for (let i = 0; i < MAX_WIN_POINTS + 5; i++) line = addWinPoint(line, { at: `t${i}`, value: i % 100, reason: 'x' });
    expect(line).toHaveLength(MAX_WIN_POINTS);
    expect(line.at(-1)?.at).toBe(`t${MAX_WIN_POINTS + 4}`);
  });

  it("starts with where the matchup stood", () => {
    expect([firstReason('pre'), firstReason('live'), firstReason('final')]).toEqual(['Before kickoff', 'In progress', 'Final']);
  });

  it('shortens names as the mockup does', () => {
    expect(shortName({ name: "Ja'Marr Chase", pos: 'WR' })).toBe('Chase');
    expect(shortName({ name: 'Marvin Harrison Jr.', pos: 'WR' })).toBe('Harrison');
    expect(shortName({ name: 'Kenneth Walker III', pos: 'RB' })).toBe('Walker');
    expect(shortName({ name: 'Pittsburgh', pos: 'DEF' })).toBe('Pittsburgh');
    expect(shortName({ name: 'San Francisco', pos: 'DEF' })).toBe('San Francisco');
  });
});
