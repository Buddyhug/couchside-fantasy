import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { SportsBoard } from '../src/sports/board.js';
import { sportsDayOf, SportsDays } from '../src/sports/days.js';
import { EspnSportsFeed } from '../src/sports/espn.js';
import { scoreboardUrl, type SportsLeagueId } from '../src/sports/leagues.js';
import type { SportsGame } from '../src/sports/types.js';
import { memoryDb, PAIRING_CONFIG, pairedDevice, testClock } from './helpers/bridge.js';

const NBA = JSON.parse(readFileSync(new URL('./fixtures/sports/nba-2026-12-21.json', import.meta.url), 'utf8')) as object;
const NOON = Date.parse('2026-12-21T17:00:00Z');

describe('another day on the Sports tab', () => {
  it("asks ESPN for that day's scoreboard", async () => {
    expect(scoreboardUrl('nba', '2026-12-22')).toBe('https://site.api.espn.com/apis/site/v2/sports/basketball/nba/scoreboard?dates=20261222');
    const asked: string[] = [];
    const feed = new EspnSportsFeed({ fetch: (async (url: string) => (asked.push(url), Response.json(NBA))) as unknown as typeof fetch });
    expect(await feed.games('nba', '2026-12-22')).toHaveLength(10);
    expect(asked[0]).toMatch(/dates=20261222$/);
  });

  it('takes a real date within a week of today', () => {
    expect(sportsDayOf('2026-12-20', NOON)).toBe('2026-12-20');
    expect(sportsDayOf('2026-12-28', NOON)).toBe('2026-12-28');
    for (const bad of ['2026-12-31', '2026-02-30', '20261220', '2026-12-20&x=1', undefined, 5]) expect(sportsDayOf(bad, NOON)).toBeUndefined();
  });

  const game = (status: SportsGame['status']): SportsGame => ({
    id: status, league: 'nba', start: '2026-12-20T18:00:00.000Z', status, detail: '', broadcasts: [],
    home: { id: '1', abbr: 'NY', name: 'Knicks', displayName: 'New York Knicks', score: 1 },
    away: { id: '2', abbr: 'BOS', name: 'Celtics', displayName: 'Boston Celtics', score: 2 },
  });

  it('keeps a finished day for an hour and one with a game on for a minute', async () => {
    let now = NOON;
    let status: SportsGame['status'] = 'live';
    let asked = 0;
    const days = new SportsDays({ now: () => now, games: async () => (asked++, [game(status)]) });
    await days.read('2026-12-20', ['nba']);
    status = 'final';
    now += 61_000;
    await days.read('2026-12-20', ['nba']);
    expect(asked).toBe(2);
    now += 59 * 60_000;
    expect((await days.read('2026-12-20', ['nba'])).leagues[0]!.games[0]!.status).toBe('final');
    expect(asked).toBe(2);
  });

  it('answers with the leagues ESPN gave, names the rest, and keeps channels from a TV that is not paired', async () => {
    const clock = testClock();
    const db = memoryDb();
    const device = pairedDevice(db, clock.now, (async () => new Response('{}')) as unknown as typeof fetch);
    const asked: SportsLeagueId[] = [];
    const days = new SportsDays({
      now: clock.now,
      games: async (league) => {
        asked.push(league);
        if (league === 'nhl') throw new Error('down');
        return [game('pre')];
      },
      matcher: (_league, games) => games.map((g) => ({ gameId: g.id, sourceId: 'src', channelId: 'c1', channelName: 'Private Channel', confidence: 0.9, isManual: false })),
    });
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, sports: new SportsBoard({ leagues: ['nba', 'nhl'] }), sportsDays: days });
    const date = new Date(clock.now() + 24 * 60 * 60_000).toISOString().slice(0, 10);
    try {
      const open = await app.inject({ method: 'GET', url: `/sports/day?date=${date}&leagues=nba,nhl,bogus` });
      expect(open.statusCode).toBe(200);
      expect(asked).toEqual(['nfl', 'nba', 'nhl']);
      expect(open.json()).toMatchObject({ date, missing: ['NHL'], leagues: [{ league: 'nfl', matches: [] }, { league: 'nba', matches: [] }] });
      expect(open.body).not.toContain('Private Channel');
      const paired = await app.inject({ method: 'GET', url: `/sports/day?date=${date}`, headers: { authorization: `Bearer ${device.deviceToken}` } });
      expect(paired.json().leagues[1].matches).toHaveLength(1);
      expect((await app.inject({ method: 'GET', url: '/sports/day?date=1999-01-01' })).statusCode).toBe(400);
    } finally {
      await app.close();
    }
  });
});
