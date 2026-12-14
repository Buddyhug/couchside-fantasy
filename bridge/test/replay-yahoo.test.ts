import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import type { FastifyInstance } from 'fastify';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { buildBridge } from '../src/app.js';
import { DeviceSettingsStore } from '../src/device-settings.js';
import { Devices } from '../src/devices.js';
import { ESPN_SCOREBOARD_SOURCE } from '../src/feed/espn.js';
import type { LiveHub } from '../src/live/hub.js';
import { Replay } from '../src/replay/player.js';
import { openRecording, RECORDING_VERSION, RecordingWriter } from '../src/replay/recording.js';
import { RecordedLeagues, YAHOO_SOURCE_INFO } from '../src/replay/yahoo-answers.js';
import { followedMatchups, recordYahoo } from '../src/replay/yahoo-recorder.js';
import { YahooApi } from '../src/yahoo/api.js';
import { YahooLeagues } from '../src/yahoo/reader.js';
import { fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, PAIRING_CONFIG, TEST_KEY, testClock, yahooFixture } from './helpers/bridge.js';
import { espnBoard, fakeClock } from './helpers/espn.js';
import { STONE_TD, week14Games } from './helpers/matchup.js';

const SCOREBOARD = 'league/470.l.10001/scoreboard';
const ROSTER_3 = 'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14';
const BY_HAND = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000 };

let dir: string;
let app: FastifyInstance | undefined;
beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'couchside-replay-yahoo-'));
});
afterEach(async () => {
  await app?.close();
  app = undefined;
  rmSync(dir, { recursive: true, force: true });
});

/**
 * Records two polls of the made-up league into a file, as `npm run record` does: the
 * first as the fixtures have it, the second after Avery Stone's touchdown. A scoreboard
 * from ESPN comes in between. `teams` follow in that order, so the last is listed first.
 */
async function recordTwoPolls(teams: string[]): Promise<string> {
  const clock = testClock(Date.parse('2026-12-13T22:40:00.000Z'));
  const yahoo = fakeYahooApi({
    ...leagueRoutes(),
    [SCOREBOARD]: [{ body: yahooFixture('api-scoreboard') }, STONE_TD.scoreboard],
    [ROSTER_3]: [{ body: yahooFixture('api-roster-3') }, STONE_TD.roster3],
  });
  const db = memoryDb();
  const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: clock.now });
  let api: YahooApi | undefined;
  for (const teamId of teams) {
    const device = pairedDevice(db, clock.now, yahoo.fetch);
    settings.save(device.deviceId, { leagueId: '470.l.10001', teamId });
    api ??= new YahooApi({ tokens: device.tokens, fetch: yahoo.fetch });
    clock.advance(1000);
  }
  const matchups = followedMatchups(db);

  const path = join(dir, 'sunday.jsonl.br');
  const writer = await RecordingWriter.create(path, {
    recording: RECORDING_VERSION,
    started: new Date(clock.now()).toISOString(),
    sources: [{ id: ESPN_SCOREBOARD_SOURCE, url: 'https://site.api.espn.com/scoreboard' }, YAHOO_SOURCE_INFO],
    tool: 'test',
    matchups: matchups.map(({ leagueId, teamId }) => ({ leagueId, teamId })),
  });
  const controller = new AbortController();
  let polls = 0;
  await recordYahoo({
    write: (entry) => writer.write(entry),
    api: api!,
    matchups,
    games: () => week14Games(),
    now: clock.now,
    sleep: async (ms, signal) => {
      if (signal?.aborted) throw new Error('stopped');
      await writer.write({ t: new Date(clock.now() + 10_000).toISOString(), source: ESPN_SCOREBOARD_SOURCE, status: 200, body: espnBoard([{ id: '1', kickoff: '2026-12-13T21:25Z', state: 'in' }]) });
      clock.advance(ms);
    },
    signal: controller.signal,
    onPoll: () => {
      if (++polls === 2) controller.abort();
    },
  });
  await writer.close();
  return path;
}

