import { randomBytes } from 'node:crypto';
import Fastify, { type FastifyInstance } from 'fastify';
import type { WebSocket } from 'ws';
import type { Config } from './config.js';
import { isDbHealthy, type Db } from './db/index.js';
import { registerDeviceRoutes } from './device-routes.js';
import { DeviceSettingsStore } from './device-settings.js';
import { Devices, type Device } from './devices.js';
import { registerAdminRoutes } from './admin/routes.js';
import { GroupMeBridge } from './chat/groupme.js';
import { chatWebPage } from './chat/page.js';
import { ChatStore } from './chat/store.js';
import { registerCommissionerRoutes } from './commissioner/routes.js';
import { CommissionerStore } from './commissioner/store.js';
import { registerStandingsRoutes } from './league/standings.js';
import type { GameFeed } from './feed/types.js';
import { LightsNotifier } from './lights/webhook.js';
import { LiveHub, type Cadence } from './live/hub.js';
import type { GuideBook } from './match/guides.js';
import { DbOverrides, type OverrideStore } from './match/overrides.js';
import type { DemoLeague } from './replay/demo-league.js';
import type { RecordedLeagues } from './replay/yahoo-answers.js';
import { SleeperLeagues } from './sleeper/adapter.js';
import { SleeperApi } from './sleeper/api.js';
import { CombinedLeagues } from './sleeper/combined.js';
import type { Following } from './ws/messages.js';
import { Pairings, type OpenPairing } from './pairing/pairings.js';
import { registerPairingRoutes } from './pairing/routes.js';
import { errorMessage, pairedMessage, PairingSockets } from './pairing/sockets.js';
import { SleeperProjectionSource } from './projections/sleeper.js';
import type { ProjectionSource } from './projections/types.js';
import { VERSION } from './version.js';
import { attachWebSocket, bearerToken, closeWebSocket, type Client } from './ws/server.js';
import { YahooApi } from './yahoo/api.js';
import type { Fetch } from './yahoo/oauth.js';
import { YahooLeagues } from './yahoo/reader.js';
import { yahooSetup } from './yahoo/setup.js';
import { YahooTokenStore } from './yahoo/tokens.js';

export type AppDeps = {
  config: Pick<Config, 'logLevel'> & Partial<Pick<Config, 'publicUrl' | 'tokenEncryptionKey' | 'yahoo' | 'sleeperUsername' | 'lights' | 'groupme' | 'commissionerPin' | 'adminToken'>>;
  db: Db;
  /** Defaults to the devices paired with this bridge. */
  verifyDeviceToken?: (token: string) => Device | null;
  /** How the bridge reaches Yahoo. Tests pass a stand-in. */
  fetch?: Fetch;
  /** The clock, in ms since the epoch. */
  now?: () => number;
  /** How long a pairing code works. Tests shorten it. */
  pairingTtlMs?: number;
  /** Where log lines go. Tests pass a stream to inspect them; production logs to stdout. */
  logStream?: NodeJS.WritableStream;
  /** The game feed, polled while devices are connected. Leave it out when games are pushed through `live`, as a replay does. */
  feed?: GameFeed;
  /** Player projections. None by default (HANDOFF §10, question 7). */
  projections?: ProjectionSource;
  /** The clock of the live data: a replay's while replaying. Defaults to `now`. */
  liveNow?: () => number;
  /** How often the live data is polled. Tests slow it down and call `live.refresh()`. */
  cadence?: Partial<Cadence>;
  /**
   * A replay's recorded Yahoo answers, served in place of Yahoo's: GET /leagues lists
   * the recorded leagues, and each device follows a matchup the recording has.
   */
  recordedYahoo?: RecordedLeagues;
  /**
   * Replay's demo league (`--demo-league`), a made-up league played out by the replay,
   * served in place of Yahoo: TVs pair without signing in, every device follows its one
   * matchup, and nothing calls Yahoo or writes what a device follows.
   */
  demoLeague?: DemoLeague;
  /** Your sources' channels and guides, for matching games to channels: .env's sources live, or a replay's recorded ones. */
  guides?: GuideBook;
  /** Where channel picks are kept. The bridge's database by default; a replay keeps its own in memory, since its games aren't this week's. */
  overrides?: OverrideStore;
};

/** The demo league's picks aren't kept: every device follows its one matchup, and what a device followed before stays as it was. */
const NOT_KEPT = { save: (): void => undefined };

/** The bridge's HTTP and WebSocket server. */
export async function buildApp(deps: AppDeps): Promise<FastifyInstance> {
  return (await buildBridge(deps)).app;
}

