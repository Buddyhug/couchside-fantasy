import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { espnLeagueInputSchema, espnLeagueSchema, MAX_ESPN_LEAGUES, type EspnLeagueStore } from './accounts.js';
import { EspnApiError, type EspnLeague } from './api.js';
import { espnLeagueId, espnTeamId, ownerName, teamName } from './parse.js';

export type EspnRoutesDeps = {
  /** The device whose token is in the request's Authorization header, or null. */
  authenticate: (req: FastifyRequest) => string | null;
  store: EspnLeagueStore;
  /** Reads a league's name and teams (EspnLeagues.read, which keeps them a while). */
  read: (leagueId: string) => Promise<EspnLeague>;
  /** Called after a device's leagues change, so its league list and live data follow. */
  onChanged?: (deviceId: string) => void;
};

/**
 * The public ESPN leagues a paired device follows (docs/bridge-api.md, ESPN leagues):
 * GET /device/espn lists them, GET /device/espn/teams?league= shows a league's teams to pick
 * from, PUT /device/espn adds one with the device's team, DELETE /device/espn/:league removes it.
 * Read-only on ESPN: nothing here changes a league.
 */
export function registerEspnRoutes(app: FastifyInstance, deps: EspnRoutesDeps): void {
  const listed = async (deviceId: string) => {
    const follows = deps.store.list(deviceId);
    const leagues = await Promise.all(
      follows.map(async ({ leagueId, teamId }) => {
        const base = { leagueId: espnLeagueId(leagueId), teamId: espnTeamId(leagueId, teamId) };
        try {
          const league = await deps.read(leagueId);
          return { ...base, name: league.settings?.name ?? null, teamName: teamName(league.teams?.find((t) => t.id === teamId), teamId) };
        } catch (err) {
          return { ...base, name: null, teamName: null, problem: failure(err).body.error };
        }
      }),
    );
    return { leagues, max: MAX_ESPN_LEAGUES };
  };

  app.get('/device/espn', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    return listed(deviceId);
  });

  app.get('/device/espn/teams', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const parsed = espnLeagueInputSchema.safeParse((req.query as { league?: unknown }).league ?? '');
    if (!parsed.success) return badRequest(reply, `league: ${parsed.error.issues[0]?.message ?? 'not an ESPN league'}`);
    const result = await listEspnTeams(deps, parsed.data);
    return result.ok ? result.body : send(reply, req, result);
  });

  app.put('/device/espn', { bodyLimit: 4 * 1024 }, async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const parsed = espnLeagueSchema.safeParse(req.body);
    if (!parsed.success) {
      const issue = parsed.error.issues[0];
      return badRequest(reply, `${issue?.path.join('.') || 'body'}: ${issue?.message ?? 'not an ESPN league and team'}`);
    }
    const result = await saveEspnLeague(deps, deviceId, parsed.data.league, parsed.data.team);
    return result.ok ? listed(deviceId) : send(reply, req, result);
  });

  app.delete('/device/espn/:league', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = deps.authenticate(req);
    if (!deviceId) return unauthorized(reply);
    const raw = (req.params as { league: string }).league.replace(/^espn:/, '');
    const parsed = espnLeagueInputSchema.safeParse(raw);
    if (!parsed.success) return badRequest(reply, 'league: must be an ESPN league ID');
    if (deps.store.remove(deviceId, parsed.data)) deps.onChanged?.(deviceId);
    return reply.code(204).send();
  });
}


export type EspnTeamsBody = {
  leagueId: string;
  name: string | null;
  season: string;
  teams: { teamId: string; team: number; name: string; owner: string | null }[];
};

/** A league's teams, to pick the device's from. Shared with the pairing page. */
export async function listEspnTeams(deps: Pick<EspnRoutesDeps, 'read'>, leagueId: string): Promise<({ ok: true; body: EspnTeamsBody }) | (Failure & { ok: false })> {
  let league: EspnLeague;
  try {
    league = await deps.read(leagueId);
  } catch (err) {
    return { ok: false, ...failure(err) };
  }
  return {
    ok: true,
    body: {
      leagueId: espnLeagueId(league.id),
      name: league.settings?.name ?? null,
      season: String(league.seasonId),
      teams: (league.teams ?? []).map((t) => ({ teamId: espnTeamId(league.id, t.id), team: t.id, name: teamName(t), owner: ownerName(league, t) ?? null })),
    },
  };
}

/**
 * Adds a public ESPN league to a device with its team, after checking ESPN shows the league
 * and has the team. Shared with the pairing page. `leagueId` is ESPN's own ID (digits).
 */
export async function saveEspnLeague(
  deps: Pick<EspnRoutesDeps, 'read' | 'store' | 'onChanged'>,
  deviceId: string,
  leagueId: string,
  team: number,
): Promise<{ ok: true } | (Failure & { ok: false })> {
  let league: EspnLeague;
  try {
    league = await deps.read(leagueId);
  } catch (err) {
    return { ok: false, ...failure(err) };
  }
  if (!(league.teams ?? []).some((t) => t.id === team)) {
    return { ok: false, status: 400, body: { error: 'unknown_team', message: 'That ESPN league has no team with that number.' } };
  }
  if (!deps.store.save(deviceId, leagueId, team)) {
    return { ok: false, status: 409, body: { error: 'too_many_leagues', message: `A device can add up to ${MAX_ESPN_LEAGUES} ESPN leagues. Remove one first.` } };
  }
  deps.onChanged?.(deviceId);
  return { ok: true };
}

export type Failure = { status: number; body: { error: string; message: string }; retryAfter?: string };

function failure(err: unknown): Failure {
  const reason = err instanceof EspnApiError ? err.reason : 'unavailable';
  switch (reason) {
    case 'private':
      return {
        status: 403,
        body: { error: 'espn_private', message: 'This ESPN league is private. Couchside reads public ESPN leagues for now: the commissioner can make it viewable to the public in the league settings.' },
      };
    case 'not_found':
      return { status: 404, body: { error: 'unknown_league', message: 'ESPN has no league with that ID this season.' } };
    case 'unexpected':
      return { status: 502, body: { error: 'espn_error', message: "The bridge couldn't read that league from ESPN." } };
    default:
      return { status: 503, body: { error: 'espn_unavailable', message: "ESPN can't be reached right now. Try again soon." }, retryAfter: '30' };
  }
}

function send(reply: FastifyReply, req: FastifyRequest, f: Failure) {
  if (f.status >= 500) req.log.warn({ error: f.body.error }, 'ESPN gave no league');
  if (f.retryAfter) void reply.header('Retry-After', f.retryAfter);
  return reply.code(f.status).send(f.body);
}

function badRequest(reply: FastifyReply, message: string) {
  return reply.code(400).send({ error: 'bad_request', message });
}

function unauthorized(reply: FastifyReply) {
  return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device with the bridge first.' });
}
