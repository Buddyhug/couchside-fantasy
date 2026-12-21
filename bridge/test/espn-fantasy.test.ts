import { readFileSync } from 'node:fs';
import Fastify from 'fastify';
import { describe, expect, it } from 'vitest';
import { EspnLeagueStore, MAX_ESPN_LEAGUES } from '../src/espn/accounts.js';
import { currentPeriod, EspnLeagues, nflSeason } from '../src/espn/adapter.js';
import { EspnApiError, EspnFantasyApi, type EspnLeague } from '../src/espn/api.js';
import { espnScoringRules, leagueSettings, teamName } from '../src/espn/parse.js';
import { registerEspnRoutes } from '../src/espn/routes.js';
import { LiveHub } from '../src/live/hub.js';
import { scoreByRules, scoreProjection } from '../src/projections/sleeper.js';
import { espnProvider, yahooProvider } from '../src/providers/adapters.js';
import { Providers } from '../src/providers/registry.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb } from './helpers/bridge.js';

/**
 * Real answers from ESPN's fantasy API for a public 2018 league, from the MIT-licensed
 * espn-api project's test data, trimmed, with every league, team and manager name made up
 * (test/fixtures/README.md, espn/).
 */
const fixture = (name: string): EspnLeague => JSON.parse(readFileSync(new URL(`./fixtures/espn/${name}.json`, import.meta.url), 'utf8')) as EspnLeague;

/**
 * The league read as it would have answered during week 13, when the boxscore answer was
 * captured. The real answer was read after the season, at scoring period 18.
 */
function leagueInWeek13(): EspnLeague {
  const league = fixture('league-2018');
  return { ...league, scoringPeriodId: 13, status: { ...league.status, currentMatchupPeriod: 13, latestScoringPeriod: 13 } };
}

type Call = { kind: 'league' | 'boxscores'; season: string; leagueId: string; week?: number; period?: number };

function fakeApi(overrides: Record<string, Error> = {}) {
  const calls: Call[] = [];
  const api = {
    league: async (season: string, leagueId: string) => {
      calls.push({ kind: 'league', season, leagueId });
      if (overrides[leagueId]) throw overrides[leagueId];
      return { ...leagueInWeek13(), id: Number(leagueId) };
    },
    boxscores: async (season: string, leagueId: string, week: number, period: number) => {
      calls.push({ kind: 'boxscores', season, leagueId, week, period });
      return { ...fixture('boxscore-2018-week13'), id: Number(leagueId) };
    },
  };
  return { api, calls };
}

describe('EspnFantasyApi', () => {
  function fakeFetch(answer: { status?: number; body?: unknown; text?: string } | Error) {
    const seen: { url: string; headers: Record<string, string> }[] = [];
    const fetch: Fetch = async (input, init) => {
      seen.push({ url: String(input), headers: (init?.headers ?? {}) as Record<string, string> });
      if (answer instanceof Error) throw answer;
      return new Response(answer.text ?? JSON.stringify(answer.body ?? {}), { status: answer.status ?? 200 });
    };
    return { fetch, seen };
  }

  it('reads a league and a week of boxscores from the public league URL, with only GETs', async () => {
    const { fetch, seen } = fakeFetch({ body: fixture('league-2018') });
    const api = new EspnFantasyApi(fetch);
    expect((await api.league('2018', '368876')).settings?.name).toBe('Couch & Co. League');
    await api.boxscores('2018', '368876', 13, 13);
    expect(seen[0]!.url).toBe('https://lm-api-reads.fantasy.espn.com/apis/v3/games/ffl/seasons/2018/segments/0/leagues/368876?view=mTeam&view=mSettings');
    expect(seen[1]!.url).toBe(
      'https://lm-api-reads.fantasy.espn.com/apis/v3/games/ffl/seasons/2018/segments/0/leagues/368876?view=mMatchupScore&view=mScoreboard&scoringPeriodId=13',
    );
    expect(JSON.parse(seen[1]!.headers['x-fantasy-filter']!)).toEqual({ schedule: { filterMatchupPeriodIds: { value: [13] } } });
  });

  it('names why ESPN gave no league', async () => {
    const reasonFor = async (answer: Parameters<typeof fakeFetch>[0]) =>
      new EspnFantasyApi(fakeFetch(answer).fetch).league('2026', '1').then(
        () => 'ok',
        (err: EspnApiError) => err.reason,
      );
    expect(await reasonFor({ status: 401 })).toBe('private');
    expect(await reasonFor({ status: 404 })).toBe('not_found');
    expect(await reasonFor({ status: 429 })).toBe('unavailable');
    expect(await reasonFor({ status: 503 })).toBe('unavailable');
    expect(await reasonFor(new TypeError('fetch failed'))).toBe('unavailable');
    expect(await reasonFor({ text: '<html>' })).toBe('unexpected');
    expect(await reasonFor({ body: { message: 'no league' } })).toBe('unexpected');
    // ESPN answers some lookups with an array of one league.
    expect(await reasonFor({ body: [fixture('league-2018')] })).toBe('ok');
  });

  it('never puts anything but digits into the URL', async () => {
    const { fetch, seen } = fakeFetch({ body: {} });
    await expect(new EspnFantasyApi(fetch).league('2026', '1/../2')).rejects.toMatchObject({ reason: 'not_found' });
    expect(seen).toHaveLength(0);
  });
});

