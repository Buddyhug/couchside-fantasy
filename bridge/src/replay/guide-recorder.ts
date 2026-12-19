import { setTimeout as delay } from 'node:timers/promises';
import { aboutTheNfl, onBetween } from '../epg/nfl.js';
import type { GuideSource } from '../epg/sources.js';
import { GuideError, whyItFailed, type GuideChannel, type GuideProgram } from '../epg/types.js';
import type { XmltvRead } from '../epg/xmltv.js';
import type { Game } from '../feed/types.js';
import type { Fetch } from '../yahoo/oauth.js';
import type { RecordingEntry, RecordingHeader } from './recording.js';

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

/** Guides are read again this long before each kickoff, for listings that changed during the day. */
export const KICKOFF_LEAD_MS = 30 * MINUTE;
/** But no sooner than this after the last read: a big guide takes minutes to read. */
export const MIN_GAP_MS = HOUR;
/** Each read keeps the NFL programs on from an hour before it to 16 hours after: the rest of the game day. */
export const KEEP_BEFORE_MS = HOUR;
export const KEEP_AHEAD_MS = 16 * HOUR;
/** While no read is due, the games are looked at again this often, in case a kickoff moves. */
const RECHECK_MS = 5 * MINUTE;

/** A recorded channel list: what matching needs of each live channel, never its link. */
export type RecordedChannels = { channels: GuideChannel[]; skipped: number };

/** A recorded guide read: its NFL programs around the game day, and how much the guide held. */
export type RecordedPrograms = XmltvRead & { window: { from: string; to: string } };

/** The recording's source ids for a guide source: its channel list, and the NFL programs from its guide. */
export function guideSourceIds(source: GuideSource): { channels: string; programs: string } {
  return { channels: `guide:${source.id}:channels`, programs: `guide:${source.id}:programs` };
}

/** The guide sources, for a recording's header: their addresses, without the login. */
export function guideSourceInfo(sources: readonly GuideSource[]): RecordingHeader['sources'] {
  return sources.flatMap((source) => {
    const ids = guideSourceIds(source);
    return [
      { id: ids.channels, url: source.places.channels },
      { id: ids.programs, url: source.places.guide },
    ];
  });
}

export type GuideRecorderOptions = {
  /** Where entries go: the same writer as the scoreboard's, one write at a time. */
  write: (entry: RecordingEntry) => Promise<void>;
  sources: readonly GuideSource[];
  /** The games as the scoreboard recorder last saw them, or undefined before its first answer. */
  games: () => readonly Game[] | undefined;
  fetch: Fetch;
  /** Stops between reads, or cancels the read in flight. */
  signal?: AbortSignal;
  now?: () => number;
  sleep?: (ms: number, signal?: AbortSignal) => Promise<void>;
  /** Called after each source is read, for progress lines. */
  onRead?: (read: GuideRead) => void;
};

/** What one read of one source found, for progress lines. */
export type GuideRead = {
  at: number;
  label: string;
  /** Live channels in the channel list, when it could be read. */
  channels?: number;
  /** Programs about the NFL kept from the guide, when it could be read. */
  programs?: number;
  /** Every program in the guide. */
  seen?: number;
  /** What couldn't be read, and why, without addresses: "its guide couldn't be read: it answered HTTP 403". */
  errors: string[];
  /** Whether the channel list or the programs differed from the last read, and so were written. */
  changed: boolean;
};

export type GuideRecorderResult = { reads: number; recorded: number; failures: number };

/**
 * Records each source's channel list and the NFL programs in its guide through a game
 * day (HANDOFF 4.1 and 4.3), so the game-to-channel matcher can be built and checked
 * against a real Sunday on a weekday. It reads when it starts, then 30 minutes before
 * each kickoff still ahead, at least an hour apart. Each answer is written only when it
 * differs from the source's last one; a failure is written with what went wrong, never
 * the address. Runs until the signal fires, which the record command does when the
 * day's games are over.
 */
