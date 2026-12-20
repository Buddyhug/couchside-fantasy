import { afterEach, describe, expect, it, vi } from 'vitest';
import { ChatStore } from '../src/chat/store.js';
import { DeviceSettingsStore } from '../src/device-settings.js';
import { LiveHub, type Cadence, type LiveHubDeps, type Peer } from '../src/live/hub.js';
import { YahooApi } from '../src/yahoo/api.js';
import { YahooLeagues } from '../src/yahoo/reader.js';
import { fakeYahooApi, leagueRoutes, memoryDb, pairedDevice, TEST_KEY, testClock, yahooFixture, type YahooAnswer } from './helpers/bridge.js';
import { STONE_TD, week14Games } from './helpers/matchup.js';

// Following several teams at once (HANDOFF 4.10).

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
  last(t: string): Message {
    const found = this.of(t).at(-1);
    if (!found) throw new Error(`no ${t} message among ${this.sent.map((m) => m.t).join(', ')}`);
    return found;
  }
}

const BY_HAND: Cadence = { yahooLiveMs: 3_600_000, yahooQuietMs: 3_600_000, rostersMs: 3_600_000, feedLiveMs: 3_600_000, feedQuietMs: 3_600_000, firstReadWaitMs: 2_000 };

const MAIN = { leagueId: '470.l.10001', teamId: '470.l.10001.t.3' };
// The work league reuses the main league's answers under its own keys: a second league to follow.
const WORK = { leagueId: '470.l.20002', teamId: '470.l.20002.t.3' };

/** One of Yahoo's main-league answers, as if it were the work league's. */
function workFixture(name: string): YahooAnswer {
  return { body: JSON.parse(JSON.stringify(yahooFixture(name)).replaceAll('470.l.10001', '470.l.20002')) };
}

function workRoutes(): Record<string, YahooAnswer> {
  return {
    'league/470.l.20002/scoreboard': workFixture('api-scoreboard'),
    'team/470.l.20002.t.3/roster;week=14/players/stats;type=week;week=14': workFixture('api-roster-3'),
    'team/470.l.20002.t.8/roster;week=14/players/stats;type=week;week=14': workFixture('api-roster-8'),
  };
}

let hubs: LiveHub[] = [];
afterEach(() => {
  for (const hub of hubs) hub.close();
  hubs = [];
});

function setup(options: { routes?: Record<string, YahooAnswer | YahooAnswer[]>; hub?: Partial<LiveHubDeps> } = {}) {
  const clock = testClock(Date.parse('2026-12-13T22:40:00.000Z'));
  const yahoo = fakeYahooApi({ ...leagueRoutes(), ...workRoutes(), ...options.routes });
  const db = memoryDb();
  const { deviceId, tokens } = pairedDevice(db, clock.now, yahoo.fetch);
  const settings = new DeviceSettingsStore({ db, key: TEST_KEY, now: clock.now });
  settings.save(deviceId, { ...MAIN, teams: [MAIN, WORK] });
  const chat = new ChatStore(db, clock.now);
  const live = new LiveHub({
    yahoo: new YahooLeagues({ api: new YahooApi({ tokens, fetch: yahoo.fetch }), now: clock.now }),
    following: (id) => settings.following(id),
    teams: (id) => settings.teams(id),
    selectTeam: (id, key) => settings.select(id, key),
    chat,
    now: clock.now,
    log: { warn: () => undefined },
    cadence: BY_HAND,
    ...options.hub,
  });
  hubs.push(live);
  live.setGames(week14Games());
  return { live, deviceId, yahoo, clock, settings, db, chat };
}

async function connected(live: LiveHub, deviceId: string, hello?: Message): Promise<FakePeer> {
  const peer = new FakePeer();
  await live.connect(peer, deviceId);
  if (hello) live.receive(peer, deviceId, JSON.stringify({ t: 'hello', v: 1, ...hello }));
  return peer;
}

