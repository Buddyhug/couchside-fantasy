import { describe, expect, it } from 'vitest';
import { YAHOO_API_URL, YahooApi, YahooApiError } from '../src/yahoo/api.js';
import { YAHOO_TOKEN_URL } from '../src/yahoo/oauth.js';
import { fakeYahooApi, memoryDb, pairedDevice, testClock, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

const SCOREBOARD = 'league/470.l.10001/scoreboard';

/** A client for one paired device, with Yahoo answering the scoreboard with `answers`. */
function client(answers: YahooAnswer | YahooAnswer[], token: YahooAnswer = { body: yahooFixture('oauth-refresh') }) {
  const clock = testClock();
  const yahoo = fakeYahooApi({ [SCOREBOARD]: answers, [YAHOO_TOKEN_URL]: token });
  const db = memoryDb();
  const { deviceId, tokens } = pairedDevice(db, clock.now, yahoo.fetch);
  return { api: new YahooApi({ tokens, fetch: yahoo.fetch }), deviceId, tokens, yahoo };
}

async function failure(promise: Promise<unknown>): Promise<YahooApiError> {
  const err = await promise.then(
    () => undefined,
    (e: unknown) => e,
  );
  expect(err).toBeInstanceOf(YahooApiError);
  return err as YahooApiError;
}

describe('YahooApi', () => {
  it("reads a resource as JSON with the device's access token", async () => {
    const { api, deviceId, yahoo } = client({ body: yahooFixture('api-scoreboard') });
    const content = await api.get(deviceId, SCOREBOARD);
    expect(content['yahoo:uri']).toBe('/fantasy/v2/league/470.l.10001/scoreboard');
    expect(yahoo.calls).toEqual([{ url: `${YAHOO_API_URL}${SCOREBOARD}?format=json`, authorization: 'Bearer made-up-access-token-1', form: new URLSearchParams() }]);
  });

  it('renews a token Yahoo turns down early, and asks once more', async () => {
    const { api, deviceId, yahoo } = client([{ status: 401, body: yahooFixture('api-token-expired') }, { body: yahooFixture('api-scoreboard') }]);
    await api.get(deviceId, SCOREBOARD);
    expect(yahoo.calls.map((c) => [c.url.replace(YAHOO_API_URL, ''), c.authorization?.slice(0, 6)])).toEqual([
      [`${SCOREBOARD}?format=json`, 'Bearer'],
      [YAHOO_TOKEN_URL, 'Basic '],
      [`${SCOREBOARD}?format=json`, 'Bearer'],
    ]);
    expect(yahoo.calls[1]!.form.get('refresh_token')).toBe('made-up-refresh-token-1');
    expect(yahoo.calls[2]!.authorization).toBe('Bearer made-up-access-token-2');
  });

  it('gives up when Yahoo turns down a fresh token too', async () => {
    const { api, deviceId } = client({ status: 401, body: yahooFixture('api-token-expired') });
    const err = await failure(api.get(deviceId, SCOREBOARD));
    expect(err.reason).toBe('refused');
    expect(err.message).toContain('Fantasy Sports: Read');
  });

  it('says to pair again when Yahoo takes the sign-in back', async () => {
    const { api, deviceId, tokens } = client({ status: 401, body: yahooFixture('api-token-expired') }, { status: 401, body: yahooFixture('oauth-invalid-grant') });
    expect((await failure(api.get(deviceId, SCOREBOARD))).reason).toBe('reauth');
    expect(tokens.needsReauth(deviceId)).toBe(true);
  });

  it.each([
    [999, 'rate_limited'],
    [429, 'rate_limited'],
    [503, 'unavailable'],
    [400, 'not_found'],
    [404, 'not_found'],
    [403, 'refused'],
  ] as const)('reads HTTP %i as %s', async (status, reason) => {
    const { api, deviceId } = client({ status, body: { error: { description: 'made up' } } });
    const err = await failure(api.get(deviceId, SCOREBOARD));
    expect([err.reason, err.status]).toEqual([reason, status]);
  });

  it("calls a network failure unavailable, and an answer it can't read unexpected", async () => {
    const offline = client(new TypeError('fetch failed'));
    expect((await failure(offline.api.get(offline.deviceId, SCOREBOARD))).reason).toBe('unavailable');
    const html = client({ body: '<html>Made-up error page</html>' });
    expect((await failure(html.api.get(html.deviceId, SCOREBOARD))).reason).toBe('unexpected');
    const other = client({ body: { something: 'else' } });
    expect((await failure(other.api.get(other.deviceId, SCOREBOARD))).reason).toBe('unexpected');
  });

  it('never puts a token in an error', async () => {
    const answers: YahooAnswer[] = [{ status: 401, body: {} }, { status: 999, body: {} }];
    const { api, deviceId } = client(answers);
    const err = await failure(api.get(deviceId, SCOREBOARD));
    expect(err.reason).toBe('rate_limited');
    for (const secret of ['made-up-access-token', 'made-up-refresh-token', 'made-up-client-secret']) expect(`${err.message} ${err.stack}`).not.toContain(secret);
  });
});
