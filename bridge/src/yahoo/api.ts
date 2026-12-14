import { isObject, type Json, type JsonObject } from './json.js';
import { YahooAuthError, type Fetch } from './oauth.js';

/** Where Yahoo's Fantasy Sports API lives. Paths below it look like `league/470.l.10001/scoreboard`. */
export const YAHOO_API_URL = 'https://fantasysports.yahooapis.com/fantasy/v2/';

/** How long Yahoo is given to answer. */
const TIMEOUT_MS = 15_000;

/** A league key, such as 470.l.10001: the season's game key, then the league. */
export const LEAGUE_KEY = /^\d+\.l\.\d+$/;

/** A team key, such as 470.l.10001.t.3: its league's key, then the team. */
export const TEAM_KEY = /^\d+\.l\.\d+\.t\.\d+$/;

/**
 * Why Yahoo gave no data:
 * - `reauth`: the device has to pair again, since Yahoo took its sign-in back.
 * - `refused`: Yahoo turned the bridge's app down, such as one without Fantasy Sports: Read.
 * - `not_found`: no such league or team, or not one this Yahoo account can see.
 * - `rate_limited`: Yahoo asked the bridge to slow down (it answers HTTP 999).
 * - `unavailable`: Yahoo couldn't be reached or had a problem. Try again later.
 * - `unexpected`: Yahoo answered in a shape the bridge doesn't read.
 *
 * Messages never include a token.
 */
export class YahooApiError extends Error {
  override name = 'YahooApiError';

  constructor(
    message: string,
    readonly reason: 'reauth' | 'refused' | 'not_found' | 'rate_limited' | 'unavailable' | 'unexpected',
    readonly status?: number,
  ) {
    super(message);
  }
}

/** Where the client gets each device's access token: YahooTokenStore. */
export type AccessTokens = {
  accessToken(deviceId: string): Promise<string>;
  /** Makes the next accessToken() renew the token, after Yahoo turned it down early. */
  forgetAccessToken(deviceId: string): void;
};

/** What reads Yahoo for the rest of the bridge: YahooApi, or a replay's recorded answers. */
export type YahooReads = Pick<YahooApi, 'get'>;

/** Reads Yahoo's Fantasy Sports API as a device's Yahoo account. It only ever reads. */
export class YahooApi {
  constructor(private readonly deps: { tokens: AccessTokens; fetch: Fetch }) {}

  /**
   * GETs a resource as JSON and returns its `fantasy_content`. A token Yahoo turns down
   * is renewed and the request tried once more. Throws YahooApiError.
   */
  async get(deviceId: string, path: string): Promise<JsonObject> {
    let answer = await this.request(path, await this.token(deviceId));
    if (answer.status === 401) {
      this.deps.tokens.forgetAccessToken(deviceId);
      answer = await this.request(path, await this.token(deviceId));
      if (answer.status === 401) {
        throw new YahooApiError(
          "Yahoo turned down a fresh sign-in for fantasy data. Check that the Yahoo app has Fantasy Sports: Read.",
          'refused',
          401,
        );
      }
    }

    const { status, body } = answer;
    if (status === 999 || status === 429) throw new YahooApiError('Yahoo asked the bridge to slow down', 'rate_limited', status);
    if (status >= 500) throw new YahooApiError(`Yahoo had a problem (HTTP ${status}). Try again later.`, 'unavailable', status);
    if (status === 400 || status === 404) throw new YahooApiError(`Yahoo has no such league or team for this account (HTTP ${status})`, 'not_found', status);
    if (status < 200 || status >= 300) throw new YahooApiError(`Yahoo refused the request (HTTP ${status})`, 'refused', status);

    const content = isObject(body) ? body.fantasy_content : undefined;
    if (!isObject(content)) throw new YahooApiError('Yahoo answered without fantasy_content', 'unexpected', status);
    return content;
  }

  private async token(deviceId: string): Promise<string> {
    try {
      return await this.deps.tokens.accessToken(deviceId);
    } catch (err) {
      if (err instanceof YahooAuthError) throw new YahooApiError(err.message, err.reason, err.status);
      throw err;
    }
  }

  private async request(path: string, token: string): Promise<{ status: number; body: JsonObject | undefined }> {
    let res: Response;
    let text: string;
    try {
      res = await this.deps.fetch(`${YAHOO_API_URL}${path}?format=json`, {
        headers: { Authorization: `Bearer ${token}`, Accept: 'application/json' },
        signal: AbortSignal.timeout(TIMEOUT_MS),
      });
      text = await res.text();
    } catch {
      throw new YahooApiError("Couldn't reach Yahoo", 'unavailable');
    }
    let body: JsonObject | undefined;
    try {
      const parsed = JSON.parse(text) as Json;
      body = isObject(parsed) ? parsed : undefined;
    } catch {
      body = undefined;
    }
    return { status: res.status, body };
  }
}
