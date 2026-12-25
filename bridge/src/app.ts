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
import { ChatSessionManager } from './chat/session.js';
import { ChatStore } from './chat/store.js';
import { registerCommissionerRoutes } from './commissioner/routes.js';
import { PinGuard } from './commissioner/pin.js';
import { CommissionerStore } from './commissioner/store.js';
import { registerStandingsRoutes } from './league/standings.js';
import { registerMoneyRoutes } from './league/money.js';
import { registerKaraokeRoutes } from './karaoke/routes.js';
import { SongLibrary } from './karaoke/library.js';
import { LrclibLyrics } from './karaoke/lyrics.js';
import { demucs, StemMaker } from './karaoke/stems.js';
import { hasWhisper, whisper, WordMaker } from './karaoke/words.js';
import { registerSpotifyRoutes, SpotifyPlaylists } from './karaoke/spotify.js';
import { YouTubeKaraoke } from './karaoke/youtube.js';
import type { GameFeed } from './feed/types.js';
import { LightsNotifier } from './lights/webhook.js';
import { LiveHub, type Cadence } from './live/hub.js';
import { CrosswalkSource } from './match/crosswalk.js';
import type { YahooPlayer } from './yahoo/matchup.js';
import type { GuideBook } from './match/guides.js';
import type { HomeMarket } from './match/market.js';
import { DbOverrides, type OverrideStore } from './match/overrides.js';
import type { DemoLeague } from './replay/demo-league.js';
import type { RecordedLeagues } from './replay/yahoo-answers.js';
import { SleeperLeagues } from './sleeper/adapter.js';
import { SleeperApi } from './sleeper/api.js';
import { espnProvider, sleeperProvider, yahooProvider } from './providers/adapters.js';
import { EspnLeagues } from './espn/adapter.js';
import { EspnFantasyApi } from './espn/api.js';
import { EspnLeagueStore, espnLeagueInputSchema } from './espn/accounts.js';
import { EspnCookieStore, espnCookiesSchema } from './espn/cookies.js';
import { listEspnTeams, registerEspnRoutes, saveEspnLeague } from './espn/routes.js';
import { Providers } from './providers/registry.js';
import { SleeperAccountStore } from './sleeper/accounts.js';
import { registerSleeperRoutes, saveSleeperUsername } from './sleeper/routes.js';
import type { Following } from './ws/messages.js';
import { page as htmlNoticePage } from './pairing/pages.js';
import { Pairings, type OpenPairing } from './pairing/pairings.js';
import { registerPairingRoutes } from './pairing/routes.js';
import { Approvers, errorMessage, pairedMessage, pairRequestsMessage, PairingSockets } from './pairing/sockets.js';
import { SleeperProjectionSource } from './projections/sleeper.js';
import type { ProjectionSource } from './projections/types.js';
import { ApnsPusher, ApnsTokenStore, apnsReady } from './push/apns.js';
import { VERSION } from './version.js';
import type { SportsBoard } from './sports/board.js';
import { isSportsLeague, SPORTS_LEAGUES } from './sports/leagues.js';
import { type SportsDays, sportsDayOf } from './sports/days.js';
import { isTeamLeague, type TeamGamesBook, type TeamKind } from './sports/teamgames.js';
import type { TeamFeeds } from './sports/teamfeed.js';
import { isPickable, PICKABLE, type TeamLists } from './sports/teamlists.js';
import type { StandingsBook } from './sports/standings.js';
import { isGameId, type DriveBook } from './sports/drives.js';
import { askProblem, type AskTitles } from './vod/ask.js';
import type { VodThemes } from './vod/themes.js';
import type { MovieCollections } from './vod/collections.js';
import type { TmdbExtras } from './vod/extras.js';
import type { MdbListScores } from './vod/scores.js';
import { attachWebSocket, bearerToken, closeWebSocket, type Client } from './ws/server.js';
import { YahooApi } from './yahoo/api.js';
import type { Fetch } from './yahoo/oauth.js';
import { YahooLeagues } from './yahoo/reader.js';
import { yahooSetup } from './yahoo/setup.js';
import { YahooTokenStore } from './yahoo/tokens.js';

