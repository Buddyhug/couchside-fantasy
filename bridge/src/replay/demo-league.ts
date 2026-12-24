import type { Game, TeamRef } from '../feed/types.js';
import type { MatchupReader } from '../live/hub.js';
import type { Following } from '../ws/messages.js';
import { YahooApiError } from '../yahoo/api.js';
import type { LeagueSummary } from '../yahoo/leagues.js';
import { isStarter, type ScoreboardMatchup, type ScoreboardTeam, type YahooMatchup, type YahooPlayer } from '../yahoo/matchup.js';
import type { LeagueInfo } from '../yahoo/reader.js';

/**
 * Replay's demo league (`npm run dev -- --replay FILE --demo-league`): a made-up league
 * whose one matchup is played out by a recorded game day, so the TV's overlay can be
 * tried with no Yahoo account (HANDOFF §7, Phase 2).
 *
 * The teams and players are made up. Each player is dealt to a real NFL team playing on
 * the recorded day, and their points follow that team's game as the replay goes:
 * - touchdowns, field goals, extra points and two-point plays as the score moves, each
 *   given to one of the team's made-up players or to nobody of ours;
 * - yards for each red-zone trip, and for each quarter played;
 * - each defense by the points it has allowed, as Yahoo scores defenses.
 * The same recording always plays out the same way, from the start or from `--from`.
 *
 * It stands in for Yahoo where the live hub and GET /leagues read it, and nothing in it
 * calls Yahoo. Its keys use game key 0, which is no Yahoo season, so they can't be a
 * real league's.
 */
export const DEMO_LEAGUE_ID = '0.l.1';

/** Couch Potatoes: the team every device follows. */
export const DEMO_TEAM_ID = `${DEMO_LEAGUE_ID}.t.1`;

/** Taco <Tuesday> & Co, the opponent. Its name has `<`, `>` and `&` in it, as user-written names can. */
export const DEMO_OPPONENT_ID = `${DEMO_LEAGUE_ID}.t.2`;

const LEAGUE = { name: 'Couchside Demo League', scoring: '½-PPR', settings: { receptionPoints: 0.5, superflex: false } };

type Pos = 'QB' | 'RB' | 'WR' | 'TE' | 'K' | 'DEF';

/** A made-up player. A defense goes by its NFL team's name. */
type MadeUp = {
  name?: string;
  pos: Pos;
  slot: string;
  status?: 'IR';
  /** A status only until their game starts, so the TV's starter-out alert can be tried. They play after all. */
  pregame?: 'D';
};

type DemoTeam = { teamId: string; teamName: string; projected: number; players: readonly MadeUp[] };

/**
 * The two teams, in Yahoo's order: starters by slot, then the bench and IR. `projected`
 * is the team's pregame projection, which the bridge splits among the starters the way
 * it does Yahoo's (calc/matchup.ts).
 */
const TEAMS: readonly [DemoTeam, DemoTeam] = [
  {
    teamId: DEMO_TEAM_ID,
    teamName: 'Couch Potatoes',
    projected: 101.3,
    players: [
      { name: 'Rowan Pike', pos: 'QB', slot: 'QB' },
      { name: 'Ellis Grant', pos: 'WR', slot: 'WR' },
      { name: 'Sasha Bloom', pos: 'WR', slot: 'WR' },
      { name: 'Toby Marsh', pos: 'RB', slot: 'RB' },
      { name: 'Jamie Cruz', pos: 'RB', slot: 'RB' },
      { name: 'Dana Holt', pos: 'TE', slot: 'TE' },
      { name: 'Remy Fox', pos: 'WR', slot: 'FLEX', pregame: 'D' },
      { name: 'Kit Ramos', pos: 'K', slot: 'K' },
      { pos: 'DEF', slot: 'DEF' },
      { name: 'Alex Merritt', pos: 'RB', slot: 'BN' },
      { name: 'Parker Snow', pos: 'WR', slot: 'BN' },
      { name: 'Logan Pratt', pos: 'TE', slot: 'BN' },
      { name: 'Shay Dunn', pos: 'RB', slot: 'IR', status: 'IR' },
    ],
  },
  {
    teamId: DEMO_OPPONENT_ID,
    teamName: 'Taco <Tuesday> & Co',
    projected: 97.2,
    players: [
      { name: 'Morgan Vale', pos: 'QB', slot: 'QB' },
      { name: 'Jesse Wolfe', pos: 'WR', slot: 'WR' },
      { name: 'Riley Shore', pos: 'WR', slot: 'WR' },
      { name: 'Cam Bishop', pos: 'RB', slot: 'RB' },
      { name: 'Hayden Price', pos: 'RB', slot: 'RB' },
      { name: 'Blair Nash', pos: 'TE', slot: 'TE' },
      { name: 'Sky Medina', pos: 'RB', slot: 'FLEX' },
      { name: 'Tatum Greer', pos: 'K', slot: 'K' },
      { pos: 'DEF', slot: 'DEF' },
      { name: 'Reese Hollis', pos: 'WR', slot: 'BN' },
      { name: 'Ari Wade', pos: 'RB', slot: 'BN' },
    ],
  },
];

