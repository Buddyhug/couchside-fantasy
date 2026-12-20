import { readFileSync } from 'node:fs';
import Fastify from 'fastify';
import { describe, expect, it } from 'vitest';
import { EspnLeagueStore } from '../src/espn/accounts.js';
import { EspnLeagues } from '../src/espn/adapter.js';
import { EspnApiError, EspnFantasyApi, type EspnLeague } from '../src/espn/api.js';
import { cookieHeader, EspnCookieStore, espnCookiesSchema, type EspnCookies } from '../src/espn/cookies.js';
import { registerEspnRoutes } from '../src/espn/routes.js';
import { espnProvider } from '../src/providers/adapters.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb, TEST_KEY } from './helpers/bridge.js';

/** Private ESPN leagues: a device's espn_s2/SWID, sealed, sent only on its own reads (docs/bridge-api.md, ESPN leagues). */

/** Made up, in the shape of ESPN's cookies. Not a real sign-in. */
const COOKIES: EspnCookies = {
  espnS2: 'AEBmadeUpEspnS2Value%2Bnot%2Freal%3DAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA',
  swid: '{0A1B2C3D-4E5F-4A6B-8C7D-9E0F1A2B3C4D}',
};

const fixture = (name: string): EspnLeague => JSON.parse(readFileSync(new URL(`./fixtures/espn/${name}.json`, import.meta.url), 'utf8')) as EspnLeague;

/** The fixture league during week 13, with team 2 managed by the made-up SWID above. */
function privateLeague(): EspnLeague {
  const league = fixture('league-2018');
  league.scoringPeriodId = 13;
  league.status = { ...league.status, currentMatchupPeriod: 13 };
  const team = league.teams!.find((t) => t.id === 2)!;
  team.owners = [COOKIES.swid];
  team.primaryOwner = COOKIES.swid;
  return league;
}

/** ESPN as a private league answers it: only with the right cookies. */
function fakeEspn() {
  const calls: { cookies: EspnCookies | undefined }[] = [];
  const api = {
    league: async (_season: string, _leagueId: string, cookies?: EspnCookies) => {
      calls.push({ cookies });
      if (!cookies) throw new EspnApiError('This ESPN league is private.', 'private', 401);
      if (cookies.swid !== COOKIES.swid) throw new EspnApiError('turned down', 'denied', 401);
      return privateLeague();
    },
    boxscores: async (_s: string, _l: string, _w: number, _p: number, cookies?: EspnCookies) => {
      calls.push({ cookies });
      if (!cookies) throw new EspnApiError('This ESPN league is private.', 'private', 401);
      return fixture('boxscore-2018-week13');
    },
  };
  return { api, calls };
}

function stores() {
  const db = memoryDb();
  for (const id of ['tv1', 'tv2']) db.prepare('INSERT INTO devices (id, token_hash, created_at) VALUES (?, ?, ?)').run(id, `hash-${id}`, '2026-12-20T12:00:00Z');
  const now = () => Date.parse('2026-12-20T12:00:00Z');
  return { db, now, cookies: new EspnCookieStore({ db, key: TEST_KEY, now }), leagues: new EspnLeagueStore({ db, now }) };
}

