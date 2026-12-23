import type { FastifyInstance, FastifyRequest } from 'fastify';
import { z } from 'zod';
import type { Db } from '../db/index.js';
import { LEAGUE_KEY, type YahooReads } from '../yahoo/api.js';
import { child, members, number, resource, text, isObject } from '../yahoo/json.js';
import { fetchYahooStandings } from './standings.js';

/**
 * League money: the survivor pool, weekly high score, transaction pot and payouts, worked out
 * from a league's own rules (the commissioner's notes). The rules are ours, so they're kept in
 * the bridge's database. Yahoo's scores and transactions are NOT kept: every request reads them
 * from Yahoo again, as Yahoo's API terms require (no storing or caching Yahoo data).
 */

/** The rules of David's league, "Doo Doo & Chuckles" (2026 commish notes). Editable per league. */
export const DEFAULT_RULES = {
  /** What each team pays into the league. */
  leagueFee: 350,
  /** What each team pays into the survivor pool, a separate pot. */
  survivorFee: 50,
  /** Survivor: the first week a team can go out. */
  survivorStartWeek: 3,
  /** Survivor: the last week of the pool (the regular season's last week). */
  survivorEndWeek: 14,
  /** Weeks of the regular season. Weekly high score pays only inside it. */
  regularSeasonWeeks: 14,
  /** A free agent pickup costs this much, into the transaction pot. */
  transactionFee: 5,
  /** The pot's first this much is split between the regular-season leader and the points leader; the rest goes to the champion. */
  transactionCap: 2000,
  /** The best score of a regular-season week. */
  weeklyHighPay: 100,
  payout1: 1125,
  payout2: 725,
  payout3: 300,
} as const;

export type LeagueRules = { -readonly [K in keyof typeof DEFAULT_RULES]: number };

const money = z.number().min(0).max(100_000);
const week = z.number().int().min(1).max(30);

/** The body of PUT /api/league/money/rules: any of the rules, nothing else. */
export const rulesPatchSchema = z
  .object({
    leagueFee: money,
    survivorFee: money,
    survivorStartWeek: week,
    survivorEndWeek: week,
    regularSeasonWeeks: week,
    transactionFee: money,
    transactionCap: money,
    weeklyHighPay: money,
    payout1: money,
    payout2: money,
    payout3: money,
  })
  .partial()
  .strict();

export type RulesPatch = z.infer<typeof rulesPatchSchema>;

/** Keeps a league's rules, and only its rules. */
export class MoneyRulesStore {
  constructor(private readonly db: Db, private readonly now: () => number = Date.now) {}

  get(leagueId: string): LeagueRules {
    const row = this.db.prepare('SELECT rules FROM league_rules WHERE league_id = ?').get(leagueId) as { rules: string } | undefined;
    let saved: unknown = {};
    try {
      saved = row ? JSON.parse(row.rules) : {};
    } catch {
      saved = {};
    }
    const parsed = rulesPatchSchema.safeParse(saved);
    return { ...DEFAULT_RULES, ...(parsed.success ? parsed.data : {}) };
  }

  set(leagueId: string, patch: RulesPatch): LeagueRules {
    const next = { ...this.get(leagueId), ...patch };
    this.db
      .prepare(
        `INSERT INTO league_rules (league_id, rules, updated_at) VALUES (?, ?, ?)
         ON CONFLICT (league_id) DO UPDATE SET rules = excluded.rules, updated_at = excluded.updated_at`,
      )
      .run(leagueId, JSON.stringify(next), new Date(this.now()).toISOString());
    return next;
  }
}

// ---------------------------------------------------------------------------------------------
// What the math needs, from any league site.

export type MoneyTeam = { id: string; name: string; wins: number; losses: number; ties: number; pointsFor: number };
/** One week's scores by team id. `final` is false while the week is still being played. */
export type MoneyWeek = { week: number; final: boolean; scores: Record<string, number> };
export type MoneyInput = {
  leagueId: string;
  leagueName: string;
  currentWeek: number;
  teams: MoneyTeam[];
  weeks: MoneyWeek[];
  /** Free agent pickups so far (add, or add/drop). */
  transactions: number;
  isDemo?: boolean;
};

