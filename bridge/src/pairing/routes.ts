import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { page } from './pages.js';
import { normalizeCode, PairingError, type Pairings } from './pairings.js';
import { errorMessage, pairedMessage, type PairingSockets } from './sockets.js';

export type PairingRoutesDeps = {
  /** Null until .env has what pairing needs. */
  pairings: Pairings | null;
  /** The .env variables pairing still needs, when it's null. */
  missing: readonly string[];
  sockets: PairingSockets;
  /** Optional handler for `/chat` Yahoo OAuth callbacks sharing `/oauth/yahoo/callback`. */
  onChatCallback?: (req: FastifyRequest, reply: FastifyReply, state: string, code: string | undefined) => Promise<boolean>;
};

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
export function registerPairingRoutes(app: FastifyInstance, { pairings, missing, sockets, onChatCallback }: PairingRoutesDeps): void {
  const notSetUp = `Pairing isn't set up on this bridge yet. It needs ${list(missing)} in the bridge's .env file.`;
  const notSetUpPage = page('Not set up yet', [notSetUp]);
  const expiredPage = page('Link expired', ['This sign-in link has expired or was already used.', 'Start again on the TV.']);

  app.post('/pair', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    if (!pairings) return reply.code(503).send({ error: 'pairing_unavailable', message: notSetUp });
    const started = pairings.start(askedAt(req));
    if (!started) {
      return reply.code(429).send({ error: 'rate_limited', message: 'Too many pairings are open. Try again in a few minutes.' });
    }
    return reply.send(started);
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
      sockets.finish(finished.pairingId, pairedMessage(finished.deviceToken), 'paired');
      req.log.info('pairing finished, for the demo league');
      return html(reply, 200, page('Paired', PAIRED_FOR_DEMO));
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
      sockets.finish(finished.pairingId, pairedMessage(finished.deviceToken), 'paired');
      req.log.info('pairing finished');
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
