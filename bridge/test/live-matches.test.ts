import { readFileSync } from 'node:fs';
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest';
import { loadConfig } from '../src/config.js';
import { linesOf } from '../src/epg/download.js';
import { readM3u } from '../src/epg/m3u.js';
import { guideSources } from '../src/epg/sources.js';
import { readXmltv } from '../src/epg/xmltv.js';
import { ESPN_SCOREBOARD_SOURCE, ESPN_SCOREBOARD_URL } from '../src/feed/espn.js';
import type { Game } from '../src/feed/types.js';
import { LiveHub, type Cadence, type Peer } from '../src/live/hub.js';
import type { SourceGuide } from '../src/match/channels.js';
import { GUIDE_READ_MS, GUIDE_RETRY_MS, LiveGuides, type GuideBook } from '../src/match/guides.js';
import { DbOverrides } from '../src/match/overrides.js';
import { NFL_TEAMS } from '../src/match/teams.js';
import { guideSourceInfo, recordGuides } from '../src/replay/guide-recorder.js';
import { Replay } from '../src/replay/player.js';
import type { Recording, RecordingEntry, RecordingHeader } from '../src/replay/recording.js';
import { Devices } from '../src/devices.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { memoryDb } from './helpers/bridge.js';
import { espnBoard } from './helpers/espn.js';

type Message = Record<string, any>;

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
async function* once(text: string) {
  yield text;
}

const TEAM_NAMES = Object.fromEntries(NFL_TEAMS.map((t) => [t.abbr, t.nickname]));
function game(id: string, away: string, home: string, kickoff: string, more: Partial<Game> = {}): Game {
  return {
    id,
    week: 16,
    kickoff,
    away: { abbr: away, name: TEAM_NAMES[away] ?? away },
    home: { abbr: home, name: TEAM_NAMES[home] ?? home },
    status: 'pre',
    redZone: false,
    homeScore: 0,
    awayScore: 0,
    ...more,
  };
}

/** Sunday 20 December and Monday night in the made-up guide (test/fixtures/epg). */
const BUF_NYJ = game('g1', 'BUF', 'NYJ', '2026-12-20T18:00:00Z');
const CIN_PIT = game('g2', 'CIN', 'PIT', '2026-12-20T18:00:00Z');
const PHI_WSH = game('g5', 'PHI', 'WSH', '2026-12-22T01:15:00Z');
const SUNDAY = [BUF_NYJ, CIN_PIT, PHI_WSH];

const MATCHED = [
  { gameId: 'g1', sourceId: 'm3u', channelId: '4.1', channelNumber: 4.1, channelName: 'KBBB Sports 4', confidence: 0.67, isManual: false },
  { gameId: 'g2', sourceId: 'm3u', channelId: '2.1', channelNumber: 2.1, channelName: 'WAAA Hometown 2', confidence: 0.67, isManual: false },
  { gameId: 'g5', sourceId: 'm3u', channelId: '2.1', channelNumber: 2.1, channelName: 'WAAA Hometown 2', confidence: 0.5, isManual: false },
];

let dvr: SourceGuide;
beforeAll(async () => {
  const { channels } = await readM3u(linesOf(once(fixture('playlist.m3u'))));
  const { programs } = await readXmltv(once(fixture('sunday.xml')), () => true);
  dvr = { sourceId: 'm3u', priority: 1, channels, programs };
});

class FakePeer implements Peer {
  readyState = 1;
  readonly sent: Message[] = [];
  send(data: string): void {
    this.sent.push(JSON.parse(data) as Message);
  }
  once(): this {
    return this;
  }
  of(t: string): Message[] {
    return this.sent.filter((m) => m.t === t);
  }
}

/** Guides handed over by the test. */
class HeldGuides implements GuideBook {
  held: SourceGuide[] = [];
  wakes = 0;
  idles = 0;
  guides(): SourceGuide[] {
    return this.held;
  }
  async wake(): Promise<void> {
    this.wakes++;
  }
  idle(): void {
    this.idles++;
  }
}

const BY_HAND: Cadence = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000, firstReadWaitMs: 500 };

let hubs: LiveHub[] = [];
afterEach(() => {
  for (const hub of hubs) hub.close();
  hubs = [];
});

function setup() {
  const db = memoryDb();
  const { deviceId } = new Devices(db, Date.now).add();
  const guides = new HeldGuides();
  const overrides = new DbOverrides(db, () => Date.parse('2026-12-20T17:00:00Z'));
  const live = new LiveHub({ yahoo: null, following: () => null, guides, overrides, log: { warn: () => undefined }, cadence: BY_HAND });
  hubs.push(live);
  live.setGames(SUNDAY);
  return { live, guides, overrides, deviceId, db };
}

