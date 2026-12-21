/**
 * Answers read from ESPN only when a TV asks, kept for a while and shared: standings, and
 * other days' games. The keys are the bridge's own (a league, a day), so what TVs ask for
 * can't make it read ESPN more often than this allows.
 */
export class OnDemand<T> {
  readonly #read: (key: string) => Promise<T>;
  readonly #freshMs: (value: T) => number;
  readonly #now: () => number;
  readonly #kept = new Map<string, { value?: T; at: number; failedAt?: number; reading?: Promise<T> }>();

  constructor(options: { read: (key: string) => Promise<T>; freshMs: (value: T) => number; now?: () => number }) {
    this.#read = options.read;
    this.#freshMs = options.freshMs;
    this.#now = options.now ?? Date.now;
  }

  /**
   * The answer for `key` and when it was read. An older one stands in while ESPN fails;
   * throws when there's none. After a failure it waits before asking again.
   */
  async get(key: string): Promise<{ value: T; at: number }> {
    let kept = this.#kept.get(key);
    if (!kept) {
      if (this.#kept.size >= MAX_KEYS) this.#kept.delete(this.#kept.keys().next().value!);
      this.#kept.set(key, (kept = { at: 0 }));
    }
    const now = this.#now();
    const fresh = kept.value !== undefined && now - kept.at < this.#freshMs(kept.value);
    const waiting = kept.failedAt !== undefined && now - kept.failedAt < RETRY_MS;
    if (!fresh && !waiting) {
      const entry = kept;
      entry.reading ??= this.#read(key).finally(() => (entry.reading = undefined));
      try {
        entry.value = await entry.reading;
        entry.at = this.#now();
        entry.failedAt = undefined;
      } catch {
        entry.failedAt = this.#now();
      }
    }
    if (kept.value === undefined) throw new Error('ESPN gave no answer');
    return { value: kept.value, at: kept.at };
  }
}

const RETRY_MS = 30_000;
const MAX_KEYS = 64;
