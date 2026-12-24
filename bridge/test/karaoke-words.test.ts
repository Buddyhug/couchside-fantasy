import { existsSync, mkdtempSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import Fastify from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { SongLibrary } from '../src/karaoke/library.js';
import { AUTOMATIC, LrclibLyrics, mend, parseLrc, toLrc } from '../src/karaoke/lyrics.js';
import { registerKaraokeRoutes } from '../src/karaoke/routes.js';
import { StemMaker, type Splitter } from '../src/karaoke/stems.js';
import { hasWhisper, linesFrom, voicedFrames, WordMaker, type HeardWord, type Listener } from '../src/karaoke/words.js';

const RATE = 44_100;
const dirs: string[] = [];
afterEach(() => {
  for (const d of dirs.splice(0)) rmSync(d, { recursive: true, force: true });
});

/** A stereo WAV of a tone where [sung] says so, by the second. */
function wav(seconds: number, sung: (s: number) => boolean): Buffer {
  const frames = seconds * RATE;
  const b = Buffer.alloc(44 + frames * 4);
  b.write('RIFF', 0);
  b.writeUInt32LE(36 + frames * 4, 4);
  b.write('WAVEfmt ', 8);
  b.writeUInt32LE(16, 16);
  b.writeUInt16LE(1, 20);
  b.writeUInt16LE(2, 22);
  b.writeUInt32LE(RATE, 24);
  b.writeUInt32LE(RATE * 4, 28);
  b.writeUInt16LE(4, 32);
  b.writeUInt16LE(16, 34);
  b.write('data', 36);
  b.writeUInt32LE(frames * 4, 40);
  for (let i = 0; i < frames; i++) {
    const v = sung(i / RATE) ? Math.round(9000 * Math.sin((2 * Math.PI * 220 * i) / RATE)) : 0;
    b.writeInt16LE(v, 44 + i * 4);
    b.writeInt16LE(v, 46 + i * 4);
  }
  return b;
}

const word = (startMs: number, endMs: number, text: string): HeardWord => ({ startMs, endMs, text });

describe('lines from what was heard', () => {
  const voiced = (from: number, to: number) => Array.from({ length: 1000 }, (_, i) => i * 20 >= from && i * 20 < to);

  it('drops words nobody sang, and starts a word where the voice does', () => {
    const lines = linesFrom([[word(0, 800, 'Thank'), word(800, 900, 'you.')], [word(1000, 2600, 'We'), word(2600, 3000, 'left')]], voiced(2000, 5000));
    expect(lines).toEqual([{ startMs: 2000, endMs: 3000, text: 'We left', words: [{ startMs: 2000, text: 'We' }, { startMs: 2600, text: 'left' }] }]);
  });

  it('breaks at a breath and before a line gets too long', () => {
    const many = Array.from({ length: 12 }, (_, i) => word(i * 300, i * 300 + 280, 'lights'));
    const lines = linesFrom([[...many, word(5000, 5400, 'on')]], voiced(0, 20_000));
    expect(lines.length).toBeGreaterThan(2);
    expect(Math.max(...lines.map((l) => l.text.length))).toBeLessThanOrEqual(42);
    expect(lines.at(-1)).toMatchObject({ startMs: 5000, text: 'on' });
  });

  it('hears nothing in silence', () => {
    expect(voicedFrames(new Float32Array(11_025), 11_025).some(Boolean)).toBe(false);
  });
});

describe('lrc files', () => {
  it('come back as they were written, pauses and word times included', () => {
    const lines = linesFrom([[word(1000, 1500, 'Oh'), word(1500, 2000, 'home')], [word(63_210, 64_000, 'again')]], Array(5000).fill(true));
    const text = toLrc(lines, AUTOMATIC);
    expect(text).toContain('[01:03.21]<01:03.21>again');
    expect(parseLrc(text)).toEqual({ source: 'auto', synced: true, lines });
    expect(parseLrc(toLrc(lines))!.source).toBe('file');
  });

  it('take fixes: moved lines, changed words, new and removed ones', () => {
    const lines = parseLrc('[00:01.00]<00:01.00>We <00:01.50>loft <00:02.00>lights\n[00:03.00]Gone\n[00:05.00]Home')!.lines;
    const fixed = mend(lines, [{ from: 2, startMs: 5000, text: 'Home' }, { from: 0, startMs: 1200, text: 'We  left lights' }, { startMs: 4000, text: 'Oh' }, { startMs: 4500, text: ' ' }]);
    expect(fixed.map((l) => [l.startMs, l.endMs, l.text])).toEqual([[1200, 3200, 'We left lights'], [4000, 5000, 'Oh'], [5000, 10_000, 'Home']]);
    expect(fixed[0]!.words).toEqual([{ startMs: 1200, text: 'We' }, { startMs: 1700, text: 'left' }, { startMs: 2200, text: 'lights' }]);
    expect(mend(lines, [{ from: 0, startMs: 1000, text: 'We left' }])[0]!.words).toBeUndefined();
  });
});

describe('a copy of LRCLIB', () => {
  it('asks a copy of LRCLIB first, and the site for what the copy lacks', async () => {
    const asked: string[] = [];
    const answers: Record<string, unknown> = {};
    const fake = (async (u: URL) => {
      asked.push(u.host);
      return u.host in answers ? Response.json(answers[u.host]) : new Response('', { status: 503 });
    }) as unknown as typeof fetch;
    const lyrics = () => new LrclibLyrics(fake, () => 0, 'http://localhost:3300');
    const timed = (text: string) => [{ duration: 200, syncedLyrics: `[00:01.00]${text}` }];
    answers['localhost:3300'] = timed('near');
    expect((await lyrics().find('Song', ''))!.lines[0]!.text).toBe('near');
    expect(asked).toEqual(['localhost:3300']);
    answers['localhost:3300'] = [{ duration: 200, plainLyrics: 'untimed' }];
    expect((await lyrics().find('Song', ''))!.synced).toBe(false);
    answers['lrclib.net'] = timed('far');
    expect((await lyrics().find('Song', ''))!.lines[0]!.text).toBe('far');
    delete answers['localhost:3300'];
    expect((await lyrics().find('Song', ''))!.lines[0]!.text).toBe('far');
    delete answers['lrclib.net'];
    await expect(lyrics().find('Song', '')).rejects.toThrow('503');
  });
});

describe('writing words', () => {
  const heard: HeardWord[][] = [[word(1000, 1400, 'We'), word(1400, 1900, 'left')], [word(3000, 3500, 'Subtitles')]];
  const split: Splitter = async (_song, out) => {
    mkdirSync(join(out, 'htdemucs'), { recursive: true });
    writeFileSync(join(out, 'htdemucs', 'vocals.wav'), wav(4, (s) => s >= 1 && s < 2));
    writeFileSync(join(out, 'htdemucs', 'no_vocals.wav'), wav(4, () => true));
  };
  const setup = async (listener: Listener | null, lrclib: unknown = []) => {
    const dir = mkdtempSync(join(tmpdir(), 'words-'));
    dirs.push(dir);
    writeFileSync(join(dir, 'Ivy Marlow - Slow Dance.mp3'), 'song');
    const library = new SongLibrary(dir);
    const stems = new StemMaker(library, split);
    const lyrics = new LrclibLyrics((async () => (lrclib === null ? new Response('', { status: 503 }) : Response.json(lrclib))) as unknown as typeof fetch, () => 0);
    const words = new WordMaker(library, stems, lyrics, listener);
    const app = Fastify();
    registerKaraokeRoutes(app, { authenticate: (r) => (r.headers.authorization === 'Bearer tv' ? 'tv-1' : null), guestBaseUrl: 'http://pc:8787', library, lyrics, stems, words });
    const tv = async (method: 'GET' | 'POST', url: string, payload?: object) => app.inject({ method, url, headers: { authorization: 'Bearer tv' }, ...(payload ? { payload } : {}) });
    const [song] = await library.list();
    return { dir, library, stems, words, app, tv, song: song!, lrc: join(dir, 'Ivy Marlow - Slow Dance.lrc') };
  };
  const done = async (s: { stems: StemMaker; words: WordMaker }) => {
    await s.stems.idle();
    await s.words.idle();
  };

  it('listens to a queued song once it is split, and marks the words as automatic', async () => {
    let voice = Buffer.alloc(0);
    const s = await setup(async (path) => {
      voice = readFileSync(path);
      return heard;
    });
    await s.tv('POST', '/karaoke/room/queue', { singerName: 'Ana', source: 'library', ref: s.song.id });
    await done(s);
    expect([voice.readUInt16LE(22), voice.readUInt32LE(24), voice.length]).toEqual([1, 22_050, 44 + 4 * 22_050 * 2]);
    const lyrics = (await s.tv('GET', `/karaoke/songs/${s.song.id}/lyrics`)).json();
    expect(lyrics).toMatchObject({ found: true, source: 'auto', synced: true });
    expect(lyrics.lines.map((l: { text: string }) => l.text)).toEqual(['We left']);
    expect((await s.tv('GET', '/karaoke/songs')).json().songs[0]).toMatchObject({ lyrics: true, auto: true });
    expect((await s.tv('GET', `/karaoke/songs/${s.song.id}/vocals`)).json()).toEqual({ state: 'ready' });
  });

  it('says the words are on their way, and never writes over a file put there meanwhile', async () => {
    let go = () => {};
    const s = await setup(() => new Promise((resolve) => (go = () => resolve(heard))));
    await s.stems.want(s.song);
    await s.stems.idle();
    await expect.poll(async () => (await s.tv('GET', `/karaoke/songs/${s.song.id}/vocals`)).json()).toEqual({ state: 'ready', words: 'working' });
    expect((await s.tv('GET', `/karaoke/songs/${s.song.id}/lyrics`)).json()).toEqual({ found: false, making: true });
    writeFileSync(s.lrc, '[00:01.00]Mine');
    await new Promise((r) => setTimeout(r, 50));
    go();
    await done(s);
    expect(readFileSync(s.lrc, 'utf8')).toBe('[00:01.00]Mine');
  });

  it('keeps lyrics LRCLIB has beside the song, and tries later when it cannot be asked', async () => {
    const synced = await setup(async () => heard, [{ trackName: 'Slow Dance', duration: 4, syncedLyrics: '[00:01.00]We left' }]);
    await synced.stems.want(synced.song);
    await done(synced);
    expect(await synced.words.status(synced.song)).toEqual({ state: 'none' });
    expect((await synced.tv('GET', `/karaoke/songs/${synced.song.id}/lyrics`)).json()).toMatchObject({ source: 'lrclib', lines: [{ startMs: 1000, text: 'We left' }] });
    expect(readFileSync(synced.lrc, 'utf8')).toContain('LRCLIB');
    // Before any split, the first time the TV asks with the song's length keeps them too.
    const sung = await setup(null, [{ trackName: 'Slow Dance', duration: 4, syncedLyrics: '[00:01.00]We left' }]);
    await sung.tv('GET', `/karaoke/songs/${sung.song.id}/lyrics`);
    expect(existsSync(sung.lrc)).toBe(false);
    await sung.tv('GET', `/karaoke/songs/${sung.song.id}/lyrics?durationMs=4000`);
    expect(existsSync(sung.lrc)).toBe(true);
    const down = await setup(async () => heard, null);
    await down.stems.want(down.song);
    await done(down);
    expect(existsSync(down.lrc)).toBe(false);
    expect(await down.words.status(down.song)).toMatchObject({ state: 'failed' });
  });

  it('writes nothing for a song without words, and does nothing without Whisper', async () => {
    const quiet = await setup(async () => [[word(3000, 3500, 'Subtitles')]]);
    await quiet.stems.want(quiet.song);
    await done(quiet);
    expect(existsSync(quiet.lrc)).toBe(false);
    expect(await quiet.words.status(quiet.song)).toEqual({ state: 'silent' });
    const off = await setup(null);
    await off.stems.want(off.song);
    await done(off);
    expect(await off.words.status(off.song)).toEqual({ state: 'off' });
    expect(await hasWhisper('no-such-python')).toBe(false);
  });

  it('fixes words from the phone with the code the TV shows, and keeps the first file', async () => {
    const s = await setup(async () => heard);
    await s.stems.want(s.song);
    await done(s);
    const url: string = (await s.tv('GET', '/karaoke/room')).json().wordsUrl;
    expect(url).toMatch(/^http:\/\/pc:8787\/sing\/words#.{24}$/);
    const headers = { 'x-words-key': url.split('#')[1]! };
    const at = `/sing/words/${s.song.id}`;
    expect((await s.app.inject({ method: 'GET', url: at, headers: { 'x-words-key': 'guess' } })).statusCode).toBe(401);
    expect((await s.app.inject({ method: 'GET', url: '/sing/words/songs', headers })).json().songs).toMatchObject([{ title: 'Slow Dance', auto: true }]);
    const open = (await s.app.inject({ method: 'GET', url: at, headers })).json();
    expect(open).toMatchObject({ source: 'auto', synced: true, lines: [{ startMs: 1000, text: 'We left' }] });
    const save = (version: string) => s.app.inject({ method: 'PUT', url: at, headers, payload: { version, lines: [{ from: 0, startMs: 1100, text: 'We lift' }] } });
    expect((await save(open.version)).statusCode).toBe(200);
    expect((await save(open.version)).statusCode).toBe(409);
    expect((await s.tv('GET', `/karaoke/songs/${s.song.id}/lyrics`)).json()).toMatchObject({ source: 'file', lines: [{ startMs: 1100, text: 'We lift', words: [{ startMs: 1100 }, { startMs: 1500 }] }] });
    expect(readFileSync(`${s.lrc}.bak`, 'utf8')).toContain(AUTOMATIC);
    expect((await s.app.inject({ method: 'GET', url: `${at}/media?key=${headers['x-words-key']}` })).body).toBe('song');
    expect((await s.app.inject({ method: 'GET', url: `${at}/media` })).statusCode).toBe(401);
  });
});
