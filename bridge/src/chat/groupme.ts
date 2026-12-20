import { timingSafeEqual } from 'node:crypto';
import type { Fetch } from '../yahoo/oauth.js';
import { MAX_CHAT_LENGTH } from './store.js';
import type { ChatMessage } from './types.js';

export const GROUPME_API_URL = 'https://api.groupme.com/v3';
export const GROUPME_POLL_MS = 5_000;

export type GroupMeConfig = {
  botId?: string;
  groupId?: string;
  accessToken?: string;
  leagueId?: string;
  webhookSecret?: string;
};

export type GroupMeIncoming = {
  groupMeId: string;
  userId: string;
  name: string;
  text: string;
};

export type GroupMeBridgeOptions = {
  config: GroupMeConfig;
  fetch?: Fetch;
  baseUrl?: string;
  pollMs?: number;
  log?: { warn(details: object, message: string): void };
};

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);

/**
 * Two-way GroupMe ↔ Couchside Trash Talk bridge:
 * - Outgoing (TV/web → GroupMe): POSTs to `/bots/post` using `GROUPME_BOT_ID`.
 * - Incoming (GroupMe → TV/web): accepts `POST /webhooks/groupme` AND/OR polls
 *   `/groups/{groupId}/messages` via `X-Access-Token` when running on a private LAN.
 * Ignores bot/system messages and deduplicates IDs so it never loops.
 */
export class GroupMeBridge {
  readonly #cfg: GroupMeConfig;
  readonly #fetch: Fetch;
  readonly #baseUrl: string;
  readonly #pollMs: number;
  readonly #log: { warn(details: object, message: string): void } | undefined;
  readonly #seen = new Set<string>();
  #sinceId: string | undefined;
  #seeded = false;
  #timer: NodeJS.Timeout | undefined;
  #polling = false;

  constructor(options: GroupMeBridgeOptions) {
    this.#cfg = options.config;
    this.#fetch = options.fetch ?? globalThis.fetch;
    this.#baseUrl = options.baseUrl ?? GROUPME_API_URL;
    this.#pollMs = options.pollMs ?? GROUPME_POLL_MS;
    this.#log = options.log;
  }

  get leagueId(): string | undefined {
    return this.#cfg.leagueId;
  }

