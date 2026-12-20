import { afterEach, describe, expect, it, vi } from 'vitest';
import { DeviceSettingsStore } from '../src/device-settings.js';
import { Devices } from '../src/devices.js';
import type { Game, GameFeed } from '../src/feed/types.js';
import { FEED_STALE_MS, LiveHub, type Cadence, type LiveHubDeps, type MatchupReader, type Peer } from '../src/live/hub.js';
import type { ProjectionRequest, ProjectionSource } from '../src/projections/types.js';
import { SleeperApiError } from '../src/sleeper/api.js';
import { EspnApiError } from '../src/espn/api.js';
import { YahooApi } from '../src/yahoo/api.js';
import { YAHOO_TOKEN_URL } from '../src/yahoo/oauth.js';
import { YahooLeagues } from '../src/yahoo/reader.js';
import { apiPaths, fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, TEST_KEY, testClock, yahooFixture, type YahooAnswer } from './helpers/bridge.js';
import { idOf, fixtureMatchup, STONE_TD, week14Games } from './helpers/matchup.js';

type Message = Record<string, any>;

/** A WebSocket as the hub sees one, keeping what it was sent. */
class FakePeer implements Peer {
  readyState = 1;
  readonly sent: Message[] = [];
  private readonly onClose: (() => void)[] = [];
  send(data: string): void {
    this.sent.push(JSON.parse(data) as Message);
  }
  once(_event: 'close', listener: () => void): this {
    this.onClose.push(listener);
    return this;
  }
  close(): void {
    this.readyState = 3;
    for (const listener of this.onClose.splice(0)) listener();
  }
  of(t: string): Message[] {
    return this.sent.filter((m) => m.t === t);
  }
  last(t: string): Message {
    const found = this.of(t).at(-1);
    if (!found) throw new Error(`no ${t} message among ${this.sent.map((m) => m.t).join(', ')}`);
    return found;
  }
}

/** Slow enough that no timer fires during a test: the tests read with refresh(). */
const BY_HAND: Cadence = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000, firstReadWaitMs: 2_000 };

const SCOREBOARD = 'league/470.l.10001/scoreboard';
const ROSTER_3 = 'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14';
const ROSTER_8 = 'team/470.l.10001.t.8/roster;week=14/players/stats;type=week;week=14';
const LEAGUE_READS = ['users;use_login=1/games;game_keys=nfl/leagues', 'users;use_login=1/games;game_keys=nfl/teams', 'league/470.l.10001/settings', 'league/470.l.20002/settings'];

let hubs: LiveHub[] = [];
afterEach(() => {
  for (const hub of hubs) hub.close();
  hubs = [];
  vi.useRealTimers();
});

function setup(options: { routes?: Record<string, YahooAnswer | YahooAnswer[]>; hub?: Partial<LiveHubDeps>; cadence?: Partial<Cadence> } = {}) {
  const clock = testClock(Date.parse('2026-12-13T22:40:00.000Z'));
  const yahoo = fakeYahooApi({ ...leagueRoutes(), ...options.routes });
  const db = memoryDb();
  const { deviceId, tokens } = pairedDevice(db, clock.now, yahoo.fetch);
  const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: clock.now });
  settings.save(deviceId, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' });
  const warnings: string[] = [];
  const live = new LiveHub({
    yahoo: new YahooLeagues({ api: new YahooApi({ tokens, fetch: yahoo.fetch }), now: clock.now }),
    following: (id) => settings.following(id),
    now: clock.now,
    log: { warn: (_details, message) => warnings.push(message) },
    cadence: { ...BY_HAND, ...options.cadence },
    ...options.hub,
  });
  hubs.push(live);
  live.setGames(week14Games());
  return { live, deviceId, yahoo, clock, settings, db, warnings };
}

async function connected(live: LiveHub, deviceId: string): Promise<FakePeer> {
  const peer = new FakePeer();
  await live.connect(peer, deviceId);
  return peer;
}

