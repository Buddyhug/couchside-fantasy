import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import Fastify from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { openDb } from '../src/db/index.js';
import {
  buildDemoMoneyInput,
  computeMoney,
  countYahooPickups,
  DEFAULT_RULES,
  MoneyRulesStore,
  readYahooMoneyInput,
  registerMoneyRoutes,
  type LeagueRules,
  type MoneyInput,
  type MoneyWeek,
} from '../src/league/money.js';
import { DemoLeague } from '../src/replay/demo-league.js';
import type { YahooReads } from '../src/yahoo/api.js';
import type { JsonObject } from '../src/yahoo/json.js';

const dirs: string[] = [];
afterEach(() => {
  while (dirs.length) {
    const dir = dirs.pop();
    if (dir) rmSync(dir, { recursive: true, force: true });
  }
});
const tempDb = () => {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-money-'));
  dirs.push(dir);
  return openDb(dir);
};

const RULES: LeagueRules = { ...DEFAULT_RULES };
const teams = ['a', 'b', 'c', 'd'].map((id, i) => ({ id, name: `Team ${id.toUpperCase()}`, wins: 4 - i, losses: i, ties: 0, pointsFor: 400 - i * 10 }));
const week = (n: number, final: boolean, a: number, b: number, c: number, d: number): MoneyWeek => ({ week: n, final, scores: { a, b, c, d } });
const input = (weeks: MoneyWeek[], extra: Partial<MoneyInput> = {}): MoneyInput => ({
  leagueId: '470.l.1',
  leagueName: 'Test',
  currentWeek: Math.max(...weeks.map((w) => w.week)),
  teams,
  weeks,
  transactions: 0,
  ...extra,
});

describe('survivor pool', () => {
  it('has not started before week 3, and nobody is out', () => {
    const m = computeMoney(RULES, input([week(1, true, 100, 90, 80, 70), week(2, true, 100, 90, 80, 70)]));
    expect(m.survivor.status).toBe('notStarted');
    expect(m.survivor.rounds).toEqual([]);
    expect(m.survivor.alive).toHaveLength(4);
    expect(m.survivor.pot).toBe(200);
  });

  it('puts out the lowest score each week from week 3, until one is left', () => {
    const m = computeMoney(
      RULES,
      input([
        week(1, true, 100, 90, 80, 70),
        week(2, true, 100, 90, 80, 70),
        week(3, true, 100, 90, 80, 70), // d out, even though d's week 1 and 2 don't count
        week(4, true, 100, 90, 60, 120), // c out
        week(5, true, 100, 50, 60, 120), // b out: a is the sole survivor
      ]),
    );
    expect(m.survivor.rounds.map((r) => r.eliminated?.teamId)).toEqual(['d', 'c', 'b']);
    expect(m.survivor.rounds.map((r) => r.remaining)).toEqual([3, 2, 1]);
    expect(m.survivor.status).toBe('decided');
    expect(m.survivor.winner).toEqual({ teamId: 'a', teamName: 'Team A' });
    expect(m.survivor.alive.map((t) => t.teamId)).toEqual(['a']);
  });

  it("doesn't put anyone out of a week still being played, but names who is lowest", () => {
    const m = computeMoney(RULES, input([week(3, true, 100, 90, 80, 70), week(4, false, 50, 40, 30, 20)]));
    expect(m.survivor.status).toBe('running');
    expect(m.survivor.alive.map((t) => t.teamId).sort()).toEqual(['a', 'b', 'c']);
    const live = m.survivor.rounds[1]!;
    expect(live).toMatchObject({ week: 4, final: false, lowest: { teamId: 'c', points: 30 } });
    expect(live.eliminated).toBeUndefined();
    // Closest to going out first.
    expect(m.survivor.alive[0]?.teamId).toBe('c');
  });

  it('breaks a tie against the team with fewer points on the season', () => {
    const m = computeMoney(RULES, input([week(1, true, 100, 100, 100, 100), week(2, true, 100, 60, 100, 100), week(3, true, 90, 90, 100, 100)]));
    // a and b tie in week 3 at 90, but b has 60 less on the season.
    expect(m.survivor.rounds[0]?.eliminated?.teamId).toBe('b');
  });

  it('follows the rules it is given, such as a different start week', () => {
    const m = computeMoney({ ...RULES, survivorStartWeek: 1 }, input([week(1, true, 100, 90, 80, 70)]));
    expect(m.survivor.rounds[0]?.eliminated?.teamId).toBe('d');
  });
});

describe('weekly high score', () => {
  it('pays the top score of each regular season week, splitting a tie, and totals each team', () => {
    const m = computeMoney(RULES, input([week(1, true, 100, 90, 80, 70), week(2, true, 100, 100, 80, 70), week(3, false, 10, 90, 80, 70)]));
    expect(m.weeklyHigh.weeks.map((w) => [w.week, w.winners.map((x) => x.teamId), w.each])).toEqual([
      [1, ['a'], 100],
      [2, ['a', 'b'], 50],
      [3, ['b'], 100],
    ]);
    // The week still being played isn't paid yet.
    expect(m.earned).toEqual([
      { teamId: 'a', teamName: 'Team A', weeklyHigh: 150 },
      { teamId: 'b', teamName: 'Team B', weeklyHigh: 50 },
    ]);
  });

  it('ignores playoff weeks', () => {
    const m = computeMoney(RULES, input([week(15, true, 100, 90, 80, 70)]));
    expect(m.weeklyHigh.weeks).toEqual([]);
  });
});

