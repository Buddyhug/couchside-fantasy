import { createPrivateKey, generateKeyPairSync, verify } from 'node:crypto';
import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import type { Matchup } from '../src/calc/types.js';
import { Devices } from '../src/devices.js';
import { ApnsPusher, ApnsTokenStore, buildLiveActivityState, signApnsJwt, type ApnsTransport } from '../src/push/apns.js';
import { memoryDb } from './helpers/bridge.js';

function makeEcKeyPair() {
  return generateKeyPairSync('ec', {
    namedCurve: 'prime256v1',
    privateKeyEncoding: { type: 'pkcs8', format: 'pem' },
    publicKeyEncoding: { type: 'spki', format: 'pem' },
  });
}

function sampleMatchup(overrides: Partial<Matchup> = {}): Matchup {
  return {
    week: 14,
    status: 'live',
    isPlayoffs: false,
    leagueName: 'Doo Doo & Chuckles',
    scoring: '½-PPR Superflex',
    me: {
      teamId: '470.l.10001.t.3',
      teamName: 'Chuckles',
      points: 85.9,
      projectedFinal: 133.9,
      roster: [
        { id: 'p1', name: 'Chase', pos: 'WR', slot: 'WR', nflTeam: 'CIN', points: 18.5, projected: 19.0, remaining: 5.0, state: 'live' },
        { id: 'p2', name: 'Kelce', pos: 'TE', slot: 'TE', nflTeam: 'KC', points: 0, projected: 12.0, remaining: 12.0, state: 'pre' },
        { id: 'p3', name: 'Bench Guy', pos: 'RB', slot: 'BN', nflTeam: 'BUF', points: 0, projected: 9.0, remaining: 9.0, state: 'pre' },
      ],
    },
    opp: {
      teamId: '470.l.10001.t.1',
      teamName: 'Doo Doo',
      points: 79.4,
      projectedFinal: 133.9,
      roster: [],
    },
    winChance: 90,
    need: 48.0,
    myRemaining: 48.0,
    playerProjections: true,
    countingOn: ['p1', 'p2'],
    rootAgainst: [],
    winHistory: [],
    ...overrides,
  };
}

describe('APNs Live Activity pusher', () => {
  it('signs a valid ES256 JWT and formats content state per docs/bridge-api.md', () => {
    const { privateKey, publicKey } = makeEcKeyPair();
    const token = signApnsJwt(createPrivateKey(privateKey), 'TEAM123456', 'KEYID12345', 1_700_000_000_000);
    const [hdr, pay, sig] = token.split('.');
    expect(hdr && pay && sig).toBeTruthy();
    expect(JSON.parse(Buffer.from(hdr!, 'base64url').toString('utf8'))).toEqual({ alg: 'ES256', kid: 'KEYID12345' });
    expect(JSON.parse(Buffer.from(pay!, 'base64url').toString('utf8'))).toEqual({ iss: 'TEAM123456', iat: 1_700_000_000 });
    const ok = verify('sha256', Buffer.from(`${hdr}.${pay}`, 'utf8'), { key: publicKey, dsaEncoding: 'ieee-p1363' }, Buffer.from(sig!, 'base64url'));
    expect(ok).toBe(true);

    const state = buildLiveActivityState(sampleMatchup(), {
      id: 'play-1',
      gameId: 'g1',
      wallTime: '2026-12-13T20:00:00Z',
      kind: 'score',
      side: 'me',
      text: 'Chase · 34-yd TD',
      fantasyPoints: 6.5,
    });
    expect(state).toEqual({
      me: 85.9,
      opp: 79.4,
      winChance: 90,
      need: 48,
      yetToPlay: 1,
      last: { side: 'me', text: 'Chase · 34-yd TD', points: 6.5 },
    });
  });

  it('sends update and final end events, throttles within 5s, and removes 410 tokens', async () => {
    const db = memoryDb();
    const devices = new Devices(db, Date.now);
    const dev = devices.add();
    const tokens = new ApnsTokenStore(db, Date.now);
    const hexToken = 'a'.repeat(64);
    expect(tokens.save(dev.deviceId, hexToken)).toBe(true);

    const { privateKey } = makeEcKeyPair();
    let now = 1_700_000_000_000;
    const sent: Array<{ path: string; body: Record<string, unknown>; headers: Record<string, string> }> = [];
    let nextStatus = 200;
    const transport: ApnsTransport = async (req) => {
      sent.push({ path: req.path, body: JSON.parse(req.body) as Record<string, unknown>, headers: req.headers });
      return { status: nextStatus, ...(nextStatus === 410 ? { reason: 'Unregistered' } : {}) };
    };

    const pusher = new ApnsPusher({
      config: { teamId: 'TEAM123456', keyId: 'KEYID12345', keyP8: privateKey, bundleId: 'com.buddyhug.couchside', env: 'development' },
      tokens,
      transport,
      now: () => now,
      throttleMs: 5_000,
    });

    expect(await pusher.notifyMatchup(dev.deviceId, sampleMatchup())).toBe(true);
    expect(sent).toHaveLength(1);
    expect(sent[0]?.headers['apns-topic']).toBe('com.buddyhug.couchside.push-type.liveactivity');
    expect((sent[0]?.body.aps as { event: string }).event).toBe('update');

    // Identical state is deduplicated.
    now += 6_000;
    expect(await pusher.notifyMatchup(dev.deviceId, sampleMatchup())).toBe(false);
    expect(sent).toHaveLength(1);

    // Final matchup sends event: 'end' with dismissal-date.
    expect(await pusher.notifyMatchup(dev.deviceId, sampleMatchup({ status: 'final' }))).toBe(true);
    expect(sent).toHaveLength(2);
    expect((sent[1]?.body.aps as { event: string; 'dismissal-date': number }).event).toBe('end');
    expect((sent[1]?.body.aps as { 'dismissal-date': number })['dismissal-date']).toBeGreaterThan(1_700_000_000);

    // 410 Gone clears the stored token.
    now += 6_000;
    nextStatus = 410;
    expect(await pusher.notifyMatchup(dev.deviceId, sampleMatchup({ winChance: 99 }))).toBe(false);
    expect(tokens.get(dev.deviceId)).toBeNull();

    pusher.close();
    db.close();
  });

  it('registers and deletes push tokens via POST/DELETE /device/push-token', async () => {
    const db = memoryDb();
    const devices = new Devices(db, Date.now);
    const dev = devices.add();
    const app = await buildApp({ config: { logLevel: 'silent' }, db });
    const auth = { authorization: `Bearer ${dev.deviceToken}` };

    const bad = await app.inject({ method: 'POST', url: '/device/push-token', headers: auth, payload: { pushToken: 'not-hex!' } });
    expect(bad.statusCode).toBe(400);

    const good = await app.inject({ method: 'POST', url: '/device/push-token', headers: auth, payload: { pushToken: 'f'.repeat(64) } });
    expect(good.statusCode).toBe(204);
    expect(new ApnsTokenStore(db).get(dev.deviceId)).toBe('f'.repeat(64));

    const del = await app.inject({ method: 'DELETE', url: '/device/push-token', headers: auth });
    expect(del.statusCode).toBe(204);
    expect(new ApnsTokenStore(db).get(dev.deviceId)).toBeNull();

    await app.close();
    db.close();
  });
});
