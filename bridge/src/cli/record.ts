import { mkdirSync, rmSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { parseArgs } from 'node:util';
import { describeChanges } from '../feed/changes.js';
import { ESPN_SCOREBOARD_SOURCE, ESPN_SCOREBOARD_URL } from '../feed/espn.js';
import type { Game } from '../feed/types.js';
import { openDb, type Db } from '../db/index.js';
import { guideSources, type GuideSource } from '../epg/sources.js';
import { guideSourceInfo, recordGuides, type GuideRead, type GuideRecorderResult } from '../replay/guide-recorder.js';
import { recordGameDay, type Poll, type StopReason } from '../replay/recorder.js';
import { RECORDING_VERSION, RecordingWriter, type RecordingEntry } from '../replay/recording.js';
import { YAHOO_SOURCE_INFO } from '../replay/yahoo-answers.js';
import { followedMatchups, recordYahoo, type FollowedMatchup, type YahooPoll, type YahooRecorderResult } from '../replay/yahoo-recorder.js';
import { VERSION } from '../version.js';
import { YahooApi } from '../yahoo/api.js';
import { yahooSetup } from '../yahoo/setup.js';
import { YahooTokenStore } from '../yahoo/tokens.js';
import {
  clock,
  count,
  dayAndTime,
  duration,
  fail,
  fantasyLine,
  fileSize,
  log,
  nextKickoff,
  readConfig,
  sleptThrough,
  summary,
} from './common.js';
import { keepAwake } from './keep-awake.js';

const HELP = `Records a game day for replay mode: ESPN's NFL scoreboard, Yahoo's answers
for each fantasy team a paired device follows, and your sources' channel lists and
the NFL listings in their guides.

  npm run record                      Start now. It waits for the first kickoff, records
                                      every change, and stops after the day's last game.
  npm run record -- --out FILE        Where to save (default: DATA_DIR/recordings/).
  npm run record -- --every 5         Seconds between checks while games are on (5-60, default 10).
  npm run record -- --no-yahoo        Leave Yahoo out.
  npm run record -- --no-guides       Leave your sources' guides out.
  npm run record -- --no-keep-awake   Let Windows sleep. A sleeping PC records nothing.

Yahoo is recorded once .env has its four values and a paired device has picked its
team. Guides are recorded once .env sets a source (XTREAM_SERVER or M3U_URL): they're
read when the day starts and again 30 minutes before each kickoff. Ctrl+C stops it
early. Everything recorded up to then is kept.`;

const { values } = parseArgs({
  options: {
    out: { type: 'string' },
    every: { type: 'string' },
    'no-yahoo': { type: 'boolean' },
    'no-guides': { type: 'boolean' },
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
const { yahoo, yahooNote } = openYahoo();
const { guides, guidesNotes } = openGuides();
const path = values.out ?? join(config.dataDir, 'recordings', `${localStamp(new Date())}.jsonl.br`);
mkdirSync(dirname(path), { recursive: true });
const writer = await RecordingWriter.create(path, {
  recording: RECORDING_VERSION,
  started: new Date().toISOString(),
  sources: [{ id: ESPN_SCOREBOARD_SOURCE, url: ESPN_SCOREBOARD_URL }, ...(yahoo ? [YAHOO_SOURCE_INFO] : []), ...guideSourceInfo(guides)],
  tool: `couchside-bridge ${VERSION}`,
  ...(yahoo ? { matchups: yahoo.matchups.map(({ leagueId, teamId }) => ({ leagueId, teamId })) } : {}),
}).catch((err: unknown) => fail(`Can't create ${path}: ${(err as Error).message}`));

/** The scoreboard, Yahoo and the guides share the file: one write at a time, in order. */
let writing: Promise<unknown> = Promise.resolve();
function write(entry: RecordingEntry): Promise<void> {
  const next = writing.then(() => writer.write(entry));
  writing = next.catch(() => undefined);
  return next;
}

/** Yahoo as the paired devices that follow a team, or why it won't be recorded. */
function openYahoo(): { yahoo?: { api: YahooApi; matchups: FollowedMatchup[]; db: Db }; yahooNote?: string } {
  if (values['no-yahoo']) return {};
  const setup = yahooSetup(config);
  if (!setup.ready) {
    return { yahooNote: `Yahoo isn't set up in .env yet (${setup.missing.join(', ')} missing), so Yahoo isn't recorded.` };
  }
  const db = openDb(config.dataDir);
  const matchups = followedMatchups(db);
  if (matchups.length === 0) {
    db.close();
    return { yahooNote: "No paired device follows a fantasy team yet, so Yahoo isn't recorded. Pair the TV and pick your team first." };
  }
  const tokens = new YahooTokenStore({ db, key: setup.key, app: setup.app, fetch, now: Date.now });
  return { yahoo: { api: new YahooApi({ tokens, fetch }), matchups, db } };
}

/** The sources whose guides are recorded, and notes on any that aren't. Their links never print. */
function openGuides(): { guides: GuideSource[]; guidesNotes: string[] } {
  if (values['no-guides']) return { guides: [], guidesNotes: [] };
  const { sources, problems } = guideSources(config);
  const notes = problems.map((p) => `Guides: ${p} That source isn't recorded.`);
  if (sources.length === 0 && problems.length === 0) {
    notes.push('No guide sources are set in .env, so channel lists and guides aren\'t recorded. README.md, under "Record a game day", says how.');
  }
  return { guides: sources, guidesNotes: notes };
}

const controller = new AbortController();
for (const signal of ['SIGINT', 'SIGTERM'] as const) {
  process.on(signal, () => {
    if (controller.signal.aborted) process.exit(130);
    console.log('\nStopping. Press Ctrl+C again to quit at once.');
    controller.abort();
  });
}

const parts = ["ESPN's NFL scoreboard"];
if (yahoo) parts.push(`Yahoo's matchup for ${count(yahoo.matchups.length, 'fantasy team')}`);
if (guides.length > 0) parts.push(`the guides of ${guides.map((g) => g.label).join(' and ')}`);
const what = parts.length > 1 ? `${parts.slice(0, -1).join(', ')} and ${parts.at(-1)}` : parts[0];
console.log(`Recording ${what} to ${path}`);
if (yahooNote) console.log(yahooNote);
for (const line of guidesNotes) console.log(line);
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

// Yahoo starts once ESPN's first answer shows the day is worth recording.
const stopYahoo = new AbortController();
let yahooRun: Promise<YahooRecorderResult | undefined> | undefined;
function startYahoo(): void {
  if (!yahoo || yahooRun) return;
  yahooRun = recordYahoo({
    write,
    api: yahoo.api,
    matchups: yahoo.matchups,
    games: () => games,
    signal: AbortSignal.any([controller.signal, stopYahoo.signal]),
    onPoll: onYahooPoll,
  }).catch((err: unknown) => {
    log(Date.now(), `Stopped recording Yahoo: ${(err as Error).message}`);
    return undefined;
  });
}

// The guides are read alongside, starting at the same moment as Yahoo.
const stopGuides = new AbortController();
let guideRun: Promise<GuideRecorderResult | undefined> | undefined;
function startGuides(): void {
  if (guides.length === 0 || guideRun) return;
  guideRun = recordGuides({
    write,
    sources: guides,
    games: () => games,
    fetch,
    signal: AbortSignal.any([controller.signal, stopGuides.signal]),
    onRead: (read) => log(read.at, guideLine(read)),
  }).catch((err: unknown) => {
    log(Date.now(), `Stopped recording the guides: ${(err as Error).message}`);
    return undefined;
  });
}

/** "Guides, Xtream at iptv.example.com: 3120 live channels; 41 NFL listings for the day, of 98000 programs in its guide." */
function guideLine(read: GuideRead): string {
  const found: string[] = [];
  if (read.channels !== undefined) found.push(count(read.channels, 'live channel'));
  if (read.programs !== undefined) found.push(`${count(read.programs, 'NFL listing')} for the day, of ${count(read.seen ?? 0, 'program')} in its guide`);
  found.push(...read.errors);
  const unchanged = read.errors.length === 0 && !read.changed ? ' Nothing new since the last read.' : '';
  return `Guides, ${read.label}: ${found.join('; ')}.${unchanged}`;
}

let yahooFailuresInARow = 0;
const scores = new Map<string, string>();
function onYahooPoll(poll: YahooPoll): void {
  const { at } = poll;
  if (poll.outcome === 'failed') {
    yahooFailuresInARow++;
    if (yahooFailuresInARow === 1 || yahooFailuresInARow % 10 === 0) {
      const times = yahooFailuresInARow > 1 ? ` (${yahooFailuresInARow} times in a row)` : '';
      log(at, `Yahoo didn't answer: ${poll.error}${times}. Trying again.`);
    }
  } else {
    if (yahooFailuresInARow > 0) log(at, 'Yahoo is answering again.');
    yahooFailuresInARow = 0;
  }
  for (const board of poll.boards) {
    const line = fantasyLine(board);
    if (scores.get(board.me.teamId) === line) continue;
    scores.set(board.me.teamId, line);
    log(at, line);
  }
  for (const { teamId } of poll.signedOut) {
    log(at, `Yahoo signed out every device following ${teamId}, so its matchup isn't recorded any more. Pair the TV again before the next game day.`);
  }
}

function onPoll(poll: Poll): void {
  const { at } = poll;
  if (poll.nextInMs !== undefined) {
    startYahoo();
    startGuides();
  }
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
let yahooResult: YahooRecorderResult | undefined;
let guideResult: GuideRecorderResult | undefined;
try {
  result = await recordGameDay({
    write,
    liveEveryMs: everySeconds * 1000,
    signal: controller.signal,
    onPoll,
  });
} finally {
  stopYahoo.abort();
  stopGuides.abort();
  yahooResult = await yahooRun;
  guideResult = await guideRun;
  await writing;
  clearInterval(ticks);
  await writer.close();
  yahoo?.db.close();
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
  const fromYahoo = yahooResult ? `, ${yahooResult.recorded} of them from Yahoo` : '';
  const yahooFailures = yahooResult?.failures ? `, and ${count(yahooResult.failures, 'read')} Yahoo didn't answer` : '';
  const fromGuides = guideResult ? `, ${guideResult.recorded} from your guides` : '';
  const guideFailures = guideResult?.failures ? `, and ${count(guideResult.failures, 'guide read')} that failed` : '';
  const saved = writer.entries - result.failures - (yahooResult?.failures ?? 0) - (guideResult?.failures ?? 0);
  console.log(`Saved ${count(saved, 'update')}${fromYahoo}${fromGuides} (${fileSize(writer.bytes)})${failures}${yahooFailures}${guideFailures} to ${path}`);
  if (sleptMs > 0) console.log(`It has gaps: ${duration(sleptMs)} in all, while this PC was asleep.`);
}
process.exit(0);

/** 2026-12-13_08-05, in local time, so the file name matches the day you recorded. */
function localStamp(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}_${p(d.getHours())}-${p(d.getMinutes())}`;
}
