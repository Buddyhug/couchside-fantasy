import { createHash } from 'node:crypto';
import { readdir, readFile, stat, writeFile } from 'node:fs/promises';
import { basename, dirname, extname, join, relative, sep } from 'node:path';
import { AUTOMATIC } from './lyrics.js';

/**
 * Your own song files (KARAOKE_SONGS_DIR, C:\Users\you\Music\Karaoke by default on Windows): audio or video,
 * with an .lrc file of the same name for timed lyrics, and an UltraStar .txt for notes (Sing mode). Names come
 * from the UltraStar file, else "Artist - Title" in the file name. The list is read again at most every
 * 10 minutes, or when asked. A video beside an audio song (the UltraStar file's #VIDEO, or the same name)
 * plays behind its words, and the videos in a Backgrounds folder play behind songs without one.
 */

export const AUDIO = new Set(['.mp3', '.m4a', '.aac', '.ogg', '.opus', '.flac', '.wav']);
export const VIDEO = new Set(['.mp4', '.m4v', '.webm', '.mkv']);
const MAX_FILES = 20_000;
const MAX_DEPTH = 6;
const FRESH_MS = 10 * 60_000;

export type LibrarySong = {
  id: string;
  title: string;
  artist: string;
  kind: 'audio' | 'video';
  /** Relative to the songs folder, with / between folders. Never sent to phones. */
  path: string;
  lrcPath?: string;
  /** The .lrc was made by listening to the song (words.ts). */
  lrcAuto?: boolean;
  notesPath?: string;
  /** A video to play behind an audio song, and where it is when the song starts (UltraStar's #VIDEOGAP). */
  videoPath?: string;
  videoStartMs?: number;
};

/** A video for behind any song. [path] as in [LibrarySong]. */
export type Background = { id: string; path: string };

/** The folder of them, in the songs folder. */
const BACKGROUNDS = 'backgrounds';

/** What a TV or phone sees of a song. */
export type SongSummary = { id: string; title: string; artist: string; kind: 'audio' | 'video'; lyrics: boolean; notes: boolean; auto?: boolean };

export const summary = (s: LibrarySong): SongSummary => ({ id: s.id, title: s.title, artist: s.artist, kind: s.kind, lyrics: Boolean(s.lrcPath), notes: Boolean(s.notesPath), ...(s.lrcAuto ? { auto: true } : {}) });

/** "Artist - Title" (or "01. Artist - Title") from a file name; just the title when there's no dash. */
export function namesFromFile(file: string): { title: string; artist: string } {
  const stem = basename(file, extname(file)).replace(/^\d{1,3}[\s._-]+/, '').replace(/[_]+/g, ' ').trim();
  const parts = stem.split(/\s+[-–—]\s+/);
  if (parts.length >= 2) return { artist: parts[0]!.trim(), title: parts.slice(1).join(' - ').trim() };
  return { title: stem, artist: '' };
}

export type UltraStarHeader = { title?: string; artist?: string; audio?: string; video?: string; videoGap?: number };

/** The header of an UltraStar .txt, or null when the file isn't one (it needs #TITLE and at least one note line). */
export function readUltraStarHeader(text: string): UltraStarHeader | null {
  const header: UltraStarHeader = {};
  let notes = false;
  for (const row of text.replace(/^\uFEFF/, '').split(/\r?\n/)) {
    const tag = /^#([A-Z0-9]+):(.*)$/i.exec(row.trim());
    if (tag) {
      const value = tag[2]!.trim();
      switch (tag[1]!.toUpperCase()) {
        case 'TITLE': header.title = value; break;
        case 'ARTIST': header.artist = value; break;
        case 'MP3': header.audio ??= value; break;
        case 'AUDIO': header.audio = value; break;
        case 'VIDEO': header.video = value; break;
        case 'VIDEOGAP': {
          const gap = Number(value.replace(',', '.'));
          if (Number.isFinite(gap)) header.videoGap = gap;
          break;
        }
      }
      continue;
    }
    if (/^[:*FRG]\s+-?\d+\s+\d+\s+-?\d+/.test(row)) notes = true;
  }
  return header.title && notes ? header : null;
}

