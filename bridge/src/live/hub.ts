import { randomUUID } from 'node:crypto';
import { addWinPoint, firstReason, scoringReason } from '../calc/history.js';
import { buildMatchup } from '../calc/matchup.js';
import type { Matchup, WinPoint } from '../calc/types.js';
import type { ChatSession } from '../chat/session.js';
import type { ChatStore } from '../chat/store.js';
import type { ChatKind, ChatMessage, Play, Presence, PresenceDevice } from '../chat/types.js';
import type { Game, GameFeed } from '../feed/types.js';
import { matchChannels, type ChannelMatch } from '../match/channels.js';
import type { GuideBook } from '../match/guides.js';
import type { HomeMarket } from '../match/market.js';
import { MemoryOverrides, type OverrideStore } from '../match/overrides.js';
import { NO_PLAYER_PROJECTIONS, type ProjectionSource } from '../projections/types.js';
import type { SportsBoard, SportsLeagueState } from '../sports/board.js';
import { isSportsLeague, type SportsLeagueId } from '../sports/leagues.js';
import { nflSportsGames } from '../sports/nfl.js';
import {
  chatMessage,
  errorMessage,
  feedMessage,
  sportsMessage,
  gameMessage,
  matchesMessage,
  matchupMessage,
  playMessage,
  presenceMessage,
  reactMessage,
  remoteMessage,
  snapshotMessage,
  teamMessage,
  type Following,
  type TeamMatchup,
  type RemoteAction,
} from '../ws/messages.js';
import { SleeperApiError } from '../sleeper/api.js';
import { EspnApiError } from '../espn/api.js';
import { YahooApiError } from '../yahoo/api.js';
import type { ScoreboardMatchup, YahooMatchup, YahooPlayer } from '../yahoo/matchup.js';
import type { LeagueInfo } from '../yahoo/reader.js';

