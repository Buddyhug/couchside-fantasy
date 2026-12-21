import { readFileSync, writeFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { SportsBoard } from '../src/sports/board.js';
import { SPORTS_LEAGUE_IDS, type SportsLeagueId } from '../src/sports/leagues.js';
import { normalizeStandings, StandingsBook, standingsUrl } from '../src/sports/standings.js';
import { memoryDb, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

/** Real answers for every league, trimmed (test/fixtures/sports/README.md). */
const ANSWERS = JSON.parse(readFileSync(new URL('./fixtures/sports/standings.json', import.meta.url), 'utf8')) as Record<SportsLeagueId, any>;
const line = (league: SportsLeagueId, group = 0, row = 0) => {
  const g = normalizeStandings(ANSWERS[league], league).groups[group]!;
  const r = g.rows[row]!;
  return `${g.name}: ${r.name} ${g.columns.map((c, i) => `${c} ${r.cells[i]}`).join(', ')}`;
};

describe("ESPN's standings", () => {
  it('fills every column of every league from its real answer', () => {
    for (const league of SPORTS_LEAGUE_IDS) {
      const { groups } = normalizeStandings(ANSWERS[league], league);
      for (const g of groups) {
        for (const r of g.rows) {
          expect(r.cells, `${league} ${r.abbr}`).toHaveLength(g.columns.length);
          expect(r.cells, `${league} ${r.abbr}`).not.toContain('–');
        }
      }
    }
  });

  it('puts the leader first, though ESPN lists the NBA worst first', () => {
    const { groups, season } = normalizeStandings(ANSWERS.nba, 'nba');
    expect(season).toBe('2026-27');
    expect(groups.map((g) => g.name)).toEqual(['Eastern Conference', 'Western Conference']);
    expect(groups[0]!.rows.map((r) => r.abbr).slice(0, 3)).toEqual(['BOS', 'PHI', 'MIA']);
    expect(groups[0]!.rows.at(-1)!.abbr).toBe('MIL');
  });

  it('reads each sport its own way', () => {
    expect(line('nfl')).toBe('AFC East: Bills W 11, L 2, T 0, PCT .846, DIFF +109, STRK W1');
    expect(line('nhl')).toBe('Atlantic Division: Senators GP 37, W 22, L 10, OTL 5, PTS 49, L10 5-3-2, STRK L3');
    expect(line('ncaaf', 1)).toMatch(/^Atlantic Coast Conference: Miami CONF 9-0, OVERALL 11-2/);
    expect(line('epl')).toBe('English Premier League: Arsenal GP 15, W 10, D 4, L 1, GD +13, PTS 34');
  });

  it('skips a team it cannot read, and throws when there is no table', () => {
    const body = structuredClone(ANSWERS.nba);
    body.children[0].standings.entries[0] = { team: 5 };
    expect(normalizeStandings(body, 'nba').groups[0]!.rows).toHaveLength(14);
    expect(() => normalizeStandings({ children: 'none' }, 'nba')).toThrow(/no tables/);
  });

  it('asks for divisions only where the league has its tables by division', () => {
    expect(standingsUrl('nfl')).toBe('https://site.api.espn.com/apis/v2/sports/football/nfl/standings?level=3');
    expect(standingsUrl('nba')).toBe('https://site.api.espn.com/apis/v2/sports/basketball/nba/standings');
  });
});

describe('GET /sports/standings', () => {
  it('reads ESPN once for 15 minutes, and keeps the last tables while ESPN fails', async () => {
    let now = Date.parse('2026-12-21T19:00:00Z');
    let asked = 0;
    let failing = false;
    const book = new StandingsBook({
      now: () => now,
      fetch: (async () => {
        asked++;
        return failing ? new Response('no', { status: 503 }) : Response.json(ANSWERS.nba);
      }) as unknown as typeof fetch,
    });
    const [first] = await Promise.all([book.read('nba'), book.read('nba')]);
    expect(asked).toBe(1);
    now += 14 * 60_000;
    await book.read('nba');
    expect(asked).toBe(1);
    failing = true;
    now += 2 * 60_000;
    expect((await book.read('nba')).updatedAt).toBe(first!.updatedAt);
    await book.read('nba');
    expect(asked).toBe(2);
    failing = false;
    now += 31_000;
    expect((await book.read('nba')).updatedAt).not.toBe(first!.updatedAt);
  });

  it('answers a TV, paired or not, and says why when it cannot', async () => {
    const clock = testClock();
    let failing = false;
    const standings = new StandingsBook({
      fetch: (async (url: string) => (failing || url.includes('hockey') ? new Response('', { status: 500 }) : Response.json(ANSWERS.nba))) as unknown as typeof fetch,
      now: () => Date.parse('2026-12-21T19:05:00Z'),
    });
    const app = await buildApp({ config: PAIRING_CONFIG, db: memoryDb(), now: clock.now, sports: new SportsBoard({ leagues: ['nba'] }), standings });
    try {
      const res = await app.inject({ method: 'GET', url: '/sports/standings?league=nba' });
      expect(res.statusCode).toBe(200);
      expect(res.json()).toMatchObject({ league: 'nba', label: 'NBA', season: '2026-27' });
      // The Shield's tests read this same answer.
      const url = new URL('./fixtures/protocol/sports-standings-nba.json', import.meta.url);
      if (process.env.UPDATE_FIXTURES) writeFileSync(url, `${JSON.stringify(res.json(), null, 2)}\n`);
      expect(res.json()).toEqual(JSON.parse(readFileSync(url, 'utf8')));

      expect((await app.inject({ method: 'GET', url: '/sports/standings?league=cricket' })).statusCode).toBe(400);
      const down = await app.inject({ method: 'GET', url: '/sports/standings?league=nhl' });
      expect(down.statusCode).toBe(502);
      expect(down.json().error).toBe('espn_unavailable');
    } finally {
      await app.close();
    }
  });

  it('answers 404 on a replay, which has no standings', async () => {
    const app = await buildApp({ config: PAIRING_CONFIG, db: memoryDb(), now: testClock().now, sports: new SportsBoard({ leagues: ['nba'] }) });
    try {
      expect((await app.inject({ method: 'GET', url: '/sports/standings?league=nba' })).statusCode).toBe(404);
    } finally {
      await app.close();
    }
  });
});
