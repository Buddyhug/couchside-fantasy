import type { FastifyInstance } from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import type { Db } from '../src/db/index.js';
import { DeviceSettingsStore, type Source } from '../src/device-settings.js';
import { Devices } from '../src/devices.js';
import { fakeYahooApi, leagueRoutes, memoryDb, PAIRING_CONFIG, pairedDevice, TEST_KEY, testClock, type YahooAnswer } from './helpers/bridge.js';

let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

/** A bridge with Yahoo set up and one paired device, Yahoo answering from the fixtures. */
async function bridge(routes: Record<string, YahooAnswer | YahooAnswer[]> = leagueRoutes()) {
  const clock = testClock();
  const db = memoryDb();
  const yahoo = fakeYahooApi(routes);
  const device = pairedDevice(db, clock.now, yahoo.fetch);
  app = await buildApp({ config: PAIRING_CONFIG, db, fetch: yahoo.fetch, now: clock.now });
  const auth = { authorization: `Bearer ${device.deviceToken}` };
  return { db, yahoo, clock, auth, ...device };
}

const SOURCE: Source = {
  id: 'home',
  label: 'Made-up IPTV',
  kind: 'm3u',
  badge: 'iptv',
  m3uUrl: 'http://iptv.example.com/get.php?username=made-up-user&password=made-up-pass&type=m3u_plus',
  xmltvUrl: 'http://iptv.example.com/xmltv.php?username=made-up-user&password=made-up-pass',
  maxStreams: 3,
  priority: 1,
  defaultDelaySec: 35,
};

function putSettings(auth: Record<string, string>, body: unknown) {
  return app!.inject({ method: 'PUT', url: '/device/settings', headers: auth, payload: body as Record<string, unknown> });
}

function storedRow(db: Db): Record<string, string> | undefined {
  return db.prepare('SELECT * FROM device_settings').get() as Record<string, string> | undefined;
}

describe('GET /leagues', () => {
  it("lists the device's leagues with their scoring and its own team", async () => {
    const { auth } = await bridge();
    const res = await app!.inject({ method: 'GET', url: '/leagues', headers: auth });
    expect(res.statusCode).toBe(200);
    expect(res.headers['cache-control']).toBe('no-store');
    expect(res.json()).toEqual([
      { leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: '½-PPR Superflex', myTeamId: '470.l.10001.t.3' },
      { leagueId: '470.l.20002', name: 'Made-up Work League', season: '2026', scoring: 'PPR', myTeamId: '470.l.20002.t.7' },
    ]);
  });

  it('turns away a request without a device token', async () => {
    const { yahoo } = await bridge();
    for (const headers of [{}, { authorization: 'Bearer made-up-wrong-token' }, { authorization: 'Basic abc' }]) {
      const res = await app!.inject({ method: 'GET', url: '/leagues', headers });
      expect(res.statusCode).toBe(401);
      expect(res.json()).toMatchObject({ error: 'unauthorized' });
    }
    expect(yahoo.calls).toHaveLength(0);
  });

  it('says what .env needs before Yahoo is set up', async () => {
    app = await buildApp({ config: { logLevel: 'silent' }, db: memoryDb(), verifyDeviceToken: () => ({ deviceId: 'tv-1' }) });
    const res = await app.inject({ method: 'GET', url: '/leagues', headers: { authorization: 'Bearer made-up-token' } });
    expect(res.statusCode).toBe(503);
    expect(res.json()).toEqual({
      error: 'yahoo_unavailable',
      message: "Yahoo isn't set up on this bridge yet. It needs PUBLIC_URL, TOKEN_ENCRYPTION_KEY, YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET in the bridge's .env file.",
    });
  });

  it('says to pair again once Yahoo has taken the sign-in back', async () => {
    const { db, auth, deviceId, yahoo } = await bridge();
    db.prepare('UPDATE yahoo_tokens SET needs_reauth = 1 WHERE device_id = ?').run(deviceId);
    const res = await app!.inject({ method: 'GET', url: '/leagues', headers: auth });
    expect(res.statusCode).toBe(403);
    expect(res.json()).toEqual({ error: 'yahoo_reauth_required', message: 'Yahoo signed this device out. Pair it again.' });
    expect(yahoo.calls).toHaveLength(0);
  });

  it('asks the TV to wait when Yahoo says slow down or is out, and passes on any other problem', async () => {
    const { auth } = await bridge({
      ...leagueRoutes(),
      'users;use_login=1/games;game_keys=nfl/teams': [{ status: 999, body: {} }, { status: 502, body: {} }, { status: 404, body: {} }],
    });
    const answers = [];
    for (let i = 0; i < 3; i++) {
      const res = await app!.inject({ method: 'GET', url: '/leagues', headers: auth });
      answers.push([res.statusCode, res.json<{ error: string }>().error, res.headers['retry-after']]);
    }
    expect(answers).toEqual([
      [503, 'yahoo_unavailable', '60'],
      [503, 'yahoo_unavailable', '30'],
      [502, 'yahoo_error', undefined],
    ]);
  });
});

