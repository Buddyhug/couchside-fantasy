import { join } from 'node:path';
import { existsSync } from 'node:fs';
import { parseArgs } from 'node:util';
import { buildBridge } from './app.js';
import { count, dayAndTime, fail, parseFrom } from './cli/common.js';
import { ConfigError, loadConfig, type Config } from './config.js';
import { openDb } from './db/index.js';
import { guideSources } from './epg/sources.js';
import { EspnGameFeed } from './feed/espn.js';
import { LiveGuides, type GuideBook } from './match/guides.js';
import { homeMarket } from './match/market.js';
import { MemoryOverrides } from './match/overrides.js';
import { SleeperProjectionSource } from './projections/sleeper.js';
import { DemoLeague } from './replay/demo-league.js';
import { Replay } from './replay/player.js';
import { openRecording, RecordingFormatError } from './replay/recording.js';
import { RecordedLeagues } from './replay/yahoo-answers.js';
import { SportsBoard } from './sports/board.js';
import { SportsDays } from './sports/days.js';
import { TeamGamesBook } from './sports/teamgames.js';
import { TeamFeeds } from './sports/teamfeed.js';
import { TeamLists } from './sports/teamlists.js';
import { EspnSportsFeed } from './sports/espn.js';
import type { SportsLeagueId } from './sports/leagues.js';
import { StandingsBook } from './sports/standings.js';
import { DriveBook } from './sports/drives.js';
import { AskTitles } from './vod/ask.js';
import { VodThemes } from './vod/themes.js';
import { MovieCollections } from './vod/collections.js';
import { TmdbExtras } from './vod/extras.js';
import { MdbListScores } from './vod/scores.js';
import type { SportsGame } from './sports/types.js';
import { matchSportsGames } from './match/sports.js';

const HELP = `Runs the bridge.

  npm run dev                                Live: games from ESPN's scoreboard.
  npm run dev -- --replay FILE               A recorded game day instead, at 5 times the speed.
  npm run dev -- --replay FILE --speed 1     In real time (0.1 to 100).
  npm run dev -- --replay FILE --from 16:25  From 4:25 PM on the recorded day (or a full ISO time).
  npm run dev -- --replay FILE --demo-league A made-up league instead of Yahoo, for trying the TV.

A recording with Yahoo's answers in it (npm run record, once a paired device follows a
team) stands in for Yahoo too, and every device follows its matchup. With one that has
only ESPN's scoreboard, Yahoo is read live.

--demo-league needs no Yahoo account or .env: a TV pairs as soon as the phone opens the
code's link, and follows a made-up matchup, Couch Potatoes against Taco <Tuesday> & Co,
whose players are on the recorded day's teams and score as their games go.`;

