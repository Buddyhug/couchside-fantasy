import { setTimeout as delay } from 'node:timers/promises';
import { ESPN_SCOREBOARD_SOURCE, ESPN_SCOREBOARD_URL, normalizeEspnScoreboard } from '../feed/espn.js';
import type { Game } from '../feed/types.js';
import type { RecordingEntry } from './recording.js';

const SECOND = 1000;
const MINUTE = 60 * SECOND;
const HOUR = 60 * MINUTE;

export type RecorderOptions = {
  /** Where entries go. A RecordingWriter in real use. */
  write: (entry: RecordingEntry) => Promise<void>;
  /** Poll this often while a game is on or about to start. */
  liveEveryMs?: number;
  /** Poll this often while the next kickoff is under two hours away. */
  soonEveryMs?: number;
  /** Poll this often while the next kickoff is further off. */
  laterEveryMs?: number;
  /** Fast polling starts this long before a kickoff. */
  warmupMs?: number;
  /** Once games have been on, stop when none is and the next kickoff is further off than this. */
  dayOverAfterMs?: number;
  /** Stop without recording anything if the next kickoff is further off than this. */
  tooEarlyMs?: number;
  /** Stop after this long no matter what. */
  maxMs?: number;
  /** How long one poll may take. */
  timeoutMs?: number;
  /** Ctrl+C. Stops between polls, or cancels the poll in flight. */
  signal?: AbortSignal;
  fetch?: typeof fetch;
  now?: () => number;
  sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  /** Called after every poll, for progress lines. */
  onPoll?: (poll: Poll) => void;
};

export type Poll = {
  at: number;
  /** `new`: recorded. `same`: identical to the last answer, not recorded. `failed`: recorded as a failure. */
  outcome: 'new' | 'same' | 'failed';
  error?: string;
  /** The games in this answer, when it parsed. */
  games?: Game[];
  /** Events in the answer that didn't parse. Above zero means ESPN changed its format. */
  skippedGames?: number;
  /** Milliseconds until the next poll, or undefined when the recorder is about to stop. */
  nextInMs?: number;
};

export type StopReason =
  /** Games were on, and now none is and the next kickoff is far off. */
  | 'day-over'
  /** The next kickoff is too far off to start waiting for it. */
  | 'too-early'
  | 'max-time'
  /** The signal fired. */
  | 'stopped';

export type RecorderResult = { reason: StopReason; polls: number; recorded: number; failures: number };

/**
 * Records ESPN's NFL scoreboard for a game day (HANDOFF 4.1, replay mode). Polls fast
 * while games are on, slower while waiting for the next kickoff, keeps every answer
 * that differs from the one before, and stops by itself when the day's games are over.
 */
