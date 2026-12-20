import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { openDb } from '../src/db/index.js';

const dirs: string[] = [];

afterEach(() => {
  while (dirs.length) {
    const dir = dirs.pop();
    if (dir) rmSync(dir, { recursive: true, force: true });
  }
});

describe('League Standings API', () => {
  it('returns ranked standings and weekly matchups at GET /api/league/standings', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'couchside-standings-'));
    dirs.push(dir);
    const db = openDb(dir);
    const app = await buildApp({ config: { logLevel: 'silent' }, db });

    const res = await app.inject({ method: 'GET', url: '/api/league/standings' });
    expect(res.statusCode).toBe(200);
    const data = res.json() as {
      playoffTeams: number;
      standings: Array<{ rank: number; teamName: string; playoffSeed: boolean }>;
      matchups: Array<{ homeTeam: string; awayTeam: string }>;
    };
    expect(data.standings.length).toBeGreaterThanOrEqual(4);
    expect(data.standings[0]?.rank).toBe(1);
    expect(data.standings[0]?.playoffSeed).toBe(true);
    expect(data.matchups.length).toBeGreaterThanOrEqual(2);

    await app.close();
    db.close();
  });
});