/** What the hub reads from Yahoo. YahooLeagues does it; a replay of recorded answers can stand in. */
export interface MatchupReader {
  league(deviceId: string, leagueId: string): Promise<LeagueInfo | undefined>;
  scoreboard(deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null>;
  rosters(deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup>;
}

/** A WebSocket, as much of one as the hub uses. */
export interface Peer {
  readonly readyState: number;
  send(data: string): void;
  once(event: 'close', listener: () => void): unknown;
  close?(code?: number, reason?: string): void;
}

const OPEN = 1;

export type Cadence = {
  /** How often Yahoo is read while a starter in the matchup is playing (HANDOFF 4.1: every 20 to 30 seconds). */
  yahooLiveMs: number;
  /** How often otherwise, for lineup changes and stat corrections. */
  yahooQuietMs: number;
  /** During games, rosters are read again at least this often even when the score holds, for the bench. */
  rostersMs: number;
  /** How often the game feed is polled while a game is on or about to start (HANDOFF 4.1: every 5 to 10 seconds). */
  feedLiveMs: number;
  feedQuietMs: number;
  /** How long a new connection's snapshot waits for the first reads. */
  firstReadWaitMs: number;
};

export const CADENCE: Readonly<Cadence> = {
  yahooLiveMs: 25_000,
  yahooQuietMs: 5 * 60_000,
  rostersMs: 2 * 60_000,
  feedLiveMs: 8_000,
  feedQuietMs: 5 * 60_000,
  firstReadWaitMs: 8_000,
};

/** The feed goes to the live pace this long before a kickoff. */
const KICKOFF_LEAD_MS = 15 * 60_000;
const RATE_LIMITED_MS = 60_000;
const UNAVAILABLE_MS = 30_000;
/** While the feed fails, each wait doubles from its pace, up to this (or the pace, when that's longer). */
const FEED_BACKOFF_MAX_MS = 60_000;
/** The feed failing this long while games are on makes the games stale: devices are told (`feed`). */
export const FEED_STALE_MS = 30_000;

type Problem = { code: string; message: string };

const SIGNED_OUT: Problem = { code: 'yahoo_reauth_required', message: 'Yahoo signed this device out. Pair it again.' };
const NOT_SET_UP: Problem = { code: 'yahoo_unavailable', message: "Yahoo isn't set up on this bridge yet." };

export type LiveHubDeps = {
  /** Null until .env has the Yahoo settings. */
  yahoo: MatchupReader | null;
  /** The league and team a device follows (PUT /device/settings), or null. With several followed teams, the active one. */
  following: (deviceId: string) => Following | null;
  /**
   * Every team a device follows, the active one among them (HANDOFF 4.10). Each is read and
   * sent while the device is connected. Just the active team when left out.
   */
  teams?: (deviceId: string) => Following[];
  /** Makes one of a device's followed teams its active one (`team.select`). False when it doesn't follow it. */
  selectTeam?: (deviceId: string, teamKey: string) => boolean;
  /** Player projections. None by default (HANDOFF §10, question 7). */
  projections?: ProjectionSource;
  /** One ID per player across Yahoo, ESPN and Sleeper (HANDOFF 4.11), sent as each player's `pid`. None by default. */
  playerId?: (player: YahooPlayer) => string | undefined;
  /** Sleeper's public injury status for a player (calc/matchup.ts), looked up each time a matchup is built. None by default. */
  injury?: (player: YahooPlayer, pid: string | undefined) => string | undefined;
  /** Polled while devices are connected. Leave it out when games are pushed with setGames, as a replay does. */
  feed?: GameFeed;
  /** Your sources' channels and guides, for matching games to channels (HANDOFF 4.3). None: no matches. */
  guides?: GuideBook;
  /** Your market's channels come first among a game's channels from one source (HOME_MARKET, match/market.ts). None: no preference. */
  homeMarket?: HomeMarket;
  /** Channels picked by hand (match.override). Kept in memory for this run by default. */
  overrides?: OverrideStore;
  /** Every league's games for the Sports tab, sent to clients whose `hello` has `sports: true`. None: they get no `sports`. */
  sports?: SportsBoard;
  /** League chat and reactions (Phase 4). When omitted, chat.send / chat.react are ignored. */
  chat?: ChatStore;
  /** Called for each emitted play (e.g. smart-light TD webhook), with the TV's reported Spoiler Shield delay. */
  onPlay?: (play: Play, delaySec?: number) => void;
  /** Called when a watched matchup changes, for iPhone Live Activity APNs pushes. */
  onMatchup?: (deviceIds: readonly string[], matchup: Matchup, lastPlay?: Play, delaySec?: number) => void;
  /** Called for each chat message sent by a Couchside client (e.g. GroupMe bridge). */
  onChat?: (message: ChatMessage) => void;
  /** Times on the win-chance line and kickoff windows. A replay's clock while replaying. */
  now?: () => number;
  log: { warn(details: object, message: string): void };
  cadence?: Partial<Cadence>;
};

/** A followed league and team: read from Yahoo for every device following it, as long as one is connected. */
type Watch = {
  key: string;
  following: Following;
  /** Connected devices following it. */
  devices: Set<string>;
  /** Devices Yahoo signed out: never read with again, and sent no league data. */
  signedOut: Set<string>;
  league?: LeagueInfo;
  /** Undefined until Yahoo first answers; null when the team plays nobody this week. */
  yahoo?: YahooMatchup | null;
  projections: ReadonlyMap<string, number>;
  history: WinPoint[];
  matchup: Matchup | null;
  /** The last `matchup` message sent, to send only changes. */
  sent?: string;
  problem?: Problem;
  rostersAt: number;
  readAt?: number;
  timer?: NodeJS.Timeout;
  /** When the timer fires, in wall-clock ms. */
  dueAt?: number;
  reading?: Promise<void>;
  /** A read asked for while one was under way, to start when it's done. */
  again?: Promise<void>;
};

type Connection = {
  peer: Peer;
  deviceId: string;
  /** Set for leaguemate `/chat` cookie sessions: strictly limited to league chat & presence (never TV Remote or overrides). */
  chatSession?: ChatSession;
  ready: boolean;
  pending?: object;
  /**
   * The client said in `hello` that it reads `teamKey` (HANDOFF 4.10): it's sent every
   * followed team's matchups, plays and chat, not just the active team's.
   */
  teams?: boolean;
  /** The client said in `hello` that it shows the Sports tab: it gets every league's `sports` message. */
  sports?: boolean;
  /**
   * The leagues it picked (`hello` `sportsLeagues`, or `sports.leagues`): it gets only those and
   * the NFL. Unset: every league the bridge reads.
   */
  sportsLeagues?: Set<SportsLeagueId>;
  /** Set once the client sends `hello` or `watching`, for league presence. */
  presence?: {
    device: PresenceDevice;
    gameId?: string;
    channelLabel?: string;
    delaySec?: number;
  };
};

/**
 * The live side of the bridge (HANDOFF 4.1, `ws/`): each paired device gets one snapshot
 * when it connects, then a `game` for every game that changes and the whole `matchup`
 * whenever anything in it does (docs/bridge-api.md). Games come from the feed, polled
 * while anyone is connected, or are pushed by a replay. Each followed matchup is read
 * from Yahoo while a device following it is connected: every 25 seconds while one of
 * its starters is playing, every 5 minutes otherwise, and the rosters only when the
 * score moved or two minutes have gone by.
 */
export class LiveHub {
  private readonly connections = new Set<Connection>();
  private readonly watches = new Map<string, Watch>();
  private readonly cadence: Cadence;
  private readonly now: () => number;
  private readonly overrides: OverrideStore;
  private games: Game[] = [];
  private gamesAt: number | undefined;
  /** Each game's channels, as last worked out, and the `matches` message they make. */
  private matches: ChannelMatch[] = [];
  private matchesSent: string | undefined;
  /** What matching reads of the games (which, when, who): scores and clocks don't move a match. */
  private matchedGames: string | undefined;
  private feedTimer: NodeJS.Timeout | undefined;
  private feedReading: Promise<void> | undefined;
  /** Failed polls in a row. */
  private feedFailures = 0;
  /** When the first of them failed. */
  private feedFailingSince: number | undefined;
  /** The `feed` message devices last got: stale since when, or null once the feed answers again. */
  private feedStaleSince: string | null = null;
  private closed = false;

  constructor(private readonly deps: LiveHubDeps) {
    this.cadence = { ...CADENCE, ...deps.cadence };
    this.now = deps.now ?? Date.now;
    this.overrides = deps.overrides ?? new MemoryOverrides();
    deps.sports?.onChange((state) => {
      const message = sportsMessage(state);
      for (const conn of this.connections) if (conn.ready && conn.sports && wantsLeague(conn, state)) send(conn, message);
    });
  }

  /** A paired device connected: its snapshot goes out once the first reads are in, then its deltas. */
  async connect(peer: Peer, deviceId: string): Promise<void> {
    const conn: Connection = { peer, deviceId, ready: false };
    this.connections.add(conn);
    peer.once('close', () => this.disconnect(conn));
    await this.sendSnapshot(conn);
  }

  /**
   * A leaguemate connected to `/chat` via a signed session cookie.
   * Receives only league chat, presence, and live games — never TV Remote controls,
   * channel overrides, or another owner's private matchup data.
   */
  connectChat(peer: Peer, session: ChatSession): void {
    const conn: Connection = {
      peer,
      deviceId: `chat:${session.userId}`,
      chatSession: session,
      ready: true,
      presence: { device: 'web' },
    };
    this.connections.add(conn);
    peer.once('close', () => this.disconnect(conn));
    const recent = this.deps.chat ? this.deps.chat.recent(session.leagueId) : [];
    const presence = this.presenceFor(session.leagueId);
    send(
      conn,
      snapshotMessage({
        following: { leagueId: session.leagueId, teamId: session.teamId },
        matchup: null,
        games: this.games,
        matches: [],
        chat: { recent },
        presence,
      }),
    );
    this.broadcastPresence(session.leagueId);
  }

  /** Handles messages from a leaguemate chat-only socket, enforcing strict privilege boundaries. */
  receiveChat(peer: Peer, session: ChatSession, data: string): void {
    let message: unknown;
    try {
      message = JSON.parse(data);
    } catch {
      return reply(peer, errorMessage('bad_request', "That message wasn't JSON."));
    }
    if (!isObject(message) || typeof message.t !== 'string') return;
    const conn = this.connectionOf(peer);
    switch (message.t) {
      case 'hello':
        if (conn) {
          const device = message.device === 'phone' || message.device === 'web' ? message.device : 'web';
          conn.presence = { ...conn.presence, device };
          this.broadcastPresence(session.leagueId);
        }
        return;
      case 'watching':
        if (conn) {
          const gameId = isId(message.gameId) ? message.gameId : undefined;
          const channelLabel =
            typeof message.channelLabel === 'string' && message.channelLabel.trim()
              ? message.channelLabel.trim().slice(0, 80)
              : undefined;
          conn.presence = {
            device: conn.presence?.device ?? 'web',
            ...(gameId ? { gameId } : {}),
            ...(channelLabel ? { channelLabel } : {}),
          };
          this.broadcastPresence(session.leagueId);
        }
        return;
      case 'chat.send': {
        if (!this.deps.chat) return;
        if (typeof message.text !== 'string') return reply(peer, errorMessage('bad_request', 'chat.send needs text.'));
        const kind = message.kind === undefined ? undefined : (message.kind as ChatKind);
        const refPlayId = isId(message.refPlayId) ? message.refPlayId : undefined;
        const gameId = isId(message.gameId) ? message.gameId : undefined;
        const result = this.deps.chat.send({
          leagueId: session.leagueId,
          userId: session.userId,
          userName: session.teamName,
          teamName: session.teamName,
          text: message.text,
          ...(kind !== undefined ? { kind } : {}),
          ...(refPlayId ? { refPlayId } : {}),
          ...(gameId ? { gameId } : {}),
        });
        if (!result.ok) return reply(peer, errorMessage(result.code, result.message));
        const encoded = chatMessage(result.message);
        for (const c of this.chatConnections(session.leagueId)) send(c, encoded);
        this.deps.onChat?.(result.message);
        return;
      }
      case 'chat.react': {
        if (!this.deps.chat) return;
        if (!isId(message.messageId)) return reply(peer, errorMessage('bad_request', 'chat.react needs a messageId.'));
        if (typeof message.emoji !== 'string') return reply(peer, errorMessage('bad_request', 'chat.react needs an emoji.'));
        const result = this.deps.chat.react(session.leagueId, message.messageId, session.userId, message.emoji);
        if (!result.ok) return reply(peer, errorMessage(result.code, result.message));
        const encoded = reactMessage(result.messageId, result.reactions);
        for (const c of this.chatConnections(session.leagueId)) send(c, encoded);
        return;
      }
      case 'remote.command':
      case 'match.override':
        return reply(peer, errorMessage('forbidden', 'Only the paired TV owner can control TV playback or channels.'));
      default:
        return;
    }
  }

  /** The device picked another league or team: it starts over with a new snapshot. */
  settingsChanged(deviceId: string): void {
    for (const conn of this.connections) if (conn.deviceId === deviceId) void this.sendSnapshot(conn);
  }

  /** A device was revoked: close every open socket for it and stop polling on its behalf. */
  disconnectDevice(deviceId: string): number {
    const matching = [...this.connections].filter((c) => c.deviceId === deviceId);
    for (const conn of matching) {
      this.disconnect(conn);
      try {
        conn.peer.close?.(4001, 'revoked');
      } catch {
        // Socket may already be closing.
      }
    }
    return matching.length;
  }

  /** The games as the feed or a replay has them now. Sends what changed. */
  setGames(read: readonly Game[]): void {
    const before = new Map(this.games.map((g) => [g.id, g]));
    this.deps.sports?.push('nfl', nflSportsGames(read));
    // Records and leaders are for the Sports tab's game page; `game` messages stay as they were.
    const games = read.map(({ extras: _extras, ...game }): Game => game);
    this.games = [...games];
    const ids = new Set(games.map((g) => g.id));
    // The feed moved on to another week: start every device over.
    const newWeek = [...before.keys()].some((id) => !ids.has(id));
    if (!newWeek) {
      for (const game of games) {
        const was = before.get(game.id);
        if (was && JSON.stringify(was) === JSON.stringify(game)) continue;
        const message = gameMessage(game);
        for (const conn of this.connections) if (conn.ready) send(conn, message);
      }
    }
    for (const watch of this.watches.values()) {
      if (newWeek) watch.sent = undefined;
      this.rebuild(watch, !newWeek);
      this.hurry(watch);
    }
    if (newWeek) {
      this.rematch(false);
      for (const conn of this.connections) if (conn.ready && !conn.chatSession) void this.sendSnapshot(conn);
    } else {
      this.rematch(true);
    }
  }

  /** The guides changed: sends the matches if that moved any. */
  guidesChanged(): void {
    this.deps.sports?.rematch();
    this.rematch(true, true);
  }

  /**
   * A message from a paired device's socket (docs/bridge-api.md, Client → server).
   * Handles `match.override`, `hello`, `watching`, `chat.send`, and `chat.react`.
   */
  receive(peer: Peer, deviceId: string, data: string): void {
    let message: unknown;
    try {
      message = JSON.parse(data);
    } catch {
      return reply(peer, errorMessage('bad_request', "That message wasn't JSON."));
    }
    if (!isObject(message) || typeof message.t !== 'string') return;
    switch (message.t) {
      case 'match.override': {
        const problem = this.override(message, deviceId);
        if (problem) reply(peer, errorMessage('bad_request', problem));
        return;
      }
      case 'hello':
        this.handleHello(peer, deviceId, message);
        return;
      case 'watching':
        this.handleWatching(peer, deviceId, message);
        return;
      case 'chat.send':
        this.handleChatSend(peer, deviceId, message);
        return;
      case 'chat.react':
        this.handleChatReact(peer, deviceId, message);
        return;
      case 'remote.command':
        this.handleRemoteCommand(peer, deviceId, message);
        return;
      case 'team.select':
        this.handleTeamSelect(peer, deviceId, message);
        return;
      case 'sports.leagues': {
        const conn = this.connectionOf(peer);
        if (!conn || !this.deps.sports) return;
        this.pickLeagues(conn, message.leagues);
        if (conn.ready && conn.sports) this.sendSports(conn);
        return;
      }
      default:
        return;
    }
  }

  /**
   * Keeps the leagues a TV picked, known ones only, and has the board read them too. Anything
   * but an array leaves the pick as it was.
   */
  private pickLeagues(conn: Connection, value: unknown): void {
    if (!Array.isArray(value) || !this.deps.sports) return;
    const ids = value.filter((v): v is string => typeof v === 'string').map((v) => v.trim().toLowerCase()).filter(isSportsLeague);
    conn.sportsLeagues = new Set(ids);
    this.deps.sports.want(ids);
  }

  /** Every league this client gets, as it stands. */
  private sendSports(conn: Connection): void {
    if (!this.deps.sports) return;
    for (const state of this.deps.sports.state()) if (wantsLeague(conn, state)) send(conn, sportsMessage(state));
  }

  /** Every team a device follows, with the active one put first if the store left it out. */
  private followedOf(deviceId: string): Following[] {
    const active = this.deps.following(deviceId);
    const listed = this.deps.teams?.(deviceId) ?? [];
    const all = active && !listed.some((t) => t.teamId === active.teamId) ? [active, ...listed] : listed;
    const seen = new Set<string>();
    return all.filter((f) => !seen.has(f.teamId) && seen.add(f.teamId));
  }

  /** Whether [watch] is the active team of [conn]'s device. */
  private isActive(conn: Connection, watch: Watch): boolean {
    return this.deps.following(conn.deviceId)?.teamId === watch.following.teamId;
  }

  /** Whether [conn] gets [watch]'s deltas: always for its active team, and for the others once it reads `teamKey`. */
  private gets(conn: Connection, watch: Watch): boolean {
    return conn.ready && (conn.teams === true || this.isActive(conn, watch));
  }

  /** `team.select`: switches the device's active team, then sends each of its sockets what changed. */
  private handleTeamSelect(peer: Peer, deviceId: string, message: Record<string, unknown>): void {
    if (!isId(message.teamKey)) return reply(peer, errorMessage('bad_request', 'team.select needs a teamKey.'));
    const teamKey = message.teamKey;
    const before = this.deps.following(deviceId);
    if (before?.teamId === teamKey) return;
    if (!this.followedOf(deviceId).some((t) => t.teamId === teamKey)) {
      return reply(peer, errorMessage('unknown_team', "This device doesn't follow that team."));
    }
    if (!this.deps.selectTeam || !this.deps.selectTeam(deviceId, teamKey)) {
      return reply(peer, errorMessage('unknown_team', "This bridge couldn't switch to that team."));
    }
    const following = this.deps.following(deviceId);
    if (!following) return;
    for (const conn of this.connections) {
      if (conn.deviceId !== deviceId || conn.chatSession) continue;
      if (conn.teams) {
        const watch = this.watches.get(watchKey(following));
        const signedOut = watch?.signedOut.has(deviceId) ?? false;
        const recent = !signedOut && this.deps.chat ? this.deps.chat.recent(following.leagueId) : [];
        send(conn, teamMessage(following, { recent }, signedOut ? [] : this.presenceFor(following.leagueId)));
      } else {
        // A client that doesn't read `teamKey` holds only the active matchup: it starts over.
        void this.sendSnapshot(conn);
      }
    }
    if (before && before.leagueId !== following.leagueId) this.broadcastPresence(before.leagueId);
    this.broadcastPresence(following.leagueId);
  }

  private connectionOf(peer: Peer): Connection | undefined {
    for (const conn of this.connections) if (conn.peer === peer) return conn;
    return undefined;
  }

  private leagueOf(deviceId: string): { leagueId: string; teamId: string; teamName: string } | undefined {
    const following = this.deps.following(deviceId);
    if (!following) return undefined;
    const watch = this.watches.get(watchKey(following));
    const teamName = watch?.matchup?.me.teamName ?? following.teamId;
    return { leagueId: following.leagueId, teamId: following.teamId, teamName };
  }

  private handleHello(peer: Peer, deviceId: string, message: Record<string, unknown>): void {
    const conn = this.connectionOf(peer);
    if (!conn) return;
    const device = message.device === 'phone' || message.device === 'web' ? message.device : 'tv';
    const delaySec = typeof message.delaySec === 'number' && Number.isFinite(message.delaySec) ? Math.max(0, Math.round(message.delaySec)) : undefined;
    conn.presence = {
      ...conn.presence,
      device,
      ...(delaySec !== undefined ? { delaySec } : {}),
    };
    if (message.sports === true && this.deps.sports) this.pickLeagues(conn, message.sportsLeagues);
    if (message.sports === true && !conn.sports && this.deps.sports) {
      conn.sports = true;
      this.sportsDemand();
      // Before its snapshot, they follow it (sendSnapshot).
      if (conn.ready) this.sendSports(conn);
    }
    if (message.teams === true && !conn.teams) {
      conn.teams = true;
      // What changed between the snapshot and this hello, for the teams it wasn't sent yet.
      if (conn.ready) {
        for (const watch of this.watches.values()) {
          if (!watch.devices.has(deviceId) || watch.signedOut.has(deviceId) || this.isActive(conn, watch)) continue;
          send(conn, matchupMessage(watch.matchup, watch.following.teamId));
        }
      }
    }
    const info = this.leagueOf(deviceId);
    if (info) this.broadcastPresence(info.leagueId);
  }

  private handleWatching(peer: Peer, deviceId: string, message: Record<string, unknown>): void {
    const conn = this.connectionOf(peer);
    if (!conn) return;
    const gameId = isId(message.gameId) ? message.gameId : undefined;
    const channelLabel = typeof message.channelLabel === 'string' && message.channelLabel.trim() ? message.channelLabel.trim().slice(0, 80) : undefined;
    const delaySec = typeof message.delaySec === 'number' && Number.isFinite(message.delaySec) ? Math.max(0, Math.round(message.delaySec)) : conn.presence?.delaySec;
    conn.presence = {
      device: conn.presence?.device ?? 'tv',
      ...(gameId ? { gameId } : {}),
      ...(channelLabel ? { channelLabel } : {}),
      ...(delaySec !== undefined ? { delaySec } : {}),
    };
    const info = this.leagueOf(deviceId);
    if (info) this.broadcastPresence(info.leagueId);
  }

  private handleChatSend(peer: Peer, deviceId: string, message: Record<string, unknown>): void {
    if (!this.deps.chat) return;
    const info = this.leagueOf(deviceId);
    if (!info) return reply(peer, errorMessage('bad_request', 'Follow a league before sending chat messages.'));
    if (typeof message.text !== 'string') return reply(peer, errorMessage('bad_request', 'chat.send needs text.'));
    const kind = message.kind === undefined ? undefined : (message.kind as ChatKind);
    const refPlayId = isId(message.refPlayId) ? message.refPlayId : undefined;
    const gameId = isId(message.gameId) ? message.gameId : undefined;
    const result = this.deps.chat.send({
      leagueId: info.leagueId,
      userId: info.teamId,
      userName: info.teamName,
      teamName: info.teamName,
      text: message.text,
      ...(kind !== undefined ? { kind } : {}),
      ...(refPlayId ? { refPlayId } : {}),
      ...(gameId ? { gameId } : {}),
    });
    if (!result.ok) return reply(peer, errorMessage(result.code, result.message));
    const encoded = chatMessage(result.message);
    for (const conn of this.chatConnections(info.leagueId)) send(conn, encoded);
    this.deps.onChat?.(result.message);
  }

  /**
   * Injects a chat message from an external bridge (such as GroupMe or Commissioner's Room)
   * into [leagueId] — or into every active league when omitted — and broadcasts it to all
   * connected devices in those leagues.
   */
  injectExternalChat(input: { leagueId?: string; userId: string; userName: string; teamName: string; text: string }): ChatMessage | null {
    if (!this.deps.chat) return null;
    const targets = input.leagueId ? [input.leagueId] : this.activeLeagueIds();
    if (targets.length === 0) return null;
    let first: ChatMessage | null = null;
    for (const targetLeague of targets) {
      const result = this.deps.chat.send({
        leagueId: targetLeague,
        userId: input.userId,
        userName: input.userName,
        teamName: input.teamName,
        text: input.text,
        kind: 'text',
      });
      if (!result.ok) continue;
      if (!first) first = result.message;
      const encoded = chatMessage(result.message);
      for (const conn of this.chatConnections(targetLeague)) send(conn, encoded);
    }
    return first;
  }

  private activeLeagueIds(): string[] {
    const ids = new Set<string>();
    for (const conn of this.connections) {
      const f = this.deps.following(conn.deviceId);
      if (f) ids.add(f.leagueId);
    }
    return [...ids];
  }

  private handleChatReact(peer: Peer, deviceId: string, message: Record<string, unknown>): void {
    if (!this.deps.chat) return;
    const info = this.leagueOf(deviceId);
    if (!info) return reply(peer, errorMessage('bad_request', 'Follow a league before reacting to chat messages.'));
    if (!isId(message.messageId)) return reply(peer, errorMessage('bad_request', 'chat.react needs a messageId.'));
    if (typeof message.emoji !== 'string') return reply(peer, errorMessage('bad_request', 'chat.react needs an emoji.'));
    const result = this.deps.chat.react(info.leagueId, message.messageId, info.teamId, message.emoji);
    if (!result.ok) return reply(peer, errorMessage(result.code, result.message));
    const encoded = reactMessage(result.messageId, result.reactions);
    for (const conn of this.chatConnections(info.leagueId)) send(conn, encoded);
  }

  /** Relays a validated phone-remote command only to connected TVs authenticated as the same [deviceId]. */
  private handleRemoteCommand(peer: Peer, deviceId: string, message: Record<string, unknown>): void {
    const action = typeof message.action === 'string' && REMOTE_ACTIONS.has(message.action as RemoteAction)
      ? (message.action as RemoteAction)
      : undefined;
    if (!action) return reply(peer, errorMessage('bad_request', 'remote.command needs a valid action.'));
    const gameId = isId(message.gameId) ? message.gameId : undefined;
    if (action === 'tune_game' && !gameId) return reply(peer, errorMessage('bad_request', 'tune_game needs a gameId.'));
    const delayDeltaSec =
      typeof message.delayDeltaSec === 'number' && Number.isFinite(message.delayDeltaSec)
        ? Math.max(-60, Math.min(60, Math.round(message.delayDeltaSec)))
        : undefined;
    const delaySec =
      typeof message.delaySec === 'number' && Number.isFinite(message.delaySec)
        ? Math.max(0, Math.min(180, Math.round(message.delaySec)))
        : undefined;
    const encoded = remoteMessage({
      action,
      ...(gameId ? { gameId } : {}),
      ...(delayDeltaSec !== undefined ? { delayDeltaSec } : {}),
      ...(delaySec !== undefined ? { delaySec } : {}),
    });
    for (const conn of this.connections) {
      if (!conn.ready || conn.peer === peer || conn.deviceId !== deviceId) continue;
      if (conn.presence && conn.presence.device !== 'tv') continue;
      send(conn, encoded);
    }
  }

  private leagueConnections(leagueId: string): Connection[] {
    return [...this.connections].filter((c) => {
      if (!c.ready) return false;
      const lid = c.chatSession ? c.chatSession.leagueId : this.deps.following(c.deviceId)?.leagueId;
      return lid === leagueId;
    });
  }

  /**
   * Who gets [leagueId]'s chat: everyone whose active league it is, and devices that read
   * `teamKey` and follow a team in it (HANDOFF 4.10: the others count as unread on the switcher).
   */
  private chatConnections(leagueId: string): Connection[] {
    const active = new Set(this.leagueConnections(leagueId));
    for (const c of this.connections) {
      if (!c.ready || c.chatSession || !c.teams || active.has(c)) continue;
      if (this.followedOf(c.deviceId).some((t) => t.leagueId === leagueId)) active.add(c);
    }
    return [...active];
  }

  private presenceFor(leagueId: string): Presence[] {
    const list: Presence[] = [];
    for (const conn of this.connections) {
      if (!conn.presence) continue;
      if (conn.chatSession) {
        if (conn.chatSession.leagueId !== leagueId) continue;
        list.push({
          userId: conn.chatSession.userId,
          name: conn.chatSession.teamName,
          teamName: conn.chatSession.teamName,
          device: conn.presence.device,
          ...(conn.presence.gameId ? { gameId: conn.presence.gameId } : {}),
          ...(conn.presence.channelLabel ? { channelLabel: conn.presence.channelLabel } : {}),
        });
        continue;
      }
      const info = this.leagueOf(conn.deviceId);
      if (!info || info.leagueId !== leagueId) continue;
      list.push({
        userId: info.teamId,
        name: info.teamName,
        teamName: info.teamName,
        device: conn.presence.device,
        ...(conn.presence.gameId ? { gameId: conn.presence.gameId } : {}),
        ...(conn.presence.channelLabel ? { channelLabel: conn.presence.channelLabel } : {}),
        ...(conn.presence.delaySec !== undefined ? { delaySec: conn.presence.delaySec } : {}),
      });
    }
    return list;
  }

  private broadcastPresence(leagueId: string): void {
    const encoded = presenceMessage(this.presenceFor(leagueId));
    for (const conn of this.leagueConnections(leagueId)) send(conn, encoded);
  }

  /** Saves a device's channel pick and sends the matches it changes. Returns what's wrong with it, if anything. */
  private override(message: Record<string, unknown>, deviceId: string): string | undefined {
    const { gameId, sourceId, channelId } = message;
    if (!isId(gameId)) return 'match.override needs a gameId.';
    if (!this.games.some((g) => g.id === gameId)) return "match.override's gameId isn't one of this week's games.";
    if (channelId === null) {
      this.overrides.set(gameId, null, deviceId);
      this.rematch(true, true);
      return undefined;
    }
    if (!isId(sourceId)) return 'match.override needs a sourceId.';
    if (!isId(channelId)) return 'match.override needs a channelId, or null to go back to the matched channels.';
    const source = this.deps.guides?.guides().find((g) => g.sourceId === sourceId);
    if (!source) return "match.override's sourceId isn't one of the bridge's sources.";
    if (!source.channels.some((c) => c.id === channelId)) return "match.override's channelId isn't in that source's channel list.";
    this.overrides.set(gameId, { sourceId, channelId }, deviceId);
    this.rematch(true, true);
    return undefined;
  }

  /**
   * Works each game's channels out again when the games or guides changed, and sends
   * them to every device when they moved. `sendIt` false: a snapshot will carry them.
   */
  private rematch(sendIt: boolean, force = false): void {
    const games = JSON.stringify(this.games.map((g) => [g.id, g.kickoff, g.home.abbr, g.away.abbr]));
    if (!force && games === this.matchedGames) return;
    this.matchedGames = games;
    const guides = this.deps.guides?.guides() ?? [];
    this.matches = guides.length > 0 ? matchChannels(this.games, guides, this.overrides.all(), this.deps.homeMarket) : [];
    const message = matchesMessage(this.matches);
    if (message === this.matchesSent) return;
    this.matchesSent = message;
    if (sendIt) for (const conn of this.connections) if (conn.ready) send(conn, message);
  }

  /**
   * Reads the feed and Yahoo for every followed matchup now, rather than when they're
   * due. A Yahoo read already under way is followed by another, so what changed before
   * this call is in what it resolves with: a replay calls this for each answer it plays.
   */
  async refresh(): Promise<void> {
    const reads = [...this.watches.values()].filter((w) => this.readerFor(w)).map((w) => this.readAgain(w));
    if (this.deps.feed) reads.push(this.feedReading ?? this.pollFeed());
    await Promise.all(reads);
  }

  /**
   * How the game feed stands, for GET /health: `off` with no feed (a replay pushes games),
   * `idle` before its first poll (it polls only while a device is connected), `ok`,
   * `failing` since its last poll failed, or `stale` once devices were told so.
   */
  feedStatus(): { feed: 'off' | 'idle' | 'ok' | 'failing' | 'stale'; updatedAt: string | null } {
    const updatedAt = this.gamesAt === undefined ? null : new Date(this.gamesAt).toISOString();
    if (!this.deps.feed) return { feed: 'off', updatedAt };
    if (this.feedStaleSince) return { feed: 'stale', updatedAt };
    if (this.feedFailures > 0) return { feed: 'failing', updatedAt };
    return { feed: updatedAt ? 'ok' : 'idle', updatedAt };
  }

  /** Stops polling. The sockets are closed by the WebSocket server. */
  close(): void {
    this.closed = true;
    this.deps.sports?.close();
    clearTimeout(this.feedTimer);
    for (const watch of this.watches.values()) clearTimeout(watch.timer);
    this.deps.guides?.idle?.();
  }

  /** Tells the Sports board how many TVs show the Sports tab, so it polls only while one does. */
  private sportsDemand(): void {
    let count = 0;
    for (const conn of this.connections) if (conn.sports) count++;
    this.deps.sports?.setDemand(count);
  }

  private async sendSnapshot(conn: Connection): Promise<void> {
    const pending = {};
    conn.pending = pending;
    conn.ready = false;
    const all = this.join(conn.deviceId);
    // A guide read can take minutes: the snapshot doesn't wait, and the matches follow when it's done.
    this.deps.guides?.wake?.().catch(() => undefined);
    // Warm: the bridge already holds this week's games and every followed team's matchup, as when
    // the TV comes back from another app or its socket dropped. The snapshot goes out at once with
    // what's held, and anything the fresh reads change follows as deltas, instead of the TV waiting
    // seconds for Yahoo before it shows anything.
    const warm = (!this.deps.feed || this.gamesAt !== undefined) && all.every((w) => w.readAt !== undefined);
    const reads = within(Promise.all([this.wakeFeed(), ...all.map((w) => this.wake(w))]), this.cadence.firstReadWaitMs);
    if (!warm) await reads;
    // Superseded by a later snapshot, or gone.
    if (conn.pending !== pending || !this.connections.has(conn)) return;

    const following = this.deps.following(conn.deviceId);
    const watch = following && this.deps.yahoo ? this.watches.get(watchKey(following)) : undefined;
    const signedOut = watch?.signedOut.has(conn.deviceId) ?? false;
    const teams: TeamMatchup[] = all.map((w) => ({
      teamKey: w.following.teamId,
      leagueId: w.following.leagueId,
      teamId: w.following.teamId,
      matchup: w.signedOut.has(conn.deviceId) ? null : w.matchup,
    }));
    conn.ready = true;
    const recent = following && !signedOut && this.deps.chat ? this.deps.chat.recent(following.leagueId) : [];
    const presence = following && !signedOut ? this.presenceFor(following.leagueId) : [];
    send(
      conn,
      snapshotMessage({
        following,
        matchup: watch && !signedOut ? watch.matchup : null,
        teams,
        games: this.games,
        matches: this.matches,
        chat: { recent },
        presence,
      }),
    );
    const problem = signedOut ? SIGNED_OUT : following && !this.deps.yahoo ? NOT_SET_UP : watch?.problem;
    if (problem) send(conn, errorMessage(problem.code, problem.message));
    if (this.feedStaleSince) send(conn, feedMessage(this.feedStaleSince));
    if (conn.sports) this.sendSports(conn);
    // Callers still get a promise that settles once the matchups are current.
    if (warm) await reads;
  }

  private disconnect(conn: Connection): void {
    const leagueId = conn.presence
      ? conn.chatSession
        ? conn.chatSession.leagueId
        : this.deps.following(conn.deviceId)?.leagueId
      : undefined;
    this.connections.delete(conn);
    if (conn.sports) this.sportsDemand();
    if (leagueId) this.broadcastPresence(leagueId);
    if (conn.chatSession) return;
    if ([...this.connections].some((c) => !c.chatSession && c.deviceId === conn.deviceId)) return;
    for (const watch of this.watches.values()) this.leave(watch, conn.deviceId);
    if (![...this.connections].some((c) => !c.chatSession)) {
      clearTimeout(this.feedTimer);
      this.feedTimer = undefined;
      this.deps.guides?.idle?.();
    }
  }

  /**
   * Puts a device in the watch of every team it follows, out of any other. Empty when it
   * follows nothing, or Yahoo isn't set up.
   */
  private join(deviceId: string): Watch[] {
    const followed = this.deps.yahoo ? this.followedOf(deviceId) : [];
    const keys = new Set(followed.map(watchKey));
    for (const watch of this.watches.values()) if (!keys.has(watch.key)) this.leave(watch, deviceId);
    return followed.map((following) => {
      const key = watchKey(following);
      let watch = this.watches.get(key);
      if (!watch) {
        watch = { key, following, devices: new Set(), signedOut: new Set(), projections: new Map(), history: [], matchup: null, rostersAt: 0 };
        this.watches.set(key, watch);
      }
      watch.devices.add(deviceId);
      return watch;
    });
  }

  private leave(watch: Watch, deviceId: string): void {
    if (watch.devices.delete(deviceId) && !this.readerFor(watch)) {
      clearTimeout(watch.timer);
      watch.timer = undefined;
    }
  }

  /** The device to read Yahoo with: any connected follower Yahoo hasn't signed out. */
  private readerFor(watch: Watch): string | undefined {
    for (const deviceId of watch.devices) if (!watch.signedOut.has(deviceId)) return deviceId;
    return undefined;
  }

  /** Starts a read now if the last one is older than the watch's pace. Resolves when the matchup is current. */
  private wake(watch: Watch): Promise<void> {
    if (watch.reading) return watch.reading;
    if (watch.readAt !== undefined && this.now() - watch.readAt < this.interval(watch)) {
      if (!watch.timer) this.schedule(watch);
      return Promise.resolve();
    }
    return this.readerFor(watch) ? this.read(watch) : Promise.resolve();
  }

  /** A read that starts after this call: now, or once the one under way is done. */
  private readAgain(watch: Watch): Promise<void> {
    if (!watch.reading) return this.read(watch);
    watch.again ??= watch.reading.then(() => {
      watch.again = undefined;
      return watch.reading ?? this.read(watch);
    });
    return watch.again;
  }

  private read(watch: Watch): Promise<void> {
    clearTimeout(watch.timer);
    watch.timer = undefined;
    const reading = this.readYahoo(watch)
      .catch((err: unknown) => {
        // readYahoo handles Yahoo's failures itself; this is for a bug, so the watch doesn't stay stuck reading.
        this.deps.log.warn({ err }, 'reading the matchup failed');
        return this.cadence.yahooQuietMs;
      })
      .then((delay) => {
        watch.reading = undefined;
        watch.readAt = this.now();
        this.schedule(watch, delay);
      });
    watch.reading = reading;
    return reading;
  }

  private schedule(watch: Watch, delay = this.interval(watch)): void {
    clearTimeout(watch.timer);
    watch.timer = undefined;
    watch.dueAt = undefined;
    if (this.closed || !this.readerFor(watch)) return;
    watch.dueAt = Date.now() + delay;
    watch.timer = setTimeout(() => void this.read(watch), delay);
    watch.timer.unref?.();
  }

  /** A game involving the matchup started: read at the live pace from now, not when the quiet pace says. */
  private hurry(watch: Watch): void {
    if (!watch.timer || watch.dueAt === undefined) return;
    const live = this.cadence.yahooLiveMs;
    if (this.interval(watch) === live && watch.dueAt - Date.now() > live) this.schedule(watch, live);
  }

  private interval(watch: Watch): number {
    const playing = [...(watch.matchup?.me.roster ?? []), ...(watch.matchup?.opp.roster ?? [])].some(
      (p) => p.slot !== 'BN' && p.slot !== 'IR' && (p.state === 'live' || p.state === 'redzone'),
    );
    return playing ? this.cadence.yahooLiveMs : this.cadence.yahooQuietMs;
  }

  /** One read of the matchup. Resolves with how long to wait before the next, when it isn't the usual pace. */
  private async readYahoo(watch: Watch): Promise<number | undefined> {
    const yahoo = this.deps.yahoo;
    const deviceId = this.readerFor(watch);
    if (!yahoo || !deviceId) return undefined;
    const { leagueId, teamId } = watch.following;
    try {
      // The scoreboard doesn't need the league, so on a first read both are asked at once: a
      // TV that's waiting on its first matchup waits for the slower of the two, not both.
      const leagueRead = watch.league ? undefined : yahoo.league(deviceId, leagueId);
      const boardRead = yahoo.scoreboard(deviceId, leagueId, teamId);
      if (leagueRead) {
        // When the league read fails, its failure is the one to report.
        boardRead.catch(() => undefined);
        watch.league = await leagueRead;
      }
      if (!watch.league) throw new YahooApiError("This device's Yahoo account has no team in that league this season.", 'not_found');
      const board = await boardRead;
      const before = watch.yahoo;
      let next: YahooMatchup | null = null;
      if (board) {
        const moved =
          !before ||
          before.week !== board.week ||
          before.opp.teamId !== board.opp.teamId ||
          before.me.points !== board.me.points ||
          before.opp.points !== board.opp.points ||
          this.now() - watch.rostersAt >= this.cadence.rostersMs;
        if (moved) {
          // The week's projections start downloading while the rosters are read.
          this.warmProjections(watch.league, board.week);
          next = await yahoo.rosters(deviceId, board);
          watch.rostersAt = this.now();
          watch.projections = await this.projectionsFor(watch.league, next);
        } else {
          next = { ...board, me: { ...board.me, roster: before.me.roster }, opp: { ...board.opp, roster: before.opp.roster } };
        }
      }
      watch.yahoo = next;
      if (watch.problem) {
        // The TV clears its message on the next `matchup`, so send one even if nothing changed.
        watch.problem = undefined;
        watch.sent = undefined;
      }
      this.afterRead(watch, before);
      return undefined;
    } catch (err) {
      return this.failed(watch, deviceId, err);
    }
  }

  /** Asks the projection source to fetch a week ahead of the players, when it can. Best effort. */
  private warmProjections(league: LeagueInfo, week: number): void {
    this.deps.projections?.warmWeek?.(league.season, week).catch(() => undefined);
  }

  private async projectionsFor(league: LeagueInfo, matchup: YahooMatchup): Promise<ReadonlyMap<string, number>> {
    const allPlayers = [...matchup.me.roster, ...matchup.opp.roster];
    const native = new Map<string, number>();
    const missing: typeof allPlayers = [];
    for (const p of allPlayers) {
      if (typeof p.projected === 'number' && Number.isFinite(p.projected)) native.set(p.id, p.projected);
      else missing.push(p);
    }
    if (missing.length === 0) return native;

    const source = this.deps.projections ?? NO_PLAYER_PROJECTIONS;
    try {
      const fallback = await source.projections({
        season: league.season,
        week: matchup.week,
        receptionPoints: league.settings.receptionPoints,
        ...(league.settings.scoringRules ? { scoringRules: league.settings.scoringRules } : {}),
        players: missing.map(({ id, name, pos, nflTeam }) => ({ id, name, pos, nflTeam })),
      });
      if (native.size === 0) return fallback;
      const merged = new Map(fallback);
      for (const [id, pts] of native) merged.set(id, pts);
      return merged;
    } catch (err) {
      this.deps.log.warn({ err: String(err) }, 'the projection source gave no projections');
      return native;
    }
  }

  /** After Yahoo answered: the new matchup, and a point on the win-chance line when the score moved. */
  private afterRead(watch: Watch, before: YahooMatchup | null | undefined): void {
    const next = watch.yahoo;
    if (!next || !watch.league) {
      watch.history = [];
      this.publish(watch, null);
      return;
    }
    const built = this.build(watch);
    const at = new Date(this.now()).toISOString();
    if (!before || before.week !== next.week || before.opp.teamId !== next.opp.teamId) {
      watch.history = [{ at, value: built.winChance, reason: firstReason(next.status) }];
    } else {
      const reason = scoringReason(before, next);
      if (reason) watch.history = addWinPoint(watch.history, { at, value: built.winChance, reason });
      if (before.status !== 'final' && next.status === 'final') watch.history = addWinPoint(watch.history, { at, value: built.winChance, reason: 'Final' });
    }
    this.publish(watch, { ...built, winHistory: watch.history });
  }

  /** The matchup again with the latest games, between reads of Yahoo. Sent when it changed, unless a snapshot will carry it. */
  private rebuild(watch: Watch, sendIt = true): void {
    if (!watch.yahoo || !watch.league) return;
    if (sendIt) this.publish(watch, this.build(watch));
    else watch.matchup = this.build(watch);
  }

  private build(watch: Watch): Matchup {
    return buildMatchup({
      yahoo: watch.yahoo!,
      league: watch.league!,
      games: this.games,
      projections: watch.projections,
      winHistory: watch.history,
      ...(this.deps.playerId ? { playerId: this.deps.playerId } : {}),
      ...(this.deps.injury ? { injury: this.deps.injury } : {}),
    });
  }

  private publish(watch: Watch, matchup: Matchup | null): void {
    const before = watch.matchup;
    watch.matchup = matchup;
    const teamKey = watch.following.teamId;
    const message = matchupMessage(matchup, teamKey);
    if (message === watch.sent) return;
    watch.sent = message;
    const followers = this.followers(watch).filter((conn) => this.gets(conn, watch));
    for (const conn of followers) send(conn, message);
    let lastScoringPlay: Play | undefined;
    const delaySec = this.tvDelaySec(watch.following.leagueId);
    if (this.deps.chat && before && matchup && before.week === matchup.week && before.me.teamId === matchup.me.teamId) {
      for (const play of detectPlays(before, matchup, new Date(this.now()).toISOString(), teamKey)) {
        if (play.kind === 'score') lastScoringPlay = play;
        const encoded = playMessage(play);
        for (const conn of followers) send(conn, encoded);
        this.deps.onPlay?.(play, delaySec);
      }
    }
    if (matchup && this.deps.onMatchup) {
      // The iPhone's Live Activity shows the active team only.
      const deviceIds = [...watch.devices].filter((id) => !watch.signedOut.has(id) && this.deps.following(id)?.teamId === teamKey);
      if (deviceIds.length > 0) this.deps.onMatchup(deviceIds, matchup, lastScoringPlay, delaySec);
    }
  }

  /** Reported Spoiler Shield delay (seconds) for connected TVs in [leagueId], or 0 if none reported. */
  tvDelaySec(leagueId: string): number {
    let maxDelay = 0;
    for (const conn of this.connections) {
      if (conn.presence?.device !== 'tv' || conn.presence.delaySec === undefined) continue;
      if (!this.followedOf(conn.deviceId).some((t) => t.leagueId === leagueId)) continue;
      if (conn.presence.delaySec > maxDelay) maxDelay = conn.presence.delaySec;
    }
    return maxDelay;
  }

  /** Yahoo gave no data: tell the followers, once per problem, and say when to try again. */
  private failed(watch: Watch, deviceId: string, err: unknown): number | undefined {
    if (watch.following.leagueId.startsWith('sleeper:')) return this.sleeperFailed(watch, err);
    if (watch.following.leagueId.startsWith('espn:')) return this.espnFailed(watch, err);
    if (!(err instanceof YahooApiError)) {
      this.deps.log.warn({ err }, 'reading the matchup failed');
      this.report(watch, { code: 'yahoo_error', message: "The bridge couldn't read this matchup from Yahoo." });
      return this.cadence.yahooQuietMs;
    }
    this.deps.log.warn({ reason: err.reason, status: err.status }, 'Yahoo gave no data');
    switch (err.reason) {
      case 'reauth':
        watch.signedOut.add(deviceId);
        for (const conn of this.connections) if (conn.deviceId === deviceId && conn.ready) send(conn, errorMessage(SIGNED_OUT.code, SIGNED_OUT.message));
        // Another device following the same team can read straight away.
        return 0;
      case 'rate_limited':
        this.report(watch, { code: 'yahoo_unavailable', message: 'Yahoo asked the bridge to slow down. The matchup will catch up in a minute.' });
        return RATE_LIMITED_MS;
      case 'unavailable':
        this.report(watch, { code: 'yahoo_unavailable', message: "Yahoo can't be reached right now. The matchup will catch up when it can." });
        return UNAVAILABLE_MS;
      default:
        this.report(watch, { code: 'yahoo_error', message: err.message });
        return this.cadence.yahooQuietMs;
    }
  }

  /**
   * Sleeper gave no data. Its API is public, so there's no signing out: a refusal or an
   * unreachable Sleeper is retried soon, like Yahoo being out, and the message names Sleeper.
   * Before, every Sleeper failure said Yahoo couldn't be read and waited five minutes.
   */
  private sleeperFailed(watch: Watch, err: unknown): number {
    const status = err instanceof SleeperApiError ? err.status : undefined;
    this.deps.log.warn({ status, err: err instanceof SleeperApiError ? err.message : String(err) }, 'Sleeper gave no data');
    if (status === 429) {
      this.report(watch, { code: 'sleeper_unavailable', message: 'Sleeper asked the bridge to slow down. The matchup will catch up in a minute.' });
      return RATE_LIMITED_MS;
    }
    // An HTTP error from Sleeper, or no answer at all (fetch throws a TypeError when the network fails).
    if (err instanceof SleeperApiError || err instanceof TypeError) {
      this.report(watch, { code: 'sleeper_unavailable', message: "Sleeper can't be reached right now. The matchup will catch up when it can." });
      return UNAVAILABLE_MS;
    }
    this.report(watch, { code: 'sleeper_error', message: "The bridge couldn't read this matchup from Sleeper." });
    return this.cadence.yahooQuietMs;
  }

  /**
   * ESPN gave no data. An ESPN that's out is retried soon. A private league read without
   * cookies, or with cookies ESPN turned down, is retried at the quiet pace: new cookies
   * (PUT /device/espn/cookies) wake the device's teams straight away.
   */
  private espnFailed(watch: Watch, err: unknown): number {
    const reason = err instanceof EspnApiError ? err.reason : err instanceof TypeError ? 'unavailable' : 'unexpected';
    const status = err instanceof EspnApiError ? err.status : undefined;
    this.deps.log.warn({ reason, status }, 'ESPN gave no data');
    switch (reason) {
      case 'unavailable':
        if (status === 429) {
          this.report(watch, { code: 'espn_unavailable', message: 'ESPN asked the bridge to slow down. The matchup will catch up in a minute.' });
          return RATE_LIMITED_MS;
        }
        this.report(watch, { code: 'espn_unavailable', message: "ESPN can't be reached right now. The matchup will catch up when it can." });
        return UNAVAILABLE_MS;
      case 'private':
        this.report(watch, { code: 'espn_private', message: "This ESPN league is private. Add your ESPN sign-in cookies to read it: on the pairing page, or in the bridge's .env." });
        return this.cadence.yahooQuietMs;
      case 'denied':
        this.report(watch, { code: 'espn_denied', message: 'ESPN turned down the ESPN cookies for this league. They may have expired: copy them from espn.com again.' });
        return this.cadence.yahooQuietMs;
      case 'not_found':
        this.report(watch, { code: 'espn_error', message: 'ESPN has no such league this season.' });
        return this.cadence.yahooQuietMs;
      default:
        this.report(watch, { code: 'espn_error', message: "The bridge couldn't read this matchup from ESPN." });
        return this.cadence.yahooQuietMs;
    }
  }

  private report(watch: Watch, problem: Problem): void {
    const same = watch.problem?.code === problem.code && watch.problem.message === problem.message;
    watch.problem = problem;
    if (same) return;
    for (const conn of this.followers(watch)) {
      if (!this.gets(conn, watch)) continue;
      send(conn, conn.teams ? teamError(problem, watch.following.teamId) : errorMessage(problem.code, problem.message));
    }
  }

  /** Connections of the watch's devices, leaving out any Yahoo signed out. */
  private followers(watch: Watch): Connection[] {
    return [...this.connections].filter((c) => watch.devices.has(c.deviceId) && !watch.signedOut.has(c.deviceId));
  }

  /** Polls the feed now if its games are older than its pace. Resolves when they're current. */
  private wakeFeed(): Promise<void> {
    if (!this.deps.feed) return Promise.resolve();
    if (this.feedReading) return this.feedReading;
    if (this.gamesAt !== undefined && this.now() - this.gamesAt < this.feedInterval()) {
      if (!this.feedTimer) this.scheduleFeed();
      return Promise.resolve();
    }
    return this.pollFeed();
  }

  private pollFeed(): Promise<void> {
    clearTimeout(this.feedTimer);
    this.feedTimer = undefined;
    const reading = (async () => {
      try {
        const games = this.withMissingGames(await this.deps.feed!.games());
        this.gamesAt = this.now();
        this.feedFailures = 0;
        this.feedFailingSince = undefined;
        this.setGames(games);
        this.announceFeed(null);
      } catch (err) {
        if (this.feedFailures === 0) this.deps.log.warn({ err: String(err) }, 'the game feed gave no games');
        this.feedFailures++;
        this.feedFailingSince ??= this.now();
        if (this.busy() && this.now() - this.feedFailingSince >= FEED_STALE_MS) {
          this.announceFeed(new Date(this.feedFailingSince).toISOString());
        }
      }
    })().then(() => {
      this.feedReading = undefined;
      this.scheduleFeed();
    });
    this.feedReading = reading;
    return reading;
  }

  /**
   * The feed's answer, made safe to show. ESPN sometimes leaves a game out, as when one
   * event doesn't parse, or answers with no games at all for a poll. Taken as it came,
   * that would look like a new week, start every device over and leave the missing
   * games' players looking idle. So a game missing from an answer for the same week
   * keeps its last known state, and an empty answer while games are still to finish
   * counts as a failed poll.
   */
  private withMissingGames(answer: readonly Game[]): Game[] {
    if (answer.length === 0) {
      if (this.games.some((g) => g.status !== 'final')) throw new Error('the game feed answered with no games while games are still to finish');
      return [];
    }
    const week = this.games[0]?.week;
    if (week === undefined || answer.some((g) => g.week !== week)) return [...answer];
    const byId = new Map(answer.map((g) => [g.id, g]));
    const missing = this.games.filter((g) => !byId.has(g.id));
    if (missing.length === 0) return [...answer];
    this.deps.log.warn({ missing: missing.map((g) => g.id) }, 'the game feed left out games it listed before; keeping their last state');
    const known = new Set(this.games.map((g) => g.id));
    return [...this.games.map((g) => byId.get(g.id) ?? g), ...answer.filter((g) => !known.has(g.id))];
  }

  /** Tells every device when the games went stale, or that they're current again (null). Only when that changed. */
  private announceFeed(staleSince: string | null): void {
    if (staleSince === this.feedStaleSince) return;
    if (staleSince === null) this.deps.log.warn({}, 'the game feed is answering again');
    this.feedStaleSince = staleSince;
    this.deps.sports?.stale('nfl', staleSince);
    const message = feedMessage(staleSince);
    for (const conn of this.connections) if (conn.ready) send(conn, message);
  }

  private scheduleFeed(): void {
    clearTimeout(this.feedTimer);
    this.feedTimer = undefined;
    if (this.closed || !this.deps.feed || this.connections.size === 0) return;
    this.feedTimer = setTimeout(() => void this.pollFeed(), this.feedDelay());
    this.feedTimer.unref?.();
  }

  /** The wait before the next poll: the pace, doubling with each failure in a row. */
  private feedDelay(): number {
    const pace = this.feedInterval();
    if (this.feedFailures === 0) return pace;
    return Math.min(pace * 2 ** this.feedFailures, Math.max(pace, FEED_BACKOFF_MAX_MS));
  }

  private feedInterval(): number {
    return this.busy() ? this.cadence.feedLiveMs : this.cadence.feedQuietMs;
  }

  /** A game is on, or one kicks off soon. */
  private busy(): boolean {
    const now = this.now();
    return this.games.some(
      (g) => g.status === 'live' || g.status === 'half' || (g.status === 'pre' && Date.parse(g.kickoff) - now < KICKOFF_LEAD_MS),
    );
  }
}

/** A watch's key: one per followed team, whichever devices follow it. */
function watchKey(following: Following): string {
  return `${following.leagueId}|${following.teamId}`;
}

/** A problem with one followed team's matchup, for a client that reads `teamKey`. */
function teamError(problem: Problem, teamKey: string): string {
  return JSON.stringify({ t: 'error', v: 1, code: problem.code, message: problem.message, teamKey });
}

function send(conn: Connection, message: string): void {
  if (conn.peer.readyState === OPEN) conn.peer.send(message);
}

function reply(peer: Peer, message: string): void {
  if (peer.readyState === OPEN) peer.send(message);
}

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null && !Array.isArray(value);

const REMOTE_ACTIONS = new Set<RemoteAction>([
  'tune_game',
  'tune_redzone',
  'toggle_panel',
  'toggle_chat',
  'toggle_guide',
  'toggle_multiview',
  'toggle_layout',
  'toggle_island',
  'adjust_delay',
  'set_delay',
]);

/** An id a device sent: a string, not empty, and not long enough to be anything else. */
const isId = (value: unknown): value is string => typeof value === 'string' && value.length > 0 && value.length <= 256;

/** Emits `play` events for starters entering the red zone or gaining >= 1.0 fantasy point. */
function detectPlays(before: Matchup, after: Matchup, wallTime: string, teamKey: string): Play[] {
  const plays: Play[] = [];
  for (const [side, prevTeam, nextTeam] of [
    ['me', before.me, after.me],
    ['opp', before.opp, after.opp],
  ] as const) {
    const prevById = new Map(prevTeam.roster.map((p) => [p.id, p]));
    for (const p of nextTeam.roster) {
      if (p.slot === 'BN' || p.slot === 'IR') continue;
      const prev = prevById.get(p.id);
      if (!prev) continue;
      if (prev.state !== 'redzone' && p.state === 'redzone' && p.gameId) {
        plays.push({
          id: randomUUID(),
          gameId: p.gameId,
          wallTime,
          kind: 'redzone',
          playerId: p.id,
          side,
          teamKey,
          text: `${p.name} is in the red zone`,
        });
      }
      const delta = Math.round((p.points - prev.points) * 10) / 10;
      if (delta >= 1.0 && p.gameId) {
        plays.push({
          id: randomUUID(),
          gameId: p.gameId,
          wallTime,
          kind: 'score',
          playerId: p.id,
          side,
          teamKey,
          text: `${p.name} +${delta.toFixed(1)}`,
          fantasyPoints: delta,
        });
      }
    }
  }
  return plays;
}

/** Waits for `work`, but no longer than `ms`, and never fails: the snapshot goes out regardless. */
async function within(work: Promise<unknown>, ms: number): Promise<void> {
  let timer: NodeJS.Timeout | undefined;
  const timeout = new Promise<void>((resolve) => {
    timer = setTimeout(resolve, ms);
    timer.unref?.();
  });
  try {
    await Promise.race([work.catch(() => undefined), timeout]);
  } finally {
    clearTimeout(timer);
  }
}

/** Whether a Sports tab client gets this league: the NFL always, the rest when it picked them or picked none. */
function wantsLeague(conn: { sportsLeagues?: Set<SportsLeagueId> }, state: SportsLeagueState): boolean {
  return state.league === 'nfl' || !conn.sportsLeagues || conn.sportsLeagues.has(state.league);
}