/** Points are kept in hundredths, as Yahoo gives them, so sums don't drift. */
const PASS_TD = 400;
const TD = 600;
const TWO_POINT = 200;
const EXTRA_POINT = 100;
const SAFETY = 200;
/** A red-zone trip: the passer's yards, and those of whoever carried the drive. */
const TRIP_PASSER = 120;
const TRIP_CARRIER = 280;
/** Yards in a quarter, on average: each player gets from half to one and a half times this. */
const QUARTER: Readonly<Record<Pos, number>> = { QB: 240, RB: 180, WR: 160, TE: 100, K: 0, DEF: 0 };
/** How often a skill player is the one who scores or carries a drive, by position. */
const SHARE: Readonly<Partial<Record<Pos, number>>> = { RB: 0.3, WR: 0.25, TE: 0.15 };
/** However many of ours a team has, someone else scores this often. */
const MAX_SHARE = 0.9;
/** Touchdowns that aren't one of ours are passes this often. */
const PASS_RATE = 0.6;

/** A defense's points for what it allowed, as Yahoo scores them by default. */
function allowedPoints(allowed: number): number {
  if (allowed === 0) return 1000;
  if (allowed <= 6) return 700;
  if (allowed <= 13) return 400;
  if (allowed <= 20) return 100;
  if (allowed <= 27) return 0;
  if (allowed <= 34) return -100;
  return -400;
}

/** A made-up player, dealt to an NFL team. */
type Dealt = { id: string; side: 0 | 1; made: MadeUp; name: string; nflTeam: string };

type Side = 'home' | 'away';

/** Where a game stood the last time it was looked at. */
type Seen = {
  score: Record<Side, number>;
  /** Quarters over. */
  quarters: number;
  /** Who was driving inside the 20. */
  driving: Side | undefined;
  /** A side's last score was a touchdown that hasn't had its try yet. */
  untried: Record<Side, boolean>;
};

const SIDES: readonly Side[] = ['away', 'home'];
const DAY_MS = 24 * 3_600_000;

export class DemoLeague implements MatchupReader {
  /** The one matchup, as every device follows it. */
  readonly matchups: readonly Following[] = [{ leagueId: DEMO_LEAGUE_ID, teamId: DEMO_TEAM_ID }];

  /** Both teams' players, once the first scoreboard has dealt them. */
  private players: Dealt[] | undefined;
  /** The games they were dealt to. */
  private dealtGames = new Set<string>();
  private week = 0;
  private season = '';
  /** The week's games and the dealt ones, as last seen: a scoreboard of another week leaves them as they were. */
  private readonly games = new Map<string, Game>();
  private readonly seen = new Map<string, Seen>();
  /** Points so far by player, in hundredths. Defenses are worked out from their games instead. */
  private readonly points = new Map<string, number>();
  private readonly safeties = new Map<string, number>();
  /** How many of each kind of play a team has had, so each one is decided on its own. */
  private readonly plays = new Map<string, number>();

  /**
   * Every scoreboard of the recording, in order, those before `--from` included: the
   * first deals the players to the day's teams, and each one after moves their points
   * by what happened since the one before.
   */
  observe(games: readonly Game[], at: number): void {
    if (!this.players) this.deal(games, at);
    if (!this.players) return;
    for (const game of games) {
      const dealt = this.dealtGames.has(game.id);
      if (dealt || game.week === this.week) this.games.set(game.id, game);
      if (dealt) this.follow(game);
    }
  }

  async leagues(_deviceId: string): Promise<LeagueSummary[]> {
    return [{ leagueId: DEMO_LEAGUE_ID, name: LEAGUE.name, season: this.season, scoring: LEAGUE.scoring, myTeamId: DEMO_TEAM_ID }];
  }