export type TeamRef = { teamId: string; teamName: string };
export type SurvivorRound = {
  week: number;
  final: boolean;
  /** The team out this week. Absent while the week is still being played. */
  eliminated?: TeamRef & { points: number };
  /** For a week in progress: who is lowest right now. */
  lowest?: TeamRef & { points: number };
  /** Teams still in after this round (before it, for a week in progress). */
  remaining: number;
};
export type SurvivorStatus = 'notStarted' | 'running' | 'decided' | 'ended';
export type Survivor = {
  status: SurvivorStatus;
  startWeek: number;
  endWeek: number;
  pot: number;
  rounds: SurvivorRound[];
  alive: Array<TeamRef & { seasonPoints: number; thisWeek: number | null }>;
  winner?: TeamRef;
};
export type WeeklyHigh = {
  week: number;
  final: boolean;
  winners: Array<TeamRef & { points: number }>;
  /** What each winner gets (the prize split, if tied). */
  each: number;
};
export type TransactionPot = {
  count: number;
  fee: number;
  pot: number;
  /** The part under the cap, split two ways. */
  splitPot: number;
  eachLeader: number;
  /** What passes the cap, to the champion. */
  overflow: number;
  recordLeader?: TeamRef;
  pointsLeader?: TeamRef;
};
export type LeagueMoney = {
  leagueId: string;
  leagueName: string;
  week: number;
  isDemo: boolean;
  rules: LeagueRules;
  teamCount: number;
  fees: { leagueFee: number; survivorFee: number; leaguePot: number; survivorPot: number };
  payouts: { first: number; second: number; third: number };
  survivor: Survivor;
  weeklyHigh: { pay: number; weeks: WeeklyHigh[] };
  transactions: TransactionPot;
  /** What each team has won so far from weekly high scores, biggest first. */
  earned: Array<TeamRef & { weeklyHigh: number }>;
};

const round2 = (n: number): number => Math.round(n * 100) / 100;

