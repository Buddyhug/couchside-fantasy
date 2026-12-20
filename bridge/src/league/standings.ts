import type { FastifyInstance } from 'fastify';
import type { Fetch } from '../yahoo/oauth.js';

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
      teamName: (r.owner_id ? userMap.get(r.owner_id) : undefined) ?? `Team ${r.roster_id}`,
      wins: r.settings?.wins ?? 0,
      losses: r.settings?.losses ?? 0,
      ties: r.settings?.ties ?? 0,
      pointsFor: Number(((r.settings?.fpts ?? 0) + (r.settings?.fpts_decimal ?? 0) / 100).toFixed(2)),
      pointsAgainst: Number(((r.settings?.fpts_against ?? 0) + (r.settings?.fpts_against_decimal ?? 0) / 100).toFixed(2)),
      streak: '',
      playoffSeed: i < playoffTeams,
    }));

    return {
      leagueId,
      leagueName: league.name ?? 'Sleeper League',
      week,
      playoffTeams,
      standings,
      matchups: [],
    };
  } catch {
    return null;
  }
}

export function registerStandingsRoutes(
  app: FastifyInstance,
  opts: { demoLeague: boolean; fetch?: Fetch },
): void {
  const fetchFn = opts.fetch ?? globalThis.fetch;

  app.get('/api/league/standings', async (req, reply) => {
    const q = req.query as Record<string, unknown> | undefined;
    const leagueId = typeof q?.leagueId === 'string' && q.leagueId.trim() ? q.leagueId.trim() : '';
    if (!opts.demoLeague && leagueId.startsWith('sleeper:')) {
      const live = await fetchSleeperStandings(leagueId, fetchFn);
      if (live) return reply.send(live);
    }
    return reply.send(buildDemoStandings());
  });
}
