import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { normalizeEspnScoreboard } from '../src/feed/espn.js';
import type { Game } from '../src/feed/types.js';
import { chance, dealOrder, DEMO_LEAGUE_ID, DEMO_OPPONENT_ID, DEMO_TEAM_ID, DemoLeague } from '../src/replay/demo-league.js';
import { Replay } from '../src/replay/player.js';
import { openRecording } from '../src/replay/recording.js';
import { isStarter } from '../src/yahoo/matchup.js';
import { espnBoard, fakeClock, type FakeGame } from './helpers/espn.js';

/** Thursday's MIN @ NE, recorded on 10 Dec 2026: from 0-0 in the second quarter to the final, MIN 10 NE 9. */
const THURSDAY = fileURLToPath(new URL('./fixtures/sundays/2026-12-10.jsonl.br', import.meta.url));

/** A whole recorded game takes seconds to read, more with the other test files running alongside. */
const SLOW = { timeout: 60_000 };

/** Where the tests start Thursday's replay, as with `--from 03:00` (UTC): halfway through the third quarter. */
const FROM = Date.parse('2026-12-11T03:00:00.000Z');

type Board = { at: number; games: Game[] };
type Played = {
  /** Every scoreboard the replay showed the demo league. */
  boards: Board[];
  /** When it handed games to the rest of the bridge. */
  handedOver: number[];
};

/** Thursday's recording, replayed from FROM as the demo league sees it. Read once: it takes a while. */
let thursday: Promise<Played> | undefined;
function playThursday(): Promise<Played> {
  thursday ??= (async () => {
    const boards: Board[] = [];
    const handedOver: number[] = [];
    const clock = fakeClock(0);
    const replay = new Replay(await openRecording(THURSDAY), {
      speed: 100,
      from: FROM,
      now: clock.now,
      sleep: clock.sleep,
      observe: (games, at) => boards.push({ at, games }),
    });
    await replay.run((_games, at) => handedOver.push(at));
    return { boards, handedOver };
  })();
  return thursday;
}

function playedThrough(boards: readonly Board[]): DemoLeague {
  const demo = new DemoLeague();
  for (const { at, games } of boards) demo.observe(games, at);
  return demo;
}

/** A player as the tests compare them: slot, name and NFL team. */
const seat = (p: { slot: string; name: string; nflTeam: string }) => `${p.slot} ${p.name} ${p.nflTeam}`;

