import { SaxesParser } from 'saxes';
import { OnDemand } from './ondemand.js';

/** Who the Colombia page has a feed for. */
export type FeedAbout = 'colombia' | 'rios';

/** A headline or a clip, for the TV to list. Every word of it is someone else's: show it as plain text. */
export type FeedItem = {
  kind: 'news' | 'video';
  title: string;
  /** The paper or channel it's from. */
  source: string;
  /** The story or the video, https. */
  url: string;
  /** ISO-8601 UTC. */
  at: string;
  image?: string;
  /** A line or two of the story, when its feed gives one. */
  summary?: string;
  /** YouTube's, on a video. */
  videoId?: string;
};

/** `GET /sports/feed`'s answer (docs/bridge-api.md), newest first. */
export type TeamFeed = { about: FeedAbout; items: FeedItem[] };

type Source = {
  url: string;
  /** The name to show, when the items don't say their own. */
  name?: string;
  /** Whose stories it's looked through for. */
  for: FeedAbout[];
  /** The titles wanted from it, without capitals or accents, when that isn't the ones that name them ([NAMES]). */
  wanted?: RegExp;
};

const googleNews = (query: string) => `https://news.google.com/rss/search?q=${encodeURIComponent(query)}&hl=es-419&gl=CO&ceid=CO:es-419`;
const youTube = (channel: string) => `https://www.youtube.com/feeds/videos.xml?channel_id=${channel}`;

/** "Highlights", which Al Ittihad's match videos start with. The rest of its channel is training and press. */
const HIGHLIGHTS = /^\s*ملخص/;
const ANY = /(?:)/;

/** Public feeds, no key needed. YouTube's are the federation's, Gol Caracol's and Al Ittihad's own channels. */
const SOURCES: Source[] = [
  { url: googleNews('"Richard Ríos" when:30d'), for: ['rios'], wanted: ANY },
  { url: googleNews('"Selección Colombia" when:14d'), for: ['colombia'], wanted: ANY },
  { url: 'https://www.eltiempo.com/rss/deportes_futbol-colombiano.xml', name: 'El Tiempo', for: ['colombia', 'rios'] },
  { url: 'https://www.eltiempo.com/rss/deportes.xml', name: 'El Tiempo', for: ['colombia', 'rios'] },
  { url: 'https://www.semana.com/arc/outboundfeeds/rss/category/deportes/?outputType=xml', name: 'Semana', for: ['colombia', 'rios'] },
  { url: 'https://feeds.as.com/mrss-s/pages/as/site/colombia.as.com/portada', name: 'AS Colombia', for: ['colombia', 'rios'] },
  // Every national team's training, goals and interviews. The league's VAR recordings are left out.
  { url: youTube('UCWJUHRU372aTQtH3-8K0TNA'), for: ['colombia'], wanted: /^(?!.*\bvar\b)/ },
  { url: youTube('UCivJETAP4VD7rXRgjdpVwNw'), for: ['rios'], wanted: /^resumen del partido/ },
  { url: youTube('UCXXOzmyYvDtaijm5i303Tng'), for: ['colombia', 'rios'] },
];

/** No capitals or accents, so "Ríos" and "RIOS" are the same. */
const plain = (text: string): string => text.toLowerCase().normalize('NFKD').replace(/\p{M}+/gu, '');

const NAMES: Record<FeedAbout, RegExp> = {
  colombia: /\bseleccion (?:de )?colombia\b|\bseleccion colombiana\b|\btricolor\b|\bnestor lorenzo\b/,
  rios: /\brichard rios\b/,
};

const FRESH_MS = 15 * 60_000;
const KEEP_DAYS = 45;
const MOST = 20;
/** Papers write several stories an hour, so clips are kept a place among them. */
const MOST_VIDEOS = 6;
const MAX_SUMMARY = 280;
const MAX_ITEMS = 200;

/** Reads the feeds when a TV opens the page, and keeps each a quarter of an hour. */
export class TeamFeeds {
  readonly #book: OnDemand<FeedItem[]>;
  readonly #fetch: typeof fetch;
  readonly #now: () => number;

  constructor(options: { fetch?: typeof fetch; now?: () => number } = {}) {
    this.#fetch = options.fetch ?? fetch;
    this.#now = options.now ?? Date.now;
    this.#book = new OnDemand({ now: this.#now, freshMs: () => FRESH_MS, read: (url) => this.#read(url) });
  }

