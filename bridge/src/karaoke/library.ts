import { createHash } from 'node:crypto';
import { readdir, stat, writeFile } from 'node:fs/promises';
import { basename, dirname, extname, join, relative, sep } from 'node:path';
import { AUTOMATIC } from './lyrics.js';
import { pairByName, type NoteFile } from './pairing.js';
import { readText, searchable } from './text.js';

/**
 * Your own song files (KARAOKE_SONGS_DIR, C:\Users\you\Music\Karaoke by default on Windows): audio or video,
 * with an .lrc file of the same name for timed lyrics, and an UltraStar .txt for notes (Sing mode), anywhere in
 * the folder: one that doesn't name a sound file that's there is paired by artist and title (pairing.ts). Names come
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
  /** Each song's title and artist as they're searched, by id. */
  private names = new Map<string, string>();
  private unpaired: NoteFile[] = [];
  private readAt = 0;
  private scanned = false;
  private reading: Promise<void> | null = null;
  problem: string | null = null;

  constructor(readonly dir: string | undefined, private readonly now: () => number = Date.now) {}

  async list(): Promise<LibrarySong[]> {
    if (!this.dir) return [];
    if (this.now() - this.readAt > FRESH_MS) await this.rescan();
    return this.songs;
  }

  /**
   * The song [id]. One on the list is answered at once, even when the list is due to be read again: a song
   * being played asks for itself many times, and none of those should wait for the whole folder.
   */
  async find(id: string): Promise<LibrarySong | null> {
    if (!this.dir) return null;
    if (!this.scanned) await this.rescan();
    const known = this.songs.find((s) => s.id === id);
    const stale = this.now() - this.readAt > FRESH_MS;
    if (known) {
      if (stale) void this.rescan().catch(() => {});
      return known;
    }
    if (!stale) return null;
    await this.rescan();
    return this.songs.find((s) => s.id === id) ?? null;
  }

  /** The videos of the Backgrounds folder. */
  async backgrounds(): Promise<Background[]> {
    await this.list();
    return this.loops;
  }

  /** The UltraStar note files that fit no song in the folder, by path. */
  async notesWithoutSong(): Promise<NoteFile[]> {
    await this.list();
    return this.unpaired;
  }

  /**
   * Every song whose title or artist hold every word of [query], best first; all of them, by name, with none.
   * Accents, capitals and punctuation don't count: "besame" finds "Bésame Mucho", "dont stop" finds "Don't Stop".
   */
  async matching(query: string): Promise<LibrarySong[]> {
    const q = searchable(query);
    const all = await this.list();
    if (!q) return all;
    const words = q.split(' ');
    const ranked: { song: LibrarySong; rank: number }[] = [];
    for (const song of all) {
      const hay = this.names.get(song.id) ?? searchable(`${song.title} ${song.artist}`);
      if (!words.every((w) => hay.includes(w))) continue;
      const title = searchable(song.title);
      ranked.push({ song, rank: title.startsWith(q) ? 0 : title.includes(q) ? 1 : 2 });
    }
    // The list is by title already, and sorting keeps that order within a rank.
    return ranked.sort((a, b) => a.rank - b.rank).map((r) => r.song);
  }

  /** The first [limit] of [matching]. */
  async search(query: string, limit = 50): Promise<LibrarySong[]> {
    return (await this.matching(query)).slice(0, limit);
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
    this.scanned = true;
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
      this.names = new Map();
      this.loops = [];
      this.unpaired = [];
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
    const loose = new Map<string, { header: UltraStarHeader; txt: string }>();
    for (const f of files) {
      if (extname(f).toLowerCase() !== '.txt') continue;
      let text: string;
      try {
        const s = await stat(f);
        if (s.size > 512 * 1024) continue;
        text = await readText(f);
      } catch {
        continue;
      }
      const header = readUltraStarHeader(text);
      if (!header) continue;
      let there = false;
      for (const media of [header.audio, header.video]) {
        if (!media) continue;
        const at = join(dirname(f), media).toLowerCase();
        if (!byPath.has(at)) continue;
        ultra.set(at, { header, txt: f });
        there = true;
      }
      if (!there) loose.set(rel(f), { header, txt: f });
    }
    // The rest go to the song of their name. Sound files come first: a video of the song may start elsewhere.
    for (const kinds of [AUDIO, VIDEO]) {
      if (!loose.size) break;
      const without = files.filter((f) => kinds.has(extname(f).toLowerCase()) && !isBackground(f) && !ultra.has(f.toLowerCase()));
      const byRel = new Map(without.map((f) => [rel(f), f]));
      const notes = [...loose].map(([path, { header }]) => ({ path, title: header.title!, artist: header.artist ?? '' }));
      for (const [song, note] of pairByName([...byRel.keys()], notes)) {
        ultra.set(byRel.get(song)!.toLowerCase(), { header: loose.get(note.path)!.header, txt: loose.get(note.path)!.txt });
      }
      for (const { txt } of ultra.values()) loose.delete(rel(txt));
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
    for (const f of files) {
      const ext = extname(f).toLowerCase();
      const kind = AUDIO.has(ext) ? 'audio' : VIDEO.has(ext) ? 'video' : null;
      if (!kind || isBackground(f) || isBehind.has(f)) continue;
      const us = ultra.get(f.toLowerCase());
      // An UltraStar song with both audio and video is one song: its audio. The audio may be the video file itself.
      const sound = us?.header.audio ? join(dirname(us.txt), us.header.audio).toLowerCase() : null;
      if (kind === 'video' && sound && sound !== f.toLowerCase() && byPath.has(sound)) continue;
      const lrcFile = lyricsAt.get((f.slice(0, -ext.length) + '.lrc').toLowerCase());
      const names = us ? { title: us.header.title!, artist: us.header.artist ?? '' } : namesFromFile(f);
      const song: LibrarySong = { id: idOf(rel(f)), title: names.title, artist: names.artist, kind, path: rel(f) };
      if (lrcFile) {
        song.lrcPath = rel(lrcFile);
        // Words written by a person, note by note, come before the ones the bridge heard.
        if (!us && (await readText(lrcFile).catch(() => '')).startsWith(AUTOMATIC)) song.lrcAuto = true;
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
    this.names = new Map(songs.map((s) => [s.id, searchable(`${s.title} ${s.artist}`)]));
    this.loops = files.filter((f) => isBackground(f) && isVideo(f)).map((f) => ({ id: idOf(rel(f)), path: rel(f) }));
    this.unpaired = [...loose].map(([path, { header }]) => ({ path, title: header.title!, artist: header.artist ?? '' })).sort((a, b) => (a.path < b.path ? -1 : 1));
    this.problem = null;
    this.readAt = this.now();
  }
}
