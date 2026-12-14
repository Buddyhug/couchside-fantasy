import { createServer } from 'node:net';
import type { AddressInfo } from 'node:net';
import type { FastifyInstance } from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import type { Db } from '../src/db/index.js';
import { choose, followLeague, FollowError, leaguesOf, type League } from '../src/setup/follow.js';
import { fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

const MAIN: League = { leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: '½-PPR Superflex', myTeamId: '470.l.10001.t.3' };
const WORK: League = { leagueId: '470.l.20002', name: 'Made-up Work League', season: '2026', scoring: 'PPR', myTeamId: '470.l.20002.t.7' };

let app: FastifyInstance | undefined;

afterEach(async () => {
  await app?.close();
  app = undefined;
});

/** A bridge listening on this computer, Yahoo answering from the fixtures, with one paired device. */
async function bridge(config: Parameters<typeof buildApp>[0]['config'] = PAIRING_CONFIG): Promise<{ address: string; deviceToken: string; db: Db }> {
  const clock = testClock();
  const db = memoryDb();
  const yahoo = fakeYahooApi(leagueRoutes());
  const { deviceToken } = pairedDevice(db, clock.now, yahoo.fetch);
  app = await buildApp({ config, db, fetch: yahoo.fetch, now: clock.now });
  await app.listen({ host: '127.0.0.1', port: 0 });
  const { port } = app.server.address() as AddressInfo;
  return { address: `http://127.0.0.1:${port}`, deviceToken, db };
}

function followed(db: Db): { league_id: string; team_id: string } | undefined {
  return db.prepare('SELECT league_id, team_id FROM device_settings').get() as { league_id: string; team_id: string } | undefined;
}

async function failure(promise: Promise<unknown>): Promise<FollowError> {
  const err = await promise.then(
    () => undefined,
    (e: unknown) => e,
  );
  if (!(err instanceof FollowError)) throw new Error(`expected a FollowError, got ${String(err)}`);
  return err;
}

describe('npm run follow', () => {
  it('lists the leagues to pick from, then follows the one picked', async () => {
    const { address, deviceToken, db } = await bridge();
    const leagues = await leaguesOf(address, deviceToken);
    expect(leagues).toEqual([MAIN, WORK]);
    expect(choose(leagues, undefined)).toEqual({ pick: ['1. Made-up Main League (½-PPR Superflex)', '2. Made-up Work League (PPR)'] });
    expect(followed(db)).toBeUndefined();

    const choice = choose(leagues, '2');
    expect(choice).toEqual({ follow: WORK });
    await followLeague(address, deviceToken, WORK);
    expect(followed(db)).toEqual({ league_id: '470.l.20002', team_id: '470.l.20002.t.7' });
  });

  it('follows the only league without asking', () => {
    expect(choose([MAIN], undefined)).toEqual({ follow: MAIN });
  });

  it('turns down a number not in the list', () => {
    for (const asked of ['0', '3', 'two', '1.5', '-1', '']) {
      expect(() => choose([MAIN, WORK], asked)).toThrow(new FollowError('Pick a number from 1 to 2.'));
    }
  });

  it('says when the Yahoo account has no team in a league', () => {
    expect(() => choose([], undefined)).toThrow(new FollowError('Your Yahoo account has no team in a league this season.'));
  });

  it('prints league names without the control characters people can put in them', () => {
    const odd = { ...MAIN, name: 'Made-up\u001b[2J League‮' };
    expect(choose([odd, WORK], undefined)).toEqual({ pick: ['1. Made-up[2J League (½-PPR Superflex)', '2. Made-up Work League (PPR)'] });
  });

  it("says to pair again when the bridge doesn't know this computer's token", async () => {
    const { address } = await bridge();
    const err = await failure(leaguesOf(address, 'made-up-wrong-token'));
    expect(err.message).toBe("The bridge doesn't know this computer's device token (data/device-token). Pair again: npm run pair.");
  });

  it("passes on the bridge's own reason, such as what its .env lacks", async () => {
    const { address, deviceToken } = await bridge({ logLevel: 'silent' });
    const err = await failure(leaguesOf(address, deviceToken));
    expect(err.message).toContain("Yahoo isn't set up on this bridge yet.");
    expect(err.message).toContain('YAHOO_CLIENT_ID');
  });

  it('passes on why the bridge turned a league down', async () => {
    const { address, deviceToken, db } = await bridge();
    const err = await failure(followLeague(address, deviceToken, { ...MAIN, myTeamId: '470.l.20002.t.7' }));
    expect(err.message).toBe('That team is in another league.');
    expect(followed(db)).toBeUndefined();
  });

  it("says when the bridge isn't running", async () => {
    const server = createServer();
    await new Promise<void>((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address() as AddressInfo;
    await new Promise((resolve) => server.close(resolve));

    const err = await failure(leaguesOf(`http://127.0.0.1:${port}`, 'made-up-token'));
    expect(err.message).toBe(`Couldn't reach the bridge at http://127.0.0.1:${port}. Is it running? (npm run dev)`);
  });
});