async function connected(live: LiveHub, deviceId: string): Promise<FakePeer> {
  const peer = new FakePeer();
  await live.connect(peer, deviceId);
  return peer;
}

const override = (body: object) => JSON.stringify({ t: 'match.override', v: 1, ...body });

describe('matches on the WebSocket', () => {
  it("puts each game's channels in the snapshot once the guides are in", async () => {
    const { live, guides, deviceId } = setup();
    guides.held = [dvr];
    live.guidesChanged();
    const peer = await connected(live, deviceId);
    expect(peer.of('snapshot')[0]!.matches).toEqual(MATCHED);
    expect(guides.wakes).toBe(1);
  });

  it('sends empty matches before any guide is read, then `matches` when one is', async () => {
    const { live, guides, deviceId } = setup();
    const peer = await connected(live, deviceId);
    expect(peer.of('snapshot')[0]!.matches).toEqual([]);
    guides.held = [dvr];
    live.guidesChanged();
    expect(peer.sent.map((m) => m.t)).toEqual(['snapshot', 'matches']);
    expect(peer.of('matches')[0]).toEqual({ t: 'matches', v: 1, matches: MATCHED });
  });

  it('sends nothing when a guide read or a score leaves the matches as they were', async () => {
    const { live, guides, deviceId } = setup();
    guides.held = [dvr];
    live.guidesChanged();
    const peer = await connected(live, deviceId);
    live.guidesChanged();
    live.setGames(SUNDAY.map((g) => (g.id === 'g1' ? { ...g, status: 'live', homeScore: 7 } : g)));
    expect(peer.sent.map((m) => m.t)).toEqual(['snapshot', 'game']);
  });

  it('stops reading guides once the last device has gone', async () => {
    const { live, guides, deviceId } = setup();
    const peer = await connected(live, deviceId);
    peer.readyState = 3;
    // The hub listens for close through once(); this FakePeer keeps no listeners, so close the hub's way.
    live.close();
    expect(guides.idles).toBeGreaterThan(0);
  });
});

describe('match.override', () => {
  it('puts the picked channel first, keeps it, and sends the matches', async () => {
    const { live, guides, overrides, deviceId } = setup();
    guides.held = [dvr];
    live.guidesChanged();
    const peer = await connected(live, deviceId);
    live.receive(peer, deviceId, override({ gameId: 'g1', sourceId: 'm3u', channelId: '6070' }));
    const matches = peer.of('matches').at(-1)!.matches as Message[];
    expect(matches.filter((m) => m.gameId === 'g1')).toEqual([
      { gameId: 'g1', sourceId: 'm3u', channelId: '6070', channelNumber: 6070, channelName: 'Big Game Network HD', confidence: 1, isManual: true, quality: 'hd' },
      MATCHED[0],
    ]);
    expect(overrides.all()).toEqual([{ gameId: 'g1', sourceId: 'm3u', channelId: '6070' }]);
  });

  it('goes back to the matched channels with a null channelId', async () => {
    const { live, guides, overrides, deviceId } = setup();
    guides.held = [dvr];
    live.guidesChanged();
    const peer = await connected(live, deviceId);
    live.receive(peer, deviceId, override({ gameId: 'g1', sourceId: 'm3u', channelId: '6070' }));
    live.receive(peer, deviceId, override({ gameId: 'g1', channelId: null }));
    expect(peer.of('matches').at(-1)!.matches).toEqual(MATCHED);
    expect(overrides.all()).toEqual([]);
  });

  it('turns down a pick for a game, source or channel the bridge has no such thing as, naming the field and not echoing it', async () => {
    const { live, guides, overrides, deviceId } = setup();
    guides.held = [dvr];
    live.guidesChanged();
    const peer = await connected(live, deviceId);
    live.receive(peer, deviceId, override({ gameId: 'nope<script>', sourceId: 'm3u', channelId: '6070' }));
    live.receive(peer, deviceId, override({ gameId: 'g1', sourceId: 'xtream', channelId: '6070' }));
    live.receive(peer, deviceId, override({ gameId: 'g1', sourceId: 'm3u', channelId: 'not-a-channel' }));
    live.receive(peer, deviceId, override({ gameId: 'g1', sourceId: 'm3u' }));
    live.receive(peer, deviceId, override({ sourceId: 'm3u', channelId: '6070' }));
    live.receive(peer, deviceId, 'not json');
    const errors = peer.of('error');
    expect(errors.map((e) => e.code)).toEqual(Array(6).fill('bad_request'));
    expect(errors.map((e) => e.message)).toEqual([
      "match.override's gameId isn't one of this week's games.",
      "match.override's sourceId isn't one of the bridge's sources.",
      "match.override's channelId isn't in that source's channel list.",
      'match.override needs a channelId, or null to go back to the matched channels.',
      'match.override needs a gameId.',
      "That message wasn't JSON.",
    ]);
    expect(JSON.stringify(errors)).not.toContain('<script>');
    expect(overrides.all()).toEqual([]);
    expect(peer.of('matches')).toEqual([]);
  });

  it('leaves alone the messages Phase 4 will act on', async () => {
    const { live, deviceId } = setup();
    const peer = await connected(live, deviceId);
    live.receive(peer, deviceId, JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: '1' }));
    live.receive(peer, deviceId, JSON.stringify({ t: 'chat.send', v: 1, text: 'hi' }));
    expect(peer.sent.map((m) => m.t)).toEqual(['snapshot']);
  });

  it('keeps picks in the database, so they outlast a restart', () => {
    const db = memoryDb();
    const { deviceId } = new Devices(db, Date.now).add();
    new DbOverrides(db).set('g1', { sourceId: 'm3u', channelId: '6070' }, deviceId);
    new DbOverrides(db).set('g1', { sourceId: 'm3u', channelId: '4.1' }, deviceId);
    expect(new DbOverrides(db).all()).toEqual([{ gameId: 'g1', sourceId: 'm3u', channelId: '4.1' }]);
  });
});

