import { z } from 'zod';
import { COLLECTIONS, type CollectionSpec, type Discover, type Order } from './collection-list.js';
import { maybeText, norm, TmdbError } from './extras.js';

/** A movie or show of a collection, for the TV to look up in its own library by name. */
export type CollectionTitle = {
  kind: 'movie' | 'tv';
  title: string;
  /** Its name in its own language, when that's another one. */
  original?: string;
  year?: string;
  /** TMDB's wide picture of it: what follows `https://image.tmdb.org/t/p/<size>`. */
  backdrop?: string;
};

/** What the TV gets: every title once, the best known first, and each collection as places among them. */
export type CollectionsAnswer = {
  titles: CollectionTitle[];
  collections: { id: string; title: string; tint: string; justWatch?: true; titles: number[] }[];
};

/** How the last read of TMDB went, for `npm run collections`. */
export type CollectionsReport = { requests: number; failures: string[]; unknownKeywords: string[] };

const KEEP_MS = 12 * 60 * 60_000;
/** When part of it couldn't be read, it's read again sooner. */
const PARTIAL_MS = 5 * 60_000;
const FAIL_MS = 60_000;
const KEYWORD_MS = 7 * 24 * 60 * 60_000;
/** The most titles in one collection. */
const MOST = 240;
const MOVIE_PAGES = 8;
const TV_PAGES = 4;
/** TMDB turns away more than about 40 requests a second. */
const AT_ONCE = 6;
const TRIES = 4;
/** Titles hardly anyone has voted on are mostly not what a collection's name promises. */
const MIN_VOTES = { movie: '50', tv: '20' };

const number = z.number().nullish().transform((v) => v ?? 0).catch(0);
const found = z.object({
  id: z.number(),
  title: maybeText,
  name: maybeText,
  original_title: maybeText,
  original_name: maybeText,
  release_date: maybeText,
  first_air_date: maybeText,
  backdrop_path: maybeText,
  vote_count: number,
});
const page = z.object({
  results: z.array(z.unknown()).transform((all) => all.flatMap((r) => found.safeParse(r).data ?? [])),
  total_pages: z.number().catch(1),
});
const keywordPage = z.object({ results: z.array(z.object({ id: z.number(), name: z.string() })) });

/** A title, how well known it is, and where TMDB had it. */
type Hit = { key: string; title: CollectionTitle; votes: number; place: number };

/**
 * Themed collections of movies and shows out of TMDB, for the tiles under the TV's search bar. The bridge
 * knows nothing of the TV's library: it sends each collection's titles, and the TV shows those it has.
 * Kept 12 hours, and what's kept is still sent while it's read again, since that takes a few hundred requests.
 */
export class VodCollections {
  private readonly get: (path: string, params: Record<string, string>) => Promise<unknown>;
  private readonly now: () => number;
  private readonly wait: (ms: number) => Promise<void>;
  private readonly specs: readonly CollectionSpec[];
  private readonly kept = new Map<string, { until: number; answer: CollectionsAnswer | null }>();
  private readonly inflight = new Map<string, Promise<CollectionsAnswer>>();
  private readonly keywordIds = new Map<string, { at: number; id: number | null }>();
  private readonly turns: (() => void)[] = [];
  private busy = 0;
  report: CollectionsReport = { requests: 0, failures: [], unknownKeywords: [] };

  constructor(opts: {
    tmdb: { get(path: string, params: Record<string, string>): Promise<unknown> };
    specs?: readonly CollectionSpec[];
    now?: () => number;
    wait?: (ms: number) => Promise<void>;
  }) {
    this.get = (path, params) => opts.tmdb.get(path, params);
    this.specs = opts.specs ?? COLLECTIONS;
    this.now = opts.now ?? Date.now;
    this.wait = opts.wait ?? ((ms) => new Promise((done) => setTimeout(done, ms)));
  }

