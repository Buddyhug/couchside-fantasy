import { randomBytes } from 'node:crypto';
import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { page, type EspnForm, type EspnTeamChoice, type PairingSteps, type SleeperForm } from './pages.js';
import { normalizeCode, PairingError, type Finished, type Pairings } from './pairings.js';
import { errorMessage, pairedMessage, pairRequestsMessage, type Approvers, type PairingSockets } from './sockets.js';

export type PairingRoutesDeps = {
  /** Null until .env has what pairing needs. */
  pairings: Pairings | null;
  /** The .env variables pairing still needs, when it's null. */
  missing: readonly string[];
  /**
   * PAIRING_LOCKED: no new pairing starts. Anyone who can reach the bridge and has a Yahoo account
   * can pair a device, and a paired device can use the owner's keys (AI search, YouTube, TMDB) and
   * songs folder. Devices already paired go on working.
   */
  locked?: boolean;
  sockets: PairingSockets;
  /** The paired devices that can show "Let this device pair?", told whenever the waiting pairings change. */
  approvers?: Approvers;
  /** The paired device a request's bearer token belongs to, or null. */
  device?: (req: FastifyRequest) => string | null;
  /** Optional handler for `/chat` Yahoo OAuth callbacks sharing `/oauth/yahoo/callback`. */
  onChatCallback?: (req: FastifyRequest, reply: FastifyReply, state: string, code: string | undefined) => Promise<boolean>;
  /**
   * The optional Sleeper step after a sign-in: whether this bridge reads Sleeper, and how a
   * username is checked and kept for a device (sleeper/routes.ts, saveSleeperUsername).
   */
  sleeper?: {
    enabled: () => boolean;
    save: (deviceId: string, username: string, log: FastifyRequest['log']) => Promise<{ ok: true; username: string } | { ok: false; message: string }>;
  };
  /**
   * The optional ESPN step: whether this bridge reads ESPN, a league's teams to pick from
   * (`league` is ESPN's ID or a link, read with the device's cookies if it has them), how a
   * league and team are kept for a device (espn/routes.ts, listEspnTeams and saveEspnLeague),
   * and how a device's ESPN cookies are kept, for private leagues. `label` reads "team in league".
   */
  espn?: {
    enabled: () => boolean;
    teams: (deviceId: string, league: string) => Promise<{ ok: true; league: string; name: string | null; teams: EspnTeamChoice[] } | { ok: false; message: string }>;
    cookies?: (deviceId: string, espnS2: string, swid: string) => { ok: true } | { ok: false; message: string };
    save: (deviceId: string, league: string, team: number) => Promise<{ ok: true; label: string } | { ok: false; message: string }>;
  };
  now?: () => number;
};

/** How long the page after a sign-in can set the TV's Sleeper username and ESPN leagues. */
const STEP_TICKET_MS = 15 * 60_000;
const MAX_STEP_TICKETS = 50;

/**
 * What the page after a sign-in may still do for the TV just paired: its device, until when,
 * and what its steps have done (the Sleeper username kept, the ESPN teams added).
 */
type Ticket = { deviceId: string; expiresAt: number; sleeper?: string; espn: string[]; espnCookies?: boolean };

const TRY_AGAIN_ON_TV = 'To try again, scan the code on the TV.';
const FAILED_ON_PHONE = "Sign-in didn't finish on the phone. Scan the code to try again.";
const PAIRED_FOR_DEMO = [
  'Your TV is paired with this bridge.',
  "It's replaying a recorded game day with a made-up league, so there's no Yahoo sign-in.",
  'You can close this page.',
];

/**
 * POST /pair for the TV, then the phone's side: GET /pair to type a code, GET /pair/:code
 * on to Yahoo's sign-in, and GET /oauth/yahoo/callback back from it (docs/bridge-api.md).
 * With replay's demo league, GET /pair/:code pairs the TV itself, and nothing goes to Yahoo.
 * Codes, states and tokens never reach a log or another site: the logs show route
 * patterns, and every page is sent without a referrer.
 */
