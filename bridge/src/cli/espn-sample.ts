/**
 * npm run espn-sample -- <league ID or link> [--week N] [--season YYYY]: reads one ESPN
 * fantasy league the way the bridge does and saves its answers as test fixtures, with every
 * league, team and manager name and every manager ID replaced, and only the fields the
 * bridge reads kept (src/espn/sample.ts). It then reads the saved sample like the bridge
 * would and says whether the adapter still understands it.
 *
 * Public leagues need nothing. For a private league, ESPN_S2 and ESPN_SWID in .env are sent
 * after ESPN turns down a read without them; they never go in the files or on screen.
 * It only reads ESPN. The files land in data/espn-samples/, which git ignores: look them
 * over, then copy them to test/fixtures/espn/ (test/fixtures/README.md).
 *
 *   npm run espn-sample -- 123456
 *   npm run espn-sample -- "https://fantasy.espn.com/football/league?leagueId=123456" --week 15
 */
import { mkdir, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { espnLeagueInputSchema } from '../espn/accounts.js';
import { currentPeriod, nflSeason } from '../espn/adapter.js';
import { EspnApiError, EspnFantasyApi, type EspnLeague } from '../espn/api.js';
import type { EspnCookies } from '../espn/cookies.js';
import { checkSample, espnSample } from '../espn/sample.js';
import { count, fail, readConfig } from './common.js';

const USAGE = 'Usage: npm run espn-sample -- <league ID or link> [--week N] [--season YYYY]';
const OUT_DIR = join('data', 'espn-samples');

function options(args: string[]): { leagueId: string; week?: number; season: string } {
  try {
    const { values, positionals } = parseArgs({
      args,
      allowPositionals: true,
      options: { week: { type: 'string' }, season: { type: 'string' }, help: { type: 'boolean', short: 'h' } },
    });
    if (values.help) {
      console.log(USAGE);
      process.exit(0);
    }
    if (positionals.length !== 1) fail(USAGE);
    const league = espnLeagueInputSchema.safeParse(positionals[0]);
    if (!league.success) fail(`That isn't an ESPN league ID or a link with leagueId= in it.\n${USAGE}`);
    const week = values.week === undefined ? undefined : Number(values.week);
    if (week !== undefined && !(Number.isInteger(week) && week >= 1 && week <= 25)) fail(`--week must be an NFL week, 1 to 25.\n${USAGE}`);
    const season = values.season ?? nflSeason(Date.now());
    if (!/^\d{4}$/.test(season)) fail(`--season must be a year, such as 2026.\n${USAGE}`);
    return { leagueId: league.data, week, season };
  } catch (err) {
    fail(`${err instanceof Error ? err.message : String(err)}\n${USAGE}`);
  }
}

const asked = options(process.argv.slice(2));
const config = readConfig();
const api = new EspnFantasyApi();

/** A read without cookies first; with .env's cookies only if ESPN says the league is private. */
let cookies: EspnCookies | undefined;
async function read<T>(get: (c?: EspnCookies) => Promise<T>): Promise<T> {
  try {
    return await get(cookies);
  } catch (err) {
    if (err instanceof EspnApiError && err.reason === 'private' && !cookies && config.espnCookies) {
      cookies = config.espnCookies;
      console.log('ESPN says this league is private: reading it again with ESPN_S2 and ESPN_SWID from .env.');
      return await get(cookies);
    }
    throw err;
  }
}

function explain(err: unknown): never {
  if (!(err instanceof EspnApiError)) throw err;
  switch (err.reason) {
    case 'private':
      fail('ESPN says this league is private. Put ESPN_S2 and ESPN_SWID in .env (bridge/README.md) and try again.');
    case 'denied':
      fail("ESPN turned down ESPN_S2 and ESPN_SWID from .env for this league: they've expired, or that ESPN account isn't in the league.");
    case 'not_found':
      fail(`ESPN has no league ${asked.leagueId} in the ${asked.season} season.`);
    default:
      fail(`ESPN didn't answer usefully: ${err.message}`);
  }
}

const league: EspnLeague = await read((c) => api.league(asked.season, asked.leagueId, c)).catch(explain);
const current = currentPeriod(league);
const week = asked.week ?? current.week;
const periods = league.settings?.scheduleSettings?.matchupPeriods ?? {};
const matchupPeriodId =
  week === current.week ? current.matchupPeriodId : Number(Object.entries(periods).find(([, weeks]) => weeks.includes(week))?.[0] ?? week);
const box: EspnLeague = await read((c) => api.boxscores(asked.season, asked.leagueId, week, matchupPeriodId, c)).catch(explain);

const sample = espnSample(league, box);
// Read at a week other than the league's current one: point the sample at the week saved.
if (week !== current.week) sample.league = { ...sample.league, scoringPeriodId: week };

await mkdir(OUT_DIR, { recursive: true });
const leagueFile = join(OUT_DIR, `league-${asked.season}.json`);
const boxFile = join(OUT_DIR, `boxscore-${asked.season}-week${week}.json`);
await writeFile(leagueFile, `${JSON.stringify(sample.league, null, 2)}\n`);
await writeFile(boxFile, `${JSON.stringify(sample.boxscore, null, 2)}\n`);

const check = checkSample(sample);
console.log(`Saved ${leagueFile} and ${boxFile}${cookies ? ' (read with your ESPN cookies; they are not in the files)' : ''}.`);
console.log(`Season ${asked.season}, week ${check.week} (matchup period ${check.matchupPeriodId}): ${count(check.teams, 'team')}, ${count(check.matchups, 'matchup')}.`);
console.log(`Rostered players: ${check.rostered}, ${check.projected} with ESPN's own projection, ${check.unreadablePlayers} the bridge can't place (no position or NFL team).`);
if (check.matchups === 0) console.log('No matchups that week: a bye week, or ESPN changed how it sends the schedule.');
if (check.mismatches.length === 0 && check.matchups > 0) console.log("Every side's starters add up to ESPN's total for it.");
for (const m of check.mismatches) console.log(`Team ${m.teamId}: ESPN says ${m.total}, its starters add up to ${m.starters}.`);
for (const [which, keys] of Object.entries(sample.dropped)) {
  if (keys.length > 0) console.log(`Left out of the ${which} (fields the bridge doesn't read): ${keys.join(', ')}`);
}
console.log('Look the files over before sharing them: player names and points stay, as public NFL data.');