  async league(_deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    if (leagueId !== DEMO_LEAGUE_ID) return undefined;
    return { leagueId, name: LEAGUE.name, season: this.season, scoring: LEAGUE.scoring, myTeamId: DEMO_TEAM_ID, settings: LEAGUE.settings };
  }

  async scoreboard(_deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    const { me, opp } = this.matchup(leagueId, teamId);
    return { ...this.status(), me: board(me), opp: board(opp) };
  }

  async rosters(_deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    const { me, opp } = this.matchup(DEMO_LEAGUE_ID, board.me.teamId);
    return { ...board, me: { ...board.me, roster: me.roster }, opp: { ...board.opp, roster: opp.roster } };
  }

  /** The matchup as it stands, from `teamId`'s side. Throws YahooApiError as Yahoo's reader does. */
  matchup(leagueId: string = DEMO_LEAGUE_ID, teamId: string = DEMO_TEAM_ID): YahooMatchup {
    const mine = TEAMS.findIndex((team) => team.teamId === teamId);
    if (leagueId !== DEMO_LEAGUE_ID || mine === -1) throw new YahooApiError('That team is not in the demo league', 'not_found');
    const players = this.players;
    if (!players) throw new YahooApiError("The replay hasn't come to a scoreboard yet", 'unavailable');
    const team = (side: 0 | 1) => {
      const roster = players.filter((p) => p.side === side).map((p) => this.yahooPlayer(p));
      const points = roster.filter((p) => isStarter(p.slot)).reduce((sum, p) => sum + Math.round(p.points * 100), 0) / 100;
      return { ...TEAMS[side], points, roster };
    };
    const [me, opp] = mine === 0 ? [team(0), team(1)] : [team(1), team(0)];
    return { ...this.status(), me: matchupTeam(me), opp: matchupTeam(opp) };
  }

  /** The week's status, as Yahoo has a matchup's: live from the week's first kickoff to its last game's end. */
  private status(): Pick<ScoreboardMatchup, 'week' | 'status' | 'isPlayoffs'> {
    const week = [...this.games.values()].filter((g) => g.week === this.week);
    const started = week.some((g) => g.status !== 'pre');
    const over = week.length > 0 && week.every((g) => g.status === 'final');
    return { week: this.week, status: over ? 'final' : started ? 'live' : 'pre', isPlayoffs: false };
  }

  private yahooPlayer(p: Dealt): YahooPlayer {
    const points = p.made.pos === 'DEF' ? this.defensePoints(p.nflTeam) : (this.points.get(p.id) ?? 0);
    const status = p.made.status ?? (this.notStarted(p.nflTeam) ? p.made.pregame : undefined);
    return {
      id: p.id,
      name: p.name,
      pos: p.made.pos,
      slot: p.made.slot,
      nflTeam: p.nflTeam,
      points: points / 100,
      ...(status ? { status } : {}),
    };
  }

  private notStarted(team: string): boolean {
    return [...this.games.values()].some((g) => this.dealtGames.has(g.id) && g.status === 'pre' && (g.home.abbr === team || g.away.abbr === team));
  }

  private defensePoints(team: string): number {
    const game = [...this.games.values()].find((g) => this.dealtGames.has(g.id) && (g.home.abbr === team || g.away.abbr === team));
    if (!game || game.status === 'pre') return 0;
    const allowed = game.home.abbr === team ? game.awayScore : game.homeScore;
    return allowedPoints(allowed) + SAFETY * (this.safeties.get(team) ?? 0);
  }

  /**
   * Deals the made-up players to the teams of the recorded day's games, in pairs: the
   * two teams' players in each slot go to the same game, on opposite sides, so they play
   * against each other. Games are taken across kickoff times in turn, so the early, late
   * and night games all have players.
   */
  private deal(games: readonly Game[], at: number): void {
    const order = dealOrder(games, at);
    if (order.length === 0) return;
    const players: Dealt[] = [];
    const seats = Math.max(TEAMS[0].players.length, TEAMS[1].players.length);
    for (let seat = 0; seat < seats; seat++) {
      const index = seat % order.length;
      const game = order[index]!;
      // Which of our teams gets the away side changes from one game to the next, and each
      // time a game comes round again, so both teams have players on both sides.
      const turn = index + Math.floor(seat / order.length);
      const sides: [TeamRef, TeamRef] = turn % 2 === 0 ? [game.away, game.home] : [game.home, game.away];
      for (const side of [0, 1] as const) {
        const made = TEAMS[side].players[seat];
        if (!made) continue;
        const team = sides[side];
        players.push({ id: `0.p.${(side + 1) * 100 + seat + 1}`, side, made, name: made.name ?? team.name, nflTeam: team.abbr });
      }
      this.dealtGames.add(game.id);
    }
    this.players = players;
    this.week = order[0]!.week;
    this.season = seasonOf(order[0]!.kickoff);
  }

