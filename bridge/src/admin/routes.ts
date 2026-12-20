import { timingSafeEqual } from 'node:crypto';
import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { isDbHealthy, type Db } from '../db/index.js';
import { VERSION } from '../version.js';
import { adminWebPage } from './page.js';

export type AdminRouteDeps = {
  db: Db;
  adminToken?: string;
  publicUrl?: string;
  demoLeague: boolean;
  integrations: {
    yahoo: boolean;
    sleeper: boolean;
    groupme: boolean;
    lights: boolean;
    apns?: boolean;
    commissionerPin: boolean;
  };
  onDeviceRevoked?: (deviceId: string) => void;
  now?: () => number;
};

export type SafePreferences = {
  nflTeamTheme: string | null;
  layout: string;
  leagueTheme: boolean;
  islandSpot: string;
  toastSpot: string;
  swearFilter: boolean;
  autoFollow: boolean;
  spoilerShield: boolean;
};

/** Extracts only non-secret TV UI preferences from a JSON request body. */
export function sanitizePreferences(body: Record<string, unknown>): SafePreferences {
  const team = typeof body.nflTeamTheme === 'string' ? body.nflTeamTheme.trim().toUpperCase().slice(0, 8) : '';
  return {
    nflTeamTheme: team || null,
    layout: typeof body.layout === 'string' ? body.layout.slice(0, 32) : 'Overlay',
    leagueTheme: Boolean(body.leagueTheme),
    islandSpot: typeof body.islandSpot === 'string' ? body.islandSpot.slice(0, 32) : 'TopCenter',
    toastSpot: typeof body.toastSpot === 'string' ? body.toastSpot.slice(0, 32) : 'TopCenter',
    swearFilter: Boolean(body.swearFilter),
    autoFollow: Boolean(body.autoFollow),
    spoilerShield: body.spoilerShield !== false,
  };
}

export function readBackupProfile(db: Db, profileId: string): { profileId: string; preferences: Record<string, unknown>; updatedAt: string } | null {
  const row = db
    .prepare('SELECT profile_id, payload, updated_at FROM cloud_backups WHERE profile_id = ?')
    .get(profileId) as BackupRow | undefined;
  if (!row) return null;
  let preferences: Record<string, unknown> = {};
  try {
    const parsed: unknown = JSON.parse(row.payload);
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      preferences = parsed as Record<string, unknown>;
    }
  } catch {
    preferences = {};
  }
  return { profileId: row.profile_id, preferences, updatedAt: row.updated_at };
}

export function writeBackupProfile(
  db: Db,
  profileId: string,
  body: Record<string, unknown>,
  now: () => number,
): { profileId: string; preferences: SafePreferences; updatedAt: string } | null {
  const cleanId = profileId.trim().slice(0, 64);
  if (!cleanId) return null;
  const safePrefs = sanitizePreferences(body);
  const updatedAt = new Date(now()).toISOString();
  db.prepare(
    `INSERT INTO cloud_backups (profile_id, payload, updated_at)
     VALUES (?, ?, ?)
     ON CONFLICT(profile_id) DO UPDATE SET payload = excluded.payload, updated_at = excluded.updated_at`,
  ).run(cleanId, JSON.stringify(safePrefs), updatedAt);
  return { profileId: cleanId, preferences: safePrefs, updatedAt };
}

type DeviceRow = {
  id: string;
  created_at: string;
  last_seen_at: string | null;
  league_id: string | null;
  team_id: string | null;
};

type BackupRow = {
  profile_id: string;
  payload: string;
  updated_at: string;
};

