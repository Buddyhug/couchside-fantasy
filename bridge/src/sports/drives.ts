import { z } from 'zod';
import { SPORTS_LEAGUES, type SportsLeagueId } from './leagues.js';
import { OnDemand } from './ondemand.js';

/**
 * A football game's drives, for the drive chart on a game's page (docs/bridge-api.md,
 * Sports tab). Read from ESPN's public game summary when a TV opens the page and kept
 * briefly, so any number of TVs cost ESPN one read each 15 seconds a game.
 */
export type DriveResult = 'td' | 'fg' | 'missed_fg' | 'punt' | 'turnover' | 'downs' | 'safety' | 'end' | 'other' | 'active';

export type Drive = {
  id: string;
  /** The team with the ball: its abbreviation, as in the scoreboard's. */
  team: string;
  /** Quarter, 1 to 4, 5 for overtime. */
  period: number;
  /** Game clock when it started: "12:41". */
  clock: string;
  /** Yards from the offense's own goal line, 0 to 100 (100 is the other end zone), where it started and where it is or ended. */
  start: number;
  end: number;
  plays: number;
  yards: number;
  /** Time it took: "3:23". */
  time: string;
  result: DriveResult;
  /** ESPN's words for how it ended: "Touchdown", "Punt". */
  label: string;
  scoring: boolean;
};

export type SportsDrives = {
  league: SportsLeagueId;
  game: string;
  /** True while ESPN calls the game in progress. */
  live: boolean;
  /** Oldest first. The last one is the one on the field while `live`. */
  drives: Drive[];
  updatedAt: string;
};

const num = z.number().optional().catch(undefined);
const text = z.string().optional().catch(undefined);

const spot = z
  .object({
    text: text,
    possessionText: text,
    yardLine: num,
    period: z.object({ number: num }).optional().catch(undefined),
    clock: z.object({ displayValue: text }).optional().catch(undefined),
  })
  .optional()
  .catch(undefined);

const drive = z.object({
  id: z.union([z.string(), z.number()]).transform(String),
  description: text,
  team: z.object({ abbreviation: text }).optional().catch(undefined),
  start: spot,
  end: spot,
  timeElapsed: z.object({ displayValue: text }).optional().catch(undefined),
  yards: num,
  isScore: z.boolean().optional().catch(undefined),
  offensivePlays: num,
  result: text,
  displayResult: text,
  plays: z
    .array(z.object({ end: spot }).catch({}))
    .optional()
    .catch(undefined),
});

type RawDrive = z.infer<typeof drive>;

const body = z.object({
  drives: z
    .object({ previous: z.array(z.unknown()).optional().catch(undefined), current: z.unknown().optional() })
    .optional()
    .catch(undefined),
  header: z
    .object({ competitions: z.array(z.object({ status: z.object({ type: z.object({ state: text }).optional().catch(undefined) }).optional().catch(undefined) })).optional().catch(undefined) })
    .optional()
    .catch(undefined),
});

/** "NE 35" is 35 yards from New England's goal line, "KC 18" for New England 82; a bare "50" is midfield. Null when it isn't a spot. */
export function ownYards(spotText: string | undefined, team: string): number | null {
  const m = /^\s*(?:([A-Za-z]{2,4})\s+)?(\d{1,2})\s*$/.exec(spotText ?? '');
  if (!m) return null;
  const n = Number(m[2]);
  if (n > 50 && !m[1]) return null;
  if (!m[1] || m[1].toUpperCase() === team.toUpperCase()) return n;
  return 100 - n;
}

function resultOf(raw: RawDrive, last: boolean): { result: DriveResult; label: string } {
  const code = `${raw.result ?? ''} ${raw.displayResult ?? ''}`.toLowerCase();
  const label = raw.displayResult?.trim() || raw.result?.trim() || '';
  if (!code.trim()) return { result: last ? 'active' : 'other', label: last ? 'On the field' : '' };
  if (/missed/.test(code)) return { result: 'missed_fg', label };
  if (/\b(td|touchdown)\b/.test(code)) return { result: 'td', label };
  if (/\b(fg|field goal)\b/.test(code)) return { result: 'fg', label };
  if (/\b(sf|safety)\b/.test(code)) return { result: 'safety', label };
  if (/punt/.test(code)) return { result: 'punt', label };
  if (/downs/.test(code)) return { result: 'downs', label };
  if (/int|fumble|turnover/.test(code)) return { result: 'turnover', label };
  if (/end of|half|game/.test(code)) return { result: 'end', label };
  return { result: 'other', label };
}

