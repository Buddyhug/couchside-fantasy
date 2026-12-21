import type { EspnLeague } from './api.js';
import { currentPeriod } from './adapter.js';
import { matchupOf } from './parse.js';

/**
 * ESPN fantasy answers made safe to keep as test fixtures (`npm run espn-sample`).
 *
 * A raw answer from ESPN can hold more than the bridge reads: managers' real names, their
 * ESPN account IDs (the same `{GUID}` as a `SWID` cookie), team logos and notes. So a sample
 * keeps only the fields the adapter reads (the types in `api.ts`), then replaces every league,
 * team and manager name and every manager ID with a made-up one. Player names, NFL teams,
 * stats and points stay: they're public NFL data, and the tests need them.
 *
 * What ESPN sent beyond those fields is listed by key only (never a value), so a change in
 * ESPN's answers since the 2018 fixtures shows up without anything private being written.
 */

/** A shape to keep: `true` keeps a plain value, an object keeps those keys, `[shape]` an array of them, `{ '*': shape }` a map. */
type Shape = true | { [key: string]: Shape } | [Shape];

const STAT: Shape = { appliedTotal: true, scoringPeriodId: true, seasonId: true, statSourceId: true, statSplitTypeId: true };
const PLAYER: Shape = {
  id: true,
  fullName: true,
  firstName: true,
  lastName: true,
  defaultPositionId: true,
  proTeamId: true,
  injuryStatus: true,
  injured: true,
  stats: [STAT],
};
const SIDE: Shape = {
  teamId: true,
  totalPoints: true,
  totalPointsLive: true,
  totalProjectedPointsLive: true,
  rosterForCurrentScoringPeriod: {
    appliedStatTotal: true,
    entries: [{ playerId: true, lineupSlotId: true, injuryStatus: true, playerPoolEntry: { appliedStatTotal: true, player: PLAYER } }],
  },
};
const RECORD: Shape = { wins: true, losses: true, ties: true, pointsFor: true, pointsAgainst: true, streakType: true, streakLength: true };
const NUMBERS: Shape = { '*': true };

export const LEAGUE_SHAPE: Shape = {
  id: true,
  seasonId: true,
  scoringPeriodId: true,
  status: { currentMatchupPeriod: true, finalScoringPeriod: true, firstScoringPeriod: true, latestScoringPeriod: true, isActive: true },
  members: [{ id: true, displayName: true, firstName: true, lastName: true }],
  teams: [
    {
      id: true,
      name: true,
      location: true,
      nickname: true,
      abbrev: true,
      owners: [true],
      primaryOwner: true,
      playoffSeed: true,
      points: true,
      record: { overall: RECORD },
    },
  ],
  schedule: [{ id: true, matchupPeriodId: true, playoffTierType: true, winner: true, home: SIDE, away: SIDE }],
  settings: {
    name: true,
    rosterSettings: { lineupSlotCounts: NUMBERS },
    scheduleSettings: { matchupPeriodCount: true, matchupPeriods: { '*': [true] }, playoffTeamCount: true },
    scoringSettings: { scoringItems: [{ statId: true, points: true, pointsOverrides: NUMBERS }] },
  },
};

const isObject = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const isPlain = (v: unknown) => v === null || ['string', 'number', 'boolean'].includes(typeof v);

/** `value` cut down to `shape`. Values of the wrong kind are dropped. */
export function trim(value: unknown, shape: Shape): unknown {
  if (shape === true) return isPlain(value) ? value : undefined;
  if (Array.isArray(shape)) {
    if (!Array.isArray(value)) return undefined;
    return value.map((v) => trim(v, shape[0])).filter((v) => v !== undefined);
  }
  if (!isObject(value)) return undefined;
  const out: Record<string, unknown> = {};
  const any = shape['*'];
  for (const [key, v] of Object.entries(value)) {
    const sub = any ?? shape[key];
    if (sub === undefined) continue;
    const kept = trim(v, sub);
    if (kept !== undefined) out[key] = kept;
  }
  return out;
}

/**
 * The key paths in `value` that `shape` leaves out, such as `teams[].logo`: names only, so
 * a new field from ESPN can be spotted without its contents being printed or kept.
 */
export function droppedKeys(value: unknown, shape: Shape, path = ''): string[] {
  const out = new Set<string>();
  const walk = (v: unknown, s: Shape, p: string) => {
    if (s === true) return;
    if (Array.isArray(s)) {
      if (Array.isArray(v)) for (const item of v) walk(item, s[0], `${p}[]`);
      return;
    }
    if (!isObject(v)) return;
    for (const [key, child] of Object.entries(v)) {
      const sub = s['*'] ?? s[key];
      const at = s['*'] ? `${p}.*` : p ? `${p}.${key}` : key;
      if (sub === undefined) out.add(at);
      else walk(child, sub, at);
    }
  };
  walk(value, shape, path);
  return [...out].sort();
}

/** ESPN answers some reads with an array of one league. */
function unwrap(raw: unknown): unknown {
  return Array.isArray(raw) ? raw[0] : raw;
}

