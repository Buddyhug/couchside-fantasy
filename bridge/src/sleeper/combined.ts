import type { MatchupReader } from '../live/hub.js';
import type { LeagueSummary } from '../yahoo/leagues.js';
import type { ScoreboardMatchup, YahooMatchup } from '../yahoo/matchup.js';
import type { LeagueInfo } from '../yahoo/reader.js';
import type { SleeperLeagues } from './adapter.js';

export interface LeaguesListReader extends MatchupReader {
  leagues(deviceId: string): Promise<LeagueSummary[]>;
}

/**
 * Multi-league combiner (HANDOFF §7 Phase 5): merges Yahoo and Sleeper leagues into one
 * reader so `GET /leagues` lists all of them and `LiveHub` routes `sleeper:*` leagues to
 * Sleeper while keeping Yahoo leagues on Yahoo.
 */
export class CombinedLeagues implements LeaguesListReader {
  constructor(
    private readonly yahoo: LeaguesListReader | null,
    private readonly sleeper: SleeperLeagues | null,
  ) {}

  async leagues(deviceId: string): Promise<LeagueSummary[]> {
    const out: LeagueSummary[] = [];
    if (this.yahoo) out.push(...(await this.yahoo.leagues(deviceId)));
    if (this.sleeper) {
      const sleeperLeagues = await this.sleeper.leagues(deviceId);
      out.push(...sleeperLeagues.map(({ leagueId, name, season, scoring, myTeamId }) => ({ leagueId, name, season, scoring, myTeamId })));
    }
    return out;
  }

  async league(deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    if (leagueId.startsWith('sleeper:')) return this.sleeper?.league(deviceId, leagueId);
    return this.yahoo?.league(deviceId, leagueId);
  }

  async scoreboard(deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    if (leagueId.startsWith('sleeper:')) return (await this.sleeper?.scoreboard(deviceId, leagueId, teamId)) ?? null;
    return (await this.yahoo?.scoreboard(deviceId, leagueId, teamId)) ?? null;
  }

  async rosters(deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    if (board.me.teamId.startsWith('sleeper:')) {
      if (!this.sleeper) throw new Error('Sleeper is not configured.');
      return this.sleeper.rosters(deviceId, board);
    }
    if (!this.yahoo) throw new Error('Yahoo is not configured.');
    return this.yahoo.rosters(deviceId, board);
  }
}