export type AppDeps = {
  config: Pick<Config, 'logLevel'> &
    Partial<
      Pick<
        Config,
        | 'publicUrl'
        | 'tokenEncryptionKey'
        | 'sessionSecret'
        | 'yahoo'
        | 'apns'
        | 'sleeperUsername'
        | 'espnCookies'
        | 'lights'
        | 'groupme'
        | 'commissionerPin'
        | 'adminToken'
        | 'pairingLocked'
        | 'pairingApproval'
        | 'karaokeGuestUrl'
        | 'karaokeSongsDir'
        | 'karaokeDemucsPython'
        | 'karaokeWhisperModel'
        | 'karaokeLrclibUrl'
        | 'youtubeApiKey'
        | 'spotifyClientId'
      >
    >;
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
  /** Your market's channels first among a game's channels (HOME_MARKET, match/market.ts). None: no preference. */
  homeMarket?: HomeMarket;
  /** Every league's games for the Sports tab (src/sports/). None: no `sports` messages, and GET /sports answers 404. */
  sports?: SportsBoard;
  /** Each league's standings, for the Sports tab. None, as in a replay: GET /sports/standings answers 404. */
  standings?: StandingsBook;
  /** A football game's drives, for the drive chart. None, as in a replay: GET /sports/drives answers 404. */
  drives?: DriveBook;
  /** Trailers and ratings for movie and show pages (TMDB_READ_TOKEN). None: GET /vod/extras answers 404. */
  tmdb?: TmdbExtras;
  /** The themed collections under the TV's search bar (TMDB_READ_TOKEN). None: GET /vod/themes answers 404. */
  themes?: VodThemes;
  /** The movie series on TMDB, for the Movies page (TMDB_READ_TOKEN). None: GET /vod/collections answers 404. */
  collections?: MovieCollections;
  /** Search in plain words (ANTHROPIC_API_KEY). None: POST /vod/ask answers 404. */
  ask?: AskTitles;
  /** Rotten Tomatoes, IMDb and Metacritic scores for the same pages (MDBLIST_API_KEY). None: GET /vod/extras has no `scores`. */
  scores?: MdbListScores;
  /** Other days' games, for the Sports tab. None, as in a replay: GET /sports/day answers 404. */
  sportsDays?: SportsDays;
  /** A team's next games, for the Colombia page's banners. None, as in a replay: GET /sports/team answers 404. */
  teamGames?: TeamGamesBook;
  /** The teams those banners can follow. None in a replay: GET /sports/teams answers 404. */
  teamLists?: TeamLists;
  /** Headlines and clips for the Colombia page. None in a replay: GET /sports/feed answers 404. */
  teamFeeds?: TeamFeeds;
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
  homeMarket,
  overrides,
  sports,
  standings,
  drives,
  tmdb,
  themes,
  collections,
  ask,
  scores,
  sportsDays,
  teamGames,
  teamLists,
  teamFeeds,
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
    // The game feed is reported, not judged: ESPN being down doesn't make the bridge unhealthy.
    return reply.code(ok ? 200 : 503).send({ ok, version: VERSION, games: live.feedStatus(), ...(sports ? { sports: sports.status() } : {}) });
  });

  const devices = new Devices(db, now);
  const yahoo = yahooSetup(config);
  const chatSessions = new ChatSessionManager(config.sessionSecret ?? config.tokenEncryptionKey ?? randomBytes(32), now);
  const secureCookies = Boolean(config.publicUrl?.startsWith('https://'));

  app.get('/chat', async (_req, reply) => {
    return reply
      .type('text/html; charset=utf-8')
      .send(chatWebPage({ demoLeague: Boolean(demoLeague), yahooAuth: !demoLeague && yahoo.ready }));
  });

  app.get('/chat/session', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const session = chatSessions.verifyCookieHeader(req.headers.cookie);
    if (!session) return reply.send({ authenticated: false });
    return reply.send({
      authenticated: true,
      role: 'member',
      leagueId: session.leagueId,
      teamId: session.teamId,
      teamName: session.teamName,
    });
  });

  app.post('/chat/logout', async (req, reply) => {
    const secure = secureCookies || req.protocol === 'https';
    return reply.header('Set-Cookie', chatSessions.clearCookieHeader(secure)).code(204).send();
  });

  app.get('/chat/login', async (_req, reply) => {
    if (demoLeague || !yahoo.ready) {
      return reply
        .code(503)
        .header('Content-Type', 'text/html; charset=utf-8')
        .send(htmlNoticePage('Yahoo sign-in unavailable', ["Yahoo isn't configured on this bridge yet."]));
    }
    const url = chatSessions.startYahooLogin(yahoo.app);
    if (!url) {
      return reply.code(429).send({ error: 'rate_limited', message: 'Too many sign-ins in progress. Try again in a minute.' });
    }
    return reply.header('Cache-Control', 'no-store').header('Referrer-Policy', 'no-referrer').redirect(url);
  });

  let pairings: Pairings | null = null;
  let yahooApi: YahooApi | null = null;
  let leagues: YahooLeagues | null = null;
  let settings: DeviceSettingsStore | null = null;
  if (demoLeague) {
    // Without TOKEN_ENCRYPTION_KEY, a key for this run seals the device tokens waiting for TVs.
    pairings = new Pairings({
      db,
      key: config.tokenEncryptionKey ?? randomBytes(32),
      publicUrl: config.publicUrl,
      devices,
      now,
      ttlMs: pairingTtlMs,
      // As with Yahoo: a paired TV is asked about the next one, unless .env says not to.
      approval: config.pairingApproval ?? true,
    });
    app.log.info('demo league: TVs pair without Yahoo, and nothing is read from it');
  } else if (yahoo.ready) {
    const tokens = new YahooTokenStore({ db, key: yahoo.key, app: yahoo.app, fetch, now });
    yahooApi = new YahooApi({ tokens, fetch });
    leagues = new YahooLeagues({ api: yahooApi, now });
    settings = new DeviceSettingsStore({ db, key: yahoo.key, now });
    pairings = new Pairings({
      db,
      key: yahoo.key,
      publicUrl: yahoo.publicUrl,
      yahoo: { app: yahoo.app, tokens, fetch },
      devices,
      now,
      ttlMs: pairingTtlMs,
      approval: config.pairingApproval ?? true,
    });
  } else {
    if (config.sleeperUsername) {
      settings = new DeviceSettingsStore({ db, key: config.tokenEncryptionKey ?? randomBytes(32), now });
    }
    app.log.info({ missing: yahoo.missing }, 'pairing is off until .env has these');
  }
  const pairingSockets = new PairingSockets();
  const approvers = new Approvers();
  registerPairingRoutes(app, {
    pairings,
    missing: yahoo.missing,
    locked: config.pairingLocked ?? false,
    sockets: pairingSockets,
    approvers,
    device: (req) => authenticateDevice(req),
    // The optional Sleeper step after a sign-in. Read at request time: Sleeper is set up below.
    sleeper: {
      enabled: () => sleeper !== null,
      save: (deviceId, username, log) =>
        saveSleeperUsername({ accounts: sleeperAccounts, api: sleeperApi, onChanged: (id) => live.settingsChanged(id), log }, deviceId, username),
    },
    // The optional ESPN step: a league by ID or link, then the TV's team, with the cookies for a
    // private league. Read at request time too: ESPN is set up below, only when Yahoo is and the
    // bridge isn't replaying.
    espn: {
      enabled: () => espn !== null,
      teams: async (deviceId, input) => {
        const league = espnLeagueInputSchema.safeParse(input);
        if (!league.success) return { ok: false, message: "That isn't an ESPN league. Its ID is the number after leagueId= in the league's link." };
        const found = await listEspnTeams(
          { read: (id, device) => espn!.read(id, device), cookiesFor: (device) => espnCookies?.get(device) ?? config.espnCookies },
          league.data,
          deviceId,
        );
        if (!found.ok) return { ok: false, message: found.body.message };
        return { ok: true, league: league.data, name: found.body.name, teams: found.body.teams.map(({ team, name, owner, mine }) => ({ team, name, owner, mine })) };
      },
      // Whenever ESPN is read, so is the cookie store: both need Yahoo set up and no replay.
      cookies: (deviceId, espnS2, swid) => {
        if (!espnCookies) return { ok: false, message: "This bridge can't keep ESPN cookies." };
        const parsed = espnCookiesSchema.safeParse({ espnS2, swid });
        if (!parsed.success) return { ok: false, message: parsed.error.issues[0]?.message ?? "Those aren't ESPN cookies." };
        espnCookies.save(deviceId, parsed.data);
        live.settingsChanged(deviceId);
        return { ok: true };
      },
      save: async (deviceId, input, team) => {
        const league = espnLeagueInputSchema.safeParse(input);
        if (!league.success) return { ok: false, message: "That isn't an ESPN league." };
        const deps = { read: (id: string, device?: string) => espn!.read(id, device), store: espnLeagues, ...(espnCookies ? { cookies: espnCookies } : {}), onChanged: (id: string) => live.settingsChanged(id) };
        const saved = await saveEspnLeague(deps, deviceId, league.data, team);
        if (!saved.ok) return { ok: false, message: saved.body.message };
        const found = await listEspnTeams(deps, league.data, deviceId);
        const teamName = found.ok ? found.body.teams.find((t) => t.team === team)?.name : undefined;
        const leagueName = found.ok ? found.body.name : null;
        return { ok: true, label: `${teamName ?? `team ${team}`} in ${leagueName ?? `ESPN league ${league.data}`}` };
      },
    },
    ...(yahoo.ready && !demoLeague
      ? {
          onChatCallback: async (req, reply, state, code) => {
            if (!chatSessions.consumeLoginState(state)) return false;
            if (!code) {
              void reply
                .code(400)
                .header('Content-Type', 'text/html; charset=utf-8')
                .header('Cache-Control', 'no-store')
                .send(htmlNoticePage('Sign-in canceled', ["Yahoo didn't finish signing you in.", 'Go back to /chat to try again.']));
              return true;
            }
            try {
              const teams = await chatSessions.fetchYahooTeams(yahoo.app, code, fetch);
              const bridgeLeagues = new Set(
                (db.prepare('SELECT DISTINCT league_id FROM device_settings').pluck().all() as string[]).filter(Boolean),
              );
              const matched =
                bridgeLeagues.size > 0 ? teams.find((t) => bridgeLeagues.has(t.leagueId)) : teams[0];
              if (!matched) {
                void reply
                  .code(403)
                  .header('Content-Type', 'text/html; charset=utf-8')
                  .header('Cache-Control', 'no-store')
                  .send(
                    htmlNoticePage('Not in this league', [
                      "Your Yahoo account doesn't manage a team in any league followed on this bridge.",
                      'Ask the commissioner which league is connected.',
                    ]),
                  );
                return true;
              }
              const token = chatSessions.sign({
                leagueId: matched.leagueId,
                teamId: matched.teamId,
                teamName: matched.teamName,
                userId: matched.teamId,
              });
              const secure = secureCookies || req.protocol === 'https';
              void reply
                .header('Cache-Control', 'no-store')
                .header('Referrer-Policy', 'no-referrer')
                .header('Set-Cookie', chatSessions.cookieHeader(token, secure))
                .redirect('/chat');
              return true;
            } catch (err) {
              req.log.warn({ err }, 'chat Yahoo sign-in failed');
              void reply
                .code(502)
                .header('Content-Type', 'text/html; charset=utf-8')
                .header('Cache-Control', 'no-store')
                .send(htmlNoticePage('Sign-in failed', ["Couldn't verify your Yahoo league right now.", 'Try again in a moment.']));
              return true;
            }
          },
        }
      : {}),
  });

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
  const sleeperWarm =
    projections instanceof SleeperProjectionSource
      ? (season: string, week: number) => projections.warmWeek(season, week)
      : undefined;
  // Sleeper needs only a username: the bridge-wide one in .env, or one each paired device sets
  // (PUT /device/sleeper). Devices pair through Yahoo, so per-device names need Yahoo set up.
  const sleeperApi = new SleeperApi(fetch);
  const sleeperAccounts = new SleeperAccountStore({ db, now });
  const sleeper =
    !replayed && (config.sleeperUsername || yahoo.ready)
      ? new SleeperLeagues({
          api: sleeperApi,
          username: config.sleeperUsername,
          usernameFor: (deviceId) => sleeperAccounts.username(deviceId),
          players: sleeperPlayers,
          ...(sleeperWarm ? { warmPlayers: sleeperWarm } : {}),
          now,
        })
      : null;
  // Public ESPN leagues: each device adds a league by its ID and picks its team (PUT /device/espn).
  // Devices pair through Yahoo, so this needs Yahoo set up, like per-device Sleeper usernames.
  const espnLeagues = new EspnLeagueStore({ db, now });
  // A device's espn_s2/SWID for private ESPN leagues, sealed with TOKEN_ENCRYPTION_KEY like Yahoo's tokens.
  const espnCookies = yahoo.ready && !replayed ? new EspnCookieStore({ db, key: yahoo.key, now }) : null;
  const espn =
    !replayed && yahoo.ready
      ? new EspnLeagues({
          api: new EspnFantasyApi(fetch),
          follows: (deviceId) => espnLeagues.list(deviceId),
          cookiesFor: (deviceId) => espnCookies?.get(deviceId) ?? config.espnCookies,
          now,
          log: app.log,
        })
      : null;
  // Every fantasy site this bridge reads, behind one interface (HANDOFF 4.11).
  const combined =
    !replayed && (leagues || sleeper || espn)
      ? new Providers([leagues && yahooProvider(leagues), sleeper && sleeperProvider(sleeper), espn && espnProvider(espn)], app.log)
      : null;
  // One ID per player across leagues (HANDOFF 4.11), from Sleeper's public player list, read
  // in the background on the first matchup and daily after. Not while replaying: no network.
  const crosswalk = combined ? new CrosswalkSource({ load: () => sleeperApi.players(), log: app.log }) : null;
  const lights = config.lights?.webhookUrl
    ? new LightsNotifier({ url: config.lights.webhookUrl, minPoints: config.lights.minPoints, fetch, log: app.log })
    : null;
  const apnsConfig = apnsReady(config.apns);
  const apnsPusher = apnsConfig
    ? new ApnsPusher({ config: apnsConfig, tokens: new ApnsTokenStore(db, now), now, log: app.log })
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
    teams: replayed
      ? (deviceId) => (settings?.teams(deviceId) ?? []).filter((t) => replayed.matchups.some((m) => m.teamId === t.teamId))
      : (deviceId) => settings?.teams(deviceId) ?? [],
    ...(settings && !demoLeague ? { selectTeam: (deviceId: string, teamKey: string) => settings!.select(deviceId, teamKey) } : {}),
    ...(crosswalk ? { playerId: (player: YahooPlayer) => crosswalk.playerId(player) } : {}),
    // Injury news for every league's players, from the Sleeper projections the bridge reads anyway.
    ...(!replayed && projections instanceof SleeperProjectionSource
      ? { injury: (player: YahooPlayer, pid: string | undefined) => projections.injury(player, pid) }
      : {}),
    projections,
    feed,
    guides,
    ...(sports ? { sports } : {}),
    ...(homeMarket ? { homeMarket } : {}),
    overrides: overrides ?? new DbOverrides(db, now),
    chat,
    ...(lights ? { onPlay: (play, delaySec) => void lights.notify(play, (delaySec ?? 0) * 1000) } : {}),
    ...(apnsPusher
      ? {
          onMatchup: (deviceIds, matchup, lastPlay, delaySec) => {
            for (const id of deviceIds) void apnsPusher.notifyMatchup(id, matchup, lastPlay, delaySec ?? 0);
          },
        }
      : {}),
    ...(groupme?.canPost ? { onChat: (msg) => void groupme.postFromCouchside(msg) } : {}),
    now: liveNow ?? now,
    log: app.log,
    cadence,
  });
  // One limit on wrong Commissioner PINs, shared by every route that takes the PIN.
  const pinGuard = new PinGuard(config.commissionerPin ? { pin: config.commissionerPin, now } : { now });
  registerCommissionerRoutes(app, {
    store: commissioner,
    ...(config.commissionerPin ? { pin: config.commissionerPin } : {}),
    pinGuard,
    // authenticateDevice is defined below; these run per request, after it exists.
    authenticateDevice: (req) => authenticateDevice(req),
    authenticateMember: (req) => {
      const session = chatSessions.verifyCookieHeader(req.headers.cookie);
      return session ? `${session.leagueId}:${session.teamId}` : null;
    },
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
      apns: Boolean(apnsPusher),
      commissionerPin: Boolean(config.commissionerPin),
    },
    onDeviceRevoked: (deviceId) => live.disconnectDevice(deviceId),
    now,
  });

  const verifyDevice = (token: string): Device | null => (verifyDeviceToken ? verifyDeviceToken(token) : devices.verify(token));

  /** A device used its token, on the socket or in a request: its TV has it, so the pairing that made it is done with. */
  const claim = (deviceId: string): void => {
    devices.seen(deviceId);
    const pairingId = pairings?.deviceConnected(deviceId);
    if (pairingId) pairingSockets.finish(pairingId, undefined, 'paired');
  };

  const authenticateDevice = (req: { headers: { authorization?: string } }): string | null => {
    const token = bearerToken(req.headers.authorization);
    const device = token ? verifyDevice(token) : null;
    if (device) claim(device.deviceId);
    return device?.deviceId ?? null;
  };

  // The Sports tab's games, every league (docs/bridge-api.md). The WebSocket's `sports` messages carry the same.
  // Scores are ESPN's public scoreboards, so a TV that isn't paired yet gets them too; only a paired device
  // gets `matches`, which name channels on the user's own sources.
  app.get('/sports', async (req, reply) => {
    const paired = authenticateDevice(req) !== null;
    if (!sports) return reply.code(404).send({ error: 'not_found', message: "This bridge doesn't serve the Sports tab." });
    // ?leagues=nba,mlb: those (and the NFL) only, read too if SPORTS_LEAGUES leaves them out.
    const asked = (req.query as Record<string, unknown> | undefined)?.leagues;
    const picked = typeof asked === 'string' ? asked.split(',').map((id) => id.trim().toLowerCase()).filter(isSportsLeague) : undefined;
    if (picked) sports.want(picked);
    const leagues = (await sports.current()).filter((l) => !picked || l.league === 'nfl' || picked.includes(l.league));
    return reply.send({ leagues: paired ? leagues : leagues.map((l) => ({ ...l, matches: [] })) });
  });

  // Another day's games, as GET /sports gives today's: for any TV, with channels only for a paired one.
  app.get('/sports/day', async (req, reply) => {
    const paired = authenticateDevice(req) !== null;
    if (!sports || !sportsDays) return reply.code(404).send({ error: 'not_found', message: 'This bridge only has the games on now. A replay never has other days.' });
    const query = req.query as Record<string, unknown> | undefined;
    const date = sportsDayOf(query?.date, now());
    if (!date) return reply.code(400).send({ error: 'bad_request', message: 'date must be YYYY-MM-DD, within a week of today.' });
    const picked = typeof query?.leagues === 'string' ? query.leagues.split(',').map((id) => id.trim().toLowerCase()).filter(isSportsLeague) : sports.leagues;
    try {
      const day = await sportsDays.read(date, [...new Set(['nfl' as const, ...picked])]);
      return await reply.send(paired ? day : { ...day, leagues: day.leagues.map((l) => ({ ...l, matches: [] })) });
    } catch (err) {
      req.log.warn({ date, err: String(err) }, "a day's games couldn't be read");
      return reply.code(502).send({ error: 'espn_unavailable', message: "ESPN isn't giving that day's games right now. Try again in a minute." });
    }
  });

  // One team's games on now and next, with channels for a paired TV: a national team or a club, from ESPN's soccer scoreboards.
  app.get('/sports/team', async (req, reply) => {
    const paired = authenticateDevice(req) !== null;
    if (!teamGames) return reply.code(404).send({ error: 'not_found', message: "This bridge doesn't read team schedules. A replay never does." });
    const query = (req.query ?? {}) as Record<string, unknown>;
    const team = typeof query.team === 'string' ? query.team.trim() : '';
    const kind: TeamKind | null = query.kind === 'national' || query.kind === 'club' || query.kind === 'league' ? query.kind : null;
    const id = query.id;
    if (!kind || team.length < 3 || team.length > 60) return reply.code(400).send({ error: 'bad_request', message: 'kind must be national, club or league, and team 3 to 60 characters.' });
    if (kind === 'league' && !isTeamLeague(team)) return reply.code(400).send({ error: 'bad_request', message: 'That league has no schedule here.' });
    if (id !== undefined && (typeof id !== 'string' || !/^\d{1,9}$/.test(id))) return reply.code(400).send({ error: 'bad_request', message: 'id must be a number.' });
    try {
      const answer = await teamGames.read(team, kind, id);
      return await reply.send(paired ? answer : { ...answer, matches: [] });
    } catch (err) {
      req.log.warn({ team, err: String(err) }, "a team's games couldn't be read");
      return reply.code(502).send({ error: 'espn_unavailable', message: "ESPN isn't giving that team's games right now. Try again in a minute." });
    }
  });

  // The teams a TV can put on a page's banners: the competitions to pick from, and one's teams when asked for.
  app.get('/sports/teams', async (req, reply) => {
    if (!teamLists) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no team lists. A replay never does.' });
    const leagues = Object.entries(PICKABLE).map(([id, name]) => ({ id, name }));
    const league = (req.query as Record<string, unknown> | undefined)?.league;
    if (league === undefined) return reply.send({ leagues, teams: [] });
    if (typeof league !== 'string' || !isPickable(league)) return reply.code(400).send({ error: 'bad_request', message: 'league must be one of the listed ones.' });
    try {
      return await reply.send({ leagues, league, teams: await teamLists.read(league) });
    } catch (err) {
      req.log.warn({ league, err: String(err) }, "a league's teams couldn't be read");
      return reply.code(502).send({ error: 'espn_unavailable', message: "ESPN isn't giving that league's teams right now. Try again in a minute." });
    }
  });

  // Spanish headlines and clips about Richard Ríos or Selección Colombia, from public feeds.
  app.get('/sports/feed', async (req, reply) => {
    if (!teamFeeds) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no news feeds. A replay never does.' });
    const about = (req.query as Record<string, unknown> | undefined)?.about;
    if (about !== 'colombia' && about !== 'rios') return reply.code(400).send({ error: 'bad_request', message: 'about must be colombia or rios.' });
    try {
      return await reply.send(await teamFeeds.read(about));
    } catch (err) {
      req.log.warn({ about, err: String(err) }, "a team's news couldn't be read");
      return reply.code(502).send({ error: 'news_unavailable', message: 'None of the news feeds are answering right now. Try again in a minute.' });
    }
  });

  // A movie's or show's score, age rating and trailer from TMDB, for a paired device. The TMDB token stays here.
  app.get('/vod/extras', async (req, reply) => {
    if (authenticateDevice(req) === null) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    if (!tmdb) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no TMDB_READ_TOKEN, so no trailers or ratings.' });
    const query = (req.query ?? {}) as Record<string, unknown>;
    const title = typeof query.title === 'string' ? query.title.trim() : '';
    const kind = query.kind === 'tv' ? 'tv' : query.kind === 'movie' ? 'movie' : null;
    const year = typeof query.year === 'string' && /^\d{4}$/.test(query.year) ? query.year : undefined;
    if (!kind || title.length < 2 || title.length > 200) return reply.code(400).send({ error: 'bad_request', message: 'kind must be movie or tv, and title 2 to 200 characters.' });
    try {
      const extras = await tmdb.read(kind, title, year);
      if (!extras.found || !scores) return await reply.send(extras);
      // The page still gets its trailer and TMDB score when MDBList is out.
      const more = await scores.read(kind, extras.tmdbId).catch((err: unknown) => {
        req.log.warn({ err: String(err) }, "MDBList's scores couldn't be read");
        return [];
      });
      return await reply.send(more.length ? { ...extras, scores: more } : extras);
    } catch (err) {
      req.log.warn({ err: String(err) }, "TMDB couldn't be read");
      return reply.code(502).send({ error: 'tmdb_unavailable', message: "TMDB isn't answering right now." });
    }
  });

  // The most popular Spanish-language movies or shows on TMDB, to pick them out of a provider's library by name.
  app.get('/vod/spanish', async (req, reply) => {
    if (authenticateDevice(req) === null) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    if (!tmdb) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no TMDB_READ_TOKEN.' });
    const query = (req.query ?? {}) as Record<string, unknown>;
    const kind = query.kind === 'tv' ? 'tv' : query.kind === 'movie' ? 'movie' : null;
    if (!kind) return reply.code(400).send({ error: 'bad_request', message: 'kind must be movie or tv.' });
    if (query.genre !== undefined && (query.genre !== 'reality' || kind !== 'tv')) return reply.code(400).send({ error: 'bad_request', message: 'genre can only be reality, with kind=tv.' });
    try {
      return await reply.send({ kind, titles: query.genre === 'reality' ? await tmdb.spanishReality() : await tmdb.spanishTitles(kind) });
    } catch (err) {
      req.log.warn({ err: String(err) }, "TMDB couldn't be read");
      return reply.code(502).send({ error: 'tmdb_unavailable', message: "TMDB isn't answering right now." });
    }
  });

  // Themed collections of movies and shows (box office, spies, on Netflix…), for the TV to find in its own library by name.
  app.get('/vod/themes', async (req, reply) => {
    if (authenticateDevice(req) === null) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    if (!themes) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no TMDB_READ_TOKEN.' });
    const { language = 'en' } = (req.query ?? {}) as Record<string, unknown>;
    if (language !== 'en' && language !== 'es') return reply.code(400).send({ error: 'bad_request', message: 'language must be en or es.' });
    try {
      return await reply.send(await themes.read(language));
    } catch (err) {
      req.log.warn({ err: String(err) }, "TMDB couldn't be read");
      return reply.code(502).send({ error: 'tmdb_unavailable', message: "TMDB isn't answering right now." });
    }
  });

  // Movie series (all the Avengers movies), best known first, to find in a provider's library by name.
  app.get('/vod/collections', async (req, reply) => {
    if (authenticateDevice(req) === null) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    if (!collections) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no TMDB_READ_TOKEN.' });
    try {
      return await reply.send(await collections.read());
    } catch (err) {
      req.log.warn({ err: String(err) }, "TMDB couldn't be read");
      return reply.code(502).send({ error: 'tmdb_unavailable', message: "TMDB isn't answering right now." });
    }
  });

  // Movies and shows that fit a request in plain words, from Claude. The key stays here. A POST, so the words aren't in the request log.
  app.post('/vod/ask', async (req, reply) => {
    if (authenticateDevice(req) === null) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    if (!ask) return reply.code(404).send({ error: 'no_ai_key', message: 'This bridge has no ANTHROPIC_API_KEY, so no AI search.' });
    const text = (req.body as { text?: unknown } | null)?.text;
    const words = typeof text === 'string' ? text.trim() : '';
    if (words.length < 3 || words.length > 300) return reply.code(400).send({ error: 'bad_request', message: 'text must be 3 to 300 characters.' });
    try {
      return await reply.send({ titles: await ask.read(words) });
    } catch (err) {
      const { status, error, message } = askProblem(err);
      req.log.warn({ error, status: err instanceof Error && 'status' in err ? err.status : undefined }, "Claude couldn't be asked");
      return reply.code(status).send({ error, message });
    }
  });

  // A league's standings, ESPN's public ones, for any TV. Read when asked and kept 15 minutes.
  app.get('/sports/standings', async (req, reply) => {
    if (!standings) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no standings. A replay never does.' });
    const league = (req.query as Record<string, unknown> | undefined)?.league;
    if (typeof league !== 'string' || !isSportsLeague(league)) return reply.code(400).send({ error: 'bad_request', message: 'league must be one of the Sports tab leagues.' });
    try {
      return await reply.send(await standings.read(league));
    } catch (err) {
      req.log.warn({ league, err: String(err) }, "a league's standings couldn't be read");
      return reply.code(502).send({ error: 'espn_unavailable', message: "ESPN isn't giving standings right now. Try again in a minute." });
    }
  });

  // A football game's drives, ESPN's public summary, for any TV. Kept 15 seconds while the game is on.
  app.get('/sports/drives', async (req, reply) => {
    if (!drives) return reply.code(404).send({ error: 'not_found', message: 'This bridge has no drive charts. A replay never does.' });
    const q = (req.query ?? {}) as Record<string, unknown>;
    const league = q.league;
    if (typeof league !== 'string' || !isSportsLeague(league) || !SPORTS_LEAGUES[league].football) return reply.code(400).send({ error: 'bad_request', message: 'league must be nfl or ncaaf.' });
    if (!isGameId(q.game)) return reply.code(400).send({ error: 'bad_request', message: 'game must be ESPN\'s game id, digits only.' });
    try {
      return await reply.send(await drives.read(league, q.game));
    } catch (err) {
      req.log.warn({ league, game: q.game, err: String(err) }, "a game's drives couldn't be read");
      return reply.code(502).send({ error: 'espn_unavailable', message: "ESPN isn't giving this game's drives yet. Try again in a minute." });
    }
  });

  registerStandingsRoutes(app, {
    demoLeague: Boolean(demoLeague),
    fetch,
    yahooApi,
    espnLeagues: espn,
    authenticate: authenticateDevice,
    ...(config.commissionerPin ? { commissionerPin: config.commissionerPin } : {}),
    pinGuard,
    db,
  });

  registerMoneyRoutes(app, { db, demoLeague: Boolean(demoLeague), yahooApi, authenticate: authenticateDevice });
  const songs = new SongLibrary(config.karaokeSongsDir, now);
  const stems = new StemMaker(songs, config.karaokeDemucsPython ? demucs(config.karaokeDemucsPython) : null, (m) => app.log.warn(m));
  const lrclib = new LrclibLyrics(fetch, now, config.karaokeLrclibUrl);
  const demucsPython = config.karaokeDemucsPython;
  const words = new WordMaker(songs, stems, lrclib, demucsPython ? whisper(demucsPython, config.karaokeWhisperModel ?? 'large-v3-turbo') : null, () => (demucsPython ? hasWhisper(demucsPython) : Promise.resolve(false)), (m) => app.log.warn(m));
  app.addHook('onClose', async () => {
    await Promise.all([stems.stop(), words.stop()]);
  });
  const spotify = new SpotifyPlaylists({ db, key: config.tokenEncryptionKey, clientId: config.spotifyClientId, publicUrl: config.publicUrl, now });
  registerKaraokeRoutes(app, {
    authenticate: authenticateDevice,
    guestBaseUrl: config.karaokeGuestUrl ?? config.publicUrl,
    now,
    library: songs,
    stems,
    words,
    lyrics: lrclib,
    youtube: new YouTubeKaraoke(config.youtubeApiKey, fetch, now),
    spotify: spotify.on,
  });
  registerSpotifyRoutes(app, { authenticate: authenticateDevice, spotify });

  if (groupme) {
    app.post('/webhooks/groupme', async (req, reply) => {
      const q = (req.query as Record<string, unknown> | undefined)?.secret;
      const provided = typeof q === 'string' ? q : typeof req.headers['x-groupme-secret'] === 'string' ? req.headers['x-groupme-secret'] : undefined;
      if (!groupme.acceptsWebhook) {
        return reply.code(403).send({ error: 'webhook_disabled', message: 'Set GROUPME_WEBHOOK_SECRET in .env to take GroupMe messages by webhook.' });
      }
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
    apnsPusher?.close();
    live.close();
  });

  if (sleeper) {
    registerSleeperRoutes(app, {
      authenticate: authenticateDevice,
      accounts: sleeperAccounts,
      api: sleeperApi,
      bridgeUsername: config.sleeperUsername,
      onChanged: (deviceId) => live.settingsChanged(deviceId),
    });
  }

  if (espn) {
    registerEspnRoutes(app, {
      authenticate: authenticateDevice,
      store: espnLeagues,
      read: (leagueId, deviceId) => espn.read(leagueId, deviceId),
      ...(espnCookies ? { cookies: espnCookies, cookiesFor: (deviceId: string) => espnCookies.get(deviceId) ?? config.espnCookies, bridgeCookies: Boolean(config.espnCookies) } : {}),
      onChanged: (deviceId) => live.settingsChanged(deviceId),
    });
  }

  registerDeviceRoutes(app, {
    authenticate: authenticateDevice,
    db,
    leagues: replayed ?? combined,
    settings: demoLeague ? NOT_KEPT : settings,
    teams: demoLeague ? null : settings,
    missing: yahoo.missing,
    onSettingsSaved: (deviceId) => live.settingsChanged(deviceId),
    now,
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

  const wss = attachWebSocket(
    app.server,
    verify,
    (socket, client) => {
      if (client.kind === 'pairing') {
        socket.on('error', (err) => app.log.warn({ err }, 'websocket error while pairing'));
        waitForPairing(socket, client);
        return;
      }
      if (client.kind === 'chat') {
        socket.on('error', (err) => app.log.warn({ err, userId: client.session.userId }, 'chat websocket error'));
        socket.on('message', (data, isBinary) => {
          if (!isBinary) live.receiveChat(socket, client.session, data.toString());
        });
        live.connectChat(socket, client.session);
        return;
      }
      socket.on('error', (err) => app.log.warn({ err, deviceId: client.deviceId }, 'websocket error'));
      claim(client.deviceId);
      socket.on('message', (data, isBinary) => {
        if (isBinary) return;
        const text = data.toString();
        // A TV that can show "Let this device pair?" says so in hello: it's asked from now on.
        if (pairings && saysItApproves(text) && approvers.add(socket)) {
          devices.canApprove(client.deviceId);
          const waiting = pairings.requests();
          if (waiting.length) socket.send(pairRequestsMessage(waiting));
        }
        live.receive(socket, client.deviceId, text);
      });
      live.connect(socket, client.deviceId).catch((err: unknown) => app.log.warn({ err }, 'could not send the snapshot'));
    },
    (cookieHeader) => chatSessions.verifyCookieHeader(cookieHeader),
  );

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

/** Whether a device's message is a `hello` with `approvals: true`. */
function saysItApproves(text: string): boolean {
  if (!text.includes('"approvals"')) return false;
  try {
    const message = JSON.parse(text) as { t?: unknown; approvals?: unknown } | null;
    return message?.t === 'hello' && message.approvals === true;
  } catch {
    return false;
  }
}
