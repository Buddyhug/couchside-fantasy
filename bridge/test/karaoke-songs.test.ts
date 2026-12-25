import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import Fastify from 'fastify';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { namesFromFile, readUltraStarHeader, SongLibrary } from '../src/karaoke/library.js';
import { LrclibLyrics, parseLrc } from '../src/karaoke/lyrics.js';
import { lyricsFromNotes, parseUltraStar } from '../src/karaoke/notes.js';
import { registerKaraokeRoutes } from '../src/karaoke/routes.js';

const dirs: string[] = [];
afterEach(() => {
  while (dirs.length) rmSync(dirs.pop()!, { recursive: true, force: true });
});

const ULTRA = '#TITLE:Neon Harbor\n#ARTIST:The Midnight Fleet\n#MP3:harbor.mp3\n#BPM:240\n#GAP:1000\n: 0 4 7 We\n: 4 4 9  left\nE\n';

function songsFolder(): string {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-songs-'));
  dirs.push(dir);
  writeFileSync(join(dir, 'Ivy Marlow - Slow Dance in the Kitchen.mp3'), Buffer.alloc(1000, 1));
  writeFileSync(join(dir, 'Ivy Marlow - Slow Dance in the Kitchen.lrc'), '[00:01.00]First line\n[00:04.50]Second line\n');
  mkdirSync(join(dir, 'Neon'));
  writeFileSync(join(dir, 'Neon', 'harbor.mp3'), Buffer.from('0123456789'));
  writeFileSync(join(dir, 'Neon', 'notes.txt'), ULTRA);
  writeFileSync(join(dir, 'readme.txt'), 'not a song');
  mkdirSync(join(dir, '.couchside-stems'));
  writeFileSync(join(dir, '.couchside-stems', 'x.mp3'), 'x');
  return dir;
}

describe('lyrics', () => {
  it('reads LRC lines, repeated times, offsets and pauses', () => {
    const lyrics = parseLrc('[ar:Someone]\n[offset:500]\n[00:10.00][00:40.00]Chorus line\n[00:05.5]Verse\n[00:12.00]\n[00:20.00]After the pause\n')!;
    expect(lyrics.synced).toBe(true);
    expect(lyrics.lines.map((l) => [l.startMs, l.text])).toEqual([
      [5000, 'Verse'],
      [9500, 'Chorus line'],
      [19500, 'After the pause'],
      [39500, 'Chorus line'],
    ]);
    expect(lyrics.lines[1]!.endMs).toBe(11500);
  });

  it('reads word times from enhanced LRC', () => {
    const line = parseLrc('[00:01.00]<00:01.00>We <00:01.40>left <00:01.90>the lights')!.lines[0]!;
    expect(line.text).toBe('We left the lights');
    expect(line.words).toEqual([
      { startMs: 1000, text: 'We' },
      { startMs: 1400, text: 'left' },
      { startMs: 1900, text: 'the lights' },
    ]);
  });

  it('keeps untimed lyrics as unsynced lines', () => {
    expect(parseLrc('one\ntwo')).toMatchObject({ synced: false, lines: [{ text: 'one' }, { text: 'two' }] });
    expect(parseLrc('')).toBeNull();
  });

  it('asks LRCLIB by name, prefers synced lyrics of the right length, and keeps the answer', async () => {
    let calls = 0;
    const fake = (async (url: URL) => {
      calls++;
      expect(url.searchParams.get('track_name')).toBe('Paper Lanterns');
      return new Response(JSON.stringify([
        { trackName: 'Paper Lanterns', artistName: 'X', duration: 400, instrumental: false, syncedLyrics: '[00:01.00]Wrong length', plainLyrics: null },
        { trackName: 'Paper Lanterns', artistName: 'X', duration: 200, instrumental: false, syncedLyrics: null, plainLyrics: 'plain only' },
        { trackName: 'Paper Lanterns', artistName: 'X', duration: 201, instrumental: false, syncedLyrics: '[00:02.00]Right one', plainLyrics: 'x' },
      ]));
    }) as unknown as typeof fetch;
    const lrclib = new LrclibLyrics(fake, () => 0);
    const found = await lrclib.find('Paper Lanterns', 'X', 200_000);
    expect(found?.lines[0]?.text).toBe('Right one');
    await lrclib.find('Paper Lanterns', 'X', 200_000);
    expect(calls).toBe(1);
  });
});