describe('the snapshot', () => {
  it("sends a device that follows nothing yet this week's games, and no matchup", async () => {
    const { live, db, clock, yahoo } = setup();
    const { deviceId } = new Devices(db, clock.now).add();
    const peer = await connected(live, deviceId);
    expect(peer.sent).toEqual([
      { t: 'snapshot', v: 1, following: null, matchup: null, teams: [], games: week14Games(), matches: [], chat: { recent: [] }, presence: [] },
    ]);
    expect(yahoo.calls).toHaveLength(0);
  });

  it('reads the matchup the device follows from Yahoo before sending it', async () => {
    const { live, deviceId, yahoo } = setup();
    const peer = await connected(live, deviceId);
    expect(peer.sent).toHaveLength(1);
    expect(peer.last('snapshot')).toMatchObject({
      following: { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' },
      matchup: {
        leagueName: 'Made-up Main League',
        scoring: '½-PPR Superflex',
        me: { teamName: 'Couch Potatoes', points: 85.9, projectedFinal: 97.9 },
        opp: { teamName: 'Taco <Tuesday> & Co', points: 79.4, projectedFinal: 88.7 },
        winChance: 71,
        winHistory: [{ at: '2026-12-13T22:40:00.000Z', value: 71, reason: 'In progress' }],
      },
    });
    expect(apiPaths(yahoo.calls).sort()).toEqual([...LEAGUE_READS, SCOREBOARD, ROSTER_3, ROSTER_8].sort());
  });

  it('reads Yahoo once for two devices following the same team', async () => {
    const { live, deviceId, yahoo, db, clock, settings } = setup();
    const second = pairedDevice(db, clock.now, yahoo.fetch).deviceId;
    settings.save(second, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' });
    await connected(live, deviceId);
    const peer = await connected(live, second);
    expect(peer.last('snapshot').matchup.me.points).toBe(85.9);
    expect(apiPaths(yahoo.calls).filter((p) => p === SCOREBOARD)).toHaveLength(1);
  });

  it("starts a device over on its new team's matchup when its settings change", async () => {
    const { live, deviceId, settings } = setup();
    const peer = await connected(live, deviceId);
    settings.save(deviceId, { leagueId: '470.l.10001', teamId: '470.l.10001.t.8' });
    live.settingsChanged(deviceId);
    await vi.waitFor(() => expect(peer.of('snapshot')).toHaveLength(2));
    expect(peer.last('snapshot')).toMatchObject({
      following: { teamId: '470.l.10001.t.8' },
      matchup: { me: { teamName: 'Taco <Tuesday> & Co' }, opp: { teamName: 'Couch Potatoes' }, winChance: 29 },
    });
  });
});

describe('the first read', () => {
  const LEAGUE = { leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: 'PPR', myTeamId: '470.l.10001.t.3', settings: { receptionPoints: 1, superflex: false } };

  /** A promise to settle by hand. */
  function deferred<T>() {
    let resolve!: (value: T) => void;
    let reject!: (reason: unknown) => void;
    const promise = new Promise<T>((res, rej) => {
      resolve = res;
      reject = rej;
    });
    return { promise, resolve, reject };
  }

  function hubWith(reader: MatchupReader, hub: Partial<LiveHubDeps> = {}) {
    const live = new LiveHub({ yahoo: reader, following: () => ({ leagueId: '470.l.10001', teamId: '470.l.10001.t.3' }), log: { warn: () => {} }, cadence: BY_HAND, ...hub });
    hubs.push(live);
    live.setGames(week14Games());
    return live;
  }

  it('asks for the scoreboard while the league is still being read', async () => {
    const matchup = fixtureMatchup();
    const league = deferred<typeof LEAGUE>();
    const asked: string[] = [];
    const live = hubWith({
      league: () => (asked.push('league'), league.promise),
      scoreboard: async () => (asked.push('scoreboard'), matchup),
      rosters: async () => (asked.push('rosters'), matchup),
    });
    const peer = new FakePeer();
    const connecting = live.connect(peer, 'tv');
    await vi.waitFor(() => expect(asked).toEqual(['league', 'scoreboard']));
    league.resolve(LEAGUE);
    await connecting;
    expect(asked).toEqual(['league', 'scoreboard', 'rosters']);
    expect(peer.last('snapshot').matchup.me.points).toBe(85.9);
  });

  it("asks only for the scoreboard once it holds the league", async () => {
    const matchup = fixtureMatchup();
    let leagueReads = 0;
    const live = hubWith({
      league: async () => (leagueReads++, LEAGUE),
      scoreboard: async () => matchup,
      rosters: async () => matchup,
    });
    await connected(live, 'tv');
    await live.refresh();
    expect(leagueReads).toBe(1);
  });

  it("says the account has no team in the league, not what the scoreboard said, when both fail", async () => {
    const live = hubWith({
      league: async () => undefined,
      scoreboard: async () => {
        throw new Error('the scoreboard read failed too');
      },
      rosters: async () => fixtureMatchup(),
    });
    const peer = await connected(live, 'tv');
    expect(peer.last('error')).toMatchObject({ code: 'yahoo_error', message: "This device's Yahoo account has no team in that league this season." });
  });

  it("starts the week's projections downloading while the rosters are read", async () => {
    const matchup = fixtureMatchup();
    const rosters = deferred<typeof matchup>();
    const warmed: [string, number][] = [];
    const source: ProjectionSource = {
      projections: async () => new Map(),
      warmWeek: async (season, week) => {
        warmed.push([season, week]);
      },
    };
    const live = hubWith({ league: async () => LEAGUE, scoreboard: async () => matchup, rosters: () => rosters.promise }, { projections: source });
    const connecting = live.connect(new FakePeer(), 'tv');
    await vi.waitFor(() => expect(warmed).toEqual([['2026', 14]]));
    rosters.resolve(matchup);
    await connecting;
  });

  it("doesn't mind a projection source that can't warm a week, or fails to", async () => {
    const matchup = fixtureMatchup();
    const failing: ProjectionSource = {
      projections: async () => new Map(),
      warmWeek: async () => {
        throw new Error('Sleeper is down');
      },
    };
    for (const source of [failing, { projections: async () => new Map() }]) {
      const live = hubWith({ league: async () => LEAGUE, scoreboard: async () => matchup, rosters: async () => matchup }, { projections: source });
      const peer = await connected(live, 'tv');
      expect(peer.last('snapshot').matchup.me.points).toBe(85.9);
    }
  });
});

describe('the deltas', () => {
  it('sends each game that changes, then the matchup when it changes with it', async () => {
    const { live, deviceId } = setup();
    const peer = await connected(live, deviceId);
    // KC drives into the red zone at Denver: Jordan Lane (KC) is in the red zone.
    const games = week14Games().map((g): Game => (g.id === '990011' ? { ...g, offense: 'away', down: 1, distance: 10, yardLine: 'DEN 18', redZone: true } : g));
    live.setGames(games);
    expect(peer.sent.map((m) => m.t)).toEqual(['snapshot', 'game', 'matchup']);
    expect(peer.last('game').game).toMatchObject({ id: '990011', redZone: true, yardLine: 'DEN 18' });
    const lane = peer.last('matchup').matchup.me.roster.find((p: Message) => p.name === 'Jordan Lane');
    expect(lane.state).toBe('redzone');
  });

  it('sends nothing when the games come back the same', async () => {
    const { live, deviceId } = setup();
    const peer = await connected(live, deviceId);
    live.setGames(week14Games());
    expect(peer.sent).toHaveLength(1);
  });

  it('reads only the scoreboard while the score holds, and both rosters once it moves', async () => {
    const { live, deviceId, yahoo } = setup({ routes: { [SCOREBOARD]: [{ body: yahooFixture('api-scoreboard') }, { body: yahooFixture('api-scoreboard') }, STONE_TD.scoreboard], [ROSTER_3]: [{ body: yahooFixture('api-roster-3') }, STONE_TD.roster3] } });
    const peer = await connected(live, deviceId);
    const before = yahoo.calls.length;

    await live.refresh();
    expect(apiPaths(yahoo.calls.slice(before))).toEqual([SCOREBOARD]);
    expect(peer.sent).toHaveLength(1);

    await live.refresh();
    expect(apiPaths(yahoo.calls.slice(before + 1)).sort()).toEqual([SCOREBOARD, ROSTER_3, ROSTER_8].sort());
    const { matchup } = peer.last('matchup');
    expect(matchup.me.points).toBe(92.4);
    expect(matchup.winChance).toBe(80);
    expect(matchup.winHistory.map((p: Message) => [p.value, p.reason])).toEqual([
      [71, 'In progress'],
      [80, 'Stone +6.5'],
    ]);
  });

  it('reads the rosters again after a while even when the score holds, for the bench', async () => {
    const { live, deviceId, yahoo, clock } = setup({ cadence: { rostersMs: 120_000 } });
    await connected(live, deviceId);
    clock.advance(120_000);
    const before = yahoo.calls.length;
    await live.refresh();
    expect(apiPaths(yahoo.calls.slice(before)).sort()).toEqual([SCOREBOARD, ROSTER_3, ROSTER_8].sort());
  });

  it('answers a TV that comes back at once with what it holds, and sends what the fresh read changed after', async () => {
    const { live, deviceId, yahoo, clock } = setup({
      routes: { [SCOREBOARD]: [{ body: yahooFixture('api-scoreboard') }, STONE_TD.scoreboard], [ROSTER_3]: [{ body: yahooFixture('api-roster-3') }, STONE_TD.roster3] },
      cadence: { yahooLiveMs: 60_000, yahooQuietMs: 60_000 },
    });
    const first = await connected(live, deviceId);
    first.close();
    // Away long enough that the matchup is due a fresh read.
    clock.advance(60_000);
    const before = yahoo.calls.length;

    const peer = new FakePeer();
    const connecting = live.connect(peer, deviceId);
    // Sent before Yahoo answered: the TV doesn't wait on the read.
    expect(peer.sent.map((m) => m.t)).toEqual(['snapshot']);
    expect(peer.last('snapshot').matchup.me.points).toBe(85.9);

    await connecting;
    expect(apiPaths(yahoo.calls.slice(before))).toContain(SCOREBOARD);
    expect(peer.last('matchup').matchup.me.points).toBe(92.4);
  });

  it('still waits for the first read when it holds nothing yet', async () => {
    const { live, deviceId } = setup();
    const peer = new FakePeer();
    const connecting = live.connect(peer, deviceId);
    expect(peer.sent).toHaveLength(0);
    await connecting;
    expect(peer.last('snapshot').matchup.me.points).toBe(85.9);
  });

  it('starts every device over when the feed moves on to another week', async () => {
    const { live, deviceId } = setup();
    const peer = await connected(live, deviceId);
    const nextWeek = week14Games().map((g): Game => ({ ...g, id: `${g.id}-15`, week: 15, status: 'pre', redZone: false }));
    live.setGames(nextWeek);
    await vi.waitFor(() => expect(peer.of('snapshot')).toHaveLength(2));
    expect(peer.of('game')).toHaveLength(0);
    expect(peer.last('snapshot').games[0].week).toBe(15);
  });
});

describe('when Yahoo gives no data', () => {
  it('tells the device to pair again when Yahoo signs it out, and sends it no more of the league', async () => {
    const { live, deviceId, yahoo, clock } = setup({ routes: { [YAHOO_TOKEN_URL]: { status: 400, body: yahooFixture('oauth-invalid-grant') } } });
    const peer = await connected(live, deviceId);
    clock.advance(2 * 3_600_000); // the access token has run out, and Yahoo won't renew it
    await live.refresh();
    expect(peer.last('error')).toEqual({ t: 'error', v: 1, code: 'yahoo_reauth_required', message: 'Yahoo signed this device out. Pair it again.' });

    const before = yahoo.calls.length;
    await live.refresh();
    expect(yahoo.calls).toHaveLength(before); // nobody left to read with
    live.setGames(week14Games().map((g): Game => (g.id === '990011' ? { ...g, redZone: true, offense: 'away' } : g)));
    expect(peer.of('matchup')).toHaveLength(0);

    const again = await connected(live, deviceId);
    expect(again.sent.map((m) => [m.t, m.t === 'error' ? m.code : m.matchup])).toEqual([
      ['snapshot', null],
      ['error', 'yahoo_reauth_required'],
    ]);
  });

  it('says once that Yahoo is out, and sends the matchup again when it answers', async () => {
    const ok = { body: yahooFixture('api-scoreboard') };
    const { live, deviceId } = setup({ routes: { [SCOREBOARD]: [ok, { status: 503, body: {} }, { status: 503, body: {} }, ok] } });
    const peer = await connected(live, deviceId);
    await live.refresh();
    await live.refresh();
    expect(peer.of('error')).toEqual([
      { t: 'error', v: 1, code: 'yahoo_unavailable', message: "Yahoo can't be reached right now. The matchup will catch up when it can." },
    ]);
    await live.refresh();
    expect(peer.sent.map((m) => m.t)).toEqual(['snapshot', 'error', 'matchup']);
    expect(peer.last('matchup').matchup.me.points).toBe(85.9);
  });

  it('sends the snapshot without the matchup, and says why, when the first read fails', async () => {
    const { live, deviceId } = setup({ routes: { [SCOREBOARD]: { status: 999, body: {} } } });
    const peer = await connected(live, deviceId);
    expect(peer.sent.map((m) => [m.t, m.t === 'error' ? m.code : m.matchup])).toEqual([
      ['snapshot', null],
      ['error', 'yahoo_unavailable'],
    ]);
    expect(peer.last('snapshot').games).toHaveLength(12);
  });
});

describe('when the game feed fails', () => {
  /** A feed that gives each answer in turn: games, or an Error to throw. The last one repeats. */
  function scripted(...answers: (Game[] | Error)[]): GameFeed & { polls: number } {
    const feed = {
      polls: 0,
      games: async () => {
        const answer = answers[Math.min(feed.polls++, answers.length - 1)]!;
        if (answer instanceof Error) throw answer;
        return answer;
      },
    };
    return feed;
  }

  it("keeps a game the feed leaves out of an answer for the same week, rather than starting every device over", async () => {
    const moved = week14Games().map((g): Game => (g.id === '990011' ? { ...g, homeScore: g.homeScore + 7 } : g));
    const answer = moved.filter((g) => g.id !== '990012');
    const { live, deviceId, warnings } = setup({ hub: { feed: scripted(week14Games(), answer) } });
    const peer = await connected(live, deviceId);
    await live.refresh();
    expect(peer.of('snapshot')).toHaveLength(1);
    expect(peer.of('game').map((m) => m.game.id)).toEqual(['990011']);
    expect(peer.last('snapshot').games).toHaveLength(12);
    expect(warnings).toContain('the game feed left out games it listed before; keeping their last state');
    const again = await connected(live, deviceId);
    expect(again.last('snapshot').games.map((g: Game) => g.id)).toEqual(week14Games().map((g) => g.id));
  });

  it('still starts every device over when the feed moves on to another week', async () => {
    const nextWeek = week14Games()
      .slice(0, 3)
      .map((g): Game => ({ ...g, id: `${g.id}-15`, week: 15, status: 'pre', redZone: false }));
    const { live, deviceId } = setup({ hub: { feed: scripted(nextWeek) } });
    const peer = await connected(live, deviceId);
    await vi.waitFor(() => expect(peer.last('snapshot').games.map((g: Game) => g.id)).toEqual(nextWeek.map((g) => g.id)));
  });

  it('counts an answer with no games as a failed poll while games are still to finish', async () => {
    const { live, deviceId, warnings } = setup({ hub: { feed: scripted([]) } });
    const peer = await connected(live, deviceId);
    expect(peer.last('snapshot').games).toHaveLength(12);
    expect(warnings).toEqual(['the game feed gave no games']);
  });

  it('tells devices once that the games are stale after 30 seconds of failures during games, and again when the feed is back', async () => {
    const feed = scripted(new Error('ESPN scoreboard answered HTTP 503'), new Error('timeout'), new Error('timeout'), new Error('timeout'), week14Games());
    const { live, deviceId, clock, warnings } = setup({ hub: { feed } });
    const failedAt = new Date(clock.now()).toISOString();
    const peer = await connected(live, deviceId);
    clock.advance(FEED_STALE_MS - 5_000);
    await live.refresh();
    expect(peer.of('feed')).toHaveLength(0);
    clock.advance(5_000);
    await live.refresh();
    const stale = { t: 'feed', v: 1, staleSince: failedAt, message: "ESPN's scoreboard isn't answering. Game clocks and scores may be behind." };
    expect(peer.of('feed')).toEqual([stale]);

    const late = await connected(live, deviceId);
    expect(late.sent.map((m) => m.t)).toEqual(['snapshot', 'feed']);
    expect(late.last('feed')).toEqual(stale);

    await live.refresh();
    expect(peer.of('feed')).toEqual([stale, { t: 'feed', v: 1, staleSince: null }]);
    expect(late.last('feed')).toEqual({ t: 'feed', v: 1, staleSince: null });
    expect(warnings.filter((w) => w === 'the game feed gave no games')).toHaveLength(1);
    expect(feed.polls).toBe(5);
  });

  it("doesn't call the games stale when none is on or about to start", async () => {
    const quiet = week14Games().map((g): Game => ({ ...g, status: 'final', redZone: false }));
    const { live, deviceId, clock } = setup({ hub: { feed: scripted(new Error('down')) } });
    live.setGames(quiet);
    const peer = await connected(live, deviceId);
    clock.advance(10 * 60_000);
    await live.refresh();
    expect(peer.of('feed')).toHaveLength(0);
  });

  it('waits twice as long after each failure in a row, up to a minute', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'Date'] });
    const times: number[] = [];
    const feed: GameFeed = {
      games: async () => {
        times.push(Date.now());
        throw new Error('down');
      },
    };
    const { live, db, clock } = setup({ hub: { feed }, cadence: { feedLiveMs: 1_000, feedQuietMs: 3_600_000 } });
    const { deviceId } = new Devices(db, clock.now).add();
    await connected(live, deviceId);
    await vi.advanceTimersByTimeAsync(4 * 60_000);
    const gaps = times.slice(1).map((t, i) => t - times[i]!);
    expect(gaps.slice(0, 7)).toEqual([2_000, 4_000, 8_000, 16_000, 32_000, 60_000, 60_000]);
  });
});

