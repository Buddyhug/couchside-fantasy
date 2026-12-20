import { readFileSync } from 'node:fs';
import { Writable } from 'node:stream';
import Database from 'better-sqlite3';
import { describe, expect, it } from 'vitest';
import { buildApp, buildBridge } from '../src/app.js';
import type { Game } from '../src/feed/types.js';

const pkg = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')) as {
  version: string;
};

describe('GET /health', () => {
  it('answers ok with the package version', async () => {
    const app = await buildApp({ config: { logLevel: 'silent' }, db: new Database(':memory:') });
    const res = await app.inject({ method: 'GET', url: '/health' });
    await app.close();

    expect(res.statusCode).toBe(200);
    expect(res.json()).toEqual({ ok: true, version: pkg.version, games: { feed: 'off', updatedAt: null } });
  });

  it('answers 503 when the database is unavailable', async () => {
    const db = new Database(':memory:');
    db.close();
    const app = await buildApp({ config: { logLevel: 'silent' }, db });
    const res = await app.inject({ method: 'GET', url: '/health' });
    await app.close();

    expect(res.statusCode).toBe(503);
    expect(res.json()).toEqual({ ok: false, version: pkg.version, games: { feed: 'off', updatedAt: null } });
  });

  it("reports the game feed without letting ESPN's outages fail the health check", async () => {
    let down = true;
    const games: Game[] = [{ id: '1', week: 16, kickoff: '2026-12-20T18:00:00.000Z', home: { abbr: 'NE', name: 'Patriots' }, away: { abbr: 'BUF', name: 'Bills' }, status: 'pre', redZone: false, homeScore: 0, awayScore: 0 }];
    const feed = {
      games: async () => {
        if (down) throw new Error('ESPN scoreboard answered HTTP 503');
        return games;
      },
    };
    const { app, live } = await buildBridge({ config: { logLevel: 'silent' }, db: new Database(':memory:'), feed, liveNow: () => Date.parse('2026-12-20T17:00:00.000Z') });
    const status = async () => {
      const res = await app.inject({ method: 'GET', url: '/health' });
      expect(res.statusCode).toBe(200);
      return (res.json() as { games: unknown }).games;
    };
    expect(await status()).toEqual({ feed: 'idle', updatedAt: null });
    await live.refresh();
    expect(await status()).toEqual({ feed: 'failing', updatedAt: null });
    down = false;
    await live.refresh();
    expect(await status()).toEqual({ feed: 'ok', updatedAt: '2026-12-20T17:00:00.000Z' });
    await app.close();
  });
});

describe('request logs', () => {
  it('leave query strings out, 404s included', async () => {
    let log = '';
    const logStream = new Writable({
      write(chunk, _encoding, done) {
        log += String(chunk);
        done();
      },
    });
    const app = await buildApp({ config: { logLevel: 'info' }, db: new Database(':memory:'), logStream });

    await app.inject({ method: 'GET', url: '/health?code=oauth-code-123' });
    const missing = await app.inject({ method: 'GET', url: '/nowhere?token=device-token-456' });
    await app.close();

    expect(missing.statusCode).toBe(404);
    expect(log).toContain('"url":"/health"');
    expect(log).toContain('"url":"/nowhere"');
    expect(log).not.toContain('oauth-code-123');
    expect(log).not.toContain('device-token-456');
  });
});
