import type { Fetch } from '../yahoo/oauth.js';
import type { ProjectionRequest, ProjectionSource } from './types.js';

export const SLEEPER_PROJECTIONS_URL = 'https://api.sleeper.com/projections/nfl';

export type SleeperProjectionEntry = {
  player_id?: string;
  player?: {
    first_name?: string;
    last_name?: string;
    position?: string;
    team?: string | null;
  };
  /**
   * Projected stats under Sleeper's stat names (`pass_yd`, `rec`, `rush_td`, `pts_allow_28_34`…),
   * the same names a Sleeper league's `scoring_settings` use, plus Sleeper's own totals
   * for the three common formats (`pts_std`, `pts_half_ppr`, `pts_ppr`).
   */
  stats?: {
    pts_std?: number;
    pts_half_ppr?: number;
    pts_ppr?: number;
    rec?: number;
    [stat: string]: number | undefined;
  };
};

export type SleeperProjectionOptions = {
  fetch?: Fetch;
  baseUrl?: string;
  /** How long a fetched week's projections stay cached (default 30 minutes). */
  cacheTtlMs?: number;
  now?: () => number;
};

type CachedWeek = {
  fetchedAt: number;
  byId: Map<string, SleeperProjectionEntry>;
  byNameTeamPos: Map<string, SleeperProjectionEntry>;
  byNamePos: Map<string, SleeperProjectionEntry>;
  byDefTeam: Map<string, SleeperProjectionEntry>;
};

const DEFAULT_CACHE_TTL_MS = 30 * 60_000;
const SUFFIX_RE = /\b(?:jr\.?|sr\.?|ii|iii|iv|v)\b/gi;
const NON_ALNUM_RE = /[^a-z0-9]+/g;

/**
 * Public, read-only weekly NFL player projection source backed by Sleeper's
 * projections endpoint (HANDOFF §10, question 7).
 *
 * Works for both Sleeper leagues (direct `sleeper.p.<id>` match) and Yahoo leagues
 * (normalized name + team + position match, plus DEF team matching). A league that sends
 * its full scoring rules (Sleeper leagues) has every projected stat scored by those rules;
 * otherwise each player is scored with the league's `receptionPoints` (0, 0.5, 1.0, or custom).
 */
export class SleeperProjectionSource implements ProjectionSource {
  readonly #fetch: Fetch;
  readonly #baseUrl: string;
  readonly #cacheTtlMs: number;
  readonly #now: () => number;
  readonly #cache = new Map<string, CachedWeek>();
  readonly #loading = new Map<string, Promise<CachedWeek | null>>();

  constructor(options: SleeperProjectionOptions = {}) {
    this.#fetch = options.fetch ?? globalThis.fetch;
    this.#baseUrl = (options.baseUrl ?? SLEEPER_PROJECTIONS_URL).replace(/\/+$/, '');
    this.#cacheTtlMs = options.cacheTtlMs ?? DEFAULT_CACHE_TTL_MS;
    this.#now = options.now ?? Date.now;
  }

  async projections(request: ProjectionRequest): Promise<ReadonlyMap<string, number>> {
    if (!request.season || request.week <= 0 || request.players.length === 0) return new Map();
    const index = await this.#loadWeek(request.season, request.week);
    if (!index) return new Map();

    const out = new Map<string, number>();
    for (const player of request.players) {
      const entry = matchPlayer(player, index);
      if (!entry) continue;
      const pts = scoreProjection(entry.stats, request.receptionPoints, request.scoringRules);
      // Under a league's own rules a projection can be below zero (a defense that gives up a lot).
      const allowNegative = request.scoringRules !== undefined;
      if (pts !== undefined && Number.isFinite(pts) && (pts >= 0 || allowNegative)) {
        out.set(player.id, Math.round(pts * 10) / 10);
      }
    }
    return out;
  }

  /** Warms the week's Sleeper projections cache so [lookupCachedPlayer] has names/positions/teams on the first roster load. */
  async warmWeek(season: string, week: number): Promise<void> {
    if (!season || week <= 0) return;
    try {
      await this.#loadWeek(season, week);
    } catch {
      // Best-effort warmup; projections() will retry later.
    }
  }

