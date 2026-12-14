import { describe, expect, it } from 'vitest';
import { buildMatchup, clockMinutes, fractionLeft, phi, playerState, remaining, round1, shareOut } from '../src/calc/matchup.js';
import type { FantasyPlayer, Matchup } from '../src/calc/types.js';
import type { Game } from '../src/feed/types.js';
import type { YahooMatchup } from '../src/yahoo/matchup.js';
import { fixtureMatchup, idOf, MAIN_LEAGUE, week14Games } from './helpers/matchup.js';

/**
 * The expected numbers were worked out apart from this code, with a short Python script
 * over the same fixtures (see the pull request). The fixture matchup: team 3 has 85.90
 * points and a pregame projection of 112.40, team 8 has 79.40 and 101.25, and Yahoo
 * gives team 3 a 71% chance.
 */

const build = (yahoo: YahooMatchup = fixtureMatchup(), games: Game[] = week14Games(), projections?: Map<string, number>) =>
  buildMatchup({ yahoo, league: MAIN_LEAGUE, games, projections });

const player = (m: Matchup, name: string): FantasyPlayer => {
  const found = [...m.me.roster, ...m.opp.roster].find((p) => p.name === name);
  if (!found) throw new Error(`no ${name}`);
  return found;
};

/** Projections for every starter still to play, and a few more: as a projection source would give them. */
function projections(yahoo: YahooMatchup, leaveOut: string[] = []): Map<string, number> {
  const byName: Record<string, number> = {
    'Avery Stone': 20,
    'Jordan Lane': 13,
    'Casey Ford': 11,
    'Riley Brooks': 12,
    'Morgan Hale': 15,
    'Jesse Park': 9,
    'Blake Turner': 16,
    'Lee Foster': 17,
    'Max Rivera': 8,
    Denver: 7,
  };
  return new Map(Object.entries(byName).filter(([name]) => !leaveOut.includes(name)).map(([name, points]) => [idOf(yahoo, name), points]));
}

describe("the matchup, from Yahoo's team projections", () => {
  it('splits each pregame projection among the starters, and counts only the games still to play', () => {
    const m = build();
    expect(m).toMatchObject({
      week: 14,
      status: 'live',
      isPlayoffs: false,
      leagueName: 'Made-up Main League',
      scoring: '½-PPR Superflex',
      me: { teamId: '470.l.10001.t.3', teamName: 'Couch Potatoes', points: 85.9, projectedFinal: 97.9 },
      opp: { teamId: '470.l.10001.t.8', teamName: 'Taco <Tuesday> & Co', points: 79.4, projectedFinal: 88.7 },
      winChance: 71,
      need: 2.8,
      myRemaining: 12,
      playerProjections: false,
      countingOn: [],
      rootAgainst: [],
      winHistory: [],
    });
  });

  it('shows no per-player projection, since Yahoo gives none', () => {
    const m = build();
    for (const p of [...m.me.roster, ...m.opp.roster]) {
      expect(p.projected).toBeNull();
      expect(p.remaining).toBeNull();
    }
  });

  it("gives each player their game's state, and the game", () => {
    const m = build();
    const states = Object.fromEntries([...m.me.roster, ...m.opp.roster].map((p) => [p.name, p.state]));
    expect(states).toMatchObject({
      'Avery Stone': 'redzone', // PHI driving at the DAL 6
      'Blake Turner': 'live', // DAL, on defense in that game
      'Jordan Lane': 'live',
      'Casey Ford': 'pre', // WSH, Sunday night
      'Riley Brooks': 'live', // SF, at halftime
      'Morgan Hale': 'final',
      'Cameron Wells': 'bye', // NYJ
      Denver: 'live',
    });
    expect(player(m, 'Avery Stone').gameId).toBe('990008');
    expect(player(m, 'Casey Ford').gameId).toBe('990012');
    expect(player(m, 'Cameron Wells')).not.toHaveProperty('gameId');
  });

  it('sends points with one decimal', () => {
    const m = build();
    expect(player(m, 'Avery Stone').points).toBe(18.5); // 18.48 at Yahoo
    expect(player(m, 'Sam Reyes').points).toBe(11.3); // 11.32
  });

  it('leaves a starter Yahoo lists as out from the split', () => {
    const yahoo = fixtureMatchup();
    yahoo.me.roster = yahoo.me.roster.map((p) => (p.name === 'Casey Ford' ? { ...p, status: 'O' } : p));
    expect(build(yahoo).me.projectedFinal).toBe(87.5);
    expect(shareOut(yahoo.me).get(idOf(yahoo, 'Casey Ford'))).toBe(0);
  });

  it("splits a team's projection so the shares add up to it", () => {
    const shares = shareOut(fixtureMatchup().me);
    expect(shares.size).toBe(10);
    expect([...shares.values()].reduce((a, b) => a + b, 0)).toBeCloseTo(112.4, 9);
  });

  it("takes Yahoo's live projected final when Yahoo sends one, never below the score", () => {
    const yahoo = fixtureMatchup();
    yahoo.me.liveProjected = 104.6;
    yahoo.opp.liveProjected = 75;
    const m = build(yahoo);
    expect(m.me.projectedFinal).toBe(104.6);
    expect(m.myRemaining).toBe(18.7);
    expect(m.opp.projectedFinal).toBe(79.4);
    expect(m.need).toBe(0);
  });

  it("uses HANDOFF 4.6's formula when Yahoo gives no win probability", () => {
    const yahoo = fixtureMatchup();
    yahoo.me.winProbability = undefined;
    yahoo.opp.winProbability = undefined;
    expect(build(yahoo).winChance).toBe(83);
  });

  it("takes the opponent's win probability the other way round when Yahoo gives only theirs", () => {
    const yahoo = fixtureMatchup();
    yahoo.me.winProbability = undefined;
    expect(build(yahoo).winChance).toBe(71);
  });
});

