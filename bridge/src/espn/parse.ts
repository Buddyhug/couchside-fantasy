import type { LeagueSettings } from '../yahoo/leagues.js';
import type { ScoreboardMatchup, ScoreboardTeam, YahooPlayer } from '../yahoo/matchup.js';
import type { EspnLeague, EspnMatchupSide, EspnPlayer, EspnRosterEntry, EspnScheduleEntry, EspnTeam } from './api.js';

/** IDs the bridge gives ESPN's leagues, teams and players, so they never collide with Yahoo's or Sleeper's. */
export const espnLeagueId = (leagueId: string | number): string => `espn:${leagueId}`;
export const espnTeamId = (leagueId: string | number, teamId: string | number): string => `espn:${leagueId}.t.${teamId}`;
/** The player crosswalk reads this shape (src/match/crosswalk.ts). */
export const espnPlayerId = (playerId: string | number): string => `espn.p.${playerId}`;

/** ESPN's own league ID from the bridge's `espn:123`, or undefined. */
export function rawLeagueId(leagueId: string): string | undefined {
  return /^espn:(\d+)$/.exec(leagueId)?.[1];
}

/** `{ leagueId: '123', teamId: 4 }` from the bridge's `espn:123.t.4`, or undefined. */
export function parseTeamId(teamId: string): { leagueId: string; teamId: number } | undefined {
  const m = /^espn:(\d+)\.t\.(\d+)$/.exec(teamId);
  return m ? { leagueId: m[1]!, teamId: Number(m[2]) } : undefined;
}

/** A team's name as ESPN shows it. User-written: display text only, escaped wherever it's shown. */
export function teamName(team: EspnTeam | undefined, fallbackId?: number): string {
  const named = team?.name?.trim();
  if (named) return named;
  const joined = [team?.location, team?.nickname].map((s) => s?.trim()).filter(Boolean).join(' ');
  if (joined) return joined;
  return team?.abbrev?.trim() || `Team ${team?.id ?? fallbackId ?? ''}`.trim();
}

/** The name of a team's main manager, when ESPN sends the league's members. */
export function ownerName(league: EspnLeague, team: EspnTeam): string | undefined {
  const ownerId = team.primaryOwner ?? team.owners?.[0];
  const member = ownerId ? league.members?.find((m) => m.id === ownerId) : undefined;
  if (!member) return undefined;
  return member.displayName?.trim() || [member.firstName, member.lastName].filter(Boolean).join(' ').trim() || undefined;
}

/** ESPN's stat ID for a reception. */
const RECEPTION_STAT = 53;
/** ESPN's lineup slot for the OP (offensive player, so QBs too): its superflex. */
const OP_SLOT = '7';

/** The reception points and superflex flag the scoring label is made from. */
export function leagueSettings(league: EspnLeague): LeagueSettings {
  const items = league.settings?.scoringSettings?.scoringItems ?? [];
  const receptionPoints = items.find((i) => i.statId === RECEPTION_STAT)?.points ?? 0;
  const superflex = (league.settings?.rosterSettings?.lineupSlotCounts?.[OP_SLOT] ?? 0) > 0;
  return { receptionPoints, superflex };
}

/** ESPN's lineup slots, as the protocol names them. IDP slots keep ESPN's names. */
const SLOTS: Record<number, string> = {
  0: 'QB',
  1: 'QB',
  2: 'RB',
  3: 'FLEX',
  4: 'WR',
  5: 'FLEX',
  6: 'TE',
  7: 'SF',
  8: 'DT',
  9: 'DE',
  10: 'LB',
  11: 'DL',
  12: 'CB',
  13: 'S',
  14: 'DB',
  15: 'DP',
  16: 'DEF',
  17: 'K',
  18: 'P',
  19: 'HC',
  20: 'BN',
  21: 'IR',
  23: 'FLEX',
};

/** A player's main position, from ESPN's `defaultPositionId`. */
const POSITIONS: Record<number, string> = {
  1: 'QB',
  2: 'RB',
  3: 'WR',
  4: 'TE',
  5: 'K',
  7: 'P',
  9: 'DT',
  10: 'DE',
  11: 'LB',
  12: 'CB',
  13: 'S',
  14: 'HC',
  16: 'DEF',
};

/** ESPN's NFL team IDs, abbreviated as ESPN's scoreboard (the game feed) abbreviates them. */
const PRO_TEAMS: Record<number, string> = {
  1: 'ATL',
  2: 'BUF',
  3: 'CHI',
  4: 'CIN',
  5: 'CLE',
  6: 'DAL',
  7: 'DEN',
  8: 'DET',
  9: 'GB',
  10: 'TEN',
  11: 'IND',
  12: 'KC',
  13: 'LV',
  14: 'LAR',
  15: 'MIA',
  16: 'MIN',
  17: 'NE',
  18: 'NO',
  19: 'NYG',
  20: 'NYJ',
  21: 'PHI',
  22: 'ARI',
  23: 'PIT',
  24: 'LAC',
  25: 'SF',
  26: 'SEA',
  27: 'TB',
  28: 'WSH',
  29: 'CAR',
  30: 'JAX',
  33: 'BAL',
  34: 'HOU',
};

