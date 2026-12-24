import Anthropic from '@anthropic-ai/sdk';
import { betaZodOutputFormat } from '@anthropic-ai/sdk/helpers/beta/zod';
import { z } from 'zod';

/** A movie or show that fits a request, for the TV to look up in its own library by name (docs/bridge-api.md, POST /vod/ask). */
export type AskedTitle = { kind: 'movie' | 'tv'; title: string; original: string; year?: string };

/** Today's searches are used up ([AskTitles.dailyLimit]). */
export class AskLimitError extends Error {}

export const ASK_MODEL = 'claude-opus-5-6';
const MAX_TITLES = 30;
const KEEP_MS = 24 * 60 * 60_000;
const MAX_ENTRIES = 200;
const DAY_MS = 24 * 60 * 60_000;

const SYSTEM = `You help someone at home find something to watch. They describe what they feel like in their own words, in any language, often by voice. Answer with real movies and shows that fit.

Their TV looks each title up by name in a library of its own, which you can't see and which won't have everything. So:
- Give about ${MAX_TITLES} titles when that many fit well, and fewer when the request is narrow. Give none when it asks for no movie or show.
- Put the best fits first, and prefer well-known titles when two fit equally.
- "title" is the English or US release title. "original" is the title in its original language and Latin letters, the same as "title" when they don't differ.
- "year" is the year it first came out.
- Keep to what was asked: a language, a decade, an actor, an age, movies only or shows only.
- When they describe one title they can't name, put your best guesses first.`;

const answer = z.object({
  titles: z.array(z.object({ kind: z.enum(['movie', 'tv']), title: z.string(), original: z.string(), year: z.number().int() })),
});

/**
 * Asks Claude which movies and shows fit a request in plain words, with the owner's own key, which never
 * leaves the bridge. Only the words of the request are sent: nothing about the viewer, the TV's sources or
 * its library, and no fantasy data. Each new request is billed, so answers are kept a day and there's a
 * limit on how many go out in one.
 */
export class AskTitles {
  private readonly client: Anthropic;
  private readonly now: () => number;
  private readonly dailyLimit: number;
  private readonly cache = new Map<string, { at: number; titles: AskedTitle[] }>();
  private readonly inflight = new Map<string, Promise<AskedTitle[]>>();
  private asked: number[] = [];

  constructor(opts: { apiKey: string; dailyLimit?: number; fetch?: typeof fetch; now?: () => number }) {
    this.client = new Anthropic({ apiKey: opts.apiKey, authToken: null, timeout: 45_000, maxRetries: 1, ...(opts.fetch ? { fetch: opts.fetch } : {}) });
    this.now = opts.now ?? Date.now;
    this.dailyLimit = opts.dailyLimit ?? 100;
  }

  async read(text: string): Promise<AskedTitle[]> {
    const key = text.toLowerCase().replace(/\s+/g, ' ').trim();
    const kept = this.cache.get(key);
    if (kept && this.now() - kept.at < KEEP_MS) return kept.titles;
    const running = this.inflight.get(key);
    if (running) return running;

    this.asked = this.asked.filter((at) => this.now() - at < DAY_MS);
    if (this.asked.length >= this.dailyLimit) throw new AskLimitError(`${this.dailyLimit} searches in a day`);
    this.asked.push(this.now());

    const job = this.load(text)
      .then((titles) => {
        this.cache.delete(key);
        this.cache.set(key, { at: this.now(), titles });
        if (this.cache.size > MAX_ENTRIES) this.cache.delete(this.cache.keys().next().value as string);
        return titles;
      })
      .finally(() => this.inflight.delete(key));
    this.inflight.set(key, job);
    return job;
  }

  private async load(text: string): Promise<AskedTitle[]> {
    const response = await this.client.beta.messages.parse({
      model: ASK_MODEL,
      max_tokens: 8000,
      system: SYSTEM,
      messages: [{ role: 'user', content: text }],
      // Low effort: someone is waiting in front of the TV.
      output_config: { effort: 'low', format: betaZodOutputFormat(answer) },
      // A request that one model declines goes to another inside the same call.
      betas: ['server-side-fallback-2026-07-01'],
      fallbacks: 'default',
    });
    // Declined by every model: there's nothing to suggest, and asking again won't change it.
    if (response.stop_reason === 'refusal') return [];
    if (response.stop_reason !== 'end_turn' || !response.parsed_output) throw new Error(`no usable answer: ${response.stop_reason}`);

    const seen = new Set<string>();
    const titles: AskedTitle[] = [];
    for (const t of response.parsed_output.titles) {
      const title = t.title.trim();
      const id = `${t.kind}|${title.toLowerCase()}|${t.year}`;
      if (!title || seen.has(id)) continue;
      seen.add(id);
      titles.push({ kind: t.kind, title, original: t.original.trim() || title, ...(t.year >= 1880 && t.year <= 2100 ? { year: String(t.year) } : {}) });
    }
    return titles.slice(0, MAX_TITLES);
  }
}

/** Why Claude couldn't be asked, for the TV and the log: never the key or the request. */
export function askProblem(err: unknown): { status: number; error: string; message: string } {
  if (err instanceof AskLimitError) return { status: 429, error: 'ask_limit', message: 'AI search has reached its limit for today.' };
  if (err instanceof Anthropic.AuthenticationError || err instanceof Anthropic.PermissionDeniedError) {
    return { status: 502, error: 'ai_key_refused', message: "The AI key in the bridge's .env was turned down. Check ANTHROPIC_API_KEY." };
  }
  if (err instanceof Anthropic.RateLimitError) return { status: 503, error: 'ai_busy', message: 'AI search is busy. Try again in a minute.' };
  if (err instanceof Anthropic.BadRequestError && /credit balance/i.test(err.message)) {
    return { status: 502, error: 'ai_no_credit', message: 'The AI account behind this bridge is out of credit.' };
  }
  return { status: 502, error: 'ai_unavailable', message: "AI search isn't answering right now." };
}
