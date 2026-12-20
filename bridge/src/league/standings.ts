import type { FastifyInstance, FastifyRequest } from 'fastify';
import type { Db } from '../db/index.js';
import { currentPeriod, type EspnLeagues } from '../espn/adapter.js';
import { espnTeamId, rawLeagueId, teamName as espnTeamName } from '../espn/parse.js';
import { LEAGUE_KEY, type YahooReads } from '../yahoo/api.js';
import { child, isObject, members, number, resource, text } from '../yahoo/json.js';
import type { Fetch } from '../yahoo/oauth.js';
import { PinGuard, pinOf } from '../commissioner/pin.js';

export type StandingRow = {
  rank: number;
  teamId: string;
  teamName: string;
  wins: number;
  losses: number;
  ties: number;
  pointsFor: number;
  pointsAgainst: number;
  streak: string;
  playoffSeed: boolean;
};

export type LeagueMatchupSummary = {
  id: string;
  week: number;
  homeTeam: string;
  awayTeam: string;
  homePoints: number;
  awayPoints: number;
  status: 'pre' | 'live' | 'final';
};

export type LeagueStandings = {
  leagueId: string;
  leagueName: string;
  week: number;
  playoffTeams: number;
  isDemo?: boolean;
  standings: StandingRow[];
  matchups: LeagueMatchupSummary[];
};

export function buildDemoStandings(week = 14): LeagueStandings {
  const standings: StandingRow[] = [
    { rank: 1, teamId: 'demo-1', teamName: 'Chuckles United', wins: 10, losses: 3, ties: 0, pointsFor: 1684.5, pointsAgainst: 1412.2, streak: 'W4', playoffSeed: true },
    { rank: 2, teamId: 'demo-2', teamName: 'Sunday Thunder', wins: 9, losses: 4, ties: 0, pointsFor: 1612.8, pointsAgainst: 1445.0, streak: 'W2', playoffSeed: true },
    { rank: 3, teamId: 'demo-3', teamName: 'RedZone Bandits', wins: 8, losses: 5, ties: 0, pointsFor: 1589.1, pointsAgainst: 1502.4, streak: 'L1', playoffSeed: true },
    { rank: 4, teamId: 'demo-4', teamName: 'Doo Doo Express', wins: 7, losses: 6, ties: 0, pointsFor: 1544.6, pointsAgainst: 1528.9, streak: 'W1', playoffSeed: true },
    { rank: 5, teamId: 'demo-5', teamName: '4th & Inches', wins: 6, losses: 7, ties: 0, pointsFor: 1501.3, pointsAgainst: 1554.1, streak: 'L2', playoffSeed: false },
    { rank: 6, teamId: 'demo-6', teamName: 'Waiver Wire Wizards', wins: 5, losses: 8, ties: 0, pointsFor: 1458.0, pointsAgainst: 1579.6, streak: 'W1', playoffSeed: false },
    { rank: 7, teamId: 'demo-7', teamName: 'Bye Week Blues', wins: 4, losses: 9, ties: 0, pointsFor: 1392.4, pointsAgainst: 1608.5, streak: 'L3', playoffSeed: false },
    { rank: 8, teamId: 'demo-8', teamName: 'Taco Tuesday', wins: 3, losses: 10, ties: 0, pointsFor: 1310.7, pointsAgainst: 1662.7, streak: 'L2', playoffSeed: false },
  ];
  const matchups: LeagueMatchupSummary[] = [
    { id: 'm1', week, homeTeam: 'Chuckles United', awayTeam: 'Doo Doo Express', homePoints: 118.4, awayPoints: 109.2, status: 'live' },
    { id: 'm2', week, homeTeam: 'Sunday Thunder', awayTeam: 'RedZone Bandits', homePoints: 124.6, awayPoints: 121.8, status: 'live' },
    { id: 'm3', week, homeTeam: '4th & Inches', awayTeam: 'Waiver Wire Wizards', homePoints: 96.5, awayPoints: 104.1, status: 'live' },
    { id: 'm4', week, homeTeam: 'Bye Week Blues', awayTeam: 'Taco Tuesday', homePoints: 88.2, awayPoints: 91.4, status: 'live' },
  ];
  return {
    leagueId: 'demo',
    leagueName: 'Doo Doo & Chuckles (Demo)',
    week,
    playoffTeams: 4,
    isDemo: true,
    standings,
    matchups,
  };
}

