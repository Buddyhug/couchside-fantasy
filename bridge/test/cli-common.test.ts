import { describe, expect, it } from 'vitest';
import { count, fileSize, summary } from '../src/cli/common.js';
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

  it('sum up the week, naming the games on now', () => {
    const { games } = normalizeEspnScoreboard(espnBoard([{ id: '1', kickoff: '2026-12-11T01:15Z', state: 'in' }]));
    expect(summary(games)).toBe('1 game this week. On now: A1 @ H1.');
  });
});