export async function recordGameDay(options: RecorderOptions): Promise<RecorderResult> {
  const o = {
    write: options.write,
    liveEveryMs: options.liveEveryMs ?? 10 * SECOND,
    soonEveryMs: options.soonEveryMs ?? MINUTE,
    laterEveryMs: options.laterEveryMs ?? 5 * MINUTE,
    warmupMs: options.warmupMs ?? 20 * MINUTE,
    // Long enough to carry a Saturday recording through the night into Sunday, short
    // enough to stop after Sunday night's game instead of waiting for Monday's.
    dayOverAfterMs: options.dayOverAfterMs ?? 16 * HOUR,
    tooEarlyMs: options.tooEarlyMs ?? 36 * HOUR,
    maxMs: options.maxMs ?? 40 * HOUR,
    timeoutMs: options.timeoutMs ?? 8 * SECOND,
    fetch: options.fetch ?? fetch,
    now: options.now ?? Date.now,
    sleep: options.sleep ?? ((ms: number, signal?: AbortSignal) => delay(ms, undefined, { signal })),
    onPoll: options.onPoll,
  };
  const { signal } = options;
  const started = o.now();
  let lastBody = '';
  let window: Window | undefined;
  let sawGamesOn = false;
  const counts = { polls: 0, recorded: 0, failures: 0 };
  const done = (reason: StopReason): RecorderResult => ({ reason, ...counts });

  for (;;) {
    if (signal?.aborted) return done('stopped');
    const at = o.now();
    const t = new Date(at).toISOString();
    const poll: Poll = { at, outcome: 'same' };
    counts.polls++;

    try {
      const timeout = AbortSignal.timeout(o.timeoutMs);
      const res = await o.fetch(ESPN_SCOREBOARD_URL, {
        signal: signal ? AbortSignal.any([timeout, signal]) : timeout,
      });
      const text = await res.text();
      const ms = o.now() - at;
      const body = res.ok ? parseJson(text) : undefined;
      if (!res.ok || body === undefined) {
        const error = res.ok ? 'the answer was not JSON' : `HTTP ${res.status}`;
        await o.write({ t, source: ESPN_SCOREBOARD_SOURCE, status: res.status, ms, error });
        Object.assign(poll, { outcome: 'failed', error });
        counts.failures++;
      } else {
        if (text !== lastBody) {
          await o.write({ t, source: ESPN_SCOREBOARD_SOURCE, status: res.status, ms, body });
          lastBody = text;
          poll.outcome = 'new';
          counts.recorded++;
        }
        try {
          const { games, skipped } = normalizeEspnScoreboard(body);
          Object.assign(poll, { games, skippedGames: skipped });
          window = windowOf(games, o.now());
        } catch (err) {
          // Recorded as ESPN sent it; it just can't steer the polling.
          poll.error = errorText(err);
        }
      }
    } catch (err) {
      if (signal?.aborted) return done('stopped');
      const error = errorText(err);
      await o.write({ t, source: ESPN_SCOREBOARD_SOURCE, error, ms: o.now() - at });
      Object.assign(poll, { outcome: 'failed', error });
      counts.failures++;
    }

    if (window && window.live > 0) sawGamesOn = true;
    const now = o.now();
    const untilKickoff = window?.nextKickoff === undefined ? Infinity : window.nextKickoff - now;
    let stop: StopReason | undefined;
    if (window && window.live === 0) {
      if (sawGamesOn && untilKickoff > o.dayOverAfterMs) stop = 'day-over';
      else if (!sawGamesOn && untilKickoff > o.tooEarlyMs) stop = 'too-early';
    }
    if (!stop && now - started >= o.maxMs) stop = 'max-time';
    if (stop) {
      o.onPoll?.(poll);
      return done(stop);
    }

    // Fast polling starts warmupMs before the next kickoff, and stays on for a game
    // that's past its kickoff time but hasn't started.
    const warmupIn = untilKickoff - o.warmupMs;
    let every = o.laterEveryMs;
    if (!window) every = o.soonEveryMs;
    else if (window.live > 0 || warmupIn <= 0) every = o.liveEveryMs;
    else if (untilKickoff <= 2 * HOUR) every = o.soonEveryMs;
    // Keep a steady beat (a slow poll shortens the wait after it), don't sleep through
    // the start of warm-up, and never poll more than once a second.
    let wait = Math.max(0, every - (now - at));
    if (every > o.liveEveryMs && warmupIn > 0) wait = Math.min(wait, warmupIn);
    wait = Math.max(wait, Math.min(every, SECOND));
    poll.nextInMs = wait;
    o.onPoll?.(poll);

    try {
      await o.sleep(wait, signal);
    } catch {
      return done('stopped');
    }
  }
}

type Window = { live: number; nextKickoff: number | undefined };

function windowOf(games: readonly Game[], now: number): Window {
  let live = 0;
  let nextKickoff: number | undefined;
  for (const g of games) {
    if (g.status === 'live' || g.status === 'half') live++;
    else if (g.status === 'pre') {
      const kickoff = Date.parse(g.kickoff);
      // A game past its kickoff time that hasn't started is about to: treat it as now.
      const at = Math.max(kickoff, now);
      if (nextKickoff === undefined || at < nextKickoff) nextKickoff = at;
    }
  }
  return { live, nextKickoff };
}

function parseJson(text: string): unknown {
  try {
    return JSON.parse(text) as unknown;
  } catch {
    return undefined;
  }
}

function errorText(err: unknown): string {
  if (err instanceof Error) {
    if (err.name === 'TimeoutError') return 'no answer in time';
    const cause = (err as { cause?: unknown }).cause;
    return cause instanceof Error ? `${err.message} (${cause.message})` : err.message;
  }
  return String(err);
}
