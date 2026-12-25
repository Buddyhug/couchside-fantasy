import { spawn, type ChildProcess } from 'node:child_process';
import { mkdir, open, readFile, rename, rm, stat, statfs, writeFile } from 'node:fs/promises';
import { constants, setPriority } from 'node:os';
import { join } from 'node:path';
import type { LibrarySong, SongLibrary } from './library.js';
import { hearNotes, type HeardNote } from './melody.js';
import { readVocals, readWavInfo, weaveStems } from './wav.js';

/**
 * Where a song's vocal split is: `off` (Demucs isn't set up), `none` (never asked for), `waiting` in line,
 * `working`, `ready`, or `failed`.
 */
export type StemState = 'off' | 'none' | 'waiting' | 'working' | 'ready' | 'failed';

/** Splits [song] into vocals.wav and no_vocals.wav inside [out]. */
export type Splitter = (song: string, out: string, signal: AbortSignal) => Promise<void>;

const LIMIT_MS = 60 * 60_000;
/** Raised when the way notes are heard changes, so older ones are made again. */
const NOTES_VERSION = 1;

/** Runs Demucs (https://github.com/adefossez/demucs) from the Python at [python], below normal priority. */
export function demucs(python: string): Splitter {
  return (song, out, signal) =>
    new Promise((resolve, reject) => {
      const args = ['-m', 'demucs', '-n', 'htdemucs', '--two-stems=vocals', '--clip-mode', 'clamp', '-o', out, '--filename', '{stem}.{ext}', song];
      const child: ChildProcess = spawn(python, args, {
        signal,
        stdio: ['ignore', 'ignore', 'pipe'],
        windowsHide: true,
        // Demucs prints the file's name: on Windows a name with an accent or emoji would stop it otherwise.
        env: { ...process.env, PYTHONIOENCODING: 'utf-8', PYTHONUTF8: '1' },
      });
      let said = '';
      child.stderr?.on('data', (d: Buffer) => {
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
        // The progress bar redraws itself with \r; the reason is the last real line.
        const why = said.split(/[\r\n]+/).map((l) => l.trim()).filter((l) => l && !/\d+%\|/.test(l)).pop();
        if (code === 0) resolve();
        else reject(new Error(why ?? `Demucs stopped (code ${code})`));
      });
    });
}

/**
 * A split song is kept as plain sound, about 20 MB a minute, and Demucs needs as much again while it works.
 * With less room than this left on the songs folder's drive, nothing more is split: a whole library can
 * come to hundreds of GB, and a full drive stops far more than karaoke.
 */
export const MIN_FREE_BYTES = 10 * 1024 ** 3;

/** How much room is left on the drive that holds [dir], or null when the PC won't say. */
export async function freeBytes(dir: string): Promise<number | null> {
  try {
    const s = await statfs(dir);
    return s.bavail * s.bsize;
  } catch {
    return null;
  }
}

/** Lets one heavy job run at a time, in the order they ask. */
export class Turns {
  private last: Promise<unknown> = Promise.resolve();

  run<T>(job: () => Promise<T>): Promise<T> {
    const mine = this.last.then(job);
    this.last = mine.catch(() => {});
    return mine;
  }
}

/**
 * Splits songs into music and vocals, one at a time, and keeps the result in `.couchside-stems` inside
 * the songs folder: `<id>.wav` (four channels, see weaveStems) and `<id>.notes.json` (the notes heard in
 * the voice). A song changed since is split again. Nothing leaves the PC.
 */
export class StemMaker {
  private readonly states = new Map<string, { state: StemState; problem?: string }>();
  private readonly line: LibrarySong[] = [];
  private working: Promise<void> | null = null;
  private readonly stopper = new AbortController();
  /** Shared with what else works the PC hard (words.ts), so the two never run at once. */
  readonly turns = new Turns();
  /** Told of each song as its split is ready. */
  onSplit: ((song: LibrarySong) => Promise<void>) | null = null;

  constructor(
    private readonly library: SongLibrary,
    private readonly split: Splitter | null,
    private readonly log: (message: string) => void = () => {},
    /** Room left on the songs folder's drive. Tests pass a stand-in. */
    private readonly free: (dir: string) => Promise<number | null> = freeBytes,
  ) {}

  /** Why nothing more can be split now, or null when there's room. */
  private async full(): Promise<string | null> {
    const left = this.library.dir ? await this.free(this.library.dir) : null;
    if (left === null || left >= MIN_FREE_BYTES) return null;
    return `the PC's drive has only ${(left / 1024 ** 3).toFixed(1)} GB left. Free some room, or delete split songs you don't sing from the .couchside-stems folder in your songs folder`;
  }

  private path(song: LibrarySong, ending: string): string {
    return join(this.library.dir ?? '', '.couchside-stems', `${song.id}${ending}`);
  }

