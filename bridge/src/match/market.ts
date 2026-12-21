/**
 * The home market (port plan feature 5, after StreamForge's US region presets). An IPTV
 * provider can carry a game on the CBS or FOX station of dozens of cities. When several of
 * a game's channels come from one source, the ones from your own market come first: they
 * have your local ads, and your local blackouts already allow them.
 *
 * HOME_MARKET in .env is a preset's id ("new-york"), "none", or your own comma-separated
 * list of words and call signs ("Hartford, WFSB, WTNH").
 */

export type HomeMarket = {
  /** For people: "New York". */
  label: string;
  /** Whether a channel's name or group says it's from this market. */
  test(text: string): boolean;
};

type Preset = { label: string; places: string[]; callSigns: string[] };

/**
 * Markets by Nielsen area, with the places and over-the-air call signs channel names use.
 * Call signs are matched in capitals only; places in any case.
 */
export const MARKET_PRESETS: Readonly<Record<string, Preset>> = {
  // The New York tri-state area: New York City, Long Island, the Hudson Valley, north and central New Jersey and Fairfield County, Connecticut.
  'new-york': {
    label: 'New York',
    places: ['New York', 'NYC', 'NY', 'Manhattan', 'Brooklyn', 'Long Island', 'Newark', 'Tri-State'],
    callSigns: ['WCBS', 'WNBC', 'WNYW', 'WABC', 'WPIX', 'WWOR', 'WNET', 'WLIW', 'WNJU', 'WXTV', 'WLNY', 'WMBC', 'WNJN', 'WFUT', 'WPXN', 'WRNN', 'SNY', 'MSG', 'YES'],
  },
};

/** The market .env doesn't name one: David's (port plan, Dec 21). */
export const DEFAULT_MARKET = 'new-york';

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/** What HOME_MARKET's value says is wrong with it, or undefined when it's fine. */
export function homeMarketProblem(value: string): string | undefined {
  const words = value.split(',').map((w) => w.trim());
  if (words.length === 1 && (value.trim().toLowerCase() === 'none' || MARKET_PRESETS[value.trim().toLowerCase()])) return undefined;
  if (words.some((w) => w.length === 0)) return 'has an empty word between commas';
  if (words.some((w) => w.length > 40)) return 'has a word longer than 40 characters';
  if (words.length > 40) return 'has more than 40 words';
  return undefined;
}

/** The home market HOME_MARKET names. Undefined for "none". */
export function homeMarket(value: string | undefined): HomeMarket | undefined {
  const raw = (value ?? DEFAULT_MARKET).trim();
  if (raw.toLowerCase() === 'none') return undefined;
  const preset = MARKET_PRESETS[raw.toLowerCase()];
  if (preset) return marketOf(preset.label, preset.places, preset.callSigns);
  const words = raw.split(',').map((w) => w.trim()).filter(Boolean);
  if (words.length === 0) return undefined;
  // Your own words: ones in capitals, such as WFSB, are matched in capitals only.
  const callSigns = words.filter((w) => /^[A-Z0-9-]+$/.test(w));
  const places = words.filter((w) => !callSigns.includes(w));
  return marketOf(words.join(', '), places, callSigns);
}

function marketOf(label: string, places: string[], callSigns: string[]): HomeMarket {
  const patterns: RegExp[] = [];
  // "NY" in capitals only, like a call sign: "ny" turns up inside too many words.
  const shortPlaces = places.filter((p) => /^[A-Z]{2,3}$/.test(p));
  const longPlaces = places.filter((p) => !shortPlaces.includes(p));
  if (longPlaces.length > 0) patterns.push(new RegExp(`(?<![\\p{L}\\p{N}])(?:${longPlaces.map(escape).join('|')})(?![\\p{L}\\p{N}])`, 'iu'));
  const exact = [...shortPlaces, ...callSigns];
  if (exact.length > 0) patterns.push(new RegExp(`(?<![\\p{L}\\p{N}])(?:${exact.map(escape).join('|')})(?:-(?:TV|DT|HD))?(?![\\p{L}\\p{N}])`, 'u'));
  return { label, test: (text) => patterns.some((p) => p.test(text)) };
}
