import { describe, expect, it } from 'vitest';
import { YahooApi, YahooApiError } from '../src/yahoo/api.js';
import type { JsonObject } from '../src/yahoo/json.js';
import { leagueKeyOf, parseLeagueOf, parseLeagues, parseMyTeams, parseSettings, scoringLabel } from '../src/yahoo/leagues.js';
import { LEAGUES_CACHE_MS, YahooLeagues } from '../src/yahoo/reader.js';
import { apiPaths, fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, testClock, yahooFixture, type YahooAnswer } from './helpers/bridge.js';

const content = (name: string) => (yahooFixture(name) as { fantasy_content: JsonObject }).fantasy_content;

const MY_LEAGUES = [
  { leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: '½-PPR Superflex', myTeamId: '470.l.10001.t.3' },
  { leagueId: '470.l.20002', name: 'Made-up Work League', season: '2026', scoring: 'PPR', myTeamId: '470.l.20002.t.7' },
];

function reader(routes: Record<string, YahooAnswer | YahooAnswer[]> = leagueRoutes()) {
  const clock = testClock();
  const yahoo = fakeYahooApi(routes);
  const { deviceId, tokens } = pairedDevice(memoryDb(), clock.now, yahoo.fetch);
  const leagues = new YahooLeagues({ api: new YahooApi({ tokens, fetch: yahoo.fetch }), now: clock.now });
  return { leagues, deviceId, yahoo, clock };
}

describe("reading Yahoo's leagues", () => {
  it("finds the season's leagues and the account's own teams", () => {
    expect(parseLeagues(content('api-leagues')).map((l) => l.leagueKey)).toEqual(['470.l.10001', '470.l.20002', '470.l.30003']);
    expect(parseLeagues(content('api-leagues'))[0]).toEqual({ leagueKey: '470.l.10001', name: 'Made-up Main League', season: '2026' });
    expect([...parseMyTeams(content('api-teams'))]).toEqual([
      ['470.l.10001', '470.l.10001.t.3'],
      ['470.l.20002', '470.l.20002.t.7'],
    ]);
    expect(leagueKeyOf('470.l.10001.t.3')).toBe('470.l.10001');
  });

  it("reads a league's name and season from its settings", () => {
    expect(parseLeagueOf(content('api-settings-main'))).toEqual({ leagueKey: '470.l.10001', name: 'Made-up Main League', season: '2026' });
    expect(parseLeagueOf(content('api-settings-work'))).toEqual({ leagueKey: '470.l.20002', name: 'Made-up Work League', season: '2026' });
    expect(parseLeagueOf({ league: [{ league_key: '470.l.1' }] })).toBeUndefined();
  });

  it("reads a league's points per reception and superflex spot", () => {
    expect(parseSettings(content('api-settings-main'))).toEqual({ receptionPoints: 0.5, superflex: true });
    expect(parseSettings(content('api-settings-work'))).toEqual({ receptionPoints: 1, superflex: false });
  });

  it.each([
    [1, false, 'PPR'],
    [0.5, true, '½-PPR Superflex'],
    [0, false, 'Standard'],
    [0.25, false, '0.25-PPR'],
    [0, true, 'Standard Superflex'],
  ])('names %d a reception, superflex %s, "%s"', (receptionPoints, superflex, label) => {
    expect(scoringLabel({ receptionPoints, superflex })).toBe(label);
  });

  it('lists the leagues the account has a team in, with their scoring', async () => {
    const { leagues, deviceId, yahoo } = reader();
    expect(await leagues.leagues(deviceId)).toEqual(MY_LEAGUES);
    expect(apiPaths(yahoo.calls).sort()).toEqual([
      'league/470.l.10001/settings',
      'league/470.l.20002/settings',
      'users;use_login=1/games;game_keys=nfl/leagues',
      'users;use_login=1/games;game_keys=nfl/teams',
    ]);
  });

  it('asks Yahoo again only after 10 minutes, and once however many wait', async () => {
    const { leagues, deviceId, yahoo, clock } = reader();
    await Promise.all([leagues.leagues(deviceId), leagues.leagues(deviceId)]);
    expect(yahoo.calls).toHaveLength(4);

    clock.advance(LEAGUES_CACHE_MS - 1);
    await leagues.leagues(deviceId);
    expect(yahoo.calls).toHaveLength(4);

    clock.advance(1);
    expect(await leagues.leagues(deviceId)).toEqual(MY_LEAGUES);
    expect(yahoo.calls).toHaveLength(8);
  });

  it("doesn't keep a failure", async () => {
    const routes = leagueRoutes();
    const { leagues, deviceId } = reader({
      ...routes,
      'users;use_login=1/games;game_keys=nfl/teams': [{ status: 503, body: {} }, routes['users;use_login=1/games;game_keys=nfl/teams']!],
    });
    const err = await leagues.leagues(deviceId).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(YahooApiError);
    expect((err as YahooApiError).reason).toBe('unavailable');
    expect(await leagues.leagues(deviceId)).toEqual(MY_LEAGUES);
  });
});