/** Works out the whole league money picture. Pure: all of Yahoo's numbers come in as `input`. */
export function computeMoney(rules: LeagueRules, input: MoneyInput): LeagueMoney {
  const names = new Map(input.teams.map((t) => [t.id, t.name]));
  const ref = (id: string): TeamRef => ({ teamId: id, teamName: names.get(id) ?? `Team ${id}` });
  const weeks = [...input.weeks].sort((a, b) => a.week - b.week);
  const teamCount = input.teams.length;

  // Season points through a week, for breaking a tie.
  const pointsThrough = (id: string, upTo: number): number =>
    weeks.filter((w) => w.week <= upTo).reduce((sum, w) => sum + (w.scores[id] ?? 0), 0);

  // --- Survivor: from the start week, the lowest score of each week is out, until one is left.
  const alive = new Set(input.teams.map((t) => t.id));
  const rounds: SurvivorRound[] = [];
  let winner: TeamRef | undefined;
  let sawLiveWeek = false;
  for (const w of weeks) {
    if (w.week < rules.survivorStartWeek || w.week > rules.survivorEndWeek) continue;
    if (alive.size <= 1) break;
    const candidates = [...alive].filter((id) => w.scores[id] !== undefined);
    if (candidates.length === 0) continue;
    candidates.sort((a, b) => {
      const diff = (w.scores[a] ?? 0) - (w.scores[b] ?? 0);
      if (diff !== 0) return diff;
      const tie = pointsThrough(a, w.week) - pointsThrough(b, w.week);
      return tie !== 0 ? tie : a.localeCompare(b);
    });
    const lowId = candidates[0]!;
    const low = { ...ref(lowId), points: round2(w.scores[lowId] ?? 0) };
    if (w.final) {
      alive.delete(lowId);
      rounds.push({ week: w.week, final: true, eliminated: low, remaining: alive.size });
    } else {
      rounds.push({ week: w.week, final: false, lowest: low, remaining: alive.size });
      sawLiveWeek = true;
      break;
    }
  }
  const started = input.currentWeek >= rules.survivorStartWeek;
  const lastWeekPlayed = weeks.some((w) => w.final && w.week >= rules.survivorEndWeek);
  let status: SurvivorStatus = 'notStarted';
  if (started) status = 'running';
  if (started && alive.size === 1 && rounds.some((r) => r.final)) {
    status = 'decided';
    winner = ref([...alive][0]!);
  } else if (started && lastWeekPlayed && alive.size > 1 && !sawLiveWeek) {
    status = 'ended';
  }
  const liveWeek = weeks.find((w) => !w.final && w.week >= rules.survivorStartWeek && w.week <= rules.survivorEndWeek);
  const survivor: Survivor = {
    status,
    startWeek: rules.survivorStartWeek,
    endWeek: rules.survivorEndWeek,
    pot: teamCount * rules.survivorFee,
    rounds,
    alive: [...alive]
      .map((id) => ({
        ...ref(id),
        seasonPoints: round2(pointsThrough(id, input.currentWeek)),
        thisWeek: liveWeek && liveWeek.scores[id] !== undefined ? round2(liveWeek.scores[id]!) : null,
      }))
      // Closest to going out first: lowest this week, or lowest season points when no week is live.
      .sort((a, b) => (a.thisWeek ?? a.seasonPoints) - (b.thisWeek ?? b.seasonPoints)),
    ...(winner ? { winner } : {}),
  };

  // --- Weekly high score: the regular season only, a tie splits the prize.
  const highs: WeeklyHigh[] = [];
  const earnedBy = new Map<string, number>();
  for (const w of weeks) {
    if (w.week > rules.regularSeasonWeeks) continue;
    const entries = Object.entries(w.scores);
    if (entries.length === 0) continue;
    const best = Math.max(...entries.map(([, p]) => p));
    if (best <= 0) continue;
    const top = entries.filter(([, p]) => p === best).map(([id]) => ({ ...ref(id), points: round2(best) }));
    const each = round2(rules.weeklyHighPay / top.length);
    highs.push({ week: w.week, final: w.final, winners: top, each });
    if (w.final) for (const t of top) earnedBy.set(t.teamId, round2((earnedBy.get(t.teamId) ?? 0) + each));
  }

  // --- Transaction pot: the first `cap` is split between the record leader and the points
  // leader; anything over goes to the champion. The pot carries into the playoffs.
  const pot = input.transactions * rules.transactionFee;
  const splitPot = Math.min(pot, rules.transactionCap);
  const byRecord = [...input.teams].sort((a, b) => b.wins - a.wins || a.losses - b.losses || b.pointsFor - a.pointsFor);
  const byPoints = [...input.teams].sort((a, b) => b.pointsFor - a.pointsFor);
  const recordLeader = byRecord[0];
  const pointsLeader = byPoints[0];
  const transactions: TransactionPot = {
    count: input.transactions,
    fee: rules.transactionFee,
    pot,
    splitPot,
    eachLeader: round2(splitPot / 2),
    overflow: Math.max(0, pot - rules.transactionCap),
    ...(recordLeader ? { recordLeader: ref(recordLeader.id) } : {}),
    ...(pointsLeader ? { pointsLeader: ref(pointsLeader.id) } : {}),
  };

  return {
    leagueId: input.leagueId,
    leagueName: input.leagueName,
    week: input.currentWeek,
    isDemo: Boolean(input.isDemo),
    rules,
    teamCount,
    fees: {
      leagueFee: rules.leagueFee,
      survivorFee: rules.survivorFee,
      leaguePot: teamCount * rules.leagueFee,
      survivorPot: teamCount * rules.survivorFee,
    },
    payouts: { first: rules.payout1, second: rules.payout2, third: rules.payout3 },
    survivor,
    weeklyHigh: { pay: rules.weeklyHighPay, weeks: highs },
    transactions,
    earned: [...earnedBy.entries()]
      .map(([id, weeklyHigh]) => ({ ...ref(id), weeklyHigh }))
      .sort((a, b) => b.weeklyHigh - a.weeklyHigh || a.teamName.localeCompare(b.teamName)),
  };
}

