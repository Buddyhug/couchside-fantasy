/**
 * A source's guide, made ready for matching once.
 *
 * Matching asks the same things of every channel and listing again for each game: when it's
 * on, what the channel is called without "US:" and "HD", whether the listing is about hockey.
 * A big provider has 20,000 channels, and a college basketball Saturday 50 games. So each
 * answer is worked out the first time it's asked for, and kept for as long as the guide is:
 * until the next read replaces it (match/guides.ts).
 */
import { airtime } from '../epg/nfl.js';
import type { GuideChannel, GuideProgram } from '../epg/types.js';
import { EVENT_SHAPE } from './events.js';

/** A program on a channel the source has, with its times read (ms). */
export type Listed = { program: GuideProgram; channels: GuideChannel[]; start: number; stop: number };

export class GuideIndex {
  /** Every program on a channel the source has, in the guide's order. */
  readonly listed: readonly Listed[];
  /** Channels whose names could be a game's (EVENT_SHAPE), in the source's order. */
  readonly events: readonly GuideChannel[];
  readonly #kept = new Map<unknown, unknown>();

  constructor(
    readonly channels: readonly GuideChannel[],
    programs: readonly GuideProgram[],
  ) {
    const carriers = new Map<string, GuideChannel[]>();
    for (const channel of channels) {
      if (!channel.guideId) continue;
      const list = carriers.get(channel.guideId);
      if (list) list.push(channel);
      else carriers.set(channel.guideId, [channel]);
    }
    const listed: Listed[] = [];
    for (const program of programs) {
      const on = carriers.get(program.channel);
      if (on) listed.push({ program, channels: on, ...airtime(program) });
    }
    this.listed = listed;
    this.events = channels.filter((c) => EVENT_SHAPE.test(c.name));
  }

  /** What `make` works out from this guide, the first time `key` is asked for; the same again after that. */
  once<T>(key: unknown, make: (index: GuideIndex) => T): T {
    if (!this.#kept.has(key)) this.#kept.set(key, make(this));
    return this.#kept.get(key) as T;
  }
}

/** Each guide's index, held only as long as something else holds the guide. */
const made = new WeakMap<readonly GuideChannel[], WeakMap<readonly GuideProgram[], GuideIndex>>();

/** The index of a source's channels and programs. Neither list is changed once it's been handed to the matcher: a read makes new ones. */
export function indexOf({ channels, programs }: { channels: readonly GuideChannel[]; programs: readonly GuideProgram[] }): GuideIndex {
  let forChannels = made.get(channels);
  if (!forChannels) made.set(channels, (forChannels = new WeakMap()));
  let index = forChannels.get(programs);
  if (!index) forChannels.set(programs, (index = new GuideIndex(channels, programs)));
  return index;
}