  /** What's new about them. One source down leaves the others; throws when none answers. */
  async read(about: FeedAbout): Promise<TeamFeed> {
    const sources = SOURCES.filter((s) => s.for.includes(about));
    const answers = await Promise.allSettled(sources.map((s) => this.#book.get(s.url)));
    if (answers.every((a) => a.status === 'rejected')) throw new Error('no feed answered');
    const since = this.#now() - KEEP_DAYS * 24 * 60 * 60_000;
    const found = answers.flatMap((a, i) => {
      if (a.status === 'rejected') return [];
      const { wanted = NAMES[about], name } = sources[i]!;
      return a.value.value
        .filter((item) => wanted.test(plain(`${item.title} ${item.summary ?? ''}`)))
        .map((item) => (item.source ? item : { ...item, source: name ?? '' }));
    });
    const newest = distinct(found)
      .filter((item) => Date.parse(item.at) >= since && Date.parse(item.at) <= this.#now() + 60 * 60_000)
      .sort((a, b) => Date.parse(b.at) - Date.parse(a.at));
    const videos = newest.filter((i) => i.kind === 'video').slice(0, MOST_VIDEOS);
    const news = newest.filter((i) => i.kind === 'news').slice(0, MOST - videos.length);
    return { about, items: [...videos, ...news].sort((a, b) => Date.parse(b.at) - Date.parse(a.at)) };
  }

  async #read(url: string): Promise<FeedItem[]> {
    const res = await this.#fetch(url, { signal: AbortSignal.timeout(6000) });
    if (!res.ok) throw new Error(`${new URL(url).hostname} answered HTTP ${res.status}`);
    return readFeed(await res.text());
  }
}

/** The same story once: Google News lists what the papers' own feeds have, but only theirs come with a picture. */
function distinct(items: FeedItem[]): FeedItem[] {
  const kept = new Map<string, FeedItem>();
  for (const item of items) {
    const key = item.videoId ?? plain(item.title).replace(/[^a-z0-9]+/g, ' ').trim();
    const other = kept.get(key);
    if (!other || (!other.image && item.image)) kept.set(key, item);
  }
  return [...kept.values()];
}

/** An RSS feed's items, or a YouTube channel's videos. Ones with no title, link or date are left out. */
export function readFeed(xml: string): FeedItem[] {
  const items: FeedItem[] = [];
  const parser = new SaxesParser({ position: false, fragment: true });
  const stack: string[] = [];
  let draft: { fields: Map<string, string>; image?: string; link?: string } | undefined;
  let text = '';
  // Papers' feeds have small mistakes in them: read past those, and keep what came through.
  parser.on('error', () => undefined);
  parser.on('opentag', (tag) => {
    const attributes = tag.attributes as Record<string, string>;
    stack.push(tag.name);
    text = '';
    if (tag.name === 'item' || tag.name === 'entry') draft = { fields: new Map() };
    if (!draft) return;
    const url = attributes.url ?? '';
    const picture = tag.name === 'media:thumbnail' || (/^(?:enclosure|media:content)$/.test(tag.name) && /^image\//.test(attributes.type ?? ''));
    if (picture && !draft.image && isHttps(url)) draft.image = url;
    if (tag.name === 'link' && attributes.href && (attributes.rel ?? 'alternate') === 'alternate') draft.link = attributes.href;
  });
  const more = (part: string) => {
    // A story's whole text isn't wanted.
    if (draft && text.length < 4000) text += part;
  };
  parser.on('text', more);
  parser.on('cdata', more);
  parser.on('closetag', (tag) => {
    stack.pop();
    if (!draft) return;
    if (tag.name === 'item' || tag.name === 'entry') {
      const item = itemOf(draft);
      if (item && items.length < MAX_ITEMS) items.push(item);
      draft = undefined;
    } else if (!draft.fields.has(tag.name) && (stack.at(-1) === 'item' || stack.at(-1) === 'entry' || stack.at(-1) === 'author')) {
      draft.fields.set(tag.name, text.trim());
    }
    text = '';
  });
  parser.write(xml.replace(/^\uFEFF?\s*<\?xml[^>]*\?>/, '')).close();
  return items;
}

function itemOf({ fields, image, link }: { fields: Map<string, string>; image?: string; link?: string }): FeedItem | undefined {
  const videoId = fields.get('yt:videoId');
  const at = Date.parse(fields.get('pubDate') ?? fields.get('published') ?? '');
  const url = link ?? fields.get('link') ?? '';
  const source = words(fields.get('source') ?? (videoId ? fields.get('name') : undefined) ?? '');
  let title = words(fields.get('title') ?? '');
  // Google News puts the paper's name after the headline.
  if (source && title.endsWith(` - ${source}`)) title = title.slice(0, -source.length - 3).trim();
  if (!title || !isHttps(url) || !Number.isFinite(at) || (videoId !== undefined && !/^[\w-]{11}$/.test(videoId))) return undefined;
  const base = { title, source, url, at: new Date(at).toISOString(), ...(image ? { image } : {}) };
  // Al Ittihad's titles are in Arabic, on a page in Spanish.
  if (videoId) return { kind: 'video', ...base, ...(HIGHLIGHTS.test(title) ? { title: `Resumen del partido · ${source}` } : {}), videoId };
  const blurb = words(fields.get('description') ?? '');
  // Google's is only the headline again.
  const summary = plain(blurb).startsWith(plain(title)) ? '' : blurb;
  return { kind: 'news', ...base, ...(summary ? { summary: summary.length > MAX_SUMMARY ? `${summary.slice(0, MAX_SUMMARY).trimEnd()}…` : summary } : {}) };
}

const isHttps = (url: string): boolean => /^https:\/\/\S+$/.test(url);

const ENTITIES: Record<string, string> = { amp: '&', lt: '<', gt: '>', quot: '"', apos: "'", nbsp: ' ', ntilde: 'ñ', aacute: 'á', eacute: 'é', iacute: 'í', oacute: 'ó', uacute: 'ú' };

/** Plain text out of a feed's HTML. */
function words(html: string): string {
  return html
    .replace(/<[^>]*>/g, ' ')
    .replace(/&(?:#(\d{1,7})|#x([\da-f]{1,6})|(\w+));/gi, (whole, dec?: string, hex?: string, name?: string) => {
      if (name) return ENTITIES[name.toLowerCase()] ?? whole;
      const code = dec ? Number(dec) : parseInt(hex!, 16);
      return code > 31 && code <= 0x10ffff ? String.fromCodePoint(code) : ' ';
    })
    .replace(/\s+/g, ' ')
    .trim();
}
