/**
 * Ties channels without a usable guide id to the XMLTV guide by name (port plan feature 1,
 * after StreamForge's waterfall auto-mapper). The matcher only looks at channels whose
 * guideId is in the guide, so a playlist that leaves out tvg-id, or spells it differently
 * from the guide, would otherwise never carry a game.
 *
 * A channel that already has a guide id in the guide is left alone. The rest try, in order:
 *   1. its guide id, ignoring letter case ("ESPN.us" for "espn.us")
 *   2. its name, tidied, against each guide channel's display names, tidied
 *   3. a close name: 0.85 or more of the letter pairs shared (Dice), with the same numbers
 *      and the same east/west feed, and clearly ahead of the next closest
 * A name two guide channels share is ambiguous, so it ties to neither: tuning the wrong
 * channel is worse than not finding one.
 */
import type { GuideChannel, GuideIdBy } from './types.js';

/** A guide channel, as readXmltv lists it: its id and display names. */
export type GuideChannelNames = { id: string; names: readonly string[] };

export type AutomapResult = {
  /** The channels, in the same order, with the guide ids found filled in. */
  channels: GuideChannel[];
  /** Each channel that got a guide id here. */
  tied: { channelId: string; guideId: string; by: GuideIdBy }[];
};

/** Whether a value read back from a recording is a guide channel with its names. */
export function isGuideChannelNames(value: unknown): value is GuideChannelNames {
  if (typeof value !== 'object' || value === null) return false;
  const v = value as Record<string, unknown>;
  return typeof v.id === 'string' && Array.isArray(v.names) && v.names.every((n) => typeof n === 'string');
}

/** A close name has to share this much of its letter pairs with the guide's. */
export const SIMILAR_AT = 0.85;
/** …and beat the next closest guide channel by this much. */
const CLEAR_LEAD = 0.05;

/** Country tags providers put before a name: "US:", "USA |", "UK -". */
const COUNTRY = /^\s*(?:(?:US|USA|UK|CA|CAN|AU|NZ|IE|MX|LAT|EN)\s*[|:\-–]\s*)+/i;
/** What says how a stream is sent, not which channel it is. */
const QUALITY = /\b(?:UHD|FHD|HD|SD|4K|8K|HEVC|H\.?26[45]|RAW|[56]0\s?FPS|1080[pi]?|720p|VIP|BACKUP|ALT|LOW)\b/gi;
const BRACKETED = /[[({][^\])}]*[\])}]/g;
const FEEDS = new Set(['east', 'west', 'pacific', 'mountain', 'central']);

/** A channel name tidied for comparing: no country tag, quality, brackets or punctuation, lower case. */
export function tidyChannelName(name: string): string {
  const tidy = name
    .replace(COUNTRY, '')
    .replace(BRACKETED, ' ')
    .replace(QUALITY, ' ')
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(/[^\p{L}\p{N}]+/gu, ' ')
    .trim();
  return tidy || name.trim().toLowerCase();
}

/** The share of letter pairs two names have in common (Dice-Sørensen), spaces left out: 0 to 1. */
export function nameSimilarity(a: string, b: string): number {
  const pa = pairs(a.replace(/\s+/g, ''));
  const pb = pairs(b.replace(/\s+/g, ''));
  if (pa.length === 0 || pb.length === 0) return a.replace(/\s+/g, '') === b.replace(/\s+/g, '') ? 1 : 0;
  const counts = new Map<string, number>();
  for (const p of pa) counts.set(p, (counts.get(p) ?? 0) + 1);
  let shared = 0;
  for (const p of pb) {
    const left = counts.get(p) ?? 0;
    if (left > 0) {
      shared++;
      counts.set(p, left - 1);
    }
  }
  return (2 * shared) / (pa.length + pb.length);
}

function pairs(s: string): string[] {
  const out: string[] = [];
  for (let i = 0; i < s.length - 1; i++) out.push(s.slice(i, i + 2));
  return out;
}