describe('the matchup, from player projections', () => {
  it('works each starter out as in HANDOFF 4.6 once a source covers every starter still to play', () => {
    const yahoo = fixtureMatchup();
    const m = build(yahoo, week14Games(), projections(yahoo));
    expect(m).toMatchObject({
      me: { points: 85.9, projectedFinal: 99.2 },
      opp: { points: 79.4, projectedFinal: 91.6 },
      need: 5.7,
      myRemaining: 13.3,
      playerProjections: true,
      winChance: 71,
      countingOn: ['Casey Ford', 'Riley Brooks', 'Avery Stone'].map((n) => idOf(yahoo, n)),
      rootAgainst: ['Lee Foster', 'Max Rivera', 'Denver'].map((n) => idOf(yahoo, n)),
    });
  });

  it('shows each projection and what is left of it', () => {
    const yahoo = fixtureMatchup();
    const m = build(yahoo, week14Games(), projections(yahoo));
    expect(player(m, 'Avery Stone')).toMatchObject({ projected: 20, remaining: 0.8 }); // 1.52 left, 53% of the game
    expect(player(m, 'Casey Ford')).toMatchObject({ projected: 11, remaining: 11 }); // not started
    expect(player(m, 'Morgan Hale')).toMatchObject({ projected: 15, remaining: 0 }); // finished
    expect(player(m, 'Jesse Park')).toMatchObject({ projected: 9, remaining: 0.9 }); // on the bench: shown, not counted
    expect(player(m, 'Quinn Archer')).toMatchObject({ projected: null, remaining: null }); // the source has none
  });

  it('falls back on the team projections while the source misses a starter still to play', () => {
    const yahoo = fixtureMatchup();
    const m = build(yahoo, week14Games(), projections(yahoo, ['Casey Ford']));
    expect(m.playerProjections).toBe(false);
    expect(m.me.projectedFinal).toBe(97.9);
    expect(m.countingOn).toEqual([]);
    expect(player(m, 'Avery Stone').projected).toBeNull();
  });

  it("uses HANDOFF 4.6's formula, with player projections, when Yahoo gives no win probability", () => {
    const yahoo = fixtureMatchup();
    yahoo.me.winProbability = undefined;
    yahoo.opp.winProbability = undefined;
    expect(build(yahoo, week14Games(), projections(yahoo)).winChance).toBe(78);
  });
});

