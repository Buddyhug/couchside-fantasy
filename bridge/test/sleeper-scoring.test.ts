import { readFileSync } from 'node:fs';
import Fastify from 'fastify';
import { describe, expect, it } from 'vitest';
import { scoreByRules, scoreProjection, SleeperProjectionSource, type SleeperProjectionEntry } from '../src/projections/sleeper.js';
import { SleeperAccountStore } from '../src/sleeper/accounts.js';
import { SleeperLeagues, sleeperLeagueSettings } from '../src/sleeper/adapter.js';
import { SleeperApi, type SleeperLeague } from '../src/sleeper/api.js';
import { sleeperProvider } from '../src/providers/adapters.js';
import { Providers } from '../src/providers/registry.js';
import { registerSleeperRoutes } from '../src/sleeper/routes.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb } from './helpers/bridge.js';

function fixture<T>(name: string): T {
  return JSON.parse(readFileSync(new URL(`./fixtures/sleeper/${name}.json`, import.meta.url), 'utf8')) as T;
}

/** Ten of Sleeper's real week-15 2026 projections, one per line-up position or two. */
const PROJECTIONS = fixture<SleeperProjectionEntry[]>('projections-2026-15');
/** A league with Sleeper's default PPR scoring settings. */
const PPR_LEAGUE = fixture<SleeperLeague>('league-ppr');
const PPR_RULES = PPR_LEAGUE.scoring_settings as Record<string, number>;

const byName = (last: string) => PROJECTIONS.find((p) => p.player?.last_name === last)!;

describe("scoring Sleeper projections by the league's own rules", () => {
  it("reproduces Sleeper's own PPR and half-PPR totals from the projected stats", () => {
    for (const entry of PROJECTIONS) {
      // Sleeper rounds its stats, so its totals match to within a tenth of a point.
      expect(Math.abs(scoreByRules(entry.stats!, PPR_RULES) - entry.stats!.pts_ppr!)).toBeLessThanOrEqual(0.1);
      expect(Math.abs(scoreByRules(entry.stats!, { ...PPR_RULES, rec: 0.5 }) - entry.stats!.pts_half_ppr!)).toBeLessThanOrEqual(0.1);
    }
  });

  it('scores a custom league (6-point passing TDs, TE premium) differently from the presets', () => {
    const custom = { ...PPR_RULES, pass_td: 6, bonus_rec_te: 0.5 };
    const allen = byName('Allen').stats!;
    const bowers = byName('Bowers').stats!;
    const chase = byName('Chase').stats!;

    expect(scoreByRules(allen, custom) - scoreByRules(allen, PPR_RULES)).toBeCloseTo(2 * allen.pass_td!, 5);
    expect(scoreByRules(bowers, custom) - scoreByRules(bowers, PPR_RULES)).toBeCloseTo(0.5 * bowers.rec!, 5);
    // A WR's bonus_rec_wr stat isn't scored by this league, so Chase stays at plain PPR.
    expect(scoreByRules(chase, custom)).toBeCloseTo(scoreByRules(chase, PPR_RULES), 5);
  });

  it('falls back to the reception-points presets when a league sends no rules', () => {
    const chase = byName('Chase').stats!;
    expect(scoreProjection(chase, 1)).toBe(chase.pts_ppr);
    expect(scoreProjection(chase, 1, {})).toBe(chase.pts_ppr);
    expect(scoreProjection(chase, 0.5, { ...PPR_RULES, rec_yd: 0.2 })).toBeCloseTo(scoreByRules(chase, { ...PPR_RULES, rec_yd: 0.2 }), 5);
  });

  it('the projection source uses the request’s rules, and lets a defense go below zero under them', async () => {
    const rough: SleeperProjectionEntry = {
      player_id: 'NYJ',
      player: { position: 'DEF', team: 'NYJ' },
      stats: { pts_std: 0, pts_allow_35p: 1, sack: 1 },
    };
    const source = new SleeperProjectionSource({
      fetch: async () => new Response(JSON.stringify([...PROJECTIONS, rough]), { status: 200 }),
    });
    const players = [
      { id: 'sleeper.p.4984', name: 'Josh Allen', pos: 'QB', nflTeam: 'BUF' },
      { id: 'sleeper.p.11604', name: 'Brock Bowers', pos: 'TE', nflTeam: 'LV' },
      { id: 'sleeper.p.NYJ', name: 'Jets', pos: 'DEF', nflTeam: 'NYJ' },
    ];
    const custom = { ...PPR_RULES, pass_td: 6, bonus_rec_te: 0.5 };
    const ruled = await source.projections({ season: '2026', week: 15, receptionPoints: 1, scoringRules: custom, players });
    const allen = byName('Allen').stats!;
    const bowers = byName('Bowers').stats!;
    const tenth = (n: number) => Math.round(n * 10) / 10;
    expect(ruled.get('sleeper.p.4984')).toBe(tenth(scoreByRules(allen, custom)));
    expect(ruled.get('sleeper.p.4984')).toBeGreaterThan(tenth(allen.pts_ppr!) + 1);
    expect(ruled.get('sleeper.p.11604')).toBe(tenth(scoreByRules(bowers, custom)));
    expect(ruled.get('sleeper.p.NYJ')).toBe(-3);

    const preset = await source.projections({ season: '2026', week: 15, receptionPoints: 1, players });
    expect(preset.get('sleeper.p.4984')).toBe(Math.round(allen.pts_ppr! * 10) / 10);
    expect(preset.get('sleeper.p.NYJ')).toBe(0);
  });

  it("keeps a league's numeric rules in its settings and drops Sleeper's nulls", () => {
    const settings = sleeperLeagueSettings({
      scoring_settings: { rec: 0.5, pass_td: 6, rush_yd: null, bonus_rec_te: 0.5 },
      roster_positions: ['QB', 'SUPER_FLEX'],
    });
    expect(settings).toEqual({ receptionPoints: 0.5, superflex: true, scoringRules: { rec: 0.5, pass_td: 6, bonus_rec_te: 0.5 } });
    expect(sleeperLeagueSettings({ roster_positions: [] })).toEqual({ receptionPoints: 0, superflex: false });
  });
});

