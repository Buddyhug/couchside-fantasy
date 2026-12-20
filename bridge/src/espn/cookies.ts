import { z } from 'zod';
import type { Db } from '../db/index.js';
import { seal, unseal } from '../secrets.js';

/** A device's ESPN sign-in, for private leagues: the `espn_s2` and `SWID` cookies from espn.com. */
export type EspnCookies = { espnS2: string; swid: string };

/**
 * `espn_s2` as a browser shows it: a long URL-encoded string. No spaces, semicolons or
 * quotes, so it can't break out of the Cookie header it goes into.
 */
export const espnS2Schema = z
  .string()
  .trim()
  .min(20, 'espn_s2 is too short: copy the whole value')
  .max(2000, 'espn_s2 is too long')
  .regex(/^[A-Za-z0-9%+/=_.\-]+$/, "espn_s2 has characters ESPN's cookie doesn't have");

/** `SWID`: a GUID, with or without its braces. Kept as ESPN writes it: upper case, in braces. */
export const swidSchema = z
  .string()
  .trim()
  .transform((s, ctx) => {
    const m = /^\{?([0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12})\}?$/.exec(s);
    if (!m) {
      ctx.addIssue({ code: 'custom', message: 'SWID looks like {1A2B3C4D-…}: copy the whole value, braces included' });
      return z.NEVER;
    }
    return `{${m[1]!.toUpperCase()}}`;
  });

/** The body of PUT /device/espn/cookies. */
export const espnCookiesSchema = z.object({ espnS2: espnS2Schema, swid: swidSchema });

/** The Cookie header for ESPN's API. */
export function cookieHeader({ espnS2, swid }: EspnCookies): string {
  return `espn_s2=${espnS2}; SWID=${swid}`;
}

const context = (deviceId: string, which: 'espn_s2' | 'swid') => `espn:${deviceId}:${which}`;

/**
 * Each device's ESPN cookies, sealed with TOKEN_ENCRYPTION_KEY like Yahoo's tokens. They're
 * only ever sent to ESPN's API, on that device's reads, and never logged or sent back.
 */
export class EspnCookieStore {
  constructor(private readonly deps: { db: Db; key: Buffer; now: () => number }) {}

  get(deviceId: string): EspnCookies | undefined {
    const row = this.deps.db.prepare('SELECT espn_s2, swid FROM espn_cookies WHERE device_id = ?').get(deviceId) as
      | { espn_s2: string; swid: string }
      | undefined;
    if (!row) return undefined;
    try {
      return { espnS2: unseal(this.deps.key, row.espn_s2, context(deviceId, 'espn_s2')), swid: unseal(this.deps.key, row.swid, context(deviceId, 'swid')) };
    } catch {
      // Sealed under another TOKEN_ENCRYPTION_KEY: as good as not set.
      return undefined;
    }
  }

  /** When the device's cookies were set, or undefined. Says nothing about the values. */
  updatedAt(deviceId: string): string | undefined {
    const row = this.deps.db.prepare('SELECT updated_at FROM espn_cookies WHERE device_id = ?').get(deviceId) as { updated_at: string } | undefined;
    return row && this.get(deviceId) ? row.updated_at : undefined;
  }

  save(deviceId: string, cookies: EspnCookies): void {
    const { db, key, now } = this.deps;
    db.prepare(
      `INSERT INTO espn_cookies (device_id, espn_s2, swid, updated_at) VALUES (?, ?, ?, ?)
       ON CONFLICT (device_id) DO UPDATE SET espn_s2 = excluded.espn_s2, swid = excluded.swid, updated_at = excluded.updated_at`,
    ).run(deviceId, seal(key, cookies.espnS2, context(deviceId, 'espn_s2')), seal(key, cookies.swid, context(deviceId, 'swid')), new Date(now()).toISOString());
  }

  /** True if the device had cookies. */
  remove(deviceId: string): boolean {
    return this.deps.db.prepare('DELETE FROM espn_cookies WHERE device_id = ?').run(deviceId).changes > 0;
  }
}
