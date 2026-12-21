import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { parseArgs } from 'node:util';
import { RECORDING_VERSION, RecordingWriter, type RecordingEntry } from '../replay/recording.js';
import { SportsBoard, sportsDayOver, type SportsLeagueState } from '../sports/board.js';
import { EspnSportsFeed, type EspnAnswer } from '../sports/espn.js';
import { parseSportsLeagues, scoreboardUrl, sportsSourceId, type SportsLeagueId } from '../sports/leagues.js';
import type { SportsGame } from '../sports/types.js';
import { VERSION } from '../version.js';
import { clock, count, fail, log, readConfig } from './common.js';
import { keepAwake } from './keep-awake.js';

const HELP = `Records ESPN's public scoreboards for the Sports tab's leagues, for replay mode
and for test fixtures. Nothing from your fantasy leagues or sources goes in.

  npm run record-sports                 Record SPORTS_LEAGUES from .env (default nba, nhl,
                                        ncaaf) until tonight's games are over.
  npm run record-sports -- --leagues nba,nhl,epl
  npm run record-sports -- --hours 3    Stop after 3 hours at most (default 12).
  npm run record-sports -- --once       Save each league's scoreboard once, as plain JSON
                                        files in DATA_DIR/sports-samples/, for fixtures.
  npm run record-sports -- --out FILE   Where to save the recording (default: DATA_DIR/recordings/).
  npm run record-sports -- --no-keep-awake

Replay a recording with: npm run dev -- --replay FILE
The NFL is recorded by npm run record, with Yahoo and your guides.`;

const { values } = parseArgs({
  options: {
    leagues: { type: 'string' },
    hours: { type: 'string' },
    once: { type: 'boolean' },
    out: { type: 'string' },
    'no-keep-awake': { type: 'boolean' },
    help: { type: 'boolean', short: 'h' },
  },
});
if (values.help) {
  console.log(HELP);
  process.exit(0);
}

const config = readConfig();
const leagues: SportsLeagueId[] = (() => {
  if (values.leagues === undefined) return config.sportsLeagues;
  const parsed = parseSportsLeagues(values.leagues);
  if ('problem' in parsed) fail(`--leagues ${parsed.problem}.`);
  return parsed.leagues;
})();
if (leagues.length === 0) fail('No leagues to record. Set SPORTS_LEAGUES in .env or pass --leagues nba,nhl.');
const hours = values.hours === undefined ? 12 : Number(values.hours);
if (!(hours > 0 && hours <= 24)) fail('--hours takes a number from 0.1 to 24.');

if (values.once) {
  const dir = values.out ?? join(config.dataDir, 'sports-samples');
  mkdirSync(dir, { recursive: true });
  const stamp = localStamp(new Date());
  const feed = new EspnSportsFeed({
    onAnswer: (answer) => {
      if ('body' in answer) {
        const file = join(dir, `${answer.league}-${stamp}.json`);
        writeFileSync(file, `${JSON.stringify(answer.body, null, 2)}\n`);
      }
    },
  });
  for (const league of leagues) {
    try {
      const games = await feed.games(league);
      console.log(`${league}: ${count(games.length, 'game')} (${summary(games)}), saved in ${dir}`);
    } catch (err) {
      console.log(`${league}: no answer (${(err as Error).message})`);
    }
  }
  process.exit(0);
}

const path = values.out ?? join(config.dataDir, 'recordings', `sports-${localStamp(new Date())}.jsonl.br`);
mkdirSync(dirname(path), { recursive: true });
const writer = await RecordingWriter.create(path, {
  recording: RECORDING_VERSION,
  started: new Date().toISOString(),
  sources: leagues.map((league) => ({ id: sportsSourceId(league), url: scoreboardUrl(league) })),
  tool: `couchside-bridge ${VERSION}`,
  note: 'Sports tab scoreboards (npm run record-sports)',
}).catch((err: unknown) => fail(`Can't create ${path}: ${(err as Error).message}`));

