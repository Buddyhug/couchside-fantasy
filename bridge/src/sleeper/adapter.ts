import type { MatchupReader } from '../live/hub.js';
import { scoringLabel, type LeagueSettings } from '../yahoo/leagues.js';
import type { ScoreboardMatchup, ScoreboardTeam, YahooMatchup, YahooPlayer } from '../yahoo/matchup.js';
import type { LeagueInfo } from '../yahoo/reader.js';
import { SleeperApi, type SleeperLeague, type SleeperMatchupEntry, type SleeperPlayerInfo, type SleeperRoster } from './api.js';

export type PlayerDirectory = (playerId: string) => SleeperPlayerInfo | undefined;

export type SleeperLeaguesDeps = {
  api: SleeperApi;
  /**
   * The bridge-wide Sleeper username (SLEEPER_USERNAME in .env). Used for every device that
   * hasn't set its own, so bridges set up before per-device usernames keep working.
   */
  username?: string | undefined;
  /** The Sleeper username a device set for itself (PUT /device/sleeper), if any. */
  usernameFor?: (deviceId: string) => string | undefined;
  /** Resolves Sleeper player IDs to name/position/team/injury status. */
  players: PlayerDirectory;
  /** Optional warmup hook so player names/positions/teams are ready before the first roster poll. */
  warmPlayers?: (season: string, week: number) => Promise<void>;
  now?: () => number;
  cacheTtlMs?: number;
};

const DEFAULT_LEAGUES_CACHE_MS = 15 * 60_000;

type LoadedLeagues = { fetchedAt: number; list: LeagueInfo[]; raw: Map<string, SleeperLeague> };

/**
 * Adapts Sleeper's public read-only API into the bridge's `MatchupReader` interface
 * (HANDOFF §7 Phase 5), so the TV app and LiveHub work with Sleeper leagues without
 * protocol changes. IDs are prefixed with `sleeper:` so they never collide with Yahoo.
 *
 * Each device can have its own Sleeper username; a device without one uses the bridge-wide
 * username. Leagues are cached per username, so devices sharing one share the cache.
 */
export class SleeperLeagues implements MatchupReader {
  #season: string | undefined;
  #week = 1;
  readonly #leaguesCache = new Map<string, LoadedLeagues>();
  /** Loads under way, by username: the hub asks for the league and the scoreboard at once, and several teams start together. */
  readonly #leaguesLoading = new Map<string, Promise<LoadedLeagues>>();

  constructor(private readonly deps: SleeperLeaguesDeps) {}

  /** The Sleeper username a device's leagues come from: its own, else the bridge's. */
  usernameOf(deviceId?: string): string | undefined {
    const own = deviceId ? this.deps.usernameFor?.(deviceId)?.trim() : undefined;
    return own || this.deps.username?.trim() || undefined;
  }

  /** All NFL leagues this season where the device's Sleeper user has a team. */
  async leagues(deviceId?: string): Promise<LeagueInfo[]> {
    const { list } = await this.#loadLeagues(this.usernameOf(deviceId));
    return list;
  }

  async league(deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    const { list } = await this.#loadLeagues(this.usernameOf(deviceId));
    return list.find((l) => l.leagueId === leagueId);
  }

