import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, utimesSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import Fastify from 'fastify';
import { afterEach, describe, expect, it } from 'vitest';
import { SongLibrary } from '../src/karaoke/library.js';
import { LrclibLyrics, parseLrc } from '../src/karaoke/lyrics.js';
import { hearNotes, notesFromVoice } from '../src/karaoke/melody.js';
import { registerKaraokeRoutes } from '../src/karaoke/routes.js';
import { MIN_FREE_BYTES, StemMaker, type Splitter } from '../src/karaoke/stems.js';

const dirs: string[] = [];
afterEach(() => {
  while (dirs.length) rmSync(dirs.pop()!, { recursive: true, force: true });
});
const folder = (): string => {
  const dir = mkdtempSync(join(tmpdir(), 'couchside-stems-'));
  dirs.push(dir);
  return dir;
};

const RATE = 44_100;
const hz = (midi: number) => 440 * 2 ** ((midi - 69) / 12);

/** A made-up singer: each [midi, seconds] in turn (null is a breath), with overtones, vibrato and a little noise. */
function voice(parts: [number | null, number][], rate: number): Float32Array {
  const out: number[] = [];
  let phase = 0;
  let seed = 7;
  for (const [midi, seconds] of parts) {
    const n = Math.round(seconds * rate);
    for (let i = 0; i < n; i++) {
      seed = (seed * 16_807) % 2_147_483_647;
      const noise = (seed / 2_147_483_647 - 0.5) * 0.004;
      if (midi === null) {
        out.push(noise);
        continue;
      }
      const wobble = 0.3 * Math.sin((2 * Math.PI * 5.5 * i) / rate);
      phase += (2 * Math.PI * hz(midi + wobble)) / rate;
      const edge = Math.min(1, i / (0.02 * rate), (n - i) / (0.02 * rate));
      out.push(edge * 0.3 * (Math.sin(phase) + 0.6 * Math.sin(2 * phase) + 0.3 * Math.sin(3 * phase)) + noise);
    }
  }
  return Float32Array.from(out);
}

/** A 16-bit stereo WAV with the same sound on both sides. */
function wav(samples: Float32Array): Buffer {
  const data = Buffer.alloc(samples.length * 4);
  samples.forEach((s, i) => {
    const v = Math.round(s * 32_767);
    data.writeInt16LE(v, i * 4);
    data.writeInt16LE(v, i * 4 + 2);
  });
  const h = Buffer.alloc(44);
  h.write('RIFF', 0);
  h.writeUInt32LE(36 + data.length, 4);
  h.write('WAVEfmt ', 8);
  h.writeUInt32LE(16, 16);
  h.writeUInt16LE(1, 20);
  h.writeUInt16LE(2, 22);
  h.writeUInt32LE(RATE, 24);
  h.writeUInt32LE(RATE * 4, 28);
  h.writeUInt16LE(4, 32);
  h.writeUInt16LE(16, 34);
  h.write('data', 36);
  h.writeUInt32LE(data.length, 40);
  return Buffer.concat([h, data]);
}

const SUNG = voice([[null, 0.5], [57, 0.5], [60, 0.5], [null, 0.3], [64, 0.8], [null, 1.4], [62, 0.6]], RATE);

const fakeDemucs = (asked: string[] = []): Splitter => async (song, out) => {
  asked.push(song);
  mkdirSync(join(out, 'htdemucs'), { recursive: true });
  writeFileSync(join(out, 'htdemucs', 'vocals.wav'), wav(SUNG));
  writeFileSync(join(out, 'htdemucs', 'no_vocals.wav'), wav(new Float32Array(SUNG.length).fill(0.25)));
};