export function registerPairingRoutes(app: FastifyInstance, { pairings, missing, locked = false, sockets, approvers, device, onChatCallback, sleeper, espn, now = Date.now }: PairingRoutesDeps): void {
  // Tickets for the steps after a sign-in: each lets one page set one device's Sleeper username
  // and add its ESPN leagues, for a while. Kept in memory only; a restart just means doing it
  // from the TV instead.
  const tickets = new Map<string, Ticket>();
  const ticketFor = (deviceId: string): string => {
    const at = now();
    for (const [key, t] of tickets) if (t.expiresAt <= at) tickets.delete(key);
    while (tickets.size >= MAX_STEP_TICKETS) tickets.delete(tickets.keys().next().value!);
    const ticket = randomBytes(24).toString('base64url');
    tickets.set(ticket, { deviceId, expiresAt: at + STEP_TICKET_MS, espn: [] });
    return ticket;
  };
  /**
   * The page after a sign-in, with the steps this bridge offers. `base` is where /pair/ is
   * from the page's own address: two levels up from /oauth/yahoo/callback, here from /pair/*.
   */
  const pairedPage = (ticket: string, held: Ticket, base: string, extra: { sleeper?: Partial<SleeperForm>; espn?: Partial<EspnForm> } = {}): string => {
    const steps: PairingSteps = {};
    if (sleeper?.enabled()) {
      steps.sleeper = held.sleeper ? { ticket: '', action: '', saved: held.sleeper } : { ticket, action: `${base}sleeper`, ...extra.sleeper };
    }
    if (espn?.enabled()) steps.espn = { ticket, action: `${base}espn`, saved: held.espn, cookies: espn.cookies ? (held.espnCookies ? 'saved' : 'ask') : 'off', ...extra.espn };
    const lines = base ? ['Your TV is signed in to Yahoo.', 'You can close this page.'] : ['Your TV is signed in to Yahoo.'];
    return page('Paired', lines, undefined, steps);
  };
  if (sleeper || espn) registerSteps(app, { sleeper, espn, tickets, now, pairedPage });

  const notSetUp = `Pairing isn't set up on this bridge yet. It needs ${list(missing)} in the bridge's .env file.`;
  const notSetUpPage = page('Not set up yet', [notSetUp]);
  const expiredPage = page('Link expired', ['This sign-in link has expired or was already used.', 'Start again on the TV.']);

  app.post('/pair', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    if (!pairings) return reply.code(503).send({ error: 'pairing_unavailable', message: notSetUp });
    // A device that's paired already may pair again (a new Yahoo sign-in), locked or not, and nobody has to allow it.
    const byPairedDevice = device?.(req) != null;
    if (locked && !byPairedDevice) {
      return reply.code(403).send({ error: 'pairing_locked', message: "Pairing is locked on this bridge. Set PAIRING_LOCKED=false in the bridge's .env file and restart it to pair a new device." });
    }
    const started = pairings.start(askedAt(req), byPairedDevice);
    if (!started) {
      return reply.code(429).send({ error: 'rate_limited', message: 'Too many pairings are open. Try again in a few minutes.' });
    }
    return reply.send(started);
  });

  /**
   * The phone finished. The TV gets its token now, or, when a paired TV has to allow the new
   * device first, the paired TVs are asked. Returns the page for the phone in that case.
   */
  const handOver = (finished: Finished): string | null => {
    if (!finished.pending) {
      sockets.finish(finished.pairingId, pairedMessage(finished.deviceToken), 'paired');
      return null;
    }
    sockets.send(finished.pairingId, JSON.stringify({ t: 'pair.waiting', v: 1 }));
    approvers?.send(pairRequestsMessage(pairings?.requests() ?? []));
    return page('One more step', [
      `Now pick Allow on a TV that's already paired with this bridge. It shows the code ${spaced(finished.pending.code)}.`,
      'The new device pairs as soon as you do. You can close this page.',
      "No paired TV to answer? Add PAIRING_APPROVAL=false to the bridge's .env file, restart the bridge and pair again.",
    ]);
  };

  // A paired device's answer to "Let this device pair?" (docs/bridge-api.md).
  app.post<{ Params: { id: string }; Body: unknown }>('/pair/requests/:id', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    if (!pairings) return reply.code(503).send({ error: 'pairing_unavailable', message: notSetUp });
    if (!device || device(req) === null) return reply.code(401).send({ error: 'unauthorized', message: 'Send the device token as a Bearer token.' });
    const allow = (req.body as { allow?: unknown } | null)?.allow;
    if (typeof allow !== 'boolean') return reply.code(400).send({ error: 'bad_request', message: 'Send { "allow": true } or { "allow": false }.' });
    const decided = pairings.decide(req.params.id, allow);
    if (!decided) return reply.code(404).send({ error: 'not_found', message: 'That device is no longer waiting. It was answered on another TV, or its code ran out.' });
    if (decided.deviceToken) {
      sockets.finish(req.params.id, pairedMessage(decided.deviceToken), 'paired');
      req.log.info('pairing allowed by a paired device');
    } else {
      sockets.finish(req.params.id, errorMessage('pairing_denied', "A paired TV said no to this device. Start pairing again if that wasn't meant."), 'denied');
      req.log.info('pairing turned down by a paired device');
    }
    approvers?.send(pairRequestsMessage(pairings.requests()));
    return reply.send({ ok: true });
  });

  app.get<{ Querystring: { code?: unknown } }>('/pair', async (req, reply) => {
    if (!pairings) return html(reply, 503, notSetUpPage);
    const typed = typeof req.query.code === 'string' ? req.query.code.trim() : '';
    const ask = ['Type the code your TV shows.'];
    if (!typed) return html(reply, 200, page('Pair your TV', ask, {}));
    const code = normalizeCode(typed);
    if (!code) {
      return html(reply, 400, page('Pair your TV', ask, { problem: "That isn't the TV's code. It's 8 letters and numbers." }));
    }
    // Relative, so it works behind a proxy that serves the bridge under a path.
    return reply.header('Cache-Control', 'no-store').redirect(`pair/${code}`);
  });

  app.get<{ Params: { code: string } }>('/pair/:code', async (req, reply) => {
    if (!pairings) return html(reply, 503, notSetUpPage);
    const codeExpiredPage = page('Code expired', ['This code has expired or was already used.', 'Start again on the TV to get a new one.']);
    if (!pairings.signsIn) {
      const finished = pairings.finishWithoutSignIn(req.params.code);
      if (!finished) return html(reply, 404, codeExpiredPage);
      const waits = handOver(finished);
      req.log.info('pairing finished, for the demo league');
      return html(reply, 200, waits ?? page('Paired', PAIRED_FOR_DEMO));
    }
    const signIn = pairings.signInUrl(req.params.code);
    if (!signIn) return html(reply, 404, codeExpiredPage);
    return reply.header('Cache-Control', 'no-store').header('Referrer-Policy', 'no-referrer').redirect(signIn);
  });

  app.get<{ Querystring: Record<string, unknown> }>('/oauth/yahoo/callback', async (req, reply) => {
    if (!pairings) return html(reply, 503, notSetUpPage);
    const state = text(req.query.state);
    const code = text(req.query.code);
    const pairingId = state ? pairings.pairingForState(state) : null;
    if (state && !pairingId && onChatCallback) {
      const handled = await onChatCallback(req, reply, state, code);
      if (handled) return reply;
    }
    if (!state || !pairingId) return html(reply, 410, expiredPage);

    if (!code) {
      // Back without a code, such as when the person chose not to let Couchside in.
      sockets.send(pairingId, errorMessage('pairing_failed', FAILED_ON_PHONE));
      const why =
        text(req.query.error) === 'access_denied'
          ? "Couchside wasn't allowed to read your leagues, so the TV isn't paired."
          : "Yahoo didn't finish signing you in, so the TV isn't paired.";
      return html(reply, 400, page('Not signed in', [why, TRY_AGAIN_ON_TV]));
    }

    try {
      const finished = await pairings.complete(state, code);
      const waits = handOver(finished);
      req.log.info('pairing finished');
      if (waits) return html(reply, 200, waits);
      // From /oauth/yahoo/callback, two levels up is where /pair lives, behind a proxy's path too.
      if (sleeper?.enabled() || espn?.enabled()) {
        const ticket = ticketFor(finished.deviceId);
        return html(reply, 200, pairedPage(ticket, tickets.get(ticket)!, '../../pair/'));
      }
      return html(reply, 200, page('Paired', ['Your TV is signed in to Yahoo.', 'You can close this page.']));
    } catch (err) {
      if (!(err instanceof PairingError)) throw err;
      req.log.warn({ reason: err.reason, problem: err.message }, 'pairing did not finish');
      if (err.reason === 'expired') return html(reply, 410, expiredPage);
      sockets.send(pairingId, errorMessage('pairing_failed', FAILED_ON_PHONE));
      return html(reply, 502, page('Not signed in', [whyYahooSaidNo(err.reason), TRY_AGAIN_ON_TV]));
    }
  });
}

