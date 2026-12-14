import { setTimeout as delay } from 'node:timers/promises';
import type { Db } from '../db/index.js';
import type { Game } from '../feed/types.js';
import { YahooApiError, type YahooReads } from '../yahoo/api.js';
import type { JsonObject } from '../yahoo/json.js';
import type { ScoreboardMatchup } from '../yahoo/matchup.js';
import { settingsPath, YahooLeagues } from '../yahoo/reader.js';
import type { RecordingEntry } from './recording.js';
import { recordable, YAHOO_SOURCE, type YahooAnswers } from './yahoo-answers.js';

const SECOND = 1000;
const MINUTE = 60 * SECOND;

/** A league and team some paired devices follow, with the devices that can read it, most recently set first. */
export type FollowedMatchup = { leagueId: string; teamId: string; deviceIds: string[] };

/** The matchups paired devices follow (PUT /device/settings), among devices Yahoo hasn't signed out. */
export function followedMatchups(db: Db): FollowedMatchup[] {
  const rows = db
    .prepare(
      `SELECT s.device_id AS deviceId, s.league_id AS leagueId, s.team_id AS teamId
         FROM device_settings s JOIN yahoo_tokens t ON t.device_id = s.device_id
        WHERE t.needs_reauth = 0
        ORDER BY s.updated_at DESC, s.device_id`,
    )
    .all() as { deviceId: string; leagueId: string; teamId: string }[];
  const byTeam = new Map<string, FollowedMatchup>();
  for (const { deviceId, leagueId, teamId } of rows) {
    const key = `${leagueId}|${teamId}`;
    const matchup = byTeam.get(key) ?? { leagueId, teamId, deviceIds: [] };
    matchup.deviceIds.push(deviceId);
    byTeam.set(key, matchup);
  }
  return [...byTeam.values()];
}

export type YahooRecorderOptions = {
  /** Where entries go: the same writer as the scoreboard's, one write at a time. */
  write: (entry: RecordingEntry) => Promise<void>;
  /** Yahoo, as the devices that follow the matchups. */
  api: YahooReads;
  matchups: readonly FollowedMatchup[];
  /** The games as the scoreboard recorder last saw them, or undefined before its first answer. */
  games: () => readonly Game[] | undefined;
  /** Read this often while a game is on or about to start. */
  liveEveryMs?: number;
  /** Read this often otherwise: lineups and projections still change. */
  quietEveryMs?: number;
  /** Read the rosters at least this often, even when the score holds, for bench points. */
  rostersEveryMs?: number;
  /** Read each league's settings, with its name, again this often. */
  leaguesEveryMs?: number;
  /** Wait at least this long after Yahoo asks the recorder to slow down. */
  slowDownMs?: number;
  /** Stops between polls, or cancels the poll in flight. */
  signal?: AbortSignal;
  now?: () => number;
  sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  /** Called after every poll, for progress lines. */
  onPoll?: (poll: YahooPoll) => void;
};

export type YahooPoll = {
  at: number;
  /** `new`: answers recorded. `same`: nothing had changed. `failed`: a read failed; whatever did come is recorded. */
  outcome: 'new' | 'same' | 'failed';
  error?: string;
  /** Each followed matchup's line on the scoreboard, as read in this poll. */
  boards: ScoreboardMatchup[];
  /** Matchups that stopped being recorded in this poll: Yahoo signed out every device that follows them. */
  signedOut: FollowedMatchup[];
  /** Milliseconds until the next poll, or undefined when the recorder is about to stop. */
  nextInMs?: number;
};

export type YahooRecorderResult = {
  /** `stopped`: the signal fired. `signed-out`: no device can read any matchup any more. */
  reason: 'stopped' | 'signed-out';
  polls: number;
  recorded: number;
  failures: number;
};

/** Games about to start count as on from this long before kickoff, as in the live hub. */
const KICKOFF_LEAD_MS = 15 * MINUTE;

/**
 * Records what the bridge reads from Yahoo for each followed matchup through a game day
 * (HANDOFF 4.1, replay mode): the league's settings, the scoreboard, and both rosters
 * whenever the score moved or two minutes have passed, as the live hub reads them.
 * Each poll's changed answers go into one entry. Runs until the signal fires, which the
 * record command does when the day's games are over.
 */