describe('transaction pot', () => {
  const pot = (count: number) => computeMoney(RULES, input([week(1, true, 1, 2, 3, 4)], { transactions: count })).transactions;

  it('is $5 a pickup, split between the record leader and the points leader', () => {
    expect(pot(100)).toMatchObject({ pot: 500, splitPot: 500, eachLeader: 250, overflow: 0, recordLeader: { teamId: 'a' }, pointsLeader: { teamId: 'a' } });
  });

  it('sends what is over $2000 to the champion', () => {
    expect(pot(500)).toMatchObject({ pot: 2500, splitPot: 2000, eachLeader: 1000, overflow: 500 });
    expect(pot(400)).toMatchObject({ pot: 2000, overflow: 0 });
  });
});

describe('fees and payouts', () => {
  it('adds up what the league collects', () => {
    const m = computeMoney(RULES, input([week(1, true, 1, 2, 3, 4)]));
    expect(m.fees).toEqual({ leagueFee: 350, survivorFee: 50, leaguePot: 1400, survivorPot: 200 });
    expect(m.payouts).toEqual({ first: 1125, second: 725, third: 300 });
  });
});

describe('demo league', () => {
  it('is deterministic, twelve teams, mid-pool in week 8', () => {
    const a = computeMoney(RULES, buildDemoMoneyInput());
    const b = computeMoney(RULES, buildDemoMoneyInput());
    expect(a).toEqual(b);
    expect(a.isDemo).toBe(true);
    expect(a.teamCount).toBe(12);
    expect(a.survivor.pot).toBe(600);
    expect(a.survivor.status).toBe('running');
    expect(a.survivor.rounds.filter((r) => r.final)).toHaveLength(5); // weeks 3 to 7
    expect(a.survivor.alive).toHaveLength(7);
  });
});

describe('rules store', () => {
  it('starts with the league rules, keeps edits, and keeps leagues apart', () => {
    const db = tempDb();
    const store = new MoneyRulesStore(db);
    expect(store.get('470.l.1')).toEqual(DEFAULT_RULES);
    store.set('470.l.1', { leagueFee: 400 });
    store.set('470.l.1', { transactionFee: 10 });
    expect(store.get('470.l.1')).toMatchObject({ leagueFee: 400, transactionFee: 10, survivorFee: 50 });
    expect(store.get('470.l.2').leagueFee).toBe(350);
    db.close();
  });
});

/** Yahoo's answers for a four-team league in week 4, week 3 over and week 4 half-played. */
function fakeYahoo(calls: string[]): YahooReads {
  const teamsXml = (pairs: Array<[string, string, number]>) => ({
    count: pairs.length,
    ...Object.fromEntries(pairs.map(([key, name, pts], i) => [String(i), { team: [[{ team_key: key }, { name }], { team_points: { total: String(pts) } }] }])),
  });
  const board = (wk: number, status: string, scores: number[]) => ({
    league: [
      { league_key: '470.l.1', name: 'Doo Doo & Chuckles', current_week: 4 },
      {
        scoreboard: {
          '0': {
            matchups: {
              count: 2,
              '0': { matchup: { week: String(wk), status, '0': { teams: teamsXml([['470.l.1.t.1', 'One', scores[0]!], ['470.l.1.t.2', 'Two', scores[1]!]]) } } },
              '1': { matchup: { week: String(wk), status, '0': { teams: teamsXml([['470.l.1.t.3', 'Three', scores[2]!], ['470.l.1.t.4', 'Four', scores[3]!]]) } } },
            },
          },
        },
      },
    ],
  });
  const standingTeam = (n: number, name: string, wins: number, pf: number) => ({
    team: [[{ team_key: `470.l.1.t.${n}` }, { name }], { team_standings: { rank: String(n), outcome_totals: { wins: String(wins), losses: '0', ties: '0' }, points_for: String(pf), points_against: '1' } }],
  });
  const txn = (type: string, status = 'successful') => ({ transaction: [{ type, status }, { players: {} }] });
  return {
    async get(_device: string, path: string): Promise<JsonObject> {
      calls.push(path);
      if (path.endsWith('/standings')) {
        return {
          league: [
            { league_key: '470.l.1', name: 'Doo Doo & Chuckles', current_week: 4 },
            { standings: [{ teams: { count: 4, '0': standingTeam(1, 'One', 3, 300), '1': standingTeam(2, 'Two', 2, 290), '2': standingTeam(3, 'Three', 1, 280), '3': standingTeam(4, 'Four', 0, 270) } }] },
          ],
        } as JsonObject;
      }
      if (path.includes('/transactions')) {
        const start = Number(/start=(\d+)/.exec(path)?.[1] ?? 0);
        const page = start === 0
          ? Object.fromEntries(Array.from({ length: 25 }, (_, i) => [String(i), txn(i % 5 === 0 ? 'drop' : i % 2 ? 'add' : 'add/drop')]))
          : { '0': txn('add'), '1': txn('add', 'failed') };
        return { league: [{ league_key: '470.l.1' }, { transactions: { count: Object.keys(page).length, ...page } }] } as JsonObject;
      }
      const wk = Number(/week=(\d+)/.exec(path)?.[1]);
      return (wk === 4 ? board(4, 'midevent', [50, 40, 30, 20]) : board(wk, 'postevent', [100, 90, 80, 70])) as unknown as JsonObject;
    },
  };
}

