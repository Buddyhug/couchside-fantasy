import { timingSafeEqual } from 'node:crypto';

/** Wrong PINs allowed from one address within WINDOW_MS before it's locked out until the window passes. */
export const MAX_PIN_FAILURES = 5;
export const PIN_WINDOW_MS = 15 * 60_000;

export type PinCheck =
  /** No PIN was given: the caller may still be a paired device or a signed-in leaguemate. */
  | { result: 'none' }
  | { result: 'ok' }
  | { result: 'wrong' }
  /** Too many wrong PINs from this address: refused, even the right one, until `retryAfterSec`. */
  | { result: 'locked'; retryAfterSec: number };

/**
 * Checks COMMISSIONER_PIN and slows down guessing. A four-digit PIN falls to 10,000 tries,
 * so each address gets MAX_PIN_FAILURES wrong PINs per PIN_WINDOW_MS, after which every PIN
 * from it is refused until the window passes. Behind a proxy that hides addresses (such as
 * `tailscale serve`), everyone shares one address, so the lockout covers everyone for that
 * time; the commissioner waits it out like anyone else.
 */
export class PinGuard {
  readonly #pin: string | undefined;
  readonly #now: () => number;
  readonly #failures = new Map<string, number[]>();

  constructor(options: { pin?: string; now?: () => number }) {
    this.#pin = options.pin || undefined;
    this.#now = options.now ?? Date.now;
  }

  /** Whether COMMISSIONER_PIN is set at all. */
  get enabled(): boolean {
    return this.#pin !== undefined;
  }

  check(address: string, provided: string | undefined): PinCheck {
    if (!provided) return { result: 'none' };
    if (!this.#pin) return { result: 'wrong' };
    const now = this.#now();
    const recent = (this.#failures.get(address) ?? []).filter((at) => now - at < PIN_WINDOW_MS);
    if (recent.length >= MAX_PIN_FAILURES) {
      this.#failures.set(address, recent);
      return { result: 'locked', retryAfterSec: Math.max(1, Math.ceil((recent[0]! + PIN_WINDOW_MS - now) / 1000)) };
    }
    const a = Buffer.from(provided);
    const b = Buffer.from(this.#pin);
    if (a.length === b.length && timingSafeEqual(a, b)) {
      this.#failures.delete(address);
      return { result: 'ok' };
    }
    recent.push(now);
    this.#failures.set(address, recent);
    this.#prune(now);
    return { result: 'wrong' };
  }

  /** Forgets addresses whose failures have all aged out, so the map can't grow without end. */
  #prune(now: number): void {
    if (this.#failures.size < 1000) return;
    for (const [address, times] of this.#failures) {
      if (times.every((at) => now - at >= PIN_WINDOW_MS)) this.#failures.delete(address);
    }
  }
}

/** The PIN a request carries: the `x-commissioner-pin` header, else a `pin` field in its body. */
export function pinOf(headers: Record<string, unknown>, bodyPin?: unknown): string | undefined {
  const header = headers['x-commissioner-pin'];
  if (typeof header === 'string' && header) return header;
  return typeof bodyPin === 'string' && bodyPin ? bodyPin : undefined;
}
