import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { normalizeEspnScoreboard } from '../src/feed/espn.js';
import type { Game } from '../src/feed/types.js';
import { LiveHub, type Peer } from '../src/live/hub.js';
import { Replay } from '../src/replay/player.js';
import { openRecording, RECORDING_VERSION, RecordingWriter } from '../src/replay/recording.js';
import { SportsBoard, sportsDayOver, type SportsLeagueState } from '../src/sports/board.js';
import { EspnSportsFeed, normalizeSportsScoreboard } from '../src/sports/espn.js';
import { leagueOfSource, parseSportsLeagues, scoreboardUrl, sportsSourceId, type SportsLeagueId } from '../src/sports/leagues.js';
import { nflSportsGames } from '../src/sports/nfl.js';
import type { SportsFeed, SportsGame } from '../src/sports/types.js';
import { memoryDb, PAIRING_CONFIG, pairedDevice, testClock } from './helpers/bridge.js';

function fixture(name: string): unknown {
  return JSON.parse(readFileSync(new URL(`./fixtures/sports/${name}`, import.meta.url), 'utf8'));
}

describe("ESPN's scoreboards for other leagues", () => {
  it('reads a real NBA answer: teams, scores, records, colors and each market\'s broadcasts', () => {
    const { games, skipped } = normalizeSportsScoreboard(fixture('nba-2026-03-31-final.json'), 'nba');
    expect(skipped).toBe(0);
    expect(games.map((g) => `${g.away.abbr} ${g.away.score} @ ${g.home.abbr} ${g.home.score} ${g.status}`)).toEqual([
      'PHX 111 @ ORL 115 final',
      'CHA 117 @ BKN 86 final',
      'TOR 116 @ DET 127 final',
    ]);
    const orl = games[0]!;
    expect(orl.league).toBe('nba');
    expect(orl.start).toBe('2026-03-31T23:00:00.000Z');
    expect(orl.detail).toBe('Final');
    expect(orl.period).toBe(4);
    expect(orl.clock).toBeUndefined();
    expect(orl.home).toMatchObject({ abbr: 'ORL', name: 'Magic', displayName: 'Orlando Magic', location: 'Orlando', record: '40-35', color: '0150b5' });
    expect(orl.home.rank).toBeUndefined();
    expect(orl.broadcasts).toEqual([
      { name: 'FanDuel SN FL', market: 'home' },
      { name: "Arizona's Family 3TV", market: 'away' },
      { name: 'Suns Live', market: 'away' },
      { name: 'NBA League Pass', market: 'away' },
    ]);
  });

  it('marks national broadcasts as national', () => {
    const [game] = normalizeSportsScoreboard(fixture('basketball-nba-20261011.json'), 'nba').games;
    expect(game!.broadcasts).toEqual([{ name: 'NBA TV', market: 'national' }]);
  });

  it('reads games on, at halftime and to come, and skips an event it can\'t read', () => {
    const { games, skipped } = normalizeSportsScoreboard(fixture('nba-live-edited.json'), 'nba');
    expect(skipped).toBe(1);
    const [on, half, pre] = games;
    expect(on).toMatchObject({ status: 'live', period: 3, clock: '4:12', detail: '4:12 - 3rd' });
    expect(half).toMatchObject({ status: 'half', period: 2, detail: 'Halftime' });
    expect(half!.clock).toBeUndefined();
    expect(pre).toMatchObject({ status: 'pre', detail: '3/31 - 10:00 PM EDT' });
    expect(pre!.period).toBeUndefined();
    expect([pre!.home.score, pre!.away.score]).toEqual([0, 0]);
    // Basketball has no downs or red zone.
    expect(on!.redZone).toBeUndefined();
    expect(on!.possession).toBeUndefined();
  });

  it('reads college football: rank, possession, down and distance, and the red zone only on a real down', () => {
    const { games } = normalizeSportsScoreboard(fixture('football-live-edited.json'), 'ncaaf');
    const [drive, kickoff, postponed] = games;
    expect(drive).toMatchObject({ status: 'live', period: 2, clock: '8:32', possession: 'away', redZone: true, downDistance: '3rd & 7 at JAX 18', neutralSite: true });
    expect(drive!.home.rank).toBe(4);
    // 99 means unranked.
    expect(drive!.away.rank).toBeUndefined();
    expect(kickoff!.redZone).toBe(false);
    expect(kickoff!.downDistance).toBeUndefined();
    expect(postponed).toMatchObject({ status: 'postponed', detail: 'Postponed' });
    expect(postponed!.period).toBeUndefined();
  });

  it("passes on each team's logo, only from ESPN's own picture host", () => {
    const read = (logo: unknown) => {
      const body = structuredClone(fixture('nba-2026-03-31-final.json')) as { events: { competitions: { competitors: { homeAway: string; team: Record<string, unknown> }[] }[] }[] };
      body.events[0]!.competitions[0]!.competitors.find((c) => c.homeAway === 'home')!.team.logo = logo;
      const { games, skipped } = normalizeSportsScoreboard(body, 'nba');
      expect(skipped).toBe(0);
      return games[0]!.home.logo;
    };
    const real = 'https://a.espncdn.com/i/teamlogos/nba/500/scoreboard/orl.png';
    expect(read(real)).toBe(real);
    for (const other of ['http://a.espncdn.com/orl.png', 'https://a.espncdn.com.example.com/orl.png', 'https://example.com/orl.png', 'orl.png', '', 7, undefined]) expect(read(other)).toBeUndefined();
  });

  it('leaves football fields off for a basketball league even if ESPN sent a situation', () => {
    const { games } = normalizeSportsScoreboard(fixture('football-live-edited.json'), 'nba');
    expect(games[0]!.redZone).toBeUndefined();
  });

  it("reads soccer's endings: full time, after extra time, on penalties", () => {
    const epl = normalizeSportsScoreboard(fixture('soccer-eng1-20261011.json'), 'epl').games[0]!;
    expect(epl).toMatchObject({ status: 'final', detail: 'FT' });
    expect(epl.home.location ?? epl.home.name).toBeTruthy();
    expect(epl.broadcasts).toEqual([
      { name: 'USA Net', market: 'national' },
      { name: 'Universo', market: 'national' },
    ]);
    expect(normalizeSportsScoreboard(fixture('soccer-uefachampions-20220412.json'), 'ucl').games[0]).toMatchObject({ status: 'final', detail: 'AET' });
    expect(normalizeSportsScoreboard(fixture('soccer-uefachampions-20240417.json'), 'ucl').games[0]).toMatchObject({ status: 'final', detail: 'FT-Pens' });
  });

  it('throws only when the answer has no events list', () => {
    expect(() => normalizeSportsScoreboard({ nope: true }, 'nhl')).toThrow(/no events list/);
    expect(normalizeSportsScoreboard({ events: [] }, 'nhl')).toEqual({ games: [], skipped: 0 });
  });

  it('asks the right address, and reports answers and failures', async () => {
    const answers: unknown[] = [];
    const urls: string[] = [];
    let fail = false;
    const feed = new EspnSportsFeed({
      fetch: (async (url: string) => {
        urls.push(url);
        return fail ? new Response('down', { status: 503 }) : Response.json(fixture('nba-2026-03-31-final.json'));
      }) as unknown as typeof fetch,
      onAnswer: (a) => void answers.push('body' in a ? ['ok', a.league, a.status] : ['failed', a.league, a.status]),
    });
    expect(await feed.games('nba')).toHaveLength(3);
    fail = true;
    await expect(feed.games('nhl')).rejects.toThrow(/HTTP 503/);
    expect(urls).toEqual([scoreboardUrl('nba'), scoreboardUrl('nhl')]);
    expect(urls[1]).toBe('https://site.api.espn.com/apis/site/v2/sports/hockey/nhl/scoreboard');
    expect(answers).toEqual([
      ['ok', 'nba', 200],
      ['failed', 'nhl', 503],
    ]);
  });
});