describe('ESPN league settings and names', () => {
  it('reads PPR, superflex, and full scoringRules from the league', () => {
    const settings = leagueSettings(fixture('league-2018'));
    expect(settings.receptionPoints).toBe(1);
    expect(settings.superflex).toBe(false);
    expect(settings.scoringRules).toMatchObject({
      pass_yd: 0.04,
      pass_td: 6,
      pass_int: -2,
      pass_2pt: 2,
      rush_yd: 0.1,
      rush_td: 6,
      rush_2pt: 2,
      rec: 1,
      rec_yd: 0.1,
      rec_td: 6,
      rec_2pt: 2,
      fum_lost: -2,
      fgm_0_19: 3,
      fgm_20_29: 3,
      fgm_30_39: 3,
      fgm_40_49: 4,
      fgm_50p: 5,
      fgmiss: -1,
      xpm: 1,
      xpmiss: -1,
      // D/ST stats read from pointsOverrides["16"]
      sack: 1,
      int: 2,
      fum_rec: 2,
      blk_kick: 2,
      safe: 2,
      pts_allow_0: 10,
    });

    const op = fixture('league-2018');
    op.settings!.rosterSettings!.lineupSlotCounts!['7'] = 1;
    op.settings!.scoringSettings!.scoringItems = [{ statId: 53, points: 0.5 }];
    expect(leagueSettings(op)).toEqual({ receptionPoints: 0.5, superflex: true, scoringRules: { rec: 0.5 } });

    const empty = fixture('league-2018');
    empty.settings!.scoringSettings!.scoringItems = [];
    expect(leagueSettings(empty)).toEqual({ receptionPoints: 0, superflex: false });
  });

  it('scores Sleeper projections with ESPN league scoringRules (e.g. 6-pt passing TDs and -2 INTs)', () => {
    const settings = leagueSettings(fixture('league-2018'));
    const projections = JSON.parse(
      readFileSync(new URL('./fixtures/sleeper/projections-2026-15.json', import.meta.url), 'utf8'),
    ) as Array<{ player?: { first_name?: string; last_name?: string }; stats?: Record<string, number> }>;
    const allen = projections.find((p) => p.player?.last_name === 'Allen')!;
    const jsn = projections.find((p) => p.player?.last_name === 'Smith-Njigba')!;

    const allenEspn = scoreProjection(allen.stats, settings.receptionPoints, settings.scoringRules)!;
    const allenStd = scoreProjection(allen.stats, settings.receptionPoints)!;
    // league-2018 gives 6 pts/pass TD (vs 4 standard) and -2/INT (vs -1 standard)
    expect(allenEspn).toBeCloseTo(25.2, 1);
    expect(allenEspn).toBeGreaterThan(allenStd);

    const jsnEspn = scoreProjection(jsn.stats, settings.receptionPoints, settings.scoringRules)!;
    expect(jsnEspn).toBeCloseTo(23.97, 1);
  });

  it('maps every D/ST tier ESPN scores, turnovers apart from fumbles, and defensive TDs', () => {
    const rules = leagueSettings(fixture('league-2018')).scoringRules!;
    // Points-allowed tiers keep ESPN's edges; 18+ used to be dropped.
    expect(rules).toMatchObject({
      pts_allow_0: 10,
      pts_allow_1_6: 9,
      pts_allow_7_13: 8,
      pts_allow_14_17: 6,
      pts_allow_18_21: 4,
      pts_allow_22_27: 2,
      pts_allow_28_34: 1,
      pts_allow_46p: -2,
      // Yards-allowed tiers have Sleeper's edges.
      yds_allow_0_100: 5,
      yds_allow_100_199: 4,
      yds_allow_200_299: 3,
      yds_allow_300_349: 2,
      yds_allow_350_399: 1,
      yds_allow_400_449: -2,
      yds_allow_450_499: -4,
      yds_allow_500_549: -6,
      yds_allow_550p: -8,
      // league-2018 scores TDs by kind (93, 103, 104), not with 94.
      def_td: 6,
    });
    expect(rules).not.toHaveProperty('pts_allow_14_20');
    // league-2018 doesn't score fumbles (68) or turnovers (73).
    expect(rules).not.toHaveProperty('fum');

    const league = fixture('league-2018');
    league.settings!.scoringSettings!.scoringItems = [
      { statId: 68, points: -1 },
      { statId: 73, points: -3 },
      { statId: 94, points: 0, pointsOverrides: { '16': 7 } },
      { statId: 103, points: 0, pointsOverrides: { '16': 6 } },
    ];
    expect(espnScoringRules(league)).toEqual({ fum: -1, def_td: 7 });
  });

  it("puts a D/ST's projected points allowed in the ESPN league's own tier", () => {
    const rules = leagueSettings(fixture('league-2018')).scoringRules!;
    const projections = JSON.parse(
      readFileSync(new URL('./fixtures/sleeper/projections-2026-15.json', import.meta.url), 'utf8'),
    ) as Array<{ player?: { position?: string }; stats?: Record<string, number> }>;
    const def = projections.find((p) => p.player?.position === 'DEF')!;
    // 13.5 allowed is 7–13 (8), 257 yards is 200–299 (3), then 2.87 sacks, 0.8 INT, 0.6 FR, 0.07 blocks, 0.2 TDs.
    expect(scoreProjection(def.stats, 1, rules)).toBeCloseTo(8 + 3 + 2.87 + 1.6 + 1.2 + 0.14 + 1.2, 2);

    // Sleeper would say 14–20 for 19 allowed; ESPN's tier is 18–21.
    expect(scoreByRules({ pts_allow: 19, pts_allow_14_20: 1 }, rules)).toBe(4);
    expect(scoreByRules({ pts_allow: 17.9, pts_allow_14_20: 1 }, rules)).toBe(6);
    expect(scoreByRules({ pts_allow: 50, pts_allow_35p: 1 }, rules)).toBe(-2);
    // A tier the league doesn't score (35–45 here) adds nothing.
    expect(scoreByRules({ pts_allow: 40, pts_allow_35p: 1 }, rules)).toBe(0);
  });

  it("leaves a Sleeper league's points-allowed tiers as Sleeper sent them", () => {
    const rules = { pts_allow_14_20: 1, pts_allow_21_27: 0 };
    expect(scoreByRules({ pts_allow: 19, pts_allow_14_20: 1 }, rules)).toBe(1);
  });

  it('uses the one team name ESPN sends since 2024, else location and nickname', () => {
    expect(teamName({ id: 1, name: 'Sofa Kings', location: 'Old', nickname: 'Name' })).toBe('Sofa Kings');
    expect(teamName({ id: 1, location: "Couch's", nickname: 'Best' })).toBe("Couch's Best");
    expect(teamName({ id: 4, abbrev: 'BEWA' })).toBe('BEWA');
    expect(teamName(undefined, 6)).toBe('Team 6');
  });

  it('knows the season and the week', () => {
    expect(nflSeason(Date.parse('2026-12-20T12:00:00Z'))).toBe('2026');
    expect(nflSeason(Date.parse('2027-01-10T12:00:00Z'))).toBe('2026');
    expect(nflSeason(Date.parse('2027-03-01T12:00:00Z'))).toBe('2027');
    expect(currentPeriod(leagueInWeek13())).toEqual({ week: 13, matchupPeriodId: 13 });
    // After the season ESPN's scoring period runs past the last week: the last week stays.
    expect(currentPeriod(fixture('league-2018'))).toEqual({ week: 16, matchupPeriodId: 16 });
  });
});

