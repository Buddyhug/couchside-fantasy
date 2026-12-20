import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { openDb } from '../src/db/index.js';
import { fetchYahooStandings } from '../src/league/standings.js';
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
  it('returns ranked standings and weekly matchups at GET /api/league/standings', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'couchside-standings-'));
    dirs.push(dir);
    const db = openDb(dir);
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    const res = await app.inject({ method: 'GET', url: '/api/league/standings' });
    expect(res.statusCode).toBe(200);
    const data = res.json() as {
      playoffTeams: number;
      standings: Array<{ rank: number; teamName: string; playoffSeed: boolean }>;
      matchups: Array<{ homeTeam: string; awayTeam: string }>;
    };
    expect(data.standings.length).toBeGreaterThanOrEqual(4);
    expect(data.standings[0]?.rank).toBe(1);
    expect(data.standings[0]?.playoffSeed).toBe(true);
    expect(data.matchups.length).toBeGreaterThanOrEqual(2);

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
});