const fetchFixtures: Fetch = async (input) => {
  const url = new URL(String(input));
  return new Response(url.pathname.endsWith('.m3u') ? fixture('playlist.m3u') : fixture('sunday.xml'));
};
const M3U_CONFIG = { M3U_URL: 'http://dvr.example.com:8089/devices/ANY/channels.m3u' };

describe('LiveGuides', () => {
  function liveGuides(fetch: Fetch, clock = { at: Date.parse('2026-12-20T13:00:00Z') }, config: Record<string, string> = M3U_CONFIG) {
    const { sources } = guideSources(loadConfig(config));
    const warnings: object[] = [];
    let changes = 0;
    const book = new LiveGuides({ sources, fetch, now: () => clock.at, log: { warn: (details) => warnings.push(details) }, onChange: () => changes++ });
    return { book, warnings, clock, changes: () => changes };
  }

  it("reads the .env sources' channels and the day's NFL programs when a device connects", async () => {
    const { book, changes } = liveGuides(fetchFixtures);
    expect(book.guides()).toEqual([]);
    await book.wake();
    book.idle();
    const [guide] = book.guides();
    expect(guide).toMatchObject({ sourceId: 'm3u', priority: 1 });
    expect(guide!.channels.length).toBe(dvr.channels.length);
    expect(guide!.programs.length).toBeGreaterThan(0);
    expect(guide!.programs.every((p) => Date.parse(p.start) < Date.parse('2026-12-21T05:00:00Z'))).toBe(true);
    expect(changes()).toBe(1);
  });

  it("ties channels without a usable tvg-id to the guide by name, so their games match", async () => {
    const { book } = liveGuides(async (input) => {
      const url = new URL(String(input));
      return new Response(url.pathname.endsWith('.m3u') ? fixture('playlist-no-ids.m3u') : fixture('sunday.xml'));
    }, undefined, { ...M3U_CONFIG, XMLTV_URL: 'http://dvr.example.com:8089/guide.xml' });
    await book.wake();
    book.idle();
    const kbbb = book.guides()[0]!.channels.find((c) => c.name === 'US: KBBB Sports 4 FHD');
    expect(kbbb).toMatchObject({ guideId: 'kbbb.example', guideIdBy: 'name' });
  });

  it('reads again only once an hour has gone by', async () => {
    const calls: string[] = [];
    const { book, clock } = liveGuides(async (input, init) => {
      calls.push(String(input));
      return fetchFixtures(input, init);
    });
    await book.wake();
    clock.at += GUIDE_READ_MS - 1;
    await book.wake();
    expect(calls).toHaveLength(2);
    clock.at += 1;
    await book.wake();
    book.idle();
    expect(calls).toHaveLength(4);
  });

  it('says a read changed something only when it did', async () => {
    let guide = fixture('sunday.xml');
    let playlist = fixture('playlist.m3u');
    const { book, clock, changes } = liveGuides(async (input) => new Response(new URL(String(input)).pathname.endsWith('.m3u') ? playlist : guide));
    const readAgain = async () => {
      clock.at += GUIDE_READ_MS;
      await book.wake();
      return changes();
    };
    await book.wake();
    expect(changes()).toBe(1);
    const { programs } = book.guides()[0]!;
    expect(await readAgain()).toBe(1);
    expect(book.guides()[0]!.programs).toBe(programs);
    guide = guide.replace('Bills Postgame Show', 'Jets Postgame Show');
    expect(await readAgain()).toBe(2);
    playlist = playlist.replace('Big Game Network HD', 'Big Game Network FHD');
    expect(await readAgain()).toBe(3);
    book.idle();
  });

  it("keeps the programs it had when a guide can't be read, says why without the address, and tries again sooner", async () => {
    let guideDown = false;
    const { book, warnings, clock } = liveGuides(async (input, init) => {
      if (guideDown && !new URL(String(input)).pathname.endsWith('.m3u')) return new Response('', { status: 503 });
      return fetchFixtures(input, init);
    });
    await book.wake();
    const before = book.guides()[0]!.programs;
    guideDown = true;
    clock.at += GUIDE_READ_MS;
    await book.wake();
    expect(book.guides()[0]!.programs).toEqual(before);
    // The source's label names the server only; the link's path, which can hold a login, stays out.
    expect(JSON.stringify(warnings)).not.toContain('/devices/ANY');
    expect(warnings).toEqual([expect.objectContaining({ why: expect.stringContaining('503') })]);
    guideDown = false;
    clock.at += GUIDE_RETRY_MS;
    await book.wake();
    book.idle();
    expect(warnings).toHaveLength(1);
  });
});

