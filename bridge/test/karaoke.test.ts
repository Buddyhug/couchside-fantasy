import Fastify from 'fastify';
import { describe, expect, it } from 'vitest';
import { KaraokeRoom, KaraokeRooms, MAX_WAITING_PER_SINGER, ROOM_IDLE_MS } from '../src/karaoke/room.js';
import { registerKaraokeRoutes } from '../src/karaoke/routes.js';

const song = (title: string) => ({ title, artist: '', source: 'request' as const });

describe('karaoke turns', () => {
  it('takes turns: someone with three songs waits while others get their first', () => {
    const room = new KaraokeRoom('1234', () => 0);
    let t = 0;
    const r = new KaraokeRoom('1234', () => t++);
    const a = r.join('Ana').singer;
    const b = r.join('Ben').singer;
    const c = r.join('Cam').singer;
    r.add(a.id, song('A1'));
    r.add(a.id, song('A2'));
    r.add(a.id, song('A3'));
    r.add(b.id, song('B1'));
    r.add(c.id, song('C1'));
    r.add(b.id, song('B2'));
    expect(r.view().queue.map((e) => e.song.title)).toEqual(['A1', 'B1', 'C1', 'A2', 'B2', 'A3']);
    expect(room.view().queue).toEqual([]);
  });

  it('puts whoever just sang behind everyone else', () => {
    let t = 0;
    const r = new KaraokeRoom('1234', () => t++);
    const a = r.join('Ana').singer;
    const b = r.join('Ben').singer;
    r.add(a.id, song('A1'));
    expect(r.next()?.song.title).toBe('A1');
    r.add(a.id, song('A2'));
    r.add(b.id, song('B1'));
    expect(r.view().queue.map((e) => e.song.title)).toEqual(['B1', 'A2']);
    expect(r.next()?.song.title).toBe('B1');
    expect(r.next()?.song.title).toBe('A2');
    expect(r.next()).toBeNull();
  });

  it('lets the TV move a song to the front', () => {
    let t = 0;
    const r = new KaraokeRoom('1234', () => t++);
    const a = r.join('Ana').singer;
    const b = r.join('Ben').singer;
    r.add(a.id, song('A1'));
    const late = r.add(b.id, song('B1'));
    r.playNext(late.id);
    expect(r.view().queue[0]?.song.title).toBe('B1');
    expect(r.next()?.song.title).toBe('B1');
  });

  it('caps songs waiting per singer', () => {
    const r = new KaraokeRoom('1234', () => 0);
    const a = r.join('Ana').singer;
    for (let i = 0; i < MAX_WAITING_PER_SINGER; i++) r.add(a.id, song(`A${i}`));
    expect(() => r.add(a.id, song('one more'))).toThrow(/already have/);
  });

  it('closes rooms nobody used for half a day', () => {
    let t = 0;
    const rooms = new KaraokeRooms(() => t);
    const code = rooms.forDevice('tv').code;
    expect(rooms.byCode(code)).not.toBeNull();
    t = ROOM_IDLE_MS + 1;
    expect(rooms.byCode(code)).toBeNull();
  });
});

