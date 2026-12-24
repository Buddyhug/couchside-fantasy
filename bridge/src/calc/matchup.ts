import { worseInjury } from '../sleeper/injury.js';
import type { Game } from '../feed/types.js';
import { gameOf, hasWeek } from '../match/players.js';
import { isStarter, type YahooMatchup, type YahooPlayer } from '../yahoo/matchup.js';
import type { FantasyPlayer, Matchup, MatchupTeam, PlayerState, WinPoint } from './types.js';

export type MatchupInputs = {
  yahoo: YahooMatchup;
  league: { name: string; scoring: string };
  /** The game feed's games, of whatever week it has. */
  games: readonly Game[];
  /** Full-game projections by Yahoo player key, from a projection source. None by default. */
  projections?: ReadonlyMap<string, number>;
  winHistory?: readonly WinPoint[];
  /** One ID per player across leagues (HANDOFF 4.11, match/crosswalk.ts), sent as `pid`. None by default. */
  playerId?: (player: YahooPlayer) => string | undefined;
  /** Sleeper's public injury status for a player, given their shared ID when known. The more serious of it and the league's own is sent. */
  injury?: (player: YahooPlayer, pid: string | undefined) => string | undefined;
};

type Side = YahooMatchup['me'];
type Placed = { player: YahooPlayer; game: Game | undefined; state: PlayerState };

const NONE: ReadonlyMap<string, number> = new Map();

/**
 * The matchup the TV shows (docs/bridge-api.md), from Yahoo's matchup, the game feed
 * and, once there is one, a source of player projections (HANDOFF 4.6 and §10,
 * question 7).
 *
 * Projected finals: with a projection for every starter still to play, each starter's
 * remaining projection is worked out as in HANDOFF 4.6 and added to the team's points.
 * Without, Yahoo's live projected final is used when Yahoo sends one. Otherwise Yahoo's
 * pregame team projection, which doesn't move during games, is split among the
 * starters by position and goes through the same steps, so a finished game adds
 * nothing and a game in progress adds what's left of its share as the clock runs down.
 *
 * Win chance: by the score once nobody has a game left, else Yahoo's win probability,
 * else HANDOFF 4.6's formula.
 */
export function buildMatchup({ yahoo, league, games, projections = NONE, winHistory = [], playerId, injury }: MatchupInputs): Matchup {
  const known = hasWeek(games, yahoo.week);
  const place = (side: Side): Placed[] =>
    side.roster.map((player) => {
      const game = known ? gameOf(games, player.nflTeam, yahoo.week) : undefined;
      const state = known ? playerState(player, game) : stateWithoutGames(yahoo.status, games.length === 0);
      return { player, game, state };
    });
  const mine = place(yahoo.me);
  const theirs = place(yahoo.opp);

  const toPlay = [...mine, ...theirs].filter(({ player, state }) => isStarter(player.slot) && isPlaying(state));
  const decided = yahoo.status === 'final' || toPlay.length === 0;
  const perPlayer = projections.size > 0 && toPlay.every(({ player }) => projections.has(player.id));

  const me = team(yahoo.me, mine, perPlayer ? projections : shareOut(yahoo.me), perPlayer, decided, playerId, injury);
  const opp = team(yahoo.opp, theirs, perPlayer ? projections : shareOut(yahoo.opp), perPlayer, decided, playerId, injury);
  const myPoints = yahoo.me.points;
  const yahooChance = yahoo.me.winProbability ?? (yahoo.opp.winProbability === undefined ? undefined : 1 - yahoo.opp.winProbability);

  let winChance: number;
  if (decided) winChance = byScore(myPoints, yahoo.opp.points);
  else if (yahooChance !== undefined) winChance = Math.round(Math.min(1, Math.max(0, yahooChance)) * 100);
  else winChance = formulaChance(me.final, opp.final, [...me.left.values(), ...opp.left.values()]);

  return {
    week: yahoo.week,
    status: yahoo.status,
    isPlayoffs: yahoo.isPlayoffs,
    leagueName: league.name,
    scoring: league.scoring,
    me: me.team,
    opp: opp.team,
    winChance,
    need: round1(Math.max(0, opp.final - myPoints)),
    myRemaining: round1(Math.max(0, me.final - myPoints)),
    playerProjections: perPlayer,
    countingOn: perPlayer ? top(me.left) : [],
    rootAgainst: perPlayer ? top(opp.left) : [],
    winHistory: [...winHistory],
  };
}