describe('EspnLeagues', () => {
  function setup(follows = [{ leagueId: '368876', teamId: 2 }], overrides: Record<string, Error> = {}) {
    const { api, calls } = fakeApi(overrides);
    let now = Date.parse('2018-12-02T20:00:00Z');
    const warned: string[] = [];
    const espn = new EspnLeagues({ api, follows: () => follows, now: () => now, log: { warn: (_o, m) => warned.push(m) } });
    return { espn, calls, warned, advance: (ms: number) => (now += ms) };
  }

  it('lists the device’s league with its team, in the season of the date', async () => {
    const { espn, calls } = setup();
    expect(await espn.leagues('tv1')).toEqual([
      {
        leagueId: 'espn:368876',
        name: 'Couch & Co. League',
        season: '2018',
        scoring: 'PPR',
        myTeamId: 'espn:368876.t.2',
        settings: leagueSettings(fixture('league-2018')),
      },
    ]);
    expect(calls[0]).toEqual({ kind: 'league', season: '2018', leagueId: '368876' });
    expect(await espn.league('tv1', 'espn:368876')).toMatchObject({ myTeamId: 'espn:368876.t.2' });
    expect(await espn.league('tv1', 'espn:999')).toBeUndefined();
    // The league read is kept: three answers, one ESPN read.
    expect(calls.filter((c) => c.kind === 'league')).toHaveLength(1);
  });

  it('reads the week’s matchup, its score and both rosters from one boxscore read', async () => {
    const { espn, calls } = setup();
    const board = await espn.scoreboard('tv1', 'espn:368876', 'espn:368876.t.2');
    expect(board).toMatchObject({
      week: 13,
      status: 'final',
      isPlayoffs: false,
      me: { teamId: 'espn:368876.t.2', teamName: 'Sofa Kings', points: 151.8, liveProjected: undefined, winProbability: undefined },
      opp: { teamId: 'espn:368876.t.11', teamName: "Couch's Best", points: 128 },
    });
    expect(board!.me).not.toHaveProperty('roster');
    expect(board!.me.projected).toBeGreaterThan(100);

    const full = await espn.rosters('tv1', board!);
    expect(calls.filter((c) => c.kind === 'boxscores')).toEqual([{ kind: 'boxscores', season: '2018', leagueId: '368876', week: 13, period: 13 }]);
    const mine = full.me.roster;
    expect(mine).toHaveLength(15);
    const mahomes = mine.find((p) => p.name === 'Patrick Mahomes');
    expect(mahomes).toMatchObject({ id: 'espn.p.3139477', name: 'Patrick Mahomes', pos: 'QB', slot: 'QB', nflTeam: 'KC', points: 41 });
    expect(mahomes?.projected).toBeGreaterThan(20);
    expect(mine.find((p) => p.name === 'Adam Humphries')).toMatchObject({ pos: 'WR', slot: 'FLEX', nflTeam: 'TB', points: 19.1 });
    expect(mine.find((p) => p.name === 'Redskins D/ST')).toMatchObject({ pos: 'DEF', slot: 'BN', nflTeam: 'WSH' });
    expect(mine.find((p) => p.name === 'Greg Zuerlein')).toMatchObject({ pos: 'K', slot: 'K', nflTeam: 'LAR' });
    expect(mine.find((p) => p.name === 'Marlon Mack')).toMatchObject({ slot: 'BN', status: 'Q' });
    // The starters add up to ESPN's score for the team, and carry ESPN's per-player projections.
    const starters = mine.filter((p) => p.slot !== 'BN' && p.slot !== 'IR');
    expect(starters).toHaveLength(9);
    expect(Math.round(starters.reduce((sum, p) => sum + p.points, 0) * 10) / 10).toBe(151.8);
    expect(starters.every((p) => typeof p.projected === 'number')).toBe(true);
    expect(full.opp.roster.length).toBeGreaterThan(9);
  });

  it('LiveHub uses ESPN native per-player projections and only asks fallback ProjectionSource for players missing one', async () => {
    const { espn } = setup();
    const asked: string[][] = [];
    const fallbackProjections = {
      projections: async (req: { players: readonly { id: string }[] }) => {
        asked.push(req.players.map((p) => p.id));
        return new Map(req.players.map((p) => [p.id, 9.5]));
      },
    };
    const hub = new LiveHub({
      yahoo: espn,
      following: () => ({ leagueId: 'espn:368876', teamId: 'espn:368876.t.2' }),
      projections: fallbackProjections,
      log: { warn: () => undefined },
      cadence: { rostersMs: 60_000 },
    });
    const sent: string[] = [];
    const socket = { readyState: 1, send: (msg: string) => sent.push(msg), once: () => undefined, close: () => undefined } as unknown as Parameters<LiveHub['connect']>[0];
    await hub.connect(socket, 'tv1');
    hub.close();

    const snap = JSON.parse(sent[0]!) as { matchup: { me: { roster: Array<{ name: string; projected: number | null }> } } };
    const mahomes = snap.matchup.me.roster.find((p) => p.name === 'Patrick Mahomes');
    expect(mahomes?.projected).toBeGreaterThan(20);
    // Fallback source was never asked for Mahomes since ESPN sent his native projection.
    expect(asked.flat()).not.toContain('espn.p.3139477');
  });

  it('finds the team on the away side too, and answers null for a team with no matchup', async () => {
    const { espn } = setup();
    const away = await espn.scoreboard('tv1', 'espn:368876', 'espn:368876.t.11');
    expect(away).toMatchObject({ me: { teamName: "Couch's Best", points: 128 }, opp: { teamName: 'Sofa Kings', points: 151.8 } });
    expect(await espn.scoreboard('tv1', 'espn:368876', 'espn:368876.t.6')).toBeNull();
  });

  it('reads ESPN again once the boxscore is a few seconds old', async () => {
    const { espn, calls, advance } = setup();
    await espn.scoreboard('tv1', 'espn:368876', 'espn:368876.t.2');
    advance(6_000);
    await espn.scoreboard('tv1', 'espn:368876', 'espn:368876.t.2');
    expect(calls.filter((c) => c.kind === 'boxscores')).toHaveLength(2);
  });

  it('leaves out a league ESPN won’t show, and throws only when every league fails', async () => {
    const closed = new EspnApiError('This ESPN league is private.', 'private', 401);
    const both = setup(
      [
        { leagueId: '111', teamId: 2 },
        { leagueId: '368876', teamId: 2 },
      ],
      { '111': closed },
    );
    expect((await both.espn.leagues('tv1')).map((l) => l.leagueId)).toEqual(['espn:368876']);
    expect(both.warned).toEqual(['ESPN gave no league']);
    const only = setup([{ leagueId: '111', teamId: 2 }], { '111': closed });
    await expect(only.espn.leagues('tv1')).rejects.toBe(closed);
    expect(await setup([]).espn.leagues('tv1')).toEqual([]);
  });

  it('asks again after a failed league read instead of keeping the failure', async () => {
    const overrides: Record<string, Error> = { '368876': new EspnApiError('down', 'unavailable', 503) };
    const { espn, calls } = setup(undefined, overrides);
    await expect(espn.read('368876')).rejects.toMatchObject({ reason: 'unavailable' });
    delete overrides['368876'];
    expect((await espn.read('368876')).id).toBe(368876);
    expect(calls.filter((c) => c.kind === 'league')).toHaveLength(2);
  });
});