describe('karaoke routes', () => {
  const app = () => {
    const fastify = Fastify();
    const rooms = registerKaraokeRoutes(fastify, {
      authenticate: (req) => (req.headers.authorization === 'Bearer tv' ? 'tv-1' : null),
      guestBaseUrl: 'http://192.168.1.234:8787',
    });
    return { fastify, rooms };
  };

  it('keeps a guest in the room when their song is no longer waiting', async () => {
    const { fastify, rooms } = app();
    const tv = { authorization: 'Bearer tv' };
    const code = rooms.forDevice('tv-1').code;
    const g = (await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code, name: 'Ana' } })).json();
    const headers = { 'x-guest-token': g.token };
    const added = (await fastify.inject({ method: 'POST', url: '/sing/queue', headers, payload: { code, title: 'First' } })).json();
    const id = added.room.queue[0].id;
    // It starts just as the guest presses Remove.
    await fastify.inject({ method: 'POST', url: '/karaoke/room/next', headers: tv });
    const gone = await fastify.inject({ method: 'DELETE', url: `/sing/queue/${id}?code=${code}`, headers });
    // Not 404: the guest page takes that for a closed room, and would sign the phone out.
    expect(gone.statusCode).toBe(409);
    expect(gone.json()).toMatchObject({ error: 'song_gone' });
    expect((await fastify.inject({ method: 'GET', url: `/sing/room?code=${code}`, headers })).statusCode).toBe(200);
    // The TV's own routes still say 404 for a song that isn't there.
    expect((await fastify.inject({ method: 'DELETE', url: `/karaoke/room/queue/${id}`, headers: tv })).statusCode).toBe(404);
  });

  it("sends Remove from the phone the way the bridge takes it: no JSON content type without a body", async () => {
    const { fastify, rooms } = app();
    const code = rooms.forDevice('tv-1').code;
    const g = (await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code, name: 'Ana' } })).json();
    const headers = { 'x-guest-token': g.token };
    const added = (await fastify.inject({ method: 'POST', url: '/sing/queue', headers, payload: { code, title: 'First' } })).json();
    const url = `/sing/queue/${added.room.queue[0].id}?code=${code}`;
    // What the page used to send: the bridge refuses a JSON request with nothing in it, so Remove never worked on a phone.
    const refused = await fastify.inject({ method: 'DELETE', url, headers: { ...headers, 'content-type': 'application/json' } });
    expect(refused.statusCode).toBe(400);
    // The page's own requests name JSON only when they carry some.
    const page = (await fastify.inject({ method: 'GET', url: '/sing' })).body;
    expect(page).toContain("if(body)h['Content-Type']='application/json'");
    expect(page).not.toContain("h={'Content-Type'");
    expect((await fastify.inject({ method: 'DELETE', url, headers })).statusCode).toBe(200);
  });

  it('opens the TV room, lets a guest join and queue, and the TV starts the next singer', async () => {
    const { fastify } = app();
    const tv = { authorization: 'Bearer tv' };
    const opened = (await fastify.inject({ method: 'GET', url: '/karaoke/room', headers: tv })).json();
    expect(opened.code).toMatch(/^\d{4}$/);
    expect(opened.joinUrl).toBe(`http://192.168.1.234:8787/sing?room=${opened.code}`);

    const joined = (await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code: opened.code, name: '  Ana  ' } })).json();
    expect(joined.singer.name).toBe('Ana');
    const guest = { 'x-guest-token': joined.token };

    const added = await fastify.inject({ method: 'POST', url: '/sing/queue', headers: guest, payload: { code: opened.code, title: 'Neon Harbor', artist: 'The Midnight Fleet' } });
    expect(added.statusCode).toBe(200);
    expect(added.json().room.queue[0]).toMatchObject({ title: 'Neon Harbor', singerName: 'Ana' });

    const next = (await fastify.inject({ method: 'POST', url: '/karaoke/room/next', headers: tv })).json();
    expect(next.current.song.title).toBe('Neon Harbor');
    expect(next.queue).toEqual([]);
  });

  it('refuses the TV routes without a paired device, and guests without joining', async () => {
    const { fastify, rooms } = app();
    expect((await fastify.inject({ method: 'GET', url: '/karaoke/room' })).statusCode).toBe(401);
    const code = rooms.forDevice('tv-1').code;
    expect((await fastify.inject({ method: 'GET', url: `/sing/room?code=${code}` })).statusCode).toBe(401);
    expect((await fastify.inject({ method: 'POST', url: '/sing/queue', payload: { code, title: 'x' } })).statusCode).toBe(401);
  });

  it('only lets a guest remove their own songs', async () => {
    const { fastify, rooms } = app();
    const code = rooms.forDevice('tv-1').code;
    const a = (await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code, name: 'Ana' } })).json();
    const b = (await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code, name: 'Ben' } })).json();
    const added = (await fastify.inject({ method: 'POST', url: '/sing/queue', headers: { 'x-guest-token': a.token }, payload: { code, title: 'Mine' } })).json();
    const id = added.room.queue[0].id;
    expect((await fastify.inject({ method: 'DELETE', url: `/sing/queue/${id}?code=${code}`, headers: { 'x-guest-token': b.token } })).statusCode).toBe(403);
    expect((await fastify.inject({ method: 'DELETE', url: `/sing/queue/${id}?code=${code}`, headers: { 'x-guest-token': a.token } })).statusCode).toBe(200);
  });

  it('slows down an address that keeps trying wrong room codes', async () => {
    const { fastify, rooms } = app();
    const real = rooms.forDevice('tv-1').code;
    const wrong = real === '1000' ? '1001' : '1000';
    let last = 0;
    for (let i = 0; i < 16; i++) last = (await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code: wrong, name: 'x' } })).statusCode;
    expect(last).toBe(429);
    expect((await fastify.inject({ method: 'POST', url: '/sing/join', payload: { code: real, name: 'x' } })).statusCode).toBe(429);
  });

  it('serves the guest page with a strict content policy', async () => {
    const { fastify } = app();
    const res = await fastify.inject({ method: 'GET', url: '/sing' });
    expect(res.statusCode).toBe(200);
    expect(res.headers['content-security-policy']).toContain("default-src 'none'");
    expect(res.body).toContain('Join the party');
    expect(res.body).not.toContain('innerHTML');
  });
});
