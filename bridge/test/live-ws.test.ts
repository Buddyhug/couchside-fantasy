import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import type { AddressInfo } from 'node:net';
import type { FastifyInstance } from 'fastify';
import WebSocket from 'ws';
import { afterEach, describe, expect, it } from 'vitest';
import { buildBridge } from '../src/app.js';
import type { Game } from '../src/feed/types.js';
import type { LiveHub } from '../src/live/hub.js';
import { fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, PAIRING_CONFIG, testClock } from './helpers/bridge.js';
import { week14Games } from './helpers/matchup.js';

/**
 * The snapshot of the made-up matchup, as the bridge sends it. The TV apps' tests decode
 * the same file, which keeps the two sides of the protocol in step (HANDOFF §5). After
 * a deliberate change to the protocol, run `UPDATE_FIXTURES=1 npm test` and review the diff.
 */
const SNAPSHOT_FIXTURE = new URL('./fixtures/protocol/snapshot.json', import.meta.url);

const BY_HAND = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000 };

let app: FastifyInstance | undefined;
const sockets: WebSocket[] = [];

afterEach(async () => {
  for (const socket of sockets.splice(0)) socket.terminate();
  await app?.close();
  app = undefined;
});

async function bridge(): Promise<{ live: LiveHub; url: string; deviceToken: string }> {
  const clock = testClock(Date.parse('2026-12-13T22:40:00.000Z'));
  const yahoo = fakeYahooApi(leagueRoutes());
  const db = memoryDb();
  const { deviceToken } = pairedDevice(db, clock.now, yahoo.fetch);
  const built = await buildBridge({ config: PAIRING_CONFIG, db, fetch: yahoo.fetch, now: clock.now, cadence: BY_HAND });
  app = built.app;
  built.live.setGames(week14Games());
  await app.listen({ host: '127.0.0.1', port: 0 });
  const { port } = app.server.address() as AddressInfo;
  return { live: built.live, url: `ws://127.0.0.1:${port}/ws`, deviceToken };
}

async function follow(deviceToken: string, teamId: string): Promise<void> {
  const res = await app!.inject({
    method: 'PUT',
    url: '/device/settings',
    headers: { authorization: `Bearer ${deviceToken}` },
    payload: { leagueId: '470.l.10001', teamId },
  });
  expect(res.statusCode).toBe(204);
}

/** An open socket, and the messages it gets, one at a time. */
async function open(url: string, token: string): Promise<{ next: () => Promise<Record<string, any>> }> {
  const socket = new WebSocket(url, { headers: { Authorization: `Bearer ${token}` } });
  sockets.push(socket);
  const queue: Record<string, any>[] = [];
  const waiting: ((message: Record<string, any>) => void)[] = [];
  socket.on('message', (data: Buffer) => {
    const message = JSON.parse(data.toString('utf8')) as Record<string, any>;
    const resolve = waiting.shift();
    if (resolve) resolve(message);
    else queue.push(message);
  });
  await new Promise((resolve, reject) => {
    socket.once('open', resolve);
    socket.once('error', reject);
  });
  return { next: () => (queue.length ? Promise.resolve(queue.shift()!) : new Promise((resolve) => waiting.push(resolve))) };
}

describe('the live data over the WebSocket', () => {
  it('sends a paired device its snapshot on connecting, as the protocol fixture has it', async () => {
    const { url, deviceToken } = await bridge();
    await follow(deviceToken, '470.l.10001.t.3');
    const socket = await open(url, deviceToken);
    const snapshot = await socket.next();

    if (process.env.UPDATE_FIXTURES) {
      mkdirSync(new URL('.', SNAPSHOT_FIXTURE), { recursive: true });
      writeFileSync(SNAPSHOT_FIXTURE, `${JSON.stringify(snapshot, null, 2)}\n`);
    }
    expect(snapshot).toEqual(JSON.parse(readFileSync(SNAPSHOT_FIXTURE, 'utf8')));
    expect(snapshot).toMatchObject({ t: 'snapshot', v: 1, matchup: { me: { projectedFinal: 97.9 }, winChance: 71 } });
  });

  it('sends the games that change down the socket', async () => {
    const { live, url, deviceToken } = await bridge();
    await follow(deviceToken, '470.l.10001.t.3');
    const socket = await open(url, deviceToken);
    await socket.next();
    live.setGames(week14Games().map((g): Game => (g.id === '990009' ? { ...g, homeScore: 14, clock: '0:41' } : g)));
    expect(await socket.next()).toMatchObject({ t: 'game', v: 1, game: { id: '990009', homeScore: 14 } });
    expect(await socket.next()).toMatchObject({ t: 'matchup', v: 1 });
  });

  it('starts the socket over on the new team when the device picks one', async () => {
    const { url, deviceToken } = await bridge();
    await follow(deviceToken, '470.l.10001.t.3');
    const socket = await open(url, deviceToken);
    expect((await socket.next()).following.teamId).toBe('470.l.10001.t.3');
    await follow(deviceToken, '470.l.10001.t.8');
    expect(await socket.next()).toMatchObject({ t: 'snapshot', following: { teamId: '470.l.10001.t.8' }, matchup: { me: { teamName: 'Taco <Tuesday> & Co' } } });
  });
});
