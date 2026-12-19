import { timingSafeEqual } from 'node:crypto';
import type { FastifyInstance, FastifyRequest } from 'fastify';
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
    commissionerPin: boolean;
  };
  now?: () => number;
};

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
  { db, adminToken, publicUrl, demoLeague, integrations, now = Date.now }: AdminRouteDeps,
): void {
  const startedAt = now();

  const authorized = (req: FastifyRequest): boolean => {
    if (!adminToken) return true;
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

  app.get('/admin', async (_req, reply) => {
    return reply.type('text/html; charset=utf-8').send(adminWebPage({ tokenRequired: Boolean(adminToken) }));
  });

  app.get('/api/admin/overview', async (req, reply) => {
    if (!authorized(req)) return reply.code(403).send({ error: 'Invalid admin token' });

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
          devices: devices.length,
          commissionerPosts: commishCount,
          chatMessages: chatCount,
          backups: backups.length,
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
    if (!authorized(req)) return reply.code(403).send({ error: 'Invalid admin token' });
    const { id } = req.params as { id: string };
    const res = db.prepare('DELETE FROM devices WHERE id = ?').run(id);
    if (res.changes === 0) return reply.code(404).send({ error: 'Device not found' });
    return reply.send({ ok: true });
  });

  app.get('/api/admin/backups/:profileId', async (req, reply) => {
    if (!authorized(req)) return reply.code(403).send({ error: 'Invalid admin token' });
    const { profileId } = req.params as { profileId: string };
    const row = db
      .prepare('SELECT profile_id, payload, updated_at FROM cloud_backups WHERE profile_id = ?')
      .get(profileId) as BackupRow | undefined;
    if (!row) return reply.code(404).send({ error: 'Backup not found' });
    return reply.send({
      profileId: row.profile_id,
      preferences: JSON.parse(row.payload) as Record<string, unknown>,
      updatedAt: row.updated_at,
    });
  });

  app.put('/api/admin/backups/:profileId', async (req, reply) => {
    if (!authorized(req)) return reply.code(403).send({ error: 'Invalid admin token' });
    const { profileId } = req.params as { profileId: string };
    const cleanId = profileId.trim().slice(0, 64);
    if (!cleanId) return reply.code(400).send({ error: 'Invalid profileId' });
    const body = (req.body ?? {}) as Record<string, unknown>;
    // Only persist non-secret UI preferences.
    const safePrefs = {
      nflTeamTheme: typeof body.nflTeamTheme === 'string' ? body.nflTeamTheme : null,
      layout: typeof body.layout === 'string' ? body.layout : 'Overlay',
      leagueTheme: Boolean(body.leagueTheme),
      islandSpot: typeof body.islandSpot === 'string' ? body.islandSpot : 'TopCenter',
      toastSpot: typeof body.toastSpot === 'string' ? body.toastSpot : 'TopCenter',
      swearFilter: Boolean(body.swearFilter),
      autoFollow: Boolean(body.autoFollow),
      spoilerShield: body.spoilerShield !== false,
    };
    const updatedAt = new Date(now()).toISOString();
    db.prepare(
      `INSERT INTO cloud_backups (profile_id, payload, updated_at)
       VALUES (?, ?, ?)
       ON CONFLICT(profile_id) DO UPDATE SET payload = excluded.payload, updated_at = excluded.updated_at`,
    ).run(cleanId, JSON.stringify(safePrefs), updatedAt);
    return reply.send({ profileId: cleanId, preferences: safePrefs, updatedAt });
  });
}
