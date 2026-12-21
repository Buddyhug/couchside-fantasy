import { z } from 'zod';
import { sportsExtras } from '../sports/extras.js';
import type { Game, GameFeed, GameStatus, TeamRef } from './types.js';

/**
 * ESPN's public NFL scoreboard: this week's games with score, clock, down and distance.
 * It's unofficial and can change without notice (HANDOFF 4.1), so everything that knows
 * ESPN's format lives in this file. Parsing is lenient: a game that doesn't fit is
 * skipped and counted, and fields the bridge doesn't use are ignored.
 */
export const ESPN_SCOREBOARD_URL = 'https://site.api.espn.com/apis/site/v2/sports/football/nfl/scoreboard';

/** Recordings name the source of each answer. */
export const ESPN_SCOREBOARD_SOURCE = 'espn.scoreboard';

const week = z.object({ number: z.number() });

const team = z.object({
  id: z.string(),
  abbreviation: z.string(),
  shortDisplayName: z.string().optional(),
  name: z.string().optional(),
});

const competitor = z.object({
  homeAway: z.enum(['home', 'away']),
  // ESPN sends scores as strings ("14"), and leaves them out before kickoff.
  score: z.coerce.number().int().nonnegative().catch(0),
  team,
});

const status = z.object({
  displayClock: z.string().optional(),
  period: z.number().optional(),
  type: z.object({ name: z.string(), state: z.enum(['pre', 'in', 'post']) }),
});

const situation = z.object({
  down: z.number().optional(),
  distance: z.number().optional(),
  // The ball's spot, like "MIN 49". ESPN also sends `yardLine`, a bare 0–100 number.
  possessionText: z.string().optional(),
  isRedZone: z.boolean().optional(),
  // The team id with the ball.
  possession: z.string().optional(),
});

const event = z.object({
  id: z.string(),
  date: z.string(),
  week: week.optional(),
  competitions: z
    .array(
      z.object({
        competitors: z.array(competitor),
        status,
        situation: situation.optional(),
        // The sportsbook line ESPN shows before kickoff. Every field is optional: it's a bonus, never a reason to skip a game.
        odds: z
          .array(z.object({ details: z.string().optional(), overUnder: z.number().optional() }))
          .optional()
          .catch(undefined),
      }),
    )
    .min(1),
});

const scoreboard = z.object({
  week: week.optional(),
  events: z.array(z.unknown()),
});

type EspnEvent = z.infer<typeof event>;

export type EspnScoreboard = {
  games: Game[];
  /** Events that didn't parse. More than zero means ESPN changed something. */
  skipped: number;
};

/** Turns one scoreboard answer into games. Throws only when the answer has no events list at all. */
export function normalizeEspnScoreboard(body: unknown): EspnScoreboard {
  const board = scoreboard.safeParse(body);
  if (!board.success) throw new Error('ESPN scoreboard: the answer has no events list');

  const games: Game[] = [];
  let skipped = 0;
  for (const raw of board.data.events) {
    const parsed = event.safeParse(raw);
    const game = parsed.success ? toGame(parsed.data, board.data.week?.number) : null;
    if (game) games.push({ ...game, extras: sportsExtras(raw) });
    else skipped++;
  }
  return { games, skipped };
}

function toGame(e: EspnEvent, boardWeek: number | undefined): Game | null {
  const c = e.competitions[0];
  const home = c?.competitors.find((x) => x.homeAway === 'home');
  const away = c?.competitors.find((x) => x.homeAway === 'away');
  const kickoff = Date.parse(e.date);
  const weekNumber = e.week?.number ?? boardWeek;
  if (!c || !home || !away || Number.isNaN(kickoff) || weekNumber === undefined) return null;

  const gameStatus = statusOf(c.status.type);
  const game: Game = {
    id: e.id,
    week: weekNumber,
    kickoff: new Date(kickoff).toISOString(),
    home: teamRef(home.team),
    away: teamRef(away.team),
    status: gameStatus,
    redZone: false,
    homeScore: home.score,
    awayScore: away.score,
  };

  // The line, only while the game hasn't started: once it's on, the score matters.
  const odds = c.odds?.[0];
  if (gameStatus === 'pre' && odds) {
    const line = odds.details?.trim();
    if (line) game.line = line;
    if (odds.overUnder !== undefined) game.overUnder = odds.overUnder;
  }

  const period = c.status.period;
  if (gameStatus !== 'pre' && period !== undefined && period >= 1) game.quarter = period;

  const s = c.situation;
  if (gameStatus === 'live') {
    if (c.status.displayClock) game.clock = c.status.displayClock;
    if (s?.possession === home.team.id) game.offense = 'home';
    else if (s?.possession === away.team.id) game.offense = 'away';
    // Kickoffs and extra points come with down -1 and no distance.
    if (s?.down !== undefined && s.down >= 1 && s.down <= 4) {
      game.down = s.down;
      if (s.distance !== undefined && s.distance >= 0) game.distance = s.distance;
    }
    if (s?.possessionText) game.yardLine = s.possessionText;
    // ESPN also raises isRedZone while teams line up for a kickoff (down -1, ball at
    // the 35), seen live on 10 Dec 2026. Only a real down counts as a red-zone trip.
    game.redZone = s?.isRedZone === true && game.down !== undefined;
  }
  return game;
}

function statusOf(type: { name: string; state: 'pre' | 'in' | 'post' }): GameStatus {
  if (type.state === 'pre') return 'pre';
  if (type.state === 'in') return type.name === 'STATUS_HALFTIME' ? 'half' : 'live';
  // A postponed game is listed as over, but it hasn't been played yet.
  return type.name === 'STATUS_POSTPONED' ? 'pre' : 'final';
}

function teamRef(t: z.infer<typeof team>): TeamRef {
  return { abbr: t.abbreviation, name: t.shortDisplayName ?? t.name ?? t.abbreviation };
}

/** Asks ESPN for the scoreboard on every call. Replay mode stands in for it on weekdays. */
export class EspnGameFeed implements GameFeed {
  readonly #fetch: typeof fetch;
  readonly #timeoutMs: number;
  readonly #log: { warn(details: object, message: string): void } | undefined;
  /** Events skipped in the last answer, so a change in ESPN's format is logged once, not every 8 seconds. */
  #skipped = 0;

  constructor(options: { fetch?: typeof fetch; timeoutMs?: number; log?: { warn(details: object, message: string): void } } = {}) {
    this.#fetch = options.fetch ?? fetch;
    this.#timeoutMs = options.timeoutMs ?? 8000;
    this.#log = options.log;
  }

  async games(): Promise<Game[]> {
    const res = await this.#fetch(ESPN_SCOREBOARD_URL, { signal: AbortSignal.timeout(this.#timeoutMs) });
    if (!res.ok) throw new Error(`ESPN scoreboard answered HTTP ${res.status}`);
    const { games, skipped } = normalizeEspnScoreboard(await res.json());
    if (skipped > 0 && skipped !== this.#skipped) {
      this.#log?.warn({ skipped, read: games.length }, "ESPN's scoreboard had games the bridge couldn't read; ESPN may have changed its format");
    }
    this.#skipped = skipped;
    return games;
  }
}