export async function recordGuides(options: GuideRecorderOptions): Promise<GuideRecorderResult> {
  const now = options.now ?? Date.now;
  const sleep = options.sleep ?? ((ms: number, signal?: AbortSignal) => delay(ms, undefined, { signal }));
  const { signal, write } = options;
  const lastBody = new Map<string, string>();
  const counts = { reads: 0, recorded: 0, failures: 0 };
  let lastRead: number | undefined;

  /** Writes a source's answer, if it differs from the last; `same` is what's compared. */
  async function answer(source: string, body: unknown, same: unknown, started: number): Promise<boolean> {
    const key = JSON.stringify(same);
    if (lastBody.get(source) === key) return false;
    lastBody.set(source, key);
    const at = now();
    await write({ t: new Date(at).toISOString(), source, status: 200, ms: at - started, body });
    counts.recorded++;
    return true;
  }

  async function failure(source: string, what: 'channel list' | 'guide', err: unknown, started: number, read: GuideRead): Promise<void> {
    const error = whyItFailed(err);
    read.errors.push(`its ${what} couldn't be read: ${error}`);
    const at = now();
    const status = err instanceof GuideError && err.status !== undefined ? { status: err.status } : {};
    await write({ t: new Date(at).toISOString(), source, error, ms: at - started, ...status });
    counts.failures++;
  }

  async function readSource(source: GuideSource, at: number): Promise<GuideRead | undefined> {
    const ids = guideSourceIds(source);
    const read: GuideRead = { at, label: source.label, errors: [], changed: false };
    const reading = { fetch: options.fetch, ...(signal ? { signal } : {}) };

    let playlistGuide: string | undefined;
    let channelsFailed = false;
    let started = now();
    try {
      const { channels, skipped, guideUrl } = await source.channels(reading);
      // The playlist's own guide link stays out of the recording: it can carry a login.
      playlistGuide = guideUrl;
      read.channels = channels.length;
      const body: RecordedChannels = { channels, skipped };
      if (await answer(ids.channels, body, body, started)) read.changed = true;
    } catch (err) {
      if (signal?.aborted) return undefined;
      channelsFailed = true;
      await failure(ids.channels, 'channel list', err, started, read);
    }

    started = now();
    if (channelsFailed && source.guideFromPlaylist) {
      await failure(ids.programs, 'guide', new GuideError('its address is in the playlist, which couldn\'t be read', 'format'), started, read);
      return read;
    }
    const from = at - KEEP_BEFORE_MS;
    const to = at + KEEP_AHEAD_MS;
    try {
      const guide = await source.guide((p: GuideProgram) => aboutTheNfl(p) && onBetween(p, from, to), reading, playlistGuide);
      read.programs = guide.programs.length;
      read.seen = guide.seen;
      const body: RecordedPrograms = { window: { from: new Date(from).toISOString(), to: new Date(to).toISOString() }, ...guide };
      // The window moves with every read; the guide's contents are what's compared.
      if (await answer(ids.programs, body, guide, started)) read.changed = true;
    } catch (err) {
      if (signal?.aborted) return undefined;
      await failure(ids.programs, 'guide', err, started, read);
    }
    return read;
  }

  for (;;) {
    if (signal?.aborted) return counts;
    const at = now();
    const due = lastRead === undefined ? at : nextReadAt(options.games(), lastRead);
    if (due !== undefined && due <= at) {
      lastRead = at;
      counts.reads++;
      for (const source of options.sources) {
        const read = await readSource(source, at);
        if (!read) return counts;
        options.onRead?.(read);
      }
      continue;
    }
    try {
      await sleep(due === undefined ? RECHECK_MS : Math.min(due - at, RECHECK_MS), signal);
    } catch {
      return counts;
    }
  }
}

/**
 * When the guides are next due: 30 minutes before the first kickoff still ahead whose
 * read would come at least an hour after the last one, or undefined when none is left.
 */
export function nextReadAt(games: readonly Game[] | undefined, lastRead: number): number | undefined {
  const kickoffs = [...new Set((games ?? []).filter((g) => g.status === 'pre').map((g) => Date.parse(g.kickoff)))]
    .filter(Number.isFinite)
    .sort((a, b) => a - b);
  for (const kickoff of kickoffs) {
    const at = kickoff - KICKOFF_LEAD_MS;
    if (at >= lastRead + MIN_GAP_MS) return at;
  }
  return undefined;
}