/** One side: its roster with each player's state and game, and its projected final. */
function team(
  side: Side,
  placed: readonly Placed[],
  projected: ReadonlyMap<string, number>,
  perPlayer: boolean,
  decided: boolean,
  playerId?: MatchupInputs['playerId'],
  injury?: MatchupInputs['injury'],
) {
  const left = new Map<string, number>();
  const roster = placed.map(({ player, game, state }): FantasyPlayer => {
    const projection = projected.get(player.id);
    const rest = projection === undefined ? undefined : remaining(projection, player.points, state, game);
    if (rest !== undefined && isStarter(player.slot)) left.set(player.id, rest);
    const pid = playerId?.(player);
    const status = worseInjury(player.status, injury?.(player, pid));
    return {
      id: player.id,
      ...(pid ? { pid } : {}),
      name: player.name,
      pos: player.pos,
      slot: player.slot,
      nflTeam: player.nflTeam,
      ...(game ? { gameId: game.id } : {}),
      points: round1(player.points),
      projected: perPlayer && projection !== undefined ? round1(projection) : null,
      remaining: perPlayer && rest !== undefined ? round1(rest) : null,
      ...(status ? { injuryStatus: status } : {}),
      state,
    };
  });

  const stillToPlay = placed.some(({ player, state }) => isStarter(player.slot) && isPlaying(state));
  let final: number;
  if (decided || !stillToPlay) final = side.points;
  else if (!perPlayer && side.liveProjected !== undefined) final = Math.max(side.points, side.liveProjected);
  else final = side.points + sum(left.values());

  const out: MatchupTeam = { teamId: side.teamId, teamName: side.teamName, points: round1(side.points), projectedFinal: round1(final), roster };
  return { team: out, left, final };
}

/** Where a player's game stands, from the feed. Players on a team with no game this week are on a bye. */
export function playerState(player: Pick<YahooPlayer, 'nflTeam' | 'pos'>, game: Game | undefined): PlayerState {
  if (!game) return 'bye';
  switch (game.status) {
    case 'pre':
      return 'pre';
    case 'final':
      return 'final';
    case 'half':
      return 'live';
    case 'live': {
      const hasBall = game.offense !== undefined && game[game.offense].abbr === player.nflTeam;
      // A defense's red zone is the other team's chance to score, so it stays plain live.
      return game.redZone && hasBall && player.pos !== 'DEF' ? 'redzone' : 'live';
    }
  }
}

/**
 * A player's state when the feed hasn't got the matchup's week. With no games at all
 * (the feed hasn't answered), a live matchup's players count as playing. With another
 * week's games, the feed has moved on from this one, so its games are over.
 */
function stateWithoutGames(status: YahooMatchup['status'], noGames: boolean): PlayerState {
  if (status === 'pre') return 'pre';
  if (status === 'live' && noGames) return 'live';
  return 'final';
}

function isPlaying(state: PlayerState): boolean {
  return state === 'pre' || state === 'live' || state === 'redzone';
}

/**
 * Points a player is still expected to add (HANDOFF 4.6): the whole projection before
 * kickoff, none once the game is over, and in between what's left of the projection
 * times the share of the game still to play.
 */
export function remaining(projected: number, points: number, state: PlayerState, game: Game | undefined): number {
  switch (state) {
    case 'pre':
      return Math.max(0, projected);
    case 'final':
    case 'bye':
      return 0;
    case 'live':
    case 'redzone':
      return Math.max(0, projected - points) * fractionLeft(game);
  }
}

const QUARTER_MINUTES = 15;

/**
 * The share of a game still to play, from its quarter and clock: 1 before kickoff, 0.5
 * at halftime, 0 once it's over. Overtime counts as the sliver it is. A live game the
 * feed doesn't have counts as half played, as the mockup did.
 */