describe('ESPN cookies', () => {
  it('accepts what a browser shows, keeps SWID in braces and upper case, and refuses what could break a header', () => {
    expect(espnCookiesSchema.parse({ espnS2: ` ${COOKIES.espnS2} `, swid: '0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d' })).toEqual(COOKIES);
    expect(espnCookiesSchema.safeParse({ espnS2: `${COOKIES.espnS2}; other=1`, swid: COOKIES.swid }).success).toBe(false);
    expect(espnCookiesSchema.safeParse({ espnS2: 'short', swid: COOKIES.swid }).success).toBe(false);
    expect(espnCookiesSchema.safeParse({ espnS2: COOKIES.espnS2, swid: 'not-a-guid' }).success).toBe(false);
    expect(cookieHeader(COOKIES)).toBe(`espn_s2=${COOKIES.espnS2}; SWID=${COOKIES.swid}`);
  });

  it('keeps them sealed: nothing in the database reads as the values, and another key opens nothing', () => {
    const { db, now, cookies } = stores();
    cookies.save('tv1', COOKIES);
    expect(cookies.get('tv1')).toEqual(COOKIES);
    expect(cookies.updatedAt('tv1')).toBe('2026-12-20T12:00:00.000Z');
    const row = JSON.stringify(db.prepare('SELECT * FROM espn_cookies').all());
    expect(row).not.toContain(COOKIES.espnS2);
    expect(row).not.toContain(COOKIES.swid.slice(1, 9));
    // A sealed value is tied to its device: copied to another device's row, it won't open.
    db.prepare('INSERT INTO espn_cookies (device_id, espn_s2, swid, updated_at) SELECT ?, espn_s2, swid, updated_at FROM espn_cookies WHERE device_id = ?').run('tv2', 'tv1');
    expect(cookies.get('tv2')).toBeUndefined();
    expect(new EspnCookieStore({ db, key: Buffer.alloc(32, 9), now }).get('tv1')).toBeUndefined();
    expect(cookies.remove('tv1')).toBe(true);
    expect(cookies.get('tv1')).toBeUndefined();
  });

  it('go in the Cookie header only, and a 401 with them means ESPN turned them down', async () => {
    const seen: { url: string; headers: Record<string, string> }[] = [];
    const fetch: Fetch = async (input, init) => {
      seen.push({ url: String(input), headers: (init?.headers ?? {}) as Record<string, string> });
      return new Response('{}', { status: 401 });
    };
    const api = new EspnFantasyApi(fetch);
    await expect(api.league('2026', '368876', COOKIES)).rejects.toMatchObject({ reason: 'denied' });
    await expect(api.boxscores('2026', '368876', 13, 13, COOKIES)).rejects.toMatchObject({ reason: 'denied' });
    await expect(api.league('2026', '368876')).rejects.toMatchObject({ reason: 'private' });
    expect(seen[0]!.headers.Cookie).toBe(cookieHeader(COOKIES));
    expect(seen[1]!.headers.Cookie).toBe(cookieHeader(COOKIES));
    expect(seen[2]!.headers.Cookie).toBeUndefined();
    for (const { url } of seen) expect(url).not.toContain('espn_s2');
  });
});

describe('a private league', () => {
  it('is read with the device’s cookies, and never shown to a device without them from another’s read', async () => {
    const { cookies, leagues } = stores();
    cookies.save('tv1', COOKIES);
    leagues.save('tv1', '368876', 2);
    leagues.save('tv2', '368876', 2);
    const { api, calls } = fakeEspn();
    const espn = new EspnLeagues({ api, follows: (d) => leagues.list(d), cookiesFor: (d) => cookies.get(d), now: () => Date.parse('2018-12-02T20:00:00Z') });

    expect((await espn.leagues('tv1')).map((l) => l.leagueId)).toEqual(['espn:368876']);
    expect(await espn.scoreboard('tv1', 'espn:368876', 'espn:368876.t.2')).toMatchObject({ me: { points: 151.8 } });
    expect(calls.every((c) => c.cookies?.swid === COOKIES.swid)).toBe(true);

    // tv2 has no cookies: tv1's kept read isn't handed to it.
    await expect(espn.leagues('tv2')).rejects.toMatchObject({ reason: 'private' });
    await expect(espn.scoreboard('tv2', 'espn:368876', 'espn:368876.t.2')).rejects.toMatchObject({ reason: 'private' });
    await expect(espn.read('368876')).rejects.toMatchObject({ reason: 'private' });
  });

  it('makes the provider report turned-down cookies, so the device hears it', () => {
    const { api } = fakeEspn();
    const provider = espnProvider(new EspnLeagues({ api, follows: () => [] }));
    expect(provider.mustReport?.(new EspnApiError('turned down', 'denied', 401))).toBe(true);
  });
});