describe('when Sleeper gives no data', () => {
  /** A Sleeper league's matchup (the fixture's numbers), whose scoreboard reads fail with each of `failures` in turn. */
  function sleeperHub(failures: unknown[]) {
    const matchup = fixtureMatchup();
    let reads = 0;
    const reader: MatchupReader = {
      league: async () => ({ leagueId: 'sleeper:118', name: 'Made-up Sleeper League', season: '2026', scoring: 'PPR', myTeamId: '470.l.10001.t.3', settings: { receptionPoints: 1, superflex: false } }),
      scoreboard: async () => {
        const failure = failures[reads++];
        if (failure !== undefined) throw failure;
        return matchup;
      },
      rosters: async () => matchup,
    };
    const warnings: string[] = [];
    const live = new LiveHub({ yahoo: reader, following: () => ({ leagueId: 'sleeper:118', teamId: '470.l.10001.t.3' }), log: { warn: (_d, m) => warnings.push(m) }, cadence: BY_HAND });
    hubs.push(live);
    live.setGames(week14Games());
    return { live, warnings };
  }

  it("names Sleeper, not Yahoo, once, and sends the matchup again when Sleeper answers", async () => {
    const down = new SleeperApiError('Sleeper answered HTTP 503', 503);
    const { live, warnings } = sleeperHub([down, down]);
    const peer = await connected(live, 'tv');
    await live.refresh();
    expect(peer.of('error')).toEqual([
      { t: 'error', v: 1, code: 'sleeper_unavailable', message: "Sleeper can't be reached right now. The matchup will catch up when it can." },
    ]);
    await live.refresh();
    expect(peer.last('matchup').matchup.me.points).toBe(85.9);
    expect(warnings).toContain('Sleeper gave no data');
    expect(JSON.stringify(peer.sent)).not.toContain('Yahoo');
  });

  it('counts a network failure as Sleeper being out, and a 429 as being asked to slow down', async () => {
    const offline = sleeperHub([new TypeError('fetch failed')]);
    expect((await connected(offline.live, 'tv')).last('error').code).toBe('sleeper_unavailable');
    const busy = sleeperHub([new SleeperApiError('Sleeper answered HTTP 429', 429)]);
    expect((await connected(busy.live, 'tv')).last('error')).toMatchObject({ code: 'sleeper_unavailable', message: expect.stringContaining('slow down') });
  });

  it("says the bridge couldn't read the matchup from Sleeper when the adapter itself fails", async () => {
    const { live } = sleeperHub([new Error('unexpected shape')]);
    expect((await connected(live, 'tv')).last('error')).toEqual({ t: 'error', v: 1, code: 'sleeper_error', message: "The bridge couldn't read this matchup from Sleeper." });
  });
});

