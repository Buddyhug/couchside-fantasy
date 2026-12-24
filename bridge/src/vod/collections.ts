import { mkdir, readFile, rename, writeFile } from 'node:fs/promises';
import { dirname } from 'node:path';
import { z } from 'zod';

/** One movie of a series. `names` are other names it goes by: its original one, and what the US, the UK, Spain and Mexico call it. */
export type CollectionPart = { title: string; names?: string[]; date?: string; poster?: string };

/** A movie series as TMDB groups it, its movies in the order they came out (docs/bridge-api.md, GET /vod/collections). */
export type MovieCollection = { id: string; name: string; overview?: string; poster?: string; backdrop?: string; parts: CollectionPart[] };

/** `building`: the list is still being put together, and there will be more in a little while. */
export type CollectionsAnswer = { building: boolean; collections: MovieCollection[] };

/** Series that run across several of TMDB's collections. TMDB marks their movies with a keyword. */
const UNIVERSES = [
  { id: 'mcu', name: 'Marvel Cinematic Universe', keyword: 'marvel cinematic universe' },
  { id: 'dceu', name: 'DC Extended Universe', keyword: 'dc extended universe' },
];

const API = 'https://api.themoviedb.org/3';
const PICTURES = 'https://image.tmdb.org/t/p';
/** TMDB has no list of its collections, so they're found through its most voted-for movies: 20 to a page. */
const PAGES = 150;
const AT_ONCE = 6;
const KEEP_MS = 7 * 24 * 60 * 60_000;
const RETRY_MS = 2 * 60_000;
const TRIES = 3;
/** The countries whose other names for a movie count. */
const COUNTRIES = new Set(['US', 'GB']);

const text = z.string().nullish().transform((v) => v || undefined).catch(undefined);
const movie = z.object({ id: z.number(), title: text, original_title: text, release_date: text, poster_path: text });
const movies = z.array(movie.nullable().catch(null)).catch([]).transform((all) => all.filter((m) => m !== null));
type Movie = z.infer<typeof movie>;
const listAnswer = z.object({ results: movies, total_pages: z.number().catch(1) });
const movieAnswer = z.object({
  belongs_to_collection: z.object({ id: z.number() }).nullish().catch(null),
  original_title: text,
  alternative_titles: z.object({ titles: z.array(z.object({ iso_3166_1: text, title: text })).catch([]) }).catch({ titles: [] }),
  translations: z.object({ translations: z.array(z.object({ iso_639_1: text, data: z.object({ title: text }).catch({ title: undefined }) })).catch([]) }).catch({ translations: [] }),
});
const collectionAnswer = z.object({ id: z.number(), name: text, overview: text, poster_path: text, backdrop_path: text, parts: movies });
const keywordAnswer = z.object({ results: z.array(z.object({ id: z.number(), name: z.string() })).catch([]) });
const kept = z.object({
  at: z.number(),
  collections: z.array(
    z.object({
      id: z.string(),
      name: z.string(),
      overview: z.string().optional(),
      poster: z.string().optional(),
      backdrop: z.string().optional(),
      parts: z.array(z.object({ title: z.string(), names: z.array(z.string()).optional(), date: z.string().optional(), poster: z.string().optional() })),
    }),
  ),
});

const picture = (path: string | undefined, size: string): string | undefined => (path?.startsWith('/') ? `${PICTURES}/${size}${path}` : undefined);

/** What's known of a series before its movies' other names are filled in. */
type Found = { id: string; name: string; overview?: string | undefined; poster?: string | undefined; backdrop?: string | undefined; movies: Movie[] };

/**
 * The movie series on TMDB, best known first. Putting the list together takes about 4,000 small reads,
 * a few minutes, so it's done once a week, and kept in a file through restarts. While the first one is
 * being made, [read] gives what there is so far.
 */
export class MovieCollections {
  private readonly token: string;
  private readonly file: string | undefined;
  private readonly fetchFn: typeof fetch;
  private readonly now: () => number;
  private readonly wait: (ms: number) => Promise<void>;
  private readonly pages: number;
  private done: { at: number; collections: MovieCollection[] } | undefined;
  private soFar: MovieCollection[] = [];
  private job: Promise<void> | undefined;
  private failedAt = -Infinity;
  private opened: Promise<void> | undefined;