const clamp = (n: number): number => Math.min(100, Math.max(0, n));

/** ESPN's `summary` answer as the chart wants it. Throws when it has no drives (a game that hasn't started has none). */
export function normalizeDrives(raw: unknown, league: SportsLeagueId, game: string): Omit<SportsDrives, 'updatedAt'> {
  const parsed = body.safeParse(raw);
  if (!parsed.success) throw new Error("ESPN's summary isn't in a shape the bridge knows");
  const list: unknown[] = [...(parsed.data.drives?.previous ?? [])];
  if (parsed.data.drives?.current) list.push(parsed.data.drives.current);

  const seen = new Set<string>();
  const drives: Drive[] = [];
  list.forEach((item, i) => {
    const d = drive.safeParse(item);
    if (!d.success || seen.has(d.data.id)) return;
    seen.add(d.data.id);
    const x = d.data;
    const team = x.team?.abbreviation;
    if (!team) return;
    const last = i === list.length - 1 && parsed.data.header?.competitions?.[0]?.status?.type?.state === 'in';
    const { result, label } = resultOf(x, last);
    const lastPlayEnd = x.plays?.at(-1)?.end;
    const from = ownYards(x.start?.text, team) ?? (x.start?.yardLine !== undefined ? clamp(x.start.yardLine) : null);
    let to = ownYards(x.end?.text, team) ?? ownYards(lastPlayEnd?.possessionText, team);
    if (to === null && x.end?.yardLine !== undefined) to = clamp(x.end.yardLine);
    if (result === 'td') to = 100;
    if (from === null) return;
    drives.push({
      id: x.id,
      team,
      period: x.start?.period?.number ?? 1,
      clock: x.start?.clock?.displayValue ?? '',
      start: from,
      end: to ?? from,
      plays: x.offensivePlays ?? x.plays?.length ?? 0,
      yards: x.yards ?? 0,
      time: x.timeElapsed?.displayValue ?? '',
      result,
      label,
      scoring: x.isScore ?? (result === 'td' || result === 'fg' || result === 'safety'),
    });
  });
  if (drives.length === 0) throw new Error("ESPN's summary has no drives");
  const live = parsed.data.header?.competitions?.[0]?.status?.type?.state === 'in';
  return { league, game, live, drives };
}

export function summaryUrl(league: SportsLeagueId, game: string): string {
  return `https://site.api.espn.com/apis/site/v2/sports/${SPORTS_LEAGUES[league].espnPath}/summary?event=${encodeURIComponent(game)}`;
}

const LIVE_MS = 15_000;
const KEPT_MS = 10 * 60_000;

/** Drives of the games TVs open, each read from ESPN at most every 15 seconds while the game's on. */
export class DriveBook {
  readonly #book: OnDemand<Omit<SportsDrives, 'updatedAt'>>;

  constructor(options: { fetch?: typeof fetch; now?: () => number; timeoutMs?: number } = {}) {
    const ask = options.fetch ?? fetch;
    this.#book = new OnDemand({
      freshMs: (v) => (v.live ? LIVE_MS : KEPT_MS),
      ...(options.now ? { now: options.now } : {}),
      read: async (key) => {
        const [league, game] = key.split(':') as [SportsLeagueId, string];
        const res = await ask(summaryUrl(league, game), { signal: AbortSignal.timeout(options.timeoutMs ?? 8000) });
        if (!res.ok) throw new Error(`ESPN's ${league} summary answered HTTP ${res.status}`);
        return normalizeDrives(await res.json(), league, game);
      },
    });
  }

  async read(league: SportsLeagueId, game: string): Promise<SportsDrives> {
    const { value, at } = await this.#book.get(`${league}:${game}`);
    return { ...value, updatedAt: new Date(at).toISOString() };
  }
}

/** A game id from ESPN is digits; nothing else is passed on to ESPN. */
export const isGameId = (value: unknown): value is string => typeof value === 'string' && /^\d{1,12}$/.test(value);
