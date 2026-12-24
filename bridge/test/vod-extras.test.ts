import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { Devices } from '../src/devices.js';
import { norm, pickTrailer, TmdbExtras } from '../src/vod/extras.js';
import { MdbListScores, readScores } from '../src/vod/scores.js';
import { memoryDb, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

const SEARCH = { results: [{ id: 1, title: 'Heat Wave', release_date: '2001-01-01' }, { id: 603, title: 'Heat', release_date: '1995-12-15' }] };
const DETAIL = {
  id: 603,
  title: 'Heat',
  release_date: '1995-12-15',
  vote_average: 7.9123,
  vote_count: 9000,
  tagline: 'A Los Angeles crime saga',
  videos: {
    results: [
      { key: 'old', name: 'Old trailer', site: 'YouTube', type: 'Trailer', official: false, published_at: '2010-01-01T00:00:00Z' },
      { key: 'vimeo', name: 'Vimeo', site: 'Vimeo', type: 'Trailer', official: true, published_at: '2020-01-01T00:00:00Z' },
      { key: 'good', name: 'Official Trailer', site: 'YouTube', type: 'Trailer', official: true, published_at: '2015-01-01T00:00:00Z' },
      { key: 'tease', name: 'Teaser', site: 'YouTube', type: 'Teaser', official: true, published_at: '2021-01-01T00:00:00Z' },
    ],
  },
  release_dates: { results: [{ iso_3166_1: 'GB', release_dates: [{ certification: '18' }] }, { iso_3166_1: 'US', release_dates: [{ certification: '' }, { certification: 'R' }] }] },
};

function fake(calls: string[], fail = false) {
  return (async (url: string, init?: RequestInit) => {
    calls.push(url);
    expect((init?.headers as Record<string, string>).Authorization).toBe('Bearer SECRET-TOKEN-0123456789');
    if (fail) return new Response('no', { status: 500 });
    return Response.json(url.includes('/search/') ? SEARCH : DETAIL);
  }) as unknown as typeof fetch;
}

describe('TMDB Spanish titles', () => {
  it('lists Colombian shows first, then Spanish-language ones once each, and keeps them 12 hours', async () => {
    const calls: string[] = [];
    let now = 0;
    const fetchFn = (async (url: string) => {
      calls.push(url);
      const co = url.includes('with_origin_country=CO');
      return Response.json({
        results: co
          ? [{ name: 'Pablo', original_name: 'Pablo Escobar, el patrón del mal', first_air_date: '2012-05-28' }]
          : [
              { name: 'Pablo', original_name: 'Pablo Escobar, el patrón del mal', first_air_date: '2012-05-28' },
              { title: 'Roma', original_title: 'Roma', release_date: '2018-11-21' },
            ],
      });
    }) as unknown as typeof fetch;
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fetchFn, now: () => now });
    const titles = await tmdb.spanishTitles('tv');
    expect(titles.map((t) => t.original)).toEqual(['Pablo Escobar, el patrón del mal', 'Roma']);
    expect(titles[0]?.colombian).toBe(true);
    expect(calls.some((c) => c.includes('with_original_language=es'))).toBe(true);
    const n = calls.length;
    now += 11 * 3_600_000;
    await tmdb.spanishTitles('tv');
    expect(calls).toHaveLength(n);
    now += 2 * 3_600_000;
    await tmdb.spanishTitles('tv');
    expect(calls.length).toBeGreaterThan(n);
  });
});

describe('TMDB Spanish reality shows', () => {
  it('lists Colombian ones first, each once, with no votes needed, and keeps them', async () => {
    const calls: string[] = [];
    const fetchFn = (async (url: string) => {
      calls.push(url);
      if (!url.includes('page=1')) return Response.json({ results: [] });
      const desafio = { name: 'The Challenge', original_name: 'Desafío', first_air_date: '2004-01-01' };
      return Response.json({ results: url.includes('with_origin_country=CO') ? [desafio] : [{ name: 'The House of the Famous', original_name: 'La casa de los famosos' }, desafio] });
    }) as unknown as typeof fetch;
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fetchFn });
    expect(await tmdb.spanishReality()).toEqual([
      { title: 'The Challenge', original: 'Desafío', year: '2004', colombian: true },
      { title: 'The House of the Famous', original: 'La casa de los famosos' },
    ]);
    expect(calls.every((c) => c.includes('with_genres=10764') && !c.includes('vote_count'))).toBe(true);
    const n = calls.length;
    await tmdb.spanishReality();
    expect(calls).toHaveLength(n);
  });
});

