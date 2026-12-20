import type { MatchupReader } from '../live/hub.js';
import { scoringLabel } from '../yahoo/leagues.js';
import type { ScoreboardMatchup, YahooMatchup } from '../yahoo/matchup.js';
import type { LeagueInfo } from '../yahoo/reader.js';
import type { EspnFollow } from './accounts.js';
import { EspnApiError, type EspnFantasyApi, type EspnLeague } from './api.js';
import { espnLeagueId, espnTeamId, leagueSettings, matchupOf, parseTeamId, rawLeagueId } from './parse.js';

export type EspnLeaguesDeps = {
  api: Pick<EspnFantasyApi, 'league' | 'boxscores'>;
  /** The ESPN leagues a device added, with its team in each (PUT /device/espn). */
  follows: (deviceId: string) => EspnFollow[];
  now?: () => number;
  /** The NFL season to read, such as "2026". By default, from the date: January and February belong to the season before. */
  season?: () => string;
  /** How long a league's name, teams and current week are kept. */
  leagueTtlMs?: number;
  log?: { warn(obj: object, msg: string): void };
};

const LEAGUE_TTL_MS = 15 * 60_000;
/** The live hub reads the scoreboard and then the rosters: one ESPN read answers both. */
const BOXSCORE_TTL_MS = 5_000;

type Cached<T> = { at: number; value: Promise<T> };

/** The NFL season a date falls in: the season that kicked off in that year's September, or last year's in January and February. */
export function nflSeason(nowMs: number): string {
  const d = new Date(nowMs);
  const year = d.getUTCFullYear();
  return String(d.getUTCMonth() < 2 ? year - 1 : year);
}

/** The NFL week the league is on, and the matchup period it falls in. */
export function currentPeriod(league: EspnLeague): { week: number; matchupPeriodId: number } {
  const final = league.status?.finalScoringPeriod;
  const latest = league.scoringPeriodId ?? league.status?.latestScoringPeriod ?? 1;
  const week = Math.max(1, final !== undefined ? Math.min(latest, final) : latest);
  const periods = league.settings?.scheduleSettings?.matchupPeriods ?? {};
  const fromSettings = Object.entries(periods).find(([, weeks]) => weeks.includes(week))?.[0];
  const matchupPeriodId = fromSettings !== undefined ? Number(fromSettings) : (league.status?.currentMatchupPeriod ?? week);
  return { week, matchupPeriodId };
}

/**
 * Public ESPN leagues behind the bridge's `MatchupReader` (HANDOFF 4.11). A device adds a
 * league by its ID and picks its team (PUT /device/espn): without ESPN's cookies the bridge
 * can't tell which team is the person's. IDs start with `espn:` so they never collide with
 * Yahoo's or Sleeper's. Private leagues need `espn_s2`/`SWID` and aren't read yet.
 */
export class EspnLeagues implements MatchupReader {
  readonly #leagues = new Map<string, Cached<EspnLeague>>();
  readonly #boxscores = new Map<string, Cached<EspnLeague>>();

  constructor(private readonly deps: EspnLeaguesDeps) {}