describe('the demo league on a recorded game day', () => {
  it("deals both made-up teams to the recorded day's game, slot against slot", SLOW, async () => {
    const [first] = (await playThursday()).boards;
    const demo = new DemoLeague();
    demo.observe(first!.games, first!.at);

    const matchup = demo.matchup();
    expect(matchup).toMatchObject({ week: 14, status: 'live', isPlayoffs: false });
    expect(matchup.me).toMatchObject({ teamId: DEMO_TEAM_ID, teamName: 'Couch Potatoes', projected: 101.3 });
    expect(matchup.opp).toMatchObject({ teamId: DEMO_OPPONENT_ID, teamName: 'Taco <Tuesday> & Co', projected: 97.2 });
    // Only MIN @ NE is on within a day of the recording's start, so everyone plays in it,
    // each against the other team's player in the same slot.
    expect(matchup.me.roster.map(seat)).toEqual([
      'QB Rowan Pike MIN',
      'WR Ellis Grant NE',
      'WR Sasha Bloom MIN',
      'RB Toby Marsh NE',
      'RB Jamie Cruz MIN',
      'TE Dana Holt NE',
      'FLEX Remy Fox MIN',
      'K Kit Ramos NE',
      'DEF Vikings MIN',
      'BN Alex Merritt NE',
      'BN Parker Snow MIN',
      'BN Logan Pratt NE',
      'IR Shay Dunn MIN',
    ]);
    expect(matchup.opp.roster.map(seat)).toEqual([
      'QB Morgan Vale NE',
      'WR Jesse Wolfe MIN',
      'WR Riley Shore NE',
      'RB Cam Bishop MIN',
      'RB Hayden Price NE',
      'TE Blair Nash MIN',
      'FLEX Sky Medina NE',
      'K Tatum Greer MIN',
      'DEF Patriots NE',
      'BN Reese Hollis MIN',
      'BN Ari Wade NE',
    ]);
    expect(matchup.me.roster.at(-1)).toMatchObject({ pos: 'RB', status: 'IR' });
    const ids = [...matchup.me.roster, ...matchup.opp.roster].map((p) => p.id);
    expect(new Set(ids).size).toBe(24);
    for (const id of ids) expect(id).toMatch(/^0\.p\.\d+$/);
  });

  it('scores the game as it goes, the same way every time', SLOW, async () => {
    const { boards } = await playThursday();
    const demo = playedThrough(boards);
    const { me, opp, status } = demo.matchup();
    expect(status).toBe('live'); // Sunday's games are still to come
    expect([me.points, opp.points]).toEqual([69.52, 60.79]);
    const points = Object.fromEntries([...me.roster, ...opp.roster].map((p) => [p.name, p.points]));
    expect(points).toMatchObject({
      'Rowan Pike': 16.18,
      // NE's three field goals, the first a long one.
      'Kit Ramos': 10,
      // MIN's extra point and field goal.
      'Tatum Greer': 4,
      // Each allowed 7 to 13.
      Vikings: 4,
      Patriots: 4,
      'Shay Dunn': 0,
    });
    // Only the starters count.
    expect(me.points).toBe(me.roster.filter((p) => isStarter(p.slot)).reduce((sum, p) => sum + Math.round(p.points * 100), 0) / 100);
    expect(playedThrough(boards).matchup()).toEqual(demo.matchup());
  });

  it('plays out the same with --from, since it sees the scoreboards before it too', SLOW, async () => {
    const { boards, handedOver } = await playThursday();
    // All 296 of ESPN's scoreboards in the recording, from its first...
    expect(boards).toHaveLength(296);
    expect(new Date(boards[0]!.at).toISOString()).toBe('2026-12-11T02:04:50.125Z');
    // ...while the rest of the bridge was handed the games at FROM, then each scoreboard after it.
    expect(handedOver[0]).toBe(FROM);
    expect(handedOver.slice(1)).toEqual(boards.filter((b) => b.at >= FROM).map((b) => b.at));
  });
});

const KICKOFF = '2026-12-13T18:00:00.000Z';

/** One game, Away 1 (A1) at Home 1 (H1), as scripted scoreboards seen one after another. */
function oneGame() {
  const demo = new DemoLeague();
  let looks = 0;
  /** Shows the demo league the game as it now stands. Returns everyone's points by name. */
  const show = (game: Partial<FakeGame>): Record<string, number> => {
    const board = espnBoard([{ id: '1', kickoff: KICKOFF, state: 'in', period: 1, ...game }]);
    demo.observe(normalizeEspnScoreboard(board).games, Date.parse(KICKOFF) + looks++ * 60_000);
    const { me, opp } = demo.matchup();
    return Object.fromEntries([...me.roster, ...opp.roster].map((p) => [p.name, p.points]));
  };
  return { demo, show };
}

/** What each player gained from one look to the next, leaving out those who gained nothing. */
function gains(before: Record<string, number>, after: Record<string, number>): Record<string, number> {
  return Object.fromEntries(
    Object.entries(after)
      .filter(([name, points]) => points !== before[name])
      .map(([name, points]) => [name, Math.round((points - before[name]!) * 100) / 100]),
  );
}

// Dealt to one game, the two teams' players line up like this.
const A1 = { qb: 'Rowan Pike', k: 'Tatum Greer', def: 'Away 1', skill: ['Sasha Bloom', 'Jamie Cruz', 'Remy Fox', 'Parker Snow', 'Jesse Wolfe', 'Cam Bishop', 'Blair Nash', 'Reese Hollis'] };
const H1 = { qb: 'Morgan Vale', k: 'Kit Ramos', def: 'Home 1', skill: ['Ellis Grant', 'Toby Marsh', 'Dana Holt', 'Alex Merritt', 'Logan Pratt', 'Riley Shore', 'Hayden Price', 'Sky Medina', 'Ari Wade'] };
const RUNNING_BACKS = new Set(['Jamie Cruz', 'Cam Bishop', 'Toby Marsh', 'Alex Merritt', 'Hayden Price', 'Sky Medina', 'Ari Wade']);