export function proTeam(proTeamId: number | undefined): string {
  return (proTeamId !== undefined && PRO_TEAMS[proTeamId]) || '';
}

function injury(status: string | undefined): string | undefined {
  switch (status?.toUpperCase()) {
    case undefined:
    case '':
    case 'ACTIVE':
    case 'NORMAL':
      return undefined;
    case 'QUESTIONABLE':
      return 'Q';
    case 'DOUBTFUL':
      return 'D';
    case 'OUT':
      return 'O';
    case 'INJURY_RESERVE':
      return 'IR';
    case 'SUSPENSION':
      return 'SUSP';
    default:
      return status;
  }
}

/** A player's stat line for one NFL week: 0 for what happened, 1 for ESPN's projection. */
function weekTotal(player: EspnPlayer | undefined, week: number, source: 0 | 1): number | undefined {
  const stat = player?.stats?.find((s) => s.scoringPeriodId === week && s.statSourceId === source && (s.statSplitTypeId ?? 1) === 1);
  return stat?.appliedTotal;
}

const isStarter = (slot: string) => slot !== 'BN' && slot !== 'IR';

/** One side's roster for the week, in the protocol's player shape. */
export function roster(side: EspnMatchupSide | undefined, week: number): YahooPlayer[] {
  return (side?.rosterForCurrentScoringPeriod?.entries ?? []).map((entry) => toPlayer(entry, week));
}

function toPlayer(entry: EspnRosterEntry, week: number): YahooPlayer {
  const pool = entry.playerPoolEntry;
  const player = pool?.player;
  const pos = (player?.defaultPositionId !== undefined && POSITIONS[player.defaultPositionId]) || '';
  const status = injury(player?.injuryStatus);
  const name = player?.fullName?.trim() || [player?.firstName, player?.lastName].filter(Boolean).join(' ').trim() || String(entry.playerId);
  return {
    id: espnPlayerId(entry.playerId),
    name,
    pos,
    slot: SLOTS[entry.lineupSlotId] ?? 'BN',
    nflTeam: proTeam(player?.proTeamId),
    points: round1(pool?.appliedStatTotal ?? weekTotal(player, week, 0) ?? 0),
    ...(status ? { status } : {}),
  };
}

/** The sum of the starters' ESPN projections for the week, or 0 when ESPN sent none. */
function projected(side: EspnMatchupSide | undefined, week: number): number {
  let sum = 0;
  for (const entry of side?.rosterForCurrentScoringPeriod?.entries ?? []) {
    if (!isStarter(SLOTS[entry.lineupSlotId] ?? 'BN')) continue;
    sum += weekTotal(entry.playerPoolEntry?.player, week, 1) ?? 0;
  }
  return round1(sum);
}

function scoreboardTeam(league: EspnLeague, teams: readonly EspnTeam[], side: EspnMatchupSide, week: number): ScoreboardTeam {
  return {
    teamId: espnTeamId(league.id, side.teamId),
    teamName: teamName(
      teams.find((t) => t.id === side.teamId),
      side.teamId,
    ),
    points: round1(side.totalPointsLive ?? side.totalPoints ?? 0),
    projected: projected(side, week),
    liveProjected: side.totalProjectedPointsLive !== undefined ? round1(side.totalProjectedPointsLive) : undefined,
    winProbability: undefined,
  };
}

/** The schedule entry `teamId` plays in, among a boxscore answer's matchups. */
export function findMatchup(box: EspnLeague, teamId: number, matchupPeriodId: number): EspnScheduleEntry | undefined {
  return (box.schedule ?? []).find((m) => m.matchupPeriodId === matchupPeriodId && (m.home?.teamId === teamId || m.away?.teamId === teamId));
}

/**
 * The week's matchup of `teamId` with both rosters, or null on a bye. `teams` comes from the
 * league read (mTeam), since the boxscore answer has no team names.
 */
export function matchupOf(
  box: EspnLeague,
  teams: readonly EspnTeam[],
  teamId: number,
  week: number,
  matchupPeriodId: number,
  regularSeasonPeriods: number | undefined,
): (ScoreboardMatchup & { me: { roster: YahooPlayer[] }; opp: { roster: YahooPlayer[] } }) | null {
  const entry = findMatchup(box, teamId, matchupPeriodId);
  if (!entry?.home || !entry.away) return null;
  const [mine, theirs] = entry.home.teamId === teamId ? [entry.home, entry.away] : [entry.away, entry.home];
  const decided = entry.winner !== undefined && entry.winner !== 'UNDECIDED';
  const isPlayoffs =
    (entry.playoffTierType !== undefined && entry.playoffTierType !== 'NONE') ||
    (regularSeasonPeriods !== undefined && entry.matchupPeriodId > regularSeasonPeriods);
  return {
    week,
    status: decided ? 'final' : 'live',
    isPlayoffs,
    me: { ...scoreboardTeam(box, teams, mine, week), roster: roster(mine, week) },
    opp: { ...scoreboardTeam(box, teams, theirs, week), roster: roster(theirs, week) },
  };
}

function round1(n: number): number {
  return Math.round(n * 10) / 10;
}
