import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { buildMatchup } from '../src/calc/matchup.js';
import { CrosswalkSource, PlayerCrosswalk, nameKey, seedFromSleeper, siteId } from '../src/match/crosswalk.js';
import type { YahooMatchup } from '../src/yahoo/matchup.js';

const body = JSON.parse(readFileSync(new URL('./fixtures/sleeper/players.json', import.meta.url), 'utf8')) as unknown;
const players = seedFromSleeper(body);

describe('PlayerCrosswalk (HANDOFF 4.11)', () => {
  const crosswalk = () => PlayerCrosswalk.fromSeed(players);

  it('reads Sleeper\'s player list, skipping entries that don\'t parse', () => {
    expect(players.length).toBe(22);
    expect(players.find((p) => p.sleeperId === '9221')).toEqual({
      sleeperId: '9221',
      name: 'Jahmyr Gibbs',
      pos: 'RB',
      nflTeam: 'DET',
      ids: { espn: '4429795', yahoo: '37164' },
    });
  });

  it('drops players Sleeper marks inactive', () => {
    const seed = seedFromSleeper({ '1': { player_id: '1', full_name: 'Old Timer', position: 'QB', team: null, active: false } });
    expect(seed).toEqual([]);
  });

  it("maps each site's ID to the same player", () => {
    const x = crosswalk();
    expect(x.canonical('sleeper', '9221')).toBe('9221');
    expect(x.canonical('espn', '4429795')).toBe('9221');
    expect(x.canonical('yahoo', '37164')).toBe('9221');
  });

  it('matches a player the seed has no ESPN ID for by name, team and position, then remembers it', () => {
    const x = crosswalk();
    expect(x.canonical('espn', '4567048', { name: 'Kenneth Walker', pos: 'RB', nflTeam: 'SEA' })).toBe('8151');
    expect(x.canonical('espn', '4567048')).toBe('8151');
    expect(x.unmatched()).toEqual([]);
  });

  it('tells two players with one name apart by position', () => {
    const x = crosswalk();
    expect(x.canonical('espn', 'x1', { name: 'Josh Allen', pos: 'QB', nflTeam: 'BUF' })).toBe('4984');
    expect(x.canonical('espn', 'x2', { name: 'Josh Allen', pos: 'LB', nflTeam: 'JAX' })).toBe('9999');
  });

  it('matches defenses by team, across spellings', () => {
    const x = crosswalk();
    expect(x.canonical('espn', '-16008', { name: 'Lions D/ST', pos: 'D/ST', nflTeam: 'DET' })).toBe('DET');
    expect(x.canonical('yahoo', '100025', { name: 'San Francisco', pos: 'DEF', nflTeam: 'SF' })).toBe('SF');
  });

  it('still matches a player traded since the site updated, if only one fits', () => {
    const x = crosswalk();
    expect(x.canonical('yahoo', 'y1', { name: 'Derrick Henry', pos: 'RB', nflTeam: 'TEN' })).toBe('3198');
  });

  it('records players nothing fits, and reports coverage', () => {
    const x = crosswalk();
    const nobody = { provider: 'espn' as const, providerPlayerId: '1', name: 'Nobody Real', pos: 'WR', nflTeam: 'KC' };
    const gibbs = { provider: 'espn' as const, providerPlayerId: '4429795', name: 'Jahmyr Gibbs', pos: 'RB', nflTeam: 'DET' };
    expect(x.coverage([gibbs, nobody])).toBe(0.5);
    expect(x.unmatched()).toEqual([nobody]);
  });

  it("reads the bridge's own player ids", () => {
    expect(siteId('470.p.37164')).toEqual({ provider: 'yahoo', providerPlayerId: '37164' });
    expect(siteId('sleeper.p.9221')).toEqual({ provider: 'sleeper', providerPlayerId: '9221' });
    expect(siteId('sleeper.p.DET')).toEqual({ provider: 'sleeper', providerPlayerId: 'DET' });
    expect(siteId('mystery')).toBeUndefined();
    const x = crosswalk();
    expect(x.forPlayer({ id: '470.p.37164', name: 'Jahmyr Gibbs', pos: 'RB', nflTeam: 'DET' })).toBe('9221');
    expect(x.forPlayer({ id: 'sleeper.p.9221', name: 'Jahmyr Gibbs', pos: 'RB', nflTeam: 'DET' })).toBe('9221');
    expect(x.forPlayer({ id: '470.p.1', name: 'Kenneth Walker III', pos: 'RB', nflTeam: 'SEA' })).toBe('8151');
  });

  it('normalizes names', () => {
    expect(nameKey('Kenneth Walker III')).toBe('kenneth walker');
    expect(nameKey('A.J. Brown')).toBe('aj brown');
    expect(nameKey("Ja'Marr Chase")).toBe('jamarr chase');
    expect(nameKey('Amon-Ra St. Brown')).toBe('amon ra st brown');
  });
});

describe('CrosswalkSource', () => {
  it('reads the list in the background on first use, then answers from it', async () => {
    let loads = 0;
    const source = new CrosswalkSource({
      load: async () => {
        loads += 1;
        return body;
      },
    });
    const gibbs = { id: '470.p.37164', name: 'Jahmyr Gibbs', pos: 'RB', nflTeam: 'DET' };
    expect(source.playerId(gibbs)).toBeUndefined();
    await source.refresh();
    expect(source.playerId(gibbs)).toBe('9221');
    expect(loads).toBe(1);
  });

  it('waits before trying again after a failure, and reads again after a day', async () => {
    let t = 0;
    let fail = true;
    let loads = 0;
    const warnings: object[] = [];
    const source = new CrosswalkSource({
      now: () => t,
      load: async () => {
        loads += 1;
        if (fail) throw new Error('HTTP 503');
        return body;
      },
      log: { info: () => {}, warn: (obj) => warnings.push(obj) },
    });
    const gibbs = { id: '470.p.37164', name: 'Jahmyr Gibbs', pos: 'RB', nflTeam: 'DET' };
    source.playerId(gibbs);
    await source.refresh();
    expect(warnings).toHaveLength(1);
    const before = loads;
    t = 60_000;
    source.playerId(gibbs);
    expect(loads).toBe(before);

    fail = false;
    t = 16 * 60_000;
    source.playerId(gibbs);
    await source.refresh();
    expect(source.playerId(gibbs)).toBe('9221');

    const loaded = loads;
    t += 25 * 60 * 60_000;
    source.playerId(gibbs);
    await source.refresh();
    expect(loads).toBeGreaterThan(loaded);
  });
});

describe('buildMatchup with a crosswalk', () => {
  it("sends each player's shared id as pid, and leaves it out when none fits", () => {
    const x = PlayerCrosswalk.fromSeed(players);
    const player = (id: string, name: string, pos: string, nflTeam: string) => ({ id, name, pos, slot: pos, nflTeam, points: 0 });
    const yahoo: YahooMatchup = {
      week: 15,
      status: 'pre',
      isPlayoffs: false,
      me: { teamId: 't1', teamName: 'Me', points: 0, roster: [player('470.p.37164', 'Jahmyr Gibbs', 'RB', 'DET')] },
      opp: { teamId: 't2', teamName: 'Them', points: 0, roster: [player('470.p.2', 'Nobody Real', 'WR', 'KC')] },
    } as YahooMatchup;
    const m = buildMatchup({ yahoo, league: { name: 'L', scoring: 'PPR' }, games: [], playerId: (p) => x.forPlayer(p) });
    expect(m.me.roster[0]!.pid).toBe('9221');
    expect(m.opp.roster[0]).not.toHaveProperty('pid');
  });
});
