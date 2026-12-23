import { readFileSync, writeFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { DriveBook, normalizeDrives, ownYards } from '../src/sports/drives.js';
import { SportsBoard } from '../src/sports/board.js';
import { memoryDb, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

// Hand-made in ESPN's summary shape (test/fixtures/sports/README.md): a real capture is still wanted.
const ANSWER = JSON.parse(readFileSync(new URL('./fixtures/sports/football-drives-edited.json', import.meta.url), 'utf8'));

describe("ESPN's drives", () => {
  it('reads spots from the offense’s own goal line', () => {
    expect(ownYards('KC 25', 'KC')).toBe(25);
    expect(ownYards('PHI 30', 'KC')).toBe(70);
    expect(ownYards('50', 'KC')).toBe(50);
    expect(ownYards('', 'KC')).toBeNull();
    expect(ownYards('somewhere', 'KC')).toBeNull();
  });

  it('turns each drive into a start, an end and how it ended', () => {
    const { drives, live } = normalizeDrives(ANSWER, 'nfl', '401');
    expect(live).toBe(true);
    expect(drives.map((d) => [d.team, d.start, d.end, d.result])).toEqual([
      ['KC', 25, 100, 'td'],
      ['PHI', 25, 30, 'punt'],
      ['KC', 40, 80, 'missed_fg'],
      ['PHI', 50, 65, 'turnover'],
      ['KC', 20, 32, 'active'],
    ]);
    expect(drives[0]).toMatchObject({ scoring: true, plays: 8, time: '4:10', period: 1, clock: '15:00' });
    expect(drives[4]).toMatchObject({ label: 'On the field', scoring: false });
  });

  it('is not live once the game is over, and has no active drive', () => {
    const done = JSON.parse(JSON.stringify(ANSWER));
    done.header.competitions[0].status.type.state = 'post';
    const { drives, live } = normalizeDrives(done, 'nfl', '401');
    expect(live).toBe(false);
    expect(drives.at(-1)!.result).toBe('other');
  });

  it('fails when there are no drives, as before the start', () => {
    expect(() => normalizeDrives({ drives: {} }, 'nfl', '401')).toThrow();
    expect(() => normalizeDrives('nope', 'nfl', '401')).toThrow();
  });

  it('reads ESPN once a quarter minute for any number of TVs', async () => {
    let now = 0;
    let reads = 0;
    const book = new DriveBook({ now: () => now, fetch: (async () => (reads++, new Response(JSON.stringify(ANSWER)))) as typeof fetch });
    await Promise.all([book.read('nfl', '401'), book.read('nfl', '401')]);
    now = 10_000;
    await book.read('nfl', '401');
    expect(reads).toBe(1);
    now = 16_000;
    await book.read('nfl', '401');
    expect(reads).toBe(2);
  });
});

describe('GET /sports/drives', () => {
  const make = (drives?: DriveBook) =>
    buildApp({ config: PAIRING_CONFIG, db: memoryDb(), now: testClock().now, sports: new SportsBoard({ leagues: ['nba'] }), ...(drives ? { drives } : {}) });

  it('answers any TV with the drives', async () => {
    const app = await make(new DriveBook({ now: () => Date.parse('2026-12-21T19:05:00Z'), fetch: (async () => new Response(JSON.stringify(ANSWER))) as typeof fetch }));
    const res = await app.inject({ method: 'GET', url: '/sports/drives?league=nfl&game=401' });
    expect(res.statusCode).toBe(200);
    expect(res.json().drives).toHaveLength(5);
    // The Shield's tests read this same answer.
    const url = new URL('./fixtures/protocol/sports-drives-nfl.json', import.meta.url);
    if (process.env.UPDATE_FIXTURES) writeFileSync(url, JSON.stringify(res.json(), null, 2) + '\n');
    expect(JSON.parse(readFileSync(url, 'utf8'))).toEqual(res.json());
  });

  it('refuses other sports and odd game ids, and is 404 with no book', async () => {
    const app = await make(new DriveBook({ fetch: (async () => new Response('{}')) as typeof fetch }));
    expect((await app.inject({ method: 'GET', url: '/sports/drives?league=nba&game=401' })).statusCode).toBe(400);
    expect((await app.inject({ method: 'GET', url: '/sports/drives?league=nfl&game=../x' })).statusCode).toBe(400);
    expect((await app.inject({ method: 'GET', url: '/sports/drives?league=nfl&game=401' })).statusCode).toBe(502);
    expect((await (await make()).inject({ method: 'GET', url: '/sports/drives?league=nfl&game=401' })).statusCode).toBe(404);
  });
});
