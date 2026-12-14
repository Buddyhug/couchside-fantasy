import { describe, expect, it } from 'vitest';
import { DeviceSettingsStore } from '../src/device-settings.js';
import { Devices } from '../src/devices.js';
import type { Game } from '../src/feed/types.js';
import type { RecordedAnswer, RecordingEntry } from '../src/replay/recording.js';
import { scrubYahoo, YAHOO_SOURCE } from '../src/replay/yahoo-answers.js';
import { followedMatchups, recordYahoo, type FollowedMatchup, type YahooPoll, type YahooRecorderOptions } from '../src/replay/yahoo-recorder.js';
import { YahooApi, YahooApiError, type YahooReads } from '../src/yahoo/api.js';
import { YAHOO_TOKEN_URL } from '../src/yahoo/oauth.js';
import type { JsonObject } from '../src/yahoo/json.js';
import { apiPaths, fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, TEST_KEY, testClock, yahooFixture, type YahooAnswer } from './helpers/bridge.js';
import { STONE_TD, week14Games } from './helpers/matchup.js';

const SETTINGS = 'league/470.l.10001/settings';
const SCOREBOARD = 'league/470.l.10001/scoreboard';
const ROSTER_3 = 'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14';
const ROSTER_8 = 'team/470.l.10001.t.8/roster;week=14/players/stats;type=week;week=14';
const START = Date.parse('2026-12-13T18:05:00.000Z');

const content = (name: string) => (yahooFixture(name) as { fantasy_content: JsonObject }).fantasy_content;
const allOver = (): Game[] => week14Games().map((g) => ({ ...g, status: 'final', redZone: false }));

function setup(routes: Record<string, YahooAnswer | YahooAnswer[]> = {}) {
  const clock = testClock(START);
  const yahoo = fakeYahooApi({ [YAHOO_TOKEN_URL]: { body: yahooFixture('oauth-refresh') }, ...leagueRoutes(), ...routes });
  const db = memoryDb();
  const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: clock.now });
  const follow = (teamId: string) => {
    const { deviceId, tokens } = pairedDevice(db, clock.now, yahoo.fetch);
    settings.save(deviceId, { leagueId: '470.l.10001', teamId });
    clock.advance(1000);
    return { deviceId, api: new YahooApi({ tokens, fetch: yahoo.fetch }) };
  };
  return { clock, yahoo, db, follow };
}

/** Runs the recorder for `polls` polls, then stops it, keeping what it wrote and how long it waited. */
async function record(
  clock: { now: () => number; advance: (ms: number) => void },
  options: { api: YahooReads; matchups: FollowedMatchup[]; polls: number; games?: Game[] | 'none yet'; afterPoll?: (poll: YahooPoll) => void } & Omit<
    Partial<YahooRecorderOptions>,
    'games'
  >,
) {
  const entries: RecordingEntry[] = [];
  const polls: YahooPoll[] = [];
  const waits: number[] = [];
  const controller = new AbortController();
  const { games = week14Games(), afterPoll, polls: count, ...rest } = options;
  const result = await recordYahoo({
    write: async (entry) => {
      entries.push(entry);
    },
    games: () => (games === 'none yet' ? undefined : games),
    now: clock.now,
    sleep: async (ms, signal) => {
      waits.push(ms);
      if (signal?.aborted) throw new Error('aborted');
      clock.advance(ms);
    },
    signal: controller.signal,
    onPoll: (poll) => {
      polls.push(poll);
      afterPoll?.(poll);
      if (polls.length >= count) controller.abort();
    },
    ...rest,
  });
  const answers = entries.filter((e): e is RecordedAnswer => 'body' in e).map((e) => (e.body as { answers: Record<string, JsonObject> }).answers);
  return { result, entries, answers, polls, waits };
}

describe('the matchups recorded', () => {
  it('lists each followed team once, with the devices that can read it, newest first, leaving out devices Yahoo signed out', () => {
    const { db, follow, clock } = setup();
    const a = follow('470.l.10001.t.3').deviceId;
    const c = follow('470.l.10001.t.8').deviceId;
    const b = follow('470.l.10001.t.3').deviceId;
    const signedOut = follow('470.l.10001.t.3').deviceId;
    db.prepare('UPDATE yahoo_tokens SET needs_reauth = 1 WHERE device_id = ?').run(signedOut);
    new Devices(db, clock.now).add(); // paired, but follows nothing

    expect(followedMatchups(db)).toEqual([
      { leagueId: '470.l.10001', teamId: '470.l.10001.t.3', deviceIds: [b, a] },
      { leagueId: '470.l.10001', teamId: '470.l.10001.t.8', deviceIds: [c] },
    ]);
  });
});

