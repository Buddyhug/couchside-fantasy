import type { SportsLeagueId } from './leagues.js';

/**
 * One game on the Sports tab, any league: the `SportsGame` model in docs/bridge-api.md.
 * Only src/sports/espn.ts knows ESPN's format; the NFL's comes from the game feed's
 * `Game` (src/sports/nfl.ts).
 */
export type SportsGame = {
  /** ESPN's event id. Unique within a league only, so the TV keys games by league and id. */
  id: string;
  league: SportsLeagueId;
  /** ISO-8601 UTC. */
  start: string;
  /**
   * `half` is halftime, or a soccer break. `postponed` covers postponed, suspended and
   * canceled games: listed today, not being played.
   */
  status: SportsStatus;
  /** What ESPN shows for it: "Q3 4:12", "2nd Period", "HT", "Final/OT", "7:30 PM EST". Plain text. */
  detail: string;
  /** Quarter, period, half or inning, once it's started. */
  period?: number;
  /** Game clock while it's on, like "4:12" or "67'". */
  clock?: string;
  home: SportsTeam;
  away: SportsTeam;
  /** Where it's on TV, as ESPN names the networks. `market` says whose: both teams', or one team's local channel. */
  broadcasts: Broadcast[];
  /** Neither team is at home. */
  neutralSite?: boolean;
  /** Football only, while it's on: who has the ball, and whether they're inside the 20. */
  possession?: 'home' | 'away';
  redZone?: boolean;
  /** Football only: "3rd & 7 at KC 18". */
  downDistance?: string;
  /** "Spectrum Center, Charlotte". */
  venue?: string;
  /** What the game is, when ESPN says: "Myrtle Beach Bowl". */
  note?: string;
  /** Up to three per team: the season's before the start, the game's once ESPN has them. */
  leaders?: SportsLeader[];
  /** The betting line and total, before the start only. TVs show them only when the viewer turns lines on. */
  line?: string;
  overUnder?: number;
};

/** One of a game's top players, as ESPN lists them: "PASS", "M. Singleton", "18/22, 243 YDS, 1 TD". */
export type SportsLeader = { team: 'home' | 'away'; label: string; name: string; stat: string };

export type SportsStatus = 'pre' | 'live' | 'half' | 'final' | 'postponed';

export type SportsTeam = {
  id: string;
  abbr: string;
  /** The nickname or club name: "Magic", "Crystal Palace". */
  name: string;
  /** "Orlando Magic". */
  displayName: string;
  /** "Orlando". Missing for most soccer clubs. */
  location?: string;
  score: number;
  /** College poll rank, 1 to 25. */
  rank?: number;
  /** Season record, like "40-35". */
  record?: string;
  /** Points in each period so far, first to last. */
  periods?: number[];
  /** Team color as six hex digits, no #. */
  color?: string;
  /** The team's logo on ESPN's picture host, always https. */
  logo?: string;
};

export type Broadcast = { name: string; market: 'national' | 'home' | 'away' };

/** A source of one league's games today: ESPN live, or nothing else yet. */
export interface SportsFeed {
  games(league: SportsLeagueId): Promise<SportsGame[]>;
}