describe('TMDB extras', () => {
  it('prefers an official YouTube trailer over a teaser, and any trailer over none', () => {
    expect(pickTrailer(DETAIL.videos.results)).toEqual({ youtubeKey: 'good', name: 'Official Trailer' });
    expect(pickTrailer(DETAIL.videos.results.filter((v) => v.type === 'Teaser'))?.youtubeKey).toBe('tease');
    expect(pickTrailer([])).toBeUndefined();
  });

  it('matches the exact title, reads the score, rating and trailer, and caches the answer', async () => {
    const calls: string[] = [];
    let now = 0;
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fake(calls), now: () => now });
    const [a] = await Promise.all([tmdb.read('movie', 'Heat', '1995'), tmdb.read('movie', 'heat', '1995')]);
    expect(a).toEqual({ found: true, kind: 'movie', tmdbId: 603, title: 'Heat', year: '1995', rating: 7.9, votes: 9000, certification: 'R', tagline: 'A Los Angeles crime saga', trailer: { youtubeKey: 'good', name: 'Official Trailer' } });
    expect(calls).toHaveLength(2);
    expect(calls[1]).toContain('/movie/603');
    now += 23 * 3_600_000;
    await tmdb.read('movie', 'Heat', '1995');
    expect(calls).toHaveLength(2);
    now += 2 * 3_600_000;
    await tmdb.read('movie', 'Heat', '1995');
    expect(calls).toHaveLength(4);
  });

  it('says not found when no result has the title, and does not retry a failure for two minutes', async () => {
    const calls: string[] = [];
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fake(calls) });
    expect(await tmdb.read('movie', 'Something Else Entirely')).toEqual({ found: false });
    const calls2: string[] = [];
    let now = 0;
    const down = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fake(calls2, true), now: () => now });
    await expect(down.read('tv', 'Heat')).rejects.toThrow('500');
    await expect(down.read('tv', 'Heat')).rejects.toThrow();
    expect(calls2).toHaveLength(1);
    now += 3 * 60_000;
    await expect(down.read('tv', 'Heat')).rejects.toThrow();
    expect(calls2).toHaveLength(2);
  });
});

describe('TMDB extras, as providers and TMDB really write things', () => {
  const answering = (search: unknown, detail: unknown) =>
    (async (url: string) => Response.json(url.includes('/search/') ? search : detail)) as unknown as typeof fetch;

  it('matches a title whose accents the provider left out, and the other way round', async () => {
    const search = { results: [{ id: 7, name: 'Pasión de Gavilanes', first_air_date: '2003-10-21' }] };
    const detail = { id: 7, name: 'Pasión de Gavilanes', first_air_date: '2003-10-21', vote_average: 7.8, vote_count: 900 };
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: answering(search, detail) });
    expect(await tmdb.read('tv', 'Pasion de Gavilanes')).toMatchObject({ found: true, tmdbId: 7, title: 'Pasión de Gavilanes' });
    expect(norm('Pasión de Gavilanes')).toBe('pasion de gavilanes');
    expect(norm('Desafío: The Box')).toBe('desafio the box');
  });

  it("isn't thrown by the nulls TMDB sends for what it doesn't know", async () => {
    const search = { results: [{ id: 1, name: 'Unaired', first_air_date: null }, { id: 9, name: 'La Reina del Flow', first_air_date: '2018-06-12' }] };
    const detail = { id: 9, name: 'La Reina del Flow', first_air_date: null, tagline: null, vote_average: 8.1, vote_count: 40, content_ratings: null };
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: answering(search, detail) });
    expect(await tmdb.read('tv', 'La Reina del Flow')).toEqual({ found: true, kind: 'tv', tmdbId: 9, title: 'La Reina del Flow', rating: 8.1, votes: 40 });
    const spanish = new TmdbExtras({
      token: 'SECRET-TOKEN-0123456789',
      fetch: (async () => Response.json({ results: [{ title: 'Uno', original_title: null, release_date: null }, { title: 'Dos', original_title: 'Dos', release_date: '2020-01-01' }] })) as unknown as typeof fetch,
    });
    expect((await spanish.spanishTitles('movie')).map((t) => t.title)).toEqual(['Uno', 'Dos']);
  });
});

describe('GET /vod/extras', () => {
  it('needs a paired device, answers from TMDB, and is 404 without a token', async () => {
    const clock = testClock();
    const calls: string[] = [];
    const db = memoryDb();
    const { deviceToken } = new Devices(db, clock.now).add();
    const auth = { authorization: `Bearer ${deviceToken}` };
    const none = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now });
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, tmdb: new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fake(calls) }) });
    try {
      expect((await app.inject({ method: 'GET', url: '/vod/extras?kind=movie&title=Heat' })).statusCode).toBe(401);
      expect((await none.inject({ method: 'GET', url: '/vod/extras?kind=movie&title=Heat', headers: auth })).statusCode).toBe(404);
      expect((await app.inject({ method: 'GET', url: '/vod/extras?kind=song&title=Heat', headers: auth })).statusCode).toBe(400);
      const ok = await app.inject({ method: 'GET', url: '/vod/extras?kind=movie&title=Heat&year=1995', headers: auth });
      expect(ok.statusCode).toBe(200);
      expect(ok.json()).toMatchObject({ found: true, rating: 7.9, trailer: { youtubeKey: 'good' } });
      expect(JSON.stringify(ok.json())).not.toContain('SECRET');
    } finally {
      await app.close();
      await none.close();
    }
  });
});

