import { describe, expect, it } from 'vitest';
import { count, duration, fileSize, sleptThrough, summary } from '../src/cli/common.js';
import { normalizeEspnScoreboard } from '../src/feed/espn.js';
import { espnBoard } from './helpers/espn.js';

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