describe('song library', () => {
  it('names songs from UltraStar files and file names, pairs .lrc files, and skips its own stems', async () => {
    const lib = new SongLibrary(songsFolder());
    const songs = await lib.list();
    expect(songs.map((s) => [s.title, s.artist, Boolean(s.lrcPath), Boolean(s.notesPath)])).toEqual([
      ['Neon Harbor', 'The Midnight Fleet', false, true],
      ['Slow Dance in the Kitchen', 'Ivy Marlow', true, false],
    ]);
    expect((await lib.search('kitchen')).map((s) => s.title)).toEqual(['Slow Dance in the Kitchen']);
    expect(lib.file('../outside.mp3')).toBeNull();
  });

  it("pairs an .lrc whose name differs from its song's only in case", async () => {
    const dir = mkdtempSync(join(tmpdir(), 'couchside-songs-'));
    dirs.push(dir);
    writeFileSync(join(dir, 'Ana Vidal - Marea.MP3'), 'sound');
    writeFileSync(join(dir, 'ana vidal - marea.LRC'), '[00:01.00]Sube la marea\n');
    writeFileSync(join(dir, 'Ana Vidal - Sin Letra.mp3'), 'sound');
    const songs = await new SongLibrary(dir).list();
    expect(songs.map((s) => [s.title, s.lrcPath])).toEqual([
      ['Marea', 'ana vidal - marea.LRC'],
      ['Sin Letra', undefined],
    ]);
  });

  it("lists a big folder without going through every file again for each song", async () => {
    // Songs with notes and a picture and no .lrc, as in a pack made for Sing mode: the list was read
    // through once for every song, looking for its .lrc, which held up every score for seconds.
    const dir = mkdtempSync(join(tmpdir(), 'couchside-songs-'));
    dirs.push(dir);
    const count = 300;
    for (let i = 0; i < count; i++) {
      const name = `Band ${String(i).padStart(3, '0')} - Song ${i}`;
      writeFileSync(join(dir, `${name}.mp3`), '');
      writeFileSync(join(dir, `${name}.jpg`), '');
      if (i % 50 === 0) writeFileSync(join(dir, `${name}.lrc`), '[00:01.00]La\n');
    }
    const lowered = vi.spyOn(String.prototype, 'toLowerCase');
    try {
      const songs = await new SongLibrary(dir).list();
      expect(songs).toHaveLength(count);
      expect(songs.filter((s) => s.lrcPath)).toHaveLength(6);
      // A few for each file. Read through for every song, it was two for each file, 300 times over.
      expect(lowered.mock.calls.length).toBeLessThan(count * 2 * 20);
    } finally {
      lowered.mockRestore();
    }
  });

  it('says when the folder is missing', async () => {
    const lib = new SongLibrary(join(tmpdir(), 'no-such-couchside-folder'));
    expect(await lib.list()).toEqual([]);
    expect(lib.problem).toMatch(/doesn't exist/);
  });

  it('reads names from file names and UltraStar headers', () => {
    expect(namesFromFile('03 - Kid Polaris - Saturday Static.mp3')).toEqual({ artist: 'Kid Polaris', title: 'Saturday Static' });
    expect(namesFromFile('Just a Title.m4a')).toEqual({ artist: '', title: 'Just a Title' });
    expect(readUltraStarHeader(ULTRA)).toMatchObject({ title: 'Neon Harbor', audio: 'harbor.mp3' });
    expect(readUltraStarHeader('#TITLE:No notes\n')).toBeNull();
  });
});

describe('UltraStar notes', () => {
  it('times notes from BPM and GAP, keeps line breaks, golden notes and relative beats', () => {
    const notes = parseUltraStar('#BPM:300\n#GAP:500\n#RELATIVE:yes\n: 0 2 0 Hel\n* 2 2 2 lo\n- 6 6\nF 0 2 -12 hey\nE\n: 99 1 1 ignored\n')!;
    // 300 BPM in quarter beats: 50 ms a beat.
    expect(notes.lines).toHaveLength(2);
    expect(notes.lines[0]).toMatchObject({ startMs: 500, endMs: 800, notes: [{ startMs: 500, durMs: 100, pitch: 60, kind: 'normal' }, { startMs: 600, pitch: 62, kind: 'golden' }] });
    expect(notes.lines[1]!.notes[0]).toMatchObject({ startMs: 800, pitch: 48, kind: 'freestyle', text: 'hey' });
    expect(lyricsFromNotes(notes).lines.map((l) => l.text)).toEqual(['Hello', 'hey']);
  });

  it('keeps both singers of a duet apart, puts their words together, and gives null without notes', () => {
    const duet = parseUltraStar('#BPM:240\nP1\n: 0 4 0 one\nP2\n: 8 4 5 two\nP3\n: 20 4 5 both\nE\n')!;
    expect(duet.duet).toBe(true);
    expect(duet.lines.flatMap((l) => l.notes.map((n) => n.text))).toEqual(['one', 'both']);
    expect(duet.second!.flatMap((l) => l.notes.map((n) => n.text))).toEqual(['two', 'both']);
    expect(lyricsFromNotes(duet).lines.map((l) => l.text)).toEqual(['one', 'two', 'both']);
    const alone = parseUltraStar('#BPM:240\nP2\n: 0 4 5 two\nE\n')!;
    expect(alone).toMatchObject({ duet: false, lines: [{ notes: [{ text: 'two' }] }] });
    expect(parseUltraStar('#TITLE:x\n')).toBeNull();
  });
});

describe('a video with UltraStar notes', () => {
  it('stays on the list when the notes name the video as their sound', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'couchside-songs-'));
    dirs.push(dir);
    writeFileSync(join(dir, 'harbor.mp4'), 'video');
    writeFileSync(join(dir, 'harbor.txt'), ULTRA.replace('harbor.mp3', 'harbor.mp4\n#VIDEO:harbor.mp4'));
    const songs = await new SongLibrary(dir).list();
    expect(songs).toMatchObject([{ title: 'Neon Harbor', kind: 'video', notesPath: 'harbor.txt' }]);
  });
});

