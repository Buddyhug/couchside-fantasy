import { describe, expect, it } from 'vitest';
import { authorizeUrl, exchangeCode, refreshTokens, YAHOO_TOKEN_URL, YahooAuthError } from '../src/yahoo/oauth.js';
import { fakeYahoo, YAHOO_APP, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

const NOW = Date.parse('2026-12-13T18:00:00.000Z');
const BASIC = `Basic ${Buffer.from('made-up-client-id:made-up-client-secret').toString('base64')}`;

/** The error a refresh fails with, given Yahoo's answer. */
async function refreshError(answer: YahooAnswer): Promise<YahooAuthError> {
  const { fetch } = fakeYahoo(answer);
  const err = await refreshTokens(YAHOO_APP, 'made-up-refresh-token-1', fetch, NOW).catch((e: unknown) => e);
  if (!(err instanceof YahooAuthError)) throw new Error(`expected a YahooAuthError, got ${String(err)}`);
  return err;
}

describe('authorizeUrl', () => {
  it("sends the phone to Yahoo's sign-in with the app, the way back and the state", () => {
    const url = new URL(authorizeUrl(YAHOO_APP, 'made-up-state'));
    expect(`${url.origin}${url.pathname}`).toBe('https://api.login.yahoo.com/oauth2/request_auth');
    expect(Object.fromEntries(url.searchParams)).toEqual({
      client_id: 'made-up-client-id',
      redirect_uri: 'https://bridge.example.com/oauth/yahoo/callback',
      response_type: 'code',
      state: 'made-up-state',
      language: 'en-us',
    });
  });
});

describe('exchangeCode', () => {
  it('trades the code for tokens, with the secret only in the Basic header', async () => {
    const yahoo = fakeYahoo({ body: yahooFixture('oauth-token') });
    const tokens = await exchangeCode(YAHOO_APP, 'made-up-auth-code', yahoo.fetch, NOW);

    expect(tokens).toEqual({
      accessToken: 'made-up-access-token-1',
      refreshToken: 'made-up-refresh-token-1',
      expiresAt: NOW + 3600 * 1000,
      guid: 'MADEUPGUID1',
    });
    expect(yahoo.calls).toHaveLength(1);
    const call = yahoo.calls[0]!;
    expect(call.url).toBe(YAHOO_TOKEN_URL);
    expect(call.authorization).toBe(BASIC);
    expect(Object.fromEntries(call.form)).toEqual({
      grant_type: 'authorization_code',
      code: 'made-up-auth-code',
      redirect_uri: 'https://bridge.example.com/oauth/yahoo/callback',
    });
  });

  it('refuses an answer without a refresh token', async () => {
    const { fetch } = fakeYahoo({ body: yahooFixture('oauth-refresh-same-token') });
    await expect(exchangeCode(YAHOO_APP, 'made-up-auth-code', fetch, NOW)).rejects.toMatchObject({ reason: 'refused' });
  });

  it('says to sign in again when the code expired or was already used, which Yahoo answers with HTTP 400', async () => {
    const { fetch } = fakeYahoo({ status: 400, body: yahooFixture('oauth-invalid-authorization-code') });
    const err = await exchangeCode(YAHOO_APP, 'made-up-auth-code', fetch, NOW).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(YahooAuthError);
    expect(err).toMatchObject({ reason: 'reauth', status: 400, code: 'INVALID_AUTHORIZATION_CODE' });
    expect(String(err)).not.toContain('YAHOO_CLIENT_ID');
  });

  it("says the app was refused when Yahoo doesn't know its client ID", async () => {
    const { fetch } = fakeYahoo({ status: 400, body: yahooFixture('oauth-invalid-consumer-key') });
    const err = await exchangeCode(YAHOO_APP, 'made-up-auth-code', fetch, NOW).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(YahooAuthError);
    expect(err).toMatchObject({ reason: 'refused', status: 400, code: 'INVALID_CONSUMER_KEY' });
    expect(String(err)).toContain('YAHOO_CLIENT_ID');
  });
});

describe('refreshTokens', () => {
  it('renews the access token and takes the new refresh token Yahoo sends', async () => {
    const yahoo = fakeYahoo({ body: yahooFixture('oauth-refresh') });
    const tokens = await refreshTokens(YAHOO_APP, 'made-up-refresh-token-1', yahoo.fetch, NOW);

    expect(tokens.accessToken).toBe('made-up-access-token-2');
    expect(tokens.refreshToken).toBe('made-up-refresh-token-2');
    expect(tokens.expiresAt).toBe(NOW + 3600 * 1000);
    expect(yahoo.calls[0]!.authorization).toBe(BASIC);
    expect(Object.fromEntries(yahoo.calls[0]!.form)).toEqual({
      grant_type: 'refresh_token',
      refresh_token: 'made-up-refresh-token-1',
      redirect_uri: 'https://bridge.example.com/oauth/yahoo/callback',
    });
  });

  it('keeps the old refresh token when Yahoo sends none', async () => {
    const { fetch } = fakeYahoo({ body: yahooFixture('oauth-refresh-same-token') });
    const tokens = await refreshTokens(YAHOO_APP, 'made-up-refresh-token-1', fetch, NOW);
    expect(tokens.accessToken).toBe('made-up-access-token-3');
    expect(tokens.refreshToken).toBe('made-up-refresh-token-1');
  });

  it('says to sign in again when Yahoo turns the refresh token down', async () => {
    const err = await refreshError({ status: 401, body: yahooFixture('oauth-invalid-grant') });
    expect(err.reason).toBe('reauth');
    expect(err.status).toBe(401);
    expect(err.message).toContain('invalid_grant');
  });

  it('says the app was refused for a wrong client ID or secret', async () => {
    const err = await refreshError({ status: 401, body: { error: 'invalid_client' } });
    expect(err.reason).toBe('refused');
    expect(err.message).toContain('YAHOO_CLIENT_SECRET');
  });

  it('says to try later when Yahoo is down, busy or unreachable, or answers oddly', async () => {
    expect((await refreshError({ status: 503, body: 'Service Unavailable' })).reason).toBe('unavailable');
    expect((await refreshError({ status: 429, body: '' })).reason).toBe('unavailable');
    expect((await refreshError(new TypeError('fetch failed'))).reason).toBe('unavailable');
    expect((await refreshError({ status: 200, body: '<html>Oops</html>' })).reason).toBe('unavailable');
  });

  it('never puts a token, a code or the secret in an error', async () => {
    const answers: YahooAnswer[] = [
      { status: 401, body: yahooFixture('oauth-invalid-grant') },
      { status: 400, body: { error: 'made-up-refresh-token-1 is bad' } },
      { status: 500, body: 'made-up-refresh-token-1' },
    ];
    for (const answer of answers) {
      const message = String(await refreshError(answer));
      for (const secret of ['made-up-refresh-token-1', 'made-up-client-secret', BASIC]) expect(message).not.toContain(secret);
    }
  });
});