export function registerAdminRoutes(
  app: FastifyInstance,
  { db, adminToken, publicUrl, demoLeague, integrations, onDeviceRevoked, now = Date.now }: AdminRouteDeps,
): void {
  const startedAt = now();

  // Off unless ADMIN_TOKEN is set: the console can revoke TVs and rewrite backups, so it
  // never runs open, even on a home network.
  const authorized = (req: FastifyRequest): boolean => {
    if (!adminToken) return false;
    const header =
      typeof req.headers['x-admin-token'] === 'string'
        ? req.headers['x-admin-token']
        : typeof req.headers.authorization === 'string' && req.headers.authorization.startsWith('Bearer ')
          ? req.headers.authorization.slice(7).trim()
          : '';
    const a = Buffer.from(header);
    const b = Buffer.from(adminToken);
    return a.length === b.length && timingSafeEqual(a, b);
  };

  const refuse = (reply: FastifyReply) =>
    adminToken
      ? reply.code(403).send({ error: 'Invalid admin token' })
      : reply.code(403).send({ error: 'admin_disabled', message: 'The admin console is off. Set ADMIN_TOKEN in .env to turn it on.' });

  app.get('/admin', async (_req, reply) => {
    return reply.type('text/html; charset=utf-8').send(adminWebPage({ enabled: Boolean(adminToken) }));
  });

  app.get('/api/admin/overview', async (req, reply) => {
    if (!authorized(req)) return refuse(reply);

    const devices = db
      .prepare(
        `SELECT d.id, d.created_at, d.last_seen_at, s.league_id, s.team_id
         FROM devices d
         LEFT JOIN device_settings s ON s.device_id = d.id
         ORDER BY COALESCE(d.last_seen_at, d.created_at) DESC
         LIMIT 50`,
      )
      .all() as DeviceRow[];

    const backups = db
      .prepare('SELECT profile_id, updated_at FROM cloud_backups ORDER BY updated_at DESC LIMIT 50')
      .all() as Array<{ profile_id: string; updated_at: string }>;

    const devicesCount = (db.prepare('SELECT COUNT(*) AS c FROM devices').get() as { c: number }).c;
    const backupsCount = (db.prepare('SELECT COUNT(*) AS c FROM cloud_backups').get() as { c: number }).c;
    const commishCount = (db.prepare('SELECT COUNT(*) AS c FROM commissioner_posts').get() as { c: number }).c;
    const chatCount = (db.prepare('SELECT COUNT(*) AS c FROM chat_messages').get() as { c: number }).c;

    return reply.send({
      status: {
        ok: isDbHealthy(db),
        version: VERSION,
        uptimeSec: Math.max(0, Math.floor((now() - startedAt) / 1000)),
        publicUrl: publicUrl ?? null,
        demoLeague,
        integrations,
        counts: {
          devices: devicesCount,
          commissionerPosts: commishCount,
          chatMessages: chatCount,
          backups: backupsCount,
        },
      },
      devices: devices.map((d) => ({
        id: d.id,
        createdAt: d.created_at,
        lastSeenAt: d.last_seen_at,
        leagueId: d.league_id,
        teamId: d.team_id,
      })),
      backups: backups.map((b) => ({
        profileId: b.profile_id,
        updatedAt: b.updated_at,
      })),
    });
  });

  app.delete('/api/admin/devices/:id', async (req, reply) => {
    if (!authorized(req)) return refuse(reply);
    const { id } = req.params as { id: string };
    const res = db.prepare('DELETE FROM devices WHERE id = ?').run(id);
    if (res.changes === 0) return reply.code(404).send({ error: 'Device not found' });
    onDeviceRevoked?.(id);
    return reply.send({ ok: true });
  });

  app.get('/api/admin/backups/:profileId', async (req, reply) => {
    if (!authorized(req)) return refuse(reply);
    const { profileId } = req.params as { profileId: string };
    const found = readBackupProfile(db, profileId);
    if (!found) return reply.code(404).send({ error: 'Backup not found' });
    return reply.send(found);
  });

  app.put('/api/admin/backups/:profileId', async (req, reply) => {
    if (!authorized(req)) return refuse(reply);
    const { profileId } = req.params as { profileId: string };
    const saved = writeBackupProfile(db, profileId, (req.body ?? {}) as Record<string, unknown>, now);
    if (!saved) return reply.code(400).send({ error: 'Invalid profileId' });
    return reply.send(saved);
  });
}