  /** The split file of [song] when it's there and newer than the song. */
  async file(song: LibrarySong): Promise<string | null> {
    const source = this.library.file(song.path);
    if (!source) return null;
    const made = this.path(song, '.wav');
    try {
      const [a, b] = await Promise.all([stat(source), stat(made)]);
      return b.mtimeMs >= a.mtimeMs ? made : null;
    } catch {
      return null;
    }
  }

  async status(song: LibrarySong): Promise<{ state: StemState; problem?: string }> {
    const known = this.states.get(song.id);
    if (known?.state === 'waiting' || known?.state === 'working') return known;
    if (await this.file(song)) return { state: 'ready' };
    if (!this.split) return { state: 'off' };
    return known?.state === 'failed' ? known : { state: 'none' };
  }

  /** Puts [song] in line to be split, at the [front] for one somebody is about to sing. Does nothing when it's done or in line. */
  async want(song: LibrarySong, front = true): Promise<void> {
    if (!this.split || this.stopper.signal.aborted || (await this.file(song))) return;
    const known = this.states.get(song.id)?.state;
    if (known === 'working') return;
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

  /** The notes heard in the voice of a split [song], or null when it isn't split. */
  async heard(song: LibrarySong): Promise<HeardNote[] | null> {
    const made = await this.file(song);
    if (!made) return null;
    try {
      const kept = JSON.parse(await readFile(this.path(song, '.notes.json'), 'utf8')) as { version?: number; notes?: HeardNote[] };
      if (kept.version === NOTES_VERSION && Array.isArray(kept.notes)) return kept.notes;
    } catch {
      // Not made yet, or made by an older bridge.
    }
    return this.listen(song, made);
  }

  /** Whether Demucs is set up. */
  get on(): boolean {
    return this.split !== null;
  }

  /** How long a split [song] is, which helps find the right lyrics. */
  async durationMs(song: LibrarySong): Promise<number | undefined> {
    const made = await this.file(song);
    if (!made) return undefined;
    const file = await open(made, 'r');
    try {
      const info = await readWavInfo(file);
      return Math.round((info.dataBytes / (info.channels * 2) / info.sampleRate) * 1000);
    } finally {
      await file.close();
    }
  }

  /** Songs in line, the one being split included. */
  get waiting(): number {
    return this.line.length + ([...this.states.values()].some((s) => s.state === 'working') ? 1 : 0);
  }

  /** Stops the split under way, for when the bridge shuts down. */
  async stop(): Promise<void> {
    this.line.length = 0;
    this.stopper.abort();
    await this.working;
  }

  /** Done when nothing is left in line. */
  async idle(): Promise<void> {
    while (this.working) await this.working;
  }

  private async listen(song: LibrarySong, wav: string): Promise<HeardNote[]> {
    const { samples, sampleRate } = await readVocals(wav);
    const notes = await hearNotes(samples, sampleRate);
    await writeFile(this.path(song, '.notes.json'), JSON.stringify({ version: NOTES_VERSION, notes }));
    return notes;
  }

  private async work(): Promise<void> {
    while (this.line.length) {
      await this.turns.run(async () => {
        const full = await this.full();
        if (full) {
          // The whole line stops at once, said once: a thousand songs would each fail the same way.
          for (const waiting of this.line.splice(0)) this.states.set(waiting.id, { state: 'failed', problem: full });
          this.log(`Karaoke: no more songs are split, ${full}.`);
          return;
        }
        const song = this.line.shift();
        if (song) await this.make(song);
      });
    }
    // In the same step that found the line empty, so a song added next starts a new round.
    this.working = null;
  }

  private async make(song: LibrarySong): Promise<void> {
    this.states.set(song.id, { state: 'working' });
    const temp = this.path(song, '.tmp');
    try {
      const source = this.library.file(song.path);
      if (!source || !this.split) throw new Error('that song is gone');
      await rm(temp, { recursive: true, force: true });
      await mkdir(temp, { recursive: true });
      await this.split(source, temp, AbortSignal.any([this.stopper.signal, AbortSignal.timeout(LIMIT_MS)]));
      const woven = join(temp, 'song.wav');
      await weaveStems(join(temp, 'htdemucs', 'no_vocals.wav'), join(temp, 'htdemucs', 'vocals.wav'), woven);
      // Notes first: once the split file is in place the song counts as ready.
      await this.listen(song, woven);
      await rename(woven, this.path(song, '.wav'));
      this.states.set(song.id, { state: 'ready' });
      await this.onSplit?.(song);
    } catch (err) {
      const problem = err instanceof Error ? err.message : String(err);
      this.states.set(song.id, { state: 'failed', problem: problem.slice(0, 300) });
      if (!this.stopper.signal.aborted) this.log(`Karaoke: couldn't split "${song.title}": ${problem}`);
    } finally {
      await rm(temp, { recursive: true, force: true }).catch(() => {});
    }
  }
}
