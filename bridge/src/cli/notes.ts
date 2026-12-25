/**
 * npm run notes: which of your karaoke songs have UltraStar notes, which note file each uses, and which note
 * files fit no song. It only reads the songs folder (KARAOKE_SONGS_DIR).
 */
import { SongLibrary } from '../karaoke/library.js';
import { searchable } from '../karaoke/text.js';
import { fail, printable, readConfig } from './common.js';

const dir = readConfig().karaokeSongsDir;
if (!dir) fail('KARAOKE_SONGS_DIR is empty in .env.');
const library = new SongLibrary(dir);
const songs = await library.list();
if (library.problem) fail(library.problem);
const left = await library.notesWithoutSong();
const say = (text: string) => console.log(printable(text));
const heading = (text: string) => console.log(`\n${text}`);
const named = (s: { artist: string; title: string }) => (s.artist ? `${s.artist} - ${s.title}` : s.title);

const ready = songs.filter((s) => s.notesPath);
const without = songs.filter((s) => !s.notesPath);
say(`${dir}: ${songs.length} songs, ${ready.length} with note files.`);
if (ready.length) heading('Ready to sing with notes:');
for (const s of ready) say(`  ${s.path}  <-  ${s.notesPath}`);
if (left.length) heading("Note files with no song (add the song, or give the note file the song's file name):");
for (const n of left) {
  const title = searchable(n.title);
  const near = title ? without.filter((s) => ` ${searchable(s.path)} `.includes(` ${title} `)).slice(0, 3) : [];
  say(`  ${n.path}  (${named(n)})${near.length ? `  maybe ${near.map((s) => s.path).join(' or ')}?` : ''}`);
}
if (without.length) heading('Songs with no note file (Couchside works the notes out by listening, if Demucs is set up):');
for (const s of without) say(`  ${s.path}`);
