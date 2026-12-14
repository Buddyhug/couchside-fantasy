/**
 * npm run follow: picks the league whose matchup this computer's device follows, the way
 * a TV's league picker will, after `npm run pair`. With one league it follows that one;
 * with several it lists them, and a number picks one. It changes the bridge's device
 * settings, never anything in Yahoo.
 *
 *   npm run follow                     # follow the only league, or list them
 *   npm run follow -- 2                # follow the second in the list
 *   npm run follow -- 2 --bridge https://bridge.your-tailnet.ts.net
 */
import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import { parseArgs } from 'node:util';
import { choose, describe, followLeague, FollowError, leaguesOf } from '../setup/follow.js';
import { fail } from './common.js';

const USAGE = 'Usage: npm run follow -- [<number>] [--bridge <address>]   (default: http://localhost:8787)';
const TOKEN_FILE = join('data', 'device-token');

function options(args: string[]): { bridge: string; asked: string | undefined } {
  try {
    const { values, positionals } = parseArgs({
      args,
      options: { bridge: { type: 'string' }, help: { type: 'boolean', short: 'h' } },
      allowPositionals: true,
    });
    if (values.help) {
      console.log(USAGE);
      process.exit(0);
    }
    if (positionals.length > 1) fail(USAGE);
    const bridge = values.bridge ?? 'http://localhost:8787';
    if (!URL.canParse(bridge)) fail(`Not an address: ${bridge}`);
    return { bridge, asked: positionals[0] };
  } catch (err) {
    fail(`${err instanceof Error ? err.message : String(err)}\n${USAGE}`);
  }
}

const { bridge, asked } = options(process.argv.slice(2));
const deviceToken = existsSync(TOKEN_FILE) ? readFileSync(TOKEN_FILE, 'utf8').trim() : '';
if (!deviceToken) fail("This computer isn't paired with the bridge yet: npm run pair");

try {
  const choice = choose(await leaguesOf(bridge, deviceToken), asked);
  if ('pick' in choice) {
    console.log(`Your leagues this season:\n\n${choice.pick.map((line) => `  ${line}`).join('\n')}\n`);
    console.log('Pick one by its number, such as: npm run follow -- 1');
    process.exit(0);
  }
  await followLeague(bridge, deviceToken, choice.follow);
  console.log(`Following your team in ${describe(choice.follow)}.`);
  console.log('npm run check shows the matchup the bridge sends for it.');
  process.exit(0);
} catch (err) {
  if (err instanceof FollowError) fail(err.message);
  throw err;
}