  /** What happened in a game since it was last looked at, given to the players in it. */
  private follow(game: Game): void {
    const was = this.seen.get(game.id) ?? { score: { home: 0, away: 0 }, quarters: 0, driving: undefined, untried: { home: false, away: false } };
    const now: Seen = { score: { home: game.homeScore, away: game.awayScore }, quarters: quartersOver(game), driving: undefined, untried: { ...was.untried } };

    for (const side of SIDES) {
      const scored = now.score[side] - was.score[side];
      if (scored > 0) now.untried[side] = this.scored(game, game[side].abbr, scored, was.untried[side]);
    }

    // A drive reaching the red zone. ESPN's flag during kickoffs is already left out (feed/espn.ts).
    if (game.status === 'live' && game.redZone && game.offense) {
      now.driving = game.offense;
      if (was.driving !== game.offense) this.trip(game, game[game.offense].abbr);
    }

    for (let quarter = was.quarters + 1; quarter <= now.quarters; quarter++) {
      for (const side of SIDES) this.quarterPlayed(game, game[side].abbr, quarter);
    }
    this.seen.set(game.id, now);
  }

  /**
   * Points a team scored since the last look, as the plays they most likely were: a
   * touchdown and its try, a field goal, a lone try, or a safety. Returns whether the
   * last play was a touchdown still waiting for its try.
   */
  private scored(game: Game, team: string, points: number, untried: boolean): boolean {
    let rest = points;
    let waiting = untried;
    while (rest > 0) {
      if (rest >= 6) {
        this.touchdown(game, team);
        rest -= 6;
        waiting = true;
        if (rest === 1 || rest >= 7 || rest === 4) {
          this.add(this.kicker(team), EXTRA_POINT);
          rest -= 1;
          waiting = false;
        } else if (rest === 2 || rest === 5) {
          this.twoPoint(game, team);
          rest -= 2;
          waiting = false;
        }
      } else if (rest >= 3) {
        this.fieldGoal(game, team);
        rest -= 3;
        waiting = false;
      } else if (rest === 2 && waiting) {
        this.twoPoint(game, team);
        rest -= 2;
        waiting = false;
      } else if (rest === 2) {
        this.safeties.set(team, (this.safeties.get(team) ?? 0) + 1);
        rest -= 2;
      } else {
        this.add(this.kicker(team), EXTRA_POINT);
        rest -= 1;
        waiting = false;
      }
    }
    return waiting;
  }

  private touchdown(game: Game, team: string): void {
    const n = this.next(team, 'td');
    const scorer = this.pick(game, team, 'td', n);
    const pass = scorer ? scorer.made.pos !== 'RB' : chance(game.id, team, 'pass', n) < PASS_RATE;
    if (scorer) this.add(scorer, TD);
    if (pass) this.add(this.passer(team), PASS_TD);
  }

  private twoPoint(game: Game, team: string): void {
    this.add(this.pick(game, team, 'two', this.next(team, 'two')), TWO_POINT);
  }

  /** Three points, or four or five for a long one. */
  private fieldGoal(game: Game, team: string): void {
    const u = chance(game.id, team, 'fg', this.next(team, 'fg'));
    this.add(this.kicker(team), u < 0.1 ? 500 : u < 0.4 ? 400 : 300);
  }

  private trip(game: Game, team: string): void {
    const n = this.next(team, 'trip');
    this.add(this.passer(team), TRIP_PASSER);
    this.add(this.pick(game, team, 'trip', n), TRIP_CARRIER);
  }

  private quarterPlayed(game: Game, team: string, quarter: number): void {
    for (const p of this.onTeam(team)) {
      const yards = QUARTER[p.made.pos];
      if (yards > 0) this.add(p, Math.round(yards * (0.5 + chance(game.id, p.id, 'quarter', quarter))));
    }
  }

