import type { Fetch } from '../yahoo/oauth.js';

export const SLEEPER_API_URL = 'https://api.sleeper.app/v1';

export type SleeperUser = {
  user_id: string;
  username: string;
  display_name?: string;
};

export type SleeperNflState = {
  season: string;
  week: number;
  season_type?: string;
};

export type SleeperLeague = {
  league_id: string;
  name: string;
  season: string;
  /** Points per unit of each stat (`rec`, `pass_yd`, `rush_td`…). Sleeper may send nulls. */
  scoring_settings?: Record<string, number | null | undefined> | null;
  roster_positions?: string[];
  settings?: { playoff_week_start?: number };
};

export type SleeperLeagueUser = {
  user_id: string;
  display_name?: string;
  metadata?: { team_name?: string };
};

export type SleeperRoster = {
  roster_id: number;
  owner_id: string | null;
  co_owners?: string[] | null;
  players?: string[] | null;
  starters?: string[] | null;
  reserve?: string[] | null;
};

export type SleeperMatchupEntry = {
  roster_id: number;
  matchup_id: number | null;
  points: number;
  starters?: string[] | null;
  players?: string[] | null;
  players_points?: Record<string, number> | null;
};

export type SleeperPlayerInfo = {
  player_id: string;
  full_name?: string;
  first_name?: string;
  last_name?: string;
  position?: string;
  team?: string | null;
  injury_status?: string | null;
};

export class SleeperApiError extends Error {
  constructor(
    message: string,
    readonly status?: number,
  ) {
    super(message);
    this.name = 'SleeperApiError';
  }
}

/**
 * Read-only client for Sleeper's public NFL fantasy API (HANDOFF §7 Phase 5).
 * Sleeper's API needs no OAuth token and never modifies league or roster data.
 */
export class SleeperApi {
  constructor(
    private readonly fetch: Fetch = globalThis.fetch,
    private readonly baseUrl: string = SLEEPER_API_URL,
  ) {}

  async user(username: string): Promise<SleeperUser | null> {
    return this.get<SleeperUser | null>(`/user/${encodeURIComponent(username)}`);
  }

  async nflState(): Promise<SleeperNflState> {
    const state = await this.get<SleeperNflState | null>('/state/nfl');
    if (!state) throw new SleeperApiError('Sleeper returned no NFL state.');
    return state;
  }

  async leagues(userId: string, season: string): Promise<SleeperLeague[]> {
    return (await this.get<SleeperLeague[] | null>(`/user/${encodeURIComponent(userId)}/leagues/nfl/${encodeURIComponent(season)}`)) ?? [];
  }

  async leagueUsers(leagueId: string): Promise<SleeperLeagueUser[]> {
    return (await this.get<SleeperLeagueUser[] | null>(`/league/${encodeURIComponent(leagueId)}/users`)) ?? [];
  }

  async rosters(leagueId: string): Promise<SleeperRoster[]> {
    return (await this.get<SleeperRoster[] | null>(`/league/${encodeURIComponent(leagueId)}/rosters`)) ?? [];
  }

  async matchups(leagueId: string, week: number): Promise<SleeperMatchupEntry[]> {
    return (await this.get<SleeperMatchupEntry[] | null>(`/league/${encodeURIComponent(leagueId)}/matchups/${week}`)) ?? [];
  }

  /**
   * Every NFL player Sleeper knows (about 15 MB), keyed by player ID, with ESPN and Yahoo IDs
   * for some. Seeds the player crosswalk; Sleeper asks for it at most once a day.
   */
  async players(): Promise<unknown> {
    return this.get<unknown>('/players/nfl');
  }

  private async get<T>(path: string): Promise<T> {
    const res = await this.fetch(`${this.baseUrl}${path}`, { headers: { Accept: 'application/json' } });
    if (res.status === 404) return null as T;
    if (!res.ok) throw new SleeperApiError(`Sleeper answered HTTP ${res.status}`, res.status);
    return (await res.json()) as T;
  }
}