describe('the ESPN provider', () => {
  it('owns espn: IDs, which Yahoo leaves alone, and lists ESPN leagues beside Yahoo’s', async () => {
    const { api } = fakeApi();
    const espn = espnProvider(new EspnLeagues({ api, follows: () => [{ leagueId: '368876', teamId: 2 }], now: () => Date.parse('2018-12-02T20:00:00Z') }));
    const yahoo = yahooProvider({
      leagues: async () => [{ leagueId: '470.l.1', name: 'Yahoo league', season: '2026', scoring: 'PPR', myTeamId: '470.l.1.t.3' }],
      league: async () => undefined,
      scoreboard: async () => null,
      rosters: async () => {
        throw new Error('not used');
      },
    });
    expect(espn.owns('espn:368876')).toBe(true);
    expect(yahoo.owns('espn:368876')).toBe(false);
    expect(espn.mustReport?.(new EspnApiError('private', 'private', 401))).toBe(true);
    expect(espn.mustReport?.(new EspnApiError('down', 'unavailable', 503))).toBe(false);

    const providers = new Providers([yahoo, espn]);
    expect((await providers.leagues('tv1')).map((l) => l.leagueId)).toEqual(['470.l.1', 'espn:368876']);
    expect(await providers.scoreboard('tv1', 'espn:368876', 'espn:368876.t.2')).toMatchObject({ me: { points: 151.8 } });
  });
});

