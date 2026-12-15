import { existsSync } from 'node:fs';
import { ConfigError, loadConfig, type Config } from '../config.js';
import type { Game } from '../feed/types.js';
import type { ScoreboardMatchup } from '../yahoo/matchup.js';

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

/**
 * A replay's --from: "16:25" on the recorded day, in this computer's time zone, or a full
 * ISO time. Undefined when it's neither.
 */
export function parseFrom(text: string, recordedAt: number): number | undefined {
  const hhmm = /^(\d{1,2}):(\d{2})$/.exec(text);
  if (hhmm) {
    const d = new Date(recordedAt);
    d.setHours(Number(hhmm[1]), Number(hhmm[2]), 0, 0);
    return d.getTime();
  }
  const at = Date.parse(text);
  return Number.isNaN(at) ? undefined : at;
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

/** "Sun, Dec 20, 1:05 PM", for times that may be more than a week away. */
export function dateAndTime(ms: number): string {
  return new Date(ms).toLocaleString(undefined, { weekday: 'short', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
}

/** "27 KB" under a megabyte, "4.2 MB" from there. */
export function fileSize(bytes: number): string {
  return bytes < 1e6 ? `${Math.ceil(bytes / 1e3)} KB` : `${(bytes / 1e6).toFixed(1)} MB`;
}

/** "1 game", "3 games". */
/**
 * Text someone else wrote, such as a fantasy team's name, made safe to print: without
 * control characters, which could move the cursor or recolor the console, or
 * direction overrides, which could make a line read differently from what it holds.
 */
export function printable(text: string): string {
  return text.replace(/[\u0000-\u001f\u007f-\u009f\u200e\u200f\u202a-\u202e\u2066-\u2069]/g, '');
}

/** Fantasy points as people write them: 85.9, 101.25, 0. */
export function points(n: number): string {
  return String(Math.round(n * 100) / 100);
}

/** A matchup's score, for progress lines: "Fantasy, week 14: Couch Potatoes 85.9, Taco Tuesday 79.4". */
export function fantasyLine({ week, me, opp }: ScoreboardMatchup): string {
  return `Fantasy, week ${week}: ${printable(me.teamName)} ${points(me.points)}, ${printable(opp.teamName)} ${points(opp.points)}`;
}

export function count(n: number, one: string, many = `${one}s`): string {
  return `${n} ${n === 1 ? one : many}`;
}

/** "8 min", "1 hr", "1 hr 2 min", to the nearest minute. */
export function duration(ms: number): string {
  const minutes = Math.round(ms / 60_000);
  const hours = Math.floor(minutes / 60);
  const rest = minutes % 60;
  if (hours === 0) return `${rest} min`;
  return rest === 0 ? `${hours} hr` : `${hours} hr ${rest} min`;
}

/**
 * The stretch the PC slept through before a check, if it did. Programs don't run while
 * Windows sleeps, so the first check after waking starts late: it covers the time from
 * when the check was due to when it ran. Up to two minutes late doesn't count.
 */
export function sleptThrough(dueAt: number | undefined, at: number): { from: number; to: number } | undefined {
  if (dueAt === undefined || at - dueAt <= 2 * 60_000) return undefined;
  return { from: dueAt, to: at };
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
