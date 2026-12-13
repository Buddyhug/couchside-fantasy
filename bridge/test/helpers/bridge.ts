import { readFileSync } from 'node:fs';
import Database from 'better-sqlite3';
import { MIGRATIONS, migrate, type Db } from '../../src/db/index.js';
import type { Fetch } from '../../src/yahoo/oauth.js';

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

/** One of Yahoo's token-endpoint answers in test/fixtures/yahoo/. */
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
    if (answer instanceof Error) throw answer;
    const body = typeof answer.body === 'string' ? answer.body : JSON.stringify(answer.body);
    return new Response(body, { status: answer.status ?? 200, headers: { 'Content-Type': 'application/json' } });
  };
  return { fetch, calls };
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