describe('GET, PUT and DELETE /device/espn', () => {
  async function setup(overrides: Record<string, Error> = {}) {
    const app = Fastify();
    const db = memoryDb();
    db.prepare('INSERT INTO devices (id, token_hash, created_at) VALUES (?, ?, ?)').run('tv1', 'hash', '2026-12-20T12:00:00Z');
    const store = new EspnLeagueStore({ db, now: () => Date.parse('2026-12-20T12:00:00Z') });
    const { api, calls } = fakeApi(overrides);
    const espn = new EspnLeagues({ api, follows: (d) => store.list(d), now: () => Date.parse('2026-12-20T12:00:00Z') });
    const changed: string[] = [];
    registerEspnRoutes(app, {
      authenticate: (req) => (req.headers.authorization === 'Bearer tv1' ? 'tv1' : null),
      store,
      read: (leagueId) => espn.read(leagueId),
      onChanged: (deviceId) => changed.push(deviceId),
    });
    await app.ready();
    const call = (method: 'GET' | 'PUT' | 'DELETE', url: string, payload?: unknown, auth = 'Bearer tv1') =>
      app.inject({ method, url, headers: { authorization: auth }, ...(payload ? { payload: payload as object } : {}) });
    return { store, changed, calls, call };
  }

  it('shows a league’s teams, adds one with the device’s team, lists it and removes it', async () => {
    const { store, changed, call } = await setup();
    const teams = await call('GET', '/device/espn/teams?league=' + encodeURIComponent('https://fantasy.espn.com/football/league?leagueId=368876&seasonId=2026'));
    expect(teams.statusCode).toBe(200);
    expect(teams.json()).toMatchObject({ leagueId: 'espn:368876', name: 'Couch & Co. League', season: '2018' });
    expect(teams.json().teams).toHaveLength(10);
    expect(teams.json().teams[0]).toEqual({ teamId: 'espn:368876.t.1', team: 1, name: 'Gridiron Gang', owner: 'manager9', mine: false });
    expect(teams.json().teams.map((t: { name: string }) => t.name)).toContain('<Draft> Dodgers');

    const put = await call('PUT', '/device/espn', { league: '368876', team: 2 });
    expect(put.statusCode).toBe(200);
    expect(put.json()).toEqual({
      leagues: [{ leagueId: 'espn:368876', teamId: 'espn:368876.t.2', name: 'Couch & Co. League', teamName: 'Sofa Kings' }],
      max: MAX_ESPN_LEAGUES,
    });
    expect(store.list('tv1')).toEqual([{ leagueId: '368876', teamId: 2 }]);
    expect(changed).toEqual(['tv1']);

    // Picking another team in the same league changes it rather than adding a second.
    await call('PUT', '/device/espn', { league: 368876, team: '11' });
    expect(store.list('tv1')).toEqual([{ leagueId: '368876', teamId: 11 }]);
    expect((await call('GET', '/device/espn')).json().leagues[0].teamName).toBe("Couch's Best");

    expect((await call('DELETE', '/device/espn/espn:368876')).statusCode).toBe(204);
    expect(store.list('tv1')).toEqual([]);
    expect(changed).toEqual(['tv1', 'tv1', 'tv1']);
    // Removing a league the device doesn't have changes nothing.
    expect((await call('DELETE', '/device/espn/368876')).statusCode).toBe(204);
    expect(changed).toHaveLength(3);
  });

  it('refuses unpaired callers, bad input, unknown teams and more than the limit', async () => {
    const { store, call } = await setup();
    expect((await call('GET', '/device/espn', undefined, 'Bearer nope')).statusCode).toBe(401);
    expect((await call('PUT', '/device/espn', { league: '1', team: 1 }, 'Bearer nope')).statusCode).toBe(401);
    expect((await call('GET', '/device/espn/teams?league=hello')).json()).toMatchObject({ error: 'bad_request' });
    expect((await call('PUT', '/device/espn', { league: '368876' })).json()).toMatchObject({ error: 'bad_request', message: expect.stringContaining('team') });
    expect((await call('PUT', '/device/espn', { league: '368876', team: 6 })).json()).toMatchObject({ error: 'unknown_team' });
    for (let i = 1; i <= MAX_ESPN_LEAGUES; i++) store.save('tv1', String(1000 + i), 1);
    const full = await call('PUT', '/device/espn', { league: '368876', team: 2 });
    expect(full.statusCode).toBe(409);
    expect(full.json().error).toBe('too_many_leagues');
  });

  it('says when a league is private, missing or ESPN is out, without saving anything', async () => {
    const { store, call } = await setup({
      '111': new EspnApiError('This ESPN league is private.', 'private', 401),
      '222': new EspnApiError('no league', 'not_found', 404),
      '333': new EspnApiError('ESPN answered HTTP 503', 'unavailable', 503),
    });
    const closed = await call('PUT', '/device/espn', { league: '111', team: 1 });
    expect(closed.statusCode).toBe(403);
    expect(closed.json()).toMatchObject({ error: 'espn_private', message: expect.stringContaining('espn_s2 and SWID') });
    expect((await call('GET', '/device/espn/teams?league=222')).statusCode).toBe(404);
    const out = await call('PUT', '/device/espn', { league: '333', team: 1 });
    expect(out.statusCode).toBe(503);
    expect(out.headers['retry-after']).toBe('30');
    expect(store.list('tv1')).toEqual([]);
  });

  it('still lists a saved league ESPN won’t show any more, with the reason', async () => {
    const overrides: Record<string, Error> = {};
    const { store, call } = await setup(overrides);
    store.save('tv1', '111', 3);
    overrides['111'] = new EspnApiError('This ESPN league is private.', 'private', 401);
    expect((await call('GET', '/device/espn')).json().leagues).toEqual([
      { leagueId: 'espn:111', teamId: 'espn:111.t.3', name: null, teamName: null, problem: 'espn_private' },
    ]);
  });
});