describe("a game's page", () => {
  const read = (name: string, league: SportsLeagueId) => normalizeSportsScoreboard(fixture(name), league).games;

  it('has the season leaders, line and venue before a real NBA game', () => {
    const game = read('nba-2026-12-21.json', 'nba')[0]!;
    expect(game).toMatchObject({ venue: 'Spectrum Center, Charlotte', line: 'PHI -1.5', overUnder: 214.5 });
    expect(game.leaders).toHaveLength(6);
    expect(game.leaders).toContainEqual({ team: 'away', label: 'PPG', name: 'T. Maxey', stat: '24.5' });
    expect(game.home.periods).toBeUndefined();
  });

  it("has each quarter's points and the game's own leaders once a real bowl game is on, and no line", () => {
    const game = read('ncaaf-2026-12-21.json', 'ncaaf').find((g) => g.status === 'live')!;
    expect(game.note).toBe('Myrtle Beach Bowl');
    expect(game.away.periods).toEqual([10, 21, 7, 7]);
    expect(game.home.periods).toEqual([0, 7, 0, 3]);
    expect(game.leaders).toContainEqual({ team: 'away', label: 'PASS', name: 'M. Singleton', stat: '18/22, 243 YDS, 1 TD' });
    expect(game.line).toBeUndefined();
  });

  it("puts tonight's numbers before the season's when ESPN lists both", () => {
    const leader = (name: string, displayValue: string) => ({ name, shortDisplayName: name, leaders: [{ displayValue, athlete: { shortName: 'T. Maxey' } }] });
    const body = structuredClone(fixture('nba-2026-12-21.json')) as { events: any[] };
    const c = body.events[0].competitions[0];
    c.status.type.state = 'in';
    c.competitors[0].leaders = [leader('pointsPerGame', '24.5'), leader('points', '31'), leader('rating', '40')];
    c.competitors[1].leaders = [];
    const [game] = normalizeSportsScoreboard(body, 'nba').games;
    expect(game!.leaders!.map((l) => l.stat)).toEqual(['31']);
  });

  it('leaves out what it cannot read, and keeps the game', () => {
    const body = structuredClone(fixture('nba-2026-12-21.json')) as { events: any[] };
    const c = body.events[0].competitions[0];
    Object.assign(c, { venue: 'here', notes: 3, odds: [null], leaders: 'x' });
    c.competitors[0].leaders = [{ leaders: [] }, 7];
    c.competitors[1].leaders = null;
    const { games, skipped } = normalizeSportsScoreboard(body, 'nba');
    expect(skipped).toBe(0);
    for (const field of ['venue', 'note', 'line', 'leaders'] as const) expect(games[0]![field]).toBeUndefined();
  });

  it('is there for the NFL too', () => {
    // College football's answer has the NFL's format, less the week.
    const { games } = normalizeEspnScoreboard({ ...(fixture('ncaaf-2026-12-21.json') as object), week: { number: 16 } });
    const live = nflSportsGames(games).find((g) => g.status === 'live')!;
    expect(live).toMatchObject({ note: 'Myrtle Beach Bowl', home: { record: '7-5', periods: [0, 7, 0, 3] } });
    expect(live.leaders).toHaveLength(3);
  });
});

