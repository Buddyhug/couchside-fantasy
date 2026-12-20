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

/** The body of PUT /device/settings. Without `sources`, the ones kept before stay. */
export const deviceSettingsSchema = z.object({
  leagueId: z
    .string()
    .refine((v) => LEAGUE_KEY.test(v) || SLEEPER_LEAGUE_KEY.test(v), 'must be a Yahoo league key, such as 470.l.10001'),
  teamId: z
    .string()
    .refine((v) => TEAM_KEY.test(v) || SLEEPER_TEAM_KEY.test(v), 'must be a Yahoo team key, such as 470.l.10001.t.3'),
  sources: z.array(sourceSchema).max(20).optional(),
});

export type DeviceSettingsInput = z.infer<typeof deviceSettingsSchema>;

/** What a device follows: a Yahoo league and team, and the sources it watches from. */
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
