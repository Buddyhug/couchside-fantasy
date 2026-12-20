import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { readBackupProfile, writeBackupProfile } from './admin/routes.js';
import type { Db } from './db/index.js';
import { deviceSettingsSchema, SLEEPER_TEAM_KEY, type DeviceSettingsStore } from './device-settings.js';
import { ApnsTokenStore } from './push/apns.js';
import { YahooApiError } from './yahoo/api.js';
import { leagueKeyOf } from './yahoo/leagues.js';
import type { YahooLeagues } from './yahoo/reader.js';

/** Where the device's leagues come from: Yahoo, or a replay's recording. */
export type LeagueLister = Pick<YahooLeagues, 'leagues'>;

export type DeviceRoutesDeps = {
  /** The device whose token is in the request's Authorization header, or null. */
  authenticate: (req: FastifyRequest) => string | null;
  /** Database for device-authenticated UI preference backups. */
  db: Db;
  /** Null until .env has the Yahoo settings, unless a replay stands in for Yahoo. */
  leagues: LeagueLister | null;
  /** Where a device's pick is kept. Replay's demo league keeps none. */
  settings: Pick<DeviceSettingsStore, 'save'> | null;
  /** What .env still needs, while `leagues` is null. */
  missing: readonly string[];
  /** Called after a device's settings are saved, so its live data follows the new league or team. */
  onSettingsSaved?: (deviceId: string) => void;
  now?: () => number;
};

/** GET /leagues and PUT /device/settings, for paired devices (docs/bridge-api.md). */
export function registerDeviceRoutes(app: FastifyInstance, deps: DeviceRoutesDeps): void {
  app.get('/leagues', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    if (!deps.leagues) return notSetUp(reply, deps.missing);
    try {
      return await deps.leagues.leagues(deviceId);
    } catch (err) {
      return yahooFailure(req, reply, err);
    }
  });

  app.put('/device/settings', { bodyLimit: 64 * 1024 }, async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    if (!deps.leagues || !deps.settings) return notSetUp(reply, deps.missing);

    // Messages name the field and what's wrong with it, never its value: links can hold a login.
    const parsed = deviceSettingsSchema.safeParse(req.body);
    if (!parsed.success) {
      const issue = parsed.error.issues[0];
      const field = issue?.path.length ? `${issue.path.join('.')}: ` : '';
      return reply.code(400).send({ error: 'bad_request', message: `${field}${issue?.message ?? 'not valid settings'}` });
    }

    const { leagueId, teamId } = parsed.data;
    let leagues;
    try {
      leagues = await deps.leagues.leagues(deviceId);
    } catch (err) {
      return yahooFailure(req, reply, err);
    }
    if (!leagues.some((league) => league.leagueId === leagueId)) {
      return reply.code(400).send({ error: 'unknown_league', message: "This device's Yahoo account has no team in that league this season." });
    }
    if (leagueOfTeam(teamId) !== leagueId) {
      return reply.code(400).send({ error: 'unknown_team', message: 'That team is in another league.' });
    }
    deps.settings.save(deviceId, parsed.data);
    deps.onSettingsSaved?.(deviceId);
    return reply.code(204).send();
  });

  /** Device-authenticated UI preference sync (independent of ADMIN_TOKEN). */
  app.get('/device/preferences', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const q = req.query as Record<string, unknown> | undefined;
    const profileId = typeof q?.profileId === 'string' && q.profileId.trim() ? q.profileId.trim().slice(0, 64) : 'shield-tv';
    const found = readBackupProfile(deps.db, profileId);
    if (!found) return reply.code(404).send({ error: 'not_found', message: 'No saved preferences for that profile.' });
    return reply.send(found);
  });

  app.put('/device/preferences', { bodyLimit: 16 * 1024 }, async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const q = req.query as Record<string, unknown> | undefined;
    const profileId = typeof q?.profileId === 'string' && q.profileId.trim() ? q.profileId.trim().slice(0, 64) : 'shield-tv';
    const saved = writeBackupProfile(deps.db, profileId, (req.body ?? {}) as Record<string, unknown>, deps.now ?? Date.now);
    if (!saved) return reply.code(400).send({ error: 'bad_request', message: 'Invalid profileId.' });
    return reply.send(saved);
  });

  /** iPhone companion Live Activity push-to-update token registration (HANDOFF §4.8). */
  const apnsTokens = new ApnsTokenStore(deps.db, deps.now ?? Date.now);
  app.post('/device/push-token', { bodyLimit: 4 * 1024 }, async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const body = (req.body ?? {}) as Record<string, unknown>;
    const token = typeof body.pushToken === 'string' ? body.pushToken : '';
    if (!apnsTokens.save(deviceId, token)) {
      return reply.code(400).send({ error: 'bad_request', message: 'pushToken must be a hex APNs Live Activity token.' });
    }
    return reply.code(204).send();
  });

  app.delete('/device/push-token', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    apnsTokens.remove(deviceId);
    return reply.code(204).send();
  });
}

function leagueOfTeam(teamId: string): string {
  return SLEEPER_TEAM_KEY.test(teamId) ? teamId.replace(/\.r\.\d+$/, '') : leagueKeyOf(teamId);
}

function unauthorized(reply: FastifyReply) {
  return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device with the bridge first.' });
}

function notSetUp(reply: FastifyReply, missing: readonly string[]) {
  const needs = missing.length ? ` It needs ${listOf(missing)} in the bridge's .env file.` : '';
  return reply.code(503).send({ error: 'yahoo_unavailable', message: `Yahoo isn't set up on this bridge yet.${needs}` });
}

/** Yahoo's failure as an answer the TV can act on: pair again, try later, or show the problem. */
function yahooFailure(req: FastifyRequest, reply: FastifyReply, err: unknown) {
  if (!(err instanceof YahooApiError)) throw err;
  req.log.warn({ reason: err.reason, status: err.status }, 'Yahoo gave no data');
  switch (err.reason) {
    case 'reauth':
      return reply.code(403).send({ error: 'yahoo_reauth_required', message: 'Yahoo signed this device out. Pair it again.' });
    case 'rate_limited':
      return reply.code(503).header('Retry-After', '60').send({ error: 'yahoo_unavailable', message: 'Yahoo asked the bridge to slow down. Try again in a minute.' });
    case 'unavailable':
      return reply.code(503).header('Retry-After', '30').send({ error: 'yahoo_unavailable', message: "Yahoo can't be reached right now. Try again soon." });
    default:
      return reply.code(502).send({ error: 'yahoo_error', message: err.message });
  }
}

function listOf(names: readonly string[]): string {
  return names.length <= 1 ? names.join('') : `${names.slice(0, -1).join(', ')} and ${names.at(-1)}`;
}
