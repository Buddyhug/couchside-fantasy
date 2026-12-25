import type { AddressInfo } from 'node:net';
import { fileURLToPath } from 'node:url';
import type { FastifyInstance } from 'fastify';
import WebSocket from 'ws';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { buildBridge } from '../src/app.js';
import type { Db } from '../src/db/index.js';
import { Devices } from '../src/devices.js';
import { Pairings } from '../src/pairing/pairings.js';
import { DEMO_LEAGUE_ID, DEMO_TEAM_ID, DemoLeague } from '../src/replay/demo-league.js';
import { Replay } from '../src/replay/player.js';
import { openRecording } from '../src/replay/recording.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { fakeYahoo, memoryDb, PAIRING_CONFIG } from './helpers/bridge.js';
import { fakeClock } from './helpers/espn.js';

/** Thursday's MIN @ NE, recorded on 10 Dec 2026 (test/fixtures/sundays/). */
const THURSDAY = fileURLToPath(new URL('./fixtures/sundays/2026-12-10.jsonl.br', import.meta.url));
/** Just before the game's first score, NE's field goal at 02:11:10 UTC. */
const BEFORE_FIRST_SCORE = Date.parse('2026-12-11T02:11:10.000Z');
const BY_HAND = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000 };
/** Reading the recording up to the first score takes a moment, more with the other test files running alongside. */
const SLOW = { timeout: 30_000 };

type Started = { code: string; url: string; expiresAt: string; pairingToken: string };
type Message = Record<string, any>;
type Tv = { socket: WebSocket; next: () => Promise<Message>; closed: Promise<void> };

let app: FastifyInstance | undefined;
let stopReplay: (() => Promise<unknown>) | undefined;

afterEach(async () => {
  await stopReplay?.();
  stopReplay = undefined;
  await app?.close();
  app = undefined;
});

/**
 * The bridge as `npm run dev -- --replay <Thursday> --demo-league` runs it, from just
 * before the first score and with no .env unless `config` says otherwise, listening on a
 * free port. The replay sleeps before each entry until the test wakes it.
 */
async function demoBridge(config: Parameters<typeof buildBridge>[0]['config'] = { logLevel: 'silent' }, fetch?: Fetch) {
  const clock = fakeClock(0);
  const asleep: { ms: number; wake: () => void }[] = [];
  const stop = new AbortController();
  const demo = new DemoLeague();
  const replay = new Replay(await openRecording(THURSDAY), {
    speed: 1,
    skipQuiet: false,
    from: BEFORE_FIRST_SCORE,
    signal: stop.signal,
    now: clock.now,
    sleep: (ms) => new Promise<void>((resolve) => asleep.push({ ms, wake: resolve })),
    observe: (games, at) => demo.observe(games, at),
  });
  const db = memoryDb();
  const built = await buildBridge({ config, db, fetch, liveNow: () => replay.now(), cadence: BY_HAND, demoLeague: demo });
  app = built.app;
  // As src/index.ts plays it.
  const run = replay.run(
    (games) => {
      built.live.setGames(games);
      void built.live.refresh();
    },
    () => void built.live.refresh(),
  );
  stopReplay = () => {
    stop.abort();
    for (const sleeper of asleep.splice(0)) sleeper.wake();
    return run;
  };
  await vi.waitFor(() => expect(asleep.length).toBeGreaterThan(0), { timeout: 20_000 });
  await app.listen({ host: '127.0.0.1', port: 0 });
  const { port } = app.server.address() as AddressInfo;
  return {
    db,
    ws: `ws://127.0.0.1:${port}/ws`,
    /** Moves the replay on to its next entry. */
    wake: () => {
      const next = asleep.shift();
      if (!next) throw new Error('the replay is not asleep');
      clock.advance(next.ms);
      next.wake();
    },
  };
}