describe('SPORTS_LEAGUES', () => {
  it('defaults to the NBA, NHL and college football, and takes none or a list', () => {
    expect(parseSportsLeagues(undefined)).toEqual({ leagues: ['nba', 'nhl', 'ncaaf', 'epl', 'mls'] });
    expect(parseSportsLeagues('none')).toEqual({ leagues: [] });
    // The NFL is the game feed's, never polled twice.
    expect(parseSportsLeagues(' NBA, epl,nba , nfl')).toEqual({ leagues: ['nba', 'epl'] });
    expect(parseSportsLeagues('nba, cricket')).toEqual({ problem: expect.stringContaining("doesn't know cricket") });
  });

  it('is read from .env, and a wrong one is named without its value', () => {
    expect(loadConfig({}).sportsLeagues).toEqual(['nba', 'nhl', 'ncaaf', 'epl', 'mls']);
    expect(loadConfig({ SPORTS_LEAGUES: 'mlb,mls' }).sportsLeagues).toEqual(['mlb', 'mls']);
    expect(() => loadConfig({ SPORTS_LEAGUES: 'curling' })).toThrow(/SPORTS_LEAGUES: doesn't know curling/);
  });

  it('names recording sources per league', () => {
    expect(sportsSourceId('nhl')).toBe('espn.sports:nhl');
    expect(leagueOfSource('espn.sports:nhl')).toBe('nhl');
    expect(leagueOfSource('espn.sports:curling')).toBeUndefined();
    expect(leagueOfSource('espn.scoreboard')).toBeUndefined();
  });
});

function game(id: string, status: SportsGame['status'], start = '2026-12-21T23:00:00.000Z', league: SportsLeagueId = 'nba'): SportsGame {
  return {
    id,
    league,
    start,
    status,
    detail: status,
    home: { id: 'h', abbr: 'HOM', name: 'Home', displayName: 'Home Team', score: 0 },
    away: { id: 'a', abbr: 'AWY', name: 'Away', displayName: 'Away Team', score: 0 },
    broadcasts: [],
  };
}

/** A feed answering from a queue per league; an Error in it fails that poll. */
function scriptedFeed(script: Partial<Record<SportsLeagueId, (SportsGame[] | Error)[]>>) {
  const calls: SportsLeagueId[] = [];
  const feed: SportsFeed = {
    games: async (league) => {
      calls.push(league);
      const queue = script[league] ?? [];
      const next = queue.length > 1 ? queue.shift()! : queue[0];
      if (next instanceof Error) throw next;
      return next ?? [];
    },
  };
  return { feed, calls };
}

describe('the Sports board', () => {
  afterEach(() => {
    vi.useRealTimers();
  });

  it('polls nothing until a TV wants the Sports tab, and stops when none does', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T23:10:00Z') });
    const { feed, calls } = scriptedFeed({ nba: [[game('1', 'live')]], nhl: [[]] });
    const board = new SportsBoard({ leagues: ['nba', 'nhl'], feed });
    await vi.advanceTimersByTimeAsync(60 * 60_000);
    expect(calls).toEqual([]);
    board.setDemand(1);
    await vi.advanceTimersByTimeAsync(0);
    expect(calls.sort()).toEqual(['nba', 'nhl']);
    calls.length = 0;
    // The NBA has a game on: every 30 seconds. The NHL has none today: every 10 minutes.
    await vi.advanceTimersByTimeAsync(5 * 60_000);
    expect(calls.filter((l) => l === 'nba')).toHaveLength(10);
    expect(calls.filter((l) => l === 'nhl')).toHaveLength(0);
    await vi.advanceTimersByTimeAsync(5 * 60_000);
    expect(calls.filter((l) => l === 'nhl')).toHaveLength(1);
    board.setDemand(0);
    calls.length = 0;
    await vi.advanceTimersByTimeAsync(60 * 60_000);
    expect(calls).toEqual([]);
    board.close();
  });

  it('goes to the live pace 15 minutes before a start', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T22:00:00Z') });
    const { feed, calls } = scriptedFeed({ nhl: [[game('1', 'pre', '2026-12-21T22:10:00.000Z', 'nhl')]] });
    const board = new SportsBoard({ leagues: ['nhl'], feed });
    board.setDemand(1);
    await vi.advanceTimersByTimeAsync(2 * 60_000);
    expect(calls).toHaveLength(5);
    board.close();
  });

  it('tells listeners only when games change, the NFL included, and reports each league', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T23:10:00Z') });
    const live = game('1', 'live');
    const scored = { ...live, home: { ...live.home, score: 2 } };
    const { feed } = scriptedFeed({ nba: [[live], [live], [scored]] });
    const board = new SportsBoard({ leagues: ['nba'], feed });
    const seen: SportsLeagueState[] = [];
    board.onChange((s) => seen.push(s));
    expect(board.leagues).toEqual(['nfl', 'nba']);
    expect(board.status()).toEqual({ nfl: 'pushed', nba: 'idle' });
    board.setDemand(1);
    await vi.advanceTimersByTimeAsync(61_000);
    expect(seen.map((s) => [s.league, s.games[0]?.home.score])).toEqual([
      ['nba', 0],
      ['nba', 2],
    ]);
    expect(seen[0]).toMatchObject({ label: 'NBA', staleSince: null, updatedAt: '2026-12-21T23:10:00.000Z' });
    board.push('nfl', [game('9', 'pre', '2026-12-22T01:15:00.000Z', 'nfl')]);
    expect(seen.at(-1)).toMatchObject({ league: 'nfl', label: 'NFL' });
    board.stale('nfl', '2026-12-21T23:12:00.000Z');
    expect(seen.at(-1)).toMatchObject({ league: 'nfl', staleSince: '2026-12-21T23:12:00.000Z' });
    expect(board.status()).toEqual({ nfl: 'pushed', nba: 'ok' });
    board.close();
  });

  it('backs off while ESPN fails, goes stale after 90 seconds with games on, and recovers', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T23:10:00Z') });
    const down = new Error('HTTP 503');
    const live = [game('1', 'live')];
    const { feed, calls } = scriptedFeed({ nba: [live, down, down, down, down, live] });
    const board = new SportsBoard({ leagues: ['nba'], feed, log: { warn: () => undefined } });
    const seen: SportsLeagueState[] = [];
    board.onChange((s) => seen.push(s));
    board.setDemand(1);
    await vi.advanceTimersByTimeAsync(0);
    // Fails at +30 s, then waits 60 s, 120 s, 240 s: 30, 90, 210, 450.
    await vi.advanceTimersByTimeAsync(30_000);
    expect(board.status().nba).toBe('failing');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(calls).toHaveLength(3);
    expect(board.status().nba).toBe('failing');
    await vi.advanceTimersByTimeAsync(120_000);
    expect(calls).toHaveLength(4);
    expect(board.status().nba).toBe('stale');
    expect(seen.at(-1)).toMatchObject({ staleSince: '2026-12-21T23:10:30.000Z' });
    // The last games stay on screen meanwhile.
    expect(seen.at(-1)!.games).toEqual(live);
    await vi.advanceTimersByTimeAsync(240_000);
    expect(calls).toHaveLength(5);
    await vi.advanceTimersByTimeAsync(300_000);
    expect(calls).toHaveLength(6);
    expect(board.status().nba).toBe('ok');
    expect(seen.at(-1)).toMatchObject({ staleSince: null });
    board.close();
  });

  it('takes an empty answer while games are on as a failed poll, and keeps the games', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T23:10:00Z') });
    const live = [game('1', 'live')];
    const { feed } = scriptedFeed({ nba: [live, [], live] });
    const board = new SportsBoard({ leagues: ['nba'], feed, log: { warn: () => undefined } });
    board.setDemand(1);
    await vi.advanceTimersByTimeAsync(30_000);
    expect(board.status().nba).toBe('failing');
    expect(board.state()[1]!.games).toEqual(live);
    board.close();
  });

  it('reads on demand for GET /sports, once per pace', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T12:00:00Z') });
    const { feed, calls } = scriptedFeed({ nba: [[game('1', 'pre')]] });
    const board = new SportsBoard({ leagues: ['nba'], feed });
    const first = await board.current();
    expect(first.map((s) => [s.league, s.games.length])).toEqual([
      ['nfl', 0],
      ['nba', 1],
    ]);
    await board.current();
    expect(calls).toEqual(['nba']);
    // No TV is watching, so nothing keeps polling.
    await vi.advanceTimersByTimeAsync(60 * 60_000);
    expect(calls).toEqual(['nba']);
    board.close();
  });

  it('pushes every league in a replay, with nothing polled', async () => {
    const board = new SportsBoard({ leagues: ['nba'] });
    board.setDemand(1);
    board.push('nba', [game('1', 'live')]);
    expect(board.status()).toEqual({ nfl: 'pushed', nba: 'pushed' });
    expect(board.state()[1]!.games).toHaveLength(1);
    board.close();
  });
});

