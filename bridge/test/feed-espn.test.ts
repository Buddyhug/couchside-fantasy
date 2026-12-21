import { readFileSync } from 'node:fs';
import { describe, expect, it, vi } from 'vitest';
import { ESPN_SCOREBOARD_URL, EspnGameFeed, normalizeEspnScoreboard } from '../src/feed/espn.js';
import type { Game } from '../src/feed/types.js';
import { espnBoard, json, type FakeGame } from './helpers/espn.js';

/** Real answers from ESPN, recorded on Thursday 10 December 2026 (MIN @ NE). */
function fixture(name: string): unknown {
  return JSON.parse(readFileSync(new URL(`./fixtures/feed/${name}`, import.meta.url), 'utf8')) as unknown;
}

const minAtNe = {
  id: '401873109',
  week: 14,
  kickoff: '2026-12-11T01:15:00.000Z',
  home: { abbr: 'NE', name: 'Patriots' },
  away: { abbr: 'MIN', name: 'Vikings' },
};

/** A game without what only the Sports tab's game page shows, which sports.test.ts covers. */
function played({ extras: _extras, ...game }: Game): Game {
  return game;
}

function one(game: FakeGame): Game {
  const { games } = normalizeEspnScoreboard(espnBoard([game]));
  expect(games).toHaveLength(1);
  return games[0]!;
}

describe('normalizeEspnScoreboard on real answers', () => {
  it('reads a live game: score, quarter, clock, who has the ball, down, distance and spot', () => {
    const { games, skipped } = normalizeEspnScoreboard(fixture('espn-scoreboard-live.json'));
    expect(skipped).toBe(0);
    expect(played(games[0]!)).toEqual({
      ...minAtNe,
      status: 'live',
      quarter: 2,
      clock: '11:30',
      offense: 'away',
      down: 1,
      distance: 10,
      yardLine: 'MIN 27',
      redZone: false,
      homeScore: 0,
      awayScore: 0,
    });
  });

  it("ignores ESPN's red-zone flag while the teams line up for a kickoff", () => {
    // NE has just kicked a field goal. ESPN sends down -1, the ball at the 35, and isRedZone: true.
    const { games } = normalizeEspnScoreboard(fixture('espn-scoreboard-kickoff.json'));
    expect(played(games[0]!)).toEqual({
      ...minAtNe,
      status: 'live',
      quarter: 2,
      clock: '2:41',
      offense: 'home',
      redZone: false,
      homeScore: 3,
      awayScore: 0,
    });
  });

  it('reads a drive in the red zone', () => {
    const { games } = normalizeEspnScoreboard(fixture('espn-scoreboard-redzone.json'));
    expect(played(games[0]!)).toEqual({
      ...minAtNe,
      status: 'live',
      quarter: 3,
      clock: '9:06',
      offense: 'away',
      down: 1,
      distance: 10,
      yardLine: 'NE 15',
      redZone: true,
      homeScore: 3,
      awayScore: 0,
    });
  });

  it('reads halftime without a clock, a ball or a down', () => {
    const { games } = normalizeEspnScoreboard(fixture('espn-scoreboard-half.json'));
    expect(played(games[0]!)).toEqual({ ...minAtNe, status: 'half', quarter: 2, redZone: false, homeScore: 3, awayScore: 0 });
  });

  it('reads the final score', () => {
    const { games } = normalizeEspnScoreboard(fixture('espn-scoreboard-final.json'));
    expect(played(games[0]!)).toEqual({ ...minAtNe, status: 'final', quarter: 4, redZone: false, homeScore: 9, awayScore: 10 });
  });

  it('reads a scheduled game as teams and kickoff only', () => {
    const { games } = normalizeEspnScoreboard(fixture('espn-scoreboard-live.json'));
    expect(played(games[1]!)).toEqual({
      id: '401873119',
      week: 14,
      kickoff: '2026-12-13T18:00:00.000Z',
      home: { abbr: 'CIN', name: 'Bengals' },
      away: { abbr: 'KC', name: 'Chiefs' },
      status: 'pre',
      redZone: false,
      homeScore: 0,
      awayScore: 0,
      line: 'KC -2.5',
      overUnder: 46.5,
    });
  });

  it('leaves the line out once a game has started, and when ESPN sends none', () => {
    const { games } = normalizeEspnScoreboard(fixture('espn-scoreboard-live.json'));
    expect(games[0]).not.toHaveProperty('line');
    expect(games[0]).not.toHaveProperty('overUnder');
    expect(one({ id: '9', kickoff: '2026-12-13T18:00Z', state: 'pre', name: 'STATUS_SCHEDULED' })).not.toHaveProperty('line');
  });
});

