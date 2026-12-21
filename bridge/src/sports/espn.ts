import { z } from 'zod';
import { sportsExtras, teamLook } from './extras.js';
import { scoreboardUrl, SPORTS_LEAGUES, type SportsLeagueId } from './leagues.js';
import type { Broadcast, SportsFeed, SportsGame, SportsStatus, SportsTeam } from './types.js';

/**
 * ESPN's public scoreboards for leagues other than the NFL (whose own adapter is
 * src/feed/espn.ts). Unofficial, so everything that knows ESPN's format is here. Parsing
 * is lenient, as for the NFL: an event that doesn't fit is skipped and counted, and
 * fields the Sports tab doesn't use are ignored. Shapes checked against real answers for
 * the NBA, WNBA, NFL, Premier League and Champions League (test/fixtures/sports/).
 */

const team = z.object({
  id: z.string(),
  abbreviation: z.string(),
  displayName: z.string().optional(),
  shortDisplayName: z.string().optional(),
  name: z.string().optional(),
  location: z.string().optional(),
  color: z.string().optional(),
  logo: z.string().optional().catch(undefined),
});

const competitor = z.object({
  homeAway: z.enum(['home', 'away']),
  // A string ("115"), left out before the start.
  score: z.coerce.number().int().nonnegative().catch(0),
  team,
  // 99 means unranked.
  curatedRank: z.object({ current: z.number().optional() }).optional().catch(undefined),
  records: z
    .array(z.object({ type: z.string().optional(), summary: z.string().optional() }))
    .optional()
    .catch(undefined),
});

const status = z.object({
  displayClock: z.string().optional(),
  period: z.number().optional(),
  type: z.object({
    name: z.string(),
    state: z.enum(['pre', 'in', 'post']),
    shortDetail: z.string().optional(),
    detail: z.string().optional(),
  }),
});

const broadcast = z.object({ market: z.string().optional(), names: z.array(z.string()).optional() });

const situation = z.object({
  down: z.number().optional(),
  distance: z.number().optional(),
  possessionText: z.string().optional(),
  isRedZone: z.boolean().optional(),
  possession: z.string().optional(),
});

const event = z.object({
  id: z.string(),
  date: z.string(),
  competitions: z
    .array(
      z.object({
        competitors: z.array(competitor),
        status,
        neutralSite: z.boolean().optional(),
        broadcasts: z.array(broadcast).optional().catch(undefined),
        situation: situation.optional().catch(undefined),
        odds: z
          .array(z.object({ details: z.string().optional(), overUnder: z.number().optional() }))
          .optional()
          .catch(undefined),
      }),
    )
    .min(1),
});

const scoreboard = z.object({ events: z.array(z.unknown()) });

type EspnEvent = z.infer<typeof event>;

export type SportsScoreboard = {
  games: SportsGame[];
  /** Events that didn't parse. More than zero means ESPN changed something. */
  skipped: number;
};

/** Turns one league's scoreboard answer into games. Throws only when the answer has no events list at all. */
export function normalizeSportsScoreboard(body: unknown, league: SportsLeagueId): SportsScoreboard {
  const board = scoreboard.safeParse(body);
  if (!board.success) throw new Error(`ESPN ${league} scoreboard: the answer has no events list`);
  const games: SportsGame[] = [];
  let skipped = 0;
  for (const raw of board.data.events) {
    const parsed = event.safeParse(raw);
    const game = parsed.success ? toGame(parsed.data, league, raw) : null;
    if (game) games.push(game);
    else skipped++;
  }
  return { games, skipped };
}

function toGame(e: EspnEvent, league: SportsLeagueId, raw: unknown): SportsGame | null {
  const c = e.competitions[0];
  const home = c?.competitors.find((x) => x.homeAway === 'home');
  const away = c?.competitors.find((x) => x.homeAway === 'away');
  const start = Date.parse(e.date);
  if (!c || !home || !away || Number.isNaN(start)) return null;

  const gameStatus = statusOf(c.status.type);
  const game: SportsGame = {
    id: e.id,
    league,
    start: new Date(start).toISOString(),
    status: gameStatus,
    detail: c.status.type.shortDetail ?? c.status.type.detail ?? '',
    home: teamOf(home),
    away: teamOf(away),
    broadcasts: broadcastsOf(c.broadcasts),
  };
  if (c.neutralSite) game.neutralSite = true;
  const period = c.status.period;
  if (gameStatus !== 'pre' && gameStatus !== 'postponed' && period !== undefined && period >= 1) game.period = period;
  if (gameStatus === 'live' && c.status.displayClock) game.clock = c.status.displayClock;

  const s = c.situation;
  if (SPORTS_LEAGUES[league].football && gameStatus === 'live' && s) {
    if (s.possession === home.team.id) game.possession = 'home';
    else if (s.possession === away.team.id) game.possession = 'away';
    // As for the NFL (src/feed/espn.ts): kickoffs come with down -1, and ESPN raises
    // isRedZone while teams line up for one. Only a real down counts.
    const down = s.down !== undefined && s.down >= 1 && s.down <= 4 ? s.down : undefined;
    if (down !== undefined) {
      const nth = ['1st', '2nd', '3rd', '4th'][down - 1];
      const spot = s.possessionText ? ` at ${s.possessionText}` : '';
      game.downDistance = s.distance !== undefined && s.distance >= 0 ? `${nth} & ${s.distance}${spot}` : `${nth} down${spot}`;
    }
    game.redZone = s.isRedZone === true && down !== undefined;
  }

  const odds = c.odds?.[0];
  if (gameStatus === 'pre' && odds) {
    const line = odds.details?.trim();
    if (line) game.line = line;
    if (odds.overUnder !== undefined) game.overUnder = odds.overUnder;
  }
  const extras = sportsExtras(raw);
  if (extras.venue) game.venue = extras.venue;
  if (extras.note) game.note = extras.note;
  if (extras.leaders) game.leaders = extras.leaders;
  if (gameStatus !== 'pre' && extras.home.periods) game.home.periods = extras.home.periods;
  if (gameStatus !== 'pre' && extras.away.periods) game.away.periods = extras.away.periods;
  return game;
}