  /** Every collection, with titles in English, or in Latin American Spanish for a library of those. Throws when TMDB can't be read. */
  async read(language: 'en' | 'es' = 'en'): Promise<CollectionsAnswer> {
    const kept = this.kept.get(language);
    if (kept && this.now() < kept.until) {
      if (kept.answer) return kept.answer;
      throw new Error('TMDB failed a moment ago');
    }
    let job = this.inflight.get(language);
    if (!job) {
      job = this.load(language)
        .catch((err: unknown) => {
          this.kept.set(language, { until: this.now() + FAIL_MS, answer: kept?.answer ?? null });
          throw err;
        })
        .finally(() => this.inflight.delete(language));
      this.inflight.set(language, job);
    }
    if (kept?.answer) {
      job.catch(() => undefined);
      return kept.answer;
    }
    return job;
  }

  private async load(language: 'en' | 'es'): Promise<CollectionsAnswer> {
    const report: CollectionsReport = { requests: 0, failures: [], unknownKeywords: [] };
    this.report = report;
    const month = new Date(this.now()).getMonth() + 1;
    const specs = this.specs.filter((s) => !s.months || s.months.includes(month));
    const locale = language === 'es' ? 'es-MX' : 'en-US';
    const loaded = await Promise.all(specs.map((spec) => this.collect(spec, locale, report)));
    if (report.failures.length > 0 && loaded.every((hits) => hits.length === 0)) throw new Error(report.failures[0]);

    // Each title once, the best known first: of two with one name, that's the one a library most likely means.
    const all = new Map<string, Hit>();
    for (const hits of loaded) for (const hit of hits) if (!all.has(hit.key)) all.set(hit.key, hit);
    const titles = [...all.values()].sort((a, b) => b.votes - a.votes);
    const places = new Map(titles.map((hit, i) => [hit.key, i]));
    const answer: CollectionsAnswer = {
      titles: titles.map((hit) => hit.title),
      collections: specs.flatMap((spec, i) =>
        loaded[i]!.length === 0
          ? []
          : [{ id: spec.id, title: spec.title, tint: spec.tint, ...(spec.justWatch ? { justWatch: true as const } : {}), titles: loaded[i]!.map((hit) => places.get(hit.key)!) }],
      ),
    };
    this.kept.set(language, { until: this.now() + (report.failures.length > 0 ? PARTIAL_MS : KEEP_MS), answer });
    return answer;
  }

  /** A collection's titles in its order. What can't be read is left out, and noted. */
  private async collect(spec: CollectionSpec, language: string, report: CollectionsReport): Promise<Hit[]> {
    if (spec.films) {
      const hits = await Promise.all(spec.films.map(([title, year], place) => this.film(title, year, place, language, report)));
      return unique(hits);
    }
    const order = spec.order ?? 'votes';
    const both = await Promise.all([
      spec.movie ? this.discover('movie', spec.movie, order, language, report) : [],
      spec.tv ? this.discover('tv', spec.tv, order, language, report) : [],
    ]);
    const left = both.map((hits) => unique(hits).filter((h) => !spec.leaveOut?.some((name) => isNamed(h.title.title, name) || isNamed(h.title.original ?? '', name))));
    // Shows get fewer votes than movies, so each kind keeps its own order and they're dealt out evenly.
    return left
      .flatMap((hits) => hits.map((hit, i) => ({ hit, at: (i + 0.5) / hits.length })))
      .sort((a, b) => a.at - b.at)
      .slice(0, MOST)
      .map((x) => x.hit);
  }

  private async discover(kind: 'movie' | 'tv', what: Discover, order: Order, language: string, report: CollectionsReport): Promise<Hit[]> {
    let keywords: number[] = [];
    if (what.keywords) {
      keywords = (await Promise.all(what.keywords.map((name) => this.keyword(name, report)))).filter((id) => id !== null);
      // Without its keywords the question would be for everything there is.
      if (keywords.length === 0) return [];
    }
    const yearAgo = new Date(this.now() - 365 * 24 * 60 * 60_000).toISOString().slice(0, 10);
    const params: Record<string, string> = {
      include_adult: 'false',
      language,
      sort_by: { votes: 'vote_count.desc', average: 'vote_average.desc', revenue: 'revenue.desc' }[order],
      'vote_count.gte': MIN_VOTES[kind],
      ...Object.fromEntries(Object.entries(what.params ?? {}).map(([k, v]) => [k, v === '$year-ago' ? yearAgo : v])),
      ...(keywords.length > 0 ? { with_keywords: keywords.join('|') } : {}),
    };
    const read = async (n: number) => {
      const answer = page.safeParse(await this.ask(`/discover/${kind}`, { ...params, page: String(n) }, report));
      return answer.success ? { pages: answer.data.total_pages, hits: answer.data.results.flatMap((r, i) => hit(kind, r, (n - 1) * 20 + i)) } : { pages: 0, hits: [] };
    };
    const first = await read(1);
    const last = Math.min(what.pages ?? (kind === 'movie' ? MOVIE_PAGES : TV_PAGES), first.pages);
    const rest = await Promise.all(Array.from({ length: Math.max(0, last - 1) }, (_, i) => read(i + 2)));
    return [first, ...rest].flatMap((p) => p.hits);
  }

