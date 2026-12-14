import { setTimeout as delay } from 'node:timers/promises';
import { ESPN_SCOREBOARD_SOURCE, normalizeEspnScoreboard } from '../feed/espn.js';
import type { Game, GameFeed } from '../feed/types.js';
import type { JsonObject } from '../yahoo/json.js';
import { isAnswer, type Recording } from './recording.js';
import { readYahooAnswers, YAHOO_SOURCE, type RecordedAnswers } from './yahoo-answers.js';

export type ReplayOptions = {
  /** 1 plays in real time; 5 plays a 3-hour game in 36 minutes. */
  speed: number;
  /** Start here (ms since 1970). Earlier entries only set the starting state. */
  from?: number;
  /** Jump over stretches where no game is on, such as the hours before kickoff. */
  skipQuiet?: boolean;
  signal?: AbortSignal;
  now?: () => number;
  sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
};

export type ReplaySummary = {
  /** Entries applied, including those before `from`. */
  entries: number;
  /** Recorded time the replay ended at. */
  endedAt: number | undefined;
  stopped: boolean;
};

/** A quiet stretch longer than this gets skipped... */
const QUIET_GAP_MS = 60_000;
/** ...to just before its next entry. */
const QUIET_LEAD_MS = 5_000;

/**
 * Plays a recording back on a virtual clock (HANDOFF 4.1, replay mode), and serves the
 * recorded games through the same GameFeed interface as the live ESPN adapter, and
 * Yahoo's recorded answers, when it has them, for RecordedYahooApi. The rest of the
 * bridge reads `now()` instead of the wall clock while replaying.
 */
export class Replay implements GameFeed, RecordedAnswers {
  readonly #recording: Recording;
  readonly #speed: number;
  readonly #from: number | undefined;
  readonly #skipQuiet: boolean;
  readonly #signal: AbortSignal | undefined;
  readonly #wallNow: () => number;
  readonly #sleep: (ms: number, signal?: AbortSignal) => Promise<void>;
  #games: Game[] = [];
  readonly #yahoo = new Map<string, JsonObject>();
  #clock: { recorded: number; wall: number } | undefined;

  constructor(recording: Recording, options: ReplayOptions) {
    if (!(options.speed > 0)) throw new RangeError('speed must be above 0');
    this.#recording = recording;
    this.#speed = options.speed;
    this.#from = options.from;
    this.#skipQuiet = options.skipQuiet ?? true;
    this.#signal = options.signal;
    this.#wallNow = options.now ?? Date.now;
    this.#sleep = options.sleep ?? ((ms, signal) => delay(ms, undefined, { signal }));
  }

  /** The recorded moment the replay has reached, in ms since 1970. */
  now(): number {
    const c = this.#clock;
    if (!c) return this.#from ?? Date.parse(this.#recording.header.started);
    return c.recorded + (this.#wallNow() - c.wall) * this.#speed;
  }

  async games(): Promise<Game[]> {
    return this.#games;
  }

  /** Whether the recording holds Yahoo's answers, so the replay can stand in for Yahoo too. */
  get hasYahoo(): boolean {
    return this.#recording.header.sources.some((source) => source.id === YAHOO_SOURCE);
  }

  /** The fantasy matchups the recording read from Yahoo. */
  get matchups(): readonly { leagueId: string; teamId: string }[] {
    return this.#recording.header.matchups ?? [];
  }

  /** Yahoo's latest recorded answer for a path, as of the point the replay has reached. */
  yahooAnswer(path: string): JsonObject | undefined {
    return this.#yahoo.get(path);
  }

  /**
   * Plays to the end, or until the signal fires. Calls onGames after each scoreboard is
   * applied, and onYahoo after each poll's worth of Yahoo answers.
   */
  async run(onGames?: (games: Game[], at: number, previous: Game[]) => void, onYahoo?: (at: number) => void): Promise<ReplaySummary> {
    let entries = 0;
    let endedAt: number | undefined;
    for await (const entry of this.#recording.entries) {
      if (this.#signal?.aborted) return { entries, endedAt, stopped: true };
      const at = Date.parse(entry.t);
      if (!this.#clock) this.#clock = { recorded: Math.max(at, this.#from ?? at), wall: this.#wallNow() };

      const live = at >= (this.#from ?? -Infinity);
      if (live) {
        if (this.#skipQuiet && !this.#anyGameOn() && at - this.now() > QUIET_GAP_MS) this.#jumpTo(at - QUIET_LEAD_MS);
        const waitMs = (at - this.now()) / this.#speed;
        if (waitMs > 0) {
          try {
            await this.#sleep(waitMs, this.#signal);
          } catch {
            return { entries, endedAt, stopped: true };
          }
        }
      }

      entries++;
      endedAt = at;
      if (entry.source === YAHOO_SOURCE && isAnswer(entry)) {
        const answers = readYahooAnswers(entry.body);
        if (!answers?.length) continue;
        for (const [path, answer] of answers) this.#yahoo.set(path, answer);
        if (live) onYahoo?.(at);
        continue;
      }
      if (entry.source !== ESPN_SCOREBOARD_SOURCE || !isAnswer(entry)) continue;
      let games: Game[];
      try {
        games = normalizeEspnScoreboard(entry.body).games;
      } catch {
        continue;
      }
      const previous = this.#games;
      this.#games = games;
      if (live) onGames?.(games, at, previous);
    }
    return { entries, endedAt, stopped: false };
  }

  #anyGameOn(): boolean {
    return this.#games.some((g) => g.status === 'live' || g.status === 'half');
  }

  #jumpTo(recorded: number): void {
    if (recorded > this.now()) this.#clock = { recorded, wall: this.#wallNow() };
  }
}
