import type { YahooPlayer } from '../yahoo/matchup.js';

/** What a projection source is asked: one league's week, and the players of a matchup. */
export type ProjectionRequest = {
  /** Such as "2026". */
  season: string;
  week: number;
  /** Points per reception in the league, which most projections depend on. */
  receptionPoints: number;
  /**
   * The league's full scoring rules by stat name, when the league has them (Sleeper). A source
   * that projects stats scores each player with these, so no league borrows another's numbers.
   */
  scoringRules?: Readonly<Record<string, number>>;
  players: readonly Pick<YahooPlayer, 'id' | 'name' | 'pos' | 'nflTeam'>[];
};

/**
 * Where each player's projected points for a week come from (HANDOFF §10, question 7).
 * Yahoo's API projects whole teams only, so until a source is added the bridge splits
 * Yahoo's team projection among the starters (calc/matchup.ts). An adapter, such as
 * one for ESPN's or Sleeper's projections, matches Yahoo's players to its own by name,
 * team and position, and scores them by the league's settings. It sits behind this
 * interface the way the game feed does, so it can be replaced.
 */
export interface ProjectionSource {
  /** Full-game projections, by Yahoo player key. Players it can't match are left out. */
  projections(request: ProjectionRequest): Promise<ReadonlyMap<string, number>>;
  /**
   * Starts fetching a week's projections before the players are known, so the first
   * `projections` call for it waits less. Optional, best effort, and never throws.
   */
  warmWeek?(season: string, week: number): Promise<void>;
}

/** The default: no player projections, so the matchup works from Yahoo's team projections. */
export const NO_PLAYER_PROJECTIONS: ProjectionSource = {
  projections: async () => new Map(),
};