describe('notes from a voice', () => {
  it('hears held notes, joined ones and breaths, and keeps vibrato as one note', async () => {
    const notes = await hearNotes(voice([[null, 0.5], [57, 0.5], [60, 0.5], [null, 0.3], [64, 0.8]], RATE / 4), RATE / 4);
    expect(notes.map((n) => n.pitch)).toEqual([57, 60, 64]);
    [500, 1000, 1800].forEach((at, i) => expect(Math.abs(notes[i]!.startMs - at)).toBeLessThan(70));
    [500, 500, 800].forEach((d, i) => expect(Math.abs(notes[i]!.durMs - d)).toBeLessThan(110));
  });

  it('hears nothing in silence', async () => {
    expect(await hearNotes(voice([[null, 2]], RATE / 4), RATE / 4)).toEqual([]);
    expect(await hearNotes(new Float32Array(10), RATE / 4)).toEqual([]);
  });

  const heard = [500, 1000, 1800, 4000].map((startMs, i) => ({ startMs, durMs: 400, pitch: 57 + i }));

  it('puts the words of timed lines on their notes', () => {
    const notes = notesFromVoice(heard, parseLrc('[00:00.60]We left lights\n[00:04.00]Oh home again'))!;
    expect(notes.lines.map((l) => l.notes.map((n) => n.text))).toEqual([['We', ' left', ' lights'], ['Oh home again']]);
    expect(notes.lines[0]).toMatchObject({ startMs: 500, endMs: 2200 });
  });

  it('gives a long note\'s extra bars no word, and uses word times when the lyrics have them', () => {
    const spread = notesFromVoice(heard, parseLrc('[00:00.50]Goodnight now'))!;
    expect(spread.lines[0]!.notes.map((n) => n.text)).toEqual(['Goodnight', '', '', ' now']);
    const timed = notesFromVoice(heard, parseLrc('[00:00.50]<00:00.50>Good <00:01.80>night'))!;
    expect(timed.lines[0]!.notes.map((n) => n.text)).toEqual(['Good', '', ' night', '']);
  });

  it('breaks lines at breaths when there are no timed words', () => {
    expect(notesFromVoice(heard, null)!.lines.map((l) => l.notes.length)).toEqual([3, 1]);
    expect(notesFromVoice([], null)).toBeNull();
  });
});

