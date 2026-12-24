import { describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { Devices } from '../src/devices.js';
import { COLLECTIONS, type CollectionSpec } from '../src/vod/collection-list.js';
import { VodCollections } from '../src/vod/collections.js';
import { TmdbError } from '../src/vod/extras.js';
import { memoryDb, PAIRING_CONFIG, testClock } from './helpers/bridge.js';

const DECEMBER = Date.parse('2026-12-24T18:00:00Z');
const JULY = Date.parse('2027-07-04T18:00:00Z');

const SPECS: CollectionSpec[] = [
  { id: 'xmas', title: 'Christmas', tint: '#111111', months: [12], movie: { params: { with_genres: '1' } } },
  { id: 'spies', title: 'Spies', tint: '#222222', leaveOut: ['Ronin', 'Sky'], movie: { keywords: ['spy', 'no such keyword'], pages: 2 }, tv: { keywords: ['spy'] } },
  { id: 'office', title: 'Office', tint: '#333333', order: 'revenue', movie: { params: { 'primary_release_date.gte': '$year-ago' }, pages: 1 } },
  { id: 'nothing', title: 'Nothing', tint: '#444444', movie: { keywords: ['no such keyword'] } },
  { id: 'winners', title: 'Winners', tint: '#555555', films: [['Hamlet', 1948], ['Not On TMDB', 1950]] },
];

const movie = (id: number, title: string, votes: number, more: object = {}) => ({ id, title, original_title: title, release_date: '2010-05-01', vote_count: votes, vote_average: 7, popularity: 1, backdrop_path: `/b${id}.jpg`, ...more });

type Call = { path: string; params: Record<string, string> };
function tmdb(calls: Call[], fail: (call: Call) => number | undefined = () => undefined) {
  return {
    async get(path: string, params: Record<string, string>): Promise<unknown> {
      const call = { path, params };
      calls.push(call);
      const status = fail(call);
      if (status) throw new TmdbError(status);
      if (path === '/search/keyword') return { results: params.query === 'spy' ? [{ id: 9, name: 'spy thriller' }, { id: 470, name: 'Spy' }] : [{ id: 1, name: 'something else' }] };
      if (path === '/search/movie') {
        return { results: params.query === 'Hamlet' ? [movie(90, 'Hamlet', 900, { release_date: '1990-12-19' }), movie(48, 'Hamlet', 100, { release_date: '1948-05-06' })] : [] };
      }
      if (path === '/discover/tv') return { total_pages: 1, results: [{ id: 5, name: 'The Americans', original_name: 'The Americans', first_air_date: '2013-01-30', vote_count: 700, backdrop_path: null }] };
      if (params.sort_by === 'revenue.desc') return { total_pages: 9, results: [movie(7, 'Low Votes, Most Money', 60), movie(1, 'Skyfall', 15000)] };
      if (params.with_genres === '1') return { total_pages: 1, results: [movie(3, 'Elf', 4000)] };
      return params.page === '1'
        ? { total_pages: 5, results: [movie(1, 'Skyfall', 15000), { nonsense: true }, movie(2, 'La vida de los otros', 3000, { original_title: 'Das Leben der Anderen', release_date: null })] }
        : { total_pages: 5, results: [movie(1, 'Skyfall', 15000), movie(4, 'Ronin', 2000)] };
    },
  };
}

const book = (calls: Call[], opts: { now?: () => number; fail?: (call: Call) => number | undefined } = {}) =>
  new VodCollections({ tmdb: tmdb(calls, opts.fail), specs: SPECS, now: opts.now ?? (() => DECEMBER), wait: async () => undefined });

/** Each collection with its titles' names. */
const names = (answer: Awaited<ReturnType<VodCollections['read']>>) => Object.fromEntries(answer.collections.map((c) => [c.id, c.titles.map((i) => answer.titles[i]!.title)]));

describe('search collections', () => {
  it('has each title once, the best known first, and collections as places among them', async () => {
    const calls: Call[] = [];
    const collections = book(calls);
    const answer = await collections.read();
    expect(names(answer)).toEqual({
      xmas: ['Elf'],
      spies: ['Skyfall', 'The Americans', 'La vida de los otros'],
      office: ['Low Votes, Most Money', 'Skyfall'],
      winners: ['Hamlet', 'Not On TMDB'],
    });
    expect(answer.titles.map((t) => t.title)).toEqual(['Skyfall', 'Elf', 'La vida de los otros', 'The Americans', 'Hamlet', 'Low Votes, Most Money', 'Not On TMDB']);
    expect(answer.titles[0]).toEqual({ kind: 'movie', title: 'Skyfall', year: '2010', backdrop: '/b1.jpg' });
    expect(answer.titles[2]).toEqual({ kind: 'movie', title: 'La vida de los otros', original: 'Das Leben der Anderen', backdrop: '/b2.jpg' });
    expect(answer.titles[3]).toEqual({ kind: 'tv', title: 'The Americans', year: '2013' });
    // The 1948 Hamlet, not the one more people have seen.
    expect(answer.titles[4]).toMatchObject({ year: '1948', backdrop: '/b48.jpg' });

    const spies = calls.find((c) => c.path === '/discover/movie' && c.params.with_keywords !== undefined);
    expect(spies?.params).toMatchObject({ with_keywords: '470', sort_by: 'vote_count.desc', language: 'en-US', include_adult: 'false' });
    expect(calls.find((c) => c.params.sort_by === 'revenue.desc')?.params['primary_release_date.gte']).toBe('2025-12-24');
    expect(calls.filter((c) => c.path === '/discover/movie' && c.params.with_keywords !== undefined)).toHaveLength(2);
    expect(new Set(collections.report.unknownKeywords)).toEqual(new Set(['no such keyword']));
  });

  it('leaves a season out in other months, and names titles in Spanish when asked', async () => {
    const calls: Call[] = [];
    const answer = await book(calls, { now: () => JULY }).read('es');
    expect(Object.keys(names(answer))).toEqual(['spies', 'office', 'winners']);
    expect(calls.filter((c) => c.path !== '/search/keyword').every((c) => c.params.language === 'es-MX')).toBe(true);
  });

  it('is kept 12 hours, then still sent while it is read again', async () => {
    const calls: Call[] = [];
    let now = DECEMBER;
    const collections = book(calls, { now: () => now });
    const [first, same] = await Promise.all([collections.read(), collections.read()]);
    expect(same).toBe(first);
    const n = calls.length;
    now += 11 * 3_600_000;
    expect(await collections.read()).toBe(first);
    expect(calls).toHaveLength(n);
    now += 2 * 3_600_000;
    expect(await collections.read()).toBe(first);
    await new Promise((done) => setTimeout(done, 20));
    expect(calls.length).toBeGreaterThan(n);
    expect(await collections.read()).not.toBe(first);
  });

  it('waits when TMDB says to slow down, and does without what fails', async () => {
    const calls: Call[] = [];
    let slow = 2;
    let now = DECEMBER;
    let down = true;
    const collections = book(calls, { now: () => now, fail: (c) => (c.path === '/discover/tv' && slow-- > 0 ? 429 : down && c.params.sort_by === 'revenue.desc' ? 500 : undefined) });
    const answer = names(await collections.read());
    expect(answer.spies).toContain('The Americans');
    expect(answer).not.toHaveProperty('office');
    expect(collections.report.failures).toEqual(['/discover/movie: TMDB answered 500']);
    // Read again soon, not in 12 hours.
    down = false;
    now += 6 * 60_000;
    await collections.read();
    await new Promise((done) => setTimeout(done, 20));
    expect(names(await collections.read())).toHaveProperty('office');
  });

  it("fails when TMDB can't be read at all, and doesn't ask again for a minute", async () => {
    const calls: Call[] = [];
    let now = DECEMBER;
    const collections = new VodCollections({ tmdb: tmdb(calls, () => 401), specs: SPECS.slice(1, 4), now: () => now });
    await expect(collections.read()).rejects.toThrow('401');
    const n = calls.length;
    await expect(collections.read()).rejects.toThrow('a moment ago');
    expect(calls).toHaveLength(n);
    now += 61_000;
    await expect(collections.read()).rejects.toThrow('401');
  });

  it('is for paired devices, and needs the TMDB token', async () => {
    const clock = testClock();
    const db = memoryDb();
    const { deviceToken } = new Devices(db, clock.now).add();
    const headers = { authorization: `Bearer ${deviceToken}` };
    const get = async (url: string, collections?: VodCollections, paired = true) => {
      const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, ...(collections ? { collections } : {}) });
      const res = await app.inject({ method: 'GET', url, ...(paired ? { headers } : {}) });
      await app.close();
      return res;
    };
    expect((await get('/vod/collections', book([]), false)).statusCode).toBe(401);
    expect((await get('/vod/collections')).statusCode).toBe(404);
    expect((await get('/vod/collections?language=fr', book([]))).statusCode).toBe(400);
    expect((await get('/vod/collections', book([]))).json().collections).toHaveLength(4);
    const out = new VodCollections({ tmdb: tmdb([], () => 500), specs: SPECS.slice(1, 4) });
    expect((await get('/vod/collections', out)).json()).toMatchObject({ error: 'tmdb_unavailable' });
  });

  it('lists what it asks for soundly', () => {
    expect(new Set(COLLECTIONS.map((c) => c.id)).size).toBe(COLLECTIONS.length);
    for (const c of COLLECTIONS) {
      expect(c.films ?? c.movie ?? c.tv, c.id).toBeDefined();
      expect(c.tint).toMatch(/^#[0-9a-f]{6}$/);
      for (const what of [c.movie, c.tv]) for (const name of what?.keywords ?? []) expect(name).toBe(name.toLowerCase());
    }
    const winners = COLLECTIONS.find((c) => c.id === 'best-picture')!.films!;
    expect(winners).toHaveLength(98);
  });
});