/**
 * Made-up names for one league's teams and managers, the same in every answer of a sample:
 * the boxscore's team IDs and the league's agree, and so do owner IDs and member IDs.
 * One team keeps `<`, `&` and `'` in its name, so the fixture keeps testing escaping.
 */
class Renamer {
  readonly #managers = new Map<string, number>();

  manager(id: string): number {
    let n = this.#managers.get(id);
    if (n === undefined) {
      n = this.#managers.size + 1;
      this.#managers.set(id, n);
    }
    return n;
  }

  managerId(id: string): string {
    return `{00000000-0000-4000-8000-${String(this.manager(id)).padStart(12, '0')}}`;
  }

  league(l: EspnLeague): EspnLeague {
    const out: EspnLeague = { ...l };
    if (out.settings?.name !== undefined) out.settings = { ...out.settings, name: 'Sample League' };
    if (out.members) {
      out.members = out.members.map((m) => {
        const n = this.manager(m.id);
        return {
          id: this.managerId(m.id),
          ...(m.displayName !== undefined ? { displayName: `manager${n}` } : {}),
          ...(m.firstName !== undefined ? { firstName: `First${n}` } : {}),
          ...(m.lastName !== undefined ? { lastName: `Last${n}` } : {}),
        };
      });
    }
    if (out.teams) {
      out.teams = out.teams.map((t) => {
        const label = t.id === 2 ? `Team 2 <Tacos> & Friends' Co` : `Team ${t.id}`;
        return {
          ...t,
          ...(t.name !== undefined ? { name: label } : {}),
          ...(t.location !== undefined ? { location: label } : {}),
          ...(t.nickname !== undefined ? { nickname: 'Squad' } : {}),
          ...(t.abbrev !== undefined ? { abbrev: `T${t.id}` } : {}),
          ...(t.owners ? { owners: t.owners.map((o) => this.managerId(o)) } : {}),
          ...(t.primaryOwner !== undefined ? { primaryOwner: this.managerId(t.primaryOwner) } : {}),
        };
      });
    }
    return out;
  }
}

export type EspnSample = {
  league: EspnLeague;
  boxscore: EspnLeague;
  /** Fields ESPN sent that the sample leaves out, by key path. */
  dropped: { league: string[]; boxscore: string[] };
};

/** The league answer (mTeam + mSettings) and one week's boxscore answer (mMatchupScore + mScoreboard), trimmed and renamed. */
export function espnSample(rawLeague: unknown, rawBoxscore: unknown): EspnSample {
  const league = unwrap(rawLeague);
  const box = unwrap(rawBoxscore);
  const renamer = new Renamer();
  return {
    league: renamer.league(trim(league, LEAGUE_SHAPE) as EspnLeague),
    boxscore: renamer.league(trim(box, LEAGUE_SHAPE) as EspnLeague),
    dropped: { league: droppedKeys(league, LEAGUE_SHAPE), boxscore: droppedKeys(box, LEAGUE_SHAPE) },
  };
}

export type SampleCheck = {
  week: number;
  matchupPeriodId: number;
  teams: number;
  matchups: number;
  /** Each matchup side whose starters' points don't add up to ESPN's total for it. */
  mismatches: { teamId: number; total: number; starters: number }[];
  /** Roster entries with no player name, position or NFL team the bridge can read. */
  unreadablePlayers: number;
  /** Rostered players with ESPN's own projection for the week. */
  projected: number;
  rostered: number;
};

/**
 * Reads a sample the way the bridge does and says what it found, so a capture from a current
 * season shows straight away whether the adapter still understands ESPN.
 */
export function checkSample({ league, boxscore }: Pick<EspnSample, 'league' | 'boxscore'>): SampleCheck {
  const { week, matchupPeriodId } = currentPeriod(league);
  const entries = (boxscore.schedule ?? []).filter((m) => m.matchupPeriodId === matchupPeriodId && m.home && m.away);
  const mismatches: SampleCheck['mismatches'] = [];
  let unreadablePlayers = 0;
  let projected = 0;
  let rostered = 0;
  for (const entry of entries) {
    const found = matchupOf(boxscore, league.teams ?? [], entry.home!.teamId, week, matchupPeriodId, league.settings?.scheduleSettings?.matchupPeriodCount);
    if (!found) continue;
    for (const side of [found.me, found.opp]) {
      const starters = side.roster.filter((p) => p.slot !== 'BN' && p.slot !== 'IR').reduce((sum, p) => sum + p.points, 0);
      if (side.roster.length > 0 && Math.abs(starters - side.points) > 0.15) {
        mismatches.push({ teamId: Number(side.teamId.split('.t.')[1]), total: side.points, starters: Math.round(starters * 10) / 10 });
      }
      for (const p of side.roster) {
        rostered++;
        if (p.projected !== undefined) projected++;
        if (!p.pos || !p.nflTeam || /^\d+$/.test(p.name)) unreadablePlayers++;
      }
    }
  }
  return { week, matchupPeriodId, teams: league.teams?.length ?? 0, matchups: entries.length, mismatches, unreadablePlayers, projected, rostered };
}
