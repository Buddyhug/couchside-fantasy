import { parseArgs } from 'node:util';
import { describeChanges } from '../feed/changes.js';
import { Replay } from '../replay/player.js';
import { openRecording, RecordingFormatError } from '../replay/recording.js';
import { clock, count, dayAndTime, fail, log, summary } from './common.js';

const HELP = `Plays a recorded game day back, printing what happens as it happens.

  npm run replay -- FILE              Play FILE in real time.
  npm run replay -- FILE --speed 5    Five times faster (1-10 is the usual range).
  npm run replay -- FILE --from 16:25 Start at 4:25 PM on the recorded day (or a full ISO time).
  npm run replay -- FILE --no-skip    Don't jump over stretches where no game is on.

Recordings come from npm run record, in DATA_DIR/recordings/ unless you chose otherwise.`;

const { values, positionals } = parseArgs({
  allowPositionals: true,
  options: {
    file: { type: 'string' },
    speed: { type: 'string' },
    from: { type: 'string' },
    'no-skip': { type: 'boolean' },
    help: { type: 'boolean', short: 'h' },
  },
});
if (values.help) {
  console.log(HELP);
  process.exit(0);
}

const path = values.file ?? positionals[0];
if (!path) fail(`Which recording? ${HELP}`);
const speed = values.speed === undefined ? 1 : Number(values.speed);
if (!(speed >= 0.1 && speed <= 100)) fail('--speed takes a number from 0.1 to 100.');

const recording = await openRecording(path).catch((err: unknown) => {
  if (err instanceof RecordingFormatError) fail(err.message);
  fail(`Can't open ${path}: ${(err as Error).message}`);
});
const started = Date.parse(recording.header.started);
const from = values.from === undefined ? undefined : parseFrom(values.from, started);

const controller = new AbortController();
process.on('SIGINT', () => {
  if (controller.signal.aborted) process.exit(130);
  controller.abort();
});

const skipQuiet = !values['no-skip'];
console.log(`Replaying ${path}`);
console.log(
  `Recorded ${dayAndTime(started)}. Playing at ${speed}x` +
    `${from === undefined ? '' : ` from ${dayAndTime(from)}`}` +
    `${skipQuiet ? ', skipping stretches where no game is on' : ''}. Ctrl+C stops.\n`,
);

let first = true;
const replay = new Replay(recording, { speed, from, skipQuiet, signal: controller.signal });
const result = await replay.run((games, at, previous) => {
  if (first) {
    first = false;
    log(at, summary(games));
    return;
  }
  for (const line of describeChanges(previous, games)) log(at, line);
});

console.log('');
const ended = result.endedAt === undefined ? '' : ` at ${clock(result.endedAt)} recorded time`;
console.log(`${result.stopped ? 'Stopped' : 'Finished'}${ended}, after ${count(result.entries, 'entry', 'entries')}.`);
if (recording.truncated) {
  console.log("The recording ends mid-entry: it's still being recorded, or it wasn't closed. Everything before that was played.");
}
if (recording.skipped === 1) console.log("1 line wasn't a valid entry and was left out.");
else if (recording.skipped) console.log(`${recording.skipped} lines weren't valid entries and were left out.`);
process.exit(0);

function parseFrom(text: string, recordedAt: number): number {
  const hhmm = /^(\d{1,2}):(\d{2})$/.exec(text);
  if (hhmm) {
    const d = new Date(recordedAt);
    d.setHours(Number(hhmm[1]), Number(hhmm[2]), 0, 0);
    return d.getTime();
  }
  const at = Date.parse(text);
  if (Number.isNaN(at)) fail('--from takes a time like 16:25, or a full ISO time.');
  return at;
}
