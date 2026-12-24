import Fastify from 'fastify';
import { describe, expect, it } from 'vitest';
import { registerKaraokeRoutes } from '../src/karaoke/routes.js';
import { isoDurationMs, YouTubeKaraoke } from '../src/karaoke/youtube.js';

const video = (id: string, title: string, extra: object = {}) => ({
  id,
  snippet: { title, channelTitle: 'Sing House' },
  contentDetails: { duration: 'PT4M13S' },
  status: { embeddable: true },
  ...extra,
});

const ID = 'abcdefghi_1';
const OTHER = 'abcdefghi-2';
const LIVE = 'abcdefghiL3';

/** YouTube's two answers, in the shape its API reference gives. */
function fakeYouTube() {
  const asked: URL[] = [];
  const keys: (string | undefined)[] = [];
  const all = [video(ID, 'Neon Harbor (Karaoke) & more'), video(OTHER, 'No embedding', { status: { embeddable: false } }), video(LIVE, 'Live', { contentDetails: { duration: 'P0D' } })];
  const fetchFn = (async (url: URL, init: RequestInit) => {
    asked.push(url);
    keys.push((init.headers as Record<string, string>)['X-Goog-Api-Key']);
    if (url.pathname.endsWith('/search')) return Response.json({ items: all.map((v) => ({ id: { kind: 'youtube#video', videoId: v.id } })) });
    const ids = url.searchParams.get('id')!.split(',');
    return Response.json({ items: all.filter((v) => ids.includes(v.id)) });
  }) as unknown as typeof fetch;
  return { asked, keys, fetchFn };
}

const refusing = (status: number, reason: string) =>
  (async () => Response.json({ error: { code: status, errors: [{ reason }] } }, { status })) as unknown as typeof fetch;

describe('YouTube karaoke search', () => {
  it('reads lengths', () => {
    expect(isoDurationMs('PT4M13S')).toBe(253_000);
    expect(isoDurationMs('PT1H0M5S')).toBe(3_605_000);
    expect(isoDurationMs('P0D')).toBe(0);
    expect(isoDurationMs('soon')).toBe(0);
  });

  it('asks for karaoke videos that may play here, and keeps the answer a day', async () => {
    const { asked, keys, fetchFn } = fakeYouTube();
    let t = 0;
    const yt = new YouTubeKaraoke('secret-key', fetchFn, () => t);
    expect(await yt.search(' Neon  Harbor ')).toEqual([{ id: ID, title: 'Neon Harbor (Karaoke) & more', channel: 'Sing House', durationMs: 253_000 }]);
    expect(asked[0]!.searchParams.get('q')).toBe('neon harbor karaoke');
    expect(asked[0]!.searchParams.get('videoEmbeddable')).toBe('true');
    expect(keys).toEqual(['secret-key', 'secret-key']);
    expect(asked.some((u) => u.href.includes('secret-key'))).toBe(false);
    await yt.search('neon harbor KARAOKE');
    expect(asked).toHaveLength(2);
    t = 25 * 60 * 60_000;
    await yt.search('neon harbor');
    expect(asked).toHaveLength(4);
  });

  it('asks once for the same search made twice at once', async () => {
    const { asked, fetchFn } = fakeYouTube();
    const yt = new YouTubeKaraoke('k', fetchFn);
    await Promise.all([yt.search('neon'), yt.search('neon')]);
    expect(asked).toHaveLength(2);
  });

  it('says what went wrong', async () => {
    await expect(new YouTubeKaraoke(undefined).search('x')).rejects.toMatchObject({ code: 'youtube_off' });
    await expect(new YouTubeKaraoke('k', refusing(403, 'quotaExceeded')).search('x')).rejects.toMatchObject({ code: 'youtube_limit' });
    await expect(new YouTubeKaraoke('k', refusing(400, 'badRequest')).search('x')).rejects.toMatchObject({ code: 'youtube_key' });
    await expect(new YouTubeKaraoke('k', refusing(503, 'backendError')).search('x')).rejects.toMatchObject({ code: 'youtube_unavailable' });
  });
});

describe('YouTube karaoke routes', () => {
  function server(fetchFn: typeof fetch, key: string | undefined = 'k') {
    const app = Fastify();
    registerKaraokeRoutes(app, { authenticate: (req) => (req.headers.authorization === 'Bearer tv' ? 'tv-1' : null), youtube: new YouTubeKaraoke(key, fetchFn) });
    return app;
  }
  const tv = { authorization: 'Bearer tv' };

  it('lets the TV search and queue a video under its own title', async () => {
    const app = server(fakeYouTube().fetchFn);
    expect((await app.inject({ url: '/karaoke/youtube?q=neon' })).statusCode).toBe(401);
    expect((await app.inject({ url: '/karaoke/youtube?q=neon', headers: tv })).json().videos).toHaveLength(1);
    const queue = (ref: string) => app.inject({ method: 'POST', url: '/karaoke/room/queue', headers: tv, payload: { singerName: 'Vi', source: 'youtube', ref, title: 'made up' } });
    const room = (await queue(ID)).json();
    expect(room.queue[0].song).toEqual({ title: 'Neon Harbor (Karaoke) & more', artist: 'Sing House', source: 'youtube', ref: ID });
    expect((await queue(OTHER)).statusCode).toBe(404);
    expect((await queue('../evil')).statusCode).toBe(404);
  });

  it('says YouTube is off without a key', async () => {
    const app = Fastify();
    registerKaraokeRoutes(app, { authenticate: () => 'tv-1', youtube: new YouTubeKaraoke(undefined) });
    expect((await app.inject({ url: '/karaoke/songs' })).json().youtube).toBe(false);
    expect((await app.inject({ url: '/karaoke/youtube?q=neon' })).statusCode).toBe(409);
  });

  it('lets a guest search a few times an hour and add a video', async () => {
    const app = server(fakeYouTube().fetchFn);
    const { code } = (await app.inject({ url: '/karaoke/room', headers: tv })).json();
    const { token } = (await app.inject({ method: 'POST', url: '/sing/join', payload: { code, name: 'Ana' } })).json();
    const guest = { 'x-guest-token': token };
    const search = (headers: object = guest) => app.inject({ url: `/sing/youtube?code=${code}&q=neon`, headers: headers as Record<string, string> });
    expect((await search({})).statusCode).toBe(401);
    expect((await app.inject({ url: `/sing/songs?code=${code}&q=neon`, headers: guest })).json().youtube).toBe(true);
    for (let i = 0; i < 10; i++) expect((await search()).statusCode).toBe(200);
    expect((await search()).statusCode).toBe(429);
    const add = (ref: string) => app.inject({ method: 'POST', url: '/sing/queue', headers: guest, payload: { code, title: 'x', source: 'youtube', ref } });
    const mine = (await add(ID)).json();
    expect(mine.room.queue[0]).toMatchObject({ title: 'Neon Harbor (Karaoke) & more', source: 'youtube' });
    // A 404 would send the phone back to the join page.
    expect((await add(OTHER)).statusCode).toBe(409);
  });
});
