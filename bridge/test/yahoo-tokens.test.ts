import { describe, expect, it } from 'vitest';
import type { Db } from '../src/db/index.js';
import { Devices } from '../src/devices.js';
import type { Fetch, YahooTokens } from '../src/yahoo/oauth.js';
import { REFRESH_EARLY_MS, YahooTokenStore } from '../src/yahoo/tokens.js';
import { fakeYahoo, memoryDb, TEST_KEY, testClock, YAHOO_APP, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

const HOUR = 3600 * 1000;

/** A store with one device signed in, its access token good for an hour from the clock's start. */
function signedIn(...answers: YahooAnswer[]) {
  const clock = testClock();
  const db = memoryDb();
  const yahoo = fakeYahoo(...answers);
  const store = newStore(db, yahoo.fetch, clock.now);
  const { deviceId } = new Devices(db, clock.now).add();
  const tokens: YahooTokens = {
    accessToken: 'made-up-access-token-1',
    refreshToken: 'made-up-refresh-token-1',
    expiresAt: clock.now() + HOUR,
    guid: 'MADEUPGUID1',
  };
  store.save(deviceId, tokens);
  return { clock, db, yahoo, store, deviceId };
}

function newStore(db: Db, fetch: Fetch, now: () => number): YahooTokenStore {
  return new YahooTokenStore({ db, key: TEST_KEY, app: YAHOO_APP, fetch, now });
}

describe('YahooTokenStore', () => {
  it('keeps the tokens sealed', () => {
    const { db, deviceId } = signedIn();
    const row = db.prepare('SELECT * FROM yahoo_tokens WHERE device_id = ?').get(deviceId) as Record<string, unknown>;
    expect(JSON.stringify(row)).not.toContain('made-up-access-token-1');
    expect(JSON.stringify(row)).not.toContain('made-up-refresh-token-1');
    expect(row.yahoo_guid).toBe('MADEUPGUID1');
  });

  it('hands out the access token without asking Yahoo while it has time left', async () => {
    const { clock, yahoo, store, deviceId } = signedIn();
    clock.advance(HOUR - REFRESH_EARLY_MS - 1000);
    expect(await store.accessToken(deviceId)).toBe('made-up-access-token-1');
    expect(yahoo.calls).toHaveLength(0);
  });

  it('renews it with the refresh token close to the end, and keeps what Yahoo sends', async () => {
    const { clock, db, yahoo, store, deviceId } = signedIn({ body: yahooFixture('oauth-refresh') }, { body: yahooFixture('oauth-refresh-same-token') });
    clock.advance(HOUR - REFRESH_EARLY_MS + 1000);

    expect(await store.accessToken(deviceId)).toBe('made-up-access-token-2');
    expect(yahoo.calls[0]!.form.get('refresh_token')).toBe('made-up-refresh-token-1');
    // The new token lasts: no second renewal yet.
    expect(await store.accessToken(deviceId)).toBe('made-up-access-token-2');
    expect(yahoo.calls).toHaveLength(1);

    // A store opened afresh, as after a restart, uses the refresh token Yahoo sent last.
    clock.advance(HOUR);
    expect(await newStore(db, yahoo.fetch, clock.now).accessToken(deviceId)).toBe('made-up-access-token-3');
    expect(yahoo.calls[1]!.form.get('refresh_token')).toBe('made-up-refresh-token-2');
  });

  it('renews a token it was told to forget, however much time it had left', async () => {
    const { yahoo, store, deviceId } = signedIn({ body: yahooFixture('oauth-refresh') });
    store.forgetAccessToken(deviceId);
    expect(await store.accessToken(deviceId)).toBe('made-up-access-token-2');
    expect(yahoo.calls).toHaveLength(1);
  });

  it("doesn't fall back on a forgotten token while Yahoo is out", async () => {
    const { store, deviceId } = signedIn({ status: 503, body: {} });
    store.forgetAccessToken(deviceId);
    await expect(store.accessToken(deviceId)).rejects.toMatchObject({ reason: 'unavailable' });
  });

  it('renews once when asked for a token twice at the same moment', async () => {
    const { clock, yahoo, store, deviceId } = signedIn({ body: yahooFixture('oauth-refresh') });
    clock.advance(HOUR);
    const tokens = await Promise.all([store.accessToken(deviceId), store.accessToken(deviceId)]);
    expect(tokens).toEqual(['made-up-access-token-2', 'made-up-access-token-2']);
    expect(yahoo.calls).toHaveLength(1);
  });

  it('remembers when Yahoo takes the sign-in back, until the device signs in again', async () => {
    const { clock, yahoo, store, deviceId } = signedIn({ status: 401, body: yahooFixture('oauth-invalid-grant') });
    clock.advance(HOUR);
    expect(store.needsReauth(deviceId)).toBe(false);

    await expect(store.accessToken(deviceId)).rejects.toMatchObject({ reason: 'reauth' });
    expect(store.needsReauth(deviceId)).toBe(true);
    await expect(store.accessToken(deviceId)).rejects.toMatchObject({ reason: 'reauth' });
    expect(yahoo.calls).toHaveLength(1);

    store.save(deviceId, { accessToken: 'made-up-access-token-4', refreshToken: 'made-up-refresh-token-4', expiresAt: clock.now() + HOUR, guid: undefined });
    expect(store.needsReauth(deviceId)).toBe(false);
    expect(await store.accessToken(deviceId)).toBe('made-up-access-token-4');
  });

  it('keeps using the token in hand while Yahoo is out, until it runs out', async () => {
    const { clock, store, deviceId } = signedIn(new TypeError('fetch failed'), { status: 503, body: '' });
    clock.advance(HOUR - 10_000);
    expect(await store.accessToken(deviceId)).toBe('made-up-access-token-1');
    clock.advance(20_000);
    await expect(store.accessToken(deviceId)).rejects.toMatchObject({ reason: 'unavailable' });
    expect(store.needsReauth(deviceId)).toBe(false);
  });

  it('says to sign in when a device has no Yahoo tokens', async () => {
    const { store } = signedIn();
    expect(store.needsReauth('made-up-device')).toBe(true);
    await expect(store.accessToken('made-up-device')).rejects.toMatchObject({ reason: 'reauth' });
  });
});