describe('when a recording of the Sports tab can stop', () => {
  const now = Date.parse('2026-12-22T04:00:00Z');
  const state = (games: SportsGame[]): SportsLeagueState[] => [{ league: 'nba', label: 'NBA', games, updatedAt: null, staleSince: null, matches: [] }];
  it('waits for games to start, and for every game to end', () => {
    expect(sportsDayOver(state([game('1', 'final')]), now, false)).toBe(false);
    expect(sportsDayOver(state([game('1', 'live')]), now, true)).toBe(false);
    expect(sportsDayOver(state([game('1', 'final'), game('2', 'pre', '2026-12-22T05:00:00.000Z')]), now, true)).toBe(false);
    expect(sportsDayOver(state([game('1', 'final'), game('2', 'pre', '2026-12-22T19:00:00.000Z')]), now, true)).toBe(true);
  });
});

const NFL: Game = {
  id: '401',
  week: 16,
  kickoff: '2026-12-21T18:00:00.000Z',
  home: { abbr: 'KC', name: 'Chiefs' },
  away: { abbr: 'DEN', name: 'Broncos' },
  status: 'live',
  quarter: 3,
  clock: '8:41',
  offense: 'away',
  down: 3,
  distance: 7,
  yardLine: 'KC 18',
  redZone: true,
  homeScore: 17,
  awayScore: 10,
};