describe('recording Yahoo', () => {
  it("records the first poll's answers in one entry, without who the managers are", async () => {
    const { clock, follow, db, yahoo } = setup();
    const { api } = follow('470.l.10001.t.3');
    const startedAt = clock.now();
    const { entries, answers, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 1 });

    expect(entries).toHaveLength(1);
    expect(entries[0]).toMatchObject({ t: new Date(startedAt).toISOString(), source: YAHOO_SOURCE, status: 200 });
    expect(Object.keys(answers[0]!).sort()).toEqual([SETTINGS, SCOREBOARD, ROSTER_3, ROSTER_8].sort());
    expect(apiPaths(yahoo.calls).sort()).toEqual([SETTINGS, SCOREBOARD, ROSTER_3, ROSTER_8].sort());
    expect(answers[0]![SCOREBOARD]).toEqual(scrubYahoo(content('api-scoreboard')));

    const text = JSON.stringify(entries);
    expect(text).not.toContain('managers');
    expect(text).not.toContain('MADEUPGUID');
    expect(text).toContain('Taco <Tuesday> & Co'); // team names stay, as Yahoo wrote them
    expect(polls[0]).toMatchObject({ outcome: 'new', boards: [{ week: 14, me: { teamName: 'Couch Potatoes', points: 85.9 }, opp: { points: 79.4 } }] });
  });

  it('leaves out the time Yahoo took to answer, which changes every time', async () => {
    const timed = (ms: string) => {
      const body = yahooFixture('api-scoreboard') as { fantasy_content: JsonObject };
      return { body: { fantasy_content: { ...body.fantasy_content, time: ms } } };
    };
    const { clock, follow, db } = setup({ [SCOREBOARD]: [timed('52.1ms'), timed('48.7ms')] });
    const { api } = follow('470.l.10001.t.3');
    const { answers, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 2 });
    expect(answers).toHaveLength(1);
    expect(answers[0]![SCOREBOARD]).not.toHaveProperty('time');
    expect(polls[1]!.outcome).toBe('same');
  });

  it('records nothing while the answers hold, reading only the scoreboard', async () => {
    const { clock, follow, db, yahoo } = setup();
    const { api } = follow('470.l.10001.t.3');
    const { entries, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 2 });
    expect(entries).toHaveLength(1);
    expect(polls[1]!.outcome).toBe('same');
    expect(apiPaths(yahoo.calls.slice(4))).toEqual([SCOREBOARD]);
  });

  it('records what changed when the score moves: the scoreboard, and the roster of the team that scored', async () => {
    const { clock, follow, db, yahoo } = setup({
      [SCOREBOARD]: [{ body: yahooFixture('api-scoreboard') }, STONE_TD.scoreboard],
      [ROSTER_3]: [{ body: yahooFixture('api-roster-3') }, STONE_TD.roster3],
    });
    const { api } = follow('470.l.10001.t.3');
    const { answers, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 2 });
    expect(apiPaths(yahoo.calls.slice(4)).sort()).toEqual([SCOREBOARD, ROSTER_3, ROSTER_8].sort());
    expect(Object.keys(answers[1]!).sort()).toEqual([SCOREBOARD, ROSTER_3].sort());
    expect(polls[1]!.boards[0]!.me.points).toBe(92.4);
  });

  it('reads the rosters again every two minutes even while the score holds, and the settings every hour', async () => {
    const { clock, follow, db, yahoo } = setup();
    const { api } = follow('470.l.10001.t.3');
    // Every 25 seconds for 2 minutes 5 seconds.
    await record(clock, { api, matchups: followedMatchups(db), polls: 6 });
    expect(apiPaths(yahoo.calls).filter((p) => p === ROSTER_3)).toHaveLength(2);
    // Then a new run, every 5 minutes for an hour.
    await record(clock, { api, matchups: followedMatchups(db), polls: 13, games: allOver() });
    expect(apiPaths(yahoo.calls).filter((p) => p === SETTINGS)).toHaveLength(3); // each run starts with it, then once at the hour
  });

  it('keeps going past the hour its access token lasts, renewing it', async () => {
    const { clock, follow, db, yahoo } = setup();
    const { api } = follow('470.l.10001.t.3');
    const { polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 14, games: allOver() });
    expect(polls.map((p) => p.outcome).filter((o) => o === 'failed')).toEqual([]);
    expect(yahoo.calls.filter((c) => c.url === YAHOO_TOKEN_URL)).toHaveLength(1);
  });

  it('reads a scoreboard and rosters two followed teams share once a poll', async () => {
    const { clock, follow, db, yahoo } = setup();
    const { api } = follow('470.l.10001.t.3');
    follow('470.l.10001.t.8');
    const { answers, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 1 });
    expect(apiPaths(yahoo.calls).sort()).toEqual([SETTINGS, SCOREBOARD, ROSTER_3, ROSTER_8].sort());
    expect(Object.keys(answers[0]!)).toHaveLength(4);
    expect(polls[0]!.boards.map((b) => b.me.teamName)).toEqual(['Taco <Tuesday> & Co', 'Couch Potatoes']);
  });
});