  /** A movie by its name and year. One TMDB doesn't find by them is still sent by its name, without a picture. */
  private async film(title: string, year: number, place: number, language: string, report: CollectionsReport): Promise<Hit> {
    const answer = page.safeParse(await this.ask('/search/movie', { query: title, include_adult: 'false', language }, report));
    const near = (answer.data?.results ?? []).filter((r) => Math.abs(Number(r.release_date?.slice(0, 4)) - year) <= 1);
    const named = near.filter((r) => [r.title, r.original_title].some((name) => norm(name ?? '') === norm(title)));
    // In Spanish it has another name, which is no reason to doubt it.
    const best = (named.length > 0 ? named : near).sort((a, b) => b.vote_count - a.vote_count)[0];
    const [known] = best ? hit('movie', best, place) : [];
    return known ?? { key: `film:${norm(title)}:${year}`, title: { kind: 'movie', title, year: String(year) }, votes: 0, place };
  }

  /** TMDB's number for a keyword, by its exact name. Null when it has none. */
  private async keyword(name: string, report: CollectionsReport): Promise<number | null> {
    const kept = this.keywordIds.get(name);
    if (kept && this.now() - kept.at < KEYWORD_MS) {
      if (kept.id === null) report.unknownKeywords.push(name);
      return kept.id;
    }
    const answer = keywordPage.safeParse(await this.ask('/search/keyword', { query: name }, report));
    if (!answer.success) return kept?.id ?? null;
    const id = answer.data.results.find((k) => k.name.trim().toLowerCase() === name)?.id ?? null;
    this.keywordIds.set(name, { at: this.now(), id });
    if (id === null) report.unknownKeywords.push(name);
    return id;
  }

  /** One request, a few at a time. Tries again when TMDB says to slow down. Null when it failed, which is noted. */
  private async ask(path: string, params: Record<string, string>, report: CollectionsReport): Promise<unknown> {
    if (this.busy >= AT_ONCE) await new Promise<void>((go) => this.turns.push(go));
    else this.busy += 1;
    try {
      for (let attempt = 1; ; attempt++) {
        report.requests += 1;
        try {
          return await this.get(path, params);
        } catch (err) {
          if (err instanceof TmdbError && err.status === 429 && attempt < TRIES) {
            await this.wait(1000 * attempt);
            continue;
          }
          report.failures.push(`${path}: ${err instanceof Error ? err.message : String(err)}`);
          return null;
        }
      }
    } finally {
      // Its turn goes to the next one waiting.
      const next = this.turns.shift();
      if (next) next();
      else this.busy -= 1;
    }
  }
}

function hit(kind: 'movie' | 'tv', r: z.infer<typeof found>, place: number): Hit[] {
  const title = r.title ?? r.name;
  if (!title) return [];
  const original = r.original_title ?? r.original_name;
  const date = r.release_date || r.first_air_date;
  return [
    {
      key: `${kind}:${r.id}`,
      title: {
        kind,
        title,
        ...(original && norm(original) !== norm(title) ? { original } : {}),
        ...(date ? { year: date.slice(0, 4) } : {}),
        ...(r.backdrop_path ? { backdrop: r.backdrop_path } : {}),
      },
      votes: r.vote_count,
      place,
    },
  ];
}

/** Whether a title is `name`, or goes on after it: "Up" isn't "Upgrade". */
const isNamed = (title: string, name: string): boolean => title.startsWith(name) && !/^[\p{L}\d]/u.test(title.slice(name.length));

function unique(hits: Hit[]): Hit[] {
  const seen = new Set<string>();
  return hits.filter((h) => !seen.has(h.key) && seen.add(h.key));
}
