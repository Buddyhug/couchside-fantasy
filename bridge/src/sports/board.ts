import type { ChannelMatch } from '../match/channels.js';
import { SPORTS_LEAGUES, type SportsLeagueId } from './leagues.js';
import type { SportsFeed, SportsGame } from './types.js';

/** One league on the Sports tab as the bridge has it now: the `sports` message's body (docs/bridge-api.md). */
export type SportsLeagueState = {
  league: SportsLeagueId;
  label: string;
  games: SportsGame[];
  /** When its games were last read or pushed. Null before the first. */
  updatedAt: string | null;
  /** Set once its scoreboard has failed for a while with games on, so scores may be behind. */
  staleSince: string | null;
  /**
   * Each game's channels on the bridge's sources, best first, `gameId` being the game's id
   * (match/sports.ts). Empty for the NFL, whose channels are in `matches`, and when the
   * bridge has no guides.
   */
  matches: ChannelMatch[];
};

export type SportsCadence = {
  /** A league with a game on, or one starting within 15 minutes, is read this often. */
  liveMs: number;
  /** Otherwise, for start times that move and the next day's games. */
  quietMs: number;
  /** While a league fails, each wait doubles from its pace, up to this or the pace. */
  backoffMaxMs: number;
  /** A league failing this long with games on goes stale. */
  staleMs: number;
};

export const SPORTS_CADENCE: Readonly<SportsCadence> = {
  liveMs: 30_000,
  quietMs: 10 * 60_000,
  backoffMaxMs: 5 * 60_000,
  staleMs: 90_000,
};

const START_LEAD_MS = 15 * 60_000;
/** GET /sports waits this long for leagues it reads on demand. */
const ON_DEMAND_WAIT_MS = 6_000;

type League = {
  id: SportsLeagueId;
  /** Read from the feed; otherwise pushed (the NFL, from the game feed; every league in a replay). */
  polled: boolean;
  games: SportsGame[];
  updatedAt: number | undefined;
  staleSince: number | undefined;
  failures: number;
  failingSince: number | undefined;
  timer: NodeJS.Timeout | undefined;
  reading: Promise<void> | undefined;
  /** The last message sent for it, to send only when something changed. */
  sent: string | undefined;
  matches: ChannelMatch[];
  /** What the matches were worked out from (which games, when, where on TV): scores don't move a match. */
  matchedFrom: string | undefined;
};

export type SportsBoardDeps = {
  /** Leagues read from `feed`. Leave `feed` out and every league is pushed, as in a replay. */
  leagues: readonly SportsLeagueId[];
  feed?: SportsFeed;
  now?: () => number;
  cadence?: Partial<SportsCadence>;
  log?: { warn(details: object, message: string): void };
  /** Works out a league's channels from the bridge's guides (match/sports.ts). None: no matches. */
  matcher?: (league: SportsLeagueId, games: readonly SportsGame[]) => ChannelMatch[];
};

/**
 * Every league's games for the Sports tab (docs/bridge-api.md, `sports`). Each polled league
 * is read only while a TV shows interest (`setDemand`), at its own pace: every 30 seconds
 * while it has a game on or about to start, every 10 minutes otherwise, backing off while
 * ESPN fails. The NFL isn't polled here: the live hub pushes the game feed's games, so
 * there's one NFL poll and replays work.
 */
export class SportsBoard {
  readonly #leagues = new Map<SportsLeagueId, League>();
  readonly #feed: SportsFeed | undefined;
  readonly #now: () => number;
  readonly #cadence: SportsCadence;
  readonly #log: SportsBoardDeps['log'];
  readonly #matcher: SportsBoardDeps['matcher'];
  readonly #listeners = new Set<(state: SportsLeagueState) => void>();
  #demand = 0;
  #closed = false;

  constructor(deps: SportsBoardDeps) {
    this.#feed = deps.feed;
    this.#now = deps.now ?? Date.now;
    this.#cadence = { ...SPORTS_CADENCE, ...deps.cadence };
    this.#log = deps.log;
    this.#matcher = deps.matcher;
    this.#add('nfl', false);
    for (const id of deps.leagues) if (id !== 'nfl') this.#add(id, Boolean(this.#feed));
  }