describe('karaoke song routes', () => {
  const setup = () => {
    const app = Fastify();
    const library = new SongLibrary(songsFolder());
    const fake = (async () => new Response('[]')) as unknown as typeof fetch;
    const rooms = registerKaraokeRoutes(app, {
      authenticate: (req) => (req.headers.authorization === 'Bearer tv' ? 'tv-1' : null),
      library,
      lyrics: new LrclibLyrics(fake, () => 0),
    });
    return { app, rooms, tv: { authorization: 'Bearer tv' } };
  };

  it('lists, streams with ranges, and gives .lrc lyrics to the TV', async () => {
    const { app, tv } = setup();
    const list = (await app.inject({ method: 'GET', url: '/karaoke/songs?q=neon', headers: tv })).json();
    expect(list.songs).toEqual([{ id: expect.any(String), title: 'Neon Harbor', artist: 'The Midnight Fleet', kind: 'audio', lyrics: false, notes: true }]);
    const id = list.songs[0].id;
    const part = await app.inject({ method: 'GET', url: `/karaoke/songs/${id}/media`, headers: { ...tv, range: 'bytes=2-5' } });
    expect(part.statusCode).toBe(206);
    expect(part.body).toBe('2345');
    expect(part.headers['content-range']).toBe('bytes 2-5/10');
    expect(part.headers['content-type']).toBe('audio/mpeg');
    expect((await app.inject({ method: 'GET', url: `/karaoke/songs/${id}/media` })).statusCode).toBe(401);

    const all = (await app.inject({ method: 'GET', url: '/karaoke/songs', headers: tv })).json();
    const kitchen = all.songs.find((s: { title: string }) => s.title.includes('Kitchen'));
    const lyrics = (await app.inject({ method: 'GET', url: `/karaoke/songs/${kitchen.id}/lyrics`, headers: tv })).json();
    expect(lyrics).toMatchObject({ found: true, source: 'file', lines: [{ text: 'First line', startMs: 1000 }, { text: 'Second line' }] });
    // The UltraStar file's syllables are the words when there's no .lrc.
    expect((await app.inject({ method: 'GET', url: `/karaoke/songs/${id}/lyrics`, headers: tv })).json()).toMatchObject({
      found: true,
      synced: true,
      lines: [{ text: 'We left', startMs: 1000, words: [{ startMs: 1000, text: 'We' }, { startMs: 1250, text: ' left' }] }],
    });
    const notes = (await app.inject({ method: 'GET', url: `/karaoke/songs/${id}/notes`, headers: tv })).json();
    expect(notes).toMatchObject({ found: true, duet: false, lines: [{ startMs: 1000, endMs: 1500, notes: [{ pitch: 67, durMs: 250 }, { pitch: 69, text: ' left' }] }] });
    expect((await app.inject({ method: 'GET', url: `/karaoke/songs/${kitchen.id}/notes`, headers: tv })).json()).toEqual({ found: false });
  });

  it('lets guests search and queue library songs by id, with the library names', async () => {
    const { app, rooms, tv } = setup();
    const code = rooms.forDevice('tv-1').code;
    const g = (await app.inject({ method: 'POST', url: '/sing/join', payload: { code, name: 'Ana' } })).json();
    const headers = { 'x-guest-token': g.token };
    const found = (await app.inject({ method: 'GET', url: `/sing/songs?code=${code}&q=harbor`, headers })).json();
    expect(found.songs[0]).not.toHaveProperty('path');
    const added = await app.inject({ method: 'POST', url: '/sing/queue', headers, payload: { code, title: 'whatever', source: 'library', ref: found.songs[0].id } });
    expect(added.json().room.queue[0]).toMatchObject({ title: 'Neon Harbor', source: 'library' });
    const bad = await app.inject({ method: 'POST', url: '/sing/queue', headers, payload: { code, title: 'x', source: 'library', ref: 'nope' } });
    // Not 404: the guest page would take that for a closed room and send the guest back to joining.
    expect(bad.statusCode).toBe(409);
    const room = (await app.inject({ method: 'GET', url: '/karaoke/room', headers: tv })).json();
    expect(room.queue[0].song.ref).toBe(found.songs[0].id);
  });

  it('lets the TV queue a song for someone by name', async () => {
    const { app, tv } = setup();
    const list = (await app.inject({ method: 'GET', url: '/karaoke/songs?q=kitchen', headers: tv })).json();
    const room = (await app.inject({ method: 'POST', url: '/karaoke/room/queue', headers: tv, payload: { singerName: 'Sam', source: 'library', ref: list.songs[0].id, title: '' } })).json();
    expect(room.queue[0]).toMatchObject({ singerName: 'Sam', song: { title: 'Slow Dance in the Kitchen' } });
  });
});

