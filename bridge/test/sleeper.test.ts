import { describe, expect, it } from 'vitest';
import { SleeperLeagues } from '../src/sleeper/adapter.js';
import { SleeperApi, type SleeperPlayerInfo } from '../src/sleeper/api.js';
import type { Fetch } from '../src/yahoo/oauth.js';

const PLAYERS: Record<string, SleeperPlayerInfo> = {
  '4046': { player_id: '4046', full_name: 'Patrick Mahomes', position: 'QB', team: 'KC' },
  '7564': { player_id: '7564', full_name: "Ja'Marr Chase", position: 'WR', team: 'CIN' },
  '6794': { player_id: '6794', full_name: 'Justin Jefferson', position: 'WR', team: 'MIN', injury_status: 'Questionable' },
  '9999': { player_id: '9999', full_name: 'Hurt Backup', position: 'RB', team: 'WAS', injury_status: 'Out' },
  'BUF': { player_id: 'BUF', full_name: 'Buffalo Bills', position: 'DEF', team: 'BUF' },
};

const ROUTES: Record<string, unknown> = {
  '/v1/user/david': { user_id: 'u1', username: 'david', display_name: 'David' },
  '/v1/state/nfl': { season: '2026', week: 15, season_type: 'regular' },
  '/v1/user/u1/leagues/nfl/2026': [
    {
      league_id: '12345',
      name: 'Sleeper Superflex',
      season: '2026',
      scoring_settings: { rec: 0.5 },
      roster_positions: ['QB', 'WR', 'SUPER_FLEX', 'DEF', 'BN', 'IR'],
      settings: { playoff_week_start: 15 },
    },
  ],
  '/v1/league/12345/users': [
    { user_id: 'u1', display_name: 'David', metadata: { team_name: 'Couch Potatoes' } },
    { user_id: 'u2', display_name: 'Mike', metadata: { team_name: 'Taco Co' } },
  ],
  '/v1/league/12345/rosters': [
    { roster_id: 1, owner_id: 'u1', starters: ['4046', '7564', 'BUF'], players: ['4046', '7564', 'BUF', '9999'], reserve: ['9999'] },
    { roster_id: 2, owner_id: 'u2', starters: ['6794'], players: ['6794'] },
  ],
  '/v1/league/12345/matchups/15': [
    { roster_id: 1, matchup_id: 1, points: 54.34, starters: ['4046', '7564', 'BUF'], players: ['4046', '7564', 'BUF', '9999'], players_points: { '4046': 24.1, '7564': 22.24, BUF: 8.0, '9999': 0 } },
    { roster_id: 2, matchup_id: 1, points: 18.5, starters: ['6794'], players: ['6794'], players_points: { '6794': 18.5 } },
  ],
};

const fakeFetch: Fetch = async (input) => {
  const path = new URL(String(input)).pathname;
  if (!(path in ROUTES)) return new Response('', { status: 404 });
  return new Response(JSON.stringify(ROUTES[path]), { status: 200, headers: { 'content-type': 'application/json' } });
};

describe('SleeperLeagues', () => {
  it('discovers leagues, normalizes scoring, and builds a week matchup with starters, bench, and IR', async () => {
    const sleeper = new SleeperLeagues({
      api: new SleeperApi(fakeFetch),
      username: 'david',
      players: (id) => PLAYERS[id],
    });

    const leagues = await sleeper.leagues();
    expect(leagues).toHaveLength(1);
    expect(leagues[0]).toMatchObject({
      leagueId: 'sleeper:12345',
      name: 'Sleeper Superflex',
      season: '2026',
      scoring: '½-PPR Superflex',
      myTeamId: 'sleeper:12345.r.1',
    });

    const board = await sleeper.scoreboard('dev1', 'sleeper:12345', 'sleeper:12345.r.1');
    expect(board).toMatchObject({
      week: 15,
      isPlayoffs: true,
      me: { teamName: 'Couch Potatoes', points: 54.3 },
      opp: { teamName: 'Taco Co', points: 18.5 },
    });

    const full = await sleeper.rosters('dev1', board!);
    expect(full.me.roster.map((p) => [p.name, p.slot, p.nflTeam, p.points, p.status])).toEqual([
      ['Patrick Mahomes', 'QB', 'KC', 24.1, undefined],
      ["Ja'Marr Chase", 'WR', 'CIN', 22.2, undefined],
      ['Buffalo Bills', 'SF', 'BUF', 8, undefined],
      ['Hurt Backup', 'IR', 'WSH', 0, 'O'],
    ]);
    expect(full.opp.roster[0]).toMatchObject({
      name: 'Justin Jefferson',
      slot: 'QB',
      nflTeam: 'MIN',
      points: 18.5,
      status: 'Q',
    });
  });

  it('returns empty leagues when the username does not exist', async () => {
    const sleeper = new SleeperLeagues({
      api: new SleeperApi(fakeFetch),
      username: 'nobody',
      players: (id) => PLAYERS[id],
    });
    expect(await sleeper.leagues()).toEqual([]);
  });

  it("reads a username's leagues once for callers that ask at the same time, and every league's rosters at once", async () => {
    const routes: Record<string, unknown> = {
      ...ROUTES,
      '/v1/user/u1/leagues/nfl/2026': [
        ...(ROUTES['/v1/user/u1/leagues/nfl/2026'] as object[]),
        { league_id: '67890', name: 'Second League', season: '2026', scoring_settings: { rec: 1 }, roster_positions: ['QB', 'BN'] },
      ],
      '/v1/league/67890/rosters': [{ roster_id: 4, owner_id: 'u1', starters: [], players: [] }],
    };
    const asked: string[] = [];
    const inFlight = new Set<string>();
    let rostersTogether = false;
    const fetch: Fetch = async (input) => {
      const path = new URL(String(input)).pathname;
      asked.push(path);
      if (path === '/v1/league/67890/rosters' && inFlight.has('/v1/league/12345/rosters')) rostersTogether = true;
      inFlight.add(path);
      await new Promise((resolve) => setTimeout(resolve, 5));
      inFlight.delete(path);
      if (!(path in routes)) return new Response('', { status: 404 });
      return new Response(JSON.stringify(routes[path]), { status: 200, headers: { 'content-type': 'application/json' } });
    };
    const sleeper = new SleeperLeagues({ api: new SleeperApi(fetch), username: 'david', players: (id) => PLAYERS[id] });

    const [league, board, leagues] = await Promise.all([
      sleeper.league('tv', 'sleeper:12345'),
      sleeper.scoreboard('tv', 'sleeper:12345', 'sleeper:12345.r.1'),
      sleeper.leagues(),
    ]);
    expect(league?.name).toBe('Sleeper Superflex');
    expect(board?.me.points).toBe(54.3);
    expect(leagues.map((l) => l.myTeamId)).toEqual(['sleeper:12345.r.1', 'sleeper:67890.r.4']);
    expect(asked.filter((p) => p === '/v1/user/david')).toHaveLength(1);
    expect(asked.filter((p) => p === '/v1/user/u1/leagues/nfl/2026')).toHaveLength(1);
    expect(rostersTogether).toBe(true);
  });
});