type SleeperRoster = {
  roster_id: number;
  owner_id?: string | null;
  settings?: { wins?: number; losses?: number; ties?: number; fpts?: number; fpts_decimal?: number; fpts_against?: number; fpts_against_decimal?: number };
};

type SleeperUser = {
  user_id: string;
  display_name?: string;
  metadata?: { team_name?: string };
};

type SleeperMatchupRow = {
  roster_id: number;
  matchup_id?: number | null;
  points?: number | null;
};

async function fetchSleeperStandings(leagueId: string, fetchFn: Fetch): Promise<LeagueStandings | null> {
  const rawId = leagueId.replace(/^sleeper:/i, '');
  if (!rawId) return null;
  try {
    const [leagueRes, rostersRes, usersRes] = await Promise.all([
      fetchFn(`https://api.sleeper.app/v1/league/${encodeURIComponent(rawId)}`),
      fetchFn(`https://api.sleeper.app/v1/league/${encodeURIComponent(rawId)}/rosters`),
      fetchFn(`https://api.sleeper.app/v1/league/${encodeURIComponent(rawId)}/users`),
    ]);
    if (!leagueRes.ok || !rostersRes.ok || !usersRes.ok) return null;
    const league = (await leagueRes.json()) as { name?: string; settings?: { leg?: number; playoff_teams?: number } };
    const rosters = (await rostersRes.json()) as SleeperRoster[];
    const users = (await usersRes.json()) as SleeperUser[];
    const userMap = new Map(users.map((u) => [u.user_id, u.metadata?.team_name || u.display_name || 'Team']));
    const teamNameOf = (rid: number) => {
      const r = rosters.find((x) => x.roster_id === rid);
      return (r?.owner_id ? userMap.get(r.owner_id) : undefined) ?? `Team ${rid}`;
    };
    const playoffTeams = league.settings?.playoff_teams ?? Math.max(2, Math.floor(rosters.length / 2));
    const week = league.settings?.leg ?? 1;

    const sorted = [...rosters].sort((a, b) => {
      const wa = a.settings?.wins ?? 0;
      const wb = b.settings?.wins ?? 0;
      if (wb !== wa) return wb - wa;
      const fa = (a.settings?.fpts ?? 0) + (a.settings?.fpts_decimal ?? 0) / 100;
      const fb = (b.settings?.fpts ?? 0) + (b.settings?.fpts_decimal ?? 0) / 100;
      return fb - fa;
    });

    const standings: StandingRow[] = sorted.map((r, i) => ({
      rank: i + 1,
      teamId: String(r.roster_id),
      teamName: teamNameOf(r.roster_id),
      wins: r.settings?.wins ?? 0,
      losses: r.settings?.losses ?? 0,
      ties: r.settings?.ties ?? 0,
      pointsFor: Number(((r.settings?.fpts ?? 0) + (r.settings?.fpts_decimal ?? 0) / 100).toFixed(2)),
      pointsAgainst: Number(((r.settings?.fpts_against ?? 0) + (r.settings?.fpts_against_decimal ?? 0) / 100).toFixed(2)),
      streak: '',
      playoffSeed: i < playoffTeams,
    }));

    const matchups: LeagueMatchupSummary[] = [];
    const mRes = await fetchFn(`https://api.sleeper.app/v1/league/${encodeURIComponent(rawId)}/matchups/${week}`).catch(() => null);
    if (mRes?.ok) {
      const rows = (await mRes.json()) as SleeperMatchupRow[];
      const grouped = new Map<number, SleeperMatchupRow[]>();
      for (const row of rows) {
        if (row.matchup_id == null) continue;
        const list = grouped.get(row.matchup_id) ?? [];
        list.push(row);
        grouped.set(row.matchup_id, list);
      }
      for (const [mid, pair] of grouped) {
        if (pair.length < 2) continue;
        const [a, b] = pair;
        if (!a || !b) continue;
        matchups.push({
          id: `sleeper-m-${mid}`,
          week,
          homeTeam: teamNameOf(a.roster_id),
          awayTeam: teamNameOf(b.roster_id),
          homePoints: Math.round((a.points ?? 0) * 10) / 10,
          awayPoints: Math.round((b.points ?? 0) * 10) / 10,
          status: 'live',
        });
      }
    }

    return {
      leagueId,
      leagueName: league.name ?? 'Sleeper League',
      week,
      playoffTeams,
      isDemo: false,
      standings,
      matchups,
    };
  } catch {
    return null;
  }
}

