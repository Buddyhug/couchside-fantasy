import { z } from 'zod';

/**
 * Finds karaoke videos on YouTube with the owner's Data API key, which never leaves the bridge.
 * Only names and lengths are read: the TV plays the video in YouTube's own player, ads included.
 */

export type YouTubeVideo = { id: string; title: string; channel: string; durationMs: number };

/** What to look for: karaoke versions, with the words in the picture, or the song's official music video. */
export type VideoKind = 'karaoke' | 'official';

const OWN_WORDS = /\b(?:karaoke|sing[ -]?along|lyrics?|letra)\b/i;

/** Whether a video says it has the words in its picture, so none need showing beside it. */
export const hasOwnWords = (title: string): boolean => OWN_WORDS.test(title);

/** "(Official Video)", "[4K]", "(feat. Someone)": parts of a video's title that aren't the song's name. */
const EXTRAS = /\s*[([][^)\]]*\b(?:official|oficial|video|vídeo|audio|visuali[sz]er|hd|hq|uhd|4k|remaster(?:ed)?|feat|ft|featuring|explicit|clip)\b[^)\]]*[)\]]/gi;
const TAIL = /\s*(?:\||\/\/).*$|\s+(?:official|oficial)\b.*$|\s+(?:feat|ft|featuring)\b\.?.*$/i;

/**
 * The song a music video is of, from its title ("Artist - Song (Official Video)"). A title with no dash is
 * the song's name alone, and the channel is the artist's ("NeonHarborVEVO", "Neon Harbor - Topic").
 */
