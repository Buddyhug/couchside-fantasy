import { createHash } from 'node:crypto';
import { constants, createReadStream } from 'node:fs';
import { copyFile, stat, writeFile } from 'node:fs/promises';
import { extname } from 'node:path';
import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { z } from 'zod';
import { summary, type LibrarySong, type SongLibrary } from './library.js';
import { FROM_LRCLIB, mend, parseLrc, toLrc, type LrclibLyrics, type Lyrics } from './lyrics.js';
import { notesFromVoice } from './melody.js';
import { lyricsFromNotes, parseUltraStar, type SongNotes } from './notes.js';
import { guestPage } from './page.js';
import type { StemMaker } from './stems.js';
import { readText } from './text.js';
import type { WordMaker } from './words.js';
import { wordsPage } from './words-page.js';
import { hasOwnWords, songOf, YouTubeError, type VideoKind, type YouTubeKaraoke } from './youtube.js';
import { KaraokeRooms, RoomError, songSchema, type KaraokeRoom, type QueueEntry, type RoomView } from './room.js';

/**
 * Karaoke (docs/bridge-api.md, Karaoke): the TV's room and queue, and the page guests open on their phones.
 * The TV uses its device token. Guests use the room's code once, then the guest token /sing/join gives them.
 */

const joinSchema = z.object({ code: z.string().regex(/^\d{4}$/), name: z.string().max(60).default('') });
const addSchema = songSchema.extend({ code: z.string().regex(/^\d{4}$/) });

const fixSchema = z.object({
  version: z.string().max(40),
  lines: z.array(z.object({ from: z.number().int().min(0).optional(), startMs: z.number().min(0).max(4 * 60 * 60_000), text: z.string().max(300) })).max(1000),
});

/** Wrong room codes allowed from one address in a window, so the 9,000 codes can't simply be tried in turn. */
const MAX_MISSES = 15;
const MISS_WINDOW_MS = 10 * 60_000;

/** YouTube searches one guest may make in an hour: the whole house shares 100 a day. */
const MAX_GUEST_SEARCHES = 10;
/** A music video can run longer than its song: a scene before it, credits after. */
const VIDEO_EXTRA_MS = 90_000;
const SEARCH_WINDOW_MS = 60 * 60_000;
/** Songs of the folder a TV is sent at once; `total` says how many there are, and a search finds the rest. */
const TV_SONGS = 300;
const GUEST_SONGS = 30;
/** More background videos than a song needs. */
const MAX_LOOPS = 20;

const MEDIA_TYPES: Record<string, string> = {
  '.mp3': 'audio/mpeg', '.m4a': 'audio/mp4', '.aac': 'audio/aac', '.ogg': 'audio/ogg', '.opus': 'audio/ogg', '.flac': 'audio/flac', '.wav': 'audio/wav',
  '.mp4': 'video/mp4', '.m4v': 'video/mp4', '.webm': 'video/webm', '.mkv': 'video/x-matroska',
};

