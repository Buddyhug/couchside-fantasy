import { z } from 'zod';
import type { Db } from '../db/index.js';

/**
 * A Sleeper username as the bridge accepts it. Sleeper's own usernames are letters, digits
 * and underscores; this is a little looser, but never lets a slash or space into a URL path.
 */
export const sleeperUsernameSchema = z
  .string()
  .trim()
  .min(1, 'must not be empty')
  .max(64, 'must be at most 64 characters')
  .regex(/^[A-Za-z0-9_.-]+$/, 'must be a Sleeper username: letters, digits and underscores');

/** The body of PUT /device/sleeper. */
export const sleeperAccountSchema = z.object({ username: sleeperUsernameSchema });

/** Each device's own Sleeper username (docs/bridge-api.md, Sleeper accounts). */
export class SleeperAccountStore {
  constructor(private readonly deps: { db: Db; now: () => number }) {}

  /** The username a device set, or undefined when it uses the bridge's SLEEPER_USERNAME. */
  username(deviceId: string): string | undefined {
    const row = this.deps.db.prepare('SELECT username FROM sleeper_accounts WHERE device_id = ?').get(deviceId) as
      | { username: string }
      | undefined;
    return row?.username;
  }

  save(deviceId: string, username: string): void {
    this.deps.db
      .prepare(
        `INSERT INTO sleeper_accounts (device_id, username, updated_at) VALUES (?, ?, ?)
         ON CONFLICT (device_id) DO UPDATE SET username = excluded.username, updated_at = excluded.updated_at`,
      )
      .run(deviceId, username, new Date(this.deps.now()).toISOString());
  }

  /** Forgets a device's username, so it goes back to the bridge's. True if it had one. */
  remove(deviceId: string): boolean {
    return this.deps.db.prepare('DELETE FROM sleeper_accounts WHERE device_id = ?').run(deviceId).changes > 0;
  }
}