export function songOf(video: Pick<YouTubeVideo, 'title' | 'channel'>): { title: string; artist: string } {
  const clean = (text: string) => text.replace(EXTRAS, '').replace(TAIL, '').replace(/^["“'‘]+|["”'’]+$/g, '').trim();
  const dash = /\s+[-–—]\s+/.exec(video.title);
  if (dash) {
    const artist = clean(video.title.slice(0, dash.index));
    const title = clean(video.title.slice(dash.index + dash[0].length));
    if (artist && title) return { title, artist };
  }
  const channel = video.channel.replace(/\s+-\s+Topic$/i, '');
  const vevo = channel.replace(/VEVO$/i, '');
  // VEVO channels run the name together.
  const artist = vevo === channel ? channel.replace(/\s+(?:official|oficial|music)$/i, '') : vevo.replace(/([a-z])([A-Z])/g, '$1 $2');
  return { title: clean(video.title) || video.title.trim(), artist: artist.trim() };
}

/** Why a search has no answer, in words the TV and phones show. */
export class YouTubeError extends Error {
  constructor(
    readonly code: 'youtube_off' | 'youtube_limit' | 'youtube_key' | 'youtube_unavailable',
    message: string,
  ) {
    super(message);
  }
}

const API = 'https://www.googleapis.com/youtube/v3';
/** YouTube allows an API key 100 searches a day, so answers are kept for a day (its terms allow up to 30). */
const KEEP_MS = 24 * 60 * 60_000;
const MAX_SEARCHES = 300;
const MAX_VIDEOS = 2_000;
const PER_SEARCH = 15;

export const VIDEO_ID = /^[\w-]{11}$/;

const searchAnswer = z.object({ items: z.array(z.object({ id: z.object({ videoId: z.string().optional() }) })).catch([]) });
const videosAnswer = z.object({
  items: z
    .array(
      z.object({
        id: z.string(),
        snippet: z.object({ title: z.string(), channelTitle: z.string().catch('') }),
        contentDetails: z.object({ duration: z.string().catch('') }).catch({ duration: '' }),
        status: z.object({ embeddable: z.boolean().catch(true) }).catch({ embeddable: true }),
      }),
    )
    .catch([]),
});
const errorAnswer = z.object({ error: z.object({ errors: z.array(z.object({ reason: z.string().catch('') })).catch([]) }) });

/** "PT4M13S" in milliseconds; 0 when it isn't a length (a live stream). */
export function isoDurationMs(text: string): number {
  const m = /^P(?:(\d+)D)?T?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?$/.exec(text);
  if (!m) return 0;
  const [d, h, min, s] = m.slice(1).map((n) => Number(n ?? 0)) as [number, number, number, number];
  return (((d * 24 + h) * 60 + min) * 60 + s) * 1000;
}

const norm = (text: string): string => text.toLowerCase().normalize('NFKC').replace(/\s+/g, ' ').trim();

export class YouTubeKaraoke {
  private readonly searches = new Map<string, { at: number; ids: string[] }>();
  private readonly videos = new Map<string, { at: number; video: YouTubeVideo | null }>();
  private readonly inflight = new Map<string, Promise<YouTubeVideo[]>>();

  constructor(
    private readonly key: string | undefined,
    private readonly fetchFn: typeof fetch = globalThis.fetch,
    private readonly now: () => number = Date.now,
  ) {}

  get on(): boolean {
    return Boolean(this.key);
  }

  /** Videos of a song that may play outside YouTube, best match first. Throws [YouTubeError]. */
  async search(text: string, kind: VideoKind = 'karaoke'): Promise<YouTubeVideo[]> {
    const found = await this.found(text, kind);
    return kind === 'official' ? found.filter((v) => !/\bkaraoke\b/i.test(v.title)) : found;
  }

  private async found(text: string, kind: VideoKind): Promise<YouTubeVideo[]> {
    const wanted = norm(text).slice(0, 100);
    if (!wanted) return [];
    const q = kind === 'official' ? `${wanted.replace(/\bkaraoke\b/g, '').trim()} official music video` : /\bkaraoke\b/.test(wanted) ? wanted : `${wanted} karaoke`;
    const kept = this.searches.get(q);
    if (kept && this.now() - kept.at < KEEP_MS) return this.known(kept.ids);
    const running = this.inflight.get(q);
    if (running) return running;
    const job = this.load(q).finally(() => this.inflight.delete(q));
    this.inflight.set(q, job);
    return job;
  }

  /** One video by id, or null when it's gone or its owner doesn't let it play outside YouTube. Throws [YouTubeError]. */
  async find(id: string): Promise<YouTubeVideo | null> {
    if (!VIDEO_ID.test(id)) return null;
    const kept = this.videos.get(id);
    if (kept && this.now() - kept.at < KEEP_MS) return kept.video;
    await this.read([id]);
    return this.videos.get(id)?.video ?? null;
  }

  private async load(q: string): Promise<YouTubeVideo[]> {
    const found = searchAnswer.parse(
      await this.get('search', { part: 'id', type: 'video', videoEmbeddable: 'true', videoSyndicated: 'true', safeSearch: 'moderate', maxResults: String(PER_SEARCH), q }),
    );
    const ids = [...new Set(found.items.map((i) => i.id.videoId ?? '').filter((id) => VIDEO_ID.test(id)))];
    // The search answer has no lengths, and its titles come HTML-escaped; the video list has both right.
    if (ids.length) await this.read(ids);
    trim(this.searches, MAX_SEARCHES);
    this.searches.set(q, { at: this.now(), ids });
    return this.known(ids);
  }

  private known(ids: string[]): YouTubeVideo[] {
    return ids.map((id) => this.videos.get(id)?.video).filter((v): v is YouTubeVideo => Boolean(v));
  }

  private async read(ids: string[]): Promise<void> {
    const answer = videosAnswer.parse(await this.get('videos', { part: 'snippet,contentDetails,status', id: ids.join(',') }));
    const at = this.now();
    trim(this.videos, MAX_VIDEOS);
    for (const id of ids) {
      const v = answer.items.find((i) => i.id === id);
      const durationMs = v ? isoDurationMs(v.contentDetails.duration) : 0;
      // No length: a live stream, which no turn could finish.
      const video = v && v.status.embeddable && durationMs > 0 ? { id, title: v.snippet.title, channel: v.snippet.channelTitle, durationMs } : null;
      this.videos.delete(id);
      this.videos.set(id, { at, video });
    }
  }

  private async get(what: 'search' | 'videos', query: Record<string, string>): Promise<unknown> {
    if (!this.key) throw new YouTubeError('youtube_off', "YouTube search isn't set up yet (YOUTUBE_API_KEY in the bridge's .env).");
    const url = new URL(`${API}/${what}`);
    for (const [k, v] of Object.entries(query)) url.searchParams.set(k, v);
    let res: Response;
    try {
      // The key goes in a header, so it can't end up in a logged address.
      res = await this.fetchFn(url, { headers: { 'X-Goog-Api-Key': this.key }, signal: AbortSignal.timeout(10_000) });
    } catch {
      throw new YouTubeError('youtube_unavailable', "YouTube isn't answering. Try again in a minute.");
    }
    const body: unknown = await res.json().catch(() => null);
    if (res.ok && body) return body;
    const reasons = errorAnswer.safeParse(body).data?.error.errors.map((e) => e.reason) ?? [];
    if (res.status === 429 || reasons.some((r) => /quota|rateLimit/i.test(r))) {
      throw new YouTubeError('youtube_limit', "Today's YouTube searches are used up. They start again at midnight Pacific time.");
    }
    if (res.status === 400 || res.status === 401 || res.status === 403) {
      throw new YouTubeError('youtube_key', "YouTube turned down the API key. Check YOUTUBE_API_KEY in the bridge's .env, and that YouTube Data API v3 is on for it.");
    }
    throw new YouTubeError('youtube_unavailable', "YouTube isn't answering. Try again in a minute.");
  }
}

/** Makes room for one more by dropping the oldest entries. */
function trim(map: Map<string, unknown>, max: number): void {
  while (map.size >= max) {
    const oldest = map.keys().next().value;
    if (oldest === undefined) return;
    map.delete(oldest);
  }
}