/**
 * ESPN's status names seen across sports: STATUS_HALFTIME (basketball, football, soccer's
 * STATUS_HALFTIME too), STATUS_END_PERIOD (an NHL intermission, still on),
 * STATUS_FULL_TIME / STATUS_FINAL_AET / STATUS_FINAL_PEN (soccer), STATUS_POSTPONED,
 * STATUS_SUSPENDED, STATUS_CANCELED, STATUS_DELAYED (state `in` or `pre`).
 */
function statusOf(type: { name: string; state: 'pre' | 'in' | 'post' }): SportsStatus {
  if (/POSTPONED|CANCELED|CANCELLED|SUSPENDED|FORFEIT/.test(type.name) && type.state !== 'in') return 'postponed';
  if (type.state === 'pre') return 'pre';
  if (type.state === 'in') return type.name === 'STATUS_HALFTIME' ? 'half' : 'live';
  return 'final';
}

function teamOf(c: z.infer<typeof competitor>): SportsTeam {
  const t = c.team;
  const displayName = t.displayName ?? t.shortDisplayName ?? t.name ?? t.abbreviation;
  const out: SportsTeam = {
    id: t.id,
    abbr: t.abbreviation,
    name: t.name ?? t.shortDisplayName ?? displayName,
    displayName,
    score: c.score,
  };
  if (t.location) out.location = t.location;
  const rank = c.curatedRank?.current;
  if (rank !== undefined && rank >= 1 && rank <= 25) out.rank = rank;
  const record = c.records?.find((r) => r.type === 'total')?.summary ?? c.records?.[0]?.summary;
  if (record) out.record = record;
  Object.assign(out, teamLook(t));
  return out;
}

function broadcastsOf(list: z.infer<typeof broadcast>[] | undefined): Broadcast[] {
  const out: Broadcast[] = [];
  const seen = new Set<string>();
  for (const b of list ?? []) {
    const market = b.market === 'home' || b.market === 'away' ? b.market : 'national';
    for (const raw of b.names ?? []) {
      const name = raw.trim();
      const key = `${market}|${name.toLowerCase()}`;
      if (!name || seen.has(key)) continue;
      seen.add(key);
      out.push({ name, market });
    }
  }
  return out;
}

export type EspnAnswer = { league: SportsLeagueId; status: number; ms: number; body: unknown } | { league: SportsLeagueId; status?: number; ms: number; error: string };

/** Asks ESPN for a league's scoreboard on every call. */
export class EspnSportsFeed implements SportsFeed {
  readonly #fetch: typeof fetch;
  readonly #timeoutMs: number;
  readonly #now: () => number;
  readonly #log: { warn(details: object, message: string): void } | undefined;
  /** Called with every answer and failure, for `npm run record-sports`. */
  readonly #onAnswer: ((answer: EspnAnswer) => void | Promise<void>) | undefined;
  /** Events skipped in each league's last answer, so a format change is logged once. */
  readonly #skipped = new Map<SportsLeagueId, number>();

  constructor(
    options: {
      fetch?: typeof fetch;
      timeoutMs?: number;
      now?: () => number;
      log?: { warn(details: object, message: string): void };
      onAnswer?: (answer: EspnAnswer) => void | Promise<void>;
    } = {},
  ) {
    this.#fetch = options.fetch ?? fetch;
    this.#timeoutMs = options.timeoutMs ?? 8000;
    this.#now = options.now ?? Date.now;
    this.#log = options.log;
    this.#onAnswer = options.onAnswer;
  }

  /** The games ESPN's scoreboard shows now, or `date`'s (YYYY-MM-DD). */
  async games(league: SportsLeagueId, date?: string): Promise<SportsGame[]> {
    const at = this.#now();
    let res: Response;
    let body: unknown;
    try {
      res = await this.#fetch(scoreboardUrl(league, date), { signal: AbortSignal.timeout(this.#timeoutMs) });
      if (!res.ok) throw Object.assign(new Error(`ESPN's ${league} scoreboard answered HTTP ${res.status}`), { status: res.status });
      body = await res.json();
    } catch (err) {
      const status = (err as { status?: number }).status;
      await this.#onAnswer?.({ league, ms: this.#now() - at, error: (err as Error).message, ...(status ? { status } : {}) });
      throw err;
    }
    await this.#onAnswer?.({ league, status: res.status, ms: this.#now() - at, body });
    const { games, skipped } = normalizeSportsScoreboard(body, league);
    if (skipped > 0 && skipped !== this.#skipped.get(league)) {
      this.#log?.warn({ league, skipped, read: games.length }, "ESPN's scoreboard had games the bridge couldn't read; ESPN may have changed its format");
    }
    this.#skipped.set(league, skipped);
    return games;
  }
}