/** Opens /ws with a token. Resolves with the socket, or the HTTP status the bridge refused it with. */
function connect(url: string, token: string): Promise<Tv | number> {
  return new Promise((resolve, reject) => {
    const socket = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
    const inbox: Message[] = [];
    const waiting: ((message: Message) => void)[] = [];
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

/** Pairs a TV as the demo does: the TV asks for a code, and the phone opens its link. Returns the device token. */
async function pairTv(ws: string): Promise<string> {
  const started = (await app!.inject({ method: 'POST', url: '/pair' })).json<Started>();
  expect((await app!.inject({ method: 'GET', url: `/pair/${started.code}` })).statusCode).toBe(200);
  const paired = await (await tv(ws, started.pairingToken)).next();
  return String(paired.deviceToken);
}

function count(db: Db, table: string): number {
  return db.prepare(`SELECT count(*) FROM ${table}`).pluck().get() as number;
}

describe('the demo league in replay (--demo-league)', () => {
  it('pairs a TV with no .env and no Yahoo: the phone opening the link is enough', SLOW, async () => {
    const { db, ws } = await demoBridge();
    // Without PUBLIC_URL, the link points where the TV reached the bridge.
    const res = await app!.inject({ method: 'POST', url: '/pair', headers: { host: '192.168.1.20:8787' } });
    expect(res.statusCode).toBe(200);
    const started = res.json<Started>();
    expect(started.url).toBe(`http://192.168.1.20:8787/pair/${started.code}`);
    const waiting = await tv(ws, started.pairingToken);

    const phone = await app!.inject({ method: 'GET', url: `/pair/${started.code.toLowerCase()}` });
    expect(phone.statusCode).toBe(200);
    expect(phone.body).toContain('Your TV is paired with this bridge.');
    expect(phone.body).toContain('made-up league');
    expect(phone.headers['referrer-policy']).toBe('no-referrer');
    expect(phone.headers['cache-control']).toBe('no-store');

    const paired = await waiting.next();
    expect(paired).toMatchObject({ t: 'paired', v: 1, deviceToken: expect.any(String) });
    await waiting.closed;
    // The link is used up, and there's no sign-in to come back from.
    expect((await app!.inject({ method: 'GET', url: `/pair/${started.code}` })).statusCode).toBe(404);
    expect((await app!.inject({ method: 'GET', url: '/oauth/yahoo/callback?state=made-up-state&code=made-up-code' })).statusCode).toBe(410);

    const device = await tv(ws, String(paired.deviceToken));
    expect(await device.next()).toMatchObject({
      t: 'snapshot',
      following: { leagueId: DEMO_LEAGUE_ID, teamId: DEMO_TEAM_ID },
      matchup: {
        week: 14,
        status: 'live',
        leagueName: 'Couchside Demo League',
        scoring: '½-PPR',
        me: { teamName: 'Couch Potatoes' },
        opp: { teamName: 'Taco <Tuesday> & Co' },
        playerProjections: false,
      },
    });
    expect(await connect(ws, started.pairingToken)).toBe(401);
    device.socket.close();
    expect(count(db, 'devices')).toBe(1);
    expect(count(db, 'yahoo_tokens')).toBe(0);
  });

  it('sends the TV each score as the replay plays it, well within 2 seconds (HANDOFF §7)', SLOW, async () => {
    const { ws, wake } = await demoBridge();
    const device = await tv(ws, await pairTv(ws));
    const snapshot = await device.next();
    // A quarter's yards for everyone, and 10 for each defense, which has allowed nothing yet.
    // Team points go out to a tenth, as with Yahoo's.
    expect([snapshot.matchup.me.points, snapshot.matchup.opp.points]).toEqual([23.2, 21.2]);
    expect(snapshot.matchup.winHistory.map((p: Message) => p.reason)).toEqual(['In progress']);

    const woke = performance.now();
    wake(); // NE's field goal
    const types: string[] = [];
    let message: Message;
    do {
      message = await device.next();
      types.push(message.t);
    } while (!(message.t === 'matchup' && message.matchup.me.points !== 23.2));
    expect(performance.now() - woke).toBeLessThan(2000);
    expect(types[0]).toBe('game');
    // Kit Ramos (NE) made it from 40 yards or more; the Vikings' defense has allowed 3.
    expect([message.matchup.me.points, message.matchup.opp.points]).toEqual([24.2, 21.2]);
    expect(message.matchup.winHistory.map((p: Message) => p.reason)).toEqual(['In progress', 'Ramos +4.0, Vikings −3.0']);
    device.socket.close();
  });

  it('has a paired TV allow the next one, as with Yahoo, and asks nobody with PAIRING_APPROVAL=false', SLOW, async () => {
    /** A demo bridge with one TV paired, connected, and able to ask "Let this device pair?". */
    async function withApprover(config: Parameters<typeof demoBridge>[0]) {
      const made = await demoBridge(config);
      const approver = await tv(made.ws, await pairTv(made.ws));
      approver.socket.send(JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: 'test', approvals: true }));
      await vi.waitFor(() => expect(made.db.prepare('SELECT approves FROM devices').pluck().get()).toBe(1));
      return { ...made, approver };
    }
    /** A second TV: it asks for a code, connects, and its phone opens the link. */
    async function secondTv(ws: string) {
      const started = (await app!.inject({ method: 'POST', url: '/pair' })).json<Started>();
      const waiting = await tv(ws, started.pairingToken);
      const page = await app!.inject({ method: 'GET', url: `/pair/${started.code}` });
      expect(page.statusCode).toBe(200);
      return { waiting, page };
    }

    const asked = await withApprover({ logLevel: 'silent' });
    const held = await secondTv(asked.ws);
    expect(held.page.body).toContain('One more step');
    expect(await held.waiting.next()).toEqual({ t: 'pair.waiting', v: 1 });
    held.waiting.socket.close();
    asked.approver.socket.close();
    await stopReplay!();
    stopReplay = undefined;
    await app!.close();

    // What that page says to do when no paired TV is around to answer.
    const off = await withApprover({ logLevel: 'silent', pairingApproval: false });
    const straight = await secondTv(off.ws);
    expect(straight.page.body).toContain('Your TV is paired with this bridge.');
    expect(await straight.waiting.next()).toMatchObject({ t: 'paired', v: 1, deviceToken: expect.any(String) });
    off.approver.socket.close();
    expect(count(off.db, 'devices')).toBe(2);
  });

  it('lists the demo league for the picker, and keeps no pick', SLOW, async () => {
    const { db, ws } = await demoBridge();
    const auth = { authorization: `Bearer ${await pairTv(ws)}` };
    const leagues = await app!.inject({ method: 'GET', url: '/leagues', headers: auth });
    expect(leagues.json()).toEqual([{ leagueId: DEMO_LEAGUE_ID, name: 'Couchside Demo League', season: '2026', scoring: '½-PPR', myTeamId: DEMO_TEAM_ID }]);

    const picked = await app!.inject({ method: 'PUT', url: '/device/settings', headers: auth, payload: { leagueId: DEMO_LEAGUE_ID, teamId: DEMO_TEAM_ID } });
    expect(picked.statusCode).toBe(204);
    expect(count(db, 'device_settings')).toBe(0);
    const elsewhere = await app!.inject({ method: 'PUT', url: '/device/settings', headers: auth, payload: { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' } });
    expect(elsewhere.statusCode).toBe(400);
  });

  it('never asks Yahoo anything, even with .env set up for it', SLOW, async () => {
    const yahoo = fakeYahoo();
    const { ws } = await demoBridge(PAIRING_CONFIG, yahoo.fetch);
    const started = (await app!.inject({ method: 'POST', url: '/pair' })).json<Started>();
    expect(started.url).toBe(`https://bridge.example.com/pair/${started.code}`);
    const waiting = await tv(ws, started.pairingToken);
    const phone = await app!.inject({ method: 'GET', url: `/pair/${started.code}` });
    expect(phone.statusCode).toBe(200); // not sent on to Yahoo's sign-in
    const paired = await waiting.next();

    const deviceToken = String(paired.deviceToken);
    const device = await tv(ws, deviceToken);
    expect(await device.next()).toMatchObject({ t: 'snapshot', matchup: { me: { teamName: 'Couch Potatoes' } } });
    expect((await app!.inject({ method: 'GET', url: '/leagues', headers: { authorization: `Bearer ${deviceToken}` } })).statusCode).toBe(200);
    device.socket.close();
    expect(yahoo.calls).toEqual([]);
  });
});

describe('a pairing finished by an earlier run of the demo', () => {
  it("leaves the TV waiting for its code to run out: the next run's key can't open its token", () => {
    const db = memoryDb();
    const devices = new Devices(db, Date.now);
    // Without TOKEN_ENCRYPTION_KEY, each run of the demo seals with a key of its own.
    const earlier = new Pairings({ db, key: Buffer.alloc(32, 1), devices, now: Date.now });
    const started = earlier.start('http://192.168.1.20:8787')!;
    const finished = earlier.finishWithoutSignIn(started.code)!;
    expect(earlier.waitingDeviceToken(finished.pairingId)).toBe(finished.deviceToken);

    const next = new Pairings({ db, key: Buffer.alloc(32, 2), devices, now: Date.now });
    expect(next.waitingDeviceToken(finished.pairingId)).toBeNull();
    expect(next.finishWithoutSignIn(started.code)).toBeNull();
  });
});