/**
 * POST /pair/sleeper and POST /pair/espn: the steps' forms, sent from the page after a sign-in
 * with its ticket. Forms send `application/x-www-form-urlencoded`, read here only.
 */
function registerSteps(
  app: FastifyInstance,
  deps: Pick<PairingRoutesDeps, 'sleeper' | 'espn'> & {
    tickets: Map<string, Ticket>;
    now: () => number;
    pairedPage: (ticket: string, held: Ticket, base: string, extra?: { sleeper?: Partial<SleeperForm>; espn?: Partial<EspnForm> }) => string;
  },
) {
  const { sleeper, espn, tickets, now, pairedPage } = deps;
  const held = (body: Record<string, unknown>): { ticket: string; held: Ticket } | null => {
    const ticket = text(body.ticket);
    const found = ticket ? tickets.get(ticket) : undefined;
    return ticket && found && found.expiresAt > now() ? { ticket, held: found } : null;
  };
  void app.register(async (scope) => {
    scope.addContentTypeParser('application/x-www-form-urlencoded', { parseAs: 'string', bodyLimit: 4 * 1024 }, (_req, body, done) => {
      done(null, Object.fromEntries(new URLSearchParams(String(body))));
    });

    if (sleeper) {
      const expired = page('Page expired', ["This page can't set your Sleeper username any more.", "Set it in your TV's Teams menu instead."]);
      scope.post('/pair/sleeper', async (req, reply) => {
        const found = held((req.body ?? {}) as Record<string, unknown>);
        // A ticket sets the username once.
        if (!found || found.held.sleeper || !sleeper.enabled()) return html(reply, 410, expired);
        const { ticket, held: step } = found;
        const typed = (text((req.body as Record<string, unknown>).username) ?? '').trim();
        const saved = await sleeper.save(step.deviceId, typed, req.log);
        if (saved.ok) {
          step.sleeper = saved.username;
          req.log.info('Sleeper username set from the pairing page');
          return html(reply, 200, pairedPage(ticket, step, ''));
        }
        return html(reply, 400, pairedPage(ticket, step, '', { sleeper: { problem: saved.message, typed } }));
      });
    }

    if (espn) {
      const expired = page('Page expired', ["This page can't add ESPN leagues any more.", "Add them from your TV's Teams menu instead."]);
      // Without `team`, finds the league and shows its teams; with it, adds the league with that team.
      scope.post('/pair/espn', async (req, reply) => {
        const body = (req.body ?? {}) as Record<string, unknown>;
        const found = held(body);
        if (!found || !espn.enabled()) return html(reply, 410, expired);
        const { ticket, held: step } = found;
        const typed = (text(body.league) ?? '').trim().slice(0, 300);
        const picked = text(body.team);
        const pick = async (problem?: string) => {
          const league = await espn.teams(step.deviceId, typed);
          if (!league.ok) return html(reply, 400, pairedPage(ticket, step, '', { espn: { problem: league.message, typed } }));
          if (league.teams.length === 0) {
            return html(reply, 400, pairedPage(ticket, step, '', { espn: { problem: 'ESPN shows no teams in that league yet.', typed } }));
          }
          const picking = { league: league.league, name: league.name, teams: league.teams };
          return html(reply, problem ? 400 : 200, pairedPage(ticket, step, '', { espn: { picking, ...(problem ? { problem } : {}) } }));
        };
        // A private league's cookies come with the league's ID, on the first form. Kept before the
        // league is read, so the read can use them. Never put back into the page or logged.
        const espnS2 = (text(body.espn_s2) ?? '').trim();
        const swid = (text(body.swid) ?? '').trim();
        if (espn.cookies && (espnS2 || swid)) {
          if (!espnS2 || !swid) return html(reply, 400, pairedPage(ticket, step, '', { espn: { problem: 'A private league needs both espn_s2 and SWID.', typed } }));
          const kept = espn.cookies(step.deviceId, espnS2, swid);
          if (!kept.ok) return html(reply, 400, pairedPage(ticket, step, '', { espn: { problem: kept.message, typed } }));
          step.espnCookies = true;
          req.log.info('ESPN cookies set from the pairing page');
        }
        if (!typed) return html(reply, 400, pairedPage(ticket, step, '', { espn: { problem: "Type the league's ID, or paste its link." } }));
        if (picked === undefined) return pick();
        const team = Number(picked);
        if (!Number.isInteger(team) || team < 1) return pick('Pick your team.');
        const saved = await espn.save(step.deviceId, typed, team);
        if (!saved.ok) return pick(saved.message);
        step.espn.push(saved.label);
        req.log.info('ESPN league added from the pairing page');
        return html(reply, 200, pairedPage(ticket, step, ''));
      });
    }
  });
}

