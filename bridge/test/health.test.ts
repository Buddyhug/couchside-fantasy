import { readFileSync } from 'node:fs';
import { Writable } from 'node:stream';
import Database from 'better-sqlite3';
import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';

const pkg = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')) as {
  version: string;
};

describe('GET /health', () => {
  it('answers ok with the package version', async () => {
    const app = await buildApp({ config: { logLevel: 'silent' }, db: new Database(':memory:') });
    const res = await app.inject({ method: 'GET', url: '/health' });
    await app.close();

    expect(res.statusCode).toBe(200);
    expect(res.json()).toEqual({ ok: true, version: pkg.version });
  });

  it('answers 503 when the database is unavailable', async () => {
    const db = new Database(':memory:');
    db.close();
    const app = await buildApp({ config: { logLevel: 'silent' }, db });
    const res = await app.inject({ method: 'GET', url: '/health' });
    await app.close();

    expect(res.statusCode).toBe(503);
    expect(res.json()).toEqual({ ok: false, version: pkg.version });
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