  /** Looks up basic player metadata from the latest cached week (helps Sleeper rosters when directory is empty). */
  lookupCachedPlayer(sleeperPlayerId: string): { full_name?: string; position?: string; team?: string | null } | undefined {
    for (const week of this.#cache.values()) {
      const hit = week.byId.get(sleeperPlayerId)?.player;
      if (hit) {
        const full = [hit.first_name, hit.last_name].filter(Boolean).join(' ').trim();
        return {
          ...(full ? { full_name: full } : {}),
          ...(hit.position ? { position: hit.position } : {}),
          team: hit.team ?? null,
        };
      }
    }
    return undefined;
  }

  /**
   * A week's projections. Every team's matchup asks for the same week, so reads already under way
   * are shared: eight followed teams coming online at once download Sleeper's whole week (a few MB)
   * once, not eight times. Once a cached week is older than the TTL it's still answered at once while
   * a fresh copy downloads behind it, so a live matchup read never waits on Sleeper for projections.
   */
  async #loadWeek(season: string, week: number): Promise<CachedWeek | null> {
    const key = `${season}:${week}`;
    const existing = this.#cache.get(key);
    if (existing && this.#now() - existing.fetchedAt < this.#cacheTtlMs) return existing;
    let loading = this.#loading.get(key);
    if (!loading) {
      loading = this.#download(season, week, key).finally(() => this.#loading.delete(key));
      this.#loading.set(key, loading);
    }
    if (existing) {
      // Stale but usable: answer now, and let the download replace it when it lands.
      loading.catch(() => undefined);
      return existing;
    }
    return loading;
  }

  async #download(season: string, week: number, key: string): Promise<CachedWeek | null> {
    const existing = this.#cache.get(key);
    const now = this.#now();
    const url = `${this.#baseUrl}/${encodeURIComponent(season)}/${week}?season_type=regular`;
    const res = await this.#fetch(url, {
      headers: { Accept: 'application/json' },
      signal: AbortSignal.timeout(10_000),
    });
    if (!res.ok) return existing ?? null;
    const raw = (await res.json()) as unknown;
    if (!Array.isArray(raw)) return existing ?? null;

    const built = indexEntries(raw as SleeperProjectionEntry[], now);
    this.#cache.set(key, built);
    return built;
  }
}

export function scoreProjection(
  stats: SleeperProjectionEntry['stats'],
  receptionPoints: number,
  scoringRules?: Readonly<Record<string, number>>,
): number | undefined {
  if (!stats) return undefined;
  if (scoringRules && Object.keys(scoringRules).length > 0) return scoreByRules(stats, scoringRules);
  const ppr = Number.isFinite(receptionPoints) ? receptionPoints : 0;
  if (typeof stats.pts_std === 'number' && Number.isFinite(stats.pts_std) && typeof stats.rec === 'number' && Number.isFinite(stats.rec)) {
    return stats.pts_std + stats.rec * ppr;
  }
  if (ppr >= 0.9) return finite(stats.pts_ppr) ?? finite(stats.pts_half_ppr) ?? finite(stats.pts_std);
  if (ppr >= 0.4) return finite(stats.pts_half_ppr) ?? finite(stats.pts_ppr) ?? finite(stats.pts_std);
  return finite(stats.pts_std) ?? finite(stats.pts_half_ppr) ?? finite(stats.pts_ppr);
}

/** Sleeper's own points-allowed tiers. A league scored with only these uses Sleeper's tier stats as sent. */
const SLEEPER_PA_TIERS = new Set([
  'pts_allow_0',
  'pts_allow_1_6',
  'pts_allow_7_13',
  'pts_allow_14_20',
  'pts_allow_21_27',
  'pts_allow_28_34',
  'pts_allow_35p',
]);
/** A points-allowed tier key: `pts_allow_0`, `pts_allow_14_17`, `pts_allow_46p`. */
const PA_TIER = /^pts_allow_(\d+)(?:_(\d+)|(p))?$/;

/**
 * A projection under one league's own rules: each projected stat times the points the league
 * gives per unit of it. Sleeper projects stats under the same names as its scoring settings,
 * so this matches the projections Sleeper's app shows for that league (HANDOFF 4.11). Stats the
 * league doesn't score, and Sleeper's preset totals (`pts_ppr`…), add nothing.
 *
 * A league whose points-allowed tiers aren't Sleeper's (ESPN's 14–17, 18–21…) gets its tier from
 * the projection's raw `pts_allow`, rounded down as Sleeper does (13.5 is 7–13), in place of
 * Sleeper's tier stats.
 */
