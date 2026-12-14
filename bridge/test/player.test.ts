import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { describeChanges } from '../src/feed/changes.js';
import type { Game } from '../src/feed/types.js';
import { Replay } from '../src/replay/player.js';
import { openRecording, RECORDING_VERSION, RecordingWriter, type Recording, type RecordingEntry } from '../src/replay/recording.js';
import { espnBoard, fakeClock, type FakeGame } from './helpers/espn.js';

let dir: string;
beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'couchside-replay-'));
});
afterEach(() => {
  rmSync(dir, { recursive: true, force: true });
});

const kickoff = '2026-12-13T18:00Z';

function at(time: string, games: FakeGame[]): RecordingEntry {
  return { t: `2026-12-13T${time}.000Z`, source: 'espn.scoreboard', status: 200, ms: 120, body: espnBoard(games) };
}

/** Waiting from 15:00, kickoff at 18:00, a score at 18:30, the final at 21:10, and one failed check. */
const day: RecordingEntry[] = [
  at('15:00:00', [{ id: '1', kickoff, state: 'pre' }]),
  at('17:59:50', [{ id: '1', kickoff, state: 'pre', clock: '0:00' }]),
  at('18:00:00', [{ id: '1', kickoff, state: 'in' }]),
  { t: '2026-12-13T18:10:00.000Z', source: 'espn.scoreboard', error: 'no answer in time' },
  { t: '2026-12-13T18:20:00.000Z', source: 'yahoo.matchup', status: 200, body: { points: 12.4 } },
  at('18:30:00', [{ id: '1', kickoff, state: 'in', home: 7 }]),
  at('21:10:00', [{ id: '1', kickoff, state: 'post', home: 7, period: 4 }]),
];

async function recordingOf(list: RecordingEntry[]): Promise<Recording> {
  const path = join(dir, `day-${Math.random()}.jsonl.br`);
  const writer = await RecordingWriter.create(path, {
    recording: RECORDING_VERSION,
    started: list[0]!.t,
    sources: [{ id: 'espn.scoreboard', url: 'https://site.api.espn.com/scoreboard' }],
    tool: 'test',
  });
  for (const entry of list) await writer.write(entry);
  await writer.close();
  return openRecording(path);
}

/** `readMs`: the wall time reading each entry before `from` takes. */
async function replayOf(list: RecordingEntry[], options: { speed: number; from?: string; skipQuiet?: boolean; signal?: AbortSignal; readMs?: number }) {
  const clock = fakeClock(0);
  const from = options.from === undefined ? undefined : Date.parse(options.from);
  let recording = await recordingOf(list);
  const readMs = options.readMs;
  if (readMs !== undefined) {
    const entries = recording.entries;
    recording = {
      ...recording,
      entries: (async function* () {
        for await (const entry of entries) {
          if (from !== undefined && Date.parse(entry.t) < from) clock.advance(readMs);
          yield entry;
        }
      })(),
    };
  }
  const replay = new Replay(recording, {
    speed: options.speed,
    from,
    skipQuiet: options.skipQuiet,
    signal: options.signal,
    now: clock.now,
    sleep: clock.sleep,
  });
  const seen: { at: string; wall: number; games: Game[] }[] = [];
  const summary = await replay.run((games, time) => {
    seen.push({ at: new Date(time).toISOString().slice(11, 19), wall: clock.now(), games });
  });
  return { replay, seen, summary, wall: clock.now() };
}

