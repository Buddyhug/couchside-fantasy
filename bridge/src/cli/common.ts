import { existsSync } from 'node:fs';
import { ConfigError, loadConfig, type Config } from '../config.js';
import type { Game } from '../feed/types.js';

/** Reads bridge/.env the way the server does. Exits with the problem if a setting is invalid. */
export function readConfig(): Config {
  if (existsSync('.env')) process.loadEnvFile('.env');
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

export function fail(message: string): never {
  console.error(message);
  process.exit(2);
}

/** "1:05 PM", in this computer's time zone. */
export function clock(ms: number): string {
  return new Date(ms).toLocaleTimeString(undefined, { hour: 'numeric', minute: '2-digit' });
}

/** "Sun 1:05 PM". */
export function dayAndTime(ms: number): string {
  return new Date(ms).toLocaleString(undefined, { weekday: 'short', hour: 'numeric', minute: '2-digit' });
}

/** "27 KB" under a megabyte, "4.2 MB" from there. */
export function fileSize(bytes: number): string {
  return bytes < 1e6 ? `${Math.ceil(bytes / 1e3)} KB` : `${(bytes / 1e6).toFixed(1)} MB`;
}

/** "1 game", "3 games". */
export function count(n: number, one: string, many = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}

/** Prints a line with the time in front. */
export function log(at: number, line: string): void {
  console.log(`${clock(at).padStart(8)}  ${line}`);
}

/** The earliest kickoff among games that haven't started, if any. */
export function nextKickoff(games: readonly Game[]): number | undefined {
  const times = games.filter((g) => g.status === 'pre').map((g) => Date.parse(g.kickoff));
  return times.length ? Math.min(...times) : undefined;
}

/** "14 games this week. On now: MIN @ NE. Next kickoff: Sun 1:00 PM." */
export function summary(games: readonly Game[]): string {
  const on = games.filter((g) => g.status === 'live' || g.status === 'half');
  const next = nextKickoff(games);
  const parts = [`${count(games.length, 'game')} this week.`];
  if (on.length) parts.push(`On now: ${on.map((g) => `${g.away.abbr} @ ${g.home.abbr}`).join(', ')}.`);
  if (next !== undefined) parts.push(`Next kickoff: ${dayAndTime(next)}.`);
  return parts.join(' ');
}