/** Reads real Yahoo league standings and weekly matchups using a paired device's Yahoo OAuth token. */
export async function fetchYahooStandings(api: YahooReads, deviceId: string, leagueId: string): Promise<LeagueStandings | null> {
  if (!LEAGUE_KEY.test(leagueId)) return null;
  try {
    const [standingsContent, boardContent] = await Promise.all([
      api.get(deviceId, `league/${leagueId}/standings`),
      api.get(deviceId, `league/${leagueId}/scoreboard`).catch(() => null),
    ]);
    const league = resource(standingsContent.league);
    const leagueName = text(league.name) ?? 'Yahoo League';
    const week = number(league.current_week) ?? 1;
    const rawStandings = resource(league.standings);
    const teamNodes = members(child(rawStandings, 'teams'), 'team');
    if (teamNodes.length === 0) return null;

    const playoffTeams = Math.max(2, Math.floor(teamNodes.length / 2));
    const parsedRows: StandingRow[] = teamNodes.map((info, index) => {
      const ts = isObject(info.team_standings) ? info.team_standings : {};
      const totals = isObject(ts.outcome_totals) ? ts.outcome_totals : {};
      const streakObj = isObject(ts.streak) ? ts.streak : {};
      const streakType = text(streakObj.type);
      const streakVal = text(streakObj.value);
      const streak = streakType && streakVal ? `${streakType.toUpperCase().startsWith('W') ? 'W' : 'L'}${streakVal}` : '';
      const rank = number(ts.rank) ?? index + 1;
      return {
        rank,
        teamId: text(info.team_key) ?? text(info.team_id) ?? String(index + 1),
        teamName: text(info.name) ?? `Team ${index + 1}`,
        wins: number(totals.wins) ?? 0,
        losses: number(totals.losses) ?? 0,
        ties: number(totals.ties) ?? 0,
        pointsFor: Number((number(ts.points_for) ?? 0).toFixed(2)),
        pointsAgainst: Number((number(ts.points_against) ?? 0).toFixed(2)),
        streak,
        playoffSeed: rank <= playoffTeams,
      };
    });
    parsedRows.sort((a, b) => a.rank - b.rank);

    const matchups: LeagueMatchupSummary[] = [];
    if (boardContent) {
      const boardLeague = resource(boardContent.league);
      const sb = resource(boardLeague.scoreboard);
      const matchupNodes = members(child(sb, 'matchups'), 'matchup');
      matchupNodes.forEach((m, idx) => {
        const pair = members(child(m, 'teams'), 'team');
        const [a, b] = pair;
        if (!a || !b) return;
        const aPts = isObject(a.team_points) ? (number(a.team_points.total) ?? 0) : 0;
        const bPts = isObject(b.team_points) ? (number(b.team_points.total) ?? 0) : 0;
        const rawStatus = text(m.status);
        const status: 'pre' | 'live' | 'final' = rawStatus === 'postevent' ? 'final' : rawStatus === 'preevent' ? 'pre' : 'live';
        matchups.push({
          id: `yahoo-m-${idx + 1}`,
          week: number(m.week) ?? week,
          homeTeam: text(a.name) ?? 'Team A',
          awayTeam: text(b.name) ?? 'Team B',
          homePoints: Math.round(aPts * 10) / 10,
          awayPoints: Math.round(bPts * 10) / 10,
          status,
        });
      });
    }

    return {
      leagueId,
      leagueName,
      week,
      playoffTeams,
      isDemo: false,
      standings: parsedRows,
      matchups,
    };
  } catch {
    return null;
  }
}

