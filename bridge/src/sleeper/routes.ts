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
    const parsed = sleeperAccountSchema.safeParse(req.body);
    if (!parsed.success) {
      const issue = parsed.error.issues[0];
      return reply.code(400).send({ error: 'bad_request', message: `username: ${issue?.message ?? 'not a Sleeper username'}` });
    }
    let user;
    try {
      user = await deps.api.user(parsed.data.username);
    } catch (err) {
      req.log.warn({ err: String(err) }, 'Sleeper gave no answer for a username');
      return reply.code(503).header('Retry-After', '30').send({ error: 'sleeper_unavailable', message: "Sleeper can't be reached right now. Try again soon." });
    }
    if (!user) {
      return reply.code(400).send({ error: 'unknown_user', message: 'Sleeper has no user with that username.' });
    }
    deps.accounts.save(deviceId, user.username || parsed.data.username);
    deps.onChanged?.(deviceId);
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