/** At most one of `skill` gained `points`, and nobody but `others` gained anything else. */
function oneOf(gained: Record<string, number>, skill: string[], points: number, others: string[]): string | undefined {
  const rest = Object.entries(gained).filter(([name]) => !others.includes(name));
  expect(rest.length).toBeLessThanOrEqual(1);
  const [one] = rest;
  if (!one) return undefined;
  expect(skill).toContain(one[0]);
  expect(one[1]).toBe(points);
  return one[0];
}

describe("the demo league's scoring", () => {
  it("starts everyone at nothing, but the defenses, which haven't allowed a point", () => {
    const { show } = oneGame();
    const atKickoff = show({ home: 0, away: 0 });
    expect(Object.entries(atKickoff).filter(([, points]) => points !== 0)).toEqual([
      [A1.def, 10],
      [H1.def, 10],
    ]);
    expect(Object.keys(atKickoff)).toHaveLength(24);
  });

  it('gives a field goal to the kicker, three points or more for a long one', () => {
    const { show } = oneGame();
    const before = show({});
    const gained = gains(before, show({ home: 3 }));
    expect(Object.keys(gained).sort()).toEqual([A1.def, H1.k]);
    expect([3, 4, 5]).toContain(gained[H1.k]);
    expect(gained[A1.def]).toBe(-3);
  });

  it('gives a touchdown to one of the players on that team or to nobody of ours, a pass to its quarterback, and the extra point to its kicker', () => {
    const { show } = oneGame();
    let before = show({});
    let away = 0;
    const scorers = new Set<string>();
    for (let td = 0; td < 6; td++) {
      away += 7;
      const after = show({ away });
      const gained = gains(before, after);
      expect(gained[A1.k]).toBe(1);
      const scorer = oneOf(gained, A1.skill, 6, [A1.k, A1.qb, H1.def]);
      if (scorer) {
        scorers.add(scorer);
        expect(gained[A1.qb]).toBe(RUNNING_BACKS.has(scorer) ? undefined : 4);
      } else {
        expect([undefined, 4]).toContain(gained[A1.qb]);
      }
      before = after;
    }
    expect(scorers.size).toBeGreaterThan(1);
  });

  it('tells a two-point try from a safety by whether a touchdown waits for its try', () => {
    const { show } = oneGame();
    const start = show({});
    const touchdown = show({ home: 6 });
    expect(gains(start, touchdown)[A1.def]).toBe(-3); // 6 allowed
    // A touchdown waits for its try: two points next is a two-point try.
    const tryMade = gains(touchdown, show({ home: 8 }));
    expect(tryMade[A1.def]).toBe(-3); // 8 allowed
    expect(tryMade[H1.def]).toBeUndefined(); // no safety
    oneOf(tryMade, H1.skill, 2, [A1.def]);

    // Two points with no touchdown waiting are a safety, for the scoring team's defense.
    const safety = gains(show({ home: 8 }), show({ home: 10 }));
    expect(safety).toEqual({ [H1.def]: 2 });

    // A lone point after a touchdown is its extra point.
    const touchdownAgain = show({ home: 16 });
    expect(gains(touchdownAgain, show({ home: 17 }))).toEqual({ [H1.k]: 1 });
  });

  it('gives each red-zone trip yards once: to the passer, and to whoever carried it or nobody of ours', () => {
    const { show } = oneGame();
    const start = show({});
    const inside = show({ redZone: true, offense: 'home' });
    const trip = gains(start, inside);
    expect(trip[H1.qb]).toBe(1.2);
    oneOf(trip, H1.skill, 2.8, [H1.qb]);
    expect(gains(inside, show({ redZone: true, offense: 'home' }))).toEqual({});

    const out = show({ redZone: false, offense: 'away' });
    expect(gains(inside, out)).toEqual({});
    expect(gains(out, show({ redZone: true, offense: 'home' }))[H1.qb]).toBe(1.2);
  });

  it("gives each player yards for each quarter played, by position, but kickers, defenses and IR players none", () => {
    const { show } = oneGame();
    /** A quarter's yards, from half to one and a half times the position's average. */
    const range = { QB: [1.2, 3.6], RB: [0.9, 2.7], WR: [0.8, 2.4], TE: [0.5, 1.5] } as const;
    const positionOf = (name: string) =>
      name === A1.qb || name === H1.qb ? 'QB' : RUNNING_BACKS.has(name) ? 'RB' : ['Dana Holt', 'Logan Pratt', 'Blair Nash'].includes(name) ? 'TE' : 'WR';
    const expectQuarters = (gained: Record<string, number>, quarters: number) => {
      // 24 players: all but the 2 kickers, the 2 defenses and Shay Dunn on IR.
      expect(Object.keys(gained)).toHaveLength(19);
      for (const [name, yards] of Object.entries(gained)) {
        const [low, high] = range[positionOf(name)];
        expect(yards).toBeGreaterThanOrEqual(quarters * low);
        expect(yards).toBeLessThanOrEqual(quarters * high);
      }
    };

    const start = show({});
    const secondQuarter = show({ period: 2 });
    expectQuarters(gains(start, secondQuarter), 1);
    // Halftime ends the second quarter, and the final the last two.
    const half = show({ name: 'STATUS_HALFTIME', period: 2 });
    expectQuarters(gains(secondQuarter, half), 1);
    const final = show({ state: 'post', period: 4 });
    expectQuarters(gains(half, final), 2);
    expect(final['Shay Dunn']).toBe(0);
  });

  it('scores each defense by the points it has allowed, as Yahoo does by default', () => {
    const { show } = oneGame();
    const allowed = [0, 3, 6, 7, 13, 14, 20, 21, 27, 28, 34, 35, 52];
    expect(allowed.map((away) => show({ away })[H1.def])).toEqual([10, 7, 7, 4, 4, 1, 1, 0, 0, -1, -1, -4, -4]);
  });

  it('scores nothing before kickoff, and goes from pre to live to final with the week', () => {
    const demo = new DemoLeague();
    const games = (early: FakeGame['state'], late: FakeGame['state']) =>
      normalizeEspnScoreboard(
        espnBoard([
          { id: '1', kickoff: KICKOFF, state: early, home: early === 'pre' ? 0 : 7 },
          { id: '2', kickoff: '2026-12-13T21:25:00.000Z', state: late },
        ]),
      ).games;
    const at = Date.parse(KICKOFF) - 3_600_000;
    demo.observe(games('pre', 'pre'), at);
    const before = demo.matchup();
    expect(before.status).toBe('pre');
    expect([...before.me.roster, ...before.opp.roster].every((p) => p.points === 0)).toBe(true);
    // Both games have players, the late one too.
    expect(new Set(before.me.roster.map((p) => p.nflTeam))).toEqual(new Set(['A1', 'H1', 'A2', 'H2']));

    demo.observe(games('in', 'pre'), at + 3_600_000);
    expect(demo.matchup().status).toBe('live');
    demo.observe(games('post', 'post'), at + 8 * 3_600_000);
    const final = demo.matchup();
    expect(final.status).toBe('final');

    // When the scoreboard moves on to next week, the week played stays as it ended.
    const nextWeek = normalizeEspnScoreboard(espnBoard([{ id: '3', kickoff: '2026-12-20T18:00:00.000Z', state: 'pre' }], 15)).games;
    demo.observe(nextWeek, at + 40 * 3_600_000);
    expect(demo.matchup()).toEqual(final);
  });
});

