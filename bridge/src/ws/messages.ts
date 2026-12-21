import type { Matchup } from '../calc/types.js';
import type { ChatMessage, Play, Presence } from '../chat/types.js';
import type { Game } from '../feed/types.js';
import type { ChannelMatch } from '../match/channels.js';
import type { SportsLeagueState } from '../sports/board.js';

/** The league and team a device follows, as PUT /device/settings set them. `teamId` is the team's `teamKey`. */
export type Following = { leagueId: string; teamId: string };

/** One followed team and its matchup, in the snapshot (HANDOFF 4.10). */
export type TeamMatchup = { teamKey: string; leagueId: string; teamId: string; matchup: Matchup | null };

/**
 * What the bridge sends a paired device (docs/bridge-api.md, WebSocket messages).
 */
export type Snapshot = {
  /** The active team. */
  following: Following | null;
  /** The active team's matchup. */
  matchup: Matchup | null;
  /** Every followed team with its matchup, the active one among them, in the order they were added. */
  teams?: TeamMatchup[];
  games: Game[];
  matches?: ChannelMatch[];
  chat?: { recent: ChatMessage[] };
  presence?: Presence[];
};

export function snapshotMessage({ following, matchup, teams = [], games, matches = [], chat = { recent: [] }, presence = [] }: Snapshot): string {
  return JSON.stringify({ t: 'snapshot', v: 1, following, matchup, teams, games, matches, chat, presence });
}

/**
 * The device's active team changed (`team.select`): the new one, with its league's recent
 * chat and presence. The TV already has every followed matchup from the snapshot.
 */
export function teamMessage(following: Following, chat: { recent: ChatMessage[] }, presence: Presence[]): string {
  return JSON.stringify({ t: 'team', v: 1, teamKey: following.teamId, following, chat, presence });
}

/** Every game's channels, whenever any of them change: after a guide read, a pick, or new games. */
export function matchesMessage(matches: ChannelMatch[]): string {
  return JSON.stringify({ t: 'matches', v: 1, matches });
}

/** A scoring or red-zone play stamped with wallTime for the client spoiler shield. Carries its team's `teamKey`. */
export function playMessage(play: Play): string {
  return JSON.stringify({ t: 'play', v: 1, play });
}

/** One league chat message. */
export function chatMessage(message: ChatMessage): string {
  return JSON.stringify({ t: 'chat', v: 1, message });
}

/** Updated reaction counts on a chat message. */
export function reactMessage(messageId: string, reactions: Record<string, number>): string {
  return JSON.stringify({ t: 'react', v: 1, messageId, reactions });
}

/** Who in the league is connected and what they're watching. */
export function presenceMessage(presence: Presence[]): string {
  return JSON.stringify({ t: 'presence', v: 1, presence });
}

/** The whole matchup of one followed team, whenever anything in it changes. Null once the team has no matchup. */
export function matchupMessage(matchup: Matchup | null, teamKey?: string): string {
  return JSON.stringify(teamKey ? { t: 'matchup', v: 1, teamKey, matchup } : { t: 'matchup', v: 1, matchup });
}

/** One game, whenever it changes. */
export function gameMessage(game: Game): string {
  return JSON.stringify({ t: 'game', v: 1, game });
}

/**
 * Whether the games are current. Stale (`staleSince` set) once the game feed has failed
 * for a while during games, so clocks and scores may be behind; null when it answers again.
 */
export function feedMessage(staleSince: string | null): string {
  return JSON.stringify(
    staleSince
      ? { t: 'feed', v: 1, staleSince, message: "ESPN's scoreboard isn't answering. Game clocks and scores may be behind." }
      : { t: 'feed', v: 1, staleSince: null },
  );
}

/**
 * One league's games for the Sports tab, whole, whenever any of them change (and once per
 * league after a `hello` with `sports: true`). Only to clients that asked for it.
 */
export function sportsMessage(state: SportsLeagueState): string {
  return JSON.stringify({ t: 'sports', v: 1, ...state });
}

export type RemoteAction =
  | 'tune_game'
  | 'tune_redzone'
  | 'toggle_panel'
  | 'toggle_chat'
  | 'toggle_guide'
  | 'toggle_multiview'
  | 'toggle_layout'
  | 'toggle_island'
  | 'adjust_delay'
  | 'set_delay';

export type RemoteCommandPayload = {
  action: RemoteAction;
  gameId?: string;
  delayDeltaSec?: number;
  delaySec?: number;
};

/** Relayed phone-remote command from a paired phone/web browser to the owner's TV. */
export function remoteMessage(command: RemoteCommandPayload): string {
  return JSON.stringify({ t: 'remote', v: 1, ...command });
}

export { errorMessage } from '../pairing/sockets.js';