describe('PUT /device/settings', () => {
  it('keeps the league, team and sources, the sources sealed', async () => {
    const { db, auth, deviceId } = await bridge();
    const res = await putSettings(auth, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3', sources: [SOURCE] });
    expect(res.statusCode).toBe(204);

    const row = storedRow(db)!;
    expect(row).toMatchObject({ device_id: deviceId, league_id: '470.l.10001', team_id: '470.l.10001.t.3' });
    expect(row.sources).toMatch(/^v1\./);
    for (const secret of ['made-up-user', 'made-up-pass', 'iptv.example.com']) expect(JSON.stringify(row)).not.toContain(secret);

    const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: Date.now });
    expect(settings.get(deviceId)).toEqual({ leagueId: '470.l.10001', teamId: '470.l.10001.t.3', sources: [SOURCE] });
  });

  it('keeps the sources it has when a change leaves them out, and clears them for an empty list', async () => {
    const { db, auth, deviceId } = await bridge();
    const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: Date.now });
    await putSettings(auth, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3', sources: [SOURCE] });

    expect((await putSettings(auth, { leagueId: '470.l.20002', teamId: '470.l.20002.t.7' })).statusCode).toBe(204);
    expect(settings.get(deviceId)).toEqual({ leagueId: '470.l.20002', teamId: '470.l.20002.t.7', sources: [SOURCE] });

    expect((await putSettings(auth, { leagueId: '470.l.20002', teamId: '470.l.20002.t.7', sources: [] })).statusCode).toBe(204);
    expect(settings.get(deviceId)?.sources).toEqual([]);
  });

  it("refuses a league the account isn't in, and a team from another league", async () => {
    const { db, auth } = await bridge();
    const league = await putSettings(auth, { leagueId: '470.l.30003', teamId: '470.l.30003.t.1' });
    expect(league.statusCode).toBe(400);
    expect(league.json()).toMatchObject({ error: 'unknown_league' });
    const team = await putSettings(auth, { leagueId: '470.l.10001', teamId: '470.l.20002.t.7' });
    expect(team.statusCode).toBe(400);
    expect(team.json()).toMatchObject({ error: 'unknown_team' });
    expect(storedRow(db)).toBeUndefined();
  });

  it('names a field that is wrong without repeating its value', async () => {
    const { auth, yahoo } = await bridge();
    const secret = 'ftp://made-up-user:made-up-pass@iptv.example.com/list.m3u';
    const res = await putSettings(auth, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3', sources: [{ ...SOURCE, m3uUrl: secret }] });
    expect(res.statusCode).toBe(400);
    expect(res.json()).toEqual({ error: 'bad_request', message: 'sources.0.m3uUrl: must be an http or https link' });

    const key = await putSettings(auth, { leagueId: '470.l.10001/../../x', teamId: '470.l.10001.t.3' });
    expect(key.json()).toEqual({ error: 'bad_request', message: 'leagueId: must be a Yahoo league key, such as 470.l.10001' });
    expect(yahoo.calls).toHaveLength(0);
  });

  it('turns away a request without a device token', async () => {
    await bridge();
    const res = await putSettings({}, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' });
    expect(res.statusCode).toBe(401);
  });

  it('accepts Sleeper league and team keys and rejects mismatched Sleeper teams', async () => {
    const db = memoryDb();
    const clock = testClock();
    const sleeperFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.endsWith('/user/david')) return new Response(JSON.stringify({ user_id: 'u1', username: 'david' }));
      if (url.endsWith('/state/nfl')) return new Response(JSON.stringify({ season: '2026', week: 14 }));
      if (url.includes('/user/u1/leagues/nfl/2026')) {
        return new Response(
          JSON.stringify([{ league_id: '987654', name: 'Sleeper Dynasty', season: '2026', scoring_settings: { rec: 0.5 }, roster_positions: ['QB', 'RB'] }]),
        );
      }
      if (url.includes('/league/987654/rosters')) {
        return new Response(JSON.stringify([{ roster_id: 4, owner_id: 'u1', players: [], starters: [] }]));
      }
      return new Response('not found', { status: 404 });
    };
    const device = new Devices(db, clock.now).add();
    app = await buildApp({
      config: { logLevel: 'silent', sleeperUsername: 'david', tokenEncryptionKey: TEST_KEY },
      db,
      fetch: sleeperFetch,
      now: clock.now,
    });
    const auth = { authorization: `Bearer ${device.deviceToken}` };

    const ok = await putSettings(auth, { leagueId: 'sleeper:987654', teamId: 'sleeper:987654.r.4' });
    expect(ok.statusCode).toBe(204);

    const mismatch = await putSettings(auth, { leagueId: 'sleeper:987654', teamId: 'sleeper:other.r.4' });
    expect(mismatch.statusCode).toBe(400);
    expect(mismatch.json()).toMatchObject({ error: 'unknown_team' });
  });
});