describe('when ESPN gives no data', () => {
  /** A public ESPN league's matchup (the fixture's numbers), whose scoreboard reads fail with each of `failures` in turn. */
  function espnHub(failures: unknown[]) {
    const matchup = fixtureMatchup();
    let reads = 0;
    const reader: MatchupReader = {
      league: async () => ({ leagueId: 'espn:368876', name: 'Made-up ESPN League', season: '2026', scoring: 'PPR', myTeamId: 'espn:368876.t.2', settings: { receptionPoints: 1, superflex: false } }),
      scoreboard: async () => {
        const failure = failures[reads++];
        if (failure !== undefined) throw failure;
        return matchup;
      },
      rosters: async () => matchup,
    };
    const warnings: string[] = [];
    const live = new LiveHub({ yahoo: reader, following: () => ({ leagueId: 'espn:368876', teamId: 'espn:368876.t.2' }), log: { warn: (_d, m) => warnings.push(m) }, cadence: BY_HAND });
    hubs.push(live);
    live.setGames(week14Games());
    return { live, warnings };
  }

  it('names ESPN, not Yahoo, and sends the matchup again when ESPN answers', async () => {
    const down = new EspnApiError('ESPN answered HTTP 503', 'unavailable', 503);
    const { live, warnings } = espnHub([down, down]);
    const peer = await connected(live, 'tv');
    await live.refresh();
    expect(peer.of('error')).toEqual([{ t: 'error', v: 1, code: 'espn_unavailable', message: "ESPN can't be reached right now. The matchup will catch up when it can." }]);
    await live.refresh();
    expect(peer.last('matchup').matchup.me.points).toBe(85.9);
    expect(warnings).toContain('ESPN gave no data');
    expect(JSON.stringify(peer.sent)).not.toContain('Yahoo');
  });

  it('says when a league went private, when ESPN asks to slow down, and when the adapter fails', async () => {
    const closed = espnHub([new EspnApiError('This ESPN league is private.', 'private', 401)]);
    expect((await connected(closed.live, 'tv')).last('error')).toMatchObject({ code: 'espn_private', message: expect.stringContaining('private') });
    const busy = espnHub([new EspnApiError('ESPN answered HTTP 429', 'unavailable', 429)]);
    expect((await connected(busy.live, 'tv')).last('error')).toMatchObject({ code: 'espn_unavailable', message: expect.stringContaining('slow down') });
    const offline = espnHub([new TypeError('fetch failed')]);
    expect((await connected(offline.live, 'tv')).last('error').code).toBe('espn_unavailable');
    const broken = espnHub([new Error('unexpected shape')]);
    expect((await connected(broken.live, 'tv')).last('error')).toEqual({ t: 'error', v: 1, code: 'espn_error', message: "The bridge couldn't read this matchup from ESPN." });
  });
});

