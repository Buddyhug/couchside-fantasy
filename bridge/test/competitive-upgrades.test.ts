import { afterEach, describe, expect, it, vi } from 'vitest';
import { buildMatchup } from '../src/calc/matchup.js';
import { chatWebPage } from '../src/chat/page.js';
import { ChatStore } from '../src/chat/store.js';
import { Devices } from '../src/devices.js';
import { LightsNotifier } from '../src/lights/webhook.js';
import { LiveHub, type Cadence, type Peer } from '../src/live/hub.js';
import { findRedZoneMatches, REDZONE_GAME_ID, type SourceGuide } from '../src/match/channels.js';
import { SleeperProjectionSource, scoreProjection, type SleeperProjectionEntry } from '../src/projections/sleeper.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb } from './helpers/bridge.js';
import { fixtureMatchup, idOf, MAIN_LEAGUE, week14Games } from './helpers/matchup.js';

type Msg = Record<string, any>;

class FakePeer implements Peer {
  readyState = 1;
  readonly sent: Msg[] = [];
  send(data: string): void {
    this.sent.push(JSON.parse(data) as Msg);
  }
  once(): this {
    return this;
  }
  of(t: string): Msg[] {
    return this.sent.filter((m) => m.t === t);
  }
}

const BY_HAND: Cadence = {
  yahooLiveMs: 3_600_000,
  yahooQuietMs: 3_600_000,
  rostersMs: 3_600_000,
  feedLiveMs: 3_600_000,
  feedQuietMs: 3_600_000,
  firstReadWaitMs: 500,
};

const hubs: LiveHub[] = [];
afterEach(() => {
  for (const h of hubs) h.close();
  hubs.length = 0;
  vi.useRealTimers();
});

