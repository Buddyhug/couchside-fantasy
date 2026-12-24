import { setTimeout as delay } from 'node:timers/promises';
import { automapGuideIds, isGuideChannelNames, type GuideChannelNames } from '../epg/automap.js';
import type { GuideChannel, GuideProgram } from '../epg/types.js';
import { ESPN_SCOREBOARD_SOURCE, normalizeEspnScoreboard } from '../feed/espn.js';
import type { Game, GameFeed } from '../feed/types.js';
import type { SourceGuide } from '../match/channels.js';
import type { GuideBook } from '../match/guides.js';
import { normalizeSportsScoreboard } from '../sports/espn.js';
import { leagueOfSource, type SportsLeagueId } from '../sports/leagues.js';
import type { SportsGame } from '../sports/types.js';
import type { JsonObject } from '../yahoo/json.js';
import { isAnswer, type Recording } from './recording.js';
import { readYahooAnswers, YAHOO_SOURCE, type RecordedAnswers } from './yahoo-answers.js';

export type ReplayOptions = {
  /** 1 plays in real time; 5 plays a 3-hour game in 36 minutes. */
  speed: number;
  /** Start here (ms since 1970). Earlier entries are read through first, and only set the starting state. */
  from?: number;
  /** Jump over stretches where no game is on, such as the hours before kickoff. */
  skipQuiet?: boolean;
  signal?: AbortSignal;
  now?: () => number;
  sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  /**
   * Sees every scoreboard as it's read, in order and before `run`'s onGames, those
   * before `from` included: for what has to follow the whole day, as the demo league does.
   */
  observe?: (games: Game[], at: number) => void;
};

export type ReplaySummary = {
  /** Entries applied, including those before `from`. */
  entries: number;
  /** Recorded time the replay ended at. */
  endedAt: number | undefined;
  stopped: boolean;
};

type OnGames = (games: Game[], at: number, previous: Game[]) => void;
type OnYahoo = (at: number) => void;
type OnGuides = (at: number) => void;
type OnSports = (league: SportsLeagueId, games: SportsGame[], at: number) => void;

/** A recorded guide read's source id: guide-recorder.ts's guideSourceIds. */
const GUIDE_SOURCE = /^guide:([^:]+):(channels|programs)$/;

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null && !Array.isArray(value);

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
export class Replay implements GameFeed, RecordedAnswers, GuideBook {
  readonly #recording: Recording;
  readonly #speed: number;
  readonly #from: number | undefined;
  readonly #skipQuiet: boolean;
  readonly #signal: AbortSignal | undefined;
  readonly #wallNow: () => number;
  readonly #sleep: (ms: number, signal?: AbortSignal) => Promise<void>;
  readonly #observe: ((games: Game[], at: number) => void) | undefined;
  #games: Game[] = [];
  /** Each recorded league's games besides the NFL (npm run record-sports). */
  readonly #sports = new Map<SportsLeagueId, SportsGame[]>();
  readonly #yahoo = new Map<string, JsonObject>();
  readonly #channels = new Map<string, GuideChannel[]>();
  readonly #programs = new Map<string, GuideProgram[]>();
  /** Each source's guide channels with their names, from its latest recorded guide read. */
  readonly #guideChannels = new Map<string, GuideChannelNames[]>();
  /** What guides() gives until the next recorded guide read, so channels are tied to the guide and made ready for matching once. */
  #guides: SourceGuide[] | undefined;
  #clock: { recorded: number; wall: number } | undefined;
  /**
   * Settles once playback starts: at the first entry, or with `from` once the entries
   * before it are read and their state handed over. Also when the replay ends, is stopped
   * or fails before getting there.
   */
  readonly started: Promise<void>;
  readonly #markStarted: () => void;

