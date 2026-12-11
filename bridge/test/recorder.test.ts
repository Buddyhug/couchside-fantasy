import { describe, expect, it } from 'vitest';
import { recordGameDay, type Poll, type RecorderOptions } from '../src/replay/recorder.js';
import type { RecordingEntry } from '../src/replay/recording.js';
import { espnBoard, fakeClock, json, type FakeGame } from './helpers/espn.js';

const MIN = 60_000;
const HOUR = 60 * MIN;

/** Runs the recorder against a scripted ESPN, on a fake clock. */
async function run(
  script: (now: number) => Response | Error | FakeGame[],
  options: Partial<RecorderOptions> & { start?: string } = {},
) {
  const clock = fakeClock(options.start ?? '2026-12-13T15:00:00Z');
  const entries: RecordingEntry[] = [];
  const polls: Poll[] = [];
  const result = await recordGameDay({
    write: async (entry) => {
      entries.push(entry);
    },
    fetch: (async () => {
      clock.advance(150); // ESPN takes a moment to answer
      const answer = script(clock.now() - 150);
      if (answer instanceof Error) throw answer;
      return Array.isArray(answer) ? json(espnBoard(answer)) : answer;
    }) as typeof fetch,
    now: clock.now,
    sleep: clock.sleep,
    ...options,
    onPoll: (poll) => {
      polls.push(poll);
      options.onPoll?.(poll);
    },
  });
  return { result, entries, polls };
}

/** One game: scheduled for 18:00, on from 18:00 to 21:10, a score at 18:30, final after. */
function sunday(now: number): FakeGame[] {
  const kickoff = '2026-12-13T18:00Z';
  if (now < Date.parse('2026-12-13T18:00:00Z')) return [{ id: '1', kickoff, state: 'pre' }];
  if (now < Date.parse('2026-12-13T18:30:00Z')) return [{ id: '1', kickoff, state: 'in' }];
  if (now < Date.parse('2026-12-13T21:10:00Z')) return [{ id: '1', kickoff, state: 'in', home: 7 }];
  return [{ id: '1', kickoff, state: 'post', home: 7, period: 4 }];
}

function gaps(polls: Poll[], from: string, to: string): Set<number> {
  const lo = Date.parse(from);
  const hi = Date.parse(to);
  const inside = polls.filter((p) => p.at >= lo && p.at < hi);
  return new Set(inside.slice(1).map((p, i) => p.at - inside[i]!.at));
}

