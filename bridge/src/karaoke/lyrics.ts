import { z } from 'zod';

/** One sung line: when it starts, and (with word timing) when each word starts. Times are ms from the song's start. */
export type LyricWord = { startMs: number; text: string };
export type LyricLine = { startMs: number; endMs: number; text: string; words?: LyricWord[] };
export type Lyrics = { source: 'file' | 'lrclib'; synced: boolean; lines: LyricLine[] };

const TIME = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
const WORD_TIME = /<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>/g;

function ms(min: string, sec: string, frac: string | undefined): number {
  const f = frac ? Number(frac.padEnd(3, '0').slice(0, 3)) : 0;
  return Number(min) * 60_000 + Number(sec) * 1000 + f;
}

/** A line's text without the enhanced-LRC word times, and the words with their times when it has them. */
function words(raw: string, lineStart: number): { text: string; words?: LyricWord[] } {
  const marks = [...raw.matchAll(WORD_TIME)];
  if (marks.length === 0) return { text: raw.trim() };
  const out: LyricWord[] = [];
  const lead = raw.slice(0, marks[0]!.index).trim();
  if (lead) out.push({ startMs: lineStart, text: lead });
  marks.forEach((m, i) => {
    const end = i + 1 < marks.length ? marks[i + 1]!.index : raw.length;
    const text = raw.slice(m.index + m[0].length, end).trim();
    if (text) out.push({ startMs: ms(m[1]!, m[2]!, m[3]), text });
  });
  return { text: out.map((w) => w.text).join(' '), words: out };
}

/**
 * Reads LRC lyrics, plain or enhanced (`<mm:ss.xx>` before each word). A line with several times is sung
 * at each. `[offset:+500]` moves every line later by that many ms. Lines end where the next starts.
 * Text with no times at all comes back unsynced, one line per row, so it can still be shown.
 */
export function parseLrc(text: string, source: Lyrics['source'] = 'file'): Lyrics | null {
  let offset = 0;
  const lines: Omit<LyricLine, 'endMs'>[] = [];
  const plain: string[] = [];
  for (const row of text.replace(/^\uFEFF/, '').split(/\r?\n/)) {
    const off = /^\[offset:\s*([+-]?\d+)\]/i.exec(row);
    if (off) {
      offset = Number(off[1]);
      continue;
    }
    if (/^\[(ar|ti|al|au|by|length|re|ve|la|#):/i.test(row)) continue;
    const times = [...row.matchAll(TIME)];
    if (times.length === 0) {
      if (row.trim()) plain.push(row.trim());
      continue;
    }
    const last = times[times.length - 1]!;
    const rest = row.slice(last.index + last[0].length);
    for (const t of times) {
      const start = ms(t[1]!, t[2]!, t[3]);
      lines.push({ startMs: start, ...words(rest, start) });
    }
  }
  if (lines.length === 0) {
    return plain.length ? { source, synced: false, lines: plain.map((t) => ({ startMs: 0, endMs: 0, text: t })) } : null;
  }
  // LRC's offset: a positive value shows lyrics sooner.
  const shifted = lines
    .map((l) => ({ ...l, startMs: Math.max(0, l.startMs - offset), words: l.words?.map((w) => ({ ...w, startMs: Math.max(0, w.startMs - offset) })) }))
    .sort((a, b) => a.startMs - b.startMs);
  const out: LyricLine[] = shifted.map((l, i) => {
    const next = shifted[i + 1];
    const endMs = next ? next.startMs : l.startMs + 5000;
    const line: LyricLine = { startMs: l.startMs, endMs, text: l.text };
    if (l.words) line.words = l.words;
    return line;
  });
  // Empty timed lines mark where singing pauses: they end the line before them and aren't shown.
  return { source, synced: true, lines: out.filter((l) => l.text.length > 0) };
}

const lrclibAnswer = z.array(
  z.object({
    trackName: z.string().catch(''),
    artistName: z.string().catch(''),
    duration: z.number().catch(0),
    instrumental: z.boolean().catch(false),
    syncedLyrics: z.string().nullable().catch(null),
    plainLyrics: z.string().nullable().catch(null),
  }),
);

type Fetch = typeof globalThis.fetch;
const HIT_MS = 24 * 60 * 60_000;
const MISS_MS = 60 * 60_000;
const MAX_ENTRIES = 300;

/**
 * Timed lyrics by song name from LRCLIB (lrclib.net): free and keyless, but crowd-sourced and not licensed by
 * the publishers, so it's for home use. Answers are kept in memory for a day (a miss for an hour), never on disk.
 */
export class LrclibLyrics {
  private readonly kept = new Map<string, { at: number; lyrics: Lyrics | null }>();

  constructor(
    private readonly fetch: Fetch = globalThis.fetch,
    private readonly now: () => number = Date.now,
    private readonly base = 'https://lrclib.net',
  ) {}

  /** [within]: how far a version's length may be from [durationMs]. */
  async find(title: string, artist: string, durationMs?: number, within = 15_000): Promise<Lyrics | null> {
    const key = `${title.toLowerCase()}|${artist.toLowerCase()}|${durationMs ? Math.round(durationMs / 2000) : ''}|${within}`;
    const hit = this.kept.get(key);
    if (hit && this.now() - hit.at < (hit.lyrics ? HIT_MS : MISS_MS)) return hit.lyrics;
    const url = new URL('/api/search', this.base);
    url.searchParams.set('track_name', title);
    if (artist) url.searchParams.set('artist_name', artist);
    const res = await this.fetch(url, { headers: { 'User-Agent': 'Couchside-karaoke/0.1', Accept: 'application/json' }, signal: AbortSignal.timeout(8000) });
    if (!res.ok) throw new Error(`LRCLIB answered ${res.status}`);
    const parsed = lrclibAnswer.safeParse(await res.json());
    const candidates = (parsed.success ? parsed.data : []).filter((c) => !c.instrumental && (c.syncedLyrics || c.plainLyrics));
    // Synced first; then the one whose length is closest to the file's, when we know it.
    const off = (c: (typeof candidates)[number]) => (durationMs ? Math.abs(c.duration * 1000 - durationMs) : 0);
    candidates.sort((a, b) => Number(Boolean(b.syncedLyrics)) - Number(Boolean(a.syncedLyrics)) || off(a) - off(b));
    const best = candidates.find((c) => !durationMs || off(c) < within) ?? null;
    const lyrics = best ? parseLrc(best.syncedLyrics ?? best.plainLyrics ?? '', 'lrclib') : null;
    if (this.kept.size >= MAX_ENTRIES) this.kept.delete(this.kept.keys().next().value!);
    this.kept.set(key, { at: this.now(), lyrics });
    return lyrics;
  }
}
