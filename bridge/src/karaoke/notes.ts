import type { Lyrics } from './lyrics.js';

/** One note to sing: when, how long, which pitch (MIDI number: 60 is middle C) and its syllable. */
export type SungNote = { startMs: number; durMs: number; pitch: number; text: string; kind: 'normal' | 'golden' | 'freestyle' | 'rap' };
export type NoteLine = { startMs: number; endMs: number; notes: SungNote[] };
/** `second`: a duet's other singer. `heard`: made by listening to the split-off vocals, not written by a person. */
export type SongNotes = { lines: NoteLine[]; duet: boolean; second?: NoteLine[]; heard?: boolean };

const KIND: Record<string, SungNote['kind']> = { ':': 'normal', '*': 'golden', F: 'freestyle', R: 'rap', G: 'rap' };

/**
 * The notes of an UltraStar `.txt`: `#BPM` (in quarter beats, as UltraStar counts), `#GAP` in ms,
 * then `: start length pitch syllable` rows, `-` line breaks and `E` at the end. Pitch 0 is middle C.
 * In a duet, `P1` and `P2` start each singer's part, and `P3` a part both sing. Null when the file has no notes.
 */
export function parseUltraStar(text: string): SongNotes | null {
  let bpm = 0;
  let gap = 0;
  let relative = false;
  let offset = 0;
  let player = 1;
  const parts: [NoteLine[], NoteLine[]] = [[], []];
  let current: SungNote[] = [];
  const beatMs = () => 60_000 / (bpm * 4);
  const close = (breakBeat?: number) => {
    if (current.length) {
      const last = current[current.length - 1]!;
      const end = breakBeat !== undefined ? Math.max(last.startMs + last.durMs, gap + breakBeat * beatMs()) : last.startMs + last.durMs;
      const sung = { startMs: current[0]!.startMs, endMs: Math.round(end), notes: current };
      if (player !== 2) parts[0].push(sung);
      if (player !== 1) parts[1].push(sung);
    }
    current = [];
  };
  for (const raw of text.split(/\r?\n/)) {
    const line = raw.replace(/^\uFEFF/, '');
    if (line.startsWith('#')) {
      const [key, ...rest] = line.slice(1).split(':');
      const value = rest.join(':').trim().replace(',', '.');
      if (key?.toUpperCase() === 'BPM') bpm = Number(value) || 0;
      if (key?.toUpperCase() === 'GAP') gap = Number(value) || 0;
      if (key?.toUpperCase() === 'RELATIVE') relative = value.toLowerCase() === 'yes';
      continue;
    }
    if (!bpm) continue;
    const tag = line.charAt(0);
    if (tag === 'E') break;
    if (tag === 'P') {
      close();
      const who = Number(line.slice(1).trim());
      player = who === 2 || who === 3 ? who : 1;
      // Relative beats start over with each part.
      offset = 0;
      continue;
    }
    if (tag === '-') {
      const nums = line.slice(1).trim().split(/\s+/).map(Number);
      close(Number.isFinite(nums[0]) ? (nums[0] ?? 0) + offset : undefined);
      if (relative) offset += Number.isFinite(nums[1]) ? nums[1]! : nums[0] ?? 0;
      continue;
    }
    const kind = KIND[tag];
    if (!kind) continue;
    const m = /^.\s+(-?\d+)\s+(\d+)\s+(-?\d+)\s?(.*)$/.exec(line);
    if (!m) continue;
    const start = Number(m[1]) + offset;
    current.push({
      startMs: Math.round(gap + start * beatMs()),
      durMs: Math.max(1, Math.round(Number(m[2]) * beatMs())),
      pitch: Number(m[3]) + 60,
      text: m[4] ?? '',
      kind,
    });
  }
  close();
  for (const part of parts) part.sort((a, b) => a.startMs - b.startMs);
  const [first, second] = parts;
  if (first.length && second.length) return { lines: first, second, duet: true };
  const lines = first.length ? first : second;
  return lines.length ? { lines, duet: false } : null;
}

/** The words of the notes, as timed lyrics: one line per note line, each syllable timed. A duet's two parts are put together. */
export function lyricsFromNotes(notes: SongNotes): Lyrics {
  const words = (l: NoteLine) => l.notes.map((n) => n.text).join('');
  const others = (notes.second ?? []).filter((l) => !notes.lines.some((m) => m.startMs === l.startMs && words(m) === words(l)));
  const lines = [...notes.lines, ...others].sort((a, b) => a.startMs - b.startMs);
  return {
    source: 'file',
    synced: true,
    lines: lines.map((l) => ({
      startMs: l.startMs,
      endMs: l.endMs,
      text: words(l).replace(/~/g, '').trim(),
      words: l.notes.map((n) => ({ startMs: n.startMs, text: n.text.replace(/~/g, '') })),
    })),
  };
}