describe('the demo league as Yahoo', () => {
  async function playedLeague() {
    const { demo, show } = oneGame();
    show({ home: 7, away: 3, period: 2 });
    return demo;
  }

  it("lists the one league, with Couch Potatoes as the device's team", async () => {
    const demo = await playedLeague();
    expect(await demo.leagues('any device')).toEqual([
      { leagueId: DEMO_LEAGUE_ID, name: 'Couchside Demo League', season: '2026', scoring: '½-PPR', myTeamId: DEMO_TEAM_ID },
    ]);
    expect(await demo.league('any device', DEMO_LEAGUE_ID)).toMatchObject({ settings: { receptionPoints: 0.5, superflex: false } });
    expect(await demo.league('any device', '470.l.10001')).toBeUndefined();
  });

  it("answers the hub's reads with the matchup as it stands, from either team's side", async () => {
    const demo = await playedLeague();
    const board = await demo.scoreboard('any device', DEMO_LEAGUE_ID, DEMO_TEAM_ID);
    expect(board).toMatchObject({ week: 14, status: 'live', me: { teamName: 'Couch Potatoes' }, opp: { teamName: 'Taco <Tuesday> & Co' } });
    expect(board!.me).not.toHaveProperty('roster');
    expect(await demo.rosters('any device', board!)).toEqual(demo.matchup());

    const theirs = demo.matchup(DEMO_LEAGUE_ID, DEMO_OPPONENT_ID);
    expect(theirs.me).toEqual(demo.matchup().opp);
    expect(theirs.opp).toEqual(demo.matchup().me);
  });

  it('knows no other team, and has nothing before the first scoreboard', async () => {
    const thrown = (read: () => unknown) => {
      try {
        read();
      } catch (err) {
        return err;
      }
      throw new Error('expected it to throw');
    };
    expect(thrown(() => new DemoLeague().matchup())).toMatchObject({ reason: 'unavailable' });
    const demo = await playedLeague();
    expect(thrown(() => demo.matchup('470.l.10001', '470.l.10001.t.3'))).toMatchObject({ reason: 'not_found' });
    expect(thrown(() => demo.matchup(DEMO_LEAGUE_ID, `${DEMO_LEAGUE_ID}.t.3`))).toMatchObject({ reason: 'not_found' });
  });

  it('counts a January game in the season before', async () => {
    const demo = new DemoLeague();
    demo.observe(normalizeEspnScoreboard(espnBoard([{ id: '1', kickoff: '2027-01-03T18:00:00.000Z', state: 'pre' }], 18)).games, Date.parse('2027-01-03T12:00:00.000Z'));
    expect(await demo.leagues('any device')).toMatchObject([{ season: '2026' }]);
  });
});