/**
 * The address the TV reached the bridge at, such as http://192.168.1.20:8787: where a
 * pairing's link points when PUBLIC_URL isn't set, as with the demo league.
 */
function askedAt(req: FastifyRequest): string {
  return `${req.protocol}://${req.host}`;
}

function whyYahooSaidNo(reason: PairingError['reason']): string {
  switch (reason) {
    case 'unavailable':
      return "Yahoo's sign-in isn't answering right now.";
    case 'refused':
      return "Yahoo turned down this bridge's app. Whoever runs the bridge should check its Yahoo settings.";
    default:
      return "Yahoo didn't accept that sign-in.";
  }
}

function html(reply: FastifyReply, status: number, body: string): FastifyReply {
  return reply
    .code(status)
    .header('Content-Type', 'text/html; charset=utf-8')
    .header('Cache-Control', 'no-store')
    .header('Referrer-Policy', 'no-referrer')
    // No form-action: browsers apply it to the redirects after the code form too, and those end at Yahoo.
    .header('Content-Security-Policy', "default-src 'none'; style-src 'unsafe-inline'")
    .send(body);
}

function text(value: unknown): string | undefined {
  return typeof value === 'string' && value.length > 0 ? value : undefined;
}

/** "A", "A and B", "A, B and C". */
function list(items: readonly string[]): string {
  if (items.length <= 1) return items.join('');
  return `${items.slice(0, -1).join(', ')} and ${items.at(-1)}`;
}

/** A code as a TV shows it: ABCD EFGH. */
function spaced(code: string): string {
  return `${code.slice(0, 4)} ${code.slice(4)}`;
}
