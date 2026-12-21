import type { SportsExtras } from '../sports/extras.js';

/** A team as the protocol names it: `{abbr: 'KC', name: 'Chiefs'}`. */
export type TeamRef = { abbr: string; name: string };

export type GameStatus = 'pre' | 'live' | 'half' | 'final';

/**
 * One NFL game, exactly the `Game` model in docs/bridge-api.md. Every game feed
 * adapter produces this, so nothing past the adapter sees a provider's own format.
 */
export type Game = {
  id: string;
  week: number;
  /** ISO-8601 UTC. */
  kickoff: string;
  home: TeamRef;
  away: TeamRef;
  /** Who has the ball. Set only while the game is live. */
  offense?: 'home' | 'away';
  status: GameStatus;
  /** 1 to 4, then 5 for overtime. */
  quarter?: number;
  /** Game clock, like "8:41". Set only while the game is live. */
  clock?: string;
  down?: number;
  distance?: number;
  /** Where the ball is, like "BAL 31". */
  yardLine?: string;
  redZone: boolean;
  homeScore: number;
  awayScore: number;
  /** The betting line before kickoff, as ESPN words it: "KC -2.5" (the favorite and the spread). Pre-game only; shown only if the viewer turns lines on. */
  line?: string;
  /** The over/under total before kickoff, like 47.5. */
  overUnder?: number;
  /** For the Sports tab's game page only: the live hub takes it off before games go anywhere else. */
  extras?: SportsExtras;
};

/** A source of live NFL game state (HANDOFF 4.1). ESPN's scoreboard is the first adapter. */
export interface GameFeed {
  /** This week's games as they stand now. */
  games(): Promise<Game[]>;
}
