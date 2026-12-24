import { spawn } from 'node:child_process';
import { mkdir, rm } from 'node:fs/promises';
import { constants, setPriority } from 'node:os';
import { join } from 'node:path';
import { z } from 'zod';
import type { LibrarySong, SongLibrary } from './library.js';
import { AUTOMATIC, FROM_LRCLIB, toLrc, type LrclibLyrics, type LyricLine, type LyricWord } from './lyrics.js';
import type { StemMaker } from './stems.js';
import { readVocals, writeVocals } from './wav.js';

/**
 * Timed words for songs nobody has lyrics for: Whisper listens to the singer's split-off voice on this PC,
 * and what it hears is saved as an .lrc beside the song, marked as automatic. Songs with an .lrc, an
 * UltraStar file or timed lyrics on LRCLIB are left alone, and a file that's there is never replaced.
 */

/** `off` (Whisper isn't installed), `none` (not made, or not needed), `waiting`, `working`, `failed`, or `silent` (no words heard). */
export type WordState = 'off' | 'none' | 'waiting' | 'working' | 'failed' | 'silent';

export type HeardWord = { startMs: number; endMs: number; text: string };

/** The words sung in the WAV [voice], in the groups it was heard in. */
export type Listener = (voice: string, signal: AbortSignal) => Promise<HeardWord[][]>;

const LIMIT_MS = 60 * 60_000;

// Whisper goes on from what it just wrote unless told not to, and then repeats a line through a whole song.
const SCRIPT = `
import json, sys
sys.stdout.reconfigure(encoding='utf-8')
from faster_whisper import WhisperModel
model = WhisperModel(sys.argv[2], device='cpu', compute_type='int8')
segments, info = model.transcribe(sys.argv[1], beam_size=5, word_timestamps=True, condition_on_previous_text=False, hallucination_silence_threshold=2)
out = [[{'startMs': round(w.start * 1000), 'endMs': round(w.end * 1000), 'text': w.word.strip()} for w in (s.words or [])] for s in segments]
print(json.dumps(out, ensure_ascii=False))
`;

const heardSchema = z.array(z.array(z.object({ startMs: z.number(), endMs: z.number(), text: z.string() })));

/** Runs [script] in [python], below normal priority, and answers what it printed. */
function python(command: string, script: string, args: string[], signal: AbortSignal): Promise<string> {
  return new Promise((resolve, reject) => {
    const child = spawn(command, ['-', ...args], {
      signal,
      stdio: ['pipe', 'pipe', 'pipe'],
      windowsHide: true,
      env: { ...process.env, PYTHONIOENCODING: 'utf-8', PYTHONUTF8: '1', HF_HUB_DISABLE_SYMLINKS_WARNING: '1' },
    });
    const out: Buffer[] = [];
    let said = '';
    child.stdout.on('data', (d: Buffer) => out.push(d));
    child.stderr.on('data', (d: Buffer) => {
      said = (said + d.toString('utf8')).slice(-2000);
    });
    child.once('spawn', () => {
      try {
        if (child.pid) setPriority(child.pid, constants.priority.PRIORITY_BELOW_NORMAL);
      } catch {
        // It just runs at the usual priority.
      }
    });
    child.once('error', reject);
    child.once('close', (code) => {
      const why = said.split(/[\r\n]+/).map((l) => l.trim()).filter((l) => l && !/\d+%\|/.test(l)).pop();
      if (code === 0) resolve(Buffer.concat(out).toString('utf8'));
      else reject(new Error(why ?? `Whisper stopped (code ${code})`));
    });
    // A Python that stops at once closes this first; its exit code says why.
    child.stdin.on('error', () => {});
    child.stdin.end(script);
  });
}

/** faster-whisper (https://github.com/SYSTRAN/faster-whisper) in the Python at [command], with [model]. */
export function whisper(command: string, model: string): Listener {
  return async (voice, signal) => heardSchema.parse(JSON.parse(await python(command, SCRIPT, [voice, model], signal)));
}

/** Whether the Python at [command] has faster-whisper. */
export async function hasWhisper(command: string): Promise<boolean> {
  try {
    await python(command, "import importlib.util, sys\nsys.exit(0 if importlib.util.find_spec('faster_whisper') else 1)\n", [], AbortSignal.timeout(60_000));
    return true;
  } catch {
    return false;
  }
}

const FRAME_MS = 20;

/** Which 20 ms frames of a voice have singing in them. */
export function voicedFrames(samples: Float32Array, sampleRate: number): boolean[] {
  const size = Math.max(1, Math.round((sampleRate * FRAME_MS) / 1000));
  const levels: number[] = [];
  for (let at = 0; at < samples.length; at += size) {
    const end = Math.min(samples.length, at + size);
    let sum = 0;
    for (let i = at; i < end; i++) sum += samples[i]! * samples[i]!;
    levels.push(Math.sqrt(sum / (end - at)));
  }
  const loud = [...levels].sort((a, b) => a - b)[Math.floor(levels.length * 0.95)] ?? 0;
  const least = Math.max(0.004, loud * 0.06);
  return levels.map((l) => l > least);
}

/** Longest line that still fits the TV and a breath. */
const MAX_LINE = 42;
const BREATH_MS = 700;

/**
 * Sung lines from what Whisper heard. It makes words up where nobody sings, so a word with no voice under
 * it goes, and one that starts in a silence starts where the voice does. Long stretches break at a breath.
 */
