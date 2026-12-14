import { z } from 'zod';

/** Where Yahoo signs a person in and asks whether the bridge may read their fantasy leagues. */
export const YAHOO_AUTHORIZE_URL = 'https://api.login.yahoo.com/oauth2/request_auth';

/** Where the bridge trades a sign-in code, or a refresh token, for tokens. */
export const YAHOO_TOKEN_URL = 'https://api.login.yahoo.com/oauth2/get_token';

/** How long Yahoo is given to answer. */
const TIMEOUT_MS = 15_000;

/** The bridge's Yahoo app, from .env, and the address Yahoo sends phones back to. */
export type YahooApp = { clientId: string; clientSecret: string; redirectUri: string };

/** What a sign-in or a refresh gives: an access token for about an hour, and a refresh token for later. */
export type YahooTokens = {
  accessToken: string;
  refreshToken: string;
  /** When the access token stops working, in ms since the epoch. */
  expiresAt: number;
  /** The Yahoo account's id, when Yahoo says. */
  guid: string | undefined;
};

export type Fetch = typeof fetch;

/**
 * Why Yahoo gave no tokens:
 * - `reauth`: the person has to sign in again. The refresh token was revoked, as when
 *   they change their Yahoo password or take the app's access away, or a sign-in code
 *   expired or was already used.
 * - `refused`: Yahoo turned the bridge's app down, such as for a wrong client ID or secret.
 * - `unavailable`: Yahoo couldn't be reached or had a problem. Try again later.
 *
 * `code` is Yahoo's error code when it gave one, such as `INVALID_CONSUMER_KEY`. Messages
 * never include a token, a sign-in code or the secret.
 */
export class YahooAuthError extends Error {
  override name = 'YahooAuthError';

  constructor(
    message: string,
    readonly reason: 'reauth' | 'refused' | 'unavailable',
    readonly status?: number,
    readonly code?: string,
  ) {
    super(message);
  }
}

/** Yahoo's sign-in page for a phone, which comes back to the bridge with `state`. */
export function authorizeUrl(app: YahooApp, state: string): string {
  const params = new URLSearchParams({
    client_id: app.clientId,
    redirect_uri: app.redirectUri,
    response_type: 'code',
    state,
    language: 'en-us',
  });
  return `${YAHOO_AUTHORIZE_URL}?${params}`;
}

/** Trades the code Yahoo sent the phone back with for the person's tokens. */
export async function exchangeCode(app: YahooApp, code: string, fetchImpl: Fetch, now: number): Promise<YahooTokens> {
  const body = await requestTokens(app, { grant_type: 'authorization_code', code }, fetchImpl);
  if (!body.refresh_token) throw new YahooAuthError('Yahoo signed in without giving a refresh token', 'refused');
  return tokensFrom(body, body.refresh_token, now);
}

/**
 * Renews the access token. Yahoo may send a new refresh token, which replaces the old
 * one; when it doesn't, the old one stays in use.
 */
export async function refreshTokens(app: YahooApp, refreshToken: string, fetchImpl: Fetch, now: number): Promise<YahooTokens> {
  const body = await requestTokens(app, { grant_type: 'refresh_token', refresh_token: refreshToken }, fetchImpl);
  return tokensFrom(body, body.refresh_token ?? refreshToken, now);
}

const tokenAnswer = z.object({
  access_token: z.string().min(1),
  refresh_token: z.string().min(1).optional(),
  expires_in: z.coerce.number().positive().optional(),
  xoauth_yahoo_guid: z.string().min(1).optional(),
});

type TokenAnswer = z.infer<typeof tokenAnswer>;

function tokensFrom(body: TokenAnswer, refreshToken: string, now: number): YahooTokens {
  return {
    accessToken: body.access_token,
    refreshToken,
    expiresAt: now + (body.expires_in ?? 3600) * 1000,
    guid: body.xoauth_yahoo_guid,
  };
}

/**
 * Error codes that mean the sign-in itself is no good any more. Yahoo documents
 * invalid_grant, and INVALID_AUTHORIZATION_CODE for a sign-in code that expired or was
 * already used. Yahoo answers that one with HTTP 400, like its errors about the app.
 */
const REAUTH_ERRORS = /^(invalid_grant|invalid_authorization_code|invalid_token|invalid_refresh_token|token_expired|token_revoked)$/i;

/**
 * POSTs to Yahoo's token endpoint the way Yahoo documents it: the client ID and secret
 * in a Basic Authorization header, the rest form-encoded, redirect_uri included.
 */
async function requestTokens(app: YahooApp, params: Record<string, string>, fetchImpl: Fetch): Promise<TokenAnswer> {
  let res: Response;
  let text: string;
  try {
    res = await fetchImpl(YAHOO_TOKEN_URL, {
      method: 'POST',
      headers: {
        Authorization: `Basic ${Buffer.from(`${app.clientId}:${app.clientSecret}`, 'utf8').toString('base64')}`,
        'Content-Type': 'application/x-www-form-urlencoded',
        Accept: 'application/json',
      },
      body: new URLSearchParams({ ...params, redirect_uri: app.redirectUri }).toString(),
      signal: AbortSignal.timeout(TIMEOUT_MS),
    });
    text = await res.text();
  } catch {
    throw new YahooAuthError("Couldn't reach Yahoo's sign-in", 'unavailable');
  }

  const json = parseJson(text);
  if (!res.ok) {
    const error = errorCode(json);
    const said = error ? ` (${error})` : '';
    if (error && REAUTH_ERRORS.test(error)) {
      throw new YahooAuthError(`Yahoo turned the sign-in down${said}: sign in again`, 'reauth', res.status, error);
    }
    if (res.status >= 500 || res.status === 429) {
      throw new YahooAuthError(`Yahoo's sign-in had a problem (HTTP ${res.status}). Try again later.`, 'unavailable', res.status, error);
    }
    throw new YahooAuthError(
      `Yahoo refused the bridge's app (HTTP ${res.status}${said}). Check YAHOO_CLIENT_ID, YAHOO_CLIENT_SECRET and the app's redirect URI.`,
      'refused',
      res.status,
      error,
    );
  }

  const parsed = tokenAnswer.safeParse(json);
  if (!parsed.success) throw new YahooAuthError("Yahoo's sign-in answered with something other than tokens", 'unavailable', res.status);
  return parsed.data;
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

/** The OAuth error code in an error answer, such as "invalid_grant". Only short codes, which can be logged. */
function errorCode(json: unknown): string | undefined {
  if (typeof json !== 'object' || json === null) return undefined;
  const error = (json as { error?: unknown }).error;
  return typeof error === 'string' && /^[\w.-]{1,64}$/.test(error) ? error : undefined;
}