describe('dealOrder', () => {
  const at = Date.parse('2026-12-13T17:55:00.000Z');
  const game = (id: string, kickoff: string, state: FakeGame['state'] = 'pre'): FakeGame => ({ id, kickoff, state });
  const order = (...fakes: FakeGame[]) => dealOrder(normalizeEspnScoreboard(espnBoard(fakes)).games, at).map((g) => g.id);

  it("takes the day's games across kickoff times in turn, and leaves out those over or a day away", () => {
    expect(
      order(
        game('thu', '2026-12-11T01:15:00.000Z', 'post'),
        game('e2', '2026-12-13T18:00:00.000Z'),
        game('e1', '2026-12-13T18:00:00.000Z', 'in'),
        game('e3', '2026-12-13T18:00:00.000Z'),
        game('l1', '2026-12-13T21:05:00.000Z'),
        game('m1', '2026-12-13T21:25:00.000Z'),
        game('m2', '2026-12-13T21:25:00.000Z'),
        game('snf', '2026-12-14T01:20:00.000Z'),
        game('mnf', '2026-12-15T01:15:00.000Z'),
      ),
    ).toEqual(['e1', 'l1', 'm1', 'snf', 'e2', 'm2', 'e3']);
  });

  it('falls back to games further off, then to those over', () => {
    expect(order(game('mnf', '2026-12-15T01:15:00.000Z'), game('thu', '2026-12-11T01:15:00.000Z', 'post'))).toEqual(['mnf']);
    expect(order(game('thu', '2026-12-11T01:15:00.000Z', 'post'))).toEqual(['thu']);
    expect(order()).toEqual([]);
  });
});

describe('chance', () => {
  it('is the same for the same play, from 0 up to 1, and spread evenly', () => {
    expect(chance('401873109', 'NE', 'fg', 0)).toBe(chance('401873109', 'NE', 'fg', 0));
    expect(chance('401873109', 'NE', 'fg', 0)).not.toBe(chance('401873109', 'NE', 'fg', 1));
    const draws = Array.from({ length: 4000 }, (_, i) => chance('game', 'team', 'td', i));
    for (const u of draws) {
      expect(u).toBeGreaterThanOrEqual(0);
      expect(u).toBeLessThan(1);
    }
    const quarters = [0, 1, 2, 3].map((q) => draws.filter((u) => u >= q / 4 && u < (q + 1) / 4).length);
    for (const n of quarters) expect(n).toBeGreaterThan(900);
  });
});