describe('the pace', () => {
  async function firstWait(games: Game[] | 'none yet') {
    const { clock, follow, db } = setup();
    const { api } = follow('470.l.10001.t.3');
    const { waits } = await record(clock, { api, matchups: followedMatchups(db), polls: 1, games });
    return waits[0];
  }
  // The poll starts a second after START, once the one device has been set up.
  const kickoffIn = (minutes: number): Game[] =>
    allOver().map((g, i) => (i === 0 ? { ...g, status: 'pre', kickoff: new Date(START + 1000 + minutes * 60_000).toISOString() } : g));

  it('reads every 25 seconds while a game is on or about to start, and every 5 minutes otherwise', async () => {
    expect(await firstWait(week14Games())).toBe(25_000);
    expect(await firstWait(kickoffIn(15))).toBe(25_000);
    expect(await firstWait(kickoffIn(16))).toBe(300_000);
    expect(await firstWait(allOver())).toBe(300_000);
  });

  it("reads every minute until ESPN's scoreboard has answered", async () => {
    expect(await firstWait('none yet')).toBe(60_000);
  });

  it('waits at least a minute after Yahoo asks it to slow down, and records that', async () => {
    const { clock, follow, db } = setup({ [SCOREBOARD]: { status: 999, body: {} } });
    const { api } = follow('470.l.10001.t.3');
    const { entries, waits, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 1 });
    expect(waits[0]).toBe(60_000);
    expect(entries[0]).toEqual({ t: new Date(START + 1000).toISOString(), source: YAHOO_SOURCE, error: 'Yahoo asked the bridge to slow down', status: 999 });
    expect(polls[0]!.outcome).toBe('failed');
  });
});

describe('when Yahoo fails', () => {
  it('records a failed read with what did come, and catches up on the next poll', async () => {
    const { clock, follow, db } = setup({ [SCOREBOARD]: [{ status: 503, body: {} }, { body: yahooFixture('api-scoreboard') }] });
    const { api } = follow('470.l.10001.t.3');
    const { entries, answers, polls } = await record(clock, { api, matchups: followedMatchups(db), polls: 2 });
    expect(entries.map((e) => ('error' in e ? e.error : Object.keys((e.body as { answers: object }).answers).length))).toEqual([
      'Yahoo had a problem (HTTP 503). Try again later.',
      1, // the settings, read before the scoreboard failed
      3, // the scoreboard and both rosters
    ]);
    expect(answers[1]).toHaveProperty([SCOREBOARD]);
    expect(polls.map((p) => p.outcome)).toEqual(['failed', 'new']);
  });

  it('carries on with the next device following the team when Yahoo signs one out, and stops once all are', async () => {
    const { clock, follow, db } = setup();
    const first = follow('470.l.10001.t.3');
    const second = follow('470.l.10001.t.3');
    const signedOut = new Set([second.deviceId]); // the newest follower is tried first
    const api: YahooReads = {
      get: (deviceId, path) => (signedOut.has(deviceId) ? Promise.reject(new YahooApiError('Yahoo signed this device out', 'reauth')) : first.api.get(deviceId, path)),
    };
    const { result, polls, answers } = await record(clock, {
      api,
      matchups: followedMatchups(db),
      polls: 10,
      afterPoll: (poll) => {
        if (poll.outcome === 'new') signedOut.add(first.deviceId);
      },
    });
    expect(polls.map((p) => p.outcome)).toEqual(['failed', 'new', 'failed']);
    expect(answers).toHaveLength(1);
    expect(polls[2]!.signedOut).toEqual([{ leagueId: '470.l.10001', teamId: '470.l.10001.t.3', deviceIds: [second.deviceId, first.deviceId] }]);
    expect(polls[2]!.nextInMs).toBeUndefined();
    expect(result).toEqual({ reason: 'signed-out', polls: 3, recorded: 1, failures: 2 });
  });

  it('stops when told to, between polls', async () => {
    const { clock, follow, db } = setup();
    const { api } = follow('470.l.10001.t.3');
    const { result } = await record(clock, { api, matchups: followedMatchups(db), polls: 3 });
    expect(result).toEqual({ reason: 'stopped', polls: 3, recorded: 1, failures: 0 });
  });
});