describe('videos behind a song', () => {
  const folder = () => {
    const dir = songsFolder();
    writeFileSync(join(dir, 'Ivy Marlow - Slow Dance in the Kitchen.mp4'), 'its video');
    writeFileSync(join(dir, 'Neon', 'clip.webm'), 'neon video');
    writeFileSync(join(dir, 'Neon', 'notes.txt'), ULTRA.replace('#BPM', '#VIDEO:clip.webm\n#VIDEOGAP:-1,5\n#BPM'));
    writeFileSync(join(dir, 'Plain Song.mp3'), 'x');
    writeFileSync(join(dir, 'Whole Video.mp4'), 'x');
    mkdirSync(join(dir, 'Backgrounds'));
    writeFileSync(join(dir, 'Backgrounds', 'waves.mp4'), 'waves');
    writeFileSync(join(dir, 'Backgrounds', 'notes.txt'), 'not a video');
    return dir;
  };

  it('takes the video of the same name or the one the UltraStar file names, and lists neither as a song', async () => {
    const songs = await new SongLibrary(folder()).list();
    expect(songs.map((s) => [s.title, s.kind, s.videoPath, s.videoStartMs])).toEqual([
      ['Neon Harbor', 'audio', 'Neon/clip.webm', -1500],
      ['Plain Song', 'audio', undefined, undefined],
      ['Slow Dance in the Kitchen', 'audio', 'Ivy Marlow - Slow Dance in the Kitchen.mp4', 0],
      ['Whole Video', 'video', undefined, undefined],
    ]);
  });

  it('serves a song its own video, any other the Backgrounds folder, and a video song neither', async () => {
    const library = new SongLibrary(folder());
    const app = Fastify();
    registerKaraokeRoutes(app, { authenticate: () => 'tv', library });
    const id = async (title: string) => (await library.list()).find((s) => s.title === title)!.id;
    const get = (url: string) => app.inject({ url });

    expect((await get(`/karaoke/songs/${await id('Neon Harbor')}/backdrop`)).json()).toEqual({ own: true, startMs: -1500, loops: [] });
    const own = await get(`/karaoke/songs/${await id('Neon Harbor')}/backdrop/media`);
    expect([own.statusCode, own.headers['content-type'], own.body]).toEqual([200, 'video/webm', 'neon video']);

    const plain = (await get(`/karaoke/songs/${await id('Plain Song')}/backdrop`)).json();
    expect(plain).toMatchObject({ own: false, loops: [expect.any(String)] });
    expect((await get(`/karaoke/backgrounds/${plain.loops[0]}/media`)).body).toBe('waves');
    expect((await get(`/karaoke/songs/${await id('Plain Song')}/backdrop/media`)).statusCode).toBe(404);
    expect((await get('/karaoke/backgrounds/nope/media')).statusCode).toBe(404);
    expect((await get(`/karaoke/songs/${await id('Whole Video')}/backdrop`)).json().loops).toEqual([]);
  });

  it('keeps the videos for paired TVs', async () => {
    const app = Fastify();
    registerKaraokeRoutes(app, { authenticate: () => null, library: new SongLibrary(folder()) } as never);
    for (const url of ['/karaoke/songs/x/backdrop', '/karaoke/songs/x/backdrop/media', '/karaoke/backgrounds/x/media']) {
      expect((await app.inject({ url })).statusCode).toBe(401);
    }
  });
});
