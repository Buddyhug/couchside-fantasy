/**
 * Phase 4 models (docs/bridge-api.md): plays (for the spoiler shield), league chat,
 * and presence ("who's watching what").
 */

export type Play = {
  id: string;
  gameId: string;
  wallTime: string;
  kind: 'score' | 'redzone' | 'big' | 'turnover';
  playerId?: string;
  side?: 'me' | 'opp';
  text: string;
  fantasyPoints?: number;
};

export type ChatKind = 'text' | 'taunt' | 'gloat' | 'event';

export type ChatMessage = {
  id: string;
  leagueId: string;
  userId: string;
  userName: string;
  teamName: string;
  text: string;
  wallTime: string;
  kind: ChatKind;
  refPlayId?: string;
  reactions: Record<string, number>;
};

export type PresenceDevice = 'tv' | 'phone' | 'web';

export type Presence = {
  userId: string;
  name: string;
  teamName: string;
  gameId?: string;
  channelLabel?: string;
  delaySec?: number;
  device: PresenceDevice;
};
