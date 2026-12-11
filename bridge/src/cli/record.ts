import { mkdirSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { parseArgs } from 'node:util';
import { describeChanges } from '../feed/changes.js';
import { ESPN_SCOREBOARD_SOURCE, ESPN_SCOREBOARD_URL } from '../feed/espn.js';
import type { Game } from '../feed/types.js';
import { recordGameDay, type Poll, type StopReason } from '../replay/recorder.js';
import { RECORDING_VERSION, RecordingWriter } from '../replay/recording.js';
import { VERSION } from '../version.js';
import {
  clock,
  count,
  dayAndTime,
  duration,
  fail,
  fileSize,
  log,
  nextKickoff,
  readConfig,
  sleptThrough,
  summary,
} from './common.js';
import { keepAwake } from './keep-awake.js';

const HELP = `Records ESPN's NFL scoreboard through a game day, for replay mode.

  npm run record                      Start now. It waits for the first kickoff, records
                                      every change, and stops after the day's last game.
  npm run record -- --out FILE        Where to save (default: DATA_DIR/recordings/).
  npm run record -- --every 5         Seconds between checks while games are on (5-60, default 10).
  npm run record -- --no-keep-awake   Let Windows sleep. A sleeping PC records nothing.

Ctrl+C stops it early. Everything recorded up to then is kept.`;

const { values } = parseArgs({
  options: {
    out: { type: 'string' },
    every: { type: 'string' },
    'no-keep-awake': { type: 'boolean' },
    help: { type: 'boolean', short: 'h' },
  },
});
if (values.help) {
  console.log(HELP);
  process.exit(0);
}

const everySeconds = values.every === undefined ? 10 : Number(values.every);
if (!Number.isFinite(everySeconds) || everySeconds < 5 || everySeconds > 60) fail('--every takes seconds, from 5 to 60.');

const config = readConfig();
const path = values.out ?? join(config.dataDir, 'recordings', `${localStamp(new Date())}.jsonl.br`);
mkdirSync(dirname(path), { recursive: true });
const writer = await RecordingWriter.create(path, {
  recording: RECORDING_VERSION,
  started: new Date().toISOString(),
  sources: [{ id: ESPN_SCOREBOARD_SOURCE, url: ESPN_SCOREBOARD_URL }],
  tool: `couchside-bridge ${VERSION}`,
}).catch((err: unknown) => fail(`Can't create ${path}: ${(err as Error).message}`));

const controller = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.on(signal, () => {
    if (controller.signal.aborted) process.exit(130);
    console.log('\nStopping. Press Ctrl+C again to quit at once.');
    controller.abort();
  });
}

console.log(`Recording ESPN's NFL scoreboard to ${path}`);
const letSleep = values['no-keep-awake'] ? null : await keepAwake();
if (letSleep) {
  console.log('This PC will stay awake until the recording ends. The screen can still turn off.');
  // Windows ignores the keep-awake request when the lid closes (seen on 10 Dec 2026),
  // and on battery once standby's drain budget runs out (11 Dec 2026).
  console.log('On a laptop, plug it in and leave the lid open: otherwise Windows can still put it to sleep.');
} else if (process.platform === 'win32' && !values['no-keep-awake']) {
  console.log("Couldn't keep this PC awake. Set Sleep to Never in Settings > System > Power while it records.");
}
console.log('Leave this window open. Ctrl+C stops early.\n');

let games: Game[] | undefined;
let pace = '';
let failuresInARow = 0;
let warnedFormat = false;
let lastBeat = Date.now();

// Programs don't run while Windows sleeps, so a tick that comes late shows the PC slept
// through that stretch, and nothing was recorded then.
const TICK_MS = 10_000;
let lastTick = Date.now();
let sleptMs = 0;
const ticks = setInterval(() => {
  const now = Date.now();
  const slept = sleptThrough(lastTick + TICK_MS, now);
  lastTick = now;
  if (!slept) return;
  sleptMs += slept.to - slept.from;
  log(now, `Nothing was recorded from ${clock(slept.from)} to ${clock(slept.to)}. This PC was probably asleep.`);
}, TICK_MS);

function onPoll(poll: Poll): void {
  const { at } = poll;
  if (poll.outcome === 'failed') {
    failuresInARow++;
    if (failuresInARow === 1 || failuresInARow % 10 === 0) {
      const times = failuresInARow > 1 ? ` (${failuresInARow} times in a row)` : '';
      log(at, `ESPN didn't answer: ${poll.error}${times}. Trying again.`);
    }
    return;
  }
  if (failuresInARow > 0) log(at, 'ESPN is answering again.');
  failuresInARow = 0;

  if (!warnedFormat && (poll.error || (poll.skippedGames ?? 0) > 0)) {
    warnedFormat = true;
    log(at, "Warning: ESPN's answer doesn't look as expected; it may have changed its format. Still recording it.");
  }
  if (poll.games) {
    if (!games) log(at, summary(poll.games));
    else for (const line of describeChanges(games, poll.games)) log(at, line);
    games = poll.games;
  }

  const nowPace = paceOf(poll.nextInMs);
  if (nowPace && nowPace !== pace) {
    pace = nowPace;
    log(at, nowPace);
  }
  if (Date.now() - lastBeat >= 15 * 60_000) {
    lastBeat = Date.now();
    const on = games?.filter((g) => g.status === 'live' || g.status === 'half').length ?? 0;
    log(at, `Still recording: ${count(writer.entries, 'update')} so far (${fileSize(writer.bytes)}), ${count(on, 'game')} on.`);
  }
}

function paceOf(ms: number | undefined): string {
  if (ms === undefined) return '';
  if (ms <= 15_000) return `Checking every ${everySeconds} seconds.`;
  const next = games ? nextKickoff(games) : undefined;
  const waiting = next === undefined ? 'Waiting for games' : `Waiting for the next kickoff, ${dayAndTime(next)}`;
  return ms <= 90_000 ? `${waiting}: checking every minute.` : `${waiting}: checking every 5 minutes.`;
}

let result;
try {
  result = await recordGameDay({
    write: (entry) => writer.write(entry),
    liveEveryMs: everySeconds * 1000,
    signal: controller.signal,
    onPoll,
  });
} finally {
  clearInterval(ticks);
  await writer.close();
  letSleep?.();
}

const next = games ? nextKickoff(games) : undefined;
const reasons: Record<StopReason, string> = {
  'day-over': `The day's games are over${next === undefined ? '' : `, and the next kickoff isn't until ${dayAndTime(next)}`}.`,
  'too-early': `Nothing to record yet: the next kickoff is ${next === undefined ? 'not scheduled' : dayAndTime(next)}. Start the recorder on game day.`,
  'max-time': 'Stopped after 40 hours, the longest one recording runs.',
  stopped: 'Stopped.',
};
console.log('');
log(Date.now(), reasons[result.reason]);
if (result.reason === 'too-early') {
  rmSync(path, { force: true });
} else {
  const failures = result.failures ? `, plus ${count(result.failures, 'check')} ESPN didn't answer` : '';
  console.log(`Saved ${count(writer.entries, 'update')} (${fileSize(writer.bytes)})${failures} to ${path}`);
  if (sleptMs > 0) console.log(`It has gaps: ${duration(sleptMs)} in all, while this PC was asleep.`);
}
process.exit(0);

/** 2026-12-13_08-05, in local time, so the file name matches the day you recorded. */
function localStamp(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}_${p(d.getHours())}-${p(d.getMinutes())}`;
}
