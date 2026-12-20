import type { Fetch } from '../yahoo/oauth.js';

/** ESPN's fantasy API for league reads. Public leagues answer without cookies. */
export const ESPN_FANTASY_API_URL = 'https://lm-api-reads.fantasy.espn.com/apis/v3/games/ffl';

/**
 * Why ESPN gave no league:
 * - `private`: the league isn't viewable without signing in (ESPN answers 401). Private
 *   leagues need the `espn_s2`/`SWID` cookies, which the bridge doesn't take yet.
 * - `not_found`: no such league this season (404).
 * - `unavailable`: ESPN is out or asked the bridge to slow down (429, 5xx, no answer).
 * - `unexpected`: an answer the bridge can't read.
 */
export type EspnFailure = 'private' | 'not_found' | 'unavailable' | 'unexpected';

export class EspnApiError extends Error {
  constructor(
    message: string,
    readonly reason: EspnFailure,
    readonly status?: number,
  ) {
    super(message);
    this.name = 'EspnApiError';
  }
}

export type EspnMember = { id: string; displayName?: string; firstName?: string; lastName?: string };

export type EspnTeam = {
  id: number;
  /** Since 2024 ESPN sends one name; before that, `location` + `nickname`. */
  name?: string;
  location?: string;
  nickname?: string;
  abbrev?: string;
  owners?: string[];
  primaryOwner?: string;
};

export type EspnStat = {
  appliedTotal?: number;
  scoringPeriodId?: number;
  seasonId?: number;
  /** 0: what happened, 1: ESPN's projection. */
  statSourceId?: number;
  /** 1: one scoring period (an NFL week). */
  statSplitTypeId?: number;
};

export type EspnPlayer = {
  id: number;
  fullName?: string;
  firstName?: string;
  lastName?: string;
  defaultPositionId?: number;
  proTeamId?: number;
  injuryStatus?: string;
  injured?: boolean;
  stats?: EspnStat[];
};

export type EspnRosterEntry = {
  playerId: number;
  lineupSlotId: number;
  injuryStatus?: string;
  playerPoolEntry?: { appliedStatTotal?: number; player?: EspnPlayer };
};

export type EspnMatchupSide = {
  teamId: number;
  totalPoints?: number;
  /** Sent during games by the mScoreboard view, with the live projection. */
  totalPointsLive?: number;
  totalProjectedPointsLive?: number;
  rosterForCurrentScoringPeriod?: { appliedStatTotal?: number; entries?: EspnRosterEntry[] };
};

export type EspnScheduleEntry = {
  id: number;
  matchupPeriodId: number;
  /** `NONE` in the regular season; set in the playoffs and consolation games. */
  playoffTierType?: string;
  /** `UNDECIDED` until the matchup ends, then `HOME`, `AWAY` or `TIE`. */
  winner?: string;
  home?: EspnMatchupSide;
  away?: EspnMatchupSide;
};

export type EspnStatus = {
  currentMatchupPeriod?: number;
  finalScoringPeriod?: number;
  firstScoringPeriod?: number;
  latestScoringPeriod?: number;
  isActive?: boolean;
};

export type EspnLeague = {
  id: number;
  seasonId: number;
  /** The current scoring period: the NFL week. */
  scoringPeriodId?: number;
  status?: EspnStatus;
  members?: EspnMember[];
  teams?: EspnTeam[];
  schedule?: EspnScheduleEntry[];
  settings?: {
    name?: string;
    rosterSettings?: { lineupSlotCounts?: Record<string, number> };
    scheduleSettings?: { matchupPeriodCount?: number; matchupPeriods?: Record<string, number[]> };
    scoringSettings?: { scoringItems?: { statId: number; points?: number }[] };
  };
};

/**
 * Read-only client for ESPN's fantasy football API, for public leagues (HANDOFF 4.11).
 * It only ever sends GETs: the bridge never changes anything on ESPN.
 */
export class EspnFantasyApi {
  constructor(
    private readonly fetch: Fetch = globalThis.fetch,
    private readonly baseUrl: string = ESPN_FANTASY_API_URL,
  ) {}

  /** The league's name, teams, managers and settings. */
  league(season: string, leagueId: string): Promise<EspnLeague> {
    return this.get(season, leagueId, [
      ['view', 'mTeam'],
      ['view', 'mSettings'],
    ]);
  }

  /**
   * One matchup period's matchups with both rosters and their points for one NFL week: what
   * ESPN's own matchup page reads (mMatchupScore + mScoreboard).
   */
  boxscores(season: string, leagueId: string, scoringPeriodId: number, matchupPeriodId: number): Promise<EspnLeague> {
    const filter = { schedule: { filterMatchupPeriodIds: { value: [matchupPeriodId] } } };
    return this.get(
      season,
      leagueId,
      [
        ['view', 'mMatchupScore'],
        ['view', 'mScoreboard'],
        ['scoringPeriodId', String(scoringPeriodId)],
      ],
      { 'x-fantasy-filter': JSON.stringify(filter) },
    );
  }

  private async get(season: string, leagueId: string, query: [string, string][], headers: Record<string, string> = {}): Promise<EspnLeague> {
    if (!/^\d+$/.test(season) || !/^\d+$/.test(leagueId)) throw new EspnApiError('Not an ESPN league ID.', 'not_found');
    const params = new URLSearchParams(query);
    const url = `${this.baseUrl}/seasons/${season}/segments/0/leagues/${leagueId}?${params.toString()}`;
    let res: Response;
    try {
      res = await this.fetch(url, { headers: { Accept: 'application/json', ...headers } });
    } catch (err) {
      throw new EspnApiError(`ESPN gave no answer: ${String(err)}`, 'unavailable');
    }
    if (res.status === 401 || res.status === 403) throw new EspnApiError('This ESPN league is private.', 'private', res.status);
    if (res.status === 404) throw new EspnApiError('ESPN has no league with that ID this season.', 'not_found', res.status);
    if (res.status === 429 || res.status >= 500) throw new EspnApiError(`ESPN answered HTTP ${res.status}`, 'unavailable', res.status);
    if (!res.ok) throw new EspnApiError(`ESPN answered HTTP ${res.status}`, 'unexpected', res.status);
    let body: unknown;
    try {
      body = await res.json();
    } catch {
      throw new EspnApiError("ESPN's answer wasn't JSON.", 'unexpected', res.status);
    }
    // ESPN answers some lookups with an array of one league.
    const league = Array.isArray(body) ? body[0] : body;
    if (!league || typeof league !== 'object' || typeof (league as EspnLeague).id !== 'number') {
      throw new EspnApiError("ESPN's answer has no league in it.", 'unexpected', res.status);
    }
    return league as EspnLeague;
  }
}