describe('reading Yahoo', () => {
  it('reads each week so far and counts pickups', async () => {
    const calls: string[] = [];
    const read = await readYahooMoneyInput(fakeYahoo(calls), 'dev', '470.l.1', RULES);
    expect(read?.currentWeek).toBe(4);
    expect(read?.weeks.map((w) => [w.week, w.final])).toEqual([[1, true], [2, true], [3, true], [4, false]]);
    expect(read?.weeks[3]?.scores['470.l.1.t.3']).toBe(30);
    // Page 1: 25 rows, 5 pure drops; page 2: one add and one failed add. 20 + 1 pickups.
    expect(read?.transactions).toBe(21);
    const m = computeMoney(RULES, read!);
    expect(m.survivor.rounds[0]?.eliminated?.teamName).toBe('Four');
    // Four went out in week 3, so Three is lowest of those left.
    expect(m.survivor.rounds[1]?.lowest?.teamName).toBe('Three');
  });

  it('counts only successful adds', async () => {
    expect(await countYahooPickups(fakeYahoo([]), 'dev', '470.l.1')).toBe(21);
  });
});

describe('league money API', () => {
  const TV = { authorization: 'Bearer tv-token' };
  const verifyDeviceToken = (token: string) => (token === 'tv-token' ? { deviceId: 'tv-1' } : null);

  it('answers only paired devices', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent' }, db, verifyDeviceToken });
    expect((await app.inject({ method: 'GET', url: '/api/league/money' })).statusCode).toBe(401);
    expect((await app.inject({ method: 'PUT', url: '/api/league/money/rules', payload: {} })).statusCode).toBe(401);
    await app.close();
    db.close();
  });

  it('serves the demo league, and edited rules change it', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent' }, db, verifyDeviceToken, demoLeague: new DemoLeague() });
    const first = (await app.inject({ method: 'GET', url: '/api/league/money', headers: TV })).json() as { isDemo: boolean; survivor: { pot: number }; rules: { survivorFee: number } };
    expect(first).toMatchObject({ isDemo: true, survivor: { pot: 600 }, rules: { survivorFee: 50 } });

    const put = await app.inject({ method: 'PUT', url: '/api/league/money/rules', headers: TV, payload: { survivorFee: 100 } });
    expect(put.statusCode).toBe(200);
    const second = (await app.inject({ method: 'GET', url: '/api/league/money', headers: TV })).json() as { survivor: { pot: number } };
    expect(second.survivor.pot).toBe(1200);
    await app.close();
    db.close();
  });

  it('refuses rules that are not rules', async () => {
    const db = tempDb();
    const app = await buildApp({ config: { logLevel: 'silent' }, db, verifyDeviceToken, demoLeague: new DemoLeague() });
    for (const payload of [{ leagueFee: -5 }, { survivorStartWeek: 2.5 }, { nope: 1 }, { leagueFee: 'free' }]) {
      const res = await app.inject({ method: 'PUT', url: '/api/league/money/rules', headers: TV, payload });
      expect(res.statusCode).toBe(400);
    }
    await app.close();
    db.close();
  });

  it('reads Yahoo again on every request and keeps none of it', async () => {
    const db = tempDb();
    const calls: string[] = [];
    const app = Fastify();
    registerMoneyRoutes(app, { db, demoLeague: false, yahooApi: fakeYahoo(calls), authenticate: () => 'tv-1' });
    db.prepare("INSERT INTO devices (id, token_hash, created_at) VALUES ('tv-1', 'h', 'now')").run();
    db.prepare("INSERT INTO device_settings (device_id, league_id, team_id, updated_at) VALUES ('tv-1', '470.l.1', '470.l.1.t.1', 'now')").run();
    const one = await app.inject({ method: 'GET', url: '/api/league/money' });
    expect(one.statusCode).toBe(200);
    const n = calls.length;
    await app.inject({ method: 'GET', url: '/api/league/money' });
    expect(calls.length).toBe(n * 2);
    // Nothing from Yahoo sits in the database: no team or score appears in any table.
    const dump = JSON.stringify(
      (db.prepare("SELECT name FROM sqlite_master WHERE type = 'table'").all() as Array<{ name: string }>).map(
        (t) => db.prepare(`SELECT * FROM "${t.name}"`).all(),
      ),
    );
    expect(dump).not.toContain('Three');
    await app.close();
    db.close();
  });
});
