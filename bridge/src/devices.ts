import { randomUUID } from 'node:crypto';
import type { Db } from './db/index.js';
import { hashToken, newToken } from './secrets.js';

/** A TV or phone paired with the bridge. */
export type Device = { deviceId: string };

/** How long after an approving device was last seen it still has to say yes to new pairings. */
export const APPROVER_AWAY_MS = 30 * 24 * 60 * 60_000;

/** Paired devices. Their tokens are kept only as hashes. */
export class Devices {
  constructor(
    private readonly db: Db,
    private readonly now: () => number,
  ) {}

  /** Adds a device. Its token is returned this once, and never stored. */
  add(): { deviceId: string; deviceToken: string } {
    const deviceId = randomUUID();
    const deviceToken = newToken();
    this.db
      .prepare('INSERT INTO devices (id, token_hash, created_at) VALUES (?, ?, ?)')
      .run(deviceId, hashToken(deviceToken), new Date(this.now()).toISOString());
    return { deviceId, deviceToken };
  }

  /** The device a token belongs to, or null. */
  verify(token: string): Device | null {
    const deviceId = this.db.prepare('SELECT id FROM devices WHERE token_hash = ?').pluck().get(hashToken(token)) as string | undefined;
    return deviceId ? { deviceId } : null;
  }

  /** A device said it can show "Let this device pair?": from now on new pairings wait for a yes from one like it. */
  canApprove(deviceId: string): void {
    this.db.prepare('UPDATE devices SET approves = 1 WHERE id = ? AND approves = 0').run(deviceId);
  }

  /**
   * Whether a device that can approve pairings has been here lately. One that's been gone
   * longer than APPROVER_AWAY_MS (given away, reset) stops holding new pairings up.
   */
  hasApprover(): boolean {
    const since = new Date(this.now() - APPROVER_AWAY_MS).toISOString();
    return this.db.prepare('SELECT 1 FROM devices WHERE approves = 1 AND last_seen_at > ? LIMIT 1').pluck().get(since) === 1;
  }

  /** Forgets a device, with everything kept for it. */
  remove(deviceId: string): void {
    this.db.prepare('DELETE FROM devices WHERE id = ?').run(deviceId);
  }

  /** Notes that a device connected. A device that never has is dropped when its pairing expires. */
  seen(deviceId: string): void {
    this.db.prepare('UPDATE devices SET last_seen_at = ? WHERE id = ?').run(new Date(this.now()).toISOString(), deviceId);
  }
}
