import { z } from 'zod';
import type { Db } from '../db/index.js';

/** The most ESPN leagues one device can add. */
export const MAX_ESPN_LEAGUES = 8;

/**
 * An ESPN league as a person can paste it: the number, or a link from ESPN's site with
 * `leagueId=` in it (fantasy.espn.com/football/league?leagueId=123456).
 */
export const espnLeagueInputSchema = z
  .union([z.string(), z.number()])
  .transform((value, ctx) => {
    const text = String(value).trim();
    const id = /^\d{1,12}$/.test(text) ? text : /[?&]leagueId=(\d{1,12})(?:&|#|$)/.exec(text)?.[1];
    if (!id) {
      ctx.addIssue({ code: 'custom', message: 'must be an ESPN league ID or a link with leagueId= in it' });
      return z.NEVER;
    }
    return id;
  });

/** The body of PUT /device/espn. */
export const espnLeagueSchema = z.object({
  league: espnLeagueInputSchema,
  team: z.coerce.number().int().min(1).max(1000),
});

export type EspnFollow = { leagueId: string; teamId: number };

/** The public ESPN leagues each device added, with its team in each (docs/bridge-api.md, ESPN leagues). */
export class EspnLeagueStore {
  constructor(private readonly deps: { db: Db; now: () => number }) {}

  list(deviceId: string): EspnFollow[] {
    const rows = this.deps.db
      .prepare('SELECT league_id, team_id FROM espn_leagues WHERE device_id = ? ORDER BY added_at, league_id')
      .all(deviceId) as { league_id: string; team_id: number }[];
    return rows.map((r) => ({ leagueId: r.league_id, teamId: r.team_id }));
  }

  /** Adds a league, or changes the team in one already added. False when the device is at its limit. */
  save(deviceId: string, leagueId: string, teamId: number): boolean {
    const known = this.list(deviceId);
    if (!known.some((f) => f.leagueId === leagueId) && known.length >= MAX_ESPN_LEAGUES) return false;
    this.deps.db
      .prepare(
        `INSERT INTO espn_leagues (device_id, league_id, team_id, added_at) VALUES (?, ?, ?, ?)
         ON CONFLICT (device_id, league_id) DO UPDATE SET team_id = excluded.team_id`,
      )
      .run(deviceId, leagueId, teamId, new Date(this.deps.now()).toISOString());
    return true;
  }

  /** True if the device had the league. */
  remove(deviceId: string, leagueId: string): boolean {
    return this.deps.db.prepare('DELETE FROM espn_leagues WHERE device_id = ? AND league_id = ?').run(deviceId, leagueId).changes > 0;
  }
}
