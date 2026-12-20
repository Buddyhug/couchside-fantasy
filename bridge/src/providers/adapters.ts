import type { MatchupReader } from '../live/hub.js';
import type { SleeperLeagues } from '../sleeper/adapter.js';
import { YahooApiError } from '../yahoo/api.js';
import type { LeagueSummary } from '../yahoo/leagues.js';
import type { FantasyProvider } from './types.js';

const OTHER_SITES = ['sleeper:', 'espn:'];

/** Yahoo behind the provider interface. Yahoo's IDs carry no prefix (`470.l.10001`), so it owns every ID no other site claims. */
export function yahooProvider(reader: MatchupReader & { leagues(deviceId: string): Promise<LeagueSummary[]> }): FantasyProvider {
  return {
    id: 'yahoo',
    label: 'Yahoo',
    owns: (id) => !OTHER_SITES.some((prefix) => id.startsWith(prefix)),
    // Yahoo took the sign-in back: the device has to pair again, so never hide it behind other sites' leagues.
    mustReport: (err) => err instanceof YahooApiError && err.reason === 'reauth',
    leagues: (deviceId) => reader.leagues(deviceId),
    league: (deviceId, leagueId) => reader.league(deviceId, leagueId),
    scoreboard: (deviceId, leagueId, teamId) => reader.scoreboard(deviceId, leagueId, teamId),
    rosters: (deviceId, board) => reader.rosters(deviceId, board),
  };
}

/** Sleeper behind the provider interface: its league and team IDs start with `sleeper:`. */
export function sleeperProvider(sleeper: SleeperLeagues): FantasyProvider {
  return {
    id: 'sleeper',
    label: 'Sleeper',
    owns: (id) => id.startsWith('sleeper:'),
    leagues: async (deviceId) =>
      (await sleeper.leagues(deviceId)).map(({ leagueId, name, season, scoring, myTeamId }) => ({ leagueId, name, season, scoring, myTeamId })),
    league: (deviceId, leagueId) => sleeper.league(deviceId, leagueId),
    scoreboard: (deviceId, leagueId, teamId) => sleeper.scoreboard(deviceId, leagueId, teamId),
    rosters: (deviceId, board) => sleeper.rosters(deviceId, board),
  };
}
