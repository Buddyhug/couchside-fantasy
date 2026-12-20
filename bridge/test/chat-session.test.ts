import type { AddressInfo } from 'node:net';
import { afterEach, describe, expect, it } from 'vitest';
import WebSocket from 'ws';
import { buildApp } from '../src/app.js';
import { CHAT_COOKIE_NAME, ChatSessionManager } from '../src/chat/session.js';
import { DeviceSettingsStore } from '../src/device-settings.js';
import { memoryDb, PAIRING_CONFIG, pairedDevice, TEST_KEY, testClock } from './helpers/bridge.js';

let closeApp: (() => Promise<void>) | undefined;

afterEach(async () => {
  await closeApp?.();
  closeApp = undefined;
});

function nextMessage(ws: WebSocket): Promise<Record<string, unknown>> {
  return new Promise((resolve, reject) => {
    ws.once('message', (data) => resolve(JSON.parse(data.toString()) as Record<string, unknown>));
    ws.once('error', reject);
  });
}

describe('Chat session cookies & Yahoo /chat sign-in', () => {
  it('signs, verifies, and rejects tampered or expired cookies', () => {
    let now = 1_700_000_000_000;
    const mgr = new ChatSessionManager('a-very-strong-session-secret-at-least-32-chars', () => now);
    const tok = mgr.sign({ leagueId: '470.l.10001', teamId: '470.l.10001.t.4', teamName: 'Chuckles', userId: '470.l.10001.t.4' }, 60_000);

    expect(mgr.verify(tok)).toMatchObject({ leagueId: '470.l.10001', teamId: '470.l.10001.t.4', teamName: 'Chuckles' });
    expect(mgr.verify(`${tok}x`)).toBeNull();
    expect(mgr.verifyCookieHeader(`other=1; ${CHAT_COOKIE_NAME}=${tok}`)).toMatchObject({ teamName: 'Chuckles' });

    now += 61_000;
    expect(mgr.verify(tok)).toBeNull();
  });

  it('signs in verified leaguemates via Yahoo OAuth, blocks outsiders, and forbids TV Remote over chat cookie WS', async () => {
    const clock = testClock();
    const db = memoryDb();
    const owner = pairedDevice(db, clock.now, globalThis.fetch);
    const settingsStore = new DeviceSettingsStore({ db, key: TEST_KEY, now: clock.now });
    settingsStore.save(owner.deviceId, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' });

    let returnedTeamKey = '470.l.10001.t.5';
    let returnedTeamName = 'Mike Blitz';
    const mockFetch: typeof fetch = async (input) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (url.includes('/oauth2/get_token')) {
        return new Response(
          JSON.stringify({ access_token: 'acc-1', refresh_token: 'ref-1', expires_in: 3600, xoauth_yahoo_guid: 'guid-1' }),
          { status: 200, headers: { 'content-type': 'application/json' } },
        );
      }
      if (url.includes('/games;game_keys=nfl/teams')) {
        return new Response(
          JSON.stringify({
            fantasy_content: {
              users: {
                count: 1,
                '0': {
                  user: [
                    { guid: 'guid-1' },
                    {
                      games: {
                        count: 1,
                        '0': {
                          game: [
                            { game_key: '470' },
                            {
                              teams: {
                                count: 1,
                                '0': { team: [[{ team_key: returnedTeamKey }, { name: returnedTeamName }]] },
                              },
                            },
                          ],
                        },
                      },
                    },
                  ],
                },
              },
            },
          }),
          { status: 200, headers: { 'content-type': 'application/json' } },
        );
      }
      return new Response('not found', { status: 404 });
    };

    const app = await buildApp({
      config: { ...PAIRING_CONFIG, sessionSecret: 'test-session-secret-that-is-over-32-characters' },
      db,
      fetch: mockFetch,
      now: clock.now,
    });
    await app.listen({ host: '127.0.0.1', port: 0 });
    closeApp = async () => {
      await app.close();
      db.close();
    };
    const { port } = app.server.address() as AddressInfo;

    // 1) Outsider (not in 470.l.10001) gets 403.
    returnedTeamKey = '470.l.99999.t.1';
    returnedTeamName = 'Stranger';
    const loginOut = await app.inject({ method: 'GET', url: '/chat/login' });
    expect(loginOut.statusCode).toBe(302);
    const outState = new URL(loginOut.headers.location!).searchParams.get('state')!;
    const outCb = await app.inject({ method: 'GET', url: `/oauth/yahoo/callback?state=${encodeURIComponent(outState)}&code=abc` });
    expect(outCb.statusCode).toBe(403);

    // 2) Verified leaguemate in 470.l.10001 gets HttpOnly cookie & redirect to /chat.
    returnedTeamKey = '470.l.10001.t.5';
    returnedTeamName = 'Mike Blitz';
    const loginIn = await app.inject({ method: 'GET', url: '/chat/login' });
    const inState = new URL(loginIn.headers.location!).searchParams.get('state')!;
    const inCb = await app.inject({ method: 'GET', url: `/oauth/yahoo/callback?state=${encodeURIComponent(inState)}&code=xyz` });
    expect(inCb.statusCode).toBe(302);
    expect(inCb.headers.location).toBe('/chat');
    const setCookie = String(inCb.headers['set-cookie']);
    expect(setCookie).toContain(`${CHAT_COOKIE_NAME}=`);
    expect(setCookie).toContain('HttpOnly');
    const cookiePair = setCookie.split(';')[0]!;

    // 3) GET /chat/session verifies the cookie.
    const sessRes = await app.inject({ method: 'GET', url: '/chat/session', headers: { cookie: cookiePair } });
    expect(sessRes.statusCode).toBe(200);
    expect(sessRes.json()).toEqual({
      authenticated: true,
      role: 'member',
      leagueId: '470.l.10001',
      teamId: '470.l.10001.t.5',
      teamName: 'Mike Blitz',
    });

    // 4) Connect WebSocket with ONLY the cookie (no token in header or query).
    const chatWs = new WebSocket(`ws://127.0.0.1:${port}/ws`, { headers: { cookie: cookiePair } });
    const snap = await nextMessage(chatWs);
    expect(snap.t).toBe('snapshot');
    expect(snap.matchup).toBeNull();
    expect(snap.following).toEqual({ leagueId: '470.l.10001', teamId: '470.l.10001.t.5' });

    // 5) Chat message succeeds as verified Yahoo team.
    const chatPromise = nextMessage(chatWs);
    chatWs.send(JSON.stringify({ t: 'chat.send', v: 1, text: 'Let us go!' }));
    const chatMsg = await chatPromise;
    expect(chatMsg.t).toBe('chat');
    expect((chatMsg.message as { teamName: string; text: string }).teamName).toBe('Mike Blitz');

    // 6) TV Remote command is forbidden for leaguemate chat sessions.
    const errPromise = nextMessage(chatWs);
    chatWs.send(JSON.stringify({ t: 'remote.command', v: 1, action: 'tune_redzone' }));
    const errMsg = await errPromise;
    expect(errMsg).toMatchObject({ t: 'error', code: 'forbidden' });

    chatWs.close();

    // 7) Logout clears the cookie.
    const logout = await app.inject({ method: 'POST', url: '/chat/logout' });
    expect(logout.statusCode).toBe(204);
    expect(String(logout.headers['set-cookie'])).toContain('Max-Age=0');
  });
});
