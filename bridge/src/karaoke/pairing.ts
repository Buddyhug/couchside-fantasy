import { basename, dirname, extname } from 'node:path';
import { plainName } from './lyrics.js';
import { searchable } from './text.js';

/**
 * Which song each UltraStar note file is for, going by names, when the file doesn't name a sound file that's
 * there: note files are often named for somebody else's copy of the song ("ABBA - Waterloo.mp3"), and yours is
 * "03 Waterloo (Remastered).mp3" in an ABBA folder. Nothing on disk is renamed or changed.
 */

/** A note file: its place in the songs folder (with / between folders), and the names in its header. */
export type NoteFile = { path: string; title: string; artist: string };

/** Words that make another performance of a song, whose notes come at other times. */
const VERSION = new Set(['live', 'acoustic', 'unplugged', 'remix', 'mix', 'demo', 'extended', 'cover', 'reprise', 'medley']);

/** One way to read a name: its letters without the spaces, and what kind of version was left out of them. */
type Reading = { key: string; version: string };

const wordsOf = (text: string): string[] => searchable(text).split(' ').filter(Boolean);

/** "The Beatles" and "Beatles", "AC/DC" and "ACDC", "Simon & Garfunkel" and "Simon and Garfunkel" are the same. */
function keyOf(words: string[]): string {
  const telling = words.filter((w) => w !== 'the' && w !== 'and');
  return (telling.length ? telling : words).join('');
}

/** The names as written, then without extras such as "(Remastered 2011)" or "feat. Someone", remembering a "live". */
function readings(parts: string[]): Reading[] {
  const all = parts.flatMap(wordsOf);
  const plain = parts.map((p) => plainName(p)).flatMap(wordsOf);
  if (!all.length) return [];
  const left = [...plain];
  const extras = all.filter((w) => {
    const at = left.indexOf(w);
    if (at >= 0) left.splice(at, 1);
    return at < 0;
  });
  const version = [...new Set(extras.filter((w) => VERSION.has(w)))].sort().join(' ');
  return [{ key: keyOf(all), version: '' }, ...(plain.length ? [{ key: keyOf(plain), version }] : [])];
}

/** The names a sound file may go by, the likeliest first: [artist, title], or [title] when no artist is known. */
function songNames(path: string): { named: string[][]; alone: string | null } {
  const stem = basename(path, extname(path)).replace(/_+/g, ' ').trim();
  const bare = stem.replace(/^\d{1,3}[\s.-]+/, '').trim() || stem;
  const named: string[][] = [];
  // "99 Problems" is a title and "03 Waterloo" a track number, so both are tried.
  for (const name of new Set([stem, bare])) {
    const parts = name.split(/\s+[-–—]\s+/);
    named.push(parts);
    // "Artist - Album - 03 - Title".
    if (parts.length > 2) named.push([parts[0]!, parts[parts.length - 1]!]);
  }
  // Music programs keep "Artist/Album/03 Title.mp3".
  const folders = dirname(path).split('/').filter((f) => f && f !== '.');
  for (const folder of folders) for (const name of new Set([stem, bare])) named.push([folder, name]);
  return { named, alone: folders.length === 0 && !/\s[-–—]\s/.test(bare) ? bare : null };
}

/**
 * The note file for each of [songs] that has one, by song path. [songs] and [notes] are only those not paired
 * already. A song whose name holds no artist, loose in the songs folder, goes by its title alone, if only one
 * artist's notes have that title.
 */
export function pairByName(songs: string[], notes: NoteFile[]): Map<string, NoteFile> {
  const paired = new Map<string, NoteFile>();
  if (!notes.length) return paired;
  // The same song's note file more than once: the first by path, so it's the same one each time.
  const inOrder = [...notes].sort((a, b) => (a.path < b.path ? -1 : 1));
  const beside = new Map<string, NoteFile>();
  const byName = new Map<string, NoteFile>();
  const byTitle = new Map<string, NoteFile | null>();
  const id = (r: Reading) => `${r.key}|${r.version}`;
  const stemOf = (path: string) => path.slice(0, -extname(path).length).toLowerCase();
  for (const n of inOrder) {
    if (!beside.has(stemOf(n.path))) beside.set(stemOf(n.path), n);
    for (const names of [[n.artist, n.title], [n.title, n.artist]]) {
      if (!n.artist) break;
      for (const r of readings(names)) if (!byName.has(id(r))) byName.set(id(r), n);
    }
    for (const t of new Set(readings([n.title]).map(id))) {
      const other = byTitle.get(t);
      if (other === undefined) byTitle.set(t, n);
      else if (other && keyOf(wordsOf(plainName(other.artist))) !== keyOf(wordsOf(plainName(n.artist)))) byTitle.set(t, null);
    }
  }
  for (const song of songs) {
    const { named, alone } = songNames(song);
    const tries = named.map(readings);
    const found =
      beside.get(stemOf(song)) ??
      // Names as written before names without their extras.
      tries.map((r) => r[0] && byName.get(id(r[0]))).find(Boolean) ??
      tries.map((r) => r[1] && byName.get(id(r[1]))).find(Boolean) ??
      (alone ? readings([alone]).map((r) => byTitle.get(id(r))).find(Boolean) : undefined);
    if (found) paired.set(song, found);
  }
  return paired;
}
