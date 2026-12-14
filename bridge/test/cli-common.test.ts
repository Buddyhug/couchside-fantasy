import { describe, expect, it } from 'vitest';
import { count, duration, fantasyLine, fileSize, points, printable, sleptThrough, summary } from '../src/cli/common.js';
import { normalizeEspnScoreboard } from '../src/feed/espn.js';
import { espnBoard } from './helpers/espn.js';

describe('fantasy progress lines', () => {
  it("print team names without anything that could take over the console, and points as people write them", () => {
    expect(printable('Taco <Tuesday> & Co')).toBe('Taco <Tuesday> & Co');
    expect(printable('\u001b[2J\u001b[31mRed Zone\u0007')).toBe('[2J[31mRed Zone');
    expect(printable('Couch\u202e seotatoP')).toBe('Couch seotatoP');
    expect([points(85.9), points(101.25), points(0), points(92.40000000000001)]).toEqual(['85.9', '101.25', '0', '92.4']);
    const team = (teamId: string, teamName: string, points: number) => ({ teamId, teamName, points, projected: 0, liveProjected: undefined, winProbability: undefined });
    expect(
      fantasyLine({ week: 14, status: 'live', isPlayoffs: false, me: team('t.3', 'Couch\nPotatoes', 85.9), opp: team('t.8', 'Taco <Tuesday> & Co', 79.4) }),
    ).toBe('Fantasy, week 14: CouchPotatoes 85.9, Taco <Tuesday> & Co 79.4');
  });
});

describe('progress lines', () => {
  it('give small recordings in KB and large ones in MB', () => {
    expect(fileSize(0)).toBe('0 KB');
    expect(fileSize(26_279)).toBe('27 KB');
    expect(fileSize(4_249_000)).toBe('4.2 MB');
  });

  it('use the singular for one', () => {
    expect(count(1, 'game')).toBe('1 game');
    expect(count(0, 'game')).toBe('0 games');
    expect(count(2, 'entry', 'entries')).toBe('2 entries');
  });

  it('give lengths of time in hours and minutes', () => {
    expect(duration(0)).toBe('0 min');
    expect(duration(8 * 60_000 + 20_000)).toBe('8 min');
    expect(duration(60 * 60_000)).toBe('1 hr');
    expect(duration(66 * 60_000)).toBe('1 hr 6 min');
  });

  it('notice a check over two minutes late, as after the PC slept', () => {
    // On 10 Dec 2026 the laptop's lid closed at 10:17 PM ET, and it woke for a moment at 10:45.
    const due = Date.parse('2026-12-11T03:17:53Z');
    const woke = Date.parse('2026-12-11T03:45:42Z');
    expect(sleptThrough(due, woke)).toEqual({ from: due, to: woke });
    expect(sleptThrough(due, due + 5_000)).toBeUndefined();
    expect(sleptThrough(due, due + 2 * 60_000)).toBeUndefined();
    expect(sleptThrough(undefined, woke)).toBeUndefined();
  });

  it('sum up the week, naming the games on now', () => {
    const { games } = normalizeEspnScoreboard(espnBoard([{ id: '1', kickoff: '2026-12-11T01:15Z', state: 'in' }]));
    expect(summary(games)).toBe('1 game this week. On now: A1 @ H1.');
  });
});
