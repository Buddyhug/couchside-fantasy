/**
 * The guides the live matcher works from (HANDOFF 4.1 `epg/`, 4.3): each source's channel
 * list and the NFL and other sports programs in its guide (epg/sports.ts), read from the sources in .env while devices are
 * connected, at most hourly, or played back from a recording.
 */
import { aboutTheNfl, onBetween } from '../epg/nfl.js';
import { aboutSports } from '../epg/sports.js';
import { automapGuideIds, type GuideChannelNames } from '../epg/automap.js';
import type { GuideSource } from '../epg/sources.js';
import { whyItFailed, type GuideChannel, type GuideProgram } from '../epg/types.js';
import type { Fetch } from '../yahoo/oauth.js';
import type { SourceGuide } from './channels.js';

/** What the live hub reads its guides from. */
export interface GuideBook {
  /** Each source's channels and programs as last read, by priority. Empty until the first read. */
  guides(): readonly SourceGuide[];
  /** A device is connected: read now if the guides are stale. Resolves when that read is done. */
  wake?(): Promise<void>;
  /** Nobody is connected: stop reading. */
  idle?(): void;
}

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

/** Guides are read this often while devices are connected (HANDOFF 4.1: EPG hourly). */
export const GUIDE_READ_MS = HOUR;
/** A failed read is tried again this soon, rather than an hour later. */
export const GUIDE_RETRY_MS = 10 * MINUTE;
/** Each read keeps the NFL programs on from an hour before it to 16 hours after, as the recorder does. */
export const KEEP_BEFORE_MS = HOUR;
export const KEEP_AHEAD_MS = 16 * HOUR;

export type LiveGuidesOptions = {
  /** In priority order: the first wins when several carry a game (Source.priority). */
  sources: readonly GuideSource[];
  fetch: Fetch;
  now?: () => number;
  log: { warn(details: object, message: string): void };
  /** Called after a read changed what any source holds. */
  onChange: () => void;
};

/**
 * Reads the .env sources' channel lists and guides: when the first device connects, then
 * hourly while any is. A source that fails keeps what it last read, and is tried again in
 * 10 minutes. Failures are logged with why, never the address: it can hold a login.
 */
export class LiveGuides implements GuideBook {
  readonly #options: LiveGuidesOptions;
  readonly #now: () => number;
  readonly #held = new Map<string, { channels: GuideChannel[]; programs: GuideProgram[]; guideChannels: GuideChannelNames[] }>();
  #readAt: number | undefined;
  #nextDelay = GUIDE_READ_MS;
  #reading: Promise<void> | undefined;
  #timer: NodeJS.Timeout | undefined;
  #stop: AbortController | undefined;
  #active = false;

  constructor(options: LiveGuidesOptions) {
    this.#options = options;
    this.#now = options.now ?? Date.now;
  }

  guides(): SourceGuide[] {
    return this.#options.sources.flatMap((source, i) => {
      const held = this.#held.get(source.id);
      return held ? [{ sourceId: source.id, priority: i + 1, channels: held.channels, programs: held.programs }] : [];
    });
  }

  wake(): Promise<void> {
    this.#active = true;
    if (this.#reading) return this.#reading;
    if (this.#readAt !== undefined && this.#now() - this.#readAt < this.#nextDelay) {
      if (!this.#timer) this.#schedule(this.#nextDelay - (this.#now() - this.#readAt));
      return Promise.resolve();
    }
    return this.#read();
  }

  idle(): void {
    this.#active = false;
    clearTimeout(this.#timer);
    this.#timer = undefined;
    this.#stop?.abort();
  }

  #schedule(ms: number): void {
    clearTimeout(this.#timer);
    this.#timer = undefined;
    if (!this.#active) return;
    this.#timer = setTimeout(() => void this.#read(), Math.max(0, ms));
    this.#timer.unref?.();
  }

  #read(): Promise<void> {
    clearTimeout(this.#timer);
    this.#timer = undefined;
    const stop = new AbortController();
    this.#stop = stop;
    const reading = this.#readAll(stop.signal)
      .catch((err: unknown) => {
        this.#options.log.warn({ err: String(err) }, 'reading the guides failed');
        return false;
      })
      .then((ok) => {
        this.#reading = undefined;
        if (stop.signal.aborted) return;
        this.#readAt = this.#now();
        this.#nextDelay = ok ? GUIDE_READ_MS : GUIDE_RETRY_MS;
        this.#schedule(this.#nextDelay);
      });
    this.#reading = reading;
    return reading;
  }

  /** One read of every source. Resolves with whether every source answered. */
  async #readAll(signal: AbortSignal): Promise<boolean> {
    const at = this.#now();
    const from = at - KEEP_BEFORE_MS;
    const to = at + KEEP_AHEAD_MS;
    // The dates first: they rule out most of a guide's week for less than reading every description.
    const keep = (p: GuideProgram) => onBetween(p, from, to) && (aboutTheNfl(p) || aboutSports(p));
    const reading = { fetch: this.#options.fetch, signal };
    let changed = false;
    let ok = true;

    for (const source of this.#options.sources) {
      if (signal.aborted) return ok;
      let channels: GuideChannel[];
      let playlistGuide: string | undefined;
      try {
        const read = await source.channels(reading);
        channels = read.channels;
        playlistGuide = read.guideUrl;
      } catch (err) {
        if (signal.aborted) return ok;
        ok = false;
        this.#options.log.warn({ source: source.label, why: whyItFailed(err) }, "a source's channel list couldn't be read");
        continue;
      }
      let programs: GuideProgram[];
      let guideChannels: GuideChannelNames[];
      try {
        const guide = await source.guide(keep, reading, playlistGuide);
        programs = guide.programs;
        guideChannels = guide.channels;
      } catch (err) {
        if (signal.aborted) return ok;
        ok = false;
        this.#options.log.warn({ source: source.label, why: whyItFailed(err) }, "a source's guide couldn't be read");
        // The channels are new, but the programs are the last ones read.
        programs = this.#held.get(source.id)?.programs ?? [];
        guideChannels = this.#held.get(source.id)?.guideChannels ?? [];
      }
      // Channels the playlist gives no usable guide id get one from the guide's channel names.
      channels = automapGuideIds(channels, guideChannels).channels;
      const before = this.#held.get(source.id);
      const next = { channels, programs, guideChannels };
      if (!before || JSON.stringify(before) !== JSON.stringify(next)) {
        this.#held.set(source.id, next);
        changed = true;
      }
    }
    if (changed) this.#options.onChange();
    return ok;
  }
}