describe('the matchup at the edges of the week', () => {
  const allOver = () => week14Games().map((g): Game => ({ ...g, status: 'final', quarter: 4, redZone: false }));

  it('settles the win chance by the score once nobody has a game left', () => {
    const m = build(fixtureMatchup(), allOver());
    expect(m).toMatchObject({ winChance: 100, need: 0, myRemaining: 0, me: { projectedFinal: 85.9 }, opp: { projectedFinal: 79.4 } });
  });

  it('settles it by the score when Yahoo calls the matchup final, a tie at 50', () => {
    const yahoo = fixtureMatchup();
    yahoo.status = 'final';
    yahoo.me.points = 79.4;
    expect(build(yahoo).winChance).toBe(50);
    yahoo.me.points = 70;
    expect(build(yahoo).winChance).toBe(0);
  });

  it("counts a live matchup's players as playing while the feed has no games", () => {
    const m = build(fixtureMatchup(), []);
    expect(new Set([...m.me.roster, ...m.opp.roster].map((p) => p.state))).toEqual(new Set(['live']));
    expect(m.me.roster.some((p) => p.gameId)).toBe(false);
    expect(m).toMatchObject({ me: { projectedFinal: 102 }, opp: { projectedFinal: 92.6 }, winChance: 71 });
  });

  it("counts the games as over once the feed has moved on to the next week's", () => {
    const nextWeek = week14Games().map((g): Game => ({ ...g, week: 15, status: 'pre', redZone: false }));
    const m = build(fixtureMatchup(), nextWeek);
    expect(new Set(m.me.roster.map((p) => p.state))).toEqual(new Set(['final']));
    expect(m.winChance).toBe(100);
  });

  it('projects the whole pregame projection before kickoff', () => {
    const yahoo = fixtureMatchup();
    yahoo.status = 'pre';
    for (const side of [yahoo.me, yahoo.opp]) {
      side.points = 0;
      side.roster = side.roster.map((p) => ({ ...p, points: 0 }));
    }
    const m = build(yahoo, []);
    expect(new Set(m.me.roster.map((p) => p.state))).toEqual(new Set(['pre']));
    expect(m).toMatchObject({ me: { projectedFinal: 112.4 }, opp: { projectedFinal: 101.3 }, need: 101.3, myRemaining: 112.4 });
  });
});

describe('the parts of the calculation', () => {
  const live = (quarter: number, clock?: string): Game => ({ ...week14Games()[7]!, quarter, ...(clock ? { clock } : { clock: undefined }) });

  it("reads the share of a game still to play from its quarter and clock", () => {
    const games = week14Games();
    expect(fractionLeft(games[11])).toBe(1); // before kickoff
    expect(fractionLeft(games[9])).toBe(0.5); // halftime
    expect(fractionLeft(games[0])).toBe(0); // over
    expect(fractionLeft(live(1, '15:00'))).toBe(1);
    expect(fractionLeft(live(2, '1:48'))).toBeCloseTo(0.53, 9);
    expect(fractionLeft(live(4, '0:30'))).toBeCloseTo(0.5 / 60, 9);
    expect(fractionLeft(live(5, '5:00'))).toBeCloseTo(5 / 60, 9); // overtime
    expect(fractionLeft(live(3))).toBeCloseTo(22.5 / 60, 9); // no clock: halfway through the quarter
    expect(fractionLeft(undefined)).toBe(0.5); // the feed hasn't got it
  });

  it('reads game clocks', () => {
    expect(clockMinutes('8:41')).toBeCloseTo(8 + 41 / 60, 9);
    expect(clockMinutes('38.0')).toBeCloseTo(38 / 60, 9);
    expect(clockMinutes('')).toBeUndefined();
    expect(clockMinutes('Halftime')).toBeUndefined();
    expect(clockMinutes(undefined)).toBeUndefined();
  });

  it("works out a player's remaining points", () => {
    const halfway = { ...week14Games()[9]! };
    expect(remaining(12, 0, 'pre', week14Games()[11])).toBe(12);
    expect(remaining(12, 20, 'final', week14Games()[0])).toBe(0);
    expect(remaining(12, 0, 'bye', undefined)).toBe(0);
    expect(remaining(12, 4, 'live', halfway)).toBe(4);
    expect(remaining(12, 15, 'live', halfway)).toBe(0); // already past the projection
  });

  it('keeps a defense out of the red zone, which is the other team threatening', () => {
    const game: Game = { ...week14Games()[10]!, offense: 'home', redZone: true, yardLine: 'KC 8' };
    expect(playerState({ nflTeam: 'DEN', pos: 'WR' }, game)).toBe('redzone');
    expect(playerState({ nflTeam: 'DEN', pos: 'DEF' }, game)).toBe('live');
    expect(playerState({ nflTeam: 'KC', pos: 'WR' }, game)).toBe('live');
  });

  it('computes the normal distribution and rounds to one decimal', () => {
    expect(phi(0)).toBeCloseTo(0.5, 7);
    expect(phi(1.96)).toBeCloseTo(0.975, 3);
    expect(phi(-1.96)).toBeCloseTo(0.025, 3);
    expect(round1(85.85)).toBe(85.9);
    expect(round1(18.44)).toBe(18.4);
    expect(Object.is(round1(-0.04), 0)).toBe(true);
  });
});