describe("the NFL's games on the Sports tab", () => {
  it("come from the game feed's games", () => {
    expect(nflSportsGames([NFL])).toEqual([
      {
        id: '401',
        league: 'nfl',
        start: '2026-12-21T18:00:00.000Z',
        status: 'live',
        detail: 'Q3 8:41',
        period: 3,
        clock: '8:41',
        home: { id: 'KC', abbr: 'KC', name: 'Chiefs', displayName: 'Chiefs', score: 17 },
        away: { id: 'DEN', abbr: 'DEN', name: 'Broncos', displayName: 'Broncos', score: 10 },
        broadcasts: [],
        possession: 'away',
        redZone: true,
        downDistance: '3rd & 7 at KC 18',
      },
    ]);
    expect(nflSportsGames([{ ...NFL, status: 'final', quarter: 5 }])[0]!.detail).toBe('Final/OT');
  });

  it("has each team's color and logo from ESPN's answer", () => {
    const logo = 'https://a.espncdn.com/i/teamlogos/nfl/500/scoreboard/kc.png';
    const [game] = nflSportsGames([{ ...NFL, extras: { home: { color: 'e31837', logo }, away: {} } }]);
    expect(game!.home).toMatchObject({ color: 'e31837', logo });
    expect(game!.away.color).toBeUndefined();
    expect(game!.away.logo).toBeUndefined();
  });
});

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

