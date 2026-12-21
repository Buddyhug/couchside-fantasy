import { randomUUID } from 'node:crypto';
import type { Db } from '../db/index.js';
import type { ChatKind, ChatMessage } from './types.js';

export const MAX_CHAT_LENGTH = 140;
export const RATE_LIMIT_COUNT = 10;
export const RATE_LIMIT_WINDOW_MS = 30_000;
export const RETENTION_MS = 7 * 24 * 60 * 60_000;
export const RECENT_LIMIT = 50;

export type SendChatInput = {
  leagueId: string;
  userId: string;
  userName: string;
  teamName: string;
  text: string;
  kind?: ChatKind;
  refPlayId?: string;
  gameId?: string;
};

export type SendChatResult = { ok: true; message: ChatMessage } | { ok: false; code: 'bad_request' | 'rate_limited'; message: string };

export type ReactResult =
  | { ok: true; leagueId: string; messageId: string; reactions: Record<string, number> }
  | { ok: false; code: 'bad_request'; message: string };

/**
 * League-only chat storage (HANDOFF 4.9): 140 chars max, 10 messages per 30 s per user,
 * 7-day retention, and per-user toggleable emoji reactions.
 */
export class ChatStore {
  readonly #recentSends = new Map<string, number[]>();

  constructor(
    private readonly db: Db,
    private readonly now: () => number = Date.now,
  ) {}

  /** Recent messages for [leagueId], oldest first, pruning anything older than 7 days. */
  recent(leagueId: string, limit = RECENT_LIMIT): ChatMessage[] {
    this.prune();
    const rows = this.db
      .prepare(
        `SELECT id, league_id AS leagueId, user_id AS userId, user_name AS userName,
                team_name AS teamName, text, wall_time AS wallTime, kind, ref_play_id AS refPlayId, game_id AS gameId
         FROM chat_messages
         WHERE league_id = ?
         ORDER BY wall_time DESC
         LIMIT ?`,
      )
      .all(leagueId, limit) as Array<Omit<ChatMessage, 'reactions' | 'refPlayId' | 'gameId'> & { refPlayId: string | null; gameId: string | null }>;
    rows.reverse();
    return rows.map((row) => this.#hydrate(row));
  }

  /** Validates, rate-limits, and stores a new chat message. */
  send(input: SendChatInput): SendChatResult {
    const text = input.text.trim();
    if (!text) return { ok: false, code: 'bad_request', message: 'chat.send needs text.' };
    if ([...text].length > MAX_CHAT_LENGTH) {
      return { ok: false, code: 'bad_request', message: `chat.send text must be at most ${MAX_CHAT_LENGTH} characters.` };
    }
    const kind: ChatKind = input.kind ?? 'text';
    if (kind !== 'text' && kind !== 'taunt' && kind !== 'gloat' && kind !== 'event') {
      return { ok: false, code: 'bad_request', message: 'chat.send kind must be text, taunt, gloat or event.' };
    }

    const nowMs = this.now();
    const windowStart = nowMs - RATE_LIMIT_WINDOW_MS;
    const history = (this.#recentSends.get(input.userId) ?? []).filter((t) => t > windowStart);
    if (history.length >= RATE_LIMIT_COUNT) {
      this.#recentSends.set(input.userId, history);
      return { ok: false, code: 'rate_limited', message: 'Slow down: at most 10 messages every 30 seconds.' };
    }
    history.push(nowMs);
    this.#recentSends.set(input.userId, history);

    this.prune();
    const id = randomUUID();
    const wallTime = new Date(nowMs).toISOString();
    const refPlayId = input.refPlayId && input.refPlayId.length <= 256 ? input.refPlayId : undefined;
    const gameId = input.gameId && input.gameId.length <= 64 ? input.gameId : undefined;

    this.db
      .prepare(
        `INSERT INTO chat_messages (id, league_id, user_id, user_name, team_name, text, wall_time, kind, ref_play_id, game_id)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      )
      .run(id, input.leagueId, input.userId, input.userName, input.teamName, text, wallTime, kind, refPlayId ?? null, gameId ?? null);

    const message: ChatMessage = {
      id,
      leagueId: input.leagueId,
      userId: input.userId,
      userName: input.userName,
      teamName: input.teamName,
      text,
      wallTime,
      kind,
      ...(refPlayId ? { refPlayId } : {}),
      ...(gameId ? { gameId } : {}),
      reactions: {},
    };
    return { ok: true, message };
  }

  /** Toggles [emoji] by [userId] on [messageId] (only within [leagueId]). */
  react(leagueId: string, messageId: string, userId: string, emoji: string): ReactResult {
    const clean = emoji.trim();
    if (!clean || [...clean].length > 8) {
      return { ok: false, code: 'bad_request', message: 'chat.react needs a short emoji.' };
    }
    const row = this.db
      .prepare('SELECT league_id AS leagueId FROM chat_messages WHERE id = ?')
      .get(messageId) as { leagueId: string } | undefined;
    if (!row || row.leagueId !== leagueId) {
      return { ok: false, code: 'bad_request', message: "chat.react's messageId isn't in this league." };
    }
    const exists = this.db
      .prepare('SELECT 1 FROM chat_reactions WHERE message_id = ? AND user_id = ? AND emoji = ?')
      .get(messageId, userId, clean);
    if (exists) {
      this.db.prepare('DELETE FROM chat_reactions WHERE message_id = ? AND user_id = ? AND emoji = ?').run(messageId, userId, clean);
    } else {
      this.db.prepare('INSERT INTO chat_reactions (message_id, user_id, emoji) VALUES (?, ?, ?)').run(messageId, userId, clean);
    }
    return { ok: true, leagueId, messageId, reactions: this.#reactionsFor(messageId) };
  }

  /** Deletes messages older than 7 days. */
  prune(): number {
    const cutoff = new Date(this.now() - RETENTION_MS).toISOString();
    return this.db.prepare('DELETE FROM chat_messages WHERE wall_time < ?').run(cutoff).changes;
  }

  #hydrate(row: Omit<ChatMessage, 'reactions' | 'refPlayId' | 'gameId'> & { refPlayId: string | null; gameId: string | null }): ChatMessage {
    const { refPlayId, gameId, ...rest } = row;
    return {
      ...rest,
      ...(refPlayId ? { refPlayId } : {}),
      ...(gameId ? { gameId } : {}),
      reactions: this.#reactionsFor(row.id),
    };
  }

  #reactionsFor(messageId: string): Record<string, number> {
    const rows = this.db
      .prepare('SELECT emoji, COUNT(*) AS n FROM chat_reactions WHERE message_id = ? GROUP BY emoji ORDER BY emoji')
      .all(messageId) as Array<{ emoji: string; n: number }>;
    const out: Record<string, number> = {};
    for (const r of rows) out[r.emoji] = r.n;
    return out;
  }
}