export function linesFrom(heard: HeardWord[][], voiced: boolean[]): LyricLine[] {
  const lines: LyricLine[] = [];
  let after = 0;
  for (const group of heard) {
    let line: HeardWord[] = [];
    const close = () => {
      if (line.length) lines.push(lineOf(line));
      line = [];
    };
    for (const w of group) {
      const text = w.text.trim();
      const from = Math.max(after, w.startMs);
      const to = Math.max(from, w.endMs);
      let first = -1;
      for (let f = Math.floor(from / FRAME_MS); f <= Math.floor(to / FRAME_MS); f++) {
        if (voiced[f]) {
          first = f;
          break;
        }
      }
      if (!text || first < 0) continue;
      const word = { startMs: Math.max(from, first * FRAME_MS), endMs: to, text };
      const last = line[line.length - 1];
      const length = line.reduce((n, x) => n + x.text.length + 1, 0) + text.length;
      if (last && (word.startMs - last.endMs > BREATH_MS || length > MAX_LINE)) close();
      line.push(word);
      after = word.endMs;
    }
    close();
  }
  return lines;
}

function lineOf(words: HeardWord[]): LyricLine {
  const timed: LyricWord[] = words.map((w) => ({ startMs: w.startMs, text: w.text }));
  return { startMs: words[0]!.startMs, endMs: words[words.length - 1]!.endMs, text: timed.map((w) => w.text).join(' '), words: timed };
}

export class WordMaker {
  private readonly states = new Map<string, { state: WordState; problem?: string }>();
  private readonly line: LibrarySong[] = [];
  private working: Promise<void> | null = null;
  private readonly stopper = new AbortController();
  private installed: Promise<boolean> | null = null;

  constructor(
    private readonly library: SongLibrary,
    private readonly stems: StemMaker,
    private readonly lyrics: LrclibLyrics | null,
    private readonly listener: Listener | null,
    private readonly check: () => Promise<boolean> = async () => true,
    private readonly log: (message: string) => void = () => {},
  ) {
    stems.onSplit = (song) => this.want(song);
  }

  async on(): Promise<boolean> {
    if (!this.listener) return false;
    this.installed ??= this.check();
    return this.installed;
  }

  async status(song: LibrarySong): Promise<{ state: WordState; problem?: string }> {
    const known = this.states.get(song.id);
    if (known) return known;
    return { state: (await this.on()) ? 'none' : 'off' };
  }

  /** Puts [song] in line when it's split and has no timed words yet. */
  async want(song: LibrarySong, front = true): Promise<void> {
    if (this.stopper.signal.aborted || song.lrcPath || song.notesPath || !(await this.on()) || !(await this.stems.file(song))) return;
    const state = this.states.get(song.id)?.state;
    if (state === 'working' || state === 'silent') return;
    const at = this.line.findIndex((s) => s.id === song.id);
    if (at >= 0) {
      if (!front) return;
      this.line.splice(at, 1);
    }
    this.states.set(song.id, { state: 'waiting' });
    if (front) this.line.unshift(song);
    else this.line.push(song);
    this.working ??= this.work();
  }

  async stop(): Promise<void> {
    this.line.length = 0;
    this.stopper.abort();
    await this.working;
  }

  /** Done when nothing is left in line. */
  async idle(): Promise<void> {
    while (this.working) await this.working;
  }

  private async work(): Promise<void> {
    while (this.line.length) {
      await this.stems.turns.run(async () => {
        const song = this.line.shift();
        if (song) await this.make(song);
      });
    }
    this.working = null;
  }

  private async make(song: LibrarySong): Promise<void> {
    this.states.set(song.id, { state: 'working' });
    const temp = join(this.library.dir ?? '', '.couchside-stems', `${song.id}.words`);
    try {
      const split = await this.stems.file(song);
      if (!split || !this.listener) throw new Error('that song is gone');
      // When LRCLIB can't be asked this fails, and the song is tried again the next time it's queued.
      const known = await this.lyrics?.find(song.title, song.artist, await this.stems.durationMs(song));
      if (known?.synced) {
        await this.library.addLyrics(song, toLrc(known.lines, FROM_LRCLIB));
        this.states.delete(song.id);
        return;
      }
      await rm(temp, { recursive: true, force: true });
      await mkdir(temp, { recursive: true });
      const voice = join(temp, 'voice.wav');
      await writeVocals(split, voice);
      const heard = await this.listener(voice, AbortSignal.any([this.stopper.signal, AbortSignal.timeout(LIMIT_MS)]));
      const { samples, sampleRate } = await readVocals(split);
      const lines = linesFrom(heard, voicedFrames(samples, sampleRate));
      if (lines.length === 0) {
        this.states.set(song.id, { state: 'silent' });
        return;
      }
      await this.library.addLyrics(song, toLrc(lines, AUTOMATIC));
      this.states.delete(song.id);
    } catch (err) {
      const problem = err instanceof Error ? err.message : String(err);
      this.states.set(song.id, { state: 'failed', problem: problem.slice(0, 300) });
      if (!this.stopper.signal.aborted) this.log(`Karaoke: couldn't write the words of "${song.title}": ${problem}`);
    } finally {
      await rm(temp, { recursive: true, force: true }).catch(() => {});
    }
  }
}
