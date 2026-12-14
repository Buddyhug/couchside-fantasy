import { LEAGUE_KEY, TEAM_KEY, YahooApiError, type YahooReads } from './api.js';
import { leagueKeyOf, parseLeagues, parseMyTeams, parseSettings, scoringLabel, type LeagueSettings, type LeagueSummary } from './leagues.js';
import { parseRoster, parseScoreboard, type ScoreboardMatchup, type YahooMatchup } from './matchup.js';

/** A league as GET /leagues gives it, with the settings its scoring label came from. */
export type LeagueInfo = LeagueSummary & { settings: LeagueSettings };

/** Where a league's settings are, under YAHOO_API_URL, with its name and season first. */
export function settingsPath(leagueId: string): string {
  return `league/${leagueId}/settings`;
}

/** Where a league's scoreboard is. */
export function scoreboardPath(leagueId: string): string {
  return `league/${leagueId}/scoreboard`;
}

/** Where a team's roster for a week is, with each player's points that week. */
export function rosterPath(teamId: string, week: number): string {
  return `team/${teamId}/roster;week=${week}/players/stats;type=week;week=${week}`;
}

/** How long a device's league list is kept before Yahoo is asked again. Leagues change rarely. */
export const LEAGUES_CACHE_MS = 10 * 60_000;

export type YahooLeaguesDeps = {
  /** Yahoo itself, or a replay's recorded answers. */
  api: YahooReads;
  now: () => number;
  /** Tests shorten it, and a replay sets 0 to follow the recording. */
  cacheMs?: number;
};

/**
 * What the bridge reads from Yahoo for a device: its leagues, and the week's matchup
 * of the team it follows. Read only; nothing is ever changed in Yahoo.
 */
export class YahooLeagues {
  private readonly cache = new Map<string, { at: number; leagues: Promise<LeagueInfo[]> }>();

  constructor(private readonly deps: YahooLeaguesDeps) {}

  /**
   * The leagues this season in which the device's Yahoo account has a team. Kept for
   * 10 minutes, and asked for once however many callers wait. Throws YahooApiError.
   */
  async leagues(deviceId: string): Promise<LeagueSummary[]> {
    return (await this.leagueInfos(deviceId)).map(({ settings: _settings, ...summary }) => summary);
  }

  /** One of the device's leagues, with its settings, or undefined when its account has no team there. Throws YahooApiError. */
  async league(deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    return (await this.leagueInfos(deviceId)).find((league) => league.leagueId === leagueId);
  }

  private leagueInfos(deviceId: string): Promise<LeagueInfo[]> {
    const { now, cacheMs = LEAGUES_CACHE_MS } = this.deps;
    const cached = this.cache.get(deviceId);
    if (cached && now() - cached.at < cacheMs) return cached.leagues;

    const leagues = this.readLeagues(deviceId);
    this.cache.set(deviceId, { at: now(), leagues });
    // A failure isn't kept: the next caller asks Yahoo again.
    leagues.catch(() => {
      if (this.cache.get(deviceId)?.leagues === leagues) this.cache.delete(deviceId);
    });
    return leagues;
  }

  /**
   * The current week's matchup of `teamId`, with both rosters and their points, or null
   * when the team plays nobody this week, as after it's out of the playoffs. Three
   * requests: the league's scoreboard, then the two rosters. Throws YahooApiError.
   */
  async matchup(deviceId: string, leagueId: string, teamId: string): Promise<YahooMatchup | null> {
    const board = await this.scoreboard(deviceId, leagueId, teamId);
    return board ? this.rosters(deviceId, board) : null;
  }

  /**
   * The team's matchup on the league's scoreboard this week, without rosters: one
   * request. Null when the team plays nobody this week. Throws YahooApiError.
   */
  async scoreboard(deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    if (!LEAGUE_KEY.test(leagueId) || !TEAM_KEY.test(teamId) || leagueKeyOf(teamId) !== leagueId) {
      throw new YahooApiError('That team is not in that league', 'not_found');
    }
    return parseScoreboard(await this.deps.api.get(deviceId, scoreboardPath(leagueId)), teamId);
  }

  /** Both rosters of a scoreboard matchup, with their points for its week: two requests. Throws YahooApiError. */
  async rosters(deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    const { week } = board;
    const roster = async (team: string) => parseRoster(await this.deps.api.get(deviceId, rosterPath(team, week)), week);
    const [mine, theirs] = await Promise.all([roster(board.me.teamId), roster(board.opp.teamId)]);
    return { ...board, me: { ...board.me, roster: mine }, opp: { ...board.opp, roster: theirs } };
  }

  private async readLeagues(deviceId: string): Promise<LeagueInfo[]> {
    const { api } = this.deps;
    const [leagues, myTeams] = await Promise.all([
      api.get(deviceId, 'users;use_login=1/games;game_keys=nfl/leagues').then(parseLeagues),
      api.get(deviceId, 'users;use_login=1/games;game_keys=nfl/teams').then(parseMyTeams),
    ]);
    return Promise.all(
      leagues.flatMap((league) => {
        const myTeamId = myTeams.get(league.leagueKey);
        if (!myTeamId) return [];
        return [
          (async (): Promise<LeagueInfo> => {
            const settings = parseSettings(await api.get(deviceId, settingsPath(league.leagueKey)));
            return { leagueId: league.leagueKey, name: league.name, season: league.season, scoring: scoringLabel(settings), myTeamId, settings };
          })(),
        ];
      }),
    );
  }
}
