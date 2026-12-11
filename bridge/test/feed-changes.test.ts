import { describe, expect, it } from 'vitest';
import { describeChanges } from '../src/feed/changes.js';
import type { Game } from '../src/feed/types.js';

const pre: Game = {
  id: '1',
  week: 14,
  kickoff: '2026-12-13T18:00:00.000Z',
  home: { abbr: 'CIN', name: 'Bengals' },
  away: { abbr: 'KC', name: 'Chiefs' },
  status: 'pre',
  redZone: false,
  homeScore: 0,
  awayScore: 0,
};
const live: Game = {
  ...pre,
  status: 'live',
  quarter: 1,
  clock: '15:00',
  offense: 'away',
  down: 1,
  distance: 10,
  yardLine: 'KC 25',
};

function change(before: Game, after: Game): string[] {
  return describeChanges([before], [after]);
}

describe('describeChanges', () => {
  it('reports kickoff, halftime, the second half and the final', () => {
    expect(change(pre, live)).toEqual(['KC 0 @ CIN 0 · kickoff']);
    const half: Game = { ...pre, status: 'half', quarter: 2, homeScore: 3, awayScore: 7 };
    expect(change({ ...live, quarter: 2 }, half)).toEqual(['KC 7 @ CIN 3 · halftime']);
    expect(change(half, { ...live, quarter: 3, homeScore: 3, awayScore: 7 })).toEqual(['KC 7 @ CIN 3 · second half under way']);
    expect(change(live, { ...pre, status: 'final', quarter: 4, awayScore: 27, homeScore: 24 })).toEqual([
      'KC 27 @ CIN 24 · final',
    ]);
    expect(change(live, { ...pre, status: 'final', quarter: 5, awayScore: 30, homeScore: 24 })).toEqual([
      'KC 30 @ CIN 24 · final in overtime',
    ]);
  });

  it('reports a score with the clock', () => {
    expect(change(live, { ...live, quarter: 2, clock: '8:41', awayScore: 7 })).toEqual(['KC 7 @ CIN 0 · score, Q2 8:41']);
    expect(change(live, { ...live, quarter: 5, clock: '6:12', homeScore: 3 })).toEqual(['KC 0 @ CIN 3 · score, OT 6:12']);
  });

  it('reports a new quarter and a drive reaching the red zone', () => {
    expect(change(live, { ...live, quarter: 2 })).toEqual(['KC 0 @ CIN 0 · Q2 under way']);
    expect(change(live, { ...live, redZone: true, down: 2, distance: 4, yardLine: 'CIN 18' })).toEqual([
      'KC 0 @ CIN 0 · KC in the red zone, 2nd & 4 at CIN 18',
    ]);
  });

  it('stays quiet about clock ticks, new downs, and games it sees for the first time', () => {
    expect(change(live, { ...live, clock: '14:21', down: 2, distance: 3, yardLine: 'KC 32' })).toEqual([]);
    expect(change({ ...live, redZone: true }, { ...live, redZone: true, down: 2 })).toEqual([]);
    expect(describeChanges([], [live])).toEqual([]);
  });
});
