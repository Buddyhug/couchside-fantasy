import { LEAGUE_KEY, TEAM_KEY, YahooApiError, type YahooApi } from './api.js';
import { leagueKeyOf, parseLeagues, parseMyTeams, parseSettings, scoringLabel, type LeagueSummary } from './leagues.js';
import { parseRoster, parseScoreboard, type YahooMatchup } from './matchup.js';

/** How long a device's league list is kept before Yahoo is asked again. Leagues change rarely. */
export const LEAGUES_CACHE_MS = 10 * 60_000;

export type YahooLeaguesDeps = {
  api: YahooApi;
  now: () => number;
  /** Tests shorten it. */
  cacheMs?: number;
};

/**
 * What the bridge reads from Yahoo for a device: its leagues, and the week's matchup
 * of the team it follows. Read only; nothing is ever changed in Yahoo.
 */
export class YahooLeagues {
  private readonly cache = new Map<string, { at: number; leagues: Promise<LeagueSummary[]> }>();

  constructor(private readonly deps: YahooLeaguesDeps) {}

  /**
   * The leagues this season in which the device's Yahoo account has a team. Kept for
   * 10 minutes, and asked for once however many callers wait. Throws YahooApiError.
   */
  leagues(deviceId: string): Promise<LeagueSummary[]> {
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
    if (!LEAGUE_KEY.test(leagueId) || !TEAM_KEY.test(teamId) || leagueKeyOf(teamId) !== leagueId) {
      throw new YahooApiError('That team is not in that league', 'not_found');
    }
    const { api } = this.deps;
    const board = parseScoreboard(await api.get(deviceId, `league/${leagueId}/scoreboard`), teamId);
    if (!board) return null;

    const { week } = board;
    const roster = async (team: string) =>
      parseRoster(await api.get(deviceId, `team/${team}/roster;week=${week}/players/stats;type=week;week=${week}`), week);
    const [mine, theirs] = await Promise.all([roster(board.me.teamId), roster(board.opp.teamId)]);
    return { ...board, me: { ...board.me, roster: mine }, opp: { ...board.opp, roster: theirs } };
  }

  private async readLeagues(deviceId: string): Promise<LeagueSummary[]> {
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
          (async (): Promise<LeagueSummary> => ({
            leagueId: league.leagueKey,
            name: league.name,
            season: league.season,
            scoring: scoringLabel(parseSettings(await api.get(deviceId, `league/${league.leagueKey}/settings`))),
            myTeamId,
          }))(),
        ];
      }),
    );
  }
}
