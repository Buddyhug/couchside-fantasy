import type { Db } from '../db/index.js';
import type { ChannelOverride } from './channels.js';

/** Where channel picks are kept. The live hub reads and writes them; a replay can keep them in memory. */
export interface OverrideStore {
  all(): ChannelOverride[];
  /** Picks a channel for a game, or with null goes back to the matcher's own pick. */
  set(gameId: string, pick: { sourceId: string; channelId: string } | null, deviceId: string): void;
}

/** Channel picks kept in the bridge's database (migration 3), so they outlast a restart. */
export class DbOverrides implements OverrideStore {
  constructor(
    private readonly db: Db,
    private readonly now: () => number = Date.now,
  ) {}

  all(): ChannelOverride[] {
    return this.db
      .prepare('SELECT game_id AS gameId, source_id AS sourceId, channel_id AS channelId FROM channel_overrides ORDER BY game_id')
      .all() as ChannelOverride[];
  }

  set(gameId: string, pick: { sourceId: string; channelId: string } | null, deviceId: string): void {
    if (!pick) {
      this.db.prepare('DELETE FROM channel_overrides WHERE game_id = ?').run(gameId);
      return;
    }
    this.db
      .prepare(
        `INSERT INTO channel_overrides (game_id, source_id, channel_id, device_id, updated_at) VALUES (?, ?, ?, ?, ?)
         ON CONFLICT (game_id) DO UPDATE SET source_id = excluded.source_id, channel_id = excluded.channel_id,
           device_id = excluded.device_id, updated_at = excluded.updated_at`,
      )
      .run(gameId, pick.sourceId, pick.channelId, deviceId, new Date(this.now()).toISOString());
  }
}

/** Channel picks for this run only. */
export class MemoryOverrides implements OverrideStore {
  readonly #picks = new Map<string, ChannelOverride>();

  all(): ChannelOverride[] {
    return [...this.#picks.values()];
  }

  set(gameId: string, pick: { sourceId: string; channelId: string } | null): void {
    if (pick) this.#picks.set(gameId, { gameId, ...pick });
    else this.#picks.delete(gameId);
  }
}