  constructor(recording: Recording, options: ReplayOptions) {
    if (!(options.speed > 0)) throw new RangeError('speed must be above 0');
    this.#recording = recording;
    this.#speed = options.speed;
    this.#from = options.from;
    this.#skipQuiet = options.skipQuiet ?? true;
    this.#signal = options.signal;
    this.#wallNow = options.now ?? Date.now;
    this.#sleep = options.sleep ?? ((ms, signal) => delay(ms, undefined, { signal }));
    this.#observe = options.observe;
    let markStarted!: () => void;
    this.started = new Promise<void>((resolve) => {
      markStarted = resolve;
    });
    this.#markStarted = markStarted;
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

  /** The leagues besides the NFL whose scoreboards the recording holds. */
  get sportsLeagues(): SportsLeagueId[] {
    return this.#recording.header.sources.flatMap((s) => {
      const league = leagueOfSource(s.id);
      return league ? [league] : [];
    });
  }

  /** Whether the recording holds its sources' guides (npm run record with sources in .env), so games can be matched to channels. */
  get hasGuides(): boolean {
    return this.#guideIds().length > 0;
  }

  /**
   * Each recorded source's channel list and programs as of the point the replay has
   * reached: the latest read of each, in the header's order, which is their priority.
   */
  guides(): readonly SourceGuide[] {
    this.#guides ??= this.#guideIds().flatMap((id, i) => {
      const channels = this.#channels.get(id);
      // As the live bridge does: channels without a usable guide id get one from the guide's channel names.
      return channels ? [{ sourceId: id, priority: i + 1, channels: automapGuideIds(channels, this.#guideChannels.get(id) ?? []).channels, programs: this.#programs.get(id) ?? [] }] : [];
    });
    return this.#guides;
  }

  #guideIds(): string[] {
    return this.#recording.header.sources.flatMap((s) => {
      const guide = GUIDE_SOURCE.exec(s.id);
      return guide?.[1] && guide[2] === 'channels' ? [guide[1]] : [];
    });
  }

  /** Takes in a recorded guide read. Returns whether it was one. */
  #guideEntry(source: string, body: unknown): boolean {
    const guide = GUIDE_SOURCE.exec(source);
    if (!guide) return false;
    this.#guides = undefined;
    const [, id = '', kind] = guide;
    if (!isObject(body)) return true;
    if (kind === 'channels' && Array.isArray(body.channels)) this.#channels.set(id, body.channels as GuideChannel[]);
    if (kind === 'programs' && Array.isArray(body.programs)) this.#programs.set(id, body.programs as GuideProgram[]);
    if (kind === 'programs' && Array.isArray(body.channels)) this.#guideChannels.set(id, (body.channels as unknown[]).filter(isGuideChannelNames));
    return true;
  }

  /**
   * Plays to the end, or until the signal fires. Calls onGames after each scoreboard is
   * applied, and onYahoo after each poll's worth of Yahoo answers, and onGuides after each
   * recorded guide read, and onSports after each recorded scoreboard of another league. Playback starts at the
   * first entry, or with `from` once the entries before it are read: the state those set
   * up is handed over then, through the same callbacks, and the clock starts.
   */
  async run(onGames?: OnGames, onYahoo?: OnYahoo, onGuides?: OnGuides, onSports?: OnSports): Promise<ReplaySummary> {
    let entries = 0;
    let endedAt: number | undefined;
    try {
      for await (const entry of this.#recording.entries) {
        if (this.#signal?.aborted) return { entries, endedAt, stopped: true };
        const at = Date.parse(entry.t);

        const live = at >= (this.#from ?? -Infinity);
        if (live) {
          // At `from` when entries before it were read through to get here.
          if (!this.#clock) this.#start(entries > 0 ? (this.#from ?? at) : at, onGames, onYahoo, onGuides, onSports);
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
        if (isAnswer(entry) && this.#guideEntry(entry.source, entry.body)) {
          if (live) onGuides?.(at);
          continue;
        }
        const league = leagueOfSource(entry.source);
        if (league) {
          if (!isAnswer(entry)) continue;
          let sports: SportsGame[];
          try {
            sports = normalizeSportsScoreboard(entry.body, league).games;
          } catch {
            continue;
          }
          this.#sports.set(league, sports);
          if (live) onSports?.(league, sports, at);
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
        this.#observe?.(games, at);
        if (live) onGames?.(games, at, previous);
      }
      // `from` is after the last entry: the day as it ended.
      if (!this.#clock) this.#start(this.now(), onGames, onYahoo, onGuides, onSports);
      return { entries, endedAt, stopped: false };
    } finally {
      // Stopped or failed before starting: nobody waits for a start that won't come.
      this.#markStarted();
    }
  }

  /**
   * Starts the clock at `recorded`, so reading up to `from` takes none of the replay's
   * time, and hands over the state the entries read so far set up.
   */
  #start(recorded: number, onGames?: OnGames, onYahoo?: OnYahoo, onGuides?: OnGuides, onSports?: OnSports): void {
    this.#clock = { recorded, wall: this.#wallNow() };
    if (this.#games.length > 0) onGames?.(this.#games, recorded, []);
    for (const [league, games] of this.#sports) onSports?.(league, games, recorded);
    if (this.#yahoo.size > 0) onYahoo?.(recorded);
    if (this.#channels.size > 0) onGuides?.(recorded);
    this.#markStarted();
  }

  #anyGameOn(): boolean {
    const on = (g: { status: string }) => g.status === 'live' || g.status === 'half';
    return this.#games.some(on) || [...this.#sports.values()].some((games) => games.some(on));
  }

  #jumpTo(recorded: number): void {
    if (recorded > this.now()) this.#clock = { recorded, wall: this.#wallNow() };
  }
}
