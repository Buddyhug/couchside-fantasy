import type { Lyrics } from './lyrics.js';

/** One note to sing: when, how long, which pitch (MIDI number: 60 is middle C) and its syllable. */
export type SungNote = { startMs: number; durMs: number; pitch: number; text: string; kind: 'normal' | 'golden' | 'freestyle' | 'rap' };
export type NoteLine = { startMs: number; endMs: number; notes: SungNote[] };
/** `heard`: made by listening to the split-off vocals, not written by a person. */
export type SongNotes = { lines: NoteLine[]; duet: boolean; heard?: boolean };

const KIND: Record<string, SungNote['kind']> = { ':': 'normal', '*': 'golden', F: 'freestyle', R: 'rap', G: 'rap' };

/**
 * The notes of an UltraStar `.txt`: `#BPM` (in quarter beats, as UltraStar counts), `#GAP` in ms,
 * then `: start length pitch syllable` rows, `-` line breaks and `E` at the end. Pitch 0 is middle C.
 * A duet's second singer (`P2`) is left out for now. Null when the file has no notes.
 */
export function parseUltraStar(text: string): SongNotes | null {
  let bpm = 0;
  let gap = 0;
  let relative = false;
  let offset = 0;
  let player = 1;
  let duet = false;
  const lines: NoteLine[] = [];
  let current: SungNote[] = [];
  const beatMs = () => 60_000 / (bpm * 4);
  const close = (breakBeat?: number) => {
    if (current.length) {
      const last = current[current.length - 1]!;
      const end = breakBeat !== undefined ? Math.max(last.startMs + last.durMs, gap + breakBeat * beatMs()) : last.startMs + last.durMs;
      lines.push({ startMs: current[0]!.startMs, endMs: Math.round(end), notes: current });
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
      player = Number(line.slice(1).trim()) || 1;
      if (player > 1) duet = true;
      continue;
    }
    if (player > 1) continue;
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
  return lines.length ? { lines, duet } : null;
}

/** The words of the notes, as timed lyrics: one line per note line, each syllable timed. */
export function lyricsFromNotes(notes: SongNotes): Lyrics {
  return {
    source: 'file',
    synced: true,
    lines: notes.lines.map((l) => ({
      startMs: l.startMs,
      endMs: l.endMs,
      text: l.notes.map((n) => n.text).join('').replace(/~/g, '').trim(),
      words: l.notes.map((n) => ({ startMs: n.startMs, text: n.text.replace(/~/g, '') })),
    })),
  };
}