  /** The leagues this bridge serves, the NFL first. */
  get leagues(): SportsLeagueId[] {
    return [...this.#leagues.keys()];
  }

  /**
   * Adds leagues a TV picked (docs/bridge-api.md, `sports.leagues`) to the ones this bridge
   * reads, on top of SPORTS_LEAGUES. They stay for as long as the bridge runs, read like the
   * others only while a TV shows the Sports tab. Returns the ones it added.
   */
  want(ids: readonly SportsLeagueId[]): SportsLeagueId[] {
    const added: SportsLeagueId[] = [];
    for (const id of ids) {
      if (id === 'nfl' || this.#leagues.has(id)) continue;
      const league = this.#add(id, Boolean(this.#feed));
      added.push(id);
      if (this.#demand > 0 && league.polled) this.#wake(league);
    }
    return added;
  }

  /** Called with a league's state whenever it changes. Returns the way to stop. */
  onChange(listener: (state: SportsLeagueState) => void): () => void {
    this.#listeners.add(listener);
    return () => this.#listeners.delete(listener);
  }

  /** How many TVs want the Sports tab's games. Polling runs while it's above zero. */
  setDemand(count: number): void {
    const was = this.#demand;
    this.#demand = Math.max(0, count);
    if (this.#demand > 0 && was === 0) for (const league of this.#polled()) this.#wake(league);
    if (this.#demand === 0) for (const league of this.#leagues.values()) this.#stop(league);
  }

  /** Games for a pushed league: the NFL from the game feed, or any league from a replay. */
  push(id: SportsLeagueId, games: readonly SportsGame[], staleSince?: string | null): void {
    const league = this.#leagues.get(id) ?? this.#add(id, false);
    if (league.polled) return;
    league.games = [...games];
    league.updatedAt = this.#now();
    if (staleSince !== undefined) league.staleSince = staleSince ? Date.parse(staleSince) : undefined;
    this.#match(league);
    this.#changed(league);
  }

  /** Marks a pushed league's games stale since then, or current again (null), as the NFL's game feed says. */
  stale(id: SportsLeagueId, staleSince: string | null): void {
    const league = this.#leagues.get(id);
    if (!league || league.polled) return;
    league.staleSince = staleSince ? Date.parse(staleSince) : undefined;
    this.#changed(league);
  }

  /** The guides changed: works out every league's channels again, and sends the leagues whose matches moved. */
  rematch(): void {
    if (!this.#matcher) return;
    for (const league of this.#leagues.values()) {
      if (league.id === 'nfl' || league.updatedAt === undefined) continue;
      this.#match(league, true);
      this.#changed(league);
    }
  }

  /** Every league as it stands. */
  state(): SportsLeagueState[] {
    return [...this.#leagues.values()].map((l) => this.#stateOf(l));
  }

  /**
   * Every league, reading first the polled ones that are older than their pace and not
   * already being polled for a TV, for GET /sports. Waits a few seconds at most.
   */
  async current(): Promise<SportsLeagueState[]> {
    const due = this.#polled().filter((l) => l.reading || l.updatedAt === undefined || this.#now() - l.updatedAt >= this.#pace(l));
    if (due.length > 0) {
      let timer: NodeJS.Timeout | undefined;
      const wait = new Promise<void>((resolve) => {
        timer = setTimeout(resolve, ON_DEMAND_WAIT_MS);
        timer.unref?.();
      });
      await Promise.race([Promise.all(due.map((l) => l.reading ?? this.#poll(l))), wait]);
      clearTimeout(timer);
    }
    return this.state();
  }

  /** Each league's scoreboard, for GET /health: `pushed` for the NFL and replays, `idle` before a first read. */
  status(): Record<string, 'pushed' | 'idle' | 'ok' | 'failing' | 'stale'> {
    const out: Record<string, 'pushed' | 'idle' | 'ok' | 'failing' | 'stale'> = {};
    for (const l of this.#leagues.values()) {
      out[l.id] = !l.polled ? 'pushed' : l.staleSince !== undefined ? 'stale' : l.failures > 0 ? 'failing' : l.updatedAt === undefined ? 'idle' : 'ok';
    }
    return out;
  }

  close(): void {
    this.#closed = true;
    for (const league of this.#leagues.values()) this.#stop(league);
  }

  #add(id: SportsLeagueId, polled: boolean): League {
    const league: League = {
      id,
      polled,
      games: [],
      updatedAt: undefined,
      staleSince: undefined,
      failures: 0,
      failingSince: undefined,
      timer: undefined,
      reading: undefined,
      sent: undefined,
      matches: [],
      matchedFrom: undefined,
    };
    this.#leagues.set(id, league);
    return league;
  }

  #polled(): League[] {
    return [...this.#leagues.values()].filter((l) => l.polled);
  }

  #stateOf(l: League): SportsLeagueState {
    return {
      league: l.id,
      label: SPORTS_LEAGUES[l.id].label,
      games: l.games,
      updatedAt: l.updatedAt === undefined ? null : new Date(l.updatedAt).toISOString(),
      staleSince: l.staleSince === undefined ? null : new Date(l.staleSince).toISOString(),
      matches: l.matches,
    };
  }

  /** Works out a league's channels when its games' teams, times or networks moved, or when told to. */
  #match(l: League, force = false): void {
    if (!this.#matcher || l.id === 'nfl') return;
    const from = JSON.stringify(l.games.map((g) => [g.id, g.start, g.status === 'final' || g.status === 'postponed', g.home.abbr, g.away.abbr, g.broadcasts]));
    if (!force && from === l.matchedFrom) return;
    l.matchedFrom = from;
    try {
      l.matches = this.#matcher(l.id, l.games);
    } catch (err) {
      this.#log?.warn({ league: l.id, err: String(err) }, "a league's games couldn't be matched to channels");
    }
  }

  /** Tells listeners, unless only `updatedAt` moved. */
  #changed(l: League): void {
    const state = this.#stateOf(l);
    const key = JSON.stringify({ games: state.games, staleSince: state.staleSince, matches: state.matches });
    if (key === l.sent) return;
    l.sent = key;
    for (const listener of this.#listeners) listener(state);
  }

  /** Polls now if its games are older than its pace; otherwise makes sure the next poll is set. */
  #wake(l: League): void {
    if (l.reading) return;
    if (l.updatedAt !== undefined && this.#now() - l.updatedAt < this.#pace(l)) {
      if (!l.timer) this.#schedule(l);
      return;
    }
    void this.#poll(l);
  }

  #poll(l: League): Promise<void> {
    clearTimeout(l.timer);
    l.timer = undefined;
    const reading = (async () => {
      try {
        const games = await this.#feed!.games(l.id);
        // An empty answer while games are still to finish is ESPN hiccuping, not the day ending.
        if (games.length === 0 && l.games.some((g) => g.status === 'live' || g.status === 'half')) {
          throw new Error(`ESPN's ${l.id} scoreboard answered with no games while games are on`);
        }
        l.games = games;
        l.updatedAt = this.#now();
        l.failures = 0;
        l.failingSince = undefined;
        l.staleSince = undefined;
      } catch (err) {
        if (l.failures === 0) this.#log?.warn({ league: l.id, err: String(err) }, "a league's scoreboard gave no games");
        l.failures++;
        l.failingSince ??= this.#now();
        if (l.staleSince === undefined && this.#busy(l) && this.#now() - l.failingSince >= this.#cadence.staleMs) l.staleSince = l.failingSince;
      }
      this.#match(l);
      this.#changed(l);
    })().then(() => {
      l.reading = undefined;
      this.#schedule(l);
    });
    l.reading = reading;
    return reading;
  }

  #schedule(l: League): void {
    clearTimeout(l.timer);
    l.timer = undefined;
    if (this.#closed || this.#demand === 0 || !l.polled) return;
    l.timer = setTimeout(() => void this.#poll(l), this.#delay(l));
    l.timer.unref?.();
  }

  #stop(l: League): void {
    clearTimeout(l.timer);
    l.timer = undefined;
  }

  /** The wait before the next poll: the pace, doubling with each failure in a row. */
  #delay(l: League): number {
    const pace = this.#pace(l);
    if (l.failures === 0) return pace;
    return Math.min(pace * 2 ** l.failures, Math.max(pace, this.#cadence.backoffMaxMs));
  }

  #pace(l: League): number {
    return this.#busy(l) ? this.#cadence.liveMs : this.#cadence.quietMs;
  }

  /** A game is on, or one starts soon. */
  #busy(l: League): boolean {
    const now = this.#now();
    return l.games.some((g) => g.status === 'live' || g.status === 'half' || (g.status === 'pre' && Date.parse(g.start) - now < START_LEAD_MS));
  }
}

/**
 * Whether a recording of these leagues can stop (npm run record-sports): games were on,
 * and now none is and nothing starts within two hours. Before any game was on, it waits.
 */
export function sportsDayOver(states: readonly SportsLeagueState[], now: number, sawGamesOn: boolean): boolean {
  if (!sawGamesOn) return false;
  const games = states.flatMap((s) => s.games);
  if (games.some((g) => g.status === 'live' || g.status === 'half')) return false;
  return !games.some((g) => g.status === 'pre' && Date.parse(g.start) - now < 2 * 60 * 60_000 && Date.parse(g.start) > now - 60 * 60_000);
}
