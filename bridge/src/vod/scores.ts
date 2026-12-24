import { z } from 'zod';

/** A score from elsewhere, for a movie or show page (docs/bridge-api.md, GET /vod/extras). */
export type VodScore = {
  source: 'rottenTomatoes' | 'rottenTomatoesAudience' | 'imdb' | 'metacritic';
  /** As its own site gives it: a percentage for Rotten Tomatoes, out of 10 for IMDb, out of 100 for Metacritic. */
  value: number;
  votes?: number;
};

/** MDBList's name for each score, in the order a page shows them. It has called Rotten Tomatoes' audience score both names. */
const SOURCES: readonly (readonly [VodScore['source'], ...string[]])[] = [
  ['rottenTomatoes', 'tomatoes'],
  ['rottenTomatoesAudience', 'popcorn', 'tomatoesaudience'],
  ['imdb', 'imdb'],
  ['metacritic', 'metacritic'],
];

const HIT_MS = 24 * 60 * 60_000;
const FAIL_MS = 10 * 60_000;
const MAX_ENTRIES = 500;

const answer = z.object({
  ratings: z.array(z.object({ source: z.string(), value: z.number().nullish().catch(null), votes: z.number().nullish().catch(null) }).nullable().catch(null)).catch([]),
});

/** MDBList's ratings as a page shows them: only the scores there are. */
export function readScores(body: unknown): VodScore[] {
  const ratings = answer.parse(body).ratings;
  return SOURCES.flatMap(([source, ...names]) => {
    const found = ratings.find((r) => r && names.includes(r.source) && typeof r.value === 'number');
    if (!found || typeof found.value !== 'number') return [];
    // A 0 with nobody behind it is a score that isn't there. A real 0% has reviews.
    if (found.value <= 0 && !found.votes) return [];
    return [{ source, value: found.value, ...(found.votes ? { votes: found.votes } : {}) }];
  });
}

/**
 * Rotten Tomatoes, IMDb and Metacritic scores from MDBList (api.mdblist.com), by TMDB id. Its free key allows
 * 1,000 requests a day, so an answer is kept a day, and a used-up day isn't asked again until MDBList says.
 */
export class MdbListScores {
  private readonly cache = new Map<string, { until: number; scores: VodScore[] | null }>();
  private readonly inflight = new Map<string, Promise<VodScore[]>>();
  private readonly key: string;
  private readonly fetchFn: typeof fetch;
  private readonly now: () => number;
  private limitedUntil = 0;

  constructor(opts: { key: string; fetch?: typeof fetch; now?: () => number }) {
    this.key = opts.key;
    this.fetchFn = opts.fetch ?? globalThis.fetch;
    this.now = opts.now ?? Date.now;
  }

  /** Throws when MDBList can't be read. A title it doesn't know has no scores. */
  async read(kind: 'movie' | 'tv', tmdbId: number): Promise<VodScore[]> {
    const id = `${kind}/${tmdbId}`;
    const kept = this.cache.get(id);
    if (kept && this.now() < kept.until) {
      if (kept.scores) return kept.scores;
      throw new Error('MDBList failed a moment ago');
    }
    if (this.now() < this.limitedUntil) throw new Error("MDBList's requests for today are used up");
    const running = this.inflight.get(id);
    if (running) return running;
    const job = this.load(kind, tmdbId)
      .then((scores) => {
        this.remember(id, scores, HIT_MS);
        return scores;
      })
      .catch((err) => {
        this.remember(id, null, FAIL_MS);
        throw err;
      })
      .finally(() => this.inflight.delete(id));
    this.inflight.set(id, job);
    return job;
  }

  private remember(id: string, scores: VodScore[] | null, forMs: number): void {
    this.cache.delete(id);
    this.cache.set(id, { until: this.now() + forMs, scores });
    if (this.cache.size > MAX_ENTRIES) this.cache.delete(this.cache.keys().next().value as string);
  }

  private async load(kind: 'movie' | 'tv', tmdbId: number): Promise<VodScore[]> {
    const url = `https://api.mdblist.com/tmdb/${kind === 'tv' ? 'show' : 'movie'}/${tmdbId}?${new URLSearchParams({ apikey: this.key })}`;
    let res: Response;
    try {
      res = await this.fetchFn(url, { headers: { Accept: 'application/json' }, signal: AbortSignal.timeout(4000) });
    } catch (err) {
      // The key is in the address, so only the kind of failure is passed on.
      throw new Error(`MDBList couldn't be reached (${err instanceof Error ? err.name : 'unknown'})`);
    }
    if (res.status === 404) return [];
    if (res.status === 429) {
      const seconds = Number(res.headers.get('retry-after'));
      this.limitedUntil = this.now() + (seconds > 0 ? Math.min(seconds * 1000, HIT_MS) : FAIL_MS);
    }
    if (!res.ok) throw new Error(`MDBList answered ${res.status}`);
    return readScores(await res.json());
  }
}