export function scoreByRules(stats: Readonly<Record<string, unknown>>, scoringRules: Readonly<Record<string, number>>): number {
  const ownTiers = Object.keys(scoringRules).filter((k) => PA_TIER.test(k) && !SLEEPER_PA_TIERS.has(k));
  const rawAllowed = stats.pts_allow;
  const useOwnTiers = ownTiers.length > 0 && typeof rawAllowed === 'number' && Number.isFinite(rawAllowed);
  let total = 0;
  for (const [stat, value] of Object.entries(stats)) {
    if (useOwnTiers && PA_TIER.test(stat)) continue;
    const perUnit = scoringRules[stat];
    if (typeof perUnit === 'number' && Number.isFinite(perUnit) && typeof value === 'number' && Number.isFinite(value)) {
      total += value * perUnit;
    }
  }
  if (useOwnTiers) {
    const allowed = Math.max(0, Math.floor(rawAllowed as number));
    for (const [key, perUnit] of Object.entries(scoringRules)) {
      const m = PA_TIER.exec(key);
      if (!m || !Number.isFinite(perUnit)) continue;
      const lo = Number(m[1]);
      const hi = m[3] ? Infinity : m[2] !== undefined ? Number(m[2]) : lo;
      if (allowed >= lo && allowed <= hi) total += perUnit;
    }
  }
  return total;
}

export function normalizePlayerName(name: string): string {
  return name
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/['’`]/g, '')
    .replace(SUFFIX_RE, '')
    .toLowerCase()
    .replace(NON_ALNUM_RE, ' ')
    .trim();
}

export function normalizeNflTeam(team: string | null | undefined): string {
  const up = (team ?? '').trim().toUpperCase();
  if (up === 'WAS') return 'WSH';
  if (up === 'JAC') return 'JAX';
  if (up === 'LA') return 'LAR';
  return up;
}

export function normalizePos(pos: string | null | undefined): string {
  const up = (pos ?? '').trim().toUpperCase();
  return up === 'DST' ? 'DEF' : up;
}

function indexEntries(entries: readonly SleeperProjectionEntry[], fetchedAt: number): CachedWeek {
  const byId = new Map<string, SleeperProjectionEntry>();
  const byNameTeamPos = new Map<string, SleeperProjectionEntry>();
  const byNamePos = new Map<string, SleeperProjectionEntry>();
  const byDefTeam = new Map<string, SleeperProjectionEntry>();

  for (const entry of entries) {
    if (!entry || typeof entry !== 'object') continue;
    if (entry.player_id) byId.set(entry.player_id, entry);
    const pos = normalizePos(entry.player?.position);
    const team = normalizeNflTeam(entry.player?.team ?? (pos === 'DEF' ? entry.player_id : undefined));
    if (pos === 'DEF' && team) {
      byDefTeam.set(team, entry);
      continue;
    }
    const full = [entry.player?.first_name, entry.player?.last_name].filter(Boolean).join(' ').trim();
    const normName = normalizePlayerName(full);
    if (!normName || !pos) continue;
    if (team) byNameTeamPos.set(`${normName}|${team}|${pos}`, entry);
    if (!byNamePos.has(`${normName}|${pos}`)) byNamePos.set(`${normName}|${pos}`, entry);
  }
  return { fetchedAt, byId, byNameTeamPos, byNamePos, byDefTeam };
}

function matchPlayer(
  player: ProjectionRequest['players'][number],
  index: CachedWeek,
): SleeperProjectionEntry | undefined {
  if (player.id.startsWith('sleeper.p.')) {
    const rawId = player.id.slice('sleeper.p.'.length);
    const direct = index.byId.get(rawId);
    if (direct) return direct;
  }
  const pos = normalizePos(player.pos);
  const team = normalizeNflTeam(player.nflTeam);
  if (pos === 'DEF' && team) {
    return index.byDefTeam.get(team);
  }
  const normName = normalizePlayerName(player.name);
  if (!normName) return undefined;
  if (team && pos) {
    const exact = index.byNameTeamPos.get(`${normName}|${team}|${pos}`);
    if (exact) return exact;
  }
  if (pos) {
    return index.byNamePos.get(`${normName}|${pos}`);
  }
  return undefined;
}

function finite(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined;
}
