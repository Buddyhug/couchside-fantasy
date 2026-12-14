import type { Db } from '../db/index.js';
import { seal, unseal } from '../secrets.js';
import { refreshTokens, YahooAuthError, type Fetch, type YahooApp, type YahooTokens } from './oauth.js';

/** An access token is renewed once it has less than this left. */
export const REFRESH_EARLY_MS = 60_000;

export type YahooTokenStoreDeps = {
  db: Db;
  /** TOKEN_ENCRYPTION_KEY. */
  key: Buffer;
  app: YahooApp;
  fetch: Fetch;
  now: () => number;
};

type Row = {
  refresh_token: string;
  access_token: string;
  access_expires_at: string;
  needs_reauth: number;
};

/**
 * Each paired device's Yahoo tokens, sealed in the database, and a working access token
 * on request: renewed with the refresh token when it's close to running out, so nobody
 * signs in again unless Yahoo takes the sign-in back.
 */
export class YahooTokenStore {
  /** Renewals under way, by device: one at a time, since Yahoo may replace the refresh token. */
  private readonly renewing = new Map<string, Promise<string>>();

  constructor(private readonly deps: YahooTokenStoreDeps) {}

  /** Keeps a device's tokens, which ends any need to sign in again. */
  save(deviceId: string, tokens: YahooTokens): void {
    const { db, key, now } = this.deps;
    db.prepare(
      `INSERT INTO yahoo_tokens (device_id, refresh_token, access_token, access_expires_at, yahoo_guid, needs_reauth, updated_at)
       VALUES (@deviceId, @refreshToken, @accessToken, @expiresAt, @guid, 0, @updatedAt)
       ON CONFLICT (device_id) DO UPDATE SET
         refresh_token = excluded.refresh_token,
         access_token = excluded.access_token,
         access_expires_at = excluded.access_expires_at,
         yahoo_guid = COALESCE(excluded.yahoo_guid, yahoo_tokens.yahoo_guid),
         needs_reauth = 0,
         updated_at = excluded.updated_at`,
    ).run({
      deviceId,
      refreshToken: seal(key, tokens.refreshToken, context(deviceId, 'refresh')),
      accessToken: seal(key, tokens.accessToken, context(deviceId, 'access')),
      expiresAt: new Date(tokens.expiresAt).toISOString(),
      guid: tokens.guid ?? null,
      updatedAt: new Date(now()).toISOString(),
    });
  }

  /** Whether the device has to sign in to Yahoo again before the bridge can read its leagues. */
  needsReauth(deviceId: string): boolean {
    const row = this.row(deviceId);
    return !row || row.needs_reauth === 1;
  }

  /**
   * An access token that works for at least another minute, renewed first when it's
   * closer than that to running out. Throws YahooAuthError; with reason `reauth`, the
   * device has to pair again, and that's remembered until it does.
   */
  async accessToken(deviceId: string): Promise<string> {
    const row = this.row(deviceId);
    if (!row) throw new YahooAuthError('This device has no Yahoo sign-in', 'reauth');
    if (row.needs_reauth === 1) throw new YahooAuthError('Yahoo needs this device to sign in again', 'reauth');
    if (Date.parse(row.access_expires_at) - this.deps.now() > REFRESH_EARLY_MS) {
      return unseal(this.deps.key, row.access_token, context(deviceId, 'access'));
    }

    let renewal = this.renewing.get(deviceId);
    if (!renewal) {
      renewal = this.renew(deviceId, row).finally(() => this.renewing.delete(deviceId));
      this.renewing.set(deviceId, renewal);
    }
    return renewal;
  }

  /**
   * Treats the device's access token as used up, so the next accessToken() renews it:
   * for when Yahoo turns a token down before its time.
   */
  forgetAccessToken(deviceId: string): void {
    this.deps.db.prepare('UPDATE yahoo_tokens SET access_expires_at = ? WHERE device_id = ?').run(new Date(0).toISOString(), deviceId);
  }

  private async renew(deviceId: string, row: Row): Promise<string> {
    const { key, app, fetch, now } = this.deps;
    const refreshToken = unseal(key, row.refresh_token, context(deviceId, 'refresh'));
    try {
      const tokens = await refreshTokens(app, refreshToken, fetch, now());
      this.save(deviceId, tokens);
      return tokens.accessToken;
    } catch (err) {
      if (err instanceof YahooAuthError) {
        if (err.reason === 'reauth') {
          this.deps.db.prepare('UPDATE yahoo_tokens SET needs_reauth = 1, updated_at = ? WHERE device_id = ?').run(new Date(now()).toISOString(), deviceId);
        } else if (err.reason === 'unavailable' && Date.parse(row.access_expires_at) > now()) {
          // Yahoo is out for a moment, and the token in hand still has a little time on it.
          return unseal(key, row.access_token, context(deviceId, 'access'));
        }
      }
      throw err;
    }
  }

  private row(deviceId: string): Row | undefined {
    return this.deps.db
      .prepare('SELECT refresh_token, access_token, access_expires_at, needs_reauth FROM yahoo_tokens WHERE device_id = ?')
      .get(deviceId) as Row | undefined;
  }
}

/** What a device's sealed token is bound to, so neither token opens in the other's place or another device's row. */
function context(deviceId: string, which: 'refresh' | 'access'): string {
  return `yahoo:${deviceId}:${which}`;
}
