import { describe, expect, it } from 'vitest';
import { buildMatchup } from '../src/calc/matchup.js';
import { SleeperProjectionSource } from '../src/projections/sleeper.js';
import { injuryCode, worseInjury } from '../src/sleeper/injury.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { fixtureMatchup, MAIN_LEAGUE, week14Games } from './helpers/matchup.js';

/** Entries as Sleeper's projections endpoint sends them (shape checked Dec 24, 2026), names made up. */
const entry = (id: string, first: string, last: string, position: string, team: string, injury_status: string | null) => ({
  player_id: id,
  player: { first_name: first, last_name: last, position, team, injury_status },
  stats: { pts_std: 1 },
});
const WEEK = [
  entry('11', 'Sam', 'Reed', 'WR', 'KC', 'Out'),
  entry('12', 'Sam', 'Reed', 'WR', 'NYJ', null),
  entry('13', 'Lee', 'Ott', 'RB', 'WAS', 'Doubtful'),
];
const ask = { season: '2026', week: 14, receptionPoints: 1, players: [{ id: 'x', name: 'Sam Reed', pos: 'WR', nflTeam: 'KC' }] };

describe('injury statuses from Sleeper', () => {
  it("turns Sleeper's words into the matchup's codes", () => {
    expect(['Out', 'Doubtful', 'Questionable', 'IR', 'PUP', 'Sus', 'NA', '', null].map(injuryCode)).toEqual(['O', 'D', 'Q', 'IR', 'PUP', 'SUSP', 'NA', undefined, undefined]);
  });

  it("keeps the more serious of the league's status and Sleeper's", () => {
    expect(worseInjury('Q', 'O')).toBe('O');
    expect(worseInjury('O', 'Q')).toBe('O');
    expect(worseInjury('IR-R', 'O')).toBe('IR-R');
    expect(worseInjury(undefined, 'D')).toBe('D');
    expect(worseInjury('Q', undefined)).toBe('Q');
    expect(worseInjury(undefined, undefined)).toBeUndefined();
  });

  it('finds a player by the shared ID, or by exact name, team and position, never a namesake', async () => {
    const source = new SleeperProjectionSource({ fetch: async () => new Response(JSON.stringify(WEEK)) });
    const reed = { id: '470.p.1', name: 'Sam Reed', pos: 'WR', nflTeam: 'KC' };
    expect(source.injury(reed)).toBeUndefined();
    await source.projections(ask);
    expect(source.injury(reed)).toBe('O');
    expect(source.injury(reed, '12')).toBeUndefined();
    expect(source.injury({ ...reed, nflTeam: 'NYJ' })).toBeUndefined();
    expect(source.injury({ ...reed, nflTeam: 'DAL' })).toBeUndefined();
    expect(source.injury({ id: 'espn.p.3', name: 'Lee Ott', pos: 'RB', nflTeam: 'WSH' })).toBe('D');
    expect(source.injury({ ...reed, id: 'sleeper.p.13' })).toBe('D');
    // A Sleeper league's rosters get their statuses here.
    expect(source.lookupCachedPlayer('11')).toMatchObject({ injury_status: 'Out' });
  });

  it("doesn't use statuses more than an hour old", async () => {
    let at = 0;
    const source = new SleeperProjectionSource({ fetch: async () => new Response(JSON.stringify(WEEK)), now: () => at });
    await source.projections(ask);
    at = 61 * 60_000;
    expect(source.injury({ id: 'x', name: 'Sam Reed', pos: 'WR', nflTeam: 'KC' })).toBeUndefined();
    expect(source.lookupCachedPlayer('11')).not.toHaveProperty('injury_status');
  });

  it("asks only for what changed: Sleeper's 304 keeps the week and counts as fresh", async () => {
    let at = 0;
    const sent: (string | null)[] = [];
    const fetch: Fetch = async (_url, init) => {
      sent.push(new Headers(init?.headers).get('if-none-match'));
      return sent.length === 1 ? new Response(JSON.stringify(WEEK), { headers: { etag: 'W/"a"' } }) : new Response(null, { status: 304 });
    };
    const source = new SleeperProjectionSource({ fetch, now: () => at });
    await source.projections(ask);
    at = 50 * 60_000;
    await source.warmWeek('2026', 14);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(sent).toEqual([null, 'W/"a"']);
    at = 100 * 60_000;
    expect(source.injury({ id: 'x', name: 'Sam Reed', pos: 'WR', nflTeam: 'KC' })).toBe('O');
  });

  it('puts the status on the matchup, given the shared ID', () => {
    const yahoo = fixtureMatchup();
    const target = yahoo.me.roster[0]!;
    const seen: (string | undefined)[] = [];
    const m = buildMatchup({
      yahoo,
      league: MAIN_LEAGUE,
      games: week14Games(),
      playerId: (p) => (p.id === target.id ? '99' : undefined),
      injury: (p, pid) => {
        if (p.id === target.id) seen.push(pid);
        return p.id === target.id ? 'O' : undefined;
      },
    });
    expect(seen).toEqual(['99']);
    expect(m.me.roster.find((p) => p.id === target.id)?.injuryStatus).toBe('O');
  });
});