describe('`sports` on the WebSocket', () => {
  function hubWith(board: SportsBoard) {
    return new LiveHub({ yahoo: null, following: () => null, sports: board, log: { warn: () => undefined }, cadence: { firstReadWaitMs: 50 } });
  }

  it('sends every league once to a client that says sports in hello, then each change; nothing to others', async () => {
    const pushed = new SportsBoard({ leagues: ['nba'] });
    const live = hubWith(pushed);
    const tv = new FakePeer();
    const other = new FakePeer();
    await live.connect(tv, 'device-1');
    await live.connect(other, 'device-2');
    live.receive(tv, 'device-1', JSON.stringify({ t: 'hello', v: 1, device: 'tv', sports: true }));
    live.receive(other, 'device-2', JSON.stringify({ t: 'hello', v: 1, device: 'tv' }));
    expect(tv.of('sports').map((m) => m.league)).toEqual(['nfl', 'nba']);
    live.setGames([NFL]);
    expect(tv.of('sports').at(-1)).toMatchObject({ v: 1, league: 'nfl', label: 'NFL', games: [{ id: '401', detail: 'Q3 8:41' }] });
    pushed.push('nba', [game('7', 'live')]);
    expect(tv.of('sports').at(-1)).toMatchObject({ league: 'nba', games: [{ id: '7' }] });
    expect(other.of('sports')).toEqual([]);
    live.close();
  });

  it('sends a TV only the leagues it picked, and reads a picked league SPORTS_LEAGUES leaves out', async () => {
    const { feed, calls } = scriptedFeed({ nba: [[game('1', 'live')]], mlb: [[game('9', 'pre')]] });
    const board = new SportsBoard({ leagues: ['nba'], feed });
    const live = hubWith(board);
    const picky = new FakePeer();
    const everything = new FakePeer();
    await live.connect(picky, 'device-1');
    await live.connect(everything, 'device-2');
    live.receive(picky, 'device-1', JSON.stringify({ t: 'hello', v: 1, sports: true, sportsLeagues: ['mlb', 'cricket'] }));
    live.receive(everything, 'device-2', JSON.stringify({ t: 'hello', v: 1, sports: true }));
    await vi.waitFor(() => expect([...new Set(calls)].sort()).toEqual(['mlb', 'nba']));
    await vi.waitFor(() => expect(picky.of('sports').some((m) => m.league === 'mlb' && m.games.length === 1)).toBe(true));
    expect(board.leagues).toEqual(['nfl', 'nba', 'mlb']);
    expect(new Set(picky.of('sports').map((m) => m.league))).toEqual(new Set(['nfl', 'mlb']));
    expect(new Set(everything.of('sports').map((m) => m.league))).toEqual(new Set(['nfl', 'nba', 'mlb']));
    // Changing the pick sends the newly picked leagues as they stand.
    picky.sent.length = 0;
    live.receive(picky, 'device-1', JSON.stringify({ t: 'sports.leagues', v: 1, leagues: ['nba'] }));
    expect(picky.of('sports').map((m) => m.league)).toEqual(['nfl', 'nba']);
    live.close();
  });

  it('polls only while a TV that shows the tab is connected', async () => {
    vi.useFakeTimers({ now: Date.parse('2026-12-21T23:10:00Z') });
    try {
      const { feed, calls } = scriptedFeed({ nba: [[game('1', 'live')]] });
      const board = new SportsBoard({ leagues: ['nba'], feed });
      const live = hubWith(board);
      const tv = new FakePeer();
      const connecting = live.connect(tv, 'device-1');
      await vi.advanceTimersByTimeAsync(100);
      await connecting;
      await vi.advanceTimersByTimeAsync(60_000);
      expect(calls).toEqual([]);
      live.receive(tv, 'device-1', JSON.stringify({ t: 'hello', v: 1, sports: true }));
      await vi.advanceTimersByTimeAsync(60_000);
      expect(calls).toHaveLength(3);
      expect(tv.of('sports').at(-1)).toMatchObject({ league: 'nba', games: [{ id: '1' }] });
      tv.close();
      calls.length = 0;
      await vi.advanceTimersByTimeAsync(10 * 60_000);
      expect(calls).toEqual([]);
      live.close();
    } finally {
      vi.useRealTimers();
    }
  });
});

