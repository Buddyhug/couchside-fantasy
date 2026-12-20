/**
 * The fantasy models of docs/bridge-api.md, as the bridge sends them. `Game` is in
 * feed/types.ts.
 */

/** Where a player's game stands: `redzone` is a live game with the player's team driving inside the 20. */
export type PlayerState = 'pre' | 'live' | 'redzone' | 'final' | 'bye';

export type FantasyPlayer = {
  /** Yahoo's player key. */
  id: string;
  /**
   * The same player's ID in every league (HANDOFF 4.11): Sleeper's player ID, from the
   * player crosswalk. Missing until the bridge has read Sleeper's player list, or when no
   * player fits; match by name and NFL team then.
   */
  pid?: string;
  name: string;
  /** QB, RB, WR, TE, K, DEF. */
  pos: string;
  /** QB, RB, WR, TE, FLEX, SF, K, DEF, BN, IR. */
  slot: string;
  /** As the game feed abbreviates it. */
  nflTeam: string;
  /** The player's game this week, when the feed has it. */
  gameId?: string;
  points: number;
  /** The player's projection for the whole game. Null without a player projection source (HANDOFF §10, question 7). */
  projected: number | null;
  /** Points the player is still expected to add (HANDOFF 4.6). Null without a player projection source. */
  remaining: number | null;
  /** Such as "7 rec · 112 yd · 1 TD". Not filled in yet. */
  line?: string;
  /** Injury or availability designation (e.g. O, D, Q, IR) for pregame inactives alerts. */
  injuryStatus?: string;
  state: PlayerState;
};

export type MatchupTeam = {
  /** Yahoo's team key. */
  teamId: string;
  /** Written by the team's manager: escape it wherever it's shown. */
  teamName: string;
  points: number;
  projectedFinal: number;
  /** In Yahoo's order: starters by slot, then the bench and IR. */
  roster: FantasyPlayer[];
};

/** A point on the win-chance line: a whole percent, and why it moved, such as "Stone +6.5". */
export type WinPoint = { at: string; value: number; reason: string };

export type Matchup = {
  week: number;
  status: 'pre' | 'live' | 'final';
  isPlayoffs: boolean;
  /** Written by the league's commissioner: escape it wherever it's shown. */
  leagueName: string;
  /** Such as "½-PPR Superflex". */
  scoring: string;
  me: MatchupTeam;
  opp: MatchupTeam;
  /** 0 to 100, whole. */
  winChance: number;
  /** Points still needed to pass the opponent's projected final. */
  need: number;
  /** Points my starters are still expected to add. */
  myRemaining: number;
  /** True when the numbers come from each player's projection; false while they come from Yahoo's team projections. */
  playerProjections: boolean;
  /** Player ids, the top 4 by remaining projection. Empty without player projections. */
  countingOn: string[];
  rootAgainst: string[];
  winHistory: WinPoint[];
};