/** A replay whose sleeps wait for the test to wake them, on a wall clock that moves only then. */
async function steppedReplay(path: string) {
  const clock = fakeClock(0);
  const asleep: { ms: number; wake: () => void }[] = [];
  const stop = new AbortController();
  const replay = new Replay(await openRecording(path), {
    speed: 1,
    skipQuiet: false,
    signal: stop.signal,
    now: clock.now,
    sleep: (ms) => new Promise<void>((resolve) => asleep.push({ ms, wake: resolve })),
  });
  return {
    replay,
    /** Waits until the replay is asleep before its next entry. */
    asleep: () => vi.waitFor(() => expect(asleep.length).toBeGreaterThan(0)),
    /** Moves on to the next entry. */
    wake: () => {
      const next = asleep.shift();
      if (!next) throw new Error('the replay is not asleep');
      clock.advance(next.ms);
      next.wake();
    },
    stop: () => {
      stop.abort();
      for (const s of asleep.splice(0)) s.wake();
    },
  };
}

/** The matchup of team 3, as a reader makes it from its answers. */
async function matchupOf(reader: Pick<RecordedLeagues, 'scoreboard' | 'rosters'>, deviceId = 'any device') {
  const board = await reader.scoreboard(deviceId, '470.l.10001', '470.l.10001.t.3');
  return board && reader.rosters(deviceId, board);
}

/** What the live reader makes of the fixtures, after Stone's touchdown when `scored`. */
async function liveRead(scored: boolean) {
  const clock = testClock();
  const yahoo = fakeYahooApi({ ...leagueRoutes(), ...(scored ? { [SCOREBOARD]: STONE_TD.scoreboard, [ROSTER_3]: STONE_TD.roster3 } : {}) });
  const { deviceId, tokens } = pairedDevice(memoryDb(), clock.now, yahoo.fetch);
  const reader = new YahooLeagues({ api: new YahooApi({ tokens, fetch: yahoo.fetch }), now: clock.now });
  return { league: await reader.league(deviceId, '470.l.10001'), matchup: await matchupOf(reader, deviceId) };
}

describe('a recorded game day with Yahoo in it, played back', () => {
  it('says what it holds: Yahoo, and the matchup it followed', async () => {
    const { replay } = await steppedReplay(await recordTwoPolls(['470.l.10001.t.3']));
    expect(replay.hasYahoo).toBe(true);
    expect(replay.matchups).toEqual([{ leagueId: '470.l.10001', teamId: '470.l.10001.t.3' }]);
  });

  it('answers as Yahoo did at each point, the league included', async () => {
    const stepped = await steppedReplay(await recordTwoPolls(['470.l.10001.t.3']));
    const { replay } = stepped;
    const recorded = new RecordedLeagues(replay, replay.matchups);
    await expect(recorded.scoreboard('any device', '470.l.10001', '470.l.10001.t.3')).rejects.toMatchObject({ reason: 'unavailable' });

    const yahooAt: number[] = [];
    const run = replay.run(undefined, (at) => yahooAt.push(at));
    await stepped.asleep(); // the first poll is in; next, ESPN's scoreboard
    const before = await liveRead(false);
    expect(await recorded.league('any device', '470.l.10001')).toEqual(before.league);
    expect(await matchupOf(recorded)).toEqual(before.matchup);

    stepped.wake();
    await stepped.asleep(); // next, the second poll
    expect(await matchupOf(recorded)).toEqual(before.matchup);
    stepped.wake();
    await run;
    expect(await matchupOf(recorded)).toEqual((await liveRead(true)).matchup);
    expect(yahooAt.map((at) => new Date(at).toISOString())).toEqual(['2026-12-13T22:40:01.000Z', '2026-12-13T22:40:26.000Z']);
  });

  it('starts from a later time, handing over the answers recorded before it, then each one after', async () => {
    const path = await recordTwoPolls(['470.l.10001.t.3']);
    const clock = fakeClock(0);
    const hadFirstPoll: boolean[] = [];
    const replay = new Replay(await openRecording(path), {
      speed: 1,
      from: Date.parse('2026-12-13T22:40:20.000Z'),
      now: clock.now,
      sleep: async (ms) => {
        hadFirstPoll.push(replay.yahooAnswer(SCOREBOARD) !== undefined);
        clock.advance(ms);
      },
    });
    const yahooAt: string[] = [];
    await replay.run(undefined, (at) => yahooAt.push(new Date(at).toISOString()));
    expect(hadFirstPoll).toEqual([true]);
    expect(yahooAt).toEqual(['2026-12-13T22:40:20.000Z', '2026-12-13T22:40:26.000Z']);
  });

  it('lists the recorded leagues, and nothing for a league it never recorded', async () => {
    const { replay } = await steppedReplay(await recordTwoPolls(['470.l.10001.t.8', '470.l.10001.t.3']));
    const recorded = new RecordedLeagues(replay, replay.matchups);
    void replay.run();
    await vi.waitFor(() => expect(replay.yahooAnswer(SCOREBOARD)).toBeDefined());
    expect(await recorded.leagues('any device')).toEqual([
      { leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: '½-PPR Superflex', myTeamId: '470.l.10001.t.3' },
    ]);
    expect(await recorded.league('any device', '470.l.20002')).toBeUndefined();
  });
});

