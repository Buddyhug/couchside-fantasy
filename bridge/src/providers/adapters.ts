import type { EspnLeagues } from '../espn/adapter.js';
import { EspnApiError } from '../espn/api.js';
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

/** Public ESPN leagues behind the provider interface: their league and team IDs start with `espn:`. */
export function espnProvider(espn: EspnLeagues): FantasyProvider {
  return {
    id: 'espn',
    label: 'ESPN',
    owns: (id) => id.startsWith('espn:'),
    // A league the device added went private, or ESPN turned down its cookies: it has to hear
    // that, not just see the league vanish.
    mustReport: (err) => err instanceof EspnApiError && (err.reason === 'private' || err.reason === 'denied'),
    leagues: (deviceId) =>
      espn.leagues(deviceId).then((list) => list.map(({ leagueId, name, season, scoring, myTeamId }) => ({ leagueId, name, season, scoring, myTeamId }))),
    league: (deviceId, leagueId) => espn.league(deviceId, leagueId),
    scoreboard: (deviceId, leagueId, teamId) => espn.scoreboard(deviceId, leagueId, teamId),
    rosters: (deviceId, board) => espn.rosters(deviceId, board),
  };
}
