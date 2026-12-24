import type { AddressInfo } from 'node:net';
import { Writable } from 'node:stream';
import type { FastifyInstance } from 'fastify';
import WebSocket from 'ws';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { buildApp, type AppDeps } from '../src/app.js';
import type { Db } from '../src/db/index.js';
import { CODE_ALPHABET, CODE_LENGTH, MAX_OPEN_PAIRINGS, PAIRING_TTL_MS } from '../src/pairing/pairings.js';
import { YAHOO_TOKEN_URL } from '../src/yahoo/oauth.js';
import { YahooTokenStore } from '../src/yahoo/tokens.js';
import { fakeYahoo, fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, PAIRING_CONFIG, TEST_KEY, testClock, YAHOO_APP, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

type Started = { code: string; url: string; expiresAt: string; pairingToken: string };
type Message = Record<string, unknown>;
/** A WebSocket as a TV holds it. */
type Tv = { socket: WebSocket; next: () => Promise<Message>; closed: Promise<void> };

let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

/** A bridge with pairing set up, Yahoo answering with `answers`, listening on a free port. */
async function bridge(answers: YahooAnswer[] = [], deps: Partial<AppDeps> = {}) {
  let log = '';
  const logStream = new Writable({
    write(chunk, _encoding, done) {
      log += String(chunk);
      done();
    },
  });
  const db = memoryDb();
  const yahoo = fakeYahoo(...answers);
  app = await buildApp({ config: { ...PAIRING_CONFIG, logLevel: 'info' }, db, fetch: yahoo.fetch, logStream, ...deps });
  await app.listen({ host: '127.0.0.1', port: 0 });
  const { port } = app.server.address() as AddressInfo;
  return { db, yahoo, ws: `ws://127.0.0.1:${port}/ws`, log: () => log };
}

async function startPairing(): Promise<Started> {
  const res = await app!.inject({ method: 'POST', url: '/pair' });
  expect(res.statusCode).toBe(200);
  return res.json<Started>();
}

/** Opens the pairing link as a phone would. Returns the state Yahoo would come back with. */
async function openOnPhone(code: string): Promise<string> {
  const res = await app!.inject({ method: 'GET', url: `/pair/${code}` });
  expect(res.statusCode).toBe(302);
  return new URL(String(res.headers.location)).searchParams.get('state') ?? '';
}

/** Yahoo sending the phone back. */
function callback(query: string) {
  return app!.inject({ method: 'GET', url: `/oauth/yahoo/callback?${query}` });
}

/** Opens /ws with a token. Resolves with the socket, or the HTTP status the bridge refused it with. */
function connect(url: string, token: string): Promise<Tv | number> {
  return new Promise((resolve, reject) => {
    const socket = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
    const inbox: Message[] = [];
    const waiting: Array<(message: Message) => void> = [];
    socket.on('message', (data) => {
      const message = JSON.parse(String(data)) as Message;
      const take = waiting.shift();
      if (take) take(message);
      else inbox.push(message);
    });
    const closed = new Promise<void>((done) => socket.once('close', () => done()));
    const next = () => new Promise<Message>((take) => (inbox.length ? take(inbox.shift()!) : waiting.push(take)));
    socket.on('open', () => resolve({ socket, next, closed }));
    socket.on('unexpected-response', (_req, res) => {
      res.resume();
      resolve(res.statusCode ?? 0);
    });
    socket.on('error', reject);
  });
}

async function tv(url: string, token: string): Promise<Tv> {
  const opened = await connect(url, token);
  if (typeof opened === 'number') throw new Error(`expected an open socket, got HTTP ${opened}`);
  return opened;
}

function count(db: Db, table: string): number {
  return db.prepare(`SELECT count(*) FROM ${table}`).pluck().get() as number;
}

describe('POST /pair', () => {
  it('names what pairing still needs when .env lacks it', async () => {
    app = await buildApp({ config: { logLevel: 'silent', publicUrl: 'https://bridge.example.com' }, db: memoryDb() });
    const res = await app.inject({ method: 'POST', url: '/pair' });
    expect(res.statusCode).toBe(503);
    expect(res.json()).toEqual({
      error: 'pairing_unavailable',
      message: "Pairing isn't set up on this bridge yet. It needs TOKEN_ENCRYPTION_KEY, YAHOO_CLIENT_ID and YAHOO_CLIENT_SECRET in the bridge's .env file.",
    });
    expect((await app.inject({ method: 'GET', url: '/pair/ABCDEFGH' })).statusCode).toBe(503);
  });

  it('starts no pairing while PAIRING_LOCKED is on, and says how to unlock', async () => {
    const db = memoryDb();
    app = await buildApp({ config: { ...PAIRING_CONFIG, pairingLocked: true }, db });
    const res = await app.inject({ method: 'POST', url: '/pair' });
    expect(res.statusCode).toBe(403);
    expect(res.json()).toMatchObject({ error: 'pairing_locked' });
    expect(res.json<{ message: string }>().message).toContain('PAIRING_LOCKED=false');
    expect(db.prepare('SELECT COUNT(*) FROM pairings').pluck().get()).toBe(0);
  });

  it('gives the TV a code, a link for the QR code, an expiry and a pairing token', async () => {
    const clock = testClock();
    const { db } = await bridge([], { now: clock.now });
    const res = await app!.inject({ method: 'POST', url: '/pair' });
    const started = res.json<Started>();

    expect(res.headers['cache-control']).toBe('no-store');
    expect(started.code).toHaveLength(CODE_LENGTH);
    expect([...started.code].every((c) => CODE_ALPHABET.includes(c))).toBe(true);
    expect(started.url).toBe(`https://bridge.example.com/pair/${started.code}`);
    expect(started.expiresAt).toBe(new Date(clock.now() + PAIRING_TTL_MS).toISOString());
    expect(started.pairingToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(JSON.stringify(db.prepare('SELECT * FROM pairings').all())).not.toContain(started.pairingToken);
  });

  it('caps the pairings open at once, and expired ones stop counting', async () => {
    const clock = testClock();
    await bridge([], { now: clock.now });
    for (let i = 0; i < MAX_OPEN_PAIRINGS; i++) await startPairing();
    const refused = await app!.inject({ method: 'POST', url: '/pair' });
    expect(refused.statusCode).toBe(429);
    expect(refused.json()).toMatchObject({ error: 'rate_limited' });

    clock.advance(PAIRING_TTL_MS);
    await startPairing();
  });
});

describe('the phone', () => {
  it("goes from the pairing link to Yahoo's sign-in, however the code is typed", async () => {
    await bridge();
    const { code } = await startPairing();
    const typed = `${code.slice(0, 4)}-${code.slice(4)}`.toLowerCase();
    const res = await app!.inject({ method: 'GET', url: `/pair/${typed}` });

    expect(res.statusCode).toBe(302);
    expect(res.headers['referrer-policy']).toBe('no-referrer');
    const signIn = new URL(String(res.headers.location));
    expect(`${signIn.origin}${signIn.pathname}`).toBe('https://api.login.yahoo.com/oauth2/request_auth');
    expect(signIn.searchParams.get('client_id')).toBe('made-up-client-id');
    expect(signIn.searchParams.get('redirect_uri')).toBe('https://bridge.example.com/oauth/yahoo/callback');
    expect(signIn.searchParams.get('state')).toMatch(/^[A-Za-z0-9_-]{43}$/);
  });

  it('is told when a code is unknown or expired', async () => {
    const clock = testClock();
    await bridge([], { now: clock.now });
    const unknown = await app!.inject({ method: 'GET', url: '/pair/ABCDEFGH' });
    expect(unknown.statusCode).toBe(404);
    expect(unknown.headers['content-type']).toBe('text/html; charset=utf-8');
    expect(unknown.body).toContain('This code has expired or was already used.');

    const { code } = await startPairing();
    clock.advance(PAIRING_TTL_MS);
    expect((await app!.inject({ method: 'GET', url: `/pair/${code}` })).statusCode).toBe(404);
  });

  it('can type the code at /pair', async () => {
    await bridge();
    const form = await app!.inject({ method: 'GET', url: '/pair' });
    expect(form.statusCode).toBe(200);
    expect(form.body).toContain('<form method="get">');

    const typed = await app!.inject({ method: 'GET', url: '/pair?code=abcd-efgh' });
    expect(typed.statusCode).toBe(302);
    expect(typed.headers.location).toBe('pair/ABCDEFGH');

    const wrong = await app!.inject({ method: 'GET', url: '/pair?code=%3Cb%3Ehello' });
    expect(wrong.statusCode).toBe(400);
    expect(wrong.body).toContain("That isn&#39;t the TV&#39;s code.");
    expect(wrong.body).not.toContain('<b>');
  });
});

describe('pairing', () => {
  it('pairs a TV end to end, with the Yahoo tokens sealed', async () => {
    const { db, yahoo, ws } = await bridge([{ body: yahooFixture('oauth-token') }]);
    const started = await startPairing();
    const waiting = await tv(ws, started.pairingToken);

    const state = await openOnPhone(started.code);
    const done = await callback(`code=made-up-auth-code&state=${state}`);
    expect(done.statusCode).toBe(200);
    expect(done.body).toContain('Your TV is signed in to Yahoo.');

    expect(yahoo.calls).toHaveLength(1);
    expect(yahoo.calls[0]!.url).toBe(YAHOO_TOKEN_URL);
    expect(yahoo.calls[0]!.form.get('code')).toBe('made-up-auth-code');

    const paired = await waiting.next();
    expect(paired).toMatchObject({ t: 'paired', v: 1 });
    await waiting.closed;
    const deviceToken = String(paired.deviceToken);

    // From now on the TV connects as a device, and the pairing token is done with.
    const device = await tv(ws, deviceToken);
    expect(await connect(ws, started.pairingToken)).toBe(401);
    device.socket.close();

    expect(count(db, 'pairings')).toBe(0);
    const row = db.prepare('SELECT d.id, d.token_hash, d.last_seen_at, y.* FROM devices d JOIN yahoo_tokens y ON y.device_id = d.id').get() as Record<string, string>;
    expect(row.last_seen_at).toBeTruthy();
    expect(row.yahoo_guid).toBe('MADEUPGUID1');
    for (const secret of [deviceToken, 'made-up-access-token-1', 'made-up-refresh-token-1']) expect(JSON.stringify(row)).not.toContain(secret);

    const store = new YahooTokenStore({ db, key: TEST_KEY, app: YAHOO_APP, fetch: yahoo.fetch, now: Date.now });
    expect(await store.accessToken(row.id!)).toBe('made-up-access-token-1');
  });

  it("gives a TV that wasn't listening its token when it connects", async () => {
    const { ws } = await bridge([{ body: yahooFixture('oauth-token') }]);
    const started = await startPairing();
    const state = await openOnPhone(started.code);
    expect((await callback(`code=made-up-auth-code&state=${state}`)).statusCode).toBe(200);

    const late = await tv(ws, started.pairingToken);
    const paired = await late.next();
    expect(paired).toMatchObject({ t: 'paired', v: 1 });
    await late.closed;
    (await tv(ws, String(paired.deviceToken))).socket.close();
  });

  it('finishes the pairing when the TV first uses its device token in a request', async () => {
    const yahoo = fakeYahooApi({ [YAHOO_TOKEN_URL]: { body: yahooFixture('oauth-token') }, ...leagueRoutes() });
    const { db, ws } = await bridge([], { fetch: yahoo.fetch });
    const started = await startPairing();
    const state = await openOnPhone(started.code);
    expect((await callback(`code=made-up-auth-code&state=${state}`)).statusCode).toBe(200);
    const waiting = await tv(ws, started.pairingToken);
    const paired = await waiting.next();
    await waiting.closed;
    expect(count(db, 'pairings')).toBe(1);

    const res = await app!.inject({ method: 'GET', url: '/leagues', headers: { authorization: `Bearer ${String(paired.deviceToken)}` } });
    expect(res.statusCode).toBe(200);
    expect(res.json<unknown[]>()).toHaveLength(2);
    expect(count(db, 'pairings')).toBe(0);
    expect(await connect(ws, started.pairingToken)).toBe(401);
  });

  it('ignores a callback with a state it never gave, or one already used', async () => {
    const { yahoo } = await bridge([{ body: yahooFixture('oauth-token') }]);
    expect((await callback('code=made-up-auth-code&state=made-up-state')).statusCode).toBe(410);
    expect(yahoo.calls).toHaveLength(0);

    const state = await openOnPhone((await startPairing()).code);
    expect((await callback(`code=made-up-auth-code&state=${state}`)).statusCode).toBe(200);
    expect((await callback(`code=made-up-auth-code&state=${state}`)).statusCode).toBe(410);
    expect(yahoo.calls).toHaveLength(1);
  });

  it('leaves the code working when the person says no on Yahoo', async () => {
    const { ws, yahoo } = await bridge();
    const started = await startPairing();
    const waiting = await tv(ws, started.pairingToken);
    const state = await openOnPhone(started.code);

    const res = await callback(`error=access_denied&state=${state}`);
    expect(res.statusCode).toBe(400);
    expect(res.body).toContain('Couchside wasn&#39;t allowed to read your leagues');
    expect(await waiting.next()).toMatchObject({ t: 'error', v: 1, code: 'pairing_failed' });
    expect(yahoo.calls).toHaveLength(0);

    await openOnPhone(started.code);
    waiting.socket.close();
  });

  it('tells the phone and the TV when Yahoo turns the sign-in down', async () => {
    const { db, ws } = await bridge([{ status: 401, body: yahooFixture('oauth-invalid-grant') }]);
    const started = await startPairing();
    const waiting = await tv(ws, started.pairingToken);
    const state = await openOnPhone(started.code);

    const res = await callback(`code=made-up-auth-code&state=${state}`);
    expect(res.statusCode).toBe(502);
    expect(res.body).toContain('Yahoo didn&#39;t accept that sign-in.');
    expect(await waiting.next()).toMatchObject({ t: 'error', code: 'pairing_failed' });
    expect(count(db, 'devices')).toBe(0);
    waiting.socket.close();
  });

  it("doesn't blame the bridge's Yahoo settings when the sign-in code expired or was used", async () => {
    const { db } = await bridge([{ status: 400, body: yahooFixture('oauth-invalid-authorization-code') }]);
    const started = await startPairing();
    const state = await openOnPhone(started.code);

    const res = await callback(`code=made-up-auth-code&state=${state}`);
    expect(res.statusCode).toBe(502);
    expect(res.body).toContain('Yahoo didn&#39;t accept that sign-in.');
    expect(res.body).not.toContain('Yahoo settings');
    expect(count(db, 'devices')).toBe(0);
  });

  it("tells whoever runs the bridge to check its Yahoo settings when Yahoo doesn't know the app", async () => {
    await bridge([{ status: 400, body: yahooFixture('oauth-invalid-consumer-key') }]);
    const started = await startPairing();
    const state = await openOnPhone(started.code);

    const res = await callback(`code=made-up-auth-code&state=${state}`);
    expect(res.statusCode).toBe(502);
    expect(res.body).toContain('Whoever runs the bridge should check its Yahoo settings.');
  });

  it('tells the TV when its code expires', async () => {
    const { ws } = await bridge([], { pairingTtlMs: 300 });
    const waiting = await tv(ws, (await startPairing()).pairingToken);
    expect(await waiting.next()).toMatchObject({ t: 'error', v: 1, code: 'pairing_expired' });
    await waiting.closed;
  });

  it('drops a device whose TV never came for its token', async () => {
    const clock = testClock();
    const { db } = await bridge([{ body: yahooFixture('oauth-token') }], { now: clock.now });
    const state = await openOnPhone((await startPairing()).code);
    expect((await callback(`code=made-up-auth-code&state=${state}`)).statusCode).toBe(200);
    expect(count(db, 'devices')).toBe(1);

    clock.advance(PAIRING_TTL_MS);
    await startPairing();
    expect(count(db, 'devices')).toBe(0);
    expect(count(db, 'yahoo_tokens')).toBe(0);
  });

  it('keeps codes, states, tokens and the secret out of the logs', async () => {
    const { ws, log } = await bridge([{ body: yahooFixture('oauth-token') }]);
    const started = await startPairing();
    const waiting = await tv(ws, started.pairingToken);
    const state = await openOnPhone(started.code);
    await app!.inject({ method: 'GET', url: `/pair?code=${started.code}` });
    await callback(`code=made-up-auth-code&state=${state}`);
    const paired = await waiting.next();
    await app!.close();
    app = undefined;

    const logged = log();
    expect(logged).toContain('"url":"/pair/:code"');
    expect(logged).toContain('"url":"/oauth/yahoo/callback"');
    expect(logged).toContain('pairing finished');
    const secrets = [started.code, state, started.pairingToken, String(paired.deviceToken), 'made-up-auth-code', 'made-up-client-secret', 'made-up-access-token-1', 'made-up-refresh-token-1'];
    for (const secret of secrets) expect(logged).not.toContain(secret);
  });
});

describe('a paired TV allowing new devices', () => {
  const auth = (token: string) => ({ authorization: `Bearer ${token}` });

  /** A bridge whose Yahoo always signs in, with one TV paired, connected, and able to ask "Let this device pair?". */
  async function withApprover(config: Partial<AppDeps['config']> = {}) {
    const yahoo = fakeYahooApi({ [YAHOO_TOKEN_URL]: { body: yahooFixture('oauth-token') }, ...leagueRoutes() });
    const made = await bridge([], { fetch: yahoo.fetch, config: { ...PAIRING_CONFIG, ...config } });
    const first = await startPairing();
    const state = await openOnPhone(first.code);
    const done = await callback(`code=made-up-auth-code&state=${state}`);
    expect(done.body).toContain('Your TV is signed in to Yahoo.');
    const waiting = await tv(made.ws, first.pairingToken);
    const token = String((await waiting.next()).deviceToken);
    const approver = await tv(made.ws, token);
    approver.socket.send(JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: 'test', approvals: true }));
    // The bridge has read the hello once it answers a later message.
    await until(approver, 'snapshot');
    await vi.waitFor(() => expect(made.db.prepare('SELECT approves FROM devices').pluck().get()).toBe(1));
    return { ...made, approver, token };
  }

  /** The next message of a kind, skipping the rest. */
  async function until(from: Tv, t: string): Promise<Message> {
    for (;;) {
      const message = await from.next();
      if (message.t === t) return message;
    }
  }

  /** A second device, as far as the phone's sign-in. */
  async function secondDevice(ws: string, headers: Record<string, string> = {}) {
    const res = await app!.inject({ method: 'POST', url: '/pair', headers });
    expect(res.statusCode).toBe(200);
    const started = res.json<Started>();
    const waiting = await tv(ws, started.pairingToken);
    const state = await openOnPhone(started.code);
    const page = await callback(`code=made-up-auth-code&state=${state}`);
    expect(page.statusCode).toBe(200);
    return { started, waiting, page };
  }

  it('holds a new device until the paired TV says yes', async () => {
    const { db, ws, approver, token } = await withApprover();
    const { started, waiting, page } = await secondDevice(ws);
    expect(page.body).toContain('One more step');
    expect(page.body).toContain(`${started.code.slice(0, 4)} ${started.code.slice(4)}`);
    expect(await waiting.next()).toEqual({ t: 'pair.waiting', v: 1 });

    const asked = await until(approver, 'pair.requests');
    const requests = asked.requests as Array<{ id: string; code: string; expiresAt: string }>;
    expect(requests).toEqual([{ id: expect.any(String), code: started.code, expiresAt: started.expiresAt }]);

    // Until the yes, even a TV that connects again with the pairing token gets nothing.
    const again = await tv(ws, started.pairingToken);
    let heard = false;
    again.socket.once('message', () => (heard = true));
    await new Promise((r) => setTimeout(r, 50));
    expect(heard).toBe(false);

    const url = `/pair/requests/${requests[0]!.id}`;
    expect((await app!.inject({ method: 'POST', url, payload: { allow: true } })).statusCode).toBe(401);
    expect((await app!.inject({ method: 'POST', url, headers: auth(token), payload: {} })).statusCode).toBe(400);
    const yes = await app!.inject({ method: 'POST', url, headers: auth(token), payload: { allow: true } });
    expect(yes.statusCode).toBe(200);

    const paired = await waiting.next();
    expect(paired).toMatchObject({ t: 'paired', v: 1 });
    expect(await again.next()).toMatchObject({ t: 'paired' });
    expect((await until(approver, 'pair.requests')).requests).toEqual([]);
    (await tv(ws, String(paired.deviceToken))).socket.close();
    expect(count(db, 'devices')).toBe(2);
    // Answered already: a second answer finds nothing.
    expect((await app!.inject({ method: 'POST', url, headers: auth(token), payload: { allow: false } })).statusCode).toBe(404);
    approver.socket.close();
  });

  it('forgets a device the paired TV says no to, with its Yahoo sign-in', async () => {
    const { db, ws, approver, token } = await withApprover();
    const { waiting } = await secondDevice(ws);
    await waiting.next();
    const asked = await until(approver, 'pair.requests');
    const id = (asked.requests as Array<{ id: string }>)[0]!.id;
    expect(count(db, 'yahoo_tokens')).toBe(2);

    const no = await app!.inject({ method: 'POST', url: `/pair/requests/${id}`, headers: auth(token), payload: { allow: false } });
    expect(no.statusCode).toBe(200);
    expect(await waiting.next()).toMatchObject({ t: 'error', code: 'pairing_denied' });
    await waiting.closed;
    expect(count(db, 'devices')).toBe(1);
    expect(count(db, 'yahoo_tokens')).toBe(1);
    expect(count(db, 'pairings')).toBe(0);
    approver.socket.close();
  });

  it('shows a TV that connects later what is still waiting', async () => {
    const { ws, approver, token } = await withApprover();
    const { started } = await secondDevice(ws);
    const other = await tv(ws, token);
    other.socket.send(JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: 'test', approvals: true }));
    expect((await until(other, 'pair.requests')).requests).toMatchObject([{ code: started.code }]);
    other.socket.close();
    approver.socket.close();
  });

  it('asks nobody when a paired TV pairs again, even on a locked bridge', async () => {
    const { ws, approver, token } = await withApprover();
    const { waiting, page } = await secondDevice(ws, auth(token));
    expect(page.body).toContain('Your TV is signed in to Yahoo.');
    expect(await waiting.next()).toMatchObject({ t: 'paired' });
    approver.socket.close();
    await app!.close();

    const yahoo = fakeYahooApi({ [YAHOO_TOKEN_URL]: { body: yahooFixture('oauth-token') }, ...leagueRoutes() });
    const locked = await bridge([], { fetch: yahoo.fetch, config: { ...PAIRING_CONFIG, pairingLocked: true } });
    const mine = pairedDevice(locked.db, Date.now, yahoo.fetch);
    expect((await app!.inject({ method: 'POST', url: '/pair' })).statusCode).toBe(403);
    expect((await app!.inject({ method: 'POST', url: '/pair', headers: auth('not-a-device-token') })).statusCode).toBe(403);
    expect(await (await secondDevice(locked.ws, auth(mine.deviceToken))).waiting.next()).toMatchObject({ t: 'paired' });
  });

  it('asks nobody with PAIRING_APPROVAL=false, or once the asking TV has been gone a month', async () => {
    const off = await withApprover({ pairingApproval: false });
    expect(await (await secondDevice(off.ws)).waiting.next()).toMatchObject({ t: 'paired' });
    off.approver.socket.close();
    await app!.close();

    const gone = await withApprover();
    gone.approver.socket.close();
    gone.db.prepare('UPDATE devices SET last_seen_at = ?').run(new Date(Date.now() - 31 * 24 * 60 * 60_000).toISOString());
    expect(await (await secondDevice(gone.ws)).waiting.next()).toMatchObject({ t: 'paired' });
  });
});