describe('SleeperProjectionSource', () => {
  const sampleFeed: SleeperProjectionEntry[] = [
    {
      player_id: '7564',
      player: { first_name: "Ja'Marr", last_name: 'Chase', position: 'WR', team: 'CIN' },
      stats: { pts_std: 14.0, pts_half_ppr: 17.5, pts_ppr: 21.0, rec: 7.0 },
    },
    {
      player_id: '9991',
      player: { first_name: 'Marvin', last_name: 'Harrison Jr.', position: 'WR', team: 'ARI' },
      stats: { pts_std: 10.2, rec: 5.0 },
    },
    {
      player_id: 'WAS',
      player: { position: 'DEF', team: 'WAS' },
      stats: { pts_std: 7.4 },
    },
  ];

  it('scores projections using the league receptionPoints (Standard, 0.5 PPR, Full PPR)', () => {
    expect(scoreProjection({ pts_std: 14, rec: 6 }, 0)).toBe(14);
    expect(scoreProjection({ pts_std: 14, rec: 6 }, 0.5)).toBe(17);
    expect(scoreProjection({ pts_std: 14, rec: 6 }, 1)).toBe(20);
    expect(scoreProjection({ pts_half_ppr: 15.2 }, 0.5)).toBe(15.2);
  });

  it('matches Yahoo players by normalized name/team/pos, DEF by team alias, Sleeper IDs directly, and caches per week', async () => {
    let calls = 0;
    const fetch: Fetch = async () => {
      calls++;
      return new Response(JSON.stringify(sampleFeed), { status: 200 });
    };
    const source = new SleeperProjectionSource({ fetch });
    const result = await source.projections({
      season: '2026',
      week: 14,
      receptionPoints: 0.5,
      players: [
        { id: '470.p.1', name: 'JaMarr Chase', pos: 'WR', nflTeam: 'CIN' },
        { id: '470.p.2', name: 'Marvin Harrison', pos: 'WR', nflTeam: 'ARI' },
        { id: '470.p.3', name: 'Commanders', pos: 'DEF', nflTeam: 'WSH' },
        { id: 'sleeper.p.7564', name: 'Ignored Name', pos: 'WR', nflTeam: 'CIN' },
      ],
    });

    expect(result.get('470.p.1')).toBe(17.5);
    expect(result.get('470.p.2')).toBe(12.7);
    expect(result.get('470.p.3')).toBe(7.4);
    expect(result.get('sleeper.p.7564')).toBe(17.5);
    expect(calls).toBe(1);

    // Second call within TTL uses cache.
    await source.projections({
      season: '2026',
      week: 14,
      receptionPoints: 1.0,
      players: [{ id: 'sleeper.p.7564', name: 'Chase', pos: 'WR', nflTeam: 'CIN' }],
    });
    expect(calls).toBe(1);

    // Exposes cached metadata for Sleeper player directory fallback.
    expect(source.lookupCachedPlayer('7564')).toMatchObject({ full_name: "Ja'Marr Chase", position: 'WR', team: 'CIN' });
  });

  it('downloads a week once when several matchups ask for it at the same time', async () => {
    let calls = 0;
    const fetch: Fetch = async () => {
      calls++;
      await new Promise((resolve) => setTimeout(resolve, 5));
      return new Response(JSON.stringify(sampleFeed), { status: 200 });
    };
    const source = new SleeperProjectionSource({ fetch });
    const ask = (id: string) =>
      source.projections({ season: '2026', week: 14, receptionPoints: 0.5, players: [{ id, name: 'Chase', pos: 'WR', nflTeam: 'CIN' }] });
    const answers = await Promise.all([ask('sleeper.p.7564'), ask('sleeper.p.7564'), ask('sleeper.p.7564')]);
    expect(calls).toBe(1);
    for (const answer of answers) expect(answer.get('sleeper.p.7564')).toBe(17.5);
  });

  it('answers from a week past its TTL at once while a fresh copy downloads, then uses the fresh one', async () => {
    let at = 0;
    let calls = 0;
    let release: (() => void) | undefined;
    const feeds = [sampleFeed, [{ ...sampleFeed[0]!, stats: { pts_half_ppr: 30 } }]];
    const fetch: Fetch = async () => {
      const feed = feeds[calls++]!;
      if (calls > 1) await new Promise<void>((resolve) => (release = resolve));
      return new Response(JSON.stringify(feed), { status: 200 });
    };
    const source = new SleeperProjectionSource({ fetch, cacheTtlMs: 1_000, now: () => at });
    const ask = () =>
      source.projections({ season: '2026', week: 14, receptionPoints: 0.5, players: [{ id: 'sleeper.p.7564', name: 'Chase', pos: 'WR', nflTeam: 'CIN' }] });
    expect((await ask()).get('sleeper.p.7564')).toBe(17.5);

    at = 5_000;
    // Stale: answered from the old copy without waiting on the download it starts.
    expect((await ask()).get('sleeper.p.7564')).toBe(17.5);
    expect(calls).toBe(2);
    release!();
    await vi.waitFor(async () => expect((await ask()).get('sleeper.p.7564')).toBe(30));
    expect(calls).toBe(2);
  });

  it('keeps the old copy when the fresh download fails', async () => {
    let at = 0;
    let calls = 0;
    const fetch: Fetch = async () => {
      if (calls++ > 0) throw new Error('offline');
      return new Response(JSON.stringify(sampleFeed), { status: 200 });
    };
    const source = new SleeperProjectionSource({ fetch, cacheTtlMs: 1_000, now: () => at });
    const ask = () =>
      source.projections({ season: '2026', week: 14, receptionPoints: 0.5, players: [{ id: 'sleeper.p.7564', name: 'Chase', pos: 'WR', nflTeam: 'CIN' }] });
    await ask();
    at = 5_000;
    expect((await ask()).get('sleeper.p.7564')).toBe(17.5);
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect((await ask()).get('sleeper.p.7564')).toBe(17.5);
  });

  it('unlocks per-player projections and countingOn/rootAgainst inside buildMatchup', async () => {
    const yahoo = fixtureMatchup();
    const entries: SleeperProjectionEntry[] = [...yahoo.me.roster, ...yahoo.opp.roster].map((p, i) => {
      const parts = p.name.split(' ');
      return {
        player_id: String(1000 + i),
        player: {
          first_name: parts[0],
          last_name: parts.slice(1).join(' '),
          position: p.pos,
          team: p.nflTeam,
        },
        stats: { pts_std: p.pos === 'QB' ? 20 : p.pos === 'DEF' ? 8 : 13, rec: p.pos === 'WR' ? 4 : 0 },
      };
    });
    const source = new SleeperProjectionSource({
      fetch: async () => new Response(JSON.stringify(entries), { status: 200 }),
    });
    const projMap = await source.projections({
      season: '2026',
      week: yahoo.week,
      receptionPoints: 0.5,
      players: [...yahoo.me.roster, ...yahoo.opp.roster],
    });
    const matchup = buildMatchup({ yahoo, league: MAIN_LEAGUE, games: week14Games(), projections: projMap });
    expect(matchup.playerProjections).toBe(true);
    expect(matchup.countingOn.length).toBeGreaterThan(0);
    expect(matchup.rootAgainst.length).toBeGreaterThan(0);
    expect(matchup.me.roster.find((p) => p.id === idOf(yahoo, 'Avery Stone'))?.projected).toBe(20);
  });
});