/** The shape in MDBList's API documentation (github.com/linaspurinis/api.mdblist.com), with its audience score added. */
const MDBLIST = {
  title: 'Heat',
  ratings: [
    { source: 'imdb', value: 8.3, score: 83, votes: 673852, url: 99 },
    { source: 'metacritic', value: 76, score: 76, votes: 21, url: '/heat' },
    { source: 'metacriticuser', value: null, score: null, votes: null, url: null },
    { source: 'tomatoes', value: 84, score: 84, votes: 102, url: '/m/heat' },
    { source: 'popcorn', value: 94, score: 94, votes: 250000, url: '/m/heat' },
    { source: 'tmdb', value: 79, score: 79, votes: 9000, url: null },
  ],
};
const SCORES = [
  { source: 'rottenTomatoes', value: 84, votes: 102 },
  { source: 'rottenTomatoesAudience', value: 94, votes: 250000 },
  { source: 'imdb', value: 8.3, votes: 673852 },
  { source: 'metacritic', value: 76, votes: 21 },
];

describe("MDBList's scores", () => {
  it('puts Rotten Tomatoes first and leaves out what is missing', () => {
    expect(readScores(MDBLIST)).toEqual(SCORES);
    expect(readScores({ ratings: [{ source: 'tomatoes', value: null, votes: null }, { source: 'imdb', value: 7, votes: null }, null, 'x'] })).toEqual([{ source: 'imdb', value: 7 }]);
    expect(readScores({ ratings: [{ source: 'tomatoes', value: 0, votes: 12 }, { source: 'popcorn', value: 0, votes: 0 }] })).toEqual([{ source: 'rottenTomatoes', value: 0, votes: 12 }]);
    expect(readScores({ title: 'nothing' })).toEqual([]);
  });

  it('asks for a show by TMDB id once a day, and an unknown title has none', async () => {
    const calls: string[] = [];
    let now = 0;
    const scores = new MdbListScores({
      key: 'SECRET-KEY',
      now: () => now,
      fetch: (async (url: string) => {
        calls.push(url);
        return url.includes('/show/9?') ? new Response('', { status: 404 }) : Response.json(MDBLIST);
      }) as unknown as typeof fetch,
    });
    const [a] = await Promise.all([scores.read('tv', 1396), scores.read('tv', 1396)]);
    expect(a).toEqual(SCORES);
    expect(calls).toEqual(['https://api.mdblist.com/tmdb/show/1396?apikey=SECRET-KEY']);
    expect(await scores.read('tv', 9)).toEqual([]);
    now += 25 * 3_600_000;
    await scores.read('tv', 1396);
    expect(calls).toHaveLength(3);
  });

  it('asks nothing more once the day is used up, until MDBList says', async () => {
    let now = 0;
    let asked = 0;
    const scores = new MdbListScores({
      key: 'SECRET-KEY',
      now: () => now,
      fetch: (async () => (asked++ ? Response.json(MDBLIST) : new Response('', { status: 429, headers: { 'retry-after': '3600' } }))) as unknown as typeof fetch,
    });
    await expect(scores.read('movie', 1)).rejects.toThrow('429');
    await expect(scores.read('movie', 2)).rejects.toThrow('used up');
    expect(asked).toBe(1);
    now += 3_601_000;
    expect(await scores.read('movie', 2)).toEqual(SCORES);
  });

  it('never repeats the key when MDBList is out of reach', async () => {
    const scores = new MdbListScores({
      key: 'SECRET-KEY',
      fetch: (async (url: string) => {
        throw new TypeError(`fetch failed: ${url}`);
      }) as unknown as typeof fetch,
    });
    const err = await scores.read('movie', 1).catch((e: unknown) => String(e));
    expect(err).toContain('TypeError');
    expect(err).not.toContain('SECRET');
  });

  it('joins the page extras, which still come when MDBList fails', async () => {
    const clock = testClock();
    const db = memoryDb();
    const { deviceToken } = new Devices(db, clock.now).add();
    let down = false;
    const tmdb = new TmdbExtras({ token: 'SECRET-TOKEN-0123456789', fetch: fake([]) });
    const bridge = () =>
      buildApp({ config: PAIRING_CONFIG, db, now: clock.now, tmdb, scores: new MdbListScores({ key: 'SECRET-KEY', fetch: (async () => (down ? new Response('', { status: 401 }) : Response.json(MDBLIST))) as unknown as typeof fetch }) });
    const get = async () => {
      const app = await bridge();
      const res = await app.inject({ method: 'GET', url: '/vod/extras?kind=movie&title=Heat&year=1995', headers: { authorization: `Bearer ${deviceToken}` } });
      await app.close();
      return res;
    };
    expect((await get()).json()).toMatchObject({ rating: 7.9, scores: SCORES });
    down = true;
    const res = await get();
    expect(res.statusCode).toBe(200);
    expect(res.json()).toMatchObject({ rating: 7.9, trailer: { youtubeKey: 'good' } });
    expect(res.json()).not.toHaveProperty('scores');
  });
});
