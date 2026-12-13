import { randomUUID } from 'node:crypto';
import type { Db } from './db/index.js';
import { hashToken, newToken } from './secrets.js';

/** A TV or phone paired with the bridge. */
export type Device = { deviceId: string };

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

  /** Notes that a device connected. A device that never has is dropped when its pairing expires. */
  seen(deviceId: string): void {
    this.db.prepare('UPDATE devices SET last_seen_at = ? WHERE id = ?').run(new Date(this.now()).toISOString(), deviceId);
  }
}