describe('splitting songs', () => {
  const setup = (split: Splitter | null) => {
    const dir = folder();
    writeFileSync(join(dir, 'Ivy Marlow - Slow Dance.mp3'), 'song');
    writeFileSync(join(dir, 'Ivy Marlow - Slow Dance.lrc'), '[00:00.50]We left lights\n[00:03.90]Home\n');
    writeFileSync(join(dir, 'Ivy Marlow - Two.mp3'), 'song');
    const library = new SongLibrary(dir);
    const stems = new StemMaker(library, split);
    const app = Fastify();
    const none = (async () => new Response('[]')) as unknown as typeof fetch;
    registerKaraokeRoutes(app, { authenticate: (r) => (r.headers.authorization === 'Bearer tv' ? 'tv-1' : null), library, lyrics: new LrclibLyrics(none, () => 0), stems });
    const get = (url: string, more = {}) => app.inject({ method: 'GET', url, headers: { authorization: 'Bearer tv', ...more } });
    const post = (url: string, payload?: object) => app.inject({ method: 'POST', url, headers: { authorization: 'Bearer tv' }, ...(payload ? { payload } : {}) });
    return { dir, library, stems, get, post };
  };

  it('splits a queued song, serves music and vocals as one file, and makes notes with its words', async () => {
    const { dir, library, stems, get, post } = setup(fakeDemucs());
    const [song] = await library.search('slow');
    expect((await get(`/karaoke/songs/${song!.id}/vocals`)).json()).toEqual({ state: 'none' });
    expect((await get(`/karaoke/songs/${song!.id}/split`)).statusCode).toBe(404);
    expect((await get(`/karaoke/songs/${song!.id}/notes`)).json()).toEqual({ found: false });

    expect((await post('/karaoke/room/queue', { singerName: 'Ana', source: 'library', ref: song!.id })).statusCode).toBe(200);
    expect(['waiting', 'working']).toContain((await get(`/karaoke/songs/${song!.id}/vocals`)).json().state);
    await stems.idle();
    expect((await get(`/karaoke/songs/${song!.id}/vocals`)).json()).toEqual({ state: 'ready' });

    const file = (await get(`/karaoke/songs/${song!.id}/split`)).rawPayload;
    expect(file.readUInt16LE(22)).toBe(4);
    expect(file.length).toBe(44 + SUNG.length * 8);
    // One moment of the song: music on 1 and 2, the voice on 3 and 4.
    const at = 44 + 40_000 * 8;
    const voiceThen = Math.round(SUNG[40_000]! * 32_767);
    expect([0, 2, 4, 6].map((o) => file.readInt16LE(at + o))).toEqual([8192, 8192, voiceThen, voiceThen]);
    expect((await get(`/karaoke/songs/${song!.id}/split`, { range: 'bytes=0-3' })).body).toBe('RIFF');

    const notes = (await get(`/karaoke/songs/${song!.id}/notes`)).json();
    expect(notes).toMatchObject({ found: true, heard: true, duet: false });
    expect(notes.lines.map((l: { notes: { text: string; pitch: number }[] }) => l.notes.map((n) => [n.text, n.pitch]))).toEqual([[['We', 57], [' left', 60], [' lights', 64]], [['Home', 62]]]);
    expect(readdirSync(join(dir, '.couchside-stems')).sort()).toEqual([`${song!.id}.notes.json`, `${song!.id}.wav`]);
  });

  it('splits every song on request, one that is wanted now first, and a changed song again', async () => {
    const asked: string[] = [];
    const { dir, library, stems, post } = setup(fakeDemucs(asked));
    expect((await post('/karaoke/songs/split')).json()).toEqual({ waiting: 2 });
    await stems.idle();
    expect(asked).toHaveLength(2);
    const [song] = await library.search('slow');
    await stems.want(song!);
    await stems.idle();
    expect(asked).toHaveLength(2);
    const later = new Date(Date.now() + 60_000);
    utimesSync(join(dir, song!.path), later, later);
    expect((await stems.status(song!)).state).toBe('none');
    await stems.want(song!);
    await stems.idle();
    expect(asked).toHaveLength(3);
  });

  it("stops splitting when the PC's drive is nearly full, and says so once", async () => {
    const dir = folder();
    for (const name of ['One', 'Two', 'Three']) writeFileSync(join(dir, `Band - ${name}.mp3`), 'song');
    const library = new SongLibrary(dir);
    const asked: string[] = [];
    const said: string[] = [];
    let free = MIN_FREE_BYTES * 2;
    const stems = new StemMaker(library, async (song, out, signal) => {
      await fakeDemucs(asked)(song, out, signal);
      // The first split used up the room.
      free = 3.5 * 1024 ** 3;
    }, (m) => said.push(m), async () => free);
    const songs = await library.list();
    for (const song of songs) await stems.want(song, false);
    await stems.idle();
    expect(asked).toHaveLength(1);
    expect((await stems.status(songs[0]!)).state).toBe('ready');
    expect(await stems.status(songs[1]!)).toMatchObject({ state: 'failed', problem: expect.stringMatching(/only 3\.5 GB left/) });
    expect((await stems.status(songs[2]!)).state).toBe('failed');
    expect(said).toHaveLength(1);
    // With room again, a song that's asked for is split.
    free = MIN_FREE_BYTES * 2;
    await stems.want(songs[1]!);
    await stems.idle();
    expect((await stems.status(songs[1]!)).state).toBe('ready');
  });

  it('says why a split failed, leaves nothing half made, and goes on to the next song', async () => {
    let first = true;
    const { dir, library, stems } = setup(async (song, out, signal) => {
      if (first) {
        first = false;
        throw new Error('FFmpeg is not installed.');
      }
      await fakeDemucs()(song, out, signal);
    });
    const [one, two] = await library.search('');
    await stems.want(one!);
    await stems.want(two!, false);
    await stems.idle();
    expect(await stems.status(one!)).toEqual({ state: 'failed', problem: 'FFmpeg is not installed.' });
    expect((await stems.status(two!)).state).toBe('ready');
    expect(readdirSync(join(dir, '.couchside-stems')).some((f) => f.startsWith(one!.id))).toBe(false);
  });

  it('is off without Demucs, but still plays songs split before', async () => {
    const { dir, library, stems, post } = setup(null);
    const [song] = await library.search('slow');
    await stems.want(song!);
    expect(await stems.status(song!)).toEqual({ state: 'off' });
    expect((await post('/karaoke/songs/split')).statusCode).toBe(409);
    const other = new StemMaker(library, fakeDemucs());
    await other.want(song!);
    await other.idle();
    expect((await stems.status(song!)).state).toBe('ready');
    expect(readFileSync(join(dir, '.couchside-stems', `${song!.id}.notes.json`), 'utf8')).toContain('"version":1');
  });
});