  get canPost(): boolean {
    return Boolean(this.#cfg.botId);
  }

  get canPoll(): boolean {
    return Boolean(this.#cfg.groupId && this.#cfg.accessToken);
  }

  /** Whether `POST /webhooks/groupme` takes messages: only with `GROUPME_WEBHOOK_SECRET` set. */
  get acceptsWebhook(): boolean {
    return Boolean(this.#cfg.webhookSecret);
  }

  /**
   * Constant-time check against `GROUPME_WEBHOOK_SECRET`. Without one, nothing passes:
   * otherwise anyone who can reach the bridge could post into league chat under any name.
   */
  verifyWebhookSecret(provided: string | undefined): boolean {
    const expected = this.#cfg.webhookSecret;
    if (!expected) return false;
    if (!provided) return false;
    const a = Buffer.from(expected);
    const b = Buffer.from(provided);
    return a.length === b.length && timingSafeEqual(a, b);
  }

  /** Forwards a Couchside chat message to GroupMe, skipping GroupMe-originated messages to prevent loops. */
  async postFromCouchside(message: ChatMessage): Promise<boolean> {
    if (!this.#cfg.botId) return false;
    if (message.userId.startsWith('groupme:')) return false;
    if (this.#cfg.leagueId && message.leagueId !== this.#cfg.leagueId) return false;

    const sender = message.teamName || message.userName;
    const text = `${sender}: ${message.text}`;
    try {
      const res = await this.#fetch(`${this.#baseUrl}/bots/post`, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ bot_id: this.#cfg.botId, text }),
        signal: AbortSignal.timeout(5_000),
      });
      if (!res.ok) {
        this.#log?.warn({ status: res.status }, 'GroupMe bot post failed');
        return false;
      }
      return true;
    } catch (err) {
      this.#log?.warn({ err: err instanceof Error ? err.name : String(err) }, 'GroupMe bot post failed');
      return false;
    }
  }

  /** Parses an incoming GroupMe webhook body; returns null for bot/system messages, wrong group, or duplicates. */
  handleWebhook(body: unknown): GroupMeIncoming | null {
    return this.#normalizeIncoming(body);
  }

  /** Polls GroupMe once for new messages (first call seeds `since_id` so old history isn't replayed). */
  async pollOnce(): Promise<GroupMeIncoming[]> {
    if (!this.#cfg.groupId || !this.#cfg.accessToken) return [];
    const query = this.#sinceId ? `?limit=20&since_id=${encodeURIComponent(this.#sinceId)}` : '?limit=1';
    try {
      const res = await this.#fetch(`${this.#baseUrl}/groups/${encodeURIComponent(this.#cfg.groupId)}/messages${query}`, {
        headers: { 'X-Access-Token': this.#cfg.accessToken, Accept: 'application/json' },
        signal: AbortSignal.timeout(8_000),
      });
      if (res.status === 304) return [];
      if (!res.ok) {
        this.#log?.warn({ status: res.status }, 'GroupMe poll failed');
        return [];
      }
      const data = (await res.json()) as unknown;
      const messages = isObject(data) && isObject(data.response) && Array.isArray(data.response.messages) ? data.response.messages : [];
      if (messages.length === 0) {
        this.#seeded = true;
        return [];
      }
      // GroupMe returns newest first.
      const newestId = isObject(messages[0]) && typeof messages[0].id === 'string' ? messages[0].id : undefined;
      if (!this.#seeded) {
        this.#seeded = true;
        if (newestId) this.#sinceId = newestId;
        return [];
      }
      if (newestId) this.#sinceId = newestId;
      const incoming: GroupMeIncoming[] = [];
      for (const raw of [...messages].reverse()) {
        const parsed = this.#normalizeIncoming(raw);
        if (parsed) incoming.push(parsed);
      }
      return incoming;
    } catch (err) {
      this.#log?.warn({ err: err instanceof Error ? err.name : String(err) }, 'GroupMe poll failed');
      return [];
    }
  }

  /** Starts periodic LAN polling (when `GROUPME_GROUP_ID` and `GROUPME_ACCESS_TOKEN` are set). */
  startPolling(onMessage: (msg: GroupMeIncoming) => void): void {
    if (!this.canPoll || this.#timer) return;
    const tick = async () => {
      if (this.#polling) return;
      this.#polling = true;
      try {
        for (const msg of await this.pollOnce()) onMessage(msg);
      } finally {
        this.#polling = false;
      }
    };
    void tick();
    this.#timer = setInterval(() => void tick(), this.#pollMs);
    this.#timer.unref?.();
  }

  stopPolling(): void {
    clearInterval(this.#timer);
    this.#timer = undefined;
  }

  #normalizeIncoming(raw: unknown): GroupMeIncoming | null {
    if (!isObject(raw)) return null;
    if (raw.sender_type === 'bot' || raw.sender_type === 'system') return null;
    if (this.#cfg.groupId && typeof raw.group_id === 'string' && raw.group_id !== this.#cfg.groupId) return null;
    const id = typeof raw.id === 'string' ? raw.id : undefined;
    const rawText = typeof raw.text === 'string' ? raw.text.trim() : '';
    if (!id || !rawText) return null;
    if (this.#seen.has(id)) return null;
    this.#remember(id);
    const name = typeof raw.name === 'string' && raw.name.trim() ? raw.name.trim().slice(0, 60) : 'GroupMe';
    const senderId = typeof raw.sender_id === 'string' && raw.sender_id ? raw.sender_id : name;
    const chars = [...rawText];
    const text = chars.length > MAX_CHAT_LENGTH ? `${chars.slice(0, MAX_CHAT_LENGTH - 1).join('')}…` : rawText;
    return { groupMeId: id, userId: `groupme:${senderId}`, name, text };
  }

  #remember(id: string): void {
    this.#seen.add(id);
    if (this.#seen.size > 200) {
      const oldest = this.#seen.values().next().value;
      if (oldest) this.#seen.delete(oldest);
    }
  }
}