export function fractionLeft(game: Game | undefined): number {
  if (!game) return 0.5;
  switch (game.status) {
    case 'pre':
      return 1;
    case 'final':
      return 0;
    case 'half':
      return 0.5;
    case 'live': {
      const quarter = game.quarter ?? 1;
      const minutes = Math.min(QUARTER_MINUTES, clockMinutes(game.clock) ?? QUARTER_MINUTES / 2);
      if (quarter > 4) return minutes / 60;
      return Math.min(1, Math.max(0, ((4 - quarter) * QUARTER_MINUTES + minutes) / 60));
    }
  }
}

/** A game clock in minutes: "8:41" → 8.68, and "38.0", as some feeds show the last minute, → 0.63. */
export function clockMinutes(clock: string | undefined): number | undefined {
  const mmss = /^(\d{1,2}):(\d{2})(?:\.\d+)?$/.exec(clock ?? '');
  if (mmss) return Number(mmss[1]) + Number(mmss[2]) / 60;
  const seconds = /^\d{1,2}(?:\.\d+)?$/.exec(clock ?? '');
  return seconds ? Number(seconds[0]) / 60 : undefined;
}

/**
 * A starter's typical weekly points at each position, used only to split a team's
 * projection among its starters until player projections come from a source.
 */
const POSITION_WEIGHT: Readonly<Record<string, number>> = { QB: 18, RB: 12, WR: 12, TE: 9, K: 8, DEF: 7 };
const OTHER_WEIGHT = 10;
/** Yahoo's statuses for a player who won't play: out, injured reserve, not active, suspended, and the like. */
const NOT_PLAYING = new Set(['O', 'IR', 'IR-R', 'IR-LT', 'IR-NFI', 'NA', 'SUSP', 'PUP-P', 'PUP-R', 'NFI-P', 'NFI-R']);

/**
 * Yahoo's pregame projection for a team, split among its starters by position. Yahoo
 * projects each player, but its API gives only their sum, so this is an estimate:
 * good enough to tell a finished game from one still to come, not shown per player.
 */
export function shareOut(side: Pick<Side, 'projected' | 'roster'>): Map<string, number> {
  const starters = side.roster.filter((p) => isStarter(p.slot));
  const weights = starters.map((p) => (p.status !== undefined && NOT_PLAYING.has(p.status) ? 0 : (POSITION_WEIGHT[p.pos] ?? OTHER_WEIGHT)));
  const total = weights.reduce((a, b) => a + b, 0);
  return new Map(starters.map((p, i) => [p.id, total > 0 ? (side.projected * weights[i]!) / total : 0]));
}

/** HANDOFF 4.6's win chance: Φ((myFinal − oppFinal) / σ), σ² summing (0.75 × remaining)² over every starter with points to come. */
function formulaChance(myFinal: number, oppFinal: number, remainingPoints: readonly number[]): number {
  const sigma = Math.sqrt(remainingPoints.reduce((s, r) => s + (0.75 * r) ** 2, 0));
  if (sigma === 0) return byScore(myFinal, oppFinal);
  return Math.round(phi((myFinal - oppFinal) / sigma) * 100);
}

function byScore(mine: number, theirs: number): number {
  if (mine === theirs) return 50;
  return mine > theirs ? 100 : 0;
}

/** The standard normal distribution function, by Abramowitz and Stegun 7.1.26 (off by less than 1.5e-7). */
export function phi(z: number): number {
  const x = Math.abs(z) / Math.SQRT2;
  const t = 1 / (1 + 0.3275911 * x);
  const poly = ((((1.061405429 * t - 1.453152027) * t + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t;
  const erf = 1 - poly * Math.exp(-x * x);
  return z >= 0 ? (1 + erf) / 2 : (1 - erf) / 2;
}

/** The ids of the four starters with the most still to come, as the mockup's "Counting on" picks them. */
function top(left: ReadonlyMap<string, number>): string[] {
  return [...left.entries()]
    .filter(([, points]) => points > 0.5)
    .sort(([a, x], [b, y]) => y - x || (a < b ? -1 : 1))
    .slice(0, 4)
    .map(([id]) => id);
}

function sum(values: Iterable<number>): number {
  let total = 0;
  for (const v of values) total += v;
  return total;
}

/** Points go out with one decimal (docs/bridge-api.md). */
export function round1(points: number): number {
  // The nudge keeps 85.85, stored as 85.8499…, from rounding down.
  return Math.round(points * 10 + 1e-9) / 10 || 0;
}
