import { YahooApiError } from './api.js';
import { child, isObject, members, number, resource, text, type Json, type JsonObject } from './json.js';

/** A player on a fantasy roster for one week, as Yahoo has it. */
export type YahooPlayer = {
  /** Yahoo's player key, such as 470.p.40001. */
  id: string;
  name: string;
  /** The player's main position: QB, RB, WR, TE, K, DEF. */
  pos: string;
  /** Where the team plays them this week, as the protocol names it: QB, RB, WR, TE, FLEX, SF, K, DEF, BN, IR. */
  slot: string;
  /** The NFL team, as the game feed abbreviates it, to find the player's game. */
  nflTeam: string;
  /** Fantasy points this week so far. */
  points: number;
  /** The provider's own weekly projection for this player (e.g. ESPN statSourceId=1), when sent. */
  projected?: number;
  /** Yahoo's injury or availability status, such as Q, D, O or IR, when there is one. */
  status?: string;
};

/** One side of a matchup on Yahoo's scoreboard. */
export type ScoreboardTeam = {
  /** Yahoo's team key. */
  teamId: string;
  /** Written by the team's manager: display text only, escaped wherever it's shown. */
  teamName: string;
  points: number;
  /**
   * Yahoo's pregame projection for the team's week: the sum of its starters'
   * projections. It doesn't move as points come in, so during games it can sit below
   * the score (seen in a real league on 13 Dec 2026).
   */
  projected: number;
  /** Yahoo's live projected final, when Yahoo sends one (team_live_projected_points). */
  liveProjected: number | undefined;
  /** 0 to 1, when Yahoo gives one. Yahoo updates it as games go on. */
  winProbability: number | undefined;
};

export type ScoreboardMatchup = {
  week: number;
  status: 'pre' | 'live' | 'final';
  isPlayoffs: boolean;
  /** The team asked about. */
  me: ScoreboardTeam;
  opp: ScoreboardTeam;
};

/** A week's matchup with both rosters: everything the snapshot takes from Yahoo. */
export type YahooMatchup = Omit<ScoreboardMatchup, 'me' | 'opp'> & {
  me: ScoreboardTeam & { roster: YahooPlayer[] };
  opp: ScoreboardTeam & { roster: YahooPlayer[] };
};

/** From league/{key}/scoreboard: the week's matchup of `teamKey`, or null when it plays nobody this week. */
export function parseScoreboard(content: JsonObject, teamKey: string): ScoreboardMatchup | null {
  const scoreboard = resource(resource(content.league).scoreboard);
  for (const matchup of members(child(scoreboard, 'matchups'), 'matchup')) {
    const teams = members(child(matchup, 'teams'), 'team');
    if (!teams.some((t) => text(t.team_key) === teamKey)) continue;

    const week = number(matchup.week) ?? number(scoreboard.week);
    if (week === undefined) throw new YahooApiError("Yahoo's scoreboard has no week", 'unexpected');
    const me = teams.find((t) => text(t.team_key) === teamKey)!;
    const opp = teams.find((t) => text(t.team_key) !== teamKey);
    if (!opp) return null;
    return {
      week,
      status: statusOf(text(matchup.status)),
      isPlayoffs: text(matchup.is_playoffs) === '1',
      me: scoreboardTeam(me, week),
      opp: scoreboardTeam(opp, week),
    };
  }
  return null;
}

/** From team/{key}/roster;week=N/players/stats;type=week;week=N: the team's players and their points that week. */
export function parseRoster(content: JsonObject, week: number): YahooPlayer[] {
  const roster = resource(resource(content.team).roster);
  return members(child(roster, 'players'), 'player').map((player) => {
    const id = text(player.player_key);
    const name = isObject(player.name) ? text(player.name.full) : text(player.name);
    if (!id || !name) throw new YahooApiError('A player on a Yahoo roster has no key or name', 'unexpected');
    const status = text(player.status);
    return {
      id,
      name,
      pos: text(player.primary_position) ?? text(player.display_position) ?? '',
      slot: slotOf(text(resource(player.selected_position).position) ?? 'BN'),
      nflTeam: nflTeamOf(text(player.editorial_team_abbr) ?? ''),
      points: weekTotal(player.player_points, week) ?? 0,
      ...(status ? { status } : {}),
    };
  });
}

/** Slots whose players count toward the team's score. */
export function isStarter(slot: string): boolean {
  return slot !== 'BN' && slot !== 'IR';
}

const FLEX = new Set(['W/R/T', 'W/R', 'W/T', 'R/T']);

/** Yahoo's roster position as the protocol's slot: W/R/T and its kin are FLEX, Q/W/R/T is SF. */
export function slotOf(position: string): string {
  if (FLEX.has(position)) return 'FLEX';
  if (position === 'Q/W/R/T') return 'SF';
  return position;
}

/** Where Yahoo's abbreviation, once in capitals, still differs from the game feed's (ESPN's). */
const FEED_ABBR: Readonly<Record<string, string>> = { WAS: 'WSH' };

/** An NFL team as the game feed abbreviates it. Yahoo writes some in its own case, such as "Phi". */
export function nflTeamOf(abbr: string): string {
  const upper = abbr.toUpperCase();
  return FEED_ABBR[upper] ?? upper;
}

function scoreboardTeam(team: JsonObject, week: number): ScoreboardTeam {
  const teamId = text(team.team_key);
  const teamName = text(team.name);
  if (!teamId || !teamName) throw new YahooApiError("A team on Yahoo's scoreboard has no key or name", 'unexpected');
  return {
    teamId,
    teamName,
    points: weekTotal(team.team_points, week) ?? 0,
    projected: weekTotal(team.team_projected_points, week) ?? 0,
    liveProjected: weekTotal(team.team_live_projected_points, week),
    winProbability: number(team.win_probability),
  };
}

/**
 * A points total for the week asked about. Anything else, such as a season's total, is
 * refused loudly rather than shown as the week's.
 */
function weekTotal(points: Json | undefined, week: number): number | undefined {
  if (!isObject(points)) return undefined;
  const coverage = text(points.coverage_type);
  const forWeek = number(points.week);
  if ((coverage !== undefined && coverage !== 'week') || (forWeek !== undefined && forWeek !== week)) {
    const sent = [coverage, forWeek].filter((part) => part !== undefined).join(' ');
    throw new YahooApiError(`Yahoo sent ${sent}'s points where week ${week}'s were asked for`, 'unexpected');
  }
  return number(points.total);
}

/** Yahoo's matchup status: preevent, midevent, postevent. Anything new counts as live, so it's still read. */
function statusOf(status: string | undefined): ScoreboardMatchup['status'] {
  if (status === 'preevent') return 'pre';
  if (status === 'postevent') return 'final';
  return 'live';
}