// ---------------------------------------------------------------------------------------------
// Yahoo, read live every time.

/** Yahoo's scoreboard for one week, as scores by team key. */
async function readWeek(api: YahooReads, deviceId: string, leagueKey: string, wk: number): Promise<MoneyWeek> {
  const content = await api.get(deviceId, `league/${leagueKey}/scoreboard;week=${wk}`);
  const sb = resource(resource(content.league).scoreboard);
  const scores: Record<string, number> = {};
  let final = true;
  let any = false;
  for (const m of members(child(sb, 'matchups'), 'matchup')) {
    any = true;
    if (text(m.status) !== 'postevent') final = false;
    for (const t of members(child(m, 'teams'), 'team')) {
      const key = text(t.team_key);
      if (!key) continue;
      scores[key] = isObject(t.team_points) ? (number(t.team_points.total) ?? 0) : 0;
    }
  }
  return { week: wk, final: any && final, scores };
}

/** How many free agent pickups Yahoo lists for the league (add, or add/drop). Pages through them. */
export async function countYahooPickups(api: YahooReads, deviceId: string, leagueKey: string): Promise<number> {
  const PAGE = 25;
  let count = 0;
  for (let start = 0, pages = 0; pages < 80; start += PAGE, pages++) {
    const content = await api.get(deviceId, `league/${leagueKey}/transactions;types=add,drop;start=${start};count=${PAGE}`);
    const list = members(resource(content.league).transactions, 'transaction');
    for (const t of list) {
      const type = text(t.type) ?? '';
      const status = text(t.status);
      if (type.includes('add') && (status === undefined || status === 'successful')) count++;
    }
    if (list.length < PAGE) break;
  }
  return count;
}

/** Reads what the math needs from Yahoo: standings, each week's scores so far, and the pickups. Keeps none of it. */
export async function readYahooMoneyInput(api: YahooReads, deviceId: string, leagueKey: string, rules: LeagueRules): Promise<MoneyInput | null> {
  const standings = await fetchYahooStandings(api, deviceId, leagueKey);
  if (!standings) return null;
  const last = Math.min(standings.week, Math.max(rules.regularSeasonWeeks, rules.survivorEndWeek));
  const wanted = Array.from({ length: Math.max(0, last) }, (_, i) => i + 1);
  const weeks: MoneyWeek[] = [];
  // A few at a time, so Yahoo isn't hit with fourteen calls at once.
  for (let i = 0; i < wanted.length; i += 4) {
    weeks.push(...(await Promise.all(wanted.slice(i, i + 4).map((wk) => readWeek(api, deviceId, leagueKey, wk)))));
  }
  const transactions = await countYahooPickups(api, deviceId, leagueKey);
  return {
    leagueId: leagueKey,
    leagueName: standings.leagueName,
    currentWeek: standings.week,
    teams: standings.standings.map((r) => ({ id: r.teamId, name: r.teamName, wins: r.wins, losses: r.losses, ties: r.ties, pointsFor: r.pointsFor })),
    weeks,
    transactions,
  };
}

// ---------------------------------------------------------------------------------------------
// A made-up league for the demo (and for trying the screen before Yahoo's access starts).

const DEMO_NAMES = [
  'Chuckles United',
  'Sunday Thunder',
  'RedZone Bandits',
  'Doo Doo Express',
  '4th & Inches',
  'Waiver Wire Wizards',
  'Bye Week Blues',
  'Taco Tuesday',
  'Gridiron Gurus',
  'Hail Mary Hotline',
  'Punt Perfect',
  'Fumble Rooskie',
];

/** Deterministic scores, so the demo looks the same every time. */
function demoScore(team: number, wk: number): number {
  const x = Math.sin(team * 91.7 + wk * 37.3) * 10_000;
  return round2(82 + (x - Math.floor(x)) * 60);
}

