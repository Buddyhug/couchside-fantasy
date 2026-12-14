import { describe, expect, it } from 'vitest';
import { YahooApi, YahooApiError } from '../src/yahoo/api.js';
import type { JsonObject } from '../src/yahoo/json.js';
import { isStarter, nflTeamOf, parseRoster, parseScoreboard, slotOf } from '../src/yahoo/matchup.js';
import { YahooLeagues } from '../src/yahoo/reader.js';
import { apiPaths, fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, testClock, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

const content = (name: string) => (yahooFixture(name) as { fantasy_content: JsonObject }).fantasy_content;
const ROSTER_3 = 'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14';

function reader(routes: Record<string, YahooAnswer> = leagueRoutes()) {
  const clock = testClock();
  const yahoo = fakeYahooApi(routes);
  const { deviceId, tokens } = pairedDevice(memoryDb(), clock.now, yahoo.fetch);
  return { leagues: new YahooLeagues({ api: new YahooApi({ tokens, fetch: yahoo.fetch }), now: clock.now }), deviceId, yahoo };
}

const sum = (points: number[]) => Math.round(points.reduce((a, b) => a + b, 0) * 100) / 100;

describe("reading the week's matchup from Yahoo", () => {
  it('finds the matchup of the team asked about, from either side', () => {
    const board = parseScoreboard(content('api-scoreboard'), '470.l.10001.t.3');
    expect(board).toEqual({
      week: 14,
      status: 'live',
      isPlayoffs: false,
      me: { teamId: '470.l.10001.t.3', teamName: 'Couch Potatoes', points: 85.9, projected: 112.4, winProbability: 0.71 },
      opp: { teamId: '470.l.10001.t.8', teamName: 'Taco <Tuesday> & Co', points: 79.4, projected: 101.25, winProbability: 0.29 },
    });
    expect(parseScoreboard(content('api-scoreboard'), '470.l.10001.t.8')?.me.teamName).toBe('Taco <Tuesday> & Co');
    expect(parseScoreboard(content('api-scoreboard'), '470.l.10001.t.5')).toBeNull();
  });

  it("reads Yahoo's live projected final when it sends one, and nothing when it doesn't", () => {
    expect(parseScoreboard(content('api-scoreboard'), '470.l.10001.t.3')?.me.liveProjected).toBeUndefined();
    const live = structuredClone(content('api-scoreboard'));
    const matchup = ((live.league as JsonObject[])[1]!.scoreboard as JsonObject)['0'] as JsonObject;
    const team = (((((matchup.matchups as JsonObject)['0'] as JsonObject).matchup as JsonObject)['0'] as JsonObject).teams as JsonObject)['0'] as JsonObject;
    ((team.team as JsonObject[])[1] as JsonObject).team_live_projected_points = { coverage_type: 'week', week: '14', total: '104.60' };
    expect(parseScoreboard(live, '470.l.10001.t.3')?.me.liveProjected).toBe(104.6);
  });

  it("keeps Yahoo's injury status, when a player has one", () => {
    const roster = parseRoster(content('api-roster-3'), 14);
    expect(roster.find((p) => p.name === 'Casey Ford')?.status).toBe('Q');
    expect(roster.find((p) => p.name === 'Cameron Wells')?.status).toBe('IR');
    expect(roster[0]).not.toHaveProperty('status');
  });

  it("reads each player's slot, team and points for the week", () => {
    const roster = parseRoster(content('api-roster-3'), 14);
    expect(roster).toHaveLength(13);
    expect(roster[0]).toEqual({ id: '470.p.40001', name: 'Avery Stone', pos: 'QB', slot: 'QB', nflTeam: 'PHI', points: 18.48 });
    expect(roster.map((p) => p.slot)).toEqual(['QB', 'WR', 'WR', 'RB', 'RB', 'TE', 'FLEX', 'SF', 'K', 'DEF', 'BN', 'BN', 'IR']);
    expect(roster.find((p) => p.slot === 'DEF')).toMatchObject({ name: 'Pittsburgh', pos: 'DEF', nflTeam: 'PIT' });
    expect(roster.find((p) => p.name === 'Casey Ford')?.nflTeam).toBe('WSH');
  });

  it("adds up to the team's points over its starters", () => {
    const board = parseScoreboard(content('api-scoreboard'), '470.l.10001.t.3')!;
    const starters = (name: string) => parseRoster(content(name), 14).filter((p) => isStarter(p.slot)).map((p) => p.points);
    expect(sum(starters('api-roster-3'))).toBe(board.me.points);
    expect(sum(starters('api-roster-8'))).toBe(board.opp.points);
  });

  it('maps Yahoo positions to the protocol slots, and abbreviations to the game feed', () => {
    expect(['W/R/T', 'W/R', 'W/T', 'Q/W/R/T', 'BN', 'IR', 'DEF', 'K', 'TE'].map(slotOf)).toEqual(['FLEX', 'FLEX', 'FLEX', 'SF', 'BN', 'IR', 'DEF', 'K', 'TE']);
    expect(['Phi', 'Was', 'KC', 'LAR', 'Jax'].map(nflTeamOf)).toEqual(['PHI', 'WSH', 'KC', 'LAR', 'JAX']);
  });

  it("refuses points for any other week rather than show them as this one's", () => {
    const answer = content('api-roster-3');
    const season = JSON.parse(JSON.stringify(answer).replaceAll('"coverage_type":"week","week":"14","total"', '"coverage_type":"season","season":"2026","total"')) as JsonObject;
    const err = (() => {
      try {
        parseRoster(season, 14);
      } catch (e) {
        return e;
      }
    })();
    expect(err).toBeInstanceOf(YahooApiError);
    expect((err as YahooApiError).message).toBe("Yahoo sent season's points where week 14's were asked for");
    expect(() => parseRoster(answer, 15)).toThrow("Yahoo sent week 14's points where week 15's were asked for");
  });

  it('reads the scoreboard, then both rosters for its week', async () => {
    const { leagues, deviceId, yahoo } = reader();
    const matchup = await leagues.matchup(deviceId, '470.l.10001', '470.l.10001.t.3');
    expect(matchup).toMatchObject({ week: 14, status: 'live', me: { teamName: 'Couch Potatoes', points: 85.9 }, opp: { teamName: 'Taco <Tuesday> & Co', projected: 101.25 } });
    expect(matchup?.me.roster).toHaveLength(13);
    expect(matchup?.opp.roster).toHaveLength(11);
    expect(apiPaths(yahoo.calls)).toEqual([
      'league/470.l.10001/scoreboard',
      ROSTER_3,
      'team/470.l.10001.t.8/roster;week=14/players/stats;type=week;week=14',
    ]);
  });

  it('gives null, and reads no rosters, for a team with no matchup this week', async () => {
    const { leagues, deviceId, yahoo } = reader();
    expect(await leagues.matchup(deviceId, '470.l.10001', '470.l.10001.t.5')).toBeNull();
    expect(apiPaths(yahoo.calls)).toEqual(['league/470.l.10001/scoreboard']);
  });

  it('asks Yahoo nothing for a team outside the league, or a key that is no key', async () => {
    const { leagues, deviceId, yahoo } = reader();
    for (const [league, team] of [
      ['470.l.10001', '470.l.20002.t.7'],
      ['470.l.10001/../x', '470.l.10001.t.3'],
      ['470.l.10001', '470.l.10001.t.3;out=x'],
    ]) {
      await expect(leagues.matchup(deviceId, league!, team!)).rejects.toMatchObject({ reason: 'not_found' });
    }
    expect(yahoo.calls).toHaveLength(0);
  });
});