describe('GET /sports and /health', () => {
  it("answers a paired device with every league, and reports each league's scoreboard", async () => {
    const clock = testClock();
    const db = memoryDb();
    const device = pairedDevice(db, clock.now, (async () => new Response('{}')) as unknown as typeof fetch);
    const { feed } = scriptedFeed({ nba: [[game('1', 'pre')]] });
    const sports = new SportsBoard({ leagues: ['nba'], feed });
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, sports });
    try {
      const res = await app.inject({ method: 'GET', url: '/sports', headers: { authorization: `Bearer ${device.deviceToken}` } });
      expect(res.statusCode).toBe(200);
      expect(res.json().leagues.map((l: SportsLeagueState) => [l.league, l.games.length])).toEqual([
        ['nfl', 0],
        ['nba', 1],
      ]);
      const health = (await app.inject({ method: 'GET', url: '/health' })).json();
      expect(health.sports).toEqual({ nfl: 'pushed', nba: 'ok' });
    } finally {
      await app.close();
    }
  });

  it("answers a TV that isn't paired with the scores but no channels", async () => {
    const clock = testClock();
    const db = memoryDb();
    const device = pairedDevice(db, clock.now, (async () => new Response('{}')) as unknown as typeof fetch);
    const { feed } = scriptedFeed({ nba: [[game('1', 'pre')]] });
    const sports = new SportsBoard({
      leagues: ['nba'],
      feed,
      matcher: (_id, list) => list.map((g) => ({ gameId: g.id, sourceId: 'src', channelId: 'c1', channelName: 'Private Channel', confidence: 0.9, isManual: false })),
    });
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, sports });
    try {
      const open = await app.inject({ method: 'GET', url: '/sports' });
      expect(open.statusCode).toBe(200);
      const nba = open.json().leagues.find((l: SportsLeagueState) => l.league === 'nba');
      expect(nba.games).toHaveLength(1);
      expect(nba.matches).toEqual([]);
      expect(open.body).not.toContain('Private Channel');
      const paired = await app.inject({ method: 'GET', url: '/sports', headers: { authorization: `Bearer ${device.deviceToken}` } });
      expect(paired.json().leagues.find((l: SportsLeagueState) => l.league === 'nba').matches).toHaveLength(1);
    } finally {
      await app.close();
    }
  });

  it('answers ?leagues= with those leagues and the NFL, reading one SPORTS_LEAGUES leaves out', async () => {
    const clock = testClock();
    const db = memoryDb();
    const { feed } = scriptedFeed({ nba: [[game('1', 'pre')]], mls: [[game('5', 'pre')]] });
    const sports = new SportsBoard({ leagues: ['nba'], feed });
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now, sports });
    try {
      const res = await app.inject({ method: 'GET', url: '/sports?leagues=mls,bogus' });
      expect(res.json().leagues.map((l: SportsLeagueState) => [l.league, l.games.length])).toEqual([
        ['nfl', 0],
        ['mls', 1],
      ]);
    } finally {
      await app.close();
    }
  });

  it('answers 404 on a bridge without the Sports tab', async () => {
    const clock = testClock();
    const db = memoryDb();
    const device = pairedDevice(db, clock.now, (async () => new Response('{}')) as unknown as typeof fetch);
    const app = await buildApp({ config: PAIRING_CONFIG, db, now: clock.now });
    try {
      const res = await app.inject({ method: 'GET', url: '/sports', headers: { authorization: `Bearer ${device.deviceToken}` } });
      expect(res.statusCode).toBe(404);
      expect((await app.inject({ method: 'GET', url: '/health' })).json().sports).toBeUndefined();
    } finally {
      await app.close();
    }
  });
});