/** Twelve made-up teams in week 8: five out of the survivor pool, a week in progress. */
export function buildDemoMoneyInput(currentWeek = 8): MoneyInput {
  const teams: MoneyTeam[] = DEMO_NAMES.map((name, i) => ({ id: `demo-${i + 1}`, name, wins: 0, losses: 0, ties: 0, pointsFor: 0 }));
  const weeks: MoneyWeek[] = [];
  for (let wk = 1; wk <= currentWeek; wk++) {
    const final = wk < currentWeek;
    const scores: Record<string, number> = {};
    teams.forEach((t, i) => {
      const pts = demoScore(i + 1, wk);
      scores[t.id] = final ? pts : round2(pts * 0.55);
    });
    weeks.push({ week: wk, final, scores });
  }
  for (const w of weeks.filter((x) => x.final)) {
    teams.forEach((t, i) => {
      const opp = teams[i % 2 === 0 ? i + 1 : i - 1]!;
      const mine = w.scores[t.id] ?? 0;
      const theirs = w.scores[opp.id] ?? 0;
      if (mine > theirs) t.wins++;
      else if (mine < theirs) t.losses++;
      else t.ties++;
      t.pointsFor = round2(t.pointsFor + mine);
    });
  }
  return { leagueId: 'demo', leagueName: 'Doo Doo & Chuckles (Demo)', currentWeek, teams, weeks, transactions: 187, isDemo: true };
}

// ---------------------------------------------------------------------------------------------

export function registerMoneyRoutes(
  app: FastifyInstance,
  opts: {
    db: Db;
    demoLeague: boolean;
    yahooApi?: YahooReads | null;
    authenticate: (req: FastifyRequest) => string | null;
  },
): void {
  const store = new MoneyRulesStore(opts.db);

  /** The league a device follows, or the one it asked about. */
  const leagueOf = (deviceId: string, asked: unknown): string => {
    if (typeof asked === 'string' && asked.trim()) return asked.trim();
    const row = opts.db.prepare('SELECT league_id FROM device_settings WHERE device_id = ?').get(deviceId) as { league_id: string } | undefined;
    return row?.league_id ?? '';
  };

  app.get('/api/league/money', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = opts.authenticate(req);
    if (!deviceId) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    const q = req.query as Record<string, unknown> | undefined;

    if (opts.demoLeague) return reply.send(computeMoney(store.get('demo'), buildDemoMoneyInput()));

    const leagueId = leagueOf(deviceId, q?.leagueId);
    if (!leagueId) return reply.code(404).send({ error: 'no_league', message: 'Follow a league first.' });
    if (!LEAGUE_KEY.test(leagueId) || !opts.yahooApi) {
      return reply.code(501).send({ error: 'money_unsupported', message: 'League money works for Yahoo leagues for now.' });
    }
    try {
      const rules = store.get(leagueId);
      const input = await readYahooMoneyInput(opts.yahooApi, deviceId, leagueId, rules);
      if (!input) return reply.code(502).send({ error: 'money_unavailable', message: 'Yahoo did not answer. Try again in a minute.' });
      return reply.send(computeMoney(rules, input));
    } catch (err) {
      req.log.warn({ err: String(err) }, "league money couldn't be read from Yahoo");
      return reply.code(502).send({ error: 'money_unavailable', message: 'Yahoo did not answer. Try again in a minute.' });
    }
  });

  app.put('/api/league/money/rules', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = opts.authenticate(req);
    if (!deviceId) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device first.' });
    const parsed = rulesPatchSchema.safeParse(req.body ?? {});
    if (!parsed.success) return reply.code(400).send({ error: 'bad_rules', message: parsed.error.issues.map((i) => `${i.path.join('.')}: ${i.message}`).join('; ') });
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = opts.demoLeague ? 'demo' : leagueOf(deviceId, q?.leagueId);
    if (!leagueId) return reply.code(404).send({ error: 'no_league', message: 'Follow a league first.' });
    return reply.send({ leagueId, rules: store.set(leagueId, parsed.data) });
  });
}