describe('recordGameDay', () => {
  it('waits slowly, speeds up for kickoff, keeps only changes, and stops when the day is over', async () => {
    const { result, entries, polls } = await run(sunday);

    expect(result.reason).toBe('day-over');
    // pre, kickoff, the score, the final: every repeat of the same answer was dropped.
    expect(result.recorded).toBe(4);
    expect(entries).toHaveLength(4);
    expect(entries.map((e) => e.t)).toEqual([
      '2026-12-13T15:00:00.000Z',
      '2026-12-13T18:00:00.000Z',
      '2026-12-13T18:30:00.000Z',
      '2026-12-13T21:10:00.000Z',
    ]);
    expect(entries.every((e) => e.source === 'espn.scoreboard' && 'body' in e && e.ms === 150)).toBe(true);

    expect(gaps(polls, '2026-12-13T15:00:00Z', '2026-12-13T16:00:00Z')).toEqual(new Set([5 * MIN]));
    expect(gaps(polls, '2026-12-13T16:00:00Z', '2026-12-13T17:40:00Z')).toEqual(new Set([MIN]));
    expect(gaps(polls, '2026-12-13T17:40:00Z', '2026-12-13T21:10:00Z')).toEqual(new Set([10_000]));
    expect(polls.at(-1)?.nextInMs).toBeUndefined();
  });

  it('carries on through a quiet stretch between games', async () => {
    const early = '2026-12-13T18:00Z';
    const late = '2026-12-14T01:20Z';
    const { result, polls } = await run(
      (now) => {
        if (now < Date.parse('2026-12-13T21:00:00Z')) return [{ id: '1', kickoff: early, state: 'in' }];
        if (now < Date.parse('2026-12-14T01:20:00Z')) {
          return [
            { id: '1', kickoff: early, state: 'post' },
            { id: '2', kickoff: late, state: 'pre' },
          ];
        }
        return [
          { id: '1', kickoff: early, state: 'post' },
          { id: '2', kickoff: late, state: 'post' },
        ];
      },
      { start: '2026-12-13T20:00:00Z' },
    );
    expect(result.reason).toBe('day-over');
    expect(new Date(polls.at(-1)!.at).toISOString()).toBe('2026-12-14T01:20:00.000Z');
  });

  it("stops at once when the next kickoff is more than a day and a half off", async () => {
    const { result, entries } = await run(() => [{ id: '1', kickoff: '2026-12-15T18:00Z', state: 'pre' }]);
    expect(result).toMatchObject({ reason: 'too-early', polls: 1 });
    expect(entries).toHaveLength(1);
  });

  it('keeps checking every 10 seconds for a game past its kickoff time that has not started', async () => {
    const { polls } = await run(
      (now) =>
        now < Date.parse('2026-12-13T18:07:00Z')
          ? [{ id: '1', kickoff: '2026-12-13T18:00Z', state: 'pre' }]
          : [{ id: '1', kickoff: '2026-12-13T18:00Z', state: 'post' }],
      { start: '2026-12-13T18:01:00Z', maxMs: HOUR },
    );
    expect(gaps(polls, '2026-12-13T18:01:00Z', '2026-12-13T18:07:00Z')).toEqual(new Set([10_000]));
  });

  it('records failed checks and keeps going', async () => {
    let call = 0;
    const { result, entries } = await run(
      (now) => {
        call++;
        if (call === 2) return new Response('Service Unavailable', { status: 503 });
        if (call === 3) return new Response('<html>oops</html>', { status: 200 });
        if (call === 4) return new TypeError('fetch failed', { cause: new Error('getaddrinfo ENOTFOUND') });
        return sunday(now);
      },
      { start: '2026-12-13T21:00:00Z' },
    );
    expect(result.reason).toBe('day-over');
    expect(result.failures).toBe(3);
    const failures = entries.filter((e) => 'error' in e);
    expect(failures.map((e) => ('error' in e ? e.error : ''))).toEqual([
      'HTTP 503',
      'the answer was not JSON',
      'fetch failed (getaddrinfo ENOTFOUND)',
    ]);
  });

  it('gives up on a check that takes too long', async () => {
    let call = 0;
    const { entries } = await run(() => [], {
      timeoutMs: 20,
      fetch: ((_url: string, init?: RequestInit) => {
        call++;
        if (call > 1) return Promise.resolve(json(espnBoard([{ id: '1', kickoff: '2026-12-13T18:00Z', state: 'post' }])));
        // The first check hangs until the recorder's timeout cancels it.
        return new Promise((_resolve, reject) => {
          init?.signal?.addEventListener('abort', () => reject(init.signal?.reason));
        });
      }) as typeof fetch,
    });
    expect(entries[0]).toMatchObject({ source: 'espn.scoreboard', error: 'no answer in time' });
    expect(entries[1]).toHaveProperty('body');
  });

  it('stops when told to, between checks', async () => {
    const controller = new AbortController();
    const { result } = await run(sunday, {
      signal: controller.signal,
      onPoll: (poll) => {
        if (poll.at >= Date.parse('2026-12-13T15:10:00Z')) controller.abort();
      },
    });
    expect(result).toMatchObject({ reason: 'stopped', polls: 3 });
  });

  it('stops after maxMs whatever the games are doing', async () => {
    const { result } = await run(() => [{ id: '1', kickoff: '2026-12-13T18:00Z', state: 'in' }], {
      start: '2026-12-13T18:00:00Z',
      maxMs: HOUR,
    });
    expect(result.reason).toBe('max-time');
    expect(result.polls).toBe(361);
  });

  it('records an answer it cannot read, and says so', async () => {
    const { entries, polls } = await run(
      (now) => (now < Date.parse('2026-12-13T21:00:00Z') ? json({ surprise: true }) : sunday(now)),
      { start: '2026-12-13T20:59:00Z' },
    );
    expect(entries[0]).toMatchObject({ status: 200, body: { surprise: true } });
    expect(polls[0]?.error).toMatch(/no events list/);
  });
});