export async function recordYahoo(options: YahooRecorderOptions): Promise<YahooRecorderResult> {
  const o = {
    liveEveryMs: options.liveEveryMs ?? 25 * SECOND,
    quietEveryMs: options.quietEveryMs ?? 5 * MINUTE,
    rostersEveryMs: options.rostersEveryMs ?? 2 * MINUTE,
    leaguesEveryMs: options.leaguesEveryMs ?? 60 * MINUTE,
    slowDownMs: options.slowDownMs ?? MINUTE,
    now: options.now ?? Date.now,
    sleep: options.sleep ?? ((ms: number, signal?: AbortSignal) => delay(ms, undefined, { signal })),
  };
  const { signal, write, onPoll } = options;
  const reads = new RecordingReads(options.api);
  const reader = new YahooLeagues({ api: reads, now: o.now });
  const settingsAt = new Map<string, number>();
  const watches = options.matchups.map((m) => ({
    matchup: m,
    deviceIds: [...m.deviceIds],
    last: undefined as ScoreboardMatchup | undefined,
    rostersAt: -Infinity,
  }));
  const counts = { polls: 0, recorded: 0, failures: 0 };
  const done = (reason: YahooRecorderResult['reason']): YahooRecorderResult => ({ reason, ...counts });

  for (;;) {
    if (signal?.aborted) return done('stopped');
    const at = o.now();
    const t = new Date(at).toISOString();
    const poll: YahooPoll = { at, outcome: 'same', boards: [], signedOut: [] };
    counts.polls++;
    let slowDown = false;

    for (const watch of watches) {
      const deviceId = watch.deviceIds[0];
      if (!deviceId) continue;
      const { leagueId, teamId } = watch.matchup;
      try {
        // The league's name and scoring, for the replay: read again once leaguesEveryMs has passed.
        if (at - (settingsAt.get(leagueId) ?? -Infinity) >= o.leaguesEveryMs) {
          await reads.get(deviceId, settingsPath(leagueId));
          settingsAt.set(leagueId, at);
        }
        const board = await reader.scoreboard(deviceId, leagueId, teamId);
        if (board) {
          poll.boards.push(board);
          const before = watch.last;
          const moved =
            !before ||
            before.week !== board.week ||
            before.opp.teamId !== board.opp.teamId ||
            before.me.points !== board.me.points ||
            before.opp.points !== board.opp.points;
          if (moved || at - watch.rostersAt >= o.rostersEveryMs) {
            await reader.rosters(deviceId, board);
            watch.rostersAt = at;
          }
          watch.last = board;
        }
      } catch (err) {
        if (signal?.aborted) return done('stopped');
        const reason = err instanceof YahooApiError ? err.reason : undefined;
        const error = err instanceof Error ? err.message : String(err);
        const status = err instanceof YahooApiError ? err.status : undefined;
        await write({ t, source: YAHOO_SOURCE, error, ...(status === undefined ? {} : { status }) });
        counts.failures++;
        Object.assign(poll, { outcome: 'failed', error });
        if (reason === 'rate_limited') slowDown = true;
        if (reason === 'reauth') {
          // That device has to pair again. Carry on with the next one following the team.
          watch.deviceIds.shift();
          if (watch.deviceIds.length === 0) poll.signedOut.push(watch.matchup);
        }
      }
    }

    const answers = reads.take();
    if (Object.keys(answers).length > 0) {
      const body: YahooAnswers = { answers };
      await write({ t, source: YAHOO_SOURCE, status: 200, ms: o.now() - at, body });
      counts.recorded++;
      if (poll.outcome === 'same') poll.outcome = 'new';
    }

    if (watches.every((w) => w.deviceIds.length === 0)) {
      onPoll?.(poll);
      return done('signed-out');
    }

    const games = options.games();
    let every = games === undefined ? MINUTE : gamesOn(games, o.now()) ? o.liveEveryMs : o.quietEveryMs;
    if (slowDown) every = Math.max(every, o.slowDownMs);
    // A steady beat: a slow poll shortens the wait after it, but never below a second.
    const wait = Math.max(SECOND, every - (o.now() - at));
    poll.nextInMs = wait;
    onPoll?.(poll);
    try {
      await o.sleep(wait, signal);
    } catch {
      return done('stopped');
    }
  }
}

/** Whether a game is on, at halftime, or within KICKOFF_LEAD_MS of its kickoff (or past it without starting). */
function gamesOn(games: readonly Game[], now: number): boolean {
  return games.some(
    (g) => g.status === 'live' || g.status === 'half' || (g.status === 'pre' && Date.parse(g.kickoff) - now <= KICKOFF_LEAD_MS),
  );
}

/**
 * Reads through to Yahoo, keeping each answer as it's recorded (recordable) until take()
 * collects the ones that differ from what was last recorded for their path. A path read
 * twice in one poll, such as two followed teams' shared scoreboard, is read once.
 */
class RecordingReads implements YahooReads {
  private readonly pending = new Map<string, JsonObject>();
  private readonly recorded = new Map<string, string>();

  constructor(private readonly yahoo: YahooReads) {}

  async get(deviceId: string, path: string): Promise<JsonObject> {
    const read = this.pending.get(path);
    if (read) return read;
    // Parsed as recorded too, so the recorder sees just what a replay will.
    const answer = recordable(await this.yahoo.get(deviceId, path));
    this.pending.set(path, answer);
    return answer;
  }

  take(): Record<string, JsonObject> {
    const changed: Record<string, JsonObject> = {};
    for (const [path, answer] of this.pending) {
      const text = JSON.stringify(answer);
      if (this.recorded.get(path) === text) continue;
      this.recorded.set(path, text);
      changed[path] = answer;
    }
    this.pending.clear();
    return changed;
  }
}
