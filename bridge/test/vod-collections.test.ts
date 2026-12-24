import { mkdtemp, readFile, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { Devices } from '../src/devices.js';
import { MovieCollections } from '../src/vod/collections.js';
import { memoryDb, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

const TOKEN = 'SECRET-TOKEN-0123456789';
const film = (id: number, title: string, release_date: string | null, more = {}) => ({ id, title, original_title: title, release_date, poster_path: `/${id}.jpg`, ...more });

/** A made-up TMDB in the shape of its API: two pages of well-known movies, in three series. */
const DETAILS: Record<string, unknown> = {
  1: { belongs_to_collection: { id: 86311, name: 'The Avengers Collection' }, original_title: 'The Avengers', alternative_titles: { titles: [{ iso_3166_1: 'GB', title: 'Avengers Assemble' }, { iso_3166_1: 'FR', title: 'Les Avengers' }] }, translations: { translations: [{ iso_639_1: 'es', data: { title: 'Los Vengadores' } }, { iso_639_1: 'de', data: { title: 'Die Rächer' } }] } },
  2: { belongs_to_collection: null, original_title: 'Inception' },
  3: { belongs_to_collection: { id: 86311 }, original_title: 'Avengers: Endgame' },
  4: { belongs_to_collection: { id: 9 }, original_title: 'Lonely' },
};
const COLLECTIONS: Record<string, unknown> = {
  86311: { id: 86311, name: 'The Avengers Collection', overview: 'Heroes.', poster_path: '/a.jpg', backdrop_path: null, parts: [film(5, 'Avengers: Doomsday', ''), film(3, 'Avengers: Endgame', '2019-04-24'), film(1, 'The Avengers', '2012-04-25')] },
  9: { id: 9, name: 'Lonely Collection', overview: null, poster_path: null, backdrop_path: null, parts: [film(4, 'Lonely', '2001-01-01')] },
};

function tmdb(calls: string[], answer: (path: string, page: string | null) => unknown = () => undefined) {
  return (async (address: string, init?: RequestInit) => {
    expect((init?.headers as Record<string, string>).Authorization).toBe(`Bearer ${TOKEN}`);
    const url = new URL(address);
    const path = url.pathname.replace('/3', '');
    const page = url.searchParams.get('page');
    calls.push(path);
    const own = answer(path, page);
    if (own !== undefined) return own as Response;
    if (path === '/search/keyword') return Response.json({ results: url.searchParams.get('query')?.startsWith('marvel') ? [{ id: 77, name: 'marvel' }, { id: 180547, name: 'marvel cinematic universe (mcu)' }] : [] });
    if (path === '/discover/movie' && url.searchParams.has('with_keywords')) {
      expect(url.searchParams.get('with_keywords')).toBe('180547');
      return Response.json({ total_pages: 1, results: [film(1, 'The Avengers', '2012-04-25'), film(8, 'Iron Man', '2008-04-30')] });
    }
    if (path === '/discover/movie') return Response.json({ total_pages: 2, results: page === '1' ? [film(1, 'The Avengers', '2012-04-25'), film(2, 'Inception', '2010-07-15')] : [film(3, 'Avengers: Endgame', '2019-04-24'), null, film(4, 'Lonely', '2001-01-01')] });
    const [, kind, id] = path.split('/');
    return Response.json(kind === 'movie' ? DETAILS[id as string] : COLLECTIONS[id as string]);
  }) as unknown as typeof fetch;
}

describe('MovieCollections', () => {
  it('finds each series once, its movies in the order they came out, and says when there is more to come', async () => {
    const calls: string[] = [];
    let open = (): void => {};
    const gate = new Promise<void>((resolve) => (open = resolve));
    const second = (path: string, page: string | null) => (path === '/discover/movie' && page === '2' ? gate.then(() => tmdb([])(`https://x/3/discover/movie?page=2`, { headers: { Authorization: `Bearer ${TOKEN}` } })) : undefined);
    const series = new MovieCollections({ token: TOKEN, fetch: tmdb(calls, second) });
    const [first, same] = await Promise.all([series.read(), series.read()]);
    expect(first).toEqual(same);
    expect(first.building).toBe(true);
    expect(first.collections.map((c) => c.name)).toEqual(['Marvel Cinematic Universe', 'The Avengers']);
    open();
    await series.settled();
    const all = await series.read();
    expect(all.building).toBe(false);
    // Lonely has one movie, so it isn't a series.
    expect(all.collections.map((c) => c.name)).toEqual(['Marvel Cinematic Universe', 'The Avengers']);
    expect(all.collections[0]?.parts.map((p) => p.title)).toEqual(['Iron Man', 'The Avengers']);
    expect(all.collections[1]).toEqual({
      id: '86311',
      name: 'The Avengers',
      overview: 'Heroes.',
      poster: 'https://image.tmdb.org/t/p/w500/a.jpg',
      parts: [
        { title: 'The Avengers', names: ['Avengers Assemble', 'Los Vengadores'], date: '2012-04-25', poster: 'https://image.tmdb.org/t/p/w500/1.jpg' },
        { title: 'Avengers: Endgame', date: '2019-04-24', poster: 'https://image.tmdb.org/t/p/w500/3.jpg' },
        { title: 'Avengers: Doomsday', poster: 'https://image.tmdb.org/t/p/w500/5.jpg' },
      ],
    });
    expect(calls.filter((c) => c === '/collection/86311')).toHaveLength(1);
  });

  it('keeps the list a week, through a restart, and shows the old one while a new one is made', async () => {
    const dir = await mkdtemp(join(tmpdir(), 'collections-'));
    try {
      const file = join(dir, 'data', 'movie-collections.json');
      let now = 1_000;
      const first = new MovieCollections({ token: TOKEN, file, fetch: tmdb([]), now: () => now });
      await first.read();
      await first.settled();
      expect(await readFile(file, 'utf8')).not.toContain('SECRET');
      const calls: string[] = [];
      const again = new MovieCollections({ token: TOKEN, file, fetch: tmdb(calls), now: () => now });
      expect((await again.read()).collections).toHaveLength(2);
      expect(calls).toHaveLength(0);
      now += 8 * 24 * 3_600_000;
      expect(await again.read()).toMatchObject({ building: false });
      await again.settled();
      expect(calls.length).toBeGreaterThan(0);
    } finally {
      await rm(dir, { recursive: true });
    }
  });

  it('waits when TMDB says it is asked too often, and passes over one movie it cannot read', async () => {
    const waits: number[] = [];
    let busy = 2;
    const series = new MovieCollections({
      token: TOKEN,
      wait: async (ms) => void waits.push(ms),
      fetch: tmdb([], (path) => {
        if (path === '/movie/1' && busy-- > 0) return new Response('', { status: 429, headers: { 'retry-after': '4' } });
        return path === '/movie/2' ? new Response('', { status: 404 }) : undefined;
      }),
    });
    await series.read();
    await series.settled();
    expect(waits).toEqual([4000, 4000]);
    expect((await series.read()).collections).toHaveLength(2);
  });

  it('says so when TMDB is down, and leaves it alone for two minutes', async () => {
    const calls: string[] = [];
    let now = 0;
    const series = new MovieCollections({ token: TOKEN, fetch: tmdb(calls, () => new Response('', { status: 401 })), now: () => now });
    await expect(series.read()).rejects.toThrow("couldn't be read");
    const n = calls.length;
    await expect(series.read()).rejects.toThrow();
    expect(calls).toHaveLength(n);
    now += 3 * 60_000;
    await expect(series.read()).rejects.toThrow();
    expect(calls.length).toBeGreaterThan(n);
  });
});

describe('GET /vod/collections', () => {
  it('needs a paired device, and is 404 without a TMDB token', async () => {
    const clock = testClock();
    const db = memoryDb();
    const { deviceToken } = new Devices(db, clock.now).add();
    const headers = { authorization: `Bearer ${deviceToken}` };
    const none = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now });
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, collections: new MovieCollections({ token: TOKEN, fetch: tmdb([]) }) });
    const down = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, collections: new MovieCollections({ token: TOKEN, fetch: tmdb([], () => new Response('', { status: 401 })) }) });
    try {
      expect((await app.inject({ method: 'GET', url: '/vod/collections' })).statusCode).toBe(401);
      expect((await none.inject({ method: 'GET', url: '/vod/collections', headers })).statusCode).toBe(404);
      expect((await down.inject({ method: 'GET', url: '/vod/collections', headers })).statusCode).toBe(502);
      const ok = await app.inject({ method: 'GET', url: '/vod/collections', headers });
      expect(ok.statusCode).toBe(200);
      expect(ok.json().collections[1].name).toBe('The Avengers');
    } finally {
      await Promise.all([app.close(), none.close(), down.close()]);
    }
  });
});
