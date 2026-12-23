/**
 * The leagues the Sports tab can show (docs/bridge-api.md, `sports`). The NFL comes from
 * the bridge's own game feed (src/feed/), or a replay; every other league is polled from
 * ESPN's public scoreboard for it (src/sports/espn.ts), only while a TV shows the tab.
 */
export const SPORTS_LEAGUES = {
  nfl: { label: 'NFL', espnPath: 'football/nfl', football: true },
  nba: { label: 'NBA', espnPath: 'basketball/nba', football: false },
  nhl: { label: 'NHL', espnPath: 'hockey/nhl', football: false },
  mlb: { label: 'MLB', espnPath: 'baseball/mlb', football: false },
  ncaaf: { label: 'College Football', espnPath: 'football/college-football', football: true },
  ncaab: { label: "Men's College Basketball", espnPath: 'basketball/mens-college-basketball', football: false },
  epl: { label: 'Premier League', espnPath: 'soccer/eng.1', football: false },
  mls: { label: 'MLS', espnPath: 'soccer/usa.1', football: false },
  ucl: { label: 'Champions League', espnPath: 'soccer/uefa.champions', football: false },
} as const satisfies Record<string, { label: string; espnPath: string; football: boolean }>;

export type SportsLeagueId = keyof typeof SPORTS_LEAGUES;

export const SPORTS_LEAGUE_IDS = Object.keys(SPORTS_LEAGUES) as SportsLeagueId[];

/** What SPORTS_LEAGUES means when .env leaves it out. The NFL is always on. */
export const DEFAULT_SPORTS_LEAGUES: readonly SportsLeagueId[] = ['nba', 'nhl', 'ncaaf', 'epl', 'mls'];

export function isSportsLeague(value: string): value is SportsLeagueId {
  return Object.hasOwn(SPORTS_LEAGUES, value);
}

/** ESPN's scoreboard for a league: what it's showing now, or `date`'s (YYYY-MM-DD). Public, no sign-in. */
export function scoreboardUrl(league: SportsLeagueId, date?: string): string {
  const url = `https://site.api.espn.com/apis/site/v2/sports/${SPORTS_LEAGUES[league].espnPath}/scoreboard`;
  return date ? `${url}?dates=${date.replaceAll('-', '')}` : url;
}

/** A recording's source id for a league's scoreboard. The NFL's stays `espn.scoreboard` (src/feed/espn.ts). */
export function sportsSourceId(league: SportsLeagueId): string {
  return `espn.sports:${league}`;
}

/** The league a recording source id names, or undefined. */
export function leagueOfSource(source: string): SportsLeagueId | undefined {
  const id = /^espn\.sports:([a-z0-9]+)$/.exec(source)?.[1];
  return id && isSportsLeague(id) ? id : undefined;
}

/**
 * SPORTS_LEAGUES from .env: comma-separated ids ("nba, nhl"), "none" for the NFL alone,
 * or unset for the default. Returns the polled leagues (never the NFL, which the game
 * feed already reads), or a problem naming the ids it doesn't know.
 */
export function parseSportsLeagues(value: string | undefined): { leagues: SportsLeagueId[] } | { problem: string } {
  if (value === undefined || value.trim() === '') return { leagues: [...DEFAULT_SPORTS_LEAGUES] };
  if (value.trim().toLowerCase() === 'none') return { leagues: [] };
  const ids = value
    .split(',')
    .map((id) => id.trim().toLowerCase())
    .filter(Boolean);
  const unknown = ids.filter((id) => !isSportsLeague(id));
  if (unknown.length > 0) return { problem: `doesn't know ${unknown.join(', ')}. Use any of ${SPORTS_LEAGUE_IDS.join(', ')}, or none` };
  return { leagues: [...new Set(ids as SportsLeagueId[])].filter((id) => id !== 'nfl') };
}