/** Reads real ESPN league standings and weekly matchups using public or per-device cookies. */
export async function fetchEspnStandings(
  espn: Pick<EspnLeagues, 'read' | 'readBoxscores'>,
  leagueId: string,
  deviceId?: string,
): Promise<LeagueStandings | null> {
  const rawId = rawLeagueId(leagueId);
  if (!rawId) return null;
  try {
    const league = await espn.read(rawId, deviceId);
    const teams = league.teams ?? [];
    if (teams.length === 0) return null;
    const { week, matchupPeriodId } = currentPeriod(league);
    const playoffTeams = league.settings?.scheduleSettings?.playoffTeamCount ?? Math.max(2, Math.floor(teams.length / 2));

    const sorted = [...teams].sort((a, b) => {
      const sa = a.playoffSeed;
      const sb = b.playoffSeed;
      if (sa !== undefined && sb !== undefined && sa !== sb) return sa - sb;
      const wa = a.record?.overall?.wins ?? 0;
      const wb = b.record?.overall?.wins ?? 0;
      if (wb !== wa) return wb - wa;
      const pa = a.record?.overall?.pointsFor ?? a.points ?? 0;
      const pb = b.record?.overall?.pointsFor ?? b.points ?? 0;
      return pb - pa;
    });

    const standings: StandingRow[] = sorted.map((t, i) => {
      const rec = t.record?.overall;
      const rank = t.playoffSeed ?? i + 1;
      const streakLetter = rec?.streakType?.toUpperCase().startsWith('W')
        ? 'W'
        : rec?.streakType?.toUpperCase().startsWith('L')
          ? 'L'
          : '';
      const streak = streakLetter && rec?.streakLength ? `${streakLetter}${rec.streakLength}` : '';
      return {
        rank,
        teamId: espnTeamId(league.id, t.id),
        teamName: espnTeamName(t),
        wins: rec?.wins ?? 0,
        losses: rec?.losses ?? 0,
        ties: rec?.ties ?? 0,
        pointsFor: Number((rec?.pointsFor ?? t.points ?? 0).toFixed(2)),
        pointsAgainst: Number((rec?.pointsAgainst ?? 0).toFixed(2)),
        streak,
        playoffSeed: rank <= playoffTeams,
      };
    });

    const teamMap = new Map(teams.map((t) => [t.id, espnTeamName(t)]));
    const matchups: LeagueMatchupSummary[] = [];
    const box = await espn.readBoxscores(rawId, week, matchupPeriodId, deviceId).catch(() => null);
    for (const entry of box?.schedule ?? []) {
      if (entry.matchupPeriodId !== matchupPeriodId || !entry.home || !entry.away) continue;
      const homePts = entry.home.totalPointsLive ?? entry.home.totalPoints ?? 0;
      const awayPts = entry.away.totalPointsLive ?? entry.away.totalPoints ?? 0;
      const status: 'pre' | 'live' | 'final' =
        entry.winner && entry.winner !== 'UNDECIDED'
          ? 'final'
          : homePts === 0 && awayPts === 0
            ? 'pre'
            : 'live';
      matchups.push({
        id: `espn-m-${entry.id}`,
        week,
        homeTeam: teamMap.get(entry.home.teamId) ?? `Team ${entry.home.teamId}`,
        awayTeam: teamMap.get(entry.away.teamId) ?? `Team ${entry.away.teamId}`,
        homePoints: Math.round(homePts * 10) / 10,
        awayPoints: Math.round(awayPts * 10) / 10,
        status,
      });
    }

    return {
      leagueId,
      leagueName: league.settings?.name?.trim() || `ESPN league ${league.id}`,
      week,
      playoffTeams,
      isDemo: false,
      standings,
      matchups,
    };
  } catch {
    return null;
  }
}