describe('normalizeEspnScoreboard', () => {
  const kickoff = '2026-12-13T18:00Z';

  it.each([
    ['STATUS_IN_PROGRESS', 'in', 'live'],
    ['STATUS_END_PERIOD', 'in', 'live'],
    ['STATUS_DELAYED', 'in', 'live'],
    ['STATUS_HALFTIME', 'in', 'half'],
    ['STATUS_FINAL', 'post', 'final'],
    ['STATUS_FINAL_OVERTIME', 'post', 'final'],
    ['STATUS_POSTPONED', 'post', 'pre'],
    ['STATUS_SCHEDULED', 'pre', 'pre'],
  ] as const)('maps %s (%s) to %s', (name, state, status) => {
    expect(one({ id: '1', kickoff, state, name }).status).toBe(status);
  });

  it('keeps the quarter after the final, so overtime shows', () => {
    expect(one({ id: '1', kickoff, state: 'post', name: 'STATUS_FINAL_OVERTIME', period: 5 })).toMatchObject({
      status: 'final',
      quarter: 5,
    });
  });

  it('sets the red zone and who has the ball only while live', () => {
    expect(one({ id: '1', kickoff, state: 'in', redZone: true, offense: 'away' })).toMatchObject({
      redZone: true,
      offense: 'away',
    });
    const half = one({ id: '1', kickoff, state: 'in', name: 'STATUS_HALFTIME', redZone: true });
    expect(half.redZone).toBe(false);
    expect(half).not.toHaveProperty('offense');
    expect(half).not.toHaveProperty('clock');
  });

  it('leaves down and distance out on kickoffs and extra points', () => {
    const board = espnBoard([{ id: '1', kickoff, state: 'in' }]) as { events: { competitions: { situation: object }[] }[] };
    board.events[0]!.competitions[0]!.situation = { down: -1, distance: -1, possession: '1H', isRedZone: false };
    const game = normalizeEspnScoreboard(board).games[0]!;
    expect(game).not.toHaveProperty('down');
    expect(game).not.toHaveProperty('distance');
    expect(game.offense).toBe('home');
  });

  it('reads string scores and counts a missing score as 0', () => {
    const board = espnBoard([{ id: '1', kickoff, state: 'in', home: 14, away: 3 }]) as {
      events: { competitions: { competitors: { score?: string }[] }[] }[];
    };
    expect(normalizeEspnScoreboard(board).games[0]).toMatchObject({ homeScore: 14, awayScore: 3 });
    delete board.events[0]!.competitions[0]!.competitors[1]!.score;
    expect(normalizeEspnScoreboard(board).games[0]).toMatchObject({ homeScore: 14, awayScore: 0 });
  });

  it('skips an event it cannot read, counts it, and keeps the others', () => {
    const board = espnBoard([
      { id: '1', kickoff, state: 'pre' },
      { id: '2', kickoff, state: 'pre' },
    ]) as { events: unknown[] };
    board.events.push({ id: '3', date: 'not a date', competitions: [] }, 'nonsense');
    const { games, skipped } = normalizeEspnScoreboard(board);
    expect(games.map((g) => g.id)).toEqual(['1', '2']);
    expect(skipped).toBe(2);
  });

  it('throws only when the answer has no events list', () => {
    expect(() => normalizeEspnScoreboard({ message: 'Service Unavailable' })).toThrow(/no events list/);
    expect(normalizeEspnScoreboard({ events: [] })).toEqual({ games: [], skipped: 0 });
  });
});

describe('EspnGameFeed', () => {
  it("asks ESPN's scoreboard and returns the games", async () => {
    const fetch = vi.fn(async () => json(fixture('espn-scoreboard-live.json')));
    const feed = new EspnGameFeed({ fetch: fetch as unknown as typeof globalThis.fetch });
    const games = await feed.games();
    expect(fetch).toHaveBeenCalledWith(ESPN_SCOREBOARD_URL, expect.objectContaining({ signal: expect.any(AbortSignal) }));
    expect(games.map((g) => `${g.away.abbr} @ ${g.home.abbr}`)).toEqual(['MIN @ NE', 'KC @ CIN']);
  });

  it('throws on an HTTP error', async () => {
    const fetch = vi.fn(async () => new Response('busy', { status: 503 }));
    const feed = new EspnGameFeed({ fetch: fetch as unknown as typeof globalThis.fetch });
    await expect(feed.games()).rejects.toThrow('HTTP 503');
  });

  it("warns once when ESPN's answers have games it can't read, and again only when that changes", async () => {
    const kickoff = '2026-12-20T18:00:00.000Z';
    const board = (bad: number) => {
      const b = espnBoard([{ id: '1', kickoff, state: 'pre' }]) as { events: unknown[] };
      for (let i = 0; i < bad; i++) b.events.push('nonsense');
      return b;
    };
    const answers = [board(1), board(1), board(2), board(0), board(1)];
    const fetch = vi.fn(async () => json(answers.shift()));
    const warnings: object[] = [];
    const feed = new EspnGameFeed({ fetch: fetch as unknown as typeof globalThis.fetch, log: { warn: (details) => warnings.push(details) } });
    for (let i = 0; i < 5; i++) expect((await feed.games()).map((g) => g.id)).toEqual(['1']);
    expect(warnings).toEqual([
      { skipped: 1, read: 1 },
      { skipped: 2, read: 1 },
      { skipped: 1, read: 1 },
    ]);
  });
});