/** Two Sleeper users, each in their own league; `carol` co-owns a team in Dana's league. */
function twoUsersFetch(calls: string[]): Fetch {
  const routes: Record<string, unknown> = {
    '/v1/state/nfl': { season: '2026', week: 15, season_type: 'regular' },
    '/v1/user/david': { user_id: 'u1', username: 'david' },
    '/v1/user/dana': { user_id: 'u2', username: 'Dana' },
    '/v1/user/carol': { user_id: 'u3', username: 'carol' },
    '/v1/user/u1/leagues/nfl/2026': [PPR_LEAGUE],
    '/v1/user/u2/leagues/nfl/2026': [{ league_id: '777', name: 'Custom League', season: '2026', roster_positions: ['QB'], scoring_settings: { rec: 0.5, pass_td: 6 } }],
    '/v1/user/u3/leagues/nfl/2026': [{ league_id: '777', name: 'Custom League', season: '2026', roster_positions: ['QB'], scoring_settings: { rec: 0.5, pass_td: 6 } }],
    '/v1/league/12345/rosters': [{ roster_id: 4, owner_id: 'u1' }],
    '/v1/league/777/rosters': [{ roster_id: 2, owner_id: 'u2', co_owners: ['u3'] }],
  };
  return async (input) => {
    const path = new URL(String(input)).pathname;
    calls.push(path);
    if (!(path in routes)) return new Response('null', { status: 200 });
    return new Response(JSON.stringify(routes[path]), { status: 200 });
  };
}

describe('Sleeper usernames per device', () => {
  it("lists each device's own leagues, with the league's rules, and the bridge's for the rest", async () => {
    const calls: string[] = [];
    const own: Record<string, string> = { tv1: 'dana', tv3: 'carol' };
    const sleeper = new SleeperLeagues({
      api: new SleeperApi(twoUsersFetch(calls)),
      username: 'david',
      usernameFor: (deviceId) => own[deviceId],
      players: () => undefined,
    });

    const dana = await sleeper.leagues('tv1');
    expect(dana.map((l) => [l.leagueId, l.myTeamId, l.scoring])).toEqual([['sleeper:777', 'sleeper:777.r.2', '½-PPR']]);
    expect(dana[0]?.settings.scoringRules).toEqual({ rec: 0.5, pass_td: 6 });

    const david = await sleeper.leagues('tv2');
    expect(david.map((l) => l.myTeamId)).toEqual(['sleeper:12345.r.4']);
    expect(david[0]?.settings.scoringRules).toEqual(PPR_RULES);
    expect(await sleeper.league('tv2', 'sleeper:777')).toBeUndefined();

    // A co-owner follows the shared team.
    expect((await sleeper.leagues('tv3')).map((l) => l.myTeamId)).toEqual(['sleeper:777.r.2']);

    // Cached per username: asking again reads nothing new.
    const before = calls.length;
    await sleeper.leagues('tv1');
    await sleeper.leagues('tv2');
    expect(calls.length).toBe(before);
  });

  it('keeps the old bridge-wide username working, and lists nothing without any username', async () => {
    const legacy = new SleeperLeagues({ api: new SleeperApi(twoUsersFetch([])), username: 'david', players: () => undefined });
    expect((await legacy.leagues()).map((l) => l.leagueId)).toEqual(['sleeper:12345']);

    const calls: string[] = [];
    const none = new SleeperLeagues({ api: new SleeperApi(twoUsersFetch(calls)), usernameFor: () => undefined, players: () => undefined });
    expect(await none.leagues('tv1')).toEqual([]);
    expect(calls).toEqual([]);
  });

  it("the combined reader lists the asking device's Sleeper leagues", async () => {
    const sleeper = new SleeperLeagues({
      api: new SleeperApi(twoUsersFetch([])),
      username: 'david',
      usernameFor: (deviceId) => (deviceId === 'tv1' ? 'dana' : undefined),
      players: () => undefined,
    });
    const combined = new Providers([sleeperProvider(sleeper)]);
    expect((await combined.leagues('tv1')).map((l) => l.leagueId)).toEqual(['sleeper:777']);
    expect((await combined.leagues('tv2')).map((l) => l.leagueId)).toEqual(['sleeper:12345']);
  });
});

