import { z } from 'zod';
import type { Db } from './db/index.js';
import { seal, unseal } from './secrets.js';
import { LEAGUE_KEY, TEAM_KEY } from './yahoo/api.js';

const httpLink = z
  .string()
  .max(2048)
  .refine((link) => {
    try {
      const { protocol } = new URL(link);
      return protocol === 'http:' || protocol === 'https:';
    } catch {
      return false;
    }
  }, 'must be an http or https link');

/**
 * A source the TV plays from (docs/bridge-api.md). Its links can hold a login, so the
 * bridge keeps them sealed and never logs them.
 */
export const sourceSchema = z.object({
  id: z.string().min(1).max(64),
  label: z.string().min(1).max(100),
  kind: z.enum(['xtream', 'm3u', 'app']),
  badge: z.enum(['iptv', 'antenna', 'tve', 'app']),
  m3uUrl: httpLink.optional(),
  xmltvUrl: httpLink.optional(),
  maxStreams: z.number().int().min(0).max(50),
  priority: z.number().int().min(0).max(1000),
  defaultDelaySec: z.number().min(0).max(600),
});

export type Source = z.infer<typeof sourceSchema>;

/** A Sleeper league id prefixed by SleeperLeagues, such as `sleeper:123456789`. */
export const SLEEPER_LEAGUE_KEY = /^sleeper:[A-Za-z0-9_-]+$/;

/** A Sleeper team id prefixed by SleeperLeagues, such as `sleeper:123456789.r.3`. */
export const SLEEPER_TEAM_KEY = /^sleeper:[A-Za-z0-9_-]+\.r\.\d+$/;

/** How many teams one device can follow (HANDOFF 4.10). */
export const MAX_TEAMS = 8;

const leagueIdSchema = z
  .string()
  .refine((v) => LEAGUE_KEY.test(v) || SLEEPER_LEAGUE_KEY.test(v), 'must be a Yahoo league key, such as 470.l.10001');

const teamIdSchema = z
  .string()
  .refine((v) => TEAM_KEY.test(v) || SLEEPER_TEAM_KEY.test(v), 'must be a Yahoo team key, such as 470.l.10001.t.3');

/** One followed team: its league, and the team's id, which is its `teamKey` (HANDOFF 4.10). */
export const teamSchema = z.object({ leagueId: leagueIdSchema, teamId: teamIdSchema });

/**
 * The body of PUT /device/settings. `leagueId` and `teamId` are the active team. Without
 * `sources`, the ones kept before stay. Without `teams`, the followed teams stay and the
 * active one joins them; with it, they become those teams.
 */
export const deviceSettingsSchema = z.object({
  leagueId: leagueIdSchema,
  teamId: teamIdSchema,
  sources: z.array(sourceSchema).max(20).optional(),
  teams: z.array(teamSchema).min(1).max(MAX_TEAMS).optional(),
});

export type DeviceSettingsInput = z.infer<typeof deviceSettingsSchema>;

/** A followed team. Its `teamId` is its `teamKey`. */
export type Team = z.infer<typeof teamSchema>;

/** What a device follows: its active league and team, and the sources it watches from. */
export type DeviceSettings = { leagueId: string; teamId: string; sources: Source[] };

/** Each device's settings, with its sources sealed under TOKEN_ENCRYPTION_KEY. */
export class DeviceSettingsStore {
  constructor(private readonly deps: { db: Db; key: Buffer; now: () => number }) {}

  save(deviceId: string, settings: DeviceSettingsInput): void {
    const { db, key, now } = this.deps;
    db.prepare(
      `INSERT INTO device_settings (device_id, league_id, team_id, sources, updated_at)
       VALUES (@deviceId, @leagueId, @teamId, @sources, @updatedAt)
       ON CONFLICT (device_id) DO UPDATE SET
         league_id = excluded.league_id,
         team_id = excluded.team_id,
         sources = COALESCE(excluded.sources, device_settings.sources),
         updated_at = excluded.updated_at`,
    ).run({
      deviceId,
      leagueId: settings.leagueId,
      teamId: settings.teamId,
      sources: settings.sources ? seal(key, JSON.stringify(settings.sources), sourcesContext(deviceId)) : null,
      updatedAt: new Date(now()).toISOString(),
    });
    if (settings.teams) this.replaceTeams(deviceId, settings.teams);
    this.include(deviceId, { leagueId: settings.leagueId, teamId: settings.teamId });
  }