describe('Universal Spoiler Shield smart-light delay', () => {
  it('delays smart-light webhook by the TV delaySec and cancels cleanly on close()', async () => {
    vi.useFakeTimers();
    const fired: string[] = [];
    const notifier = new LightsNotifier({
      url: 'http://ha.local/api/webhook/td',
      fetch: async (_url, init) => {
        fired.push(String(init?.body));
        return new Response('', { status: 200 });
      },
    });
    const tdPlay = {
      id: 'p1',
      gameId: 'g1',
      wallTime: '2026-12-20T18:30:00Z',
      kind: 'score' as const,
      side: 'me' as const,
      text: 'Chase +6.5',
      fantasyPoints: 6.5,
    };

    const pending = notifier.notify(tdPlay, 35_000);
    await vi.advanceTimersByTimeAsync(20_000);
    expect(fired).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(15_000);
    expect(await pending).toBe(true);
    expect(fired).toHaveLength(1);

    // Cancel a second scheduled flash before it fires.
    const canceled = notifier.notify(tdPlay, 35_000);
    notifier.close();
    expect(await canceled).toBe(false);
    expect(fired).toHaveLength(1);
  });
});

describe('NFL RedZone shortcut matching', () => {
  it('finds NFL RedZone channels by name or program and ranks UHD > HD > SD while skipping college', () => {
    const guides: SourceGuide[] = [
      {
        sourceId: 'xtream',
        priority: 1,
        channels: [
          { id: '1', name: 'NFL RedZone SD', number: '501' },
          { id: '2', name: 'NFL RedZone 4K UHD', number: '502' },
          { id: '3', name: 'College RedZone HD', number: '503' },
          { id: '4', name: 'Sports Extra HD', guideId: 'rz.guide' },
        ],
        programs: [
          { channel: 'rz.guide', start: '2026-12-20T18:00:00Z', stop: '2026-12-20T23:00:00Z', title: 'NFL RedZone' },
        ],
      },
    ];
    const matches = findRedZoneMatches(guides);
    expect(matches.every((m) => m.gameId === REDZONE_GAME_ID)).toBe(true);
    expect(matches.map((m) => m.channelName)).toEqual(['NFL RedZone 4K UHD', 'Sports Extra HD', 'NFL RedZone SD']);
  });
});

describe('Phone Remote relay and web companion', () => {
  it('relays validated remote.command only to TVs of the same paired device', async () => {
    const db = memoryDb();
    const devices = new Devices(db, Date.now);
    const d1 = devices.add().deviceId;
    const d2 = devices.add().deviceId;
    const live = new LiveHub({
      yahoo: null,
      following: () => ({ leagueId: 'L1', teamId: 'T1' }),
      chat: new ChatStore(db, Date.now),
      log: { warn: () => undefined },
      cadence: BY_HAND,
    });
    hubs.push(live);

    const tv1 = new FakePeer();
    const phone1 = new FakePeer();
    const tv2 = new FakePeer();
    await live.connect(tv1, d1);
    await live.connect(phone1, d1);
    await live.connect(tv2, d2);

    live.receive(tv1, d1, JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: '1.0', delaySec: 32 }));
    live.receive(phone1, d1, JSON.stringify({ t: 'hello', v: 1, device: 'web', appVersion: 'web' }));
    live.receive(tv2, d2, JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: '1.0' }));

    expect(live.tvDelaySec('L1')).toBe(32);

    live.receive(phone1, d1, JSON.stringify({ t: 'remote.command', v: 1, action: 'tune_game', gameId: 'g1' }));
    live.receive(phone1, d1, JSON.stringify({ t: 'remote.command', v: 1, action: 'tune_redzone' }));
    live.receive(phone1, d1, JSON.stringify({ t: 'remote.command', v: 1, action: 'adjust_delay', delayDeltaSec: 5 }));

    expect(tv1.of('remote')).toEqual([
      { t: 'remote', v: 1, action: 'tune_game', gameId: 'g1' },
      { t: 'remote', v: 1, action: 'tune_redzone' },
      { t: 'remote', v: 1, action: 'adjust_delay', delayDeltaSec: 5 },
    ]);
    // Never echoed to sender phone or other users' TVs.
    expect(phone1.of('remote')).toEqual([]);
    expect(tv2.of('remote')).toEqual([]);

    // Rejects invalid actions or missing gameId.
    live.receive(phone1, d1, JSON.stringify({ t: 'remote.command', v: 1, action: 'evil_shell' }));
    live.receive(phone1, d1, JSON.stringify({ t: 'remote.command', v: 1, action: 'tune_game' }));
    expect(phone1.of('error').filter((e) => e.code === 'bad_request')).toHaveLength(2);

    // Web companion page renders both Trash Talk and TV Remote tabs.
    const html = chatWebPage({ demoLeague: true });
    expect(html).toContain('TV Remote');
    expect(html).toContain('tune_redzone');
    expect(html).toContain('remote.command');
  });
});