describe('polling', () => {
  it('stops reading Yahoo once the last device following the matchup has gone', async () => {
    const { live, deviceId, yahoo } = setup();
    const peer = await connected(live, deviceId);
    peer.close();
    const before = yahoo.calls.length;
    await live.refresh();
    expect(yahoo.calls).toHaveLength(before);
  });

  it('polls the feed while a device is connected, at the live pace during games, and stops when none is', async () => {
    let polls = 0;
    let answering = false;
    const feed: GameFeed = {
      games: async () => {
        polls++;
        answering = true;
        await new Promise((resolve) => setTimeout(resolve, 15));
        answering = false;
        return week14Games();
      },
    };
    const { live, db, clock } = setup({ hub: { feed }, cadence: { feedLiveMs: 5, feedQuietMs: 3_600_000 } });
    const { deviceId } = new Devices(db, clock.now).add();
    const peer = await connected(live, deviceId);
    expect(polls).toBe(1);
    await vi.waitFor(() => expect(polls).toBeGreaterThanOrEqual(4));
    // Leave while the feed is answering: that poll must not set up another.
    await vi.waitFor(() => expect(answering).toBe(true));
    peer.close();
    const after = polls;
    await new Promise((resolve) => setTimeout(resolve, 100));
    expect(polls).toBe(after);
  });

  it('reads Yahoo at the live pace once a starter is playing', async () => {
    const { live, deviceId, yahoo } = setup({ cadence: { yahooLiveMs: 15, yahooQuietMs: 3_600_000 } });
    await connected(live, deviceId);
    await vi.waitFor(() => expect(apiPaths(yahoo.calls).filter((p) => p === SCOREBOARD).length).toBeGreaterThanOrEqual(3));
  });

  it('goes to the live pace when a game with a starter in it kicks off', async () => {
    const before = week14Games().map((g): Game => (g.status === 'final' ? g : { ...g, status: 'pre', redZone: false, homeScore: 0, awayScore: 0 }));
    const { live, deviceId, yahoo } = setup({ cadence: { yahooLiveMs: 15, yahooQuietMs: 3_600_000 } });
    live.setGames(before);
    await connected(live, deviceId);
    await new Promise((resolve) => setTimeout(resolve, 50));
    expect(apiPaths(yahoo.calls).filter((p) => p === SCOREBOARD)).toHaveLength(1);
    live.setGames(week14Games());
    await vi.waitFor(() => expect(apiPaths(yahoo.calls).filter((p) => p === SCOREBOARD).length).toBeGreaterThanOrEqual(3));
  });

  it('reads again when asked during a read, after it and once however many ask', async () => {
    const yahoo = fixtureMatchup();
    const gates: (() => void)[] = [];
    let reads = 0;
    const reader: MatchupReader = {
      league: async () => ({ leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: '½-PPR Superflex', myTeamId: '470.l.10001.t.3', settings: { receptionPoints: 0.5, superflex: true } }),
      scoreboard: async () => {
        reads++;
        await new Promise<void>((resolve) => gates.push(resolve));
        return yahoo;
      },
      rosters: async () => yahoo,
    };
    const live = new LiveHub({ yahoo: reader, following: () => ({ leagueId: '470.l.10001', teamId: '470.l.10001.t.3' }), log: { warn: () => undefined }, cadence: BY_HAND });
    hubs.push(live);
    live.setGames(week14Games());
    const peer = new FakePeer();
    const connecting = live.connect(peer, 'device');
    await vi.waitFor(() => expect(gates).toHaveLength(1));
    gates.shift()!();
    await connecting;

    const first = live.refresh();
    await vi.waitFor(() => expect(gates).toHaveLength(1));
    const second = live.refresh();
    const third = live.refresh();
    expect(reads).toBe(2); // the later ones wait for the read under way
    gates.shift()!();
    await vi.waitFor(() => expect(gates).toHaveLength(1));
    expect(reads).toBe(3);
    gates.shift()!();
    await Promise.all([first, second, third]);
    expect(reads).toBe(3);
  });

  it('keeps the quiet pace while no starter is playing', async () => {
    const allOver = week14Games().map((g): Game => ({ ...g, status: 'final', quarter: 4, redZone: false }));
    const { live, deviceId, yahoo } = setup({ cadence: { yahooLiveMs: 15, yahooQuietMs: 3_600_000 } });
    live.setGames(allOver);
    await connected(live, deviceId);
    await new Promise((resolve) => setTimeout(resolve, 80));
    expect(apiPaths(yahoo.calls).filter((p) => p === SCOREBOARD)).toHaveLength(1);
  });
});

