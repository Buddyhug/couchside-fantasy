import { setImmediate as breathe } from 'node:timers/promises';
import type { LyricLine, Lyrics } from './lyrics.js';
import type { NoteLine, SongNotes, SungNote } from './notes.js';

/** A note heard in the singer's voice, before it has a word. */
export type HeardNote = { startMs: number; durMs: number; pitch: number };

const WINDOW_S = 0.093;
const HOP_S = 0.0232;
const MIN_HZ = 75;
const MAX_HZ = 1000;
const CLEAR = 0.2;
/** Shorter than this isn't a note anyone could sing back. */
const MIN_NOTE_MS = 110;

/** The pitch at each step, as MIDI numbers with cents, or NaN where nobody sings. YIN, as on the TV. */
async function pitchTrack(samples: Float32Array, sampleRate: number): Promise<{ track: Float64Array; hopMs: number }> {
  const size = Math.round(WINDOW_S * sampleRate);
  const hop = Math.round(HOP_S * sampleRate);
  const maxLag = Math.floor(sampleRate / MIN_HZ);
  const minLag = Math.max(2, Math.floor(sampleRate / MAX_HZ));
  const inner = size - maxLag;
  const count = Math.max(0, Math.floor((samples.length - size) / hop) + 1);
  const loud = new Float64Array(count);
  for (let f = 0; f < count; f++) {
    let sum = 0;
    for (let i = f * hop, end = i + size; i < end; i++) sum += samples[i]! * samples[i]!;
    loud[f] = Math.sqrt(sum / size);
  }
  // What counts as silence follows the song: the leftovers of the band in the vocals are far quieter than the singer.
  const sorted = Float64Array.from(loud).sort();
  const quiet = Math.max(0.004, (sorted[Math.floor(count * 0.95)] ?? 0) * 0.08);

  const track = new Float64Array(count).fill(NaN);
  const curve = new Float64Array(maxLag + 1);
  for (let f = 0; f < count; f++) {
    // Minutes of music in one go would hold up every other request the bridge gets.
    if (f % 50 === 49) await breathe();
    if (loud[f]! < quiet) continue;
    const base = f * hop;
    let running = 0;
    curve[0] = 1;
    for (let lag = 1; lag <= maxLag; lag++) {
      let sum = 0;
      for (let i = base, end = base + inner; i < end; i++) {
        const d = samples[i]! - samples[i + lag]!;
        sum += d * d;
      }
      running += sum;
      curve[lag] = running === 0 ? 1 : (sum * lag) / running;
    }
    let lag = minLag;
    while (lag <= maxLag && curve[lag]! >= CLEAR) lag++;
    if (lag > maxLag) continue;
    while (lag < maxLag && curve[lag + 1]! < curve[lag]!) lag++;
    let exact = lag;
    if (lag < maxLag) {
      const a = curve[lag - 1]!;
      const b = curve[lag]!;
      const c = curve[lag + 1]!;
      const shift = (a - c) / (2 * (a - 2 * b + c));
      if (Number.isFinite(shift) && Math.abs(shift) < 1) exact += shift;
    }
    track[f] = 69 + 12 * Math.log2(sampleRate / exact / 440);
  }
  return { track, hopMs: (hop / sampleRate) * 1000 };
}

const median = (values: number[]): number => {
  const s = [...values].sort((a, b) => a - b);
  return s[Math.floor(s.length / 2)]!;
};