/** What has to agree for two names to be the same channel: their numbers and their feed. */
function marks(tidy: string): string {
  const words = tidy.split(' ');
  const numbers = words.filter((w) => /\d/.test(w)).flatMap((w) => w.match(/\d+/g) ?? []);
  const feeds = words.filter((w) => FEEDS.has(w));
  return `${numbers.join(',')}|${feeds.sort().join(',')}`;
}

/**
 * Fills in guide ids for the channels that lack one the guide knows, from the guide's
 * channels (only those with kept programs need to be given). Never changes a guide id
 * the guide already has.
 */
export function automapGuideIds(channels: readonly GuideChannel[], guide: readonly GuideChannelNames[]): AutomapResult {
  const ids = new Set(guide.map((g) => g.id));
  if (ids.size === 0) return { channels: [...channels], tied: [] };

  const byLowerId = new Map<string, string | null>();
  for (const id of ids) {
    const key = id.toLowerCase();
    byLowerId.set(key, byLowerId.has(key) ? null : id);
  }

  // Grouped by marks: a close name is only looked for among the ones that agree on them.
  const known = new Map<string, Known[]>();
  const byCompact = new Map<string, Set<string>>();
  for (const g of guide) {
    for (const name of g.names) {
      const tidy = tidyChannelName(name);
      const compact = tidy.replace(/\s+/g, '');
      if (!compact) continue;
      const key = marks(tidy);
      const group = known.get(key);
      const entry = { id: g.id, compact };
      if (group) group.push(entry);
      else known.set(key, [entry]);
      const set = byCompact.get(compact) ?? new Set<string>();
      set.add(g.id);
      byCompact.set(compact, set);
    }
  }

  const tied: AutomapResult['tied'] = [];
  const out = channels.map((channel) => {
    if (channel.guideId && ids.has(channel.guideId)) return channel;
    const found = findGuideId(channel, byLowerId, byCompact, known);
    if (!found) return channel;
    tied.push({ channelId: channel.id, guideId: found.guideId, by: found.by });
    return { ...channel, guideId: found.guideId, guideIdBy: found.by };
  });
  return { channels: out, tied };
}

/** A guide channel's name as close names are compared: tidied, without spaces. */
type Known = { id: string; compact: string };

/** The most nameSimilarity could give two names (without spaces) of these lengths. */
function mostSimilar(a: string, b: string): number {
  const pa = a.length - 1;
  const pb = b.length - 1;
  // Too short to have letter pairs: nameSimilarity compares those whole.
  if (pa <= 0 || pb <= 0) return 1;
  return (2 * Math.min(pa, pb)) / (pa + pb);
}

function findGuideId(
  channel: GuideChannel,
  byLowerId: Map<string, string | null>,
  byCompact: Map<string, Set<string>>,
  known: ReadonlyMap<string, readonly Known[]>,
): { guideId: string; by: GuideIdBy } | undefined {
  if (channel.guideId) {
    const id = byLowerId.get(channel.guideId.toLowerCase());
    if (id) return { guideId: id, by: 'id-case' };
  }

  const tidy = tidyChannelName(channel.name);
  const compact = tidy.replace(/\s+/g, '');
  if (!compact) return undefined;
  const exact = byCompact.get(compact);
  if (exact) return exact.size === 1 ? { guideId: [...exact][0]!, by: 'name' } : undefined;

  // The best score per guide channel, among names whose numbers and feed agree.
  const best = new Map<string, number>();
  for (const k of known.get(marks(tidy)) ?? []) {
    // Names of very different lengths can't be close enough to win, or to make the winner unclear.
    if (mostSimilar(compact, k.compact) < SIMILAR_AT - CLEAR_LEAD) continue;
    const score = nameSimilarity(compact, k.compact);
    if (score > (best.get(k.id) ?? 0)) best.set(k.id, score);
  }
  const ranked = [...best.entries()].sort((a, b) => b[1] - a[1]);
  const [first, second] = ranked;
  if (!first || first[1] < SIMILAR_AT) return undefined;
  if (second && first[1] - second[1] < CLEAR_LEAD) return undefined;
  return { guideId: first[0], by: 'similar-name' };
}
