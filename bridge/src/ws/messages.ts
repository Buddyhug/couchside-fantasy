import type { Matchup } from '../calc/types.js';
import type { Game } from '../feed/types.js';

/** The league and team a device follows, as PUT /device/settings set them. */
export type Following = { leagueId: string; teamId: string };

/**
 * What the bridge sends a paired device (docs/bridge-api.md, WebSocket messages).
 * `matches`, `chat` and `presence` stay empty until Phases 3 and 4 fill them.
 */
export type Snapshot = {
  following: Following | null;
  matchup: Matchup | null;
  games: Game[];
};

export function snapshotMessage({ following, matchup, games }: Snapshot): string {
  return JSON.stringify({ t: 'snapshot', v: 1, following, matchup, games, matches: [], chat: { recent: [] }, presence: [] });
}

/** The whole matchup, whenever anything in it changes. Null once the team has no matchup. */
export function matchupMessage(matchup: Matchup | null): string {
  return JSON.stringify({ t: 'matchup', v: 1, matchup });
}

/** One game, whenever it changes. */
export function gameMessage(game: Game): string {
  return JSON.stringify({ t: 'game', v: 1, game });
}

export { errorMessage } from '../pairing/sockets.js';