export function registerKaraokeRoutes(
  app: FastifyInstance,
  opts: {
    authenticate: (req: FastifyRequest) => string | null;
    /** Where phones open the guest page: KARAOKE_GUEST_URL, else PUBLIC_URL. None: the TV says to set one. */
    guestBaseUrl?: string;
    now?: () => number;
    rooms?: KaraokeRooms;
    /** Your song files. None: no library songs, only typed names. */
    library?: SongLibrary;
    /** Timed lyrics by song name. None: only .lrc files next to your songs. */
    lyrics?: LrclibLyrics;
    /** Splits the singer from the music. None: songs only play as they are. */
    stems?: StemMaker;
    /** Writes timed words for songs without any. None: those songs have none. */
    words?: WordMaker;
    /** Karaoke videos on YouTube. None, or no key: no YouTube search. */
    youtube?: YouTubeKaraoke;
    /** Spotify playlists can be picked from (spotify.ts). */
    spotify?: boolean;
  },
): KaraokeRooms {
  const now = opts.now ?? Date.now;
  const rooms = opts.rooms ?? new KaraokeRooms(now);
  const misses = new Map<string, number[]>();
  const searches = new Map<string, number[]>();

  const tvView = (room: KaraokeRoom) => ({
    ...room.view(),
    joinUrl: opts.guestBaseUrl ? `${opts.guestBaseUrl}/sing?room=${room.code}` : null,
    // After the #, so it stays out of the server's log.
    wordsUrl: opts.guestBaseUrl && opts.library?.dir ? `${opts.guestBaseUrl}/sing/words#${room.wordsKey}` : null,
  });

  const tv = (req: FastifyRequest, reply: FastifyReply): KaraokeRoom | null => {
    void reply.header('Cache-Control', 'no-store');
    const deviceId = opts.authenticate(req);
    if (!deviceId) {
      void reply.code(401).send({ error: 'unauthorized', message: 'Pair this TV with the bridge first.' });
      return null;
    }
    return rooms.forDevice(deviceId);
  };

  /**
   * [guest]: the guest page takes a 404 to mean the room is gone and signs the phone out, so a song that
   * just isn't waiting any more (it started, or the TV removed it) is a 409 there.
   */
  const failed = (reply: FastifyReply, err: unknown, guest = false) => {
    if (err instanceof RoomError) {
      const status = err.code === 'not_found' ? (guest ? 409 : 404) : err.code === 'not_yours' ? 403 : 409;
      return reply.code(status).send({ error: guest && err.code === 'not_found' ? 'song_gone' : err.code, message: err.message });
    }
    throw err;
  };

  app.get('/karaoke/room', async (req, reply) => {
    const room = tv(req, reply);
    return room ? reply.send(tvView(room)) : reply;
  });

  app.post('/karaoke/room/next', async (req, reply) => {
    const room = tv(req, reply);
    if (!room) return reply;
    room.next();
    return reply.send(tvView(room));
  });

  app.post('/karaoke/room/stop', async (req, reply) => {
    const room = tv(req, reply);
    if (!room) return reply;
    room.stop();
    return reply.send(tvView(room));
  });

  app.post('/karaoke/room/reset', async (req, reply) => {
    const deviceId = opts.authenticate(req);
    void reply.header('Cache-Control', 'no-store');
    if (!deviceId) return reply.code(401).send({ error: 'unauthorized', message: 'Pair this TV with the bridge first.' });
    return reply.send(tvView(rooms.reset(deviceId)));
  });

  app.delete('/karaoke/room/queue/:id', async (req, reply) => {
    const room = tv(req, reply);
    if (!room) return reply;
    try {
      room.remove((req.params as { id: string }).id);
    } catch (err) {
      return failed(reply, err);
    }
    return reply.send(tvView(room));
  });

  app.post('/karaoke/room/queue/:id/next', async (req, reply) => {
    const room = tv(req, reply);
    if (!room) return reply;
    try {
      room.playNext((req.params as { id: string }).id);
    } catch (err) {
      return failed(reply, err);
    }
    return reply.send(tvView(room));
  });

  // ---- Your songs ----

  const songsAnswer = async (q: unknown, limit = TV_SONGS) => {
    const all = opts.library ? await opts.library.matching(typeof q === 'string' ? q.slice(0, 100) : '') : [];
    return { songs: all.slice(0, limit).map(summary), total: all.length, folder: opts.library?.dir ?? null, problem: opts.library?.problem ?? (opts.library ? null : 'No songs folder is set.'), youtube: opts.youtube?.on ?? false, spotify: opts.spotify ?? false };
  };

  /** The library song [id] for a paired TV, or null after answering. */
  const tvSong = async (req: FastifyRequest, reply: FastifyReply): Promise<LibrarySong | null> => {
    if (!tv(req, reply)) return null;
    const song = await opts.library?.find((req.params as { id: string }).id);
    if (!song) {
      void reply.code(404).send({ error: 'not_found', message: "That song isn't in your songs folder any more." });
      return null;
    }
    return song;
  };

  app.get('/karaoke/songs', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    return reply.send(await songsAnswer((req.query as Record<string, unknown> | undefined)?.q));
  });

  app.post('/karaoke/songs/rescan', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    await opts.library?.rescan();
    return reply.send(await songsAnswer(''));
  });

  const sendFile = async (req: FastifyRequest, reply: FastifyReply, file: string | null | undefined) => {
    if (!file) return reply.code(404).send({ error: 'not_found', message: 'Not in the songs folder.' });
    let size: number;
    try {
      size = (await stat(file)).size;
    } catch {
      return reply.code(404).send({ error: 'not_found', message: "That song's file is gone." });
    }
    void reply.header('Accept-Ranges', 'bytes').header('Content-Type', MEDIA_TYPES[extname(file).toLowerCase()] ?? 'application/octet-stream');
    const range = /^bytes=(\d*)-(\d*)$/.exec(String(req.headers.range ?? ''));
    if (range && (range[1] || range[2])) {
      let start = range[1] ? Number(range[1]) : size - Number(range[2]);
      let end = range[1] && range[2] ? Number(range[2]) : size - 1;
      start = Math.max(0, start);
      end = Math.min(end, size - 1);
      if (start > end || start >= size) return reply.code(416).header('Content-Range', `bytes */${size}`).send();
      return reply.code(206).header('Content-Range', `bytes ${start}-${end}/${size}`).header('Content-Length', end - start + 1).send(createReadStream(file, { start, end }));
    }
    return reply.header('Content-Length', size).send(createReadStream(file));
  };

  app.get('/karaoke/songs/:id/media', async (req, reply) => {
    const song = await tvSong(req, reply);
    return song ? sendFile(req, reply, opts.library?.file(song.path)) : reply;
  });

  // ---- Videos behind the words of an audio song ----

  /** The song's own video, and where it is when the song starts; else videos for any song, in a new order each time. */
  app.get('/karaoke/songs/:id/backdrop', async (req, reply) => {
    const song = await tvSong(req, reply);
    if (!song) return reply;
    // A song that is a video shows its own picture.
    if (song.kind === 'video') return reply.send({ own: false, startMs: 0, loops: [] });
    if (song.videoPath) return reply.send({ own: true, startMs: song.videoStartMs ?? 0, loops: [] });
    const ids = ((await opts.library?.backgrounds()) ?? []).map((b) => b.id);
    for (let i = ids.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [ids[i], ids[j]] = [ids[j]!, ids[i]!];
    }
    return reply.send({ own: false, startMs: 0, loops: ids.slice(0, MAX_LOOPS) });
  });

  app.get('/karaoke/songs/:id/backdrop/media', async (req, reply) => {
    const song = await tvSong(req, reply);
    return song ? sendFile(req, reply, song.videoPath ? opts.library?.file(song.videoPath) : null) : reply;
  });

  app.get('/karaoke/backgrounds/:id/media', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    const { id } = req.params as { id: string };
    const loop = (await opts.library?.backgrounds())?.find((b) => b.id === id);
    return sendFile(req, reply, loop ? opts.library?.file(loop.path) : null);
  });

  // ---- The singer's voice, apart from the music ----

  app.get('/karaoke/songs/:id/vocals', async (req, reply) => {
    const song = await tvSong(req, reply);
    if (!song) return reply;
    if (!opts.stems) return reply.send({ state: 'off' });
    const words = await opts.words?.status(song);
    const busy = words && words.state !== 'none' && words.state !== 'off';
    return reply.send({ ...(await opts.stems.status(song)), ...(busy ? { words: words.state } : {}) });
  });

  /** Music and vocals in one WAV: channels 1 and 2 are the music, 3 and 4 the singer. */
  app.get('/karaoke/songs/:id/split', async (req, reply) => {
    const song = await tvSong(req, reply);
    return song ? sendFile(req, reply, await opts.stems?.file(song)) : reply;
  });

  app.post('/karaoke/songs/split', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    if (!opts.stems?.on) return reply.code(409).send({ error: 'demucs_off', message: "Demucs isn't set up on the PC yet (KARAOKE_DEMUCS_PYTHON in the bridge's .env)." });
    for (const song of (await opts.library?.list()) ?? []) {
      await opts.stems.want(song, false);
      await opts.words?.want(song, false);
    }
    return reply.send({ waiting: opts.stems.waiting });
  });

  /** Splits a song as soon as somebody queues it, so it's ready by their turn. */
  const splitSoon = async (song: { source: string; ref?: string | undefined }): Promise<void> => {
    const found = song.source === 'library' && song.ref ? await opts.library?.find(song.ref) : null;
    if (!found) return;
    await opts.stems?.want(found);
    await opts.words?.want(found);
  };

  /** The notes of a song with an UltraStar file beside it. Null when it has none or it can't be read. */
  const notesFor = async (song: LibrarySong): Promise<SongNotes | null> => {
    const file = song.notesPath ? opts.library?.file(song.notesPath) : null;
    if (!file) return null;
    try {
      return parseUltraStar(await readText(file));
    } catch {
      return null;
    }
  };

  /** Lyrics for a song: its .lrc file (not one the bridge wrote by ear, if there's an UltraStar file), else its UltraStar file's words, else LRCLIB by name. Null when none has any. */
  const lyricsFor = async (title: string, artist: string, durationMs: number | undefined, lrcPath?: string, song?: LibrarySong): Promise<Lyrics | null> => {
    if (lrcPath) {
      const file = opts.library?.file(lrcPath);
      if (file) {
        try {
          const parsed = parseLrc(await readText(file), 'file');
          if (parsed && !(parsed.source === 'auto' && song?.notesPath)) return parsed;
        } catch {
          // Unreadable: try LRCLIB.
        }
      }
    }
    // An UltraStar file times every syllable.
    const notes = song ? await notesFor(song) : null;
    if (notes) return lyricsFromNotes(notes);
    const found = opts.lyrics ? await opts.lyrics.find(title, artist, durationMs) : null;
    // Kept beside the song once its length has picked the right version, so the next time needs no connection.
    if (song && !song.lrcPath && durationMs && found?.synced) {
      await opts.library?.addLyrics(song, toLrc(found.lines, FROM_LRCLIB)).catch((err: unknown) => app.log.warn(err, "Karaoke: couldn't keep a song's lyrics"));
    }
    return found;
  };

  const durationOf = (q: Record<string, unknown> | undefined): number | undefined => {
    const n = Number(q?.durationMs);
    return Number.isFinite(n) && n > 0 && n < 60 * 60_000 ? n : undefined;
  };

  const sendLyrics = async (reply: FastifyReply, find: () => Promise<Lyrics | null>, making = false) => {
    try {
      const lyrics = await find();
      return await reply.send(lyrics ? { found: true, ...lyrics } : { found: false, ...(making ? { making } : {}) });
    } catch {
      return reply.code(502).send({ error: 'lyrics_unavailable', message: "The lyrics service isn't answering. Try again in a minute." });
    }
  };

  app.get('/karaoke/songs/:id/lyrics', async (req, reply) => {
    const song = await tvSong(req, reply);
    if (!song) return reply;
    const q = req.query as Record<string, unknown> | undefined;
    const { state } = (await opts.words?.status(song)) ?? { state: 'none' };
    return sendLyrics(reply, () => lyricsFor(song.title, song.artist, durationOf(q), song.lrcPath, song), state === 'waiting' || state === 'working');
  });

  app.get('/karaoke/songs/:id/notes', async (req, reply) => {
    const song = await tvSong(req, reply);
    if (!song) return reply;
    const notes = (await notesFor(song)) ?? (await notesHeard(song));
    return reply.send(notes ? { found: true, ...notes } : { found: false });
  });

  /** Notes for a song with none written: what was heard in its split-off vocals, under its timed words. */
  const notesHeard = async (song: LibrarySong): Promise<SongNotes | null> => {
    const heard = await opts.stems?.heard(song).catch(() => null);
    const last = heard?.[heard.length - 1];
    if (!heard || !last) return null;
    const words = await lyricsFor(song.title, song.artist, await opts.stems?.durationMs(song), song.lrcPath).catch(() => null);
    const notes = notesFromVoice(heard, words);
    return notes && { ...notes, heard: true };
  };

  app.get('/karaoke/lyrics', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    const q = (req.query ?? {}) as Record<string, unknown>;
    const title = typeof q.title === 'string' ? q.title.trim().slice(0, 120) : '';
    const artist = typeof q.artist === 'string' ? q.artist.trim().slice(0, 120) : '';
    if (!title) return reply.code(400).send({ error: 'bad_request', message: 'Which song?' });
    return sendLyrics(reply, () => lyricsFor(title, artist, durationOf(q)));
  });

  // ---- Karaoke videos on YouTube ----

  const sendVideos = async (reply: FastifyReply, q: unknown, kind: VideoKind = 'karaoke') => {
    try {
      const videos = (await opts.youtube?.search(typeof q === 'string' ? q : '', kind)) ?? [];
      return await reply.send({ videos });
    } catch (err) {
      return youtubeFailed(reply, err);
    }
  };

  const youtubeFailed = (reply: FastifyReply, err: unknown) => {
    if (!(err instanceof YouTubeError)) throw err;
    const status = err.code === 'youtube_off' ? 409 : err.code === 'youtube_limit' ? 429 : 502;
    return reply.code(status).send({ error: err.code, message: err.message });
  };

  app.get('/karaoke/youtube', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    return sendVideos(reply, (req.query as Record<string, unknown> | undefined)?.q);
  });

  app.get('/karaoke/youtube/official', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    return sendVideos(reply, (req.query as Record<string, unknown> | undefined)?.q, 'official');
  });

  /** Timed words to show beside a music video, never over it. A karaoke video has its own. */
  app.get('/karaoke/youtube/:id/lyrics', async (req, reply) => {
    if (!tv(req, reply)) return reply;
    let video: Awaited<ReturnType<YouTubeKaraoke['find']>> | undefined;
    try {
      video = await opts.youtube?.find((req.params as { id: string }).id);
    } catch (err) {
      return youtubeFailed(reply, err);
    }
    if (!video) return reply.code(404).send({ error: 'not_found', message: NO_VIDEO });
    if (hasOwnWords(video.title)) return reply.send({ found: false, onVideo: true });
    const { title, artist } = songOf(video);
    const { durationMs } = video;
    return sendLyrics(reply, async () => {
      // Without times there's nothing to follow beside a video.
      const timed = async (song: string, by: string) => {
        const found = await opts.lyrics?.find(song, by, durationMs, VIDEO_EXTRA_MS);
        return found?.synced ? found : null;
      };
      // Some titles put the song before the artist.
      return (await timed(title, artist)) ?? (artist ? await timed(artist, title) : null);
    });
  });

  /** A queued song as the room keeps it: a library song or a video takes its own names, and must exist. */
  const resolveSong = async (song: z.infer<typeof songSchema>): Promise<z.infer<typeof songSchema> | null> => {
    if (song.source === 'youtube') {
      const video = song.ref ? await opts.youtube?.find(song.ref) : null;
      return video ? { title: video.title.slice(0, 120), artist: video.channel.slice(0, 120), source: 'youtube', ref: video.id } : null;
    }
    if (song.source !== 'library') return song;
    const found = song.ref ? await opts.library?.find(song.ref) : null;
    return found ? { title: found.title, artist: found.artist, source: 'library', ref: found.id } : null;
  };

  app.post('/karaoke/room/queue', async (req, reply) => {
    const room = tv(req, reply);
    if (!room) return reply;
    // A library song or a video needs only its id: the title comes with it.
    const body = songSchema.extend({ title: z.string().trim().max(120).default(''), singerName: z.string().max(60).default('') }).safeParse(req.body);
    if (!body.success || (body.data.source === 'request' && !body.data.title)) return reply.code(400).send({ error: 'bad_request', message: 'Which song, and who sings it?' });
    const { singerName, ...asked } = body.data;
    let song: Awaited<ReturnType<typeof resolveSong>>;
    try {
      song = await resolveSong(asked);
    } catch (err) {
      return youtubeFailed(reply, err);
    }
    if (!song) return reply.code(404).send({ error: 'not_found', message: asked.source === 'youtube' ? NO_VIDEO : "That song isn't in your songs folder any more." });
    try {
      room.addAs(singerName, song);
      await splitSoon(song);
    } catch (err) {
      return failed(reply, err);
    }
    return reply.send(tvView(room));
  });

  /**
   * The TV found the song a typed request meant: the entry keeps its singer and its place, and plays the
   * library song or video from now on.
   */
  app.post('/karaoke/room/queue/:id/song', async (req, reply) => {
    const room = tv(req, reply);
    if (!room) return reply;
    const body = z.object({ source: z.enum(['library', 'youtube']), ref: z.string().trim().min(1).max(200) }).safeParse(req.body);
    if (!body.success) return reply.code(400).send({ error: 'bad_request', message: 'Which song is it?' });
    let song: Awaited<ReturnType<typeof resolveSong>>;
    try {
      song = await resolveSong({ title: 'x', artist: '', ...body.data });
    } catch (err) {
      return youtubeFailed(reply, err);
    }
    if (!song) return reply.code(404).send({ error: 'not_found', message: body.data.source === 'youtube' ? NO_VIDEO : "That song isn't in your songs folder any more." });
    try {
      room.setSong((req.params as { id: string }).id, song);
      await splitSoon(song);
    } catch (err) {
      return failed(reply, err);
    }
    return reply.send(tvView(room));
  });

  // ---- Fixing words, from a phone that scanned the TV's code for it ----

  app.get('/sing/words', async (_req, reply) => {
    return reply
      .header('Cache-Control', 'no-store')
      .header('Content-Security-Policy', "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; media-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
      .header('Referrer-Policy', 'no-referrer')
      .type('text/html; charset=utf-8')
      .send(wordsPage());
  });

  const mayFix = (reply: FastifyReply, key: unknown): boolean => {
    void reply.header('Cache-Control', 'no-store');
    if (typeof key === 'string' && rooms.byWordsKey(key)) return true;
    void reply.code(401).send({ error: 'scan_again', message: 'This link has run out. Scan the code on the TV again.' });
    return false;
  };

  /** The song to fix, or null after answering. An UltraStar song's words are its notes, so they're fixed in that file. */
  const songToFix = async (req: FastifyRequest, reply: FastifyReply): Promise<LibrarySong | null> => {
    const song = await opts.library?.find((req.params as { id: string }).id);
    if (song && !song.notesPath) return song;
    void reply.code(404).send({ error: 'not_found', message: song ? "This song's words are in its UltraStar .txt file. Fix them there." : "That song isn't in your songs folder any more." });
    return null;
  };

  const wordsNow = async (song: LibrarySong): Promise<Lyrics | null> => lyricsFor(song.title, song.artist, await opts.stems?.durationMs(song), song.lrcPath, song);

  /** By starts and words only, to the hundredth an .lrc holds: the same lyrics read back from a file count as the same. */
  const versionOf = (lyrics: Lyrics | null): string => createHash('sha256').update(JSON.stringify((lyrics?.lines ?? []).map((l) => [Math.round(l.startMs / 10), l.text]))).digest('base64url').slice(0, 16);

  app.get('/sing/words/songs', async (req, reply) => {
    if (!mayFix(reply, req.headers['x-words-key'])) return reply;
    const q = (req.query as Record<string, unknown> | undefined)?.q;
    const songs = (await opts.library?.search(typeof q === 'string' ? q.slice(0, 120) : '', 500)) ?? [];
    // The ones most likely to need it first.
    return reply.send({ songs: songs.filter((s) => !s.notesPath).sort((a, b) => Number(b.lrcAuto ?? false) - Number(a.lrcAuto ?? false)).slice(0, 100).map(summary) });
  });

  app.get('/sing/words/:id', async (req, reply) => {
    if (!mayFix(reply, req.headers['x-words-key'])) return reply;
    const song = await songToFix(req, reply);
    if (!song) return reply;
    try {
      const lyrics = await wordsNow(song);
      return await reply.send({ song: summary(song), version: versionOf(lyrics), source: lyrics?.source ?? null, synced: lyrics?.synced ?? false, lines: (lyrics?.lines ?? []).map((l) => ({ startMs: l.startMs, text: l.text })) });
    } catch {
      return reply.code(502).send({ error: 'lyrics_unavailable', message: "The lyrics service isn't answering. Try again in a minute." });
    }
  });

  /** Saves fixes as the song's .lrc, which then comes before every other lyrics. The first file there was is kept as .lrc.bak. */
  app.put('/sing/words/:id', async (req, reply) => {
    if (!mayFix(reply, req.headers['x-words-key'])) return reply;
    const song = await songToFix(req, reply);
    if (!song) return reply;
    const body = fixSchema.safeParse(req.body);
    if (!body.success) return reply.code(400).send({ error: 'bad_request', message: 'Those lyrics could not be read.' });
    let lyrics: Lyrics | null;
    try {
      lyrics = await wordsNow(song);
    } catch {
      return reply.code(502).send({ error: 'lyrics_unavailable', message: "The lyrics service isn't answering. Try again in a minute." });
    }
    if (versionOf(lyrics) !== body.data.version) return reply.code(409).send({ error: 'changed', message: 'These lyrics changed since you opened them. Open the song again.' });
    const lines = mend(lyrics?.lines ?? [], body.data.lines);
    if (lines.length === 0) return reply.code(400).send({ error: 'bad_request', message: 'Leave at least one line.' });
    const source = opts.library?.file(song.path);
    const known = song.lrcPath ? opts.library?.file(song.lrcPath) : null;
    if (!source) return reply.code(404).send({ error: 'not_found', message: "That song isn't in your songs folder any more." });
    const file = known ?? source.slice(0, -extname(source).length) + '.lrc';
    try {
      if (known) {
        await copyFile(known, `${known}.bak`, constants.COPYFILE_EXCL).catch((err: NodeJS.ErrnoException) => {
          if (err.code !== 'EEXIST') throw err;
        });
      }
      // Words nobody has timed yet stay plain text.
      const plain = lines.length > 1 && lines.every((l) => l.startMs === 0);
      await writeFile(file, plain ? lines.map((l) => l.text).join('\n') + '\n' : toLrc(lines));
    } catch {
      return reply.code(500).send({ error: 'not_saved', message: "The bridge couldn't write in your songs folder." });
    }
    await opts.library?.rescan();
    return reply.send({ saved: true, lines: lines.length });
  });

  /** The song itself, to hear a line while fixing it. A player can't send a header, so the key is in the address. */
  app.get('/sing/words/:id/media', { logLevel: 'silent' }, async (req, reply) => {
    if (!mayFix(reply, (req.query as Record<string, unknown> | undefined)?.key)) return reply;
    const song = await songToFix(req, reply);
    return song ? sendFile(req, reply, opts.library?.file(song.path)) : reply;
  });

  // ---- Guests ----

  app.get('/sing', async (_req, reply) => {
    return reply
      .header('Cache-Control', 'no-store')
      .header('Content-Security-Policy', "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; connect-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'")
      .header('Referrer-Policy', 'no-referrer')
      .type('text/html; charset=utf-8')
      .send(guestPage());
  });

  /** The room for [code], or null after answering: a wrong code counts against the caller's address. */
  const roomByCode = (req: FastifyRequest, reply: FastifyReply, code: string): KaraokeRoom | null => {
    const ip = req.ip;
    const t = now();
    const recent = (misses.get(ip) ?? []).filter((at) => at > t - MISS_WINDOW_MS);
    if (recent.length >= MAX_MISSES) {
      void reply.code(429).send({ error: 'slow_down', message: 'Too many wrong room codes. Wait a few minutes and check the code on the TV.' });
      return null;
    }
    const room = rooms.byCode(code);
    if (!room) {
      recent.push(t);
      misses.set(ip, recent);
      void reply.code(404).send({ error: 'no_room', message: 'No room has that code. Check the code on the TV.' });
      return null;
    }
    return room;
  };

  const guestToken = (req: FastifyRequest): string => {
    const h = req.headers['x-guest-token'];
    return typeof h === 'string' ? h : '';
  };

  app.post('/sing/join', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const body = joinSchema.safeParse(req.body);
    if (!body.success) return reply.code(400).send({ error: 'bad_request', message: 'Type the 4-digit room code from the TV.' });
    const room = roomByCode(req, reply, body.data.code);
    if (!room) return reply;
    try {
      const { singer, token } = room.join(body.data.name);
      return await reply.send({ code: room.code, token, singer });
    } catch (err) {
      return failed(reply, err);
    }
  });

  app.get('/sing/room', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const code = String((req.query as Record<string, unknown> | undefined)?.code ?? '');
    if (!/^\d{4}$/.test(code)) return reply.code(400).send({ error: 'bad_request', message: 'Which room?' });
    const room = roomByCode(req, reply, code);
    if (!room) return reply;
    const me = room.singerFor(guestToken(req));
    if (!me) return reply.code(401).send({ error: 'join_first', message: 'Join the room first.' });
    return reply.send({ me, room: guestView(room.view()) });
  });

  app.get('/sing/songs', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const q = (req.query ?? {}) as Record<string, unknown>;
    const code = String(q.code ?? '');
    if (!/^\d{4}$/.test(code)) return reply.code(400).send({ error: 'bad_request', message: 'Which room?' });
    const room = roomByCode(req, reply, code);
    if (!room) return reply;
    if (!room.singerFor(guestToken(req))) return reply.code(401).send({ error: 'join_first', message: 'Join the room first.' });
    const { songs, youtube } = await songsAnswer(q.q, GUEST_SONGS);
    return reply.send({ songs, youtube });
  });

  app.get('/sing/youtube', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const q = (req.query ?? {}) as Record<string, unknown>;
    const code = String(q.code ?? '');
    if (!/^\d{4}$/.test(code)) return reply.code(400).send({ error: 'bad_request', message: 'Which room?' });
    const room = roomByCode(req, reply, code);
    if (!room) return reply;
    const me = room.singerFor(guestToken(req));
    if (!me) return reply.code(401).send({ error: 'join_first', message: 'Join the room first.' });
    const t = now();
    for (const [id, times] of searches) if (times.every((at) => at <= t - SEARCH_WINDOW_MS)) searches.delete(id);
    const recent = (searches.get(me.id) ?? []).filter((at) => at > t - SEARCH_WINDOW_MS);
    if (recent.length >= MAX_GUEST_SEARCHES) return reply.code(429).send({ error: 'slow_down', message: "That's a lot of YouTube searches. Try again in a while, or type the song's name." });
    searches.set(me.id, [...recent, t]);
    return sendVideos(reply, q.q, q.kind === 'official' ? 'official' : 'karaoke');
  });

  app.post('/sing/queue', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const body = addSchema.safeParse(req.body);
    if (!body.success) return reply.code(400).send({ error: 'bad_request', message: 'Type a song title (and the artist if you know it).' });
    const room = roomByCode(req, reply, body.data.code);
    if (!room) return reply;
    const me = room.singerFor(guestToken(req));
    if (!me) return reply.code(401).send({ error: 'join_first', message: 'Join the room first.' });
    const { code: _code, ...asked } = body.data;
    let song: Awaited<ReturnType<typeof resolveSong>>;
    try {
      song = await resolveSong(asked);
    } catch (err) {
      return youtubeFailed(reply, err);
    }
    // Not a 404: the guest page takes that to mean the room is gone.
    if (!song) return reply.code(409).send({ error: 'song_gone', message: asked.source === 'youtube' ? NO_VIDEO : "That song isn't on the list any more." });
    try {
      room.add(me.id, song);
      await splitSoon(song);
    } catch (err) {
      return failed(reply, err, true);
    }
    return reply.send({ me, room: guestView(room.view()) });
  });

  app.delete('/sing/queue/:id', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const code = String((req.query as Record<string, unknown> | undefined)?.code ?? '');
    if (!/^\d{4}$/.test(code)) return reply.code(400).send({ error: 'bad_request', message: 'Which room?' });
    const room = roomByCode(req, reply, code);
    if (!room) return reply;
    const me = room.singerFor(guestToken(req));
    if (!me) return reply.code(401).send({ error: 'join_first', message: 'Join the room first.' });
    try {
      room.removeOwn(me.id, (req.params as { id: string }).id);
    } catch (err) {
      return failed(reply, err, true);
    }
    return reply.send({ me, room: guestView(room.view()) });
  });

  return rooms;
}

const NO_VIDEO = "That video is gone, or its owner doesn't let it play here. Pick another one.";

/** What phones see: the same queue, without the library and video ids the TV plays from. */
function guestView(view: RoomView) {
  const strip = (e: QueueEntry | null) =>
    e && { id: e.id, singerId: e.singerId, singerName: e.singerName, singerColor: e.singerColor, title: e.song.title, artist: e.song.artist, source: e.song.source };
  return { code: view.code, current: strip(view.current), queue: view.queue.map(strip), singers: view.singers };
}
