import type { Play } from '../chat/types.js';
import type { Fetch } from '../yahoo/oauth.js';

export type LightsWebhookOptions = {
  /** Webhook URL (Home Assistant, Hue automation, WLED, IFTTT). Never logged in full. */
  url: string;
  /** Minimum fantasy points on a scoring play to flash the lights (default 4.0, i.e. TD). */
  minPoints?: number;
  fetch?: Fetch;
  log?: { warn(details: object, message: string): void };
};

export type LightFlashPayload = {
  event: 'touchdown';
  side: 'me';
  playerId?: string;
  gameId: string;
  text: string;
  fantasyPoints: number;
  wallTime: string;
};

/**
 * Smart-light TD flash webhook (HANDOFF §7 Phase 5): POSTs a compact JSON event when one
 * of your starters scores at least [minPoints] (default 4.0) so Home Assistant, Philips
 * Hue, or WLED can flash your room lights. Never logs the URL's path or query string.
 */
export class LightsNotifier {
  readonly #url: string;
  readonly #host: string;
  readonly #minPoints: number;
  readonly #fetch: Fetch;
  readonly #log: { warn(details: object, message: string): void } | undefined;
  readonly #pending = new Set<{ timer: NodeJS.Timeout; cancel: () => void }>();

  constructor(options: LightsWebhookOptions) {
    this.#url = options.url;
    this.#host = new URL(options.url).hostname;
    this.#minPoints = options.minPoints ?? 4.0;
    this.#fetch = options.fetch ?? globalThis.fetch;
    this.#log = options.log;
  }

  /** Cancels any pending spoiler-delayed flashes (e.g. on bridge shutdown). */
  close(): void {
    for (const item of this.#pending) {
      clearTimeout(item.timer);
      item.cancel();
    }
    this.#pending.clear();
  }

  /**
   * Inspects a play and fires the webhook if it qualifies. When [delayMs] > 0
   * (from the TV's reported Spoiler Shield delay), waits so room lights flash
   * in sync with the broadcast instead of spoiling the touchdown early.
   */
  async notify(play: Play, delayMs = 0): Promise<boolean> {
    if (play.kind !== 'score' || play.side !== 'me') return false;
    const pts = play.fantasyPoints ?? 0;
    if (pts < this.#minPoints) return false;

    const waitMs = Math.max(0, Math.min(180_000, Math.round(delayMs)));
    if (waitMs > 0) {
      const proceed = await new Promise<boolean>((resolve) => {
        const entry = {
          timer: undefined as unknown as NodeJS.Timeout,
          cancel: () => resolve(false),
        };
        entry.timer = setTimeout(() => {
          this.#pending.delete(entry);
          resolve(true);
        }, waitMs);
        entry.timer.unref?.();
        this.#pending.add(entry);
      });
      if (!proceed) return false;
    }

    const payload: LightFlashPayload = {
      event: 'touchdown',
      side: 'me',
      ...(play.playerId ? { playerId: play.playerId } : {}),
      gameId: play.gameId,
      text: play.text,
      fantasyPoints: pts,
      wallTime: play.wallTime,
    };

    try {
      const res = await this.#fetch(this.#url, {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(payload),
        signal: AbortSignal.timeout(5_000),
      });
      if (!res.ok) {
        this.#log?.warn({ host: this.#host, status: res.status }, 'smart-light webhook returned an error');
        return false;
      }
      return true;
    } catch (err) {
      this.#log?.warn({ host: this.#host, err: err instanceof Error ? err.name : String(err) }, 'smart-light webhook failed');
      return false;
    }
  }
}