  constructor(opts: { token: string; file?: string; fetch?: typeof fetch; now?: () => number; wait?: (ms: number) => Promise<void>; pages?: number }) {
    this.token = opts.token;
    this.file = opts.file;
    this.fetchFn = opts.fetch ?? globalThis.fetch;
    this.now = opts.now ?? Date.now;
    this.wait = opts.wait ?? ((ms) => new Promise((resolve) => setTimeout(resolve, ms)));
    this.pages = opts.pages ?? PAGES;
  }

  /** Throws when there's nothing to show and TMDB can't be read. */
  async read(): Promise<CollectionsAnswer> {
    this.opened ??= this.open();
    await this.opened;
    const old = !this.done || this.now() - this.done.at >= KEEP_MS;
    let first: Promise<void> | undefined;
    if (old && !this.job && this.now() - this.failedAt >= RETRY_MS) first = this.start();
    if (this.done) return { building: false, collections: this.done.collections };
    // The first page's series are a second or two away.
    if (this.soFar.length === 0) await (first ?? this.firstOnes);
    if (this.done) return { building: false, collections: (this.done as { collections: MovieCollection[] }).collections };
    if (this.soFar.length === 0) throw new Error("TMDB's movie series couldn't be read");
    return { building: true, collections: this.soFar };
  }

  /** Settles when the list being made is done, or has failed. */
  async settled(): Promise<void> {
    await this.job;
  }

  private firstOnes: Promise<void> | undefined;

  /** Starts a new list. What it returns settles once there's something in it, or it failed. */
  private start(): Promise<void> {
    this.firstOnes = new Promise((resolve) => {
      this.job = this.build(resolve)
        .then(async (collections) => {
          this.done = { at: this.now(), collections };
          this.soFar = [];
          await this.save();
        })
        .catch(() => {
          this.failedAt = this.now();
        })
        .finally(() => {
          this.job = undefined;
          resolve();
        });
    });
    return this.firstOnes;
  }

  private async build(onFirst: () => void): Promise<MovieCollection[]> {
    const found = new Map<number, Found>();
    const names = new Map<number, string[]>();
    const universes: Found[] = [];
    for (const one of UNIVERSES) {
      const universe = await this.universe(one).catch(() => undefined);
      if (universe) universes.push(universe);
    }
    const seen = new Set<number>();
    let all: MovieCollection[] = [];
    for (let page = 1; page <= this.pages; page++) {
      const list = listAnswer.parse(await this.get('/discover/movie', { include_adult: 'false', language: 'en-US', sort_by: 'vote_count.desc', page: String(page) }));
      const fresh = list.results.filter((m) => !seen.has(m.id));
      for (const m of fresh) seen.add(m.id);
      const ids: number[] = [];
      const inOrder = await each(fresh, async (m) => {
        const d = movieAnswer.parse(await this.get(`/movie/${m.id}`, { language: 'en-US', append_to_response: 'alternative_titles,translations' }));
        names.set(m.id, [
          d.original_title,
          ...d.alternative_titles.titles.filter((t) => COUNTRIES.has(t.iso_3166_1 ?? '')).map((t) => t.title),
          ...d.translations.translations.filter((t) => t.iso_639_1 === 'es').map((t) => t.data.title),
        ].filter((n) => n !== undefined));
        return d.belongs_to_collection?.id;
      });
      for (const id of inOrder) if (id !== undefined && !found.has(id) && !ids.includes(id)) ids.push(id);
      const collections = await each(ids, async (id) => collectionAnswer.parse(await this.get(`/collection/${id}`, { language: 'en-US' })));
      for (const c of collections) {
        if (!c?.name) continue;
        found.set(c.id, { id: String(c.id), name: c.name, overview: c.overview, poster: c.poster_path, backdrop: c.backdrop_path, movies: c.parts });
      }
      all = [...universes, ...found.values()].map((f) => finished(f, names)).filter((c) => c !== undefined);
      // Starting over after a failure doesn't take away what was found before it.
      if (all.length >= this.soFar.length) this.soFar = all;
      if (all.length > 0) onFirst();
      if (page >= list.total_pages) break;
    }
    if (all.length === 0) throw new Error('TMDB listed no series');
    return all;
  }