const idOf = (path: string): string => createHash('sha256').update(path).digest('base64url').slice(0, 16);

export class SongLibrary {
  private songs: LibrarySong[] = [];
  private loops: Background[] = [];
  private readAt = 0;
  private reading: Promise<void> | null = null;
  problem: string | null = null;

  constructor(readonly dir: string | undefined, private readonly now: () => number = Date.now) {}

  async list(): Promise<LibrarySong[]> {
    if (!this.dir) return [];
    if (this.now() - this.readAt > FRESH_MS) await this.rescan();
    return this.songs;
  }

  async find(id: string): Promise<LibrarySong | null> {
    return (await this.list()).find((s) => s.id === id) ?? null;
  }

  /** The videos of the Backgrounds folder. */
  async backgrounds(): Promise<Background[]> {
    await this.list();
    return this.loops;
  }

  /** Songs whose title or artist hold every word of [query], best first; all of them, by name, with none. */
  async search(query: string, limit = 50): Promise<LibrarySong[]> {
    const words = query.toLowerCase().split(/\s+/).filter(Boolean);
    const all = await this.list();
    const hits = words.length === 0 ? all : all.filter((s) => {
      const hay = `${s.title} ${s.artist}`.toLowerCase();
      return words.every((w) => hay.includes(w));
    });
    const q = query.toLowerCase().trim();
    const rank = (s: LibrarySong) => (s.title.toLowerCase().startsWith(q) ? 0 : s.title.toLowerCase().includes(q) ? 1 : 2);
    return [...hits].sort((a, b) => rank(a) - rank(b) || a.title.localeCompare(b.title)).slice(0, limit);
  }

  /** The file on disk for a song path, only if it stays inside the songs folder. */
  file(path: string): string | null {
    if (!this.dir) return null;
    const full = join(this.dir, ...path.split('/'));
    const rel = relative(this.dir, full);
    return rel.startsWith('..') || rel.includes(`..${sep}`) ? null : full;
  }

  /**
   * Writes [lrc] beside [song], unless it has an .lrc by now: one put there meanwhile is somebody's own.
   * The song keeps its id.
   */
  async addLyrics(song: LibrarySong, lrc: string): Promise<void> {
    const source = this.file(song.path);
    if (!source) return;
    await writeFile(source.slice(0, -extname(source).length) + '.lrc', lrc, { flag: 'wx' }).catch((err: NodeJS.ErrnoException) => {
      if (err.code !== 'EEXIST') throw err;
    });
    await this.rescan();
  }

  async rescan(): Promise<void> {
    this.reading ??= this.scan().finally(() => {
      this.reading = null;
    });
    await this.reading;
  }