const { values } = parseArgs({
  options: {
    replay: { type: 'string' },
    speed: { type: 'string' },
    from: { type: 'string' },
    'demo-league': { type: 'boolean' },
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
async function openReplay(path: string, signal: AbortSignal, demo: DemoLeague | undefined): Promise<Replay> {
  const speed = values.speed === undefined ? 5 : Number(values.speed);
  if (!(speed >= 0.1 && speed <= 100)) fail('--speed takes a number from 0.1 to 100.');
  const recording = await openRecording(path).catch((err: unknown) => {
    if (err instanceof RecordingFormatError) fail(err.message);
    fail(`Can't open ${path}: ${(err as Error).message}`);
  });
  const started = Date.parse(recording.header.started);
  const from = values.from === undefined ? undefined : (parseFrom(values.from, started) ?? fail('--from takes a time like 16:25, or a full ISO time.'));
  const replay = new Replay(recording, { speed, from, signal, observe: demo && ((games, at) => demo.observe(games, at)) });
  const yahoo = demo
    ? 'with the made-up demo league: TVs pair without Yahoo'
    : replay.hasYahoo
      ? `with Yahoo's answers for ${count(replay.matchups.length, 'matchup')}`
      : "with ESPN's scoreboard only; Yahoo is read live";
  console.log(`Replaying ${path}, recorded ${dayAndTime(started)}, at ${speed}x${from === undefined ? '' : ` from ${dayAndTime(from)}`}, ${yahoo}.`);
  if (from !== undefined) console.log('Devices can connect once it has read the recording up to then.');
  return replay;
}

if (values['demo-league'] && !values.replay) fail('--demo-league plays out over a recorded game day: add --replay FILE.');

const config = readConfig();
/** HOME_MARKET: its channels come first among a game's (match/market.ts). */
const market = homeMarket(config.guides.homeMarket);
const stopReplay = new AbortController();
const demoLeague = values['demo-league'] ? new DemoLeague() : undefined;
const replay = values.replay ? await openReplay(values.replay, stopReplay.signal, demoLeague) : undefined;
const db = openDb(config.dataDir);

/**
 * The guides games are matched to channels with: a replay's recorded ones, or else the
 * sources in .env, read while devices are connected. `live` is set just below, before
 * any device can connect and so before any read.
 */
let live: Awaited<ReturnType<typeof buildBridge>>['live'] | undefined;
function guideBook(): GuideBook | undefined {
  if (replay) return replay.hasGuides ? replay : undefined;
  const { sources, problems } = guideSources(config);
  for (const problem of problems) console.warn(`Your sources in .env: ${problem} Games won't be matched to that source's channels.`);
  if (sources.length === 0) return undefined;
  return new LiveGuides({ sources, fetch: globalThis.fetch, log: { warn: (details, message) => console.warn(message, details) }, onChange: () => live?.guidesChanged() });
}

/**
 * The Sports tab's leagues: ESPN's scoreboards for SPORTS_LEAGUES, read while a TV shows
 * the tab, or a replay's recorded ones. The NFL is the game feed's either way.
 */
const guides = guideBook();
/** Each league's channels, from the same guides as the NFL's (match/sports.ts). */
const matcher = guides ? (_league: SportsLeagueId, games: readonly SportsGame[]) => matchSportsGames(games, guides.guides(), market) : undefined;
const sportsFeed = new EspnSportsFeed({ log: { warn: (details, message) => console.warn(message, details) } });
const sports = replay
  ? new SportsBoard({ leagues: replay.sportsLeagues, now: () => replay.now(), ...(matcher ? { matcher } : {}) })
  : new SportsBoard({ leagues: config.sportsLeagues, feed: sportsFeed, ...(matcher ? { matcher } : {}) });

const tmdb = config.tmdbToken ? new TmdbExtras({ token: config.tmdbToken }) : null;
const themes = tmdb ? new VodThemes({ tmdb }) : null;
const bridge = await buildBridge({
  config,
  db,
  feed: replay ? undefined : new EspnGameFeed({ log: { warn: (details, message) => console.warn(message, details) } }),
  projections: replay ? undefined : new SleeperProjectionSource(),
  liveNow: replay ? () => replay.now() : undefined,
  recordedYahoo: replay?.hasYahoo && !demoLeague ? new RecordedLeagues(replay, replay.matchups) : undefined,
  demoLeague,
  guides,
  ...(market ? { homeMarket: market } : {}),
  overrides: replay ? new MemoryOverrides() : undefined,
  sports,
  ...(config.mdblistKey ? { scores: new MdbListScores({ key: config.mdblistKey }) } : {}),
  ...(tmdb ? { tmdb } : {}),
  ...(themes ? { themes } : {}),
  ...(config.tmdbToken ? { collections: new MovieCollections({ token: config.tmdbToken, file: join(config.dataDir, 'movie-collections.json') }) } : {}),
  ...(config.anthropicKey ? { ask: new AskTitles({ apiKey: config.anthropicKey }) } : {}),
  ...(replay ? {} : { standings: new StandingsBook(), teamLists: new TeamLists(), teamFeeds: new TeamFeeds(), drives: new DriveBook(), teamGames: new TeamGamesBook(matcher ? { matcher: (games) => matcher('epl', games) } : {}), sportsDays: new SportsDays({ games: (league, date) => sportsFeed.games(league, date), ...(matcher ? { matcher } : {}) }) }),
});
const { app } = bridge;
live = bridge.live;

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

if (replay) {
  void replay
    .run(
      (games) => {
        live!.setGames(games);
        // The demo league's points moved with these games: send them now, not at Yahoo's pace.
        if (demoLeague) void live!.refresh();
      },
      () => void live!.refresh(),
      () => live!.guidesChanged(),
      (league, games) => sports.push(league, games),
    )
    .then(
      ({ entries, stopped }) => app.log.info({ entries, stopped }, stopped ? 'replay stopped' : 'replay finished; the last games stay'),
      (err: unknown) => app.log.error({ err: String(err) }, "the recording couldn't be read to the end; the last games stay"),
    );
  // With --from it reads the recording up to then first. Devices connect after that, so
  // none gets a snapshot from before the replay got there.
  await replay.started;
}

if (!stopping) {
  try {
    await app.listen({ host: config.host, port: config.port });
    // The first read takes TMDB a while, so it's done before a TV opens Search.
    if (!replay) themes?.read().catch((err: unknown) => app.log.warn({ err: String(err) }, "the search collections couldn't be read; they're tried again when a TV asks"));
  } catch (err) {
    app.log.error(err, 'could not start the bridge');
    db.close();
    process.exit(1);
  }
}