describe('replaying a recording of the Sports tab', () => {
  let dir: string | undefined;
  afterEach(() => {
    if (dir) rmSync(dir, { recursive: true, force: true });
    dir = undefined;
  });

  it("serves each recorded league's games, as of where the replay is", async () => {
    dir = mkdtempSync(join(tmpdir(), 'couchside-sports-'));
    const path = join(dir, 'sports.jsonl');
    const writer = await RecordingWriter.create(path, {
      recording: RECORDING_VERSION,
      started: '2026-03-31T23:00:00.000Z',
      sources: [{ id: sportsSourceId('nba'), url: scoreboardUrl('nba') }],
      tool: 'test',
    });
    await writer.write({ t: '2026-03-31T23:00:00.000Z', source: 'espn.sports:nba', status: 200, body: fixture('nba-live-edited.json') });
    await writer.write({ t: '2026-03-31T23:00:30.000Z', source: 'espn.sports:nba', error: 'HTTP 503' });
    await writer.write({ t: '2026-03-31T23:01:00.000Z', source: 'espn.sports:nba', status: 200, body: fixture('nba-2026-03-31-final.json') });
    await writer.close();
    const replay = new Replay(await openRecording(path), { speed: 100, sleep: async () => undefined });
    expect(replay.sportsLeagues).toEqual(['nba']);
    const board = new SportsBoard({ leagues: replay.sportsLeagues });
    const seen: string[] = [];
    board.onChange((s) => seen.push(`${s.league}: ${s.games.map((g) => g.status).join(',')}`));
    await replay.run(undefined, undefined, undefined, (league, games) => board.push(league, games));
    expect(seen).toEqual(['nba: live,half,pre', 'nba: final,final,final']);
    board.close();
  });
});
