import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { sleeperAccountSchema, type SleeperAccountStore } from './accounts.js';
import type { SleeperApi } from './api.js';

export type SleeperRoutesDeps = {
  /** The device whose token is in the request's Authorization header, or null. */
  authenticate: (req: FastifyRequest) => string | null;
  accounts: SleeperAccountStore;
  api: Pick<SleeperApi, 'user'>;
  /** SLEEPER_USERNAME from .env, used by devices that haven't set their own. */
  bridgeUsername?: string | undefined;
  /** Called after a device's username changes, so its leagues and live data follow. */
  onChanged?: (deviceId: string) => void;
};

export type SleeperSaveDeps = Pick<SleeperRoutesDeps, 'accounts' | 'api' | 'onChanged'> & {
  log?: { warn: (obj: object, msg: string) => void };
};

export type SleeperSaveResult =
  | { ok: true; username: string }
  | { ok: false; status: 400 | 503; error: 'bad_request' | 'unknown_user' | 'sleeper_unavailable'; message: string };

/**
 * Checks a Sleeper username with Sleeper and keeps it as a device's own: PUT /device/sleeper,
 * and the phone's pairing page after a sign-in (pairing/routes.ts).
 */
export async function saveSleeperUsername(deps: SleeperSaveDeps, deviceId: string, typed: unknown): Promise<SleeperSaveResult> {
  const parsed = sleeperAccountSchema.safeParse({ username: typed });
  if (!parsed.success) {
    const issue = parsed.error.issues[0];
    return { ok: false, status: 400, error: 'bad_request', message: `username: ${issue?.message ?? 'not a Sleeper username'}` };
  }
  let user;
  try {
    user = await deps.api.user(parsed.data.username);
  } catch (err) {
    deps.log?.warn({ err: String(err) }, 'Sleeper gave no answer for a username');
    return { ok: false, status: 503, error: 'sleeper_unavailable', message: "Sleeper can't be reached right now. Try again soon." };
  }
  if (!user) return { ok: false, status: 400, error: 'unknown_user', message: 'Sleeper has no user with that username.' };
  const username = user.username || parsed.data.username;
  deps.accounts.save(deviceId, username);
  deps.onChanged?.(deviceId);
  return { ok: true, username };
}

/**
 * GET, PUT and DELETE /device/sleeper: the Sleeper username a paired device follows leagues
 * for (docs/bridge-api.md, Sleeper accounts). Sleeper needs no sign-in, only a username.
 */
export function registerSleeperRoutes(app: FastifyInstance, deps: SleeperRoutesDeps): void {
  const current = (deviceId: string) => {
    const own = deps.accounts.username(deviceId);
    if (own) return { username: own, source: 'device' as const };
    if (deps.bridgeUsername) return { username: deps.bridgeUsername, source: 'bridge' as const };
    return { username: null, source: 'none' as const };
  };

  app.get('/device/sleeper', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    return current(deviceId);
  });

  app.put('/device/sleeper', { bodyLimit: 4 * 1024 }, async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const body = req.body as { username?: unknown } | null | undefined;
    const saved = await saveSleeperUsername({ ...deps, log: req.log }, deviceId, body && typeof body === 'object' ? body.username : undefined);
    if (!saved.ok) {
      if (saved.status === 503) void reply.header('Retry-After', '30');
      return reply.code(saved.status).send({ error: saved.error, message: saved.message });
    }
    return current(deviceId);
  });

  app.delete('/device/sleeper', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    if (deps.accounts.remove(deviceId)) deps.onChanged?.(deviceId);
    return reply.code(204).send();
  });
}

function unauthorized(reply: FastifyReply) {
  return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device with the bridge first.' });
}