describe('GET, PUT and DELETE /device/sleeper', () => {
  async function setup(bridgeUsername?: string) {
    const app = Fastify();
    const db = memoryDb();
    db.prepare('INSERT INTO devices (id, token_hash, created_at) VALUES (?, ?, ?)').run('tv1', 'hash', '2026-12-20T12:00:00Z');
    const accounts = new SleeperAccountStore({ db, now: () => Date.parse('2026-12-20T12:00:00Z') });
    const changed: string[] = [];
    const lookups: string[] = [];
    registerSleeperRoutes(app, {
      authenticate: (req) => (req.headers.authorization === 'Bearer tv1' ? 'tv1' : null),
      accounts,
      api: {
        user: async (username) => {
          lookups.push(username);
          if (username === 'down') throw new Error('timeout');
          return username.toLowerCase() === 'dana' ? { user_id: 'u2', username: 'Dana' } : null;
        },
      },
      bridgeUsername,
      onChanged: (deviceId) => changed.push(deviceId),
    });
    await app.ready();
    const call = (method: 'GET' | 'PUT' | 'DELETE', payload?: unknown, auth = 'Bearer tv1') =>
      app.inject({ method, url: '/device/sleeper', headers: { authorization: auth }, ...(payload ? { payload: payload as object } : {}) });
    return { app, accounts, changed, lookups, call };
  }

  it('sets, shows and clears a device’s own username, falling back to the bridge’s', async () => {
    const { accounts, changed, call } = await setup('david');
    expect((await call('GET')).json()).toEqual({ username: 'david', source: 'bridge' });

    const put = await call('PUT', { username: ' dana ' });
    expect(put.statusCode).toBe(200);
    expect(put.json()).toEqual({ username: 'Dana', source: 'device' });
    expect(accounts.username('tv1')).toBe('Dana');
    expect(changed).toEqual(['tv1']);
    expect((await call('GET')).json()).toEqual({ username: 'Dana', source: 'device' });

    expect((await call('DELETE')).statusCode).toBe(204);
    expect(accounts.username('tv1')).toBeUndefined();
    expect(changed).toEqual(['tv1', 'tv1']);
    expect((await call('GET')).json()).toEqual({ username: 'david', source: 'bridge' });
  });

  it('refuses bad and unknown usernames, unpaired callers, and says when Sleeper is down', async () => {
    const { accounts, changed, lookups, call } = await setup();
    expect((await call('GET')).json()).toEqual({ username: null, source: 'none' });
    expect((await call('GET', undefined, 'Bearer nope')).statusCode).toBe(401);
    expect((await call('PUT', { username: 'dana' }, 'Bearer nope')).statusCode).toBe(401);

    const slash = await call('PUT', { username: '../admin' });
    expect(slash.statusCode).toBe(400);
    expect(slash.json().error).toBe('bad_request');
    expect(lookups).toEqual([]);

    const unknown = await call('PUT', { username: 'nobody' });
    expect(unknown.statusCode).toBe(400);
    expect(unknown.json().error).toBe('unknown_user');

    const down = await call('PUT', { username: 'down' });
    expect(down.statusCode).toBe(503);
    expect(down.json().error).toBe('sleeper_unavailable');

    expect(accounts.username('tv1')).toBeUndefined();
    expect(changed).toEqual([]);
    // Clearing a username the device never set changes nothing.
    expect((await call('DELETE')).statusCode).toBe(204);
    expect(changed).toEqual([]);
  });
});