/** The notes in a singer's voice: held pitches, split where the voice stops or moves to another note. */
export async function hearNotes(samples: Float32Array, sampleRate: number): Promise<HeardNote[]> {
  const { track, hopMs } = await pitchTrack(samples, sampleRate);
  // One stray step (a consonant, an octave slip) shouldn't cut a note.
  const smooth = Array.from(track, (v, i) => {
    if (Number.isNaN(v)) return NaN;
    const near = [];
    for (let k = Math.max(0, i - 2); k <= Math.min(track.length - 1, i + 2); k++) if (!Number.isNaN(track[k]!)) near.push(track[k]!);
    return median(near);
  });
  const windowMs = WINDOW_S * 1000;
  const notes: HeardNote[] = [];
  let from = -1;
  let held: number[] = [];
  let away = 0;
  let silent = 0;
  const close = (end: number) => {
    if (from >= 0 && held.length) {
      // A step looks at a window of sound: the note is around its middle.
      const startMs = from * hopMs + windowMs / 2 - hopMs / 2;
      const durMs = (end - from) * hopMs;
      if (durMs >= MIN_NOTE_MS) notes.push({ startMs: Math.round(startMs), durMs: Math.round(durMs), pitch: Math.round(median(held)) });
    }
    from = -1;
    held = [];
    away = 0;
    silent = 0;
  };
  for (let i = 0; i < smooth.length; i++) {
    const p = smooth[i]!;
    if (Number.isNaN(p)) {
      if (from >= 0 && ++silent >= 3) close(i - silent + 1);
      continue;
    }
    silent = 0;
    if (from < 0) {
      from = i;
      held = [p];
      continue;
    }
    // Vibrato swings around a note; a new note stays away from it.
    if (Math.abs(p - median(held.slice(-12))) > 0.8) {
      if (++away >= 4) {
        const start = i - away + 1;
        close(start);
        from = start;
        held = smooth.slice(start, i + 1).filter((v) => !Number.isNaN(v));
      }
    } else {
      away = 0;
      held.push(p);
    }
  }
  close(smooth.length - silent);
  return notes;
}

/** A line's words spread over its notes: by their own times when they have them, else in order, by length. */
function giveWords(line: LyricLine, notes: HeardNote[]): SungNote[] {
  const text: string[] = notes.map(() => '');
  const put = (i: number, word: string) => {
    text[i] = text[i] ? `${text[i]} ${word}` : word;
  };
  if (line.words?.length) {
    for (const w of line.words) {
      let best = 0;
      notes.forEach((n, i) => {
        if (Math.abs(n.startMs - w.startMs) < Math.abs(notes[best]!.startMs - w.startMs)) best = i;
      });
      if (w.text.trim()) put(best, w.text.trim());
    }
  } else {
    const words = line.text.split(/\s+/).filter(Boolean);
    const letters = words.reduce((n, w) => n + w.length, 0) || 1;
    let before = 0;
    let last = -1;
    words.forEach((w, j) => {
      const at = Math.floor((before / letters) * notes.length);
      // Each word gets a note of its own while there are enough to go round.
      const left = words.length - j;
      const spare = notes.length - left;
      const i = words.length <= notes.length ? Math.min(Math.max(at, last + 1), spare) : Math.min(at, notes.length - 1);
      put(i, w);
      last = i;
      before += w.length;
    });
  }
  // As in UltraStar files, a new word carries the space before it, so the pieces join back into the line.
  const first = text.findIndex(Boolean);
  return notes.map((n, i) => ({ ...n, text: text[i] && i > first ? ` ${text[i]}` : text[i]!, kind: 'normal' as const }));
}

const lineOf = (notes: SungNote[]): NoteLine => {
  const last = notes[notes.length - 1]!;
  return { startMs: notes[0]!.startMs, endMs: last.startMs + last.durMs, notes };
};

/**
 * Lines of notes to sing, from what was heard in the singer's voice. Timed lyrics say where lines start
 * and which words they hold; without them, lines break where the singer takes a breath and have no words.
 */
export function notesFromVoice(heard: HeardNote[], lyrics: Lyrics | null): SongNotes | null {
  if (heard.length === 0) return null;
  const lines: NoteLine[] = [];
  if (lyrics?.synced && lyrics.lines.length) {
    const groups = lyrics.lines.map((): HeardNote[] => []);
    let at = 0;
    for (const n of heard) {
      // A little early still belongs to the line coming: LRC times are typed by hand.
      while (at + 1 < lyrics.lines.length && n.startMs + Math.min(n.durMs / 2, 250) >= lyrics.lines[at + 1]!.startMs) at++;
      if (n.startMs + n.durMs / 2 < lyrics.lines[0]!.startMs - 250) continue;
      groups[at]!.push(n);
    }
    groups.forEach((g, i) => {
      if (g.length) lines.push(lineOf(giveWords(lyrics.lines[i]!, g)));
    });
  } else {
    let group: SungNote[] = [];
    for (const n of heard) {
      const last = group[group.length - 1];
      if (last && (n.startMs - last.startMs - last.durMs > 700 || n.startMs - group[0]!.startMs > 8000)) {
        lines.push(lineOf(group));
        group = [];
      }
      group.push({ ...n, text: '', kind: 'normal' });
    }
    if (group.length) lines.push(lineOf(group));
  }
  return lines.length ? { lines, duet: false } : null;
}
