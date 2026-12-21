import { z } from 'zod';
import { SPORTS_LEAGUES, type SportsLeagueId } from './leagues.js';
import { OnDemand } from './ondemand.js';

/** A league's standings as a TV shows them: tables ready to print (docs/bridge-api.md, Sports tab). */
export type SportsStandings = {
  league: SportsLeagueId;
  label: string;
  /** "2026-27", when ESPN says. */
  season?: string;
  groups: StandingsGroup[];
  updatedAt: string;
};
export type StandingsGroup = {
  /** "AFC East", "Eastern Conference". */
  name: string;
  /** Column headings: "W", "L", "PCT". Every row has as many cells. */
  columns: string[];
  /** Best first. */
  rows: StandingsRow[];
};
export type StandingsRow = { id: string; abbr: string; name: string; cells: string[] };

/** A heading and the stat types (ESPN's `type`) that fill it, the first a row has. */
type Column = readonly [heading: string, ...types: string[]];

const W: Column = ['W', 'wins'];
const L: Column = ['L', 'losses'];
const PCT: Column = ['PCT', 'winpercent'];
const STREAK: Column = ['STRK', 'streak'];
const LAST_TEN: Column = ['L10', 'lasttengames'];
const COLLEGE: readonly Column[] = [['CONF', 'vsconf'], ['OVERALL', 'total'], STREAK];
const SOCCER: readonly Column[] = [['GP', 'gamesplayed'], W, ['D', 'ties'], L, ['GD', 'pointdifferential'], ['PTS', 'points']];

const COLUMNS: Record<SportsLeagueId, readonly Column[]> = {
  nfl: [W, L, ['T', 'ties'], PCT, ['DIFF', 'pointdifferential'], STREAK],
  nba: [W, L, PCT, ['GB', 'gamesbehind'], LAST_TEN, STREAK],
  nhl: [['GP', 'gamesplayed'], W, L, ['OTL', 'otlosses', 'overtimelosses'], ['PTS', 'points'], LAST_TEN, STREAK],
  mlb: [W, L, PCT, ['GB', 'divisiongamesbehind', 'gamesbehind'], LAST_TEN, STREAK],
  ncaaf: COLLEGE,
  ncaab: COLLEGE,
  epl: SOCCER,
  mls: SOCCER,
  ucl: SOCCER,
};

/** Leagues whose tables are by division. ESPN gives conferences unless asked for this level. */
const BY_DIVISION: ReadonlySet<SportsLeagueId> = new Set(['nfl', 'nhl', 'mlb']);

export function standingsUrl(league: SportsLeagueId): string {
  const url = `https://site.api.espn.com/apis/v2/sports/${SPORTS_LEAGUES[league].espnPath}/standings`;
  return BY_DIVISION.has(league) ? `${url}?level=3` : url;
}

const stat = z.object({
  type: z.string(),
  value: z.number().optional().catch(undefined),
  displayValue: z.string().optional().catch(undefined),
  summary: z.string().optional().catch(undefined),
});

const entry = z.object({
  team: z.object({
    id: z.string(),
    abbreviation: z.string().optional(),
    displayName: z.string().optional(),
    shortDisplayName: z.string().optional(),
    name: z.string().optional(),
  }),
  stats: z.array(z.unknown()).transform((list) => list.flatMap((raw) => stat.safeParse(raw).data ?? [])),
});

type Node = { name?: string | undefined; standings?: { entries: unknown[]; seasonDisplayName?: string | undefined } | undefined; children?: Node[] | undefined };
const node: z.ZodType<Node> = z.lazy(() =>
  z.object({
    name: z.string().optional().catch(undefined),
    standings: z
      .object({ entries: z.array(z.unknown()), seasonDisplayName: z.string().optional().catch(undefined) })
      .optional()
      .catch(undefined),
    children: z.array(node).optional().catch(undefined),
  }),
);

/** Reads ESPN's standings: a tree of conferences and divisions, with a table at each end. Throws when it has none. */
export function normalizeStandings(body: unknown, league: SportsLeagueId): Omit<SportsStandings, 'updatedAt'> {
  const root = node.safeParse(body);
  const groups: StandingsGroup[] = [];
  let season: string | undefined;
  const visit = (n: Node): void => {
    const group = n.standings && tableOf(n.name ?? '', n.standings.entries, league);
    if (group) {
      groups.push(group);
      // Soccer's reads "2026-27 English Premier League".
      season ??= /^\d{4}(-\d{2,4})?/.exec(n.standings?.seasonDisplayName ?? '')?.[0];
    }
    for (const child of n.children ?? []) visit(child);
  };
  if (root.success) visit(root.data);
  if (groups.length === 0) throw new Error(`ESPN's ${league} standings: the answer has no tables`);
  return { league, label: SPORTS_LEAGUES[league].label, ...(season ? { season } : {}), groups };
}

function tableOf(name: string, entries: unknown[], league: SportsLeagueId): StandingsGroup | undefined {
  const columns = COLUMNS[league];
  const rows = entries.flatMap((raw) => {
    const parsed = entry.safeParse(raw);
    if (!parsed.success) return [];
    const { team, stats } = parsed.data;
    const by = new Map(stats.map((s) => [s.type, s]));
    const place = by.get('rank')?.value ?? by.get('playoffseed')?.value;
    const teamName = team.shortDisplayName ?? team.name ?? team.displayName ?? team.abbreviation;
    if (!teamName) return [];
    const row: StandingsRow = {
      id: team.id,
      abbr: team.abbreviation ?? teamName,
      name: teamName,
      cells: columns.map(([, ...types]) => {
        const found = types.map((t) => by.get(t)).find(Boolean);
        // Hockey's records end in the points they earned: "5-3-2, 0 PTS".
        return (found?.displayValue ?? found?.summary)?.split(',')[0]?.trim() || '–';
      }),
    };
    // ESPN lists some tables worst first. Seeds agree with the order inside a division; 0 is none yet.
    return [{ row, place: place !== undefined && place > 0 ? place : Infinity }];
  });
  if (rows.length === 0) return undefined;
  rows.sort((a, b) => (a.place === b.place ? 0 : a.place - b.place));
  // A place in a whole-season soccer table is named for its season: the league says enough.
  return { name: name.replace(/^\d{4}(-\d{2,4})? /, ''), columns: columns.map(([heading]) => heading), rows: rows.map((r) => r.row) };
}

const FRESH_MS = 15 * 60_000;

/** Every league's standings, read from ESPN when a TV opens them and kept for 15 minutes. */
export class StandingsBook {
  readonly #book: OnDemand<Omit<SportsStandings, 'updatedAt'>>;

  constructor(options: { fetch?: typeof fetch; now?: () => number; timeoutMs?: number } = {}) {
    const ask = options.fetch ?? fetch;
    this.#book = new OnDemand({
      freshMs: () => FRESH_MS,
      ...(options.now ? { now: options.now } : {}),
      read: async (key) => {
        const league = key as SportsLeagueId;
        const res = await ask(standingsUrl(league), { signal: AbortSignal.timeout(options.timeoutMs ?? 8000) });
        if (!res.ok) throw new Error(`ESPN's ${league} standings answered HTTP ${res.status}`);
        return normalizeStandings(await res.json(), league);
      },
    });
  }

  async read(league: SportsLeagueId): Promise<SportsStandings> {
    const { value, at } = await this.#book.get(league);
    return { ...value, updatedAt: new Date(at).toISOString() };
  }
}
