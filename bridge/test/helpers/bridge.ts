import { readFileSync } from 'node:fs';
import Database from 'better-sqlite3';
import { MIGRATIONS, migrate, type Db } from '../../src/db/index.js';
import { Devices } from '../../src/devices.js';
import { YAHOO_API_URL } from '../../src/yahoo/api.js';
import type { Fetch } from '../../src/yahoo/oauth.js';
import { YahooTokenStore } from '../../src/yahoo/tokens.js';

/** A made-up TOKEN_ENCRYPTION_KEY. */
export const TEST_KEY = Buffer.alloc(32, 7);

/** The .env values pairing needs, made up. */
export const PAIRING_CONFIG = {
  logLevel: 'silent' as const,
  publicUrl: 'https://bridge.example.com',
  tokenEncryptionKey: TEST_KEY,
  yahoo: { clientId: 'made-up-client-id', clientSecret: 'made-up-client-secret' },
};

export const YAHOO_APP = {
  clientId: 'made-up-client-id',
  clientSecret: 'made-up-client-secret',
  redirectUri: 'https://bridge.example.com/oauth/yahoo/callback',
};

/** An in-memory database with the bridge's tables. */
export function memoryDb(): Db {
  const db = new Database(':memory:');
  migrate(db, MIGRATIONS);
  return db;
}

/** One of Yahoo's answers in test/fixtures/yahoo/. */
export function yahooFixture(name: string): unknown {
  return JSON.parse(readFileSync(new URL(`../fixtures/yahoo/${name}.json`, import.meta.url), 'utf8'));
}

export type YahooCall = { url: string; authorization: string | null; form: URLSearchParams };
export type YahooAnswer = { status?: number; body: unknown } | Error;

/** Stands in for Yahoo's token endpoint: gives `answers` in order, an Error as a network failure, and notes each request. */
export function fakeYahoo(...answers: YahooAnswer[]): { fetch: Fetch; calls: YahooCall[] } {
  const calls: YahooCall[] = [];
  const fetch: Fetch = async (input, init) => {
    calls.push({
      url: String(input),
      authorization: new Headers(init?.headers).get('authorization'),
      form: new URLSearchParams(String(init?.body ?? '')),
    });
    const answer = answers.shift();
    if (!answer) throw new Error('Yahoo was asked more often than the test expected');
    return respond(answer);
  };
  return { fetch, calls };
}

/**
 * Stands in for Yahoo's Fantasy API, and its token endpoint: answers each request by its
 * path under the API, such as `league/470.l.10001/scoreboard`, or by its whole URL, and
 * notes each one. A list of answers is given in turn, its last one again after that.
 */
export function fakeYahooApi(routes: Record<string, YahooAnswer | YahooAnswer[]>): { fetch: Fetch; calls: YahooCall[] } {
  const calls: YahooCall[] = [];
  const fetch: Fetch = async (input, init) => {
    const url = String(input);
    calls.push({ url, authorization: new Headers(init?.headers).get('authorization'), form: new URLSearchParams(String(init?.body ?? '')) });
    const path = url.startsWith(YAHOO_API_URL) ? url.slice(YAHOO_API_URL.length).replace(/\?format=json$/, '') : url;
    const route = routes[path];
    if (!route) throw new Error(`Yahoo was asked for ${path}, which the test didn't expect`);
    const answer = Array.isArray(route) ? (route.length > 1 ? route.shift()! : route[0]!) : route;
    return respond(answer);
  };
  return { fetch, calls };
}

/** The paths, under the API, that a fake was asked for. */
export function apiPaths(calls: YahooCall[]): string[] {
  return calls.filter((c) => c.url.startsWith(YAHOO_API_URL)).map((c) => c.url.slice(YAHOO_API_URL.length).replace(/\?format=json$/, ''));
}

function respond(answer: YahooAnswer): Response {
  if (answer instanceof Error) throw answer;
  const body = typeof answer.body === 'string' ? answer.body : JSON.stringify(answer.body);
  const status = answer.status ?? 200;
  // Response refuses statuses past 599, and Yahoo answers 999 when it rate-limits.
  const res = new Response(body, { status: Math.min(status, 599), headers: { 'Content-Type': 'application/json' } });
  if (status > 599) Object.defineProperties(res, { status: { value: status }, ok: { value: false } });
  return res;
}

/** A device paired with the bridge, holding made-up Yahoo tokens good for an hour from `now()`. */
export function pairedDevice(db: Db, now: () => number, fetch: Fetch): { deviceId: string; deviceToken: string; tokens: YahooTokenStore } {
  const { deviceId, deviceToken } = new Devices(db, now).add();
  const tokens = new YahooTokenStore({ db, key: TEST_KEY, app: YAHOO_APP, fetch, now });
  tokens.save(deviceId, { accessToken: 'made-up-access-token-1', refreshToken: 'made-up-refresh-token-1', expiresAt: now() + 3_600_000, guid: 'MADEUPGUID1' });
  return { deviceId, deviceToken, tokens };
}

/** Yahoo's answers for one device's league reads, from test/fixtures/yahoo/, by path. */
export function leagueRoutes(): Record<string, YahooAnswer> {
  return {
    'users;use_login=1/games;game_keys=nfl/leagues': { body: yahooFixture('api-leagues') },
    'users;use_login=1/games;game_keys=nfl/teams': { body: yahooFixture('api-teams') },
    'league/470.l.10001/settings': { body: yahooFixture('api-settings-main') },
    'league/470.l.20002/settings': { body: yahooFixture('api-settings-work') },
    'league/470.l.10001/scoreboard': { body: yahooFixture('api-scoreboard') },
    'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14': { body: yahooFixture('api-roster-3') },
    'team/470.l.10001.t.8/roster;week=14/players/stats;type=week;week=14': { body: yahooFixture('api-roster-8') },
  };
}

/** A clock the test moves. */
export function testClock(start = Date.parse('2026-12-13T18:00:00.000Z')): { now: () => number; advance: (ms: number) => void } {
  let at = start;
  return {
    now: () => at,
    advance: (ms) => {
      at += ms;
    },
  };
}