/** The server, and the live hub that sends paired devices their snapshot and deltas, for replay to push games into. */
export async function buildBridge({
  config,
  db,
  verifyDeviceToken,
  fetch = globalThis.fetch,
  now = Date.now,
  pairingTtlMs,
  logStream,
  feed,
  projections,
  liveNow,
  cadence,
  recordedYahoo,
  demoLeague,
  guides,
  overrides,
}: AppDeps): Promise<{ app: FastifyInstance; live: LiveHub }> {
  const app = Fastify({
    logger: {
      level: config.logLevel,
      ...(logStream ? { stream: logStream } : {}),
      serializers: {
        // The route, not the URL: paths can carry pairing codes and query strings OAuth codes.
        req: (req) => ({ method: req.method, url: routeOf(req), remoteAddress: req.socket?.remoteAddress }),
      },
    },
  });

  // Fastify's default 404 logs the full URL, query string included.
  app.setNotFoundHandler((_req, reply) => {
    void reply.code(404).send({ statusCode: 404, error: 'Not Found', message: 'Not found' });
  });

  app.get('/health', async (_req, reply) => {
    const ok = isDbHealthy(db);
    return reply.code(ok ? 200 : 503).send({ ok, version: VERSION });
  });

  app.get('/chat', async (_req, reply) => {
    return reply.type('text/html; charset=utf-8').send(chatWebPage({ demoLeague: Boolean(demoLeague) }));
  });

  const devices = new Devices(db, now);
  const yahoo = yahooSetup(config);
  let pairings: Pairings | null = null;
  let leagues: YahooLeagues | null = null;
  let settings: DeviceSettingsStore | null = null;
  if (demoLeague) {
    // Without TOKEN_ENCRYPTION_KEY, a key for this run seals the device tokens waiting for TVs.
    pairings = new Pairings({ db, key: config.tokenEncryptionKey ?? randomBytes(32), publicUrl: config.publicUrl, devices, now, ttlMs: pairingTtlMs });
    app.log.info('demo league: TVs pair without Yahoo, and nothing is read from it');
  } else if (yahoo.ready) {
    const tokens = new YahooTokenStore({ db, key: yahoo.key, app: yahoo.app, fetch, now });
    leagues = new YahooLeagues({ api: new YahooApi({ tokens, fetch }), now });
    settings = new DeviceSettingsStore({ db, key: yahoo.key, now });
    pairings = new Pairings({
      db,
      key: yahoo.key,
      publicUrl: yahoo.publicUrl,
      yahoo: { app: yahoo.app, tokens, fetch },
      devices,
      now,
      ttlMs: pairingTtlMs,
    });
  } else {
    app.log.info({ missing: yahoo.missing }, 'pairing is off until .env has these');
  }
  const pairingSockets = new PairingSockets();
  registerPairingRoutes(app, { pairings, missing: yahoo.missing, sockets: pairingSockets });

  const saved = (deviceId: string): Following | null => settings?.following(deviceId) ?? null;
  // A replay's stand-in for Yahoo: the made-up league, or Yahoo's recorded answers.
  const replayed = demoLeague ?? recordedYahoo;
  const sleeperPlayers =
    projections instanceof SleeperProjectionSource
      ? (id: string) => {
          const hit = projections.lookupCachedPlayer(id);
          return hit ? { player_id: id, ...hit } : undefined;
        }
      : () => undefined;
  const sleeper =
    !replayed && config.sleeperUsername
      ? new SleeperLeagues({ api: new SleeperApi(fetch), username: config.sleeperUsername, players: sleeperPlayers })
      : null;
  const combined = !replayed && (leagues || sleeper) ? new CombinedLeagues(leagues, sleeper) : null;
  const lights = config.lights?.webhookUrl
    ? new LightsNotifier({ url: config.lights.webhookUrl, minPoints: config.lights.minPoints, fetch, log: app.log })
    : null;
  const groupme =
    config.groupme && (config.groupme.botId || config.groupme.groupId || config.groupme.accessToken)
      ? new GroupMeBridge({ config: config.groupme, fetch, log: app.log })
      : null;
  const chat = new ChatStore(db, now);
  const commissioner = new CommissionerStore(db, now);
  const live = new LiveHub({
    yahoo: replayed ?? combined,
    following: replayed ? (deviceId) => replayFollowing(saved(deviceId), replayed.matchups) : saved,
    projections,
    feed,
    guides,
    overrides: overrides ?? new DbOverrides(db, now),
    chat,
    ...(lights ? { onPlay: (play, delaySec) => void lights.notify(play, (delaySec ?? 0) * 1000) } : {}),
    ...(groupme?.canPost ? { onChat: (msg) => void groupme.postFromCouchside(msg) } : {}),
    now: liveNow ?? now,
    log: app.log,
    cadence,
  });
  registerCommissionerRoutes(app, {
    store: commissioner,
    ...(config.commissionerPin ? { pin: config.commissionerPin } : {}),
    onBroadcast: (post) => {
      const summary = `🏛️ ${post.title}: ${post.body}`.slice(0, 140);
      live.injectExternalChat({
        ...(post.leagueId !== 'all' ? { leagueId: post.leagueId } : {}),
        userId: 'commissioner',
        userName: post.author,
        teamName: "Commissioner's Room",
        text: summary,
      });
    },
  });

  registerAdminRoutes(app, {
    db,
    ...(config.adminToken ? { adminToken: config.adminToken } : {}),
    ...(config.publicUrl ? { publicUrl: config.publicUrl } : {}),
    demoLeague: Boolean(demoLeague),
    integrations: {
      yahoo: yahoo.ready,
      sleeper: Boolean(config.sleeperUsername),
      groupme: Boolean(groupme),
      lights: Boolean(lights),
      commissionerPin: Boolean(config.commissionerPin),
    },
    now,
  });

  registerStandingsRoutes(app, { demoLeague: Boolean(demoLeague), fetch });

  if (groupme) {
    app.post('/webhooks/groupme', async (req, reply) => {
      const q = (req.query as Record<string, unknown> | undefined)?.secret;
      const provided = typeof q === 'string' ? q : typeof req.headers['x-groupme-secret'] === 'string' ? req.headers['x-groupme-secret'] : undefined;
      if (!groupme.verifyWebhookSecret(provided)) return reply.code(403).send({ error: 'forbidden' });
      const incoming = groupme.handleWebhook(req.body);
      if (incoming) {
        live.injectExternalChat({
          ...(groupme.leagueId ? { leagueId: groupme.leagueId } : {}),
          userId: incoming.userId,
          userName: incoming.name,
          teamName: incoming.name,
          text: incoming.text,
        });
      }
      return reply.code(204).send();
    });
    if (groupme.canPoll) {
      groupme.startPolling((incoming) => {
        live.injectExternalChat({
          ...(groupme.leagueId ? { leagueId: groupme.leagueId } : {}),
          userId: incoming.userId,
          userName: incoming.name,
          teamName: incoming.name,
          text: incoming.text,
        });
      });
    }
  }
  app.addHook('onClose', async () => {
    groupme?.stopPolling();
    lights?.close();
    live.close();
  });

  const verifyDevice = (token: string): Device | null => (verifyDeviceToken ? verifyDeviceToken(token) : devices.verify(token));

  /** A device used its token, on the socket or in a request: its TV has it, so the pairing that made it is done with. */
  const claim = (deviceId: string): void => {
    devices.seen(deviceId);
    const pairingId = pairings?.deviceConnected(deviceId);
    if (pairingId) pairingSockets.finish(pairingId, undefined, 'paired');
  };

  registerDeviceRoutes(app, {
    authenticate: (req) => {
      const token = bearerToken(req.headers.authorization);
      const device = token ? verifyDevice(token) : null;
      if (device) claim(device.deviceId);
      return device?.deviceId ?? null;
    },
    leagues: replayed ?? combined,
    settings: demoLeague ? NOT_KEPT : settings,
    missing: yahoo.missing,
    onSettingsSaved: (deviceId) => live.settingsChanged(deviceId),
  });

  const verify = (token: string): Client | null => {
    const device = verifyDevice(token);
    if (device) return { kind: 'device', deviceId: device.deviceId };
    const pairing = pairings?.verifyToken(token);
    return pairing ? { kind: 'pairing', ...pairing } : null;
  };

  /** A TV listening for how its pairing goes, until it's told or the code expires. */
  const waitForPairing = (socket: WebSocket, { pairingId, expiresAt }: OpenPairing): void => {
    // Finished already, while this TV wasn't listening: it gets its token now.
    const waiting = pairings?.waitingDeviceToken(pairingId);
    if (waiting) {
      socket.send(pairedMessage(waiting));
      socket.close(1000, 'paired');
      return;
    }
    pairingSockets.add(pairingId, socket);
    const expiry = setTimeout(() => {
      socket.send(errorMessage('pairing_expired', 'The code expired. Start pairing again for a new one.'));
      socket.close(1000, 'expired');
    }, Math.max(0, expiresAt - now()));
    socket.once('close', () => clearTimeout(expiry));
  };

  const wss = attachWebSocket(app.server, verify, (socket, client) => {
    if (client.kind === 'pairing') {
      socket.on('error', (err) => app.log.warn({ err }, 'websocket error while pairing'));
      waitForPairing(socket, client);
      return;
    }
    socket.on('error', (err) => app.log.warn({ err, deviceId: client.deviceId }, 'websocket error'));
    claim(client.deviceId);
    socket.on('message', (data, isBinary) => {
      if (!isBinary) live.receive(socket, client.deviceId, data.toString());
    });
    live.connect(socket, client.deviceId).catch((err: unknown) => app.log.warn({ err }, 'could not send the snapshot'));
  });

  // Open sockets would keep the HTTP server from closing, so drop them first.
  app.addHook('preClose', async () => closeWebSocket(wss));

  return { app, live };
}

/** In a replay, a device follows its own team when the recording has it, and otherwise the recording's first matchup. */
function replayFollowing(saved: Following | null, recorded: readonly Following[]): Following | null {
  if (saved && recorded.some((m) => m.leagueId === saved.leagueId && m.teamId === saved.teamId)) return saved;
  return recorded[0] ?? saved;
}

/** The matched route's pattern, such as /pair/:code, or else the path without its query string. */
function routeOf(req: { url?: string; routeOptions?: { url?: string } }): string {
  return req.routeOptions?.url ?? (req.url ?? '').split('?')[0] ?? '';
}
