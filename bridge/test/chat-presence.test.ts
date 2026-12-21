import { afterEach, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { ChatStore, MAX_CHAT_LENGTH, RATE_LIMIT_COUNT, RATE_LIMIT_WINDOW_MS, RETENTION_MS } from '../src/chat/store.js';
import { DeviceSettingsStore } from '../src/device-settings.js';
import { LiveHub, type Cadence, type Peer } from '../src/live/hub.js';
import { YahooApi } from '../src/yahoo/api.js';
import { YahooLeagues } from '../src/yahoo/reader.js';
import { fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, TEST_KEY, testClock, yahooFixture } from './helpers/bridge.js';
import { STONE_TD, week14Games } from './helpers/matchup.js';

type Message = Record<string, any>;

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
}

const BY_HAND: Cadence = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000, firstReadWaitMs: 500 };

const hubs: LiveHub[] = [];
afterEach(() => {
  for (const hub of hubs.splice(0)) hub.close();
});

describe('ChatStore', () => {
  it('stores messages per league, enforces 140 chars, rate limits, and prunes after 7 days', () => {
    const db = memoryDb();
    const clock = testClock(Date.parse('2026-12-20T18:00:00Z'));
    const store = new ChatStore(db, clock.now);

    expect(store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: '   ' })).toMatchObject({ ok: false, code: 'bad_request' });
    expect(store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'a'.repeat(MAX_CHAT_LENGTH + 1) })).toMatchObject({
      ok: false,
      code: 'bad_request',
    });

    const first = store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'Boom!', kind: 'taunt' });
    expect(first.ok).toBe(true);
    const otherLeague = store.send({ leagueId: 'L2', userId: 'u2', userName: 'Other', teamName: 'Team B', text: 'Private' });
    expect(otherLeague.ok).toBe(true);

    expect(store.recent('L1').map((m) => m.text)).toEqual(['Boom!']);
    expect(store.recent('L2').map((m) => m.text)).toEqual(['Private']);

    // Rate limit: 10 per 30s per user (1 already sent above -> 9 more succeed, 11th fails).
    for (let i = 0; i < RATE_LIMIT_COUNT - 1; i++) {
      expect(store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: `msg ${i}` }).ok).toBe(true);
    }
    expect(store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'too fast' })).toMatchObject({
      ok: false,
      code: 'rate_limited',
    });

    // After window passes, sending works again.
    clock.advance(RATE_LIMIT_WINDOW_MS + 1);
    expect(store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'after cooldown' }).ok).toBe(true);

    // After 7 days, old messages are pruned.
    clock.advance(RETENTION_MS + 1);
    expect(store.recent('L1')).toEqual([]);
  });

  it('keeps a game id on a message, in the league only, and drops one that is too long', () => {
    const db = memoryDb();
    const store = new ChatStore(db);
    const threaded = store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'What a catch', gameId: '401873109' });
    if (!threaded.ok) throw new Error('expected ok');
    expect(threaded.message.gameId).toBe('401873109');
    const plain = store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'Good luck all' });
    if (!plain.ok) throw new Error('expected ok');
    expect(plain.message).not.toHaveProperty('gameId');
    const long = store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'x', gameId: 'g'.repeat(65) });
    if (!long.ok) throw new Error('expected ok');
    expect(long.message).not.toHaveProperty('gameId');
    expect(store.recent('L1').map((m) => m.gameId)).toEqual(['401873109', undefined, undefined]);
    expect(store.recent('L2')).toEqual([]);
  });

  it('toggles reactions per user and isolates leagues', () => {
    const db = memoryDb();
    const store = new ChatStore(db);
    const sent = store.send({ leagueId: 'L1', userId: 'u1', userName: 'Me', teamName: 'Team A', text: 'TD!' });
    if (!sent.ok) throw new Error('expected ok');
    const id = sent.message.id;

    expect(store.react('L2', id, 'u2', '🔥')).toMatchObject({ ok: false, code: 'bad_request' });
    expect(store.react('L1', id, 'u1', '🔥')).toMatchObject({ ok: true, reactions: { '🔥': 1 } });
    expect(store.react('L1', id, 'u2', '🔥')).toMatchObject({ ok: true, reactions: { '🔥': 2 } });
    expect(store.react('L1', id, 'u1', '🔥')).toMatchObject({ ok: true, reactions: { '🔥': 1 } });
  });
});