export function registerStandingsRoutes(
  app: FastifyInstance,
  opts: {
    demoLeague: boolean;
    fetch?: Fetch;
    yahooApi?: YahooReads | null;
    espnLeagues?: Pick<EspnLeagues, 'read' | 'readBoxscores'> | null;
    authenticate?: (req: FastifyRequest) => string | null;
    /** COMMISSIONER_PIN: lets the Commissioner's Room web page read standings for Power Rankings. */
    commissionerPin?: string;
    /** Shared with the Commissioner's Room, so wrong PINs count against one limit. Made from `commissionerPin` when left out. */
    pinGuard?: PinGuard;
    db?: Db;
  },
): void {
  const fetchFn = opts.fetch ?? globalThis.fetch;

  const guard = opts.pinGuard ?? new PinGuard(opts.commissionerPin ? { pin: opts.commissionerPin } : {});

  const unavailable = { error: 'standings_unavailable', message: 'The league site did not answer. Try again in a minute.' };

  app.get('/api/league/standings', async (req, reply) => {
    void reply.header('Cache-Control', 'no-store');
    const q = req.query as Record<string, unknown> | undefined;
    let leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : '';

    // Only a paired device, or the commissioner with the PIN. Standings used to answer anyone,
    // reading Yahoo with whichever TV had been active last.
    const deviceId = opts.authenticate?.(req) ?? null;
    const checked = deviceId ? undefined : guard.check(req.ip, pinOf(req.headers));
    const commissioner = checked?.result === 'ok';
    if (checked?.result === 'locked') {
      return reply
        .code(429)
        .header('Retry-After', String(checked.retryAfterSec))
        .send({ error: 'too_many_pin_attempts', message: 'Too many wrong PINs. Try again in a few minutes.' });
    }
    if (!deviceId && !commissioner) {
      return reply.code(401).send({ error: 'unauthorized', message: 'Pair this device, or enter the Commissioner PIN.' });
    }

    // Made-up standings only in demo mode, where they say so (isDemo). Never in place of real ones.
    if (opts.demoLeague) return reply.send(buildDemoStandings());

    // A device reads Yahoo with its own sign-in. The commissioner, who runs this bridge, reads
    // with the TV that followed the league (or any league) most recently.
    let reader: string | null = deviceId;
    if (opts.db) {
      if (deviceId && !leagueId) {
        const row = opts.db.prepare('SELECT league_id FROM device_settings WHERE device_id = ?').get(deviceId) as
          | { league_id: string }
          | undefined;
        if (row) leagueId = row.league_id;
      } else if (commissioner) {
        const row = (
          leagueId
            ? opts.db.prepare('SELECT device_id, league_id FROM device_settings WHERE league_id = ? ORDER BY updated_at DESC LIMIT 1').get(leagueId)
            : opts.db.prepare('SELECT device_id, league_id FROM device_settings ORDER BY updated_at DESC LIMIT 1').get()
        ) as { device_id: string; league_id: string } | undefined;
        if (row) {
          reader = row.device_id;
          leagueId = row.league_id;
        }
      }
    }
    if (!leagueId) return reply.code(404).send({ error: 'no_league', message: 'Follow a league first.' });

    if (leagueId.startsWith('sleeper:')) {
      const live = await fetchSleeperStandings(leagueId, fetchFn);
      return live ? reply.send(live) : reply.code(502).send(unavailable);
    }
    if (opts.espnLeagues && leagueId.startsWith('espn:')) {
      const live = await fetchEspnStandings(opts.espnLeagues, leagueId, reader ?? undefined);
      return live ? reply.send(live) : reply.code(502).send(unavailable);
    }
    if (opts.yahooApi && reader && LEAGUE_KEY.test(leagueId)) {
      const live = await fetchYahooStandings(opts.yahooApi, reader, leagueId);
      return live ? reply.send(live) : reply.code(502).send(unavailable);
    }
    return reply.code(502).send(unavailable);
  });
}
