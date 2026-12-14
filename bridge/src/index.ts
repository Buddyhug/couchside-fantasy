import { existsSync } from 'node:fs';
import { parseArgs } from 'node:util';
import { buildBridge } from './app.js';
import { dayAndTime, fail, parseFrom } from './cli/common.js';
import { ConfigError, loadConfig, type Config } from './config.js';
import { openDb } from './db/index.js';
import { EspnGameFeed } from './feed/espn.js';
import { Replay } from './replay/player.js';
import { openRecording, RecordingFormatError } from './replay/recording.js';

const HELP = `Runs the bridge.

  npm run dev                                Live: games from ESPN's scoreboard.
  npm run dev -- --replay FILE               Games from a recorded game day instead, at 5 times the speed.
  npm run dev -- --replay FILE --speed 1     In real time (0.1 to 100).
  npm run dev -- --replay FILE --from 16:25  From 4:25 PM on the recorded day (or a full ISO time).

Yahoo is read live either way: recordings don't hold Yahoo's answers yet.`;

const { values } = parseArgs({
  options: {
    replay: { type: 'string' },
    speed: { type: 'string' },
    from: { type: 'string' },
    help: { type: 'boolean', short: 'h' },
  },
});
if (values.help) {
  console.log(HELP);
  process.exit(0);
}

// Local runs read bridge/.env. In Docker, Compose passes the same file as environment.
if (existsSync('.env')) process.loadEnvFile('.env');

function readConfig(): Config {
  try {
    return loadConfig(process.env);
  } catch (err) {
    if (err instanceof ConfigError) {
      console.error(err.message);
      process.exit(1);
    }
    throw err;
  }
}

/** Replay mode (HANDOFF 4.1): a recorded game day stands in for ESPN, on its own clock. */
async function openReplay(path: string, signal: AbortSignal): Promise<Replay> {
  const speed = values.speed === undefined ? 5 : Number(values.speed);
  if (!(speed >= 0.1 && speed <= 100)) fail('--speed takes a number from 0.1 to 100.');
  const recording = await openRecording(path).catch((err: unknown) => {
    if (err instanceof RecordingFormatError) fail(err.message);
    fail(`Can't open ${path}: ${(err as Error).message}`);
  });
  const started = Date.parse(recording.header.started);
  const from = values.from === undefined ? undefined : (parseFrom(values.from, started) ?? fail('--from takes a time like 16:25, or a full ISO time.'));
  console.log(`Replaying ${path}, recorded ${dayAndTime(started)}, at ${speed}x${from === undefined ? '' : ` from ${dayAndTime(from)}`}.`);
  return new Replay(recording, { speed, from, signal });
}

const config = readConfig();
const stopReplay = new AbortController();
const replay = values.replay ? await openReplay(values.replay, stopReplay.signal) : undefined;
const db = openDb(config.dataDir);
const { app, live } = await buildBridge({
  config,
  db,
  feed: replay ? undefined : new EspnGameFeed(),
  liveNow: replay ? () => replay.now() : undefined,
});

let stopping = false;
async function stop(signal: NodeJS.Signals): Promise<void> {
  if (stopping) return;
  stopping = true;
  app.log.info({ signal }, 'shutting down');
  stopReplay.abort();
  await app.close();
  db.close();
  process.exit(0);
}
process.on('SIGINT', (signal) => void stop(signal));
process.on('SIGTERM', (signal) => void stop(signal));

try {
  await app.listen({ host: config.host, port: config.port });
} catch (err) {
  app.log.error(err, 'could not start the bridge');
  db.close();
  process.exit(1);
}

if (replay) {
  void replay
    .run((games) => live.setGames(games))
    .then(({ entries, stopped }) => app.log.info({ entries, stopped }, stopped ? 'replay stopped' : 'replay finished; the last games stay'));
}