describe('following several teams', () => {
  it('reads every followed team and sends each matchup in the snapshot, the active one as `matchup`', async () => {
    const { live, deviceId, yahoo } = setup();
    const peer = await connected(live, deviceId);
    const snapshot = peer.last('snapshot');
    expect(snapshot.following).toEqual(MAIN);
    expect(snapshot.matchup.me.teamName).toBe('Couch Potatoes');
    expect(snapshot.teams.map((t: Message) => [t.teamKey, t.leagueId, t.matchup?.me.points])).toEqual([
      [MAIN.teamId, MAIN.leagueId, 85.9],
      [WORK.teamId, WORK.leagueId, 85.9],
    ]);
    const paths = yahoo.calls.map((c) => c.url);
    expect(paths.some((u) => u.includes('league/470.l.10001/scoreboard'))).toBe(true);
    expect(paths.some((u) => u.includes('league/470.l.20002/scoreboard'))).toBe(true);
  });

  it("sends a client that doesn't read teamKey only the active team's matchup changes", async () => {
    const { live, deviceId } = setup({ routes: { 'league/470.l.20002/scoreboard': [workFixture('api-scoreboard'), changedWork('scoreboard')], 'team/470.l.20002.t.3/roster;week=14/players/stats;type=week;week=14': [workFixture('api-roster-3'), changedWork('roster3')] } });
    const peer = await connected(live, deviceId, { device: 'tv' });
    await live.refresh();
    expect(peer.of('matchup')).toHaveLength(0);
    expect(peer.of('play')).toHaveLength(0);
  });

  it('sends a client that reads teamKey every followed matchup, each with its teamKey, and plays labeled with the team', async () => {
    const { live, deviceId } = setup({ routes: { 'league/470.l.20002/scoreboard': [workFixture('api-scoreboard'), changedWork('scoreboard')], 'team/470.l.20002.t.3/roster;week=14/players/stats;type=week;week=14': [workFixture('api-roster-3'), changedWork('roster3')] } });
    const peer = await connected(live, deviceId, { device: 'tv', teams: true });
    peer.sent.length = 0;
    await live.refresh();
    const matchup = peer.last('matchup');
    expect(matchup.teamKey).toBe(WORK.teamId);
    expect(matchup.matchup.me.points).toBe(92.4);
    const plays = peer.of('play');
    expect(plays.length).toBeGreaterThan(0);
    expect(plays.every((m) => m.play.teamKey === WORK.teamId)).toBe(true);
  });

  it('labels the active team’s matchup changes with its teamKey too', async () => {
    const { live, deviceId } = setup({ routes: { 'league/470.l.10001/scoreboard': [{ body: yahooFixture('api-scoreboard') }, STONE_TD.scoreboard], 'team/470.l.10001.t.3/roster;week=14/players/stats;type=week;week=14': [{ body: yahooFixture('api-roster-3') }, STONE_TD.roster3] } });
    const peer = await connected(live, deviceId, { device: 'tv' });
    await live.refresh();
    expect(peer.last('matchup')).toMatchObject({ teamKey: MAIN.teamId, matchup: { me: { points: 92.4 } } });
  });
});

describe('team.select', () => {
  it("switches the active team and answers with the new league's chat and presence", async () => {
    const { live, deviceId, settings, chat } = setup();
    chat.send({ leagueId: WORK.leagueId, userId: 'u9', userName: 'Boss', teamName: 'Boss', text: 'Hi work league' });
    const peer = await connected(live, deviceId, { device: 'tv', teams: true });
    live.receive(peer, deviceId, JSON.stringify({ t: 'team.select', v: 1, teamKey: WORK.teamId }));
    expect(settings.following(deviceId)).toEqual(WORK);
    const team = peer.last('team');
    expect(team).toMatchObject({ teamKey: WORK.teamId, following: WORK });
    expect(team.chat.recent.map((m: Message) => m.text)).toEqual(['Hi work league']);
    expect(team.presence.map((p: Message) => p.userId)).toEqual([WORK.teamId]);
    expect(peer.of('snapshot')).toHaveLength(1);
  });

  it("starts a client that doesn't read teamKey over with a snapshot of the new team", async () => {
    const { live, deviceId } = setup();
    const peer = await connected(live, deviceId, { device: 'tv' });
    live.receive(peer, deviceId, JSON.stringify({ t: 'team.select', v: 1, teamKey: WORK.teamId }));
    await vi.waitFor(() => expect(peer.of('snapshot')).toHaveLength(2));
    expect(peer.last('snapshot').following).toEqual(WORK);
    expect(peer.of('team')).toHaveLength(0);
  });

  it("says so when the device doesn't follow that team", async () => {
    const { live, deviceId, settings } = setup();
    const peer = await connected(live, deviceId, { device: 'tv', teams: true });
    live.receive(peer, deviceId, JSON.stringify({ t: 'team.select', v: 1, teamKey: '470.l.99999.t.1' }));
    expect(peer.last('error')).toMatchObject({ code: 'unknown_team' });
    expect(settings.following(deviceId)).toEqual(MAIN);
  });

  it('sends chat from every followed league to a client that reads teamKey, and only the active league to one that does not', async () => {
    const { live, deviceId, db, clock, yahoo, settings } = setup();
    const modern = await connected(live, deviceId, { device: 'tv', teams: true });
    const other = pairedDevice(db, clock.now, yahoo.fetch).deviceId;
    settings.save(other, { ...MAIN, teams: [MAIN, WORK] });
    const old = await connected(live, other, { device: 'tv' });
    live.injectExternalChat({ leagueId: WORK.leagueId, userId: 'gm', userName: 'GroupMe', teamName: 'GroupMe', text: 'From work' });
    expect(modern.last('chat').message).toMatchObject({ leagueId: WORK.leagueId, text: 'From work' });
    expect(old.of('chat')).toHaveLength(0);
  });
});

/** The work league's answers after Stone's touchdown. */
function changedWork(which: 'scoreboard' | 'roster3'): YahooAnswer {
  const answer = STONE_TD[which] as { body: unknown };
  return { body: JSON.parse(JSON.stringify(answer.body).replaceAll('470.l.10001', '470.l.20002')) };
}