  /** One of the team's players for a play, by how often each position makes it, or nobody of ours. */
  private pick(game: Game, team: string, kind: string, n: number): Dealt | undefined {
    const skill = this.onTeam(team).filter((p) => SHARE[p.made.pos] !== undefined);
    const total = skill.reduce((sum, p) => sum + SHARE[p.made.pos]!, 0);
    const scale = total > MAX_SHARE ? MAX_SHARE / total : 1;
    let u = chance(game.id, team, kind, n);
    for (const p of skill) {
      u -= SHARE[p.made.pos]! * scale;
      if (u < 0) return p;
    }
    return undefined;
  }

  /** The team's made-up players who play, IR left out. */
  private onTeam(team: string): Dealt[] {
    return (this.players ?? []).filter((p) => p.nflTeam === team && p.made.status !== 'IR');
  }

  private passer(team: string): Dealt | undefined {
    return this.onTeam(team).find((p) => p.made.pos === 'QB');
  }

  private kicker(team: string): Dealt | undefined {
    return this.onTeam(team).find((p) => p.made.pos === 'K');
  }

  private add(player: Dealt | undefined, hundredths: number): void {
    if (player) this.points.set(player.id, (this.points.get(player.id) ?? 0) + hundredths);
  }

  /** Counts a team's plays of a kind: 0 for its first. */
  private next(team: string, kind: string): number {
    const key = `${team}|${kind}`;
    const n = this.plays.get(key) ?? 0;
    this.plays.set(key, n + 1);
    return n;
  }
}

/**
 * The games to deal players to: those not over yet that start within a day of the
 * recording's first scoreboard (the recorded day's), taken across kickoff times in
 * turn: the first game of each kickoff time, then the second, and so on.
 */
export function dealOrder(games: readonly Game[], at: number): Game[] {
  const open = games.filter((g) => g.status !== 'final');
  const soon = open.filter((g) => Date.parse(g.kickoff) < at + DAY_MS);
  const pool = soon.length > 0 ? soon : open.length > 0 ? open : [...games];
  const byKickoff = new Map<string, Game[]>();
  for (const game of [...pool].sort((a, b) => a.kickoff.localeCompare(b.kickoff) || a.id.localeCompare(b.id))) {
    const list = byKickoff.get(game.kickoff) ?? [];
    list.push(game);
    byKickoff.set(game.kickoff, list);
  }
  const windows = [...byKickoff.values()];
  const order: Game[] = [];
  for (let round = 0; order.length < pool.length; round++) {
    for (const list of windows) if (list[round]) order.push(list[round]!);
  }
  return order;
}

/** Quarters over: two at halftime, four at the end, overtime or not. */
function quartersOver(game: Game): number {
  switch (game.status) {
    case 'pre':
      return 0;
    case 'half':
      return 2;
    case 'final':
      return 4;
    case 'live':
      return Math.min(4, Math.max(0, (game.quarter ?? 1) - 1));
  }
}

/** An NFL season by a game's kickoff: January's and February's games end the season before. */
function seasonOf(kickoff: string): string {
  const date = new Date(kickoff);
  return String(date.getUTCMonth() < 6 ? date.getUTCFullYear() - 1 : date.getUTCFullYear());
}

function board(team: ScoreboardTeam & { roster: YahooPlayer[] }): ScoreboardTeam {
  const { roster: _roster, ...rest } = team;
  return rest;
}

function matchupTeam(team: DemoTeam & { points: number; roster: YahooPlayer[] }): YahooMatchup['me'] {
  return {
    teamId: team.teamId,
    teamName: team.teamName,
    points: team.points,
    projected: team.projected,
    liveProjected: undefined,
    winProbability: undefined,
    roster: team.roster,
  };
}

/**
 * A number from 0 up to 1 that stands for chance, but is always the same for the same
 * play: FNV-1a over the play's parts, then MurmurHash3's finish to spread the bits.
 */
export function chance(...parts: (string | number)[]): number {
  let h = 0x811c9dc5;
  const text = parts.join('|');
  for (let i = 0; i < text.length; i++) {
    h ^= text.charCodeAt(i);
    h = Math.imul(h, 0x01000193);
  }
  h ^= h >>> 16;
  h = Math.imul(h, 0x85ebca6b);
  h ^= h >>> 13;
  h = Math.imul(h, 0xc2b2ae35);
  h ^= h >>> 16;
  return (h >>> 0) / 2 ** 32;
}