  async scoreboard(deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    const rawId = stripPrefix(leagueId);
    const rosterId = Number(teamId.split('.r.')[1]);
    if (!Number.isFinite(rosterId)) return null;

    const { raw } = await this.#loadLeagues(this.usernameOf(deviceId));
    const league = raw.get(leagueId);
    const [rosters, users, entries] = await Promise.all([
      this.deps.api.rosters(rawId),
      this.deps.api.leagueUsers(rawId),
      this.deps.api.matchups(rawId, this.#week),
    ]);

    const myEntry = entries.find((e) => e.roster_id === rosterId);
    if (!myEntry || myEntry.matchup_id == null) return null;
    const oppEntry = entries.find((e) => e.matchup_id === myEntry.matchup_id && e.roster_id !== rosterId);
    if (!oppEntry) return null;

    const userNames = new Map(users.map((u) => [u.user_id, u.metadata?.team_name || u.display_name || 'Team']));
    const teamName = (rid: number) => {
      const r = rosters.find((x) => x.roster_id === rid);
      return (r?.owner_id ? userNames.get(r.owner_id) : undefined) ?? `Team ${rid}`;
    };

    const toTeam = (entry: SleeperMatchupEntry): ScoreboardTeam => ({
      teamId: `${leagueId}.r.${entry.roster_id}`,
      teamName: teamName(entry.roster_id),
      points: round1(entry.points ?? 0),
      projected: 0,
      liveProjected: undefined,
      winProbability: undefined,
    });

    const playoffStart = league?.settings?.playoff_week_start ?? 15;
    return {
      week: this.#week,
      status: 'live',
      isPlayoffs: this.#week >= playoffStart,
      me: toTeam(myEntry),
      opp: toTeam(oppEntry),
    };
  }

  async rosters(deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    const leagueId = board.me.teamId.split('.r.')[0] ?? '';
    const rawId = stripPrefix(leagueId);
    const myRid = Number(board.me.teamId.split('.r.')[1]);
    const oppRid = Number(board.opp.teamId.split('.r.')[1]);
    const { raw } = await this.#loadLeagues(this.usernameOf(deviceId));
    const positions = raw.get(leagueId)?.roster_positions ?? [];
    if (this.#season && this.deps.warmPlayers) {
      await this.deps.warmPlayers(this.#season, board.week);
    }

    const [rosters, entries] = await Promise.all([
      this.deps.api.rosters(rawId),
      this.deps.api.matchups(rawId, board.week),
    ]);

    const buildRoster = (rid: number): YahooPlayer[] => {
      const roster = rosters.find((r) => r.roster_id === rid);
      const entry = entries.find((e) => e.roster_id === rid);
      return normalizeSleeperRoster(roster, entry, positions, this.deps.players);
    };

    return {
      ...board,
      me: { ...board.me, roster: buildRoster(myRid) },
      opp: { ...board.opp, roster: buildRoster(oppRid) },
    };
  }

  async #loadLeagues(username: string | undefined): Promise<{ list: LeagueInfo[]; raw: Map<string, SleeperLeague> }> {
    if (!username) return { list: [], raw: new Map() };
    const key = username.toLowerCase();
    const nowMs = (this.deps.now ?? Date.now)();
    const ttlMs = this.deps.cacheTtlMs ?? DEFAULT_LEAGUES_CACHE_MS;
    const cached = this.#leaguesCache.get(key);
    if (cached && nowMs - cached.fetchedAt < ttlMs) return cached;
    let loading = this.#leaguesLoading.get(key);
    if (!loading) {
      loading = this.#readLeagues(username, key, nowMs).finally(() => this.#leaguesLoading.delete(key));
      this.#leaguesLoading.set(key, loading);
    }
    return loading;
  }

  async #readLeagues(username: string, key: string, nowMs: number): Promise<LoadedLeagues> {
    const [user, state] = await Promise.all([this.deps.api.user(username), this.deps.api.nflState()]);
    this.#season = state.season;
    this.#week = Math.max(1, state.week || 1);
    if (!user) {
      // An unknown username: remember that for a while too, rather than asking on every poll.
      const none = { fetchedAt: nowMs, list: [], raw: new Map<string, SleeperLeague>() };
      this.#leaguesCache.set(key, none);
      return none;
    }
    const userId = user.user_id;

    const sleeperLeagues = await this.deps.api.leagues(userId, this.#season);
    const raw = new Map<string, SleeperLeague>();
    const list: LeagueInfo[] = [];

    // Every league's rosters at once, not one league after another.
    const withRosters = await Promise.all(sleeperLeagues.map(async (lg) => ({ lg, rosters: await this.deps.api.rosters(lg.league_id) })));
    for (const { lg, rosters } of withRosters) {
      const leagueId = `sleeper:${lg.league_id}`;
      raw.set(leagueId, lg);
      const mine = rosters.find((r) => r.owner_id === userId || (r.co_owners ?? []).includes(userId));
      if (!mine) continue;
      const settings = sleeperLeagueSettings(lg);
      list.push({
        leagueId,
        name: lg.name,
        season: lg.season || this.#season,
        scoring: scoringLabel(settings),
        myTeamId: `${leagueId}.r.${mine.roster_id}`,
        settings,
      });
    }

    const loaded: LoadedLeagues = { fetchedAt: nowMs, list, raw };
    this.#leaguesCache.set(key, loaded);
    return loaded;
  }
}

/**
 * A Sleeper league's settings: the reception points and superflex flag the scoring label is
 * made from, and the league's full scoring rules, so projections are scored the league's way.
 */
export function sleeperLeagueSettings(lg: Pick<SleeperLeague, 'scoring_settings' | 'roster_positions'>): LeagueSettings {
  const scoringRules: Record<string, number> = {};
  for (const [stat, perUnit] of Object.entries(lg.scoring_settings ?? {})) {
    if (typeof perUnit === 'number' && Number.isFinite(perUnit)) scoringRules[stat] = perUnit;
  }
  const receptionPoints = scoringRules.rec ?? 0;
  const superflex = (lg.roster_positions ?? []).includes('SUPER_FLEX');
  return Object.keys(scoringRules).length > 0 ? { receptionPoints, superflex, scoringRules } : { receptionPoints, superflex };
}

/** Maps Sleeper's starters, bench, and IR into protocol-normalized `YahooPlayer` entries. */
export function normalizeSleeperRoster(
  roster: SleeperRoster | undefined,
  entry: SleeperMatchupEntry | undefined,
  rosterPositions: readonly string[],
  lookup: PlayerDirectory,
): YahooPlayer[] {
  const points = entry?.players_points ?? {};
  const starters = entry?.starters ?? roster?.starters ?? [];
  const all = entry?.players ?? roster?.players ?? [];
  const reserve = new Set(roster?.reserve ?? []);
  const starterSlots = rosterPositions.filter((p) => p !== 'BN' && p !== 'IR');
  const starterSet = new Set(starters);

  const toPlayer = (id: string, slot: string): YahooPlayer => {
    const info = lookup(id);
    const name = info?.full_name || [info?.first_name, info?.last_name].filter(Boolean).join(' ') || id;
    const pos = info?.position || (slot === 'DEF' ? 'DEF' : '');
    const nflTeam = normalizeTeam(info?.team ?? (pos === 'DEF' ? id : ''));
    const status = normalizeInjury(info?.injury_status);
    return {
      id: `sleeper.p.${id}`,
      name,
      pos,
      slot,
      nflTeam,
      points: round1(points[id] ?? 0),
      ...(status ? { status } : {}),
    };
  };

  const out: YahooPlayer[] = [];
  starters.forEach((id, i) => {
    if (!id || id === '0') return;
    out.push(toPlayer(id, normalizeSlot(starterSlots[i] ?? 'FLEX')));
  });
  for (const id of all) {
    if (!id || id === '0' || starterSet.has(id)) continue;
    out.push(toPlayer(id, reserve.has(id) ? 'IR' : 'BN'));
  }
  return out;
}

function normalizeSlot(raw: string): string {
  switch (raw) {
    case 'SUPER_FLEX':
      return 'SF';
    case 'REC_FLEX':
    case 'WRRB_FLEX':
      return 'FLEX';
    default:
      return raw;
  }
}

function normalizeTeam(team: string): string {
  const up = team.toUpperCase();
  if (up === 'WAS') return 'WSH';
  if (up === 'JAC') return 'JAX';
  return up;
}

function normalizeInjury(status: string | null | undefined): string | undefined {
  if (!status) return undefined;
  switch (status.toUpperCase()) {
    case 'OUT':
      return 'O';
    case 'DOUBTFUL':
      return 'D';
    case 'QUESTIONABLE':
      return 'Q';
    case 'IR':
      return 'IR';
    case 'PUP':
      return 'PUP';
    default:
      return status;
  }
}

function stripPrefix(leagueId: string): string {
  return leagueId.startsWith('sleeper:') ? leagueId.slice('sleeper:'.length) : leagueId;
}

function round1(n: number): number {
  return Math.round(n * 10) / 10;
}
