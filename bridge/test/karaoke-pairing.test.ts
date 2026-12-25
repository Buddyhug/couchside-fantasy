import { mkdirSync, mkdtempSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import Fastify from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { SongLibrary } from '../src/karaoke/library.js';
import { pairByName } from '../src/karaoke/pairing.js';
import { registerKaraokeRoutes } from '../src/karaoke/routes.js';

const dirs: string[] = [];
afterEach(() => {
  while (dirs.length) rmSync(dirs.pop()!, { recursive: true, force: true });
});

const ultra = (artist: string, title: string, more = '#MP3:somebody elses copy.mp3\n') => `#TITLE:${title}\n#ARTIST:${artist}\n${more}#BPM:240\n#GAP:0\n: 0 4 7 La\nE\n`;

function folder(files: Record<string, string>): string {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-notes-'));
  dirs.push(dir);
  for (const [name, text] of Object.entries(files)) {
    mkdirSync(dirname(join(dir, name)), { recursive: true });
    writeFileSync(join(dir, name), text);
  }
  return dir;
}

/** The note file one song gets, among [notes] given as [artist, title]. */
const pick = (song: string, ...notes: [string, string][]) => {
  const n = pairByName([song], notes.map(([artist, title], i) => ({ path: `n${i}.txt`, artist, title }))).get(song);
  return n ? `${n.artist} - ${n.title}` : null;
};

describe('pairing note files with songs by name', () => {
  it.each([
    ['The Midnight Fleet - Neon Harbor.mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['Neon Harbor - Midnight Fleet.mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['03. Midnight Fleet - Neon Harbor (Remastered 2011).mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['midnight_fleet_-_neon_harbor.mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['MidnightFleet-NeonHarbor.mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['Midnight Fleet feat. Ana - Neon Harbor [Official Video].mp4', 'Midnight Fleet', 'Neon Harbor'],
    ['Midnight Fleet - Neon Harbor.mp3', 'Midnight Fleet', 'Neon Harbor [DUET]'],
    ['Midnight Fleet/Best Of/03 Neon Harbor.m4a', 'Midnight Fleet', 'Neon Harbor'],
    ['Midnight Fleet - Best Of - 03 - Neon Harbor.mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['ACDC - Bésame.mp3', 'AC/DC', 'Besame'],
    ['Salt and Pine - 99 Lanterns.mp3', 'Salt & Pine', '99 Lanterns'],
    ['Salt & Pine/99 Lanterns.mp3', 'Salt & Pine', '99 Lanterns'],
    ['Neon Harbor.mp3', 'Midnight Fleet', 'Neon Harbor'],
    ['Paul - Live and Let Go.mp3', 'Paul', 'Live and Let Go'],
  ])('%s', (song, artist, title) => {
    expect(pick(song, [artist, title])).toBe(`${artist} - ${title}`);
  });

  it("leaves another artist's song of the same title, and another version, alone", () => {
    expect(pick('Ana Vidal - Hello.mp3', ['Zed', 'Hello'])).toBeNull();
    expect(pick('Ana Vidal/Hello.mp3', ['Zed', 'Hello'])).toBeNull();
    expect(pick('Hello.mp3', ['Zed', 'Hello'], ['Ana Vidal', 'Hello'])).toBeNull();
    expect(pick('Zed - Hello (Live).mp3', ['Zed', 'Hello'])).toBeNull();
    expect(pick('Zed - Hello.mp3', ['Zed', 'Hello (Acoustic)'])).toBeNull();
    expect(pick('Zed - Hello (Live).mp3', ['Zed', 'Hello'], ['Zed', 'Hello (Live)'])).toBe('Zed - Hello (Live)');
  });

  it('prefers the names as written, and picks the same one of two each time', () => {
    expect(pick('Zed - Hello (Remix 2).mp3', ['Zed', 'Hello (Remix 1)'], ['Zed', 'Hello (Remix 2)'])).toBe('Zed - Hello (Remix 2)');
    const notes = [{ path: 'b.txt', artist: 'Zed', title: 'Hello' }, { path: 'a.txt', artist: 'Zed', title: 'Hello' }];
    expect(pairByName(['Zed - Hello.mp3'], notes).get('Zed - Hello.mp3')?.path).toBe('a.txt');
  });
});

describe('note files in the songs folder', () => {
  it('pairs them from any folder, keeps the ones that name their song, and says which are left', async () => {
    const files = {
      '01 Neon Harbor.mp3': '',
      'Ana Vidal - Marea (Remastered).mp3': '',
      'Ana Vidal - Marea.mp4': 'a video that may start elsewhere',
      'track7.mp3': '',
      'Same Name.mp3': '',
      'Notes/Midnight Fleet - Neon Harbor.txt': ultra('Midnight Fleet', 'Neon Harbor'),
      'Notes/Ana Vidal - Marea.txt': ultra('Ana Vidal', 'Marea', ''),
      'Same Name.txt': ultra('Kid Polaris', 'Saturday Static'),
      'seven.txt': ultra('Zed', 'Seven', '#MP3:track7.mp3\n'),
      'Notes/Nobody - Not Here.txt': ultra('Nobody', 'Not Here'),
    };
    const dir = folder(files);
    const library = new SongLibrary(dir);
    const before = readdirSync(dir, { recursive: true }).sort();
    const listed = (await library.list()).map((s) => [s.path, s.artist, s.title, s.notesPath]);
    expect(listed.sort((a, b) => (a[0]! < b[0]! ? -1 : 1))).toEqual([
      ['01 Neon Harbor.mp3', 'Midnight Fleet', 'Neon Harbor', 'Notes/Midnight Fleet - Neon Harbor.txt'],
      ['Ana Vidal - Marea (Remastered).mp3', 'Ana Vidal', 'Marea', 'Notes/Ana Vidal - Marea.txt'],
      ['Ana Vidal - Marea.mp4', 'Ana Vidal', 'Marea', undefined],
      ['Same Name.mp3', 'Kid Polaris', 'Saturday Static', 'Same Name.txt'],
      ['track7.mp3', 'Zed', 'Seven', 'seven.txt'],
    ]);
    expect(await library.notesWithoutSong()).toEqual([{ path: 'Notes/Nobody - Not Here.txt', artist: 'Nobody', title: 'Not Here' }]);
    expect(readdirSync(dir, { recursive: true }).sort()).toEqual(before);
  });

  it("puts a note file's words before the ones the bridge heard, but not before somebody's own .lrc", async () => {
    const lrc = '[00:01.00]Heard wrong\n';
    const words = async (text: string) => {
      const library = new SongLibrary(folder({ 'Zed - Hello.mp3': '', 'Zed - Hello.lrc': text, 'x.txt': ultra('Zed', 'Hello') }));
      const app = Fastify();
      registerKaraokeRoutes(app, { authenticate: () => 'tv', library });
      const [song] = await library.list();
      expect(song!.lrcAuto).toBeUndefined();
      return (await app.inject({ url: `/karaoke/songs/${song!.id}/lyrics` })).json().lines[0].text;
    };
    expect(await words(`[re:Couchside automatic]\n${lrc}`)).toBe('La');
    expect(await words(lrc)).toBe('Heard wrong');
  });
});
