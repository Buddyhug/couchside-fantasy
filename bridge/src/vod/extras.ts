import { z } from 'zod';
import type { VodScore } from './scores.js';

/** What a movie or show page adds from TMDB: its score, age rating and a YouTube trailer (docs/bridge-api.md, GET /vod/extras). */
export type VodExtras = {
  found: true;
  kind: 'movie' | 'tv';
  tmdbId: number;
  title: string;
  year?: string;
  /** TMDB's audience score out of 10, one decimal; absent until it has votes. */
  rating?: number;
  votes?: number;
  /** "PG-13", "TV-MA": the US rating, when TMDB has one. */
  certification?: string;
  tagline?: string;
  /** A YouTube video id. */
  trailer?: { youtubeKey: string; name: string };
  /** Rotten Tomatoes, IMDb and Metacritic (MDBLIST_API_KEY). Left out without the key, or when there are none. */
  scores?: VodScore[];
};
export type VodExtrasAnswer = VodExtras | { found: false };

/** A Spanish-language title on TMDB, for matching against a provider's library by name (docs/bridge-api.md, GET /vod/spanish). */
export type SpanishTitle = { title: string; original: string; year?: string; colombian?: boolean };

const SPANISH_MS = 12 * 60 * 60_000;
const SPANISH_PAGES = 4;
/** TMDB's number for the Reality genre of TV shows. */
const REALITY_GENRE = '10764';
/** A text field TMDB may leave out, or send as null: one null must not lose the whole answer. */
export const maybeText = z.string().nullish().transform((v) => v ?? undefined).catch(undefined);
const discoverAnswer = z.object({
  results: z
    .array(
      z.object({
        title: maybeText,
        name: maybeText,
        original_title: maybeText,
        original_name: maybeText,
        release_date: maybeText,
        first_air_date: maybeText,
      }),
    )
    .catch([]),
});

const HIT_MS = 24 * 60 * 60_000;
const MISS_MS = 60 * 60_000;
const FAIL_MS = 2 * 60_000;
const MAX_ENTRIES = 500;
const API = 'https://api.themoviedb.org/3';

const video = z.object({ key: z.string(), name: z.string().catch(''), site: z.string(), type: z.string(), official: z.boolean().catch(false), published_at: z.string().catch('') });
const searchAnswer = z.object({
  results: z.array(z.object({ id: z.number(), title: maybeText, name: maybeText, release_date: maybeText, first_air_date: maybeText })).catch([]),
});
const detailAnswer = z.object({
  id: z.number(),
  title: maybeText,
  name: maybeText,
  release_date: maybeText,
  first_air_date: maybeText,
  vote_average: z.number().catch(0),
  vote_count: z.number().catch(0),
  tagline: maybeText,
  videos: z.object({ results: z.array(video).catch([]) }).catch({ results: [] }),
  release_dates: z.object({ results: z.array(z.object({ iso_3166_1: z.string(), release_dates: z.array(z.object({ certification: z.string().catch('') })).catch([]) })).catch([]) }).optional().catch(undefined),
  content_ratings: z.object({ results: z.array(z.object({ iso_3166_1: z.string(), rating: z.string().catch('') })).catch([]) }).optional().catch(undefined),
});

/** A name to compare: no capitals or accents ("Pasión" is "pasion", as providers often write it), only letters and digits. */
export const norm = (text: string): string => text.toLowerCase().normalize('NFKD').replace(/\p{M}+/gu, '').replace(/[^a-z0-9]+/g, ' ').trim();


/** The best trailer: an official one on YouTube, the newest; a teaser when there is no trailer. */
export function pickTrailer(videos: z.infer<typeof video>[]): VodExtras['trailer'] {
  const youtube = videos.filter((v) => v.site === 'YouTube');
  for (const type of ['Trailer', 'Teaser']) {
    const best = youtube
      .filter((v) => v.type === type)
      .sort((a, b) => Number(b.official) - Number(a.official) || b.published_at.localeCompare(a.published_at))[0];
    if (best) return { youtubeKey: best.key, name: best.name };
  }
  return undefined;
}