describe('the bridge on a recording with Yahoo in it', () => {
  async function bridgeOn(path: string, config: Parameters<typeof buildBridge>[0]['config'] = { logLevel: 'silent' }) {
    const stepped = await steppedReplay(path);
    const { replay } = stepped;
    const db = memoryDb();
    const built = await buildBridge({
      config,
      db,
      liveNow: () => replay.now(),
      cadence: BY_HAND,
      recordedYahoo: new RecordedLeagues(replay, replay.matchups),
    });
    app = built.app;
    const run = replay.run(
      (games) => built.live.setGames(games),
      () => void built.live.refresh(),
    );
    await stepped.asleep();
    return { ...stepped, live: built.live, db, run };
  }

  function peer() {
    const sent: Record<string, any>[] = [];
    return {
      sent,
      readyState: 1,
      send: (data: string) => void sent.push(JSON.parse(data) as Record<string, any>),
      once: () => undefined,
    };
  }

  it("sends a device the recorded matchup, with no Yahoo sign-in or .env, and follows the replay's score", async () => {
    const { live, db, wake, stop, run } = await bridgeOn(await recordTwoPolls(['470.l.10001.t.3']));
    const { deviceId, deviceToken } = new Devices(db, Date.now).add();
    const tv = peer();
    await live.connect(tv as never, deviceId);
    expect(tv.sent[0]).toMatchObject({
      t: 'snapshot',
      following: { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' },
      matchup: { leagueName: 'Made-up Main League', scoring: '½-PPR Superflex', me: { teamName: 'Couch Potatoes', points: 85.9 }, winChance: 71 },
    });

    const leagues = await app!.inject({ method: 'GET', url: '/leagues', headers: { authorization: `Bearer ${deviceToken}` } });
    expect(leagues.json()).toEqual([{ leagueId: '470.l.10001', name: 'Made-up Main League', season: '2026', scoring: '½-PPR Superflex', myTeamId: '470.l.10001.t.3' }]);

    wake(); // to ESPN's scoreboard
    await vi.waitFor(() => expect(tv.sent.some((m) => m.t === 'game')).toBe(true));
    wake(); // to Stone's touchdown
    await vi.waitFor(() => expect(tv.sent.at(-1)).toMatchObject({ t: 'matchup', matchup: { me: { points: 92.4 } } }));
    expect(tv.sent.at(-1)!.matchup.winHistory.map((p: Record<string, unknown>) => p.reason)).toEqual(['In progress', 'Stone +6.5']);
    stop();
    await run;
  });

  it("follows the device's own team when the recording has it, and the recording's first matchup when it hasn't", async () => {
    const { live, db, stop, run } = await bridgeOn(await recordTwoPolls(['470.l.10001.t.3', '470.l.10001.t.8']), PAIRING_CONFIG);
    const { deviceId, deviceToken } = new Devices(db, Date.now).add();
    const tv = peer();
    await live.connect(tv as never, deviceId);
    expect(tv.sent[0]!.following.teamId).toBe('470.l.10001.t.8'); // followed last, so listed first

    const saved = await app!.inject({
      method: 'PUT',
      url: '/device/settings',
      headers: { authorization: `Bearer ${deviceToken}` },
      payload: { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' },
    });
    expect(saved.statusCode).toBe(204);
    await vi.waitFor(() => expect(tv.sent.filter((m) => m.t === 'snapshot')).toHaveLength(2));
    expect(tv.sent.at(-1)).toMatchObject({ following: { teamId: '470.l.10001.t.3' }, matchup: { me: { teamName: 'Couch Potatoes' } } });
    stop();
    await run;
  });
});