describe('GET, PUT and DELETE /device/espn/cookies', () => {
  async function setup(bridgeCookies?: EspnCookies) {
    const { cookies, leagues } = stores();
    const { api } = fakeEspn();
    const cookiesFor = (d: string) => cookies.get(d) ?? bridgeCookies;
    const espn = new EspnLeagues({ api, follows: (d) => leagues.list(d), cookiesFor, now: () => Date.parse('2018-12-02T20:00:00Z') });
    const app = Fastify();
    const changed: string[] = [];
    registerEspnRoutes(app, {
      authenticate: (req) => (req.headers.authorization === 'Bearer tv1' ? 'tv1' : null),
      store: leagues,
      cookies,
      cookiesFor,
      bridgeCookies: Boolean(bridgeCookies),
      read: (leagueId, deviceId) => espn.read(leagueId, deviceId),
      onChanged: (deviceId) => changed.push(deviceId),
    });
    await app.ready();
    const call = (method: 'GET' | 'PUT' | 'DELETE', url: string, payload?: unknown, auth = 'Bearer tv1') =>
      app.inject({ method, url, headers: { authorization: auth }, ...(payload ? { payload: payload as object } : {}) });
    return { cookies, leagues, changed, call };
  }

  it('keeps a device’s cookies without ever sending them back, then opens its private league', async () => {
    const { cookies, leagues, changed, call } = await setup();
    expect((await call('GET', '/device/espn/cookies')).json()).toEqual({ set: false, source: 'none', updatedAt: null });
    const before = await call('GET', '/device/espn/teams?league=368876');
    expect(before.statusCode).toBe(403);
    expect(before.json().error).toBe('espn_private');

    const put = await call('PUT', '/device/espn/cookies', COOKIES);
    expect(put.statusCode).toBe(200);
    expect(put.json()).toEqual({ set: true, source: 'device', updatedAt: '2026-12-20T12:00:00.000Z' });
    expect(put.body).not.toContain(COOKIES.espnS2);
    expect(changed).toEqual(['tv1']);
    expect(cookies.get('tv1')).toEqual(COOKIES);

    const teams = await call('GET', '/device/espn/teams?league=368876');
    expect(teams.statusCode).toBe(200);
    // ESPN's members are SWIDs, so the device's own team is known.
    expect(teams.json().teams.filter((t: { mine: boolean }) => t.mine).map((t: { team: number }) => t.team)).toEqual([2]);
    expect(teams.body).not.toContain(COOKIES.espnS2);
    expect((await call('PUT', '/device/espn', { league: '368876', team: 2 })).statusCode).toBe(200);
    expect(leagues.list('tv1')).toEqual([{ leagueId: '368876', teamId: 2 }]);

    expect((await call('DELETE', '/device/espn/cookies')).statusCode).toBe(204);
    expect(cookies.get('tv1')).toBeUndefined();
    expect((await call('GET', '/device/espn')).json().leagues[0].problem).toBe('espn_private');
  });

  it('refuses unpaired callers and malformed cookies, naming the field and never the value', async () => {
    const { cookies, call } = await setup();
    expect((await call('PUT', '/device/espn/cookies', COOKIES, 'Bearer nope')).statusCode).toBe(401);
    expect((await call('GET', '/device/espn/cookies', undefined, 'Bearer nope')).statusCode).toBe(401);
    const bad = await call('PUT', '/device/espn/cookies', { espnS2: `${COOKIES.espnS2};x`, swid: COOKIES.swid });
    expect(bad.statusCode).toBe(400);
    expect(bad.json().message).toContain('espn_s2');
    expect(bad.body).not.toContain(COOKIES.espnS2);
    expect((await call('PUT', '/device/espn/cookies', { espnS2: COOKIES.espnS2 })).statusCode).toBe(400);
    expect(cookies.get('tv1')).toBeUndefined();
  });

  it('uses the bridge’s cookies from .env for a device without its own, and the device’s own over them', async () => {
    const { cookies, call } = await setup(COOKIES);
    expect((await call('GET', '/device/espn/cookies')).json()).toEqual({ set: true, source: 'bridge', updatedAt: null });
    const teams = await call('GET', '/device/espn/teams?league=368876');
    expect(teams.statusCode).toBe(200);
    expect(teams.json().teams.find((t: { mine: boolean }) => t.mine).team).toBe(2);
    // The device's own cookies win, even when ESPN turns them down.
    await call('PUT', '/device/espn/cookies', { ...COOKIES, swid: '{11111111-2222-4333-8444-555555555555}' });
    expect((await call('GET', '/device/espn/teams?league=368876')).json().error).toBe('espn_denied');
    // Clearing them goes back to the bridge's.
    await call('DELETE', '/device/espn/cookies');
    expect(cookies.get('tv1')).toBeUndefined();
    expect((await call('GET', '/device/espn/cookies')).json().source).toBe('bridge');
  });

  it('says when ESPN turns down the device’s cookies', async () => {
    const { call } = await setup();
    await call('PUT', '/device/espn/cookies', { ...COOKIES, swid: '{11111111-2222-4333-8444-555555555555}' });
    const denied = await call('GET', '/device/espn/teams?league=368876');
    expect(denied.statusCode).toBe(403);
    expect(denied.json()).toMatchObject({ error: 'espn_denied', message: expect.stringContaining('expired') });
  });
});