/** TMDB answered with an error. */
export class TmdbError extends Error {
  constructor(readonly status: number) {
    super(`TMDB answered ${status}`);
  }
}

/** Reads TMDB with the owner's read token, which never leaves the bridge. Answers are kept a day (a miss an hour). */
export class TmdbExtras {
  private readonly cache = new Map<string, { at: number; answer: VodExtrasAnswer | null }>();
  private readonly inflight = new Map<string, Promise<VodExtrasAnswer>>();
  private readonly token: string;
  private readonly fetchFn: typeof fetch;
  private readonly now: () => number;

  constructor(opts: { token: string; fetch?: typeof fetch; now?: () => number }) {
    this.token = opts.token;
    this.fetchFn = opts.fetch ?? globalThis.fetch;
    this.now = opts.now ?? Date.now;
  }

  async read(kind: 'movie' | 'tv', title: string, year?: string): Promise<VodExtrasAnswer> {
    const key = `${kind}|${norm(title)}|${year ?? ''}`;
    const hit = this.cache.get(key);
    if (hit) {
      const age = this.now() - hit.at;
      if (age < (hit.answer === null ? FAIL_MS : hit.answer.found ? HIT_MS : MISS_MS)) {
        if (hit.answer) return hit.answer;
        throw new Error('TMDB failed a moment ago');
      }
    }
    const running = this.inflight.get(key);
    if (running) return running;
    const job = this.load(kind, title, year)
      .then((answer) => {
        this.remember(key, answer);
        return answer;
      })
      .catch((err) => {
        this.remember(key, null);
        throw err;
      })
      .finally(() => this.inflight.delete(key));
    this.inflight.set(key, job);
    return job;
  }

  private readonly spanish = new Map<string, { at: number; titles: SpanishTitle[] }>();

  /**
   * The most popular Spanish-language movies or shows on TMDB, most popular first, with Colombian shows
   * (origin country CO) first of all. Kept 12 hours. Throws when TMDB can't be read.
   */
  async spanishTitles(kind: 'movie' | 'tv'): Promise<SpanishTitle[]> {
    const kept = this.spanish.get(kind);
    if (kept && this.now() - kept.at < SPANISH_MS) return kept.titles;
    const read = async (extra: Record<string, string>, pages: number): Promise<SpanishTitle[]> => {
      const out: SpanishTitle[] = [];
      for (let page = 1; page <= pages; page++) {
        const answer = discoverAnswer.parse(
          await this.get(`/discover/${kind}`, { include_adult: 'false', language: 'en-US', sort_by: 'popularity.desc', page: String(page), 'vote_count.gte': '5', ...extra }),
        );
        for (const r of answer.results) {
          const title = r.title ?? r.name;
          if (!title) continue;
          const date = r.release_date || r.first_air_date;
          out.push({ title, original: r.original_title ?? r.original_name ?? title, ...(date ? { year: date.slice(0, 4) } : {}) });
        }
      }
      return out;
    };
    const colombian = kind === 'tv' ? (await read({ with_origin_country: 'CO' }, 2)).map((t) => ({ ...t, colombian: true })) : [];
    const all = await read({ with_original_language: 'es' }, SPANISH_PAGES);
    const seen = new Set<string>();
    const titles = [...colombian, ...all].filter((t) => {
      const k = norm(t.original);
      if (seen.has(k)) return false;
      seen.add(k);
      return true;
    });
    this.spanish.set(kind, { at: this.now(), titles });
    return titles;
  }