describe('Replay', () => {
  it('plays at the chosen speed, skipping the wait before kickoff', async () => {
    const { seen, summary, wall } = await replayOf(day, { speed: 10 });
    expect(seen.map((s) => s.at)).toEqual(['15:00:00', '17:59:50', '18:00:00', '18:30:00', '21:10:00']);
    // 3 hours of waiting become 0.5 s; then 10 s, 30 min and 2 h 40 min at 10x.
    expect(seen.map((s) => s.wall)).toEqual([0, 500, 1_500, 181_500, 1_141_500]);
    expect(wall).toBe(1_141_500);
    expect(summary).toEqual({ entries: 7, endedAt: Date.parse('2026-12-13T21:10:00Z'), stopped: false });
  });

  it('plays every minute when asked not to skip', async () => {
    const { wall } = await replayOf(day, { speed: 5, skipQuiet: false });
    expect(wall).toBe((6 * 60 + 10) * 60_000 / 5);
  });

  it('starts from a chosen time, handing over the state recorded before it first', async () => {
    const { seen, wall } = await replayOf(day, { speed: 2, from: '2026-12-13T18:15:00Z' });
    expect(seen.map((s) => s.at)).toEqual(['18:15:00', '18:30:00', '21:10:00']);
    expect(seen[0]).toMatchObject({ wall: 0, games: [{ id: '1', status: 'live', homeScore: 0 }] });
    expect(seen[1]!.wall).toBe((15 * 60_000) / 2);
    expect(wall).toBe((15 + 160) * 60_000 / 2);
  });

  it('starts its clock at the chosen time, however long reading up to it takes', async () => {
    // A minute to read each of the four entries before 18:15.
    const { seen } = await replayOf(day, { speed: 2, from: '2026-12-13T18:15:00Z', readMs: 60_000 });
    expect(seen.map((s) => [s.at, s.wall])).toEqual([
      ['18:15:00', 240_000],
      ['18:30:00', 240_000 + (15 * 60_000) / 2],
      ['21:10:00', 240_000 + (175 * 60_000) / 2],
    ]);
  });

  it('hands over the day as it ended when the chosen time is after the recording', async () => {
    const { replay, seen, summary } = await replayOf(day, { speed: 2, from: '2026-12-13T22:00:00Z' });
    expect(seen).toEqual([{ at: '22:00:00', wall: 0, games: [expect.objectContaining({ status: 'final', homeScore: 7 })] }]);
    expect(summary).toMatchObject({ entries: 7, stopped: false });
    await expect(replay.started).resolves.toBeUndefined();
  });

  it('says it has started at the chosen time, before waiting for what comes after it', async () => {
    const controller = new AbortController();
    const replay = new Replay(await recordingOf(day), {
      speed: 2,
      from: Date.parse('2026-12-13T18:15:00Z'),
      signal: controller.signal,
      now: () => 0,
      // Waits until stopped.
      sleep: (_ms, signal) => new Promise((_resolve, reject) => signal?.addEventListener('abort', () => reject(new Error('stopped')))),
    });
    const handedOver: string[] = [];
    const running = replay.run((_games, at) => handedOver.push(new Date(at).toISOString().slice(11, 19)));
    await replay.started;
    expect(handedOver).toEqual(['18:15:00']);
    controller.abort();
    await expect(running).resolves.toMatchObject({ stopped: true });
  });

  it('serves the games through the GameFeed interface, on the recorded clock', async () => {
    const { replay } = await replayOf(day, { speed: 10 });
    const games = await replay.games();
    expect(games).toHaveLength(1);
    expect(games[0]).toMatchObject({ status: 'final', homeScore: 7 });
    expect(new Date(replay.now()).toISOString()).toBe('2026-12-13T21:10:00.000Z');
  });

  it('stops when told to', async () => {
    const controller = new AbortController();
    controller.abort();
    const { replay, seen, summary } = await replayOf(day, { speed: 10, signal: controller.signal });
    expect(seen).toEqual([]);
    expect(summary.stopped).toBe(true);
    await expect(replay.started).resolves.toBeUndefined();
  });

  it('refuses a speed of zero', async () => {
    await expect(replayOf(day, { speed: 0 })).rejects.toThrow(RangeError);
  });
});

describe('Replay of a real recording', () => {
  // A whole recorded game: over 4 seconds on a PC by itself, so the 5-second default
  // fails it when the other test files run alongside.
  it("plays Thursday's MIN @ NE from the second quarter to the final", { timeout: 20_000 }, async () => {
    // Recorded by npm run record on 10 Dec 2026. The laptop slept for most of the fourth
    // quarter, so the replay jumps from 7-3 to 10-6, then to the final.
    const path = fileURLToPath(new URL('./fixtures/sundays/2026-12-10.jsonl.br', import.meta.url));
    const clock = fakeClock(0);
    const replay = new Replay(await openRecording(path), { speed: 10, now: clock.now, sleep: clock.sleep });
    const lines: string[] = [];
    const summary = await replay.run((games, at, previous) => {
      for (const line of describeChanges(previous, games)) lines.push(`${new Date(at).toISOString().slice(11, 16)} ${line}`);
    });
    expect(lines).toEqual([
      '02:11 MIN 0 @ NE 3 · score, Q2 2:41',
      '02:30 MIN 0 @ NE 3 · halftime',
      '02:45 MIN 0 @ NE 3 · second half under way',
      '03:05 MIN 0 @ NE 3 · MIN in the red zone, 1st & 10 at NE 15',
      '03:08 MIN 6 @ NE 3 · score, Q3 6:56',
      '03:09 MIN 7 @ NE 3 · score, Q3 6:09',
      '03:45 MIN 10 @ NE 6 · score, Q4 11:03',
      '04:23 MIN 10 @ NE 9 · final',
    ]);
    expect(summary).toEqual({ entries: 298, endedAt: Date.parse('2026-12-11T04:23:25.294Z'), stopped: false });
  });
});