  private async scan(): Promise<void> {
    const dir = this.dir;
    if (!dir) return;
    const files: string[] = [];
    const walk = async (folder: string, depth: number): Promise<void> => {
      if (depth > MAX_DEPTH || files.length >= MAX_FILES) return;
      let entries;
      try {
        entries = await readdir(folder, { withFileTypes: true });
      } catch {
        return;
      }
      for (const e of entries) {
        if (files.length >= MAX_FILES) return;
        if (e.name.startsWith('.')) continue;
        const full = join(folder, e.name);
        // Couchside's own vocal and music tracks, made from your songs, aren't songs of their own.
        if (e.isDirectory()) {
          if (e.name !== '.couchside-stems') await walk(full, depth + 1);
        } else if (e.isFile()) files.push(full);
      }
    };
    try {
      await stat(dir);
    } catch {
      this.problem = `The songs folder ${dir} doesn't exist yet. Make it and put your songs in it.`;
      this.songs = [];
      this.loops = [];
      this.readAt = this.now();
      return;
    }
    await walk(dir, 0);
    const rel = (f: string) => relative(dir, f).split(sep).join('/');
    const byPath = new Map(files.map((f) => [f.toLowerCase(), f]));
    const isBackground = (f: string) => rel(f).toLowerCase().startsWith(`${BACKGROUNDS}/`);
    const isVideo = (f: string) => VIDEO.has(extname(f).toLowerCase());

    // UltraStar files name their audio and video: those songs take the UltraStar names and notes.
    const ultra = new Map<string, { header: UltraStarHeader; txt: string }>();
    for (const f of files) {
      if (extname(f).toLowerCase() !== '.txt') continue;
      let text: string;
      try {
        const s = await stat(f);
        if (s.size > 512 * 1024) continue;
        text = await readFile(f, 'utf8');
      } catch {
        continue;
      }
      const header = readUltraStarHeader(text);
      if (!header) continue;
      for (const media of [header.audio, header.video]) {
        if (media) ultra.set(join(dirname(f), media).toLowerCase(), { header, txt: f });
      }
    }

    // The video that goes behind each audio song. It isn't a song of its own then.
    const behind = new Map<string, string>();
    for (const f of files) {
      if (!AUDIO.has(extname(f).toLowerCase()) || isBackground(f)) continue;
      const us = ultra.get(f.toLowerCase());
      const stem = f.slice(0, -extname(f).length).toLowerCase();
      const named = us?.header.video ? byPath.get(join(dirname(us.txt), us.header.video).toLowerCase()) : undefined;
      const video = named && isVideo(named) ? named : [...VIDEO].map((ext) => byPath.get(stem + ext)).find(Boolean);
      if (video) behind.set(f, video);
    }
    const isBehind = new Set(behind.values());
    // Each .lrc by its name in small letters, the first of two that differ only in case. Looked up, not
    // searched for: going through every file for every song held up everything else the bridge does,
    // 1.6 seconds for 3,000 songs and four times that for twice as many.
    const lyricsAt = new Map<string, string>();
    for (const f of files) {
      const lower = f.toLowerCase();
      if (lower.endsWith('.lrc') && !lyricsAt.has(lower)) lyricsAt.set(lower, f);
    }

    const songs: LibrarySong[] = [];
    const seenUltra = new Set<string>();
    for (const f of files) {
      const ext = extname(f).toLowerCase();
      const kind = AUDIO.has(ext) ? 'audio' : VIDEO.has(ext) ? 'video' : null;
      if (!kind || isBackground(f) || isBehind.has(f)) continue;
      const us = ultra.get(f.toLowerCase());
      // An UltraStar song with both audio and video is one song: its audio. The audio may be the video file itself.
      const sound = us?.header.audio ? join(dirname(us.txt), us.header.audio).toLowerCase() : null;
      if (kind === 'video' && sound && sound !== f.toLowerCase() && byPath.has(sound)) continue;
      if (us) seenUltra.add(us.txt);
      const lrcFile = lyricsAt.get((f.slice(0, -ext.length) + '.lrc').toLowerCase());
      const names = us ? { title: us.header.title!, artist: us.header.artist ?? '' } : namesFromFile(f);
      const song: LibrarySong = { id: idOf(rel(f)), title: names.title, artist: names.artist, kind, path: rel(f) };
      if (lrcFile) {
        song.lrcPath = rel(lrcFile);
        if ((await readFile(lrcFile, 'utf8').catch(() => '')).startsWith(AUTOMATIC)) song.lrcAuto = true;
      }
      if (us) song.notesPath = rel(us.txt);
      const video = behind.get(f);
      if (video) {
        song.videoPath = rel(video);
        song.videoStartMs = Math.round((us?.header.videoGap ?? 0) * 1000);
      }
      songs.push(song);
    }
    songs.sort((a, b) => a.title.localeCompare(b.title));
    this.songs = songs;
    this.loops = files.filter((f) => isBackground(f) && isVideo(f)).map((f) => ({ id: idOf(rel(f)), path: rel(f) }));
    this.problem = null;
    this.readAt = this.now();
  }
}