  /**
   * Spanish-language reality and competition shows on TMDB, most popular first, Colombian ones first of
   * all, then Mexican. Many have hardly any votes, so none are needed. Kept 12 hours. Throws when TMDB can't be read.
   */
  async spanishReality(): Promise<SpanishTitle[]> {
    const kept = this.spanish.get('reality');
    if (kept && this.now() - kept.at < SPANISH_MS) return kept.titles;
    const titles = new Map<string, SpanishTitle>();
    for (const [country, pages] of [['CO', 2], ['MX', 2], ['', SPANISH_PAGES]] as const) {
      for (let page = 1; page <= pages; page++) {
        const answer = discoverAnswer.parse(
          await this.get('/discover/tv', {
            include_adult: 'false',
            language: 'en-US',
            sort_by: 'popularity.desc',
            page: String(page),
            with_genres: REALITY_GENRE,
            with_original_language: 'es',
            ...(country ? { with_origin_country: country } : {}),
          }),
        );
        for (const r of answer.results) {
          const title = r.name ?? r.original_name;
          if (!title) continue;
          const original = r.original_name ?? title;
          const key = norm(original);
          if (!titles.has(key)) titles.set(key, { title, original, ...(r.first_air_date ? { year: r.first_air_date.slice(0, 4) } : {}), ...(country === 'CO' ? { colombian: true } : {}) });
        }
        // Past the last page TMDB answers with nothing.
        if (answer.results.length === 0) break;
      }
    }
    const list = [...titles.values()];
    this.spanish.set('reality', { at: this.now(), titles: list });
    return list;
  }

  private remember(key: string, answer: VodExtrasAnswer | null): void {
    this.cache.delete(key);
    this.cache.set(key, { at: this.now(), answer });
    if (this.cache.size > MAX_ENTRIES) this.cache.delete(this.cache.keys().next().value as string);
  }

  /** What TMDB has at `path`. */
  async get(path: string, params: Record<string, string>): Promise<unknown> {
    const url = `${API}${path}?${new URLSearchParams(params)}`;
    const res = await this.fetchFn(url, { headers: { Authorization: `Bearer ${this.token}`, Accept: 'application/json' }, signal: AbortSignal.timeout(8000) });
    // Never repeat the URL or token: only what TMDB said.
    if (!res.ok) throw new TmdbError(res.status);
    return res.json();
  }

  private async load(kind: 'movie' | 'tv', title: string, year?: string): Promise<VodExtrasAnswer> {
    const search = searchAnswer.parse(
      await this.get(`/search/${kind}`, { query: title, include_adult: 'false', language: 'en-US', ...(year ? { [kind === 'movie' ? 'year' : 'first_air_date_year']: year } : {}) }),
    );
    const wanted = norm(title);
    const top = search.results.slice(0, 5);
    const pick = top.find((r) => norm(r.title ?? r.name ?? '') === wanted) ?? (year ? top[0] : undefined);
    if (!pick) return { found: false };

    const d = detailAnswer.parse(
      await this.get(`/${kind}/${pick.id}`, { language: 'en-US', append_to_response: kind === 'movie' ? 'videos,release_dates' : 'videos,content_ratings', include_video_language: 'en,null' }),
    );
    const date = d.release_date || d.first_air_date;
    const certification =
      kind === 'movie'
        ? d.release_dates?.results.find((r) => r.iso_3166_1 === 'US')?.release_dates.map((x) => x.certification).find(Boolean)
        : d.content_ratings?.results.find((r) => r.iso_3166_1 === 'US')?.rating || undefined;
    const trailer = pickTrailer(d.videos.results);
    return {
      found: true,
      kind,
      tmdbId: d.id,
      title: d.title ?? d.name ?? title,
      ...(date ? { year: date.slice(0, 4) } : {}),
      // A score from a handful of votes means nothing.
      ...(d.vote_count >= 5 && d.vote_average > 0 ? { rating: Math.round(d.vote_average * 10) / 10, votes: d.vote_count } : {}),
      ...(certification ? { certification } : {}),
      ...(d.tagline ? { tagline: d.tagline } : {}),
      ...(trailer ? { trailer } : {}),
    };
  }
}