  /**
   * Every team a device follows, in the order it added them, the active one among them.
   * Empty before it has picked one.
   */
  teams(deviceId: string): Team[] {
    const rows = this.deps.db
      .prepare('SELECT team_key, league_id FROM device_teams WHERE device_id = ? ORDER BY position, added_at')
      .all(deviceId) as { team_key: string; league_id: string }[];
    return rows.map((r) => ({ leagueId: r.league_id, teamId: r.team_key }));
  }

  /**
   * Follows one more team. The device's first team becomes its active one. `full` when it
   * already follows MAX_TEAMS, `exists` when it follows this one.
   */
  addTeam(deviceId: string, team: Team): 'added' | 'exists' | 'full' {
    const teams = this.teams(deviceId);
    if (teams.some((t) => t.teamId === team.teamId)) return 'exists';
    if (teams.length >= MAX_TEAMS) return 'full';
    if (!this.following(deviceId)) this.save(deviceId, team);
    else this.include(deviceId, team);
    return 'added';
  }

  /**
   * Stops following a team. When it was the active one, the first team left takes over.
   * A device always keeps one team: `last` when this is the only one.
   */
  removeTeam(deviceId: string, teamKey: string): 'removed' | 'not_found' | 'last' {
    const teams = this.teams(deviceId);
    if (!teams.some((t) => t.teamId === teamKey)) return 'not_found';
    if (teams.length === 1) return 'last';
    this.deps.db.prepare('DELETE FROM device_teams WHERE device_id = ? AND team_key = ?').run(deviceId, teamKey);
    if (this.following(deviceId)?.teamId === teamKey) {
      const next = teams.find((t) => t.teamId !== teamKey)!;
      this.select(deviceId, next.teamId);
    }
    return 'removed';
  }

  /** Makes one of the device's followed teams the active one. False when it doesn't follow that team. */
  select(deviceId: string, teamKey: string): boolean {
    const team = this.teams(deviceId).find((t) => t.teamId === teamKey);
    if (!team) return false;
    this.deps.db
      .prepare('UPDATE device_settings SET league_id = ?, team_id = ?, updated_at = ? WHERE device_id = ?')
      .run(team.leagueId, team.teamId, new Date(this.deps.now()).toISOString(), deviceId);
    return true;
  }

  /** Adds a team to the end of the device's followed teams, unless it's there already. */
  private include(deviceId: string, team: Team): void {
    const { db, now } = this.deps;
    const position = (db.prepare('SELECT COALESCE(MAX(position) + 1, 0) FROM device_teams WHERE device_id = ?').pluck().get(deviceId) as number) ?? 0;
    db.prepare(
      `INSERT INTO device_teams (device_id, team_key, league_id, position, added_at)
       VALUES (?, ?, ?, ?, ?)
       ON CONFLICT (device_id, team_key) DO NOTHING`,
    ).run(deviceId, team.teamId, team.leagueId, position, new Date(now()).toISOString());
  }

  private replaceTeams(deviceId: string, teams: readonly Team[]): void {
    const { db, now } = this.deps;
    const at = new Date(now()).toISOString();
    db.transaction(() => {
      db.prepare('DELETE FROM device_teams WHERE device_id = ?').run(deviceId);
      const insert = db.prepare(
        `INSERT INTO device_teams (device_id, team_key, league_id, position, added_at) VALUES (?, ?, ?, ?, ?)
         ON CONFLICT (device_id, team_key) DO NOTHING`,
      );
      teams.forEach((t, i) => insert.run(deviceId, t.teamId, t.leagueId, i, at));
    })();
  }

  /** The league and team a device follows, or null before it has picked one. Leaves the sources sealed. */
  following(deviceId: string): { leagueId: string; teamId: string } | null {
    const row = this.deps.db.prepare('SELECT league_id, team_id FROM device_settings WHERE device_id = ?').get(deviceId) as
      | { league_id: string; team_id: string }
      | undefined;
    return row ? { leagueId: row.league_id, teamId: row.team_id } : null;
  }

  /** A device's settings, or null before it has picked a league. */
  get(deviceId: string): DeviceSettings | null {
    const { db, key } = this.deps;
    const row = db.prepare('SELECT league_id, team_id, sources FROM device_settings WHERE device_id = ?').get(deviceId) as
      | { league_id: string; team_id: string; sources: string | null }
      | undefined;
    if (!row) return null;
    const sources = row.sources ? z.array(sourceSchema).parse(JSON.parse(unseal(key, row.sources, sourcesContext(deviceId)))) : [];
    return { leagueId: row.league_id, teamId: row.team_id, sources };
  }
}

/** Binds a device's sealed sources to it, so they never open in another device's row. */
function sourcesContext(deviceId: string): string {
  return `device:${deviceId}:sources`;
}