  #now(): number {
    return (this.deps.now ?? Date.now)();
  }

  #season(): string {
    return this.deps.season?.() ?? nflSeason(this.#now());
  }

  /** The league's name, teams, settings and current week, kept for a while. */
  read(leagueId: string): Promise<EspnLeague> {
    const season = this.#season();
    const key = `${season}:${leagueId}`;
    const ttl = this.deps.leagueTtlMs ?? LEAGUE_TTL_MS;
    const hit = this.#leagues.get(key);
    if (hit && this.#now() - hit.at < ttl) return hit.value;
    const value = this.deps.api.league(season, leagueId);
    this.#leagues.set(key, { at: this.#now(), value });
    // A failed read isn't kept: the next poll asks again.
    value.catch(() => {
      if (this.#leagues.get(key)?.value === value) this.#leagues.delete(key);
    });
    return value;
  }

  #boxscore(leagueId: string, week: number, matchupPeriodId: number): Promise<EspnLeague> {
    const season = this.#season();
    const key = `${season}:${leagueId}:${week}:${matchupPeriodId}`;
    const hit = this.#boxscores.get(key);
    if (hit && this.#now() - hit.at < BOXSCORE_TTL_MS) return hit.value;
    for (const [k, v] of this.#boxscores) if (this.#now() - v.at >= BOXSCORE_TTL_MS) this.#boxscores.delete(k);
    const value = this.deps.api.boxscores(season, leagueId, week, matchupPeriodId);
    this.#boxscores.set(key, { at: this.#now(), value });
    value.catch(() => {
      if (this.#boxscores.get(key)?.value === value) this.#boxscores.delete(key);
    });
    return value;
  }

  #info(league: EspnLeague, teamId: number): LeagueInfo {
    const settings = leagueSettings(league);
    return {
      leagueId: espnLeagueId(league.id),
      name: league.settings?.name?.trim() || `ESPN league ${league.id}`,
      season: String(league.seasonId),
      scoring: scoringLabel(settings),
      myTeamId: espnTeamId(league.id, teamId),
      settings,
    };
  }

  /**
   * The device's ESPN leagues. A league ESPN won't show (made private, deleted) is left out
   * and logged, so one bad league doesn't hide the others; if every league fails, the first
   * failure is thrown.
   */
  async leagues(deviceId: string): Promise<LeagueInfo[]> {
    const follows = this.deps.follows(deviceId);
    const results = await Promise.allSettled(follows.map((f) => this.read(f.leagueId)));
    const out: LeagueInfo[] = [];
    let firstError: unknown;
    results.forEach((r, i) => {
      if (r.status === 'fulfilled') out.push(this.#info(r.value, follows[i]!.teamId));
      else {
        firstError ??= r.reason;
        this.deps.log?.warn({ league: follows[i]!.leagueId, err: String(r.reason) }, 'ESPN gave no league');
      }
    });
    if (out.length === 0 && firstError !== undefined) throw firstError;
    return out;
  }

  async league(deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    const raw = rawLeagueId(leagueId);
    const follow = raw ? this.deps.follows(deviceId).find((f) => f.leagueId === raw) : undefined;
    if (!follow) return undefined;
    return this.#info(await this.read(follow.leagueId), follow.teamId);
  }

  async #matchup(teamId: string, week?: number) {
    const team = parseTeamId(teamId);
    if (!team) throw new EspnApiError(`Not an ESPN team: ${teamId}`, 'unexpected');
    const league = await this.read(team.leagueId);
    const current = currentPeriod(league);
    const wanted = week ?? current.week;
    const periods = league.settings?.scheduleSettings?.matchupPeriods ?? {};
    const matchupPeriodId =
      wanted === current.week
        ? current.matchupPeriodId
        : Number(Object.entries(periods).find(([, weeks]) => weeks.includes(wanted))?.[0] ?? wanted);
    const box = await this.#boxscore(team.leagueId, wanted, matchupPeriodId);
    return matchupOf(box, league.teams ?? [], team.teamId, wanted, matchupPeriodId, league.settings?.scheduleSettings?.matchupPeriodCount);
  }

  async scoreboard(_deviceId: string, _leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    const found = await this.#matchup(teamId);
    if (!found) return null;
    const { roster: _me, ...me } = found.me;
    const { roster: _opp, ...opp } = found.opp;
    return { ...found, me, opp };
  }

  async rosters(_deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    const found = await this.#matchup(board.me.teamId, board.week);
    if (!found || found.opp.teamId !== board.opp.teamId) {
      return { ...board, me: { ...board.me, roster: [] }, opp: { ...board.opp, roster: [] } };
    }
    return { ...board, me: { ...board.me, roster: found.me.roster }, opp: { ...board.opp, roster: found.opp.roster } };
  }
}
