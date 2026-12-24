import type { FastifyInstance, FastifyReply, FastifyRequest } from 'fastify';
import { z } from 'zod';
import { guestPage } from './page.js';
import { KaraokeRooms, RoomError, songSchema, type KaraokeRoom, type QueueEntry, type RoomView } from './room.js';

/**
 * Karaoke (docs/bridge-api.md, Karaoke): the TV's room and queue, and the page guests open on their phones.
 * The TV uses its device token. Guests use the room's code once, then the guest token /sing/join gives them.
 */

const joinSchema = z.object({ code: z.string().regex(/^\d{4}$/), name: z.string().max(60).default('') });
const addSchema = songSchema.extend({ code: z.string().regex(/^\d{4}$/) });

/** Wrong room codes allowed from one address in a window, so the 9,000 codes can't simply be tried in turn. */
const MAX_MISSES = 15;
const MISS_WINDOW_MS = 10 * 60_000;

export function registerKaraokeRoutes(
  app: FastifyInstance,
  opts: {
    authenticate: (req: FastifyRequest) => string | null;
    /** Where phones open the guest page: KARAOKE_GUEST_URL, else PUBLIC_URL. None: the TV says to set one. */
    guestBaseUrl?: string;
    now?: () => number;
    rooms?: KaraokeRooms;
  },
): KaraokeRooms {
  const now = opts.now ?? Date.now;
  const rooms = opts.rooms ?? new KaraokeRooms(now);
  const misses = new Map<string, number[]>();

  const tvView = (room: KaraokeRoom) => ({
    ...room.view(),
    joinUrl: opts.guestBaseUrl ? `${opts.guestBaseUrl}/sing?room=${room.code}` : null,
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

  const failed = (reply: FastifyReply, err: unknown) => {
    if (err instanceof RoomError) {
      const status = err.code === 'not_found' ? 404 : err.code === 'not_yours' ? 403 : 409;
      return reply.code(status).send({ error: err.code, message: err.message });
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

  app.post('/sing/queue', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const body = addSchema.safeParse(req.body);
    if (!body.success) return reply.code(400).send({ error: 'bad_request', message: 'Type a song title (and the artist if you know it).' });
    const room = roomByCode(req, reply, body.data.code);
    if (!room) return reply;
    const me = room.singerFor(guestToken(req));
    if (!me) return reply.code(401).send({ error: 'join_first', message: 'Join the room first.' });
    const { code: _code, ...song } = body.data;
    try {
      room.add(me.id, song);
    } catch (err) {
      return failed(reply, err);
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
      return failed(reply, err);
    }
    return reply.send({ me, room: guestView(room.view()) });
  });

  return rooms;
}

/** What phones see: the same queue, without the library and video ids the TV plays from. */
function guestView(view: RoomView) {
  const strip = (e: QueueEntry | null) =>
    e && { id: e.id, singerId: e.singerId, singerName: e.singerName, singerColor: e.singerColor, title: e.song.title, artist: e.song.artist, source: e.song.source };
  return { code: view.code, current: strip(view.current), queue: view.queue.map(strip), singers: view.singers };
}