describe('followed teams (HANDOFF 4.10)', () => {
  const MAIN = { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' };
  const WORK = { leagueId: '470.l.20002', teamId: '470.l.20002.t.7' };

  function teams(auth: Record<string, string>) {
    return app!.inject({ method: 'GET', url: '/device/teams', headers: auth });
  }
  function addTeam(auth: Record<string, string>, body: unknown) {
    return app!.inject({ method: 'POST', url: '/device/teams', headers: auth, payload: body as Record<string, unknown> });
  }
  function removeTeam(auth: Record<string, string>, teamKey: string) {
    return app!.inject({ method: 'DELETE', url: `/device/teams/${encodeURIComponent(teamKey)}`, headers: auth });
  }

  it('lists no teams before the device picks one', async () => {
    const { auth } = await bridge();
    const res = await teams(auth);
    expect(res.statusCode).toBe(200);
    expect(res.json()).toEqual({ active: null, max: 8, teams: [] });
  });

  it('keeps every team PUT /device/settings has picked, the latest active', async () => {
    const { auth } = await bridge();
    await putSettings(auth, MAIN);
    await putSettings(auth, WORK);
    expect((await teams(auth)).json()).toEqual({
      active: WORK.teamId,
      max: 8,
      teams: [
        { teamKey: MAIN.teamId, ...MAIN },
        { teamKey: WORK.teamId, ...WORK },
      ],
    });
  });

  it('replaces the followed teams when PUT /device/settings lists them, and wants the active one among them', async () => {
    const { auth } = await bridge();
    await putSettings(auth, MAIN);
    expect((await putSettings(auth, { ...WORK, teams: [WORK] })).statusCode).toBe(204);
    expect((await teams(auth)).json().teams.map((t: { teamKey: string }) => t.teamKey)).toEqual([WORK.teamId]);

    const res = await putSettings(auth, { ...MAIN, teams: [WORK] });
    expect(res.statusCode).toBe(400);
    expect(res.json().message).toMatch(/active team/);
  });

  it('adds a team with POST, the first one active, and leaves the active one alone after', async () => {
    const { auth } = await bridge();
    const first = await addTeam(auth, MAIN);
    expect(first.statusCode).toBe(201);
    expect(first.json()).toMatchObject({ active: MAIN.teamId });
    const second = await addTeam(auth, WORK);
    expect(second.statusCode).toBe(201);
    expect(second.json()).toMatchObject({ active: MAIN.teamId, teams: [{ teamKey: MAIN.teamId }, { teamKey: WORK.teamId }] });
    expect((await addTeam(auth, WORK)).statusCode).toBe(200);
  });

  it("refuses to add a team in a league the account isn't in, or one that isn't a team key", async () => {
    const { auth } = await bridge();
    expect((await addTeam(auth, { leagueId: '470.l.30003', teamId: '470.l.30003.t.1' })).json()).toMatchObject({ error: 'unknown_league' });
    expect((await addTeam(auth, { leagueId: '470.l.10001', teamId: '470.l.20002.t.7' })).json()).toMatchObject({ error: 'unknown_team' });
    expect((await addTeam(auth, { leagueId: '470.l.10001', teamId: 'nope' })).statusCode).toBe(400);
  });

  it('follows at most 8 teams', async () => {
    const { db, auth, deviceId } = await bridge();
    const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: Date.now });
    settings.save(deviceId, { ...MAIN, teams: [1, 2, 3, 4, 5, 6, 7, 8].map((n) => ({ leagueId: MAIN.leagueId, teamId: `470.l.10001.t.${n}` })) });
    const add = await addTeam(auth, WORK);
    expect(add.statusCode).toBe(400);
    expect(add.json()).toMatchObject({ error: 'too_many_teams' });
    expect((await putSettings(auth, WORK)).json()).toMatchObject({ error: 'too_many_teams' });
    // Switching to a team it already follows is fine.
    expect((await putSettings(auth, { leagueId: MAIN.leagueId, teamId: '470.l.10001.t.5' })).statusCode).toBe(204);
  });

  it('removes a team, hands the active role to the first one left, and keeps the last one', async () => {
    const { auth } = await bridge();
    await addTeam(auth, MAIN);
    await addTeam(auth, WORK);
    expect((await removeTeam(auth, MAIN.teamId)).statusCode).toBe(204);
    expect((await teams(auth)).json()).toMatchObject({ active: WORK.teamId, teams: [{ teamKey: WORK.teamId }] });
    expect((await removeTeam(auth, WORK.teamId)).json()).toMatchObject({ error: 'last_team' });
    expect((await removeTeam(auth, MAIN.teamId)).statusCode).toBe(404);
  });

  it('turns away a request without a device token', async () => {
    await bridge();
    expect((await teams({})).statusCode).toBe(401);
    expect((await addTeam({}, MAIN)).statusCode).toBe(401);
    expect((await removeTeam({}, MAIN.teamId)).statusCode).toBe(401);
  });
});