  /** The movies TMDB marks as part of [universe], shorts and little-known extras left out. */
  private async universe(universe: (typeof UNIVERSES)[number]): Promise<Found | undefined> {
    const words = keywordAnswer.parse(await this.get('/search/keyword', { query: universe.keyword }));
    const word = words.results.find((k) => k.name.toLowerCase().startsWith(universe.keyword));
    if (!word) return undefined;
    const marked: Movie[] = [];
    for (let page = 1; page <= 5; page++) {
      const list = listAnswer.parse(
        await this.get('/discover/movie', {
          include_adult: 'false',
          language: 'en-US',
          sort_by: 'vote_count.desc',
          with_keywords: String(word.id),
          'with_runtime.gte': '60',
          'vote_count.gte': '500',
          page: String(page),
        }),
      );
      marked.push(...list.results);
      if (page >= list.total_pages) break;
    }
    return { id: universe.id, name: universe.name, poster: marked[0]?.poster_path, movies: marked };
  }

  private async get(path: string, params: Record<string, string>): Promise<unknown> {
    const url = `${API}${path}?${new URLSearchParams(params)}`;
    for (let go = 1; ; go++) {
      const res = await this.fetchFn(url, { headers: { Authorization: `Bearer ${this.token}`, Accept: 'application/json' }, signal: AbortSignal.timeout(10_000) }).catch(() => undefined);
      if (res?.ok) return res.json();
      // Never repeat the URL or token: only what TMDB said. A refused token or a missing page stays that way.
      const again = !res || res.status === 429 || res.status >= 500;
      if (!again || go >= TRIES) throw new Error(res ? `TMDB answered ${res.status}` : "TMDB didn't answer");
      const asked = Number(res?.headers.get('retry-after'));
      await this.wait(asked > 0 ? Math.min(asked, 30) * 1000 : go * 1000);
    }
  }

  private async open(): Promise<void> {
    if (!this.file) return;
    try {
      this.done = kept.parse(JSON.parse(await readFile(this.file, 'utf8'))) as { at: number; collections: MovieCollection[] };
    } catch {
      // There's none yet, or it's from another version: a new one is made.
    }
  }

  private async save(): Promise<void> {
    if (!this.file) return;
    try {
      await mkdir(dirname(this.file), { recursive: true });
      await writeFile(`${this.file}.new`, JSON.stringify(this.done));
      await rename(`${this.file}.new`, this.file);
    } catch {
      // It's still in memory, and is made again after a restart.
    }
  }
}

/** [job] for each of [items], a few at once. One that fails is left out, unless they all do. */
async function each<T, R>(items: T[], job: (item: T) => Promise<R>): Promise<(R | undefined)[]> {
  const out = new Array<R | undefined>(items.length);
  let next = 0;
  let failed = 0;
  let last: unknown;
  await Promise.all(
    Array.from({ length: Math.min(AT_ONCE, items.length) }, async () => {
      while (next < items.length) {
        const i = next++;
        try {
          out[i] = await job(items[i] as T);
        } catch (err) {
          failed++;
          last = err;
        }
      }
    }),
  );
  if (items.length > 0 && failed === items.length) throw last;
  return out;
}

/** A series as the TV gets it, or nothing for one that isn't a series yet. */
function finished(found: Found, names: Map<number, string[]>): MovieCollection | undefined {
  const parts = found.movies
    .filter((m) => m.title)
    // A movie with no date yet comes last.
    .sort((a, b) => (a.release_date ?? '9999').localeCompare(b.release_date ?? '9999'))
    .map((m): CollectionPart => {
      const title = m.title as string;
      const others = [...new Set([m.original_title, ...(names.get(m.id) ?? [])])].filter((n) => n !== undefined && n !== title) as string[];
      const poster = picture(m.poster_path, 'w500');
      return { title, ...(others.length ? { names: others } : {}), ...(m.release_date ? { date: m.release_date } : {}), ...(poster ? { poster } : {}) };
    });
  if (parts.length < 2) return undefined;
  const poster = picture(found.poster, 'w500');
  const backdrop = picture(found.backdrop, 'w1280');
  return {
    id: found.id,
    // The screen is called Collections already.
    name: found.name.replace(/\s+Collection$/i, ''),
    ...(found.overview ? { overview: found.overview } : {}),
    ...(poster ? { poster } : {}),
    ...(backdrop ? { backdrop } : {}),
    parts,
  };
}