let writing: Promise<unknown> = Promise.resolve();
function write(entry: RecordingEntry): Promise<void> {
  const next = writing.then(() => writer.write(entry));
  writing = next.catch(() => undefined);
  return next;
}

/** Each league's last answer as text: only answers that differ are kept. */
const lastBody = new Map<SportsLeagueId, string>();
let recorded = 0;
let failures = 0;
async function onAnswer(answer: EspnAnswer): Promise<void> {
  const t = new Date().toISOString();
  const source = sportsSourceId(answer.league);
  if ('error' in answer) {
    failures++;
    await write({ t, source, error: answer.error, ms: answer.ms, ...(answer.status ? { status: answer.status } : {}) });
    return;
  }
  const text = JSON.stringify(answer.body);
  if (text === lastBody.get(answer.league)) return;
  lastBody.set(answer.league, text);
  recorded++;
  await write({ t, source, status: answer.status, ms: answer.ms, body: answer.body });
}

const board = new SportsBoard({
  leagues,
  feed: new EspnSportsFeed({ onAnswer, log: { warn: (details, message) => console.warn(message, details) } }),
});
const before = new Map<SportsLeagueId, SportsLeagueState>();
board.onChange((state) => {
  const was = before.get(state.league);
  before.set(state.league, state);
  if (state.staleSince) log(Date.now(), `${state.league}: ESPN isn't answering; still trying.`);
  for (const line of changes(was?.games ?? [], state.games)) log(Date.now(), `${state.league.toUpperCase()} ${line}`);
});

console.log(`Recording ESPN's scoreboards for ${leagues.join(', ')} to ${path}`);
const letSleep = values['no-keep-awake'] ? null : await keepAwake();
if (letSleep) console.log('This PC will stay awake until the recording ends.');
console.log('Leave this window open. Ctrl+C stops early.\n');

const started = Date.now();
let sawGamesOn = false;
let stopping = false;
const finished = new Promise<string>((resolve) => {
  const stop = (why: string) => {
    if (stopping) return;
    stopping = true;
    clearInterval(timer);
    resolve(why);
  };
  for (const signal of ['SIGINT', 'SIGTERM'] as const) process.on(signal, () => stop('stopped'));
  const timer = setInterval(() => {
    const states = board.state();
    if (states.some((s) => s.games.some((g) => g.status === 'live' || g.status === 'half'))) sawGamesOn = true;
    if (sportsDayOver(states, Date.now(), sawGamesOn)) stop("tonight's games are over");
    else if (Date.now() - started >= hours * 60 * 60_000) stop(`${hours} hours are up`);
  }, 15_000);
});
board.setDemand(1);
const why = await finished;
board.close();
await writing;
await writer.close();
letSleep?.();
console.log(`\nStopped at ${clock(Date.now())}: ${why}. Kept ${count(recorded, 'answer')}${failures ? `, ${count(failures, 'failed poll')}` : ''}, in ${path}.`);
process.exit(0);

function changes(before: readonly SportsGame[], after: readonly SportsGame[]): string[] {
  const was = new Map(before.map((g) => [g.id, g]));
  const lines: string[] = [];
  for (const g of after) {
    const old = was.get(g.id);
    const score = `${g.away.abbr} ${g.away.score} @ ${g.home.abbr} ${g.home.score}`;
    if (!old) continue;
    if (old.status !== g.status) lines.push(`${score} · ${g.status === 'live' && old.status === 'pre' ? 'under way' : g.detail || g.status}`);
    else if (old.home.score !== g.home.score || old.away.score !== g.away.score) lines.push(`${score} · ${g.detail}`);
  }
  return lines;
}

function summary(games: readonly SportsGame[]): string {
  const on = games.filter((g) => g.status === 'live' || g.status === 'half').length;
  const done = games.filter((g) => g.status === 'final').length;
  return `${on} on, ${done} over, ${games.length - on - done} to come`;
}

function localStamp(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}_${p(d.getHours())}-${p(d.getMinutes())}`;
}