describe('a replay with guides', () => {
  const NICK = TEAM_NAMES;
  function board(games: Game[]): unknown {
    const body = espnBoard(
      games.map((g) => ({ id: g.id, kickoff: g.kickoff, state: 'pre' as const })),
      16,
    ) as { events: { competitions: { competitors: { homeAway: string; team: unknown }[] }[] }[] };
    body.events.forEach((event, i) => {
      for (const side of event.competitions[0]!.competitors) {
        const abbr = side.homeAway === 'home' ? games[i]!.home.abbr : games[i]!.away.abbr;
        side.team = { id: abbr, abbreviation: abbr, shortDisplayName: NICK[abbr] };
      }
    });
    return body;
  }

  it("serves each recorded source's latest channels and programs as the replay reaches them", async () => {
    const { sources } = guideSources(loadConfig(M3U_CONFIG));
    const header: RecordingHeader = {
      recording: 1,
      started: '2026-12-20T13:00:00.000Z',
      sources: [{ id: ESPN_SCOREBOARD_SOURCE, url: ESPN_SCOREBOARD_URL }, ...guideSourceInfo(sources)],
      tool: 'test',
    };
    const entries: RecordingEntry[] = [{ t: '2026-12-20T13:00:00.000Z', source: ESPN_SCOREBOARD_SOURCE, status: 200, body: board(SUNDAY) }];
    let clock = Date.parse('2026-12-20T13:00:00Z');
    const stop = new AbortController();
    await recordGuides({
      write: async (entry) => void entries.push(entry),
      sources,
      games: () => [],
      fetch: fetchFixtures,
      signal: stop.signal,
      now: () => clock,
      sleep: async (ms) => {
        clock += ms;
        stop.abort();
        throw new Error('stopped');
      },
    });
    const recording: Recording = {
      path: 'test.jsonl.br',
      header,
      entries: (async function* () {
        yield* entries;
      })(),
      truncated: false,
      skipped: 0,
    };
    const replay = new Replay(recording, { speed: 100, sleep: async () => undefined });
    expect(replay.hasGuides).toBe(true);
    const onGuides = vi.fn();
    const games: Game[][] = [];
    await replay.run((g) => games.push(g), undefined, onGuides);
    expect(onGuides).toHaveBeenCalled();
    const [guide] = replay.guides();
    expect(guide).toMatchObject({ sourceId: 'm3u', priority: 1 });
    expect(guide!.channels.length).toBe(dvr.channels.length);
    // Kept until the next recorded read, so it's made ready for matching once.
    expect(replay.guides()[0]).toBe(guide);

    // The hub matches the replayed games with the replayed guides.
    const db = memoryDb();
    const { deviceId } = new Devices(db, Date.now).add();
    const live = new LiveHub({ yahoo: null, following: () => null, guides: replay, log: { warn: () => undefined }, cadence: BY_HAND });
    hubs.push(live);
    live.setGames(games.at(-1)!);
    live.guidesChanged();
    const peer = await connected(live, deviceId);
    const matched = (peer.of('snapshot')[0]!.matches as Message[]).map((m) => [m.channelId, m.channelName]);
    expect(matched).toEqual([
      ['4.1', 'KBBB Sports 4'],
      ['2.1', 'WAAA Hometown 2'],
    ]);
  });
});
