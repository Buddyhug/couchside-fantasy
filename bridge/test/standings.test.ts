import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { openDb } from '../src/db/index.js';
import type { EspnLeague } from '../src/espn/api.js';
import { fetchEspnStandings, fetchYahooStandings } from '../src/league/standings.js';
import { DemoLeague } from '../src/replay/demo-league.js';
import type { YahooReads } from '../src/yahoo/api.js';
import type { JsonObject } from '../src/yahoo/json.js';

const dirs: string[] = [];

afterEach(() => {
  while (dirs.length) {
    const dir = dirs.pop();
    if (dir) rmSync(dir, { recursive: true, force: true });
  }
});

describe('League Standings API', () => {
  const TV = { authorization: 'Bearer tv-token' };
  const verifyDeviceToken = (token: string) => (token === 'tv-token' ? { deviceId: 'tv-1' } : null);
  const tempDb = () => {
    const dir = mkdtempSync(join(tmpdir(), 'couchside-standings-'));
    dirs.push(dir);
    return openDb(dir);
  };

  it('serves the demo standings, marked isDemo, only in demo mode', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent' }, db, verifyDeviceToken, demoLeague: new DemoLeague() });

    const res = await app.inject({ method: 'GET', url: '/api/league/standings', headers: TV });
    expect(res.statusCode).toBe(200);
    const data = res.json() as {
      isDemo?: boolean;
      standings: Array<{ rank: number; teamName: string; playoffSeed: boolean }>;
      matchups: Array<{ homeTeam: string; awayTeam: string }>;
    };
    expect(data.isDemo).toBe(true);
    expect(data.standings.length).toBeGreaterThanOrEqual(4);
    expect(data.standings[0]?.rank).toBe(1);
    expect(data.standings[0]?.playoffSeed).toBe(true);
    expect(data.matchups.length).toBeGreaterThanOrEqual(2);

    await app.close();
    db.close();
  });

  it('answers only paired devices and the commissioner', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent', commissionerPin: '4242' }, db, verifyDeviceToken });

    for (const headers of [{}, { authorization: 'Bearer nope' }, { 'x-commissioner-pin': '0000' }]) {
      const res = await app.inject({ method: 'GET', url: '/api/league/standings?leagueId=470.l.1', headers });
      expect(res.statusCode).toBe(401);
    }

    await app.close();
    db.close();
  });

  it("never shows made-up standings when the league site fails", async () => {
    const db = tempDb();
    const failing = (async () => new Response('down', { status: 503 })) as unknown as typeof fetch;
    const app = await buildApp({ config: { logLevel: 'silent' }, db, verifyDeviceToken, fetch: failing });

    const sleeper = await app.inject({ method: 'GET', url: '/api/league/standings?leagueId=sleeper:1180000000000000000', headers: TV });
    expect(sleeper.statusCode).toBe(502);
    expect(sleeper.json()).toMatchObject({ error: 'standings_unavailable' });

    // Nothing followed and no league named: nothing to show, rather than someone else's league.
    const none = await app.inject({ method: 'GET', url: '/api/league/standings', headers: TV });
    expect(none.statusCode).toBe(404);

    await app.close();
    db.close();
  });

  it('parses real Yahoo league standings and weekly matchups with isDemo=false', async () => {
    const fakeYahoo: YahooReads = {
      async get(_deviceId: string, path: string): Promise<JsonObject> {
        if (path.endsWith('/standings')) {
          return {
            league: [
              { league_key: '470.l.10001', name: 'Doo Doo & Chuckles', current_week: 14 },
              {
                standings: [
                  {
                    teams: {
                      count: 2,
                      '0': {
                        team: [
                          [{ team_key: '470.l.10001.t.3' }, { name: 'Chuckles' }],
                          {
                            team_standings: {
                              rank: '1',
                              outcome_totals: { wins: '11', losses: '2', ties: '0' },
                              points_for: '1701.5',
                              points_against: '1399.2',
                              streak: { type: 'win', value: '5' },
                            },
                          },
                        ],
                      },
                      '1': {
                        team: [
                          [{ team_key: '470.l.10001.t.1' }, { name: 'Doo Doo' }],
                          {
                            team_standings: {
                              rank: '2',
                              outcome_totals: { wins: '8', losses: '5', ties: '0' },
                              points_for: '1540.0',
                              points_against: '1510.0',
                              streak: { type: 'loss', value: '1' },
                            },
                          },
                        ],
                      },
                    },
                  },
                ],
              },
            ],
          };
        }
        return {
          league: [
            { league_key: '470.l.10001', name: 'Doo Doo & Chuckles', current_week: 14 },
            {
              scoreboard: {
                '0': {
                  matchups: {
                    count: 1,
                    '0': {
                      matchup: {
                        week: '14',
                        status: 'midevent',
                        '0': {
                          teams: {
                            count: 2,
                            '0': { team: [[{ name: 'Chuckles' }], { team_points: { total: '112.4' } }] },
                            '1': { team: [[{ name: 'Doo Doo' }], { team_points: { total: '98.6' } }] },
                          },
                        },
                      },
                    },
                  },
                },
              },
            },
          ],
        };
      },
    };
    const res = await fetchYahooStandings(fakeYahoo, 'dev-1', '470.l.10001');
    expect(res).not.toBeNull();
    expect(res?.isDemo).toBe(false);
    expect(res?.leagueName).toBe('Doo Doo & Chuckles');
    expect(res?.standings[0]).toMatchObject({ rank: 1, teamName: 'Chuckles', wins: 11, losses: 2, streak: 'W5' });
    expect(res?.matchups[0]).toMatchObject({ homeTeam: 'Chuckles', awayTeam: 'Doo Doo', homePoints: 112.4, awayPoints: 98.6, status: 'live' });
  });

  it('parses real ESPN league standings and weekly matchups from fixtures with isDemo=false', async () => {
    const league2018 = JSON.parse(
      readFileSync(new URL('./fixtures/espn/league-2018.json', import.meta.url), 'utf8'),
    ) as EspnLeague;
    const box2018 = JSON.parse(
      readFileSync(new URL('./fixtures/espn/boxscore-2018-week13.json', import.meta.url), 'utf8'),
    ) as EspnLeague;
    const week13League: EspnLeague = {
      ...league2018,
      scoringPeriodId: 13,
      status: { ...league2018.status, currentMatchupPeriod: 13, latestScoringPeriod: 13 },
      teams: league2018.teams?.map((t) =>
        t.id === 11
          ? { ...t, record: { overall: { wins: 10, losses: 3, ties: 0, pointsFor: 2097.92, pointsAgainst: 1710.5, streakType: 'WIN', streakLength: 3 } } }
          : t,
      ),
    };
    const fakeEspn = {
      read: async () => week13League,
      readBoxscores: async () => box2018,
    };

    const res = await fetchEspnStandings(fakeEspn, 'espn:368876', 'tv-1');
    expect(res).not.toBeNull();
    expect(res?.isDemo).toBe(false);
    expect(res?.leagueName).toBe('Couch & Co. League');
    expect(res?.week).toBe(13);
    expect(res?.playoffTeams).toBe(6);
    expect(res?.standings).toHaveLength(10);
    expect(res?.standings[0]).toMatchObject({
      rank: 1,
      teamId: 'espn:368876.t.11',
      teamName: "Couch's Best",
      wins: 10,
      losses: 3,
      pointsFor: 2097.92,
      pointsAgainst: 1710.5,
      streak: 'W3',
      playoffSeed: true,
    });
    expect(res?.standings[6]?.playoffSeed).toBe(false);
    expect(res?.matchups.some((m) => m.homeTeam === 'Sofa Kings' && m.awayTeam === "Couch's Best" && m.homePoints === 151.8 && m.awayPoints === 128)).toBe(true);
  });
});