describe('LiveHub chat, presence, and plays', () => {
  function setup() {
    const clock = testClock(Date.parse('2026-12-13T22:40:00.000Z'));
    const SCOREBOARD = 'league/470.l.10001/scoreboard';
    const ROSTER_3 = 'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14';
    const yahoo = fakeYahooApi({
      ...leagueRoutes(),
      [SCOREBOARD]: [{ body: yahooFixture('api-scoreboard') }, STONE_TD.scoreboard],
      [ROSTER_3]: [{ body: yahooFixture('api-roster-3') }, STONE_TD.roster3],
    });
    const db = memoryDb();
    const d1 = pairedDevice(db, clock.now, yahoo.fetch).deviceId;
    const d2 = pairedDevice(db, clock.now, yahoo.fetch).deviceId;
    const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: clock.now });
    settings.save(d1, { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' });
    settings.save(d2, { leagueId: '470.l.10001', teamId: '470.l.10001.t.8' });
    const chat = new ChatStore(db, clock.now);
    const live = new LiveHub({
      yahoo: new YahooLeagues({ api: new YahooApi({ tokens: pairedDevice(db, clock.now, yahoo.fetch).tokens, fetch: yahoo.fetch }), now: clock.now }),
      following: (id) => settings.following(id),
      chat,
      now: clock.now,
      log: { warn: () => undefined },
      cadence: BY_HAND,
    });
    hubs.push(live);
    live.setGames(week14Games());
    return { live, d1, d2, db, chat };
  }

  it('broadcasts chat, reactions, and presence within the league and populates snapshots', async () => {
    const { live, d1, d2 } = setup();
    const p1 = new FakePeer();
    const p2 = new FakePeer();
    await live.connect(p1, d1);
    await live.connect(p2, d2);

    live.receive(p1, d1, JSON.stringify({ t: 'hello', v: 1, device: 'tv', appVersion: '0.1.0', delaySec: 32 }));
    live.receive(p1, d1, JSON.stringify({ t: 'watching', v: 1, gameId: '990011', channelLabel: 'CBS HD', delaySec: 32 }));

    const lastPresence = p2.of('presence').at(-1)!.presence as Message[];
    expect(lastPresence).toEqual([
      expect.objectContaining({ userId: '470.l.10001.t.3', gameId: '990011', channelLabel: 'CBS HD', delaySec: 32, device: 'tv' }),
    ]);

    live.receive(p1, d1, JSON.stringify({ t: 'chat.send', v: 1, text: 'Let us go!', kind: 'gloat' }));
    const received = p2.of('chat').at(-1)!.message as Message;
    expect(received).toMatchObject({ text: 'Let us go!', kind: 'gloat', leagueId: '470.l.10001' });

    live.receive(p2, d2, JSON.stringify({ t: 'chat.react', v: 1, messageId: received.id, emoji: '😂' }));
    expect(p1.of('react').at(-1)).toMatchObject({ messageId: received.id, reactions: { '😂': 1 } });

    // A third connection receives recent chat and current presence in its snapshot.
    const p3 = new FakePeer();
    await live.connect(p3, d2);
    const snap = p3.of('snapshot')[0]!;
    expect(snap.chat.recent).toHaveLength(1);
    expect(snap.presence).toHaveLength(1);

    // Disconnect removes p1 from presence.
    p1.close();
    expect(p2.of('presence').at(-1)!.presence).toEqual([]);
  });

  it('emits play events when a starter enters the red zone', async () => {
    const { live, d1 } = setup();
    const p1 = new FakePeer();
    await live.connect(p1, d1);

    live.setGames(week14Games().map((g) => (g.id === '990011' ? { ...g, offense: 'away', down: 1, distance: 10, yardLine: 'DEN 18', redZone: true } : g)));
    const plays = p1.of('play');
    expect(plays.length).toBeGreaterThanOrEqual(1);
    expect(plays[0]!.play).toMatchObject({ gameId: '990011', kind: 'redzone', side: 'me' });
  });
});

describe('GET /chat', () => {
  it('serves the mobile chat web page', async () => {
    const app = await buildApp({ config: { logLevel: 'silent' }, db: memoryDb() });
    const res = await app.inject({ method: 'GET', url: '/chat' });
    expect(res.statusCode).toBe(200);
    expect(res.headers['content-type']).toContain('text/html');
    expect(res.body).toContain('Couchside Trash Talk');
    await app.close();
  });
});