describe('player projections', () => {
  it("asks the projection source about the matchup's players, by the league's scoring, and uses what it gives", async () => {
    const asked: ProjectionRequest[] = [];
    const yahoo = fixtureMatchup();
    const byName: Record<string, number> = { 'Avery Stone': 20, 'Jordan Lane': 13, 'Casey Ford': 11, 'Riley Brooks': 12, 'Blake Turner': 16, 'Lee Foster': 17, 'Max Rivera': 8, Denver: 7 };
    const source: ProjectionSource = {
      projections: async (request) => {
        asked.push(request);
        return new Map(Object.entries(byName).map(([name, points]) => [idOf(yahoo, name), points]));
      },
    };
    const { live, deviceId } = setup({ hub: { projections: source } });
    const peer = await connected(live, deviceId);
    expect(asked).toHaveLength(1);
    expect(asked[0]).toMatchObject({ season: '2026', week: 14, receptionPoints: 0.5 });
    expect(asked[0]!.players).toHaveLength(24);
    expect(asked[0]!.players[0]).toEqual({ id: '470.p.40001', name: 'Avery Stone', pos: 'QB', nflTeam: 'PHI' });
    expect(peer.last('snapshot').matchup).toMatchObject({ playerProjections: true, me: { projectedFinal: 99.2 }, opp: { projectedFinal: 91.6 } });
  });

  it('falls back on the team projections when the source fails', async () => {
    const source: ProjectionSource = {
      projections: async () => {
        throw new Error('the source is down');
      },
    };
    const { live, deviceId, warnings } = setup({ hub: { projections: source } });
    const peer = await connected(live, deviceId);
    expect(peer.last('snapshot').matchup).toMatchObject({ playerProjections: false, me: { projectedFinal: 97.9 } });
    expect(warnings).toContain('the projection source gave no projections');
  });
});
