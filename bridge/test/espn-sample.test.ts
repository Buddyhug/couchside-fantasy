import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import type { EspnLeague } from '../src/espn/api.js';
import { matchupOf } from '../src/espn/parse.js';
import { checkSample, droppedKeys, espnSample, LEAGUE_SHAPE, trim } from '../src/espn/sample.js';

const fixture = (name: string): EspnLeague => JSON.parse(readFileSync(new URL(`./fixtures/espn/${name}.json`, import.meta.url), 'utf8')) as EspnLeague;

function leagueInWeek13(): EspnLeague {
  const league = fixture('league-2018');
  return { ...league, scoringPeriodId: 13, status: { ...league.status, currentMatchupPeriod: 13, latestScoringPeriod: 13 } };
}

/** A current-style raw answer: one `name` per team, and the private extras ESPN sends that the bridge never reads. */
function rawWithPrivateExtras() {
  const league = leagueInWeek13() as unknown as Record<string, unknown>;
  const teams = (league.teams as Record<string, unknown>[]).map((t, i) => {
    const { location: _l, nickname: _n, ...rest } = t;
    return { ...rest, name: `Real Team Name ${i}`, logo: `https://mystique.example/logo-${i}.png`, transactionCounter: { trades: 1 } };
  });
  const members = (league.members as Record<string, unknown>[]).map((m, i) => ({
    ...m,
    displayName: `realperson${i}`,
    firstName: 'Realfirst',
    lastName: 'Reallast',
    notificationSettings: [{ email: `real${i}@example.com` }],
    isLeagueManager: i === 0,
  }));
  return [{ ...league, teams, members, settings: { ...(league.settings as object), name: 'The Real League Name' }, draftDetail: { drafted: true } }];
}

describe('an ESPN sample for test fixtures (npm run espn-sample)', () => {
  it('keeps no league, team or manager name, manager ID or field the bridge does not read', () => {
    const raw = rawWithPrivateExtras();
    const originalIds = leagueInWeek13().members!.map((m) => m.id);
    const sample = espnSample(raw, fixture('boxscore-2018-week13'));
    const text = JSON.stringify(sample.league) + JSON.stringify(sample.boxscore);
    for (const leaked of ['Real Team Name', 'realperson', 'Realfirst', 'Reallast', 'The Real League Name', '@example.com', 'logo', 'draftDetail', ...originalIds]) {
      expect(text).not.toContain(leaked);
    }
    expect(sample.league.settings?.name).toBe('Sample League');
    expect(sample.league.teams?.find((t) => t.id === 2)?.name).toBe("Team 2 <Tacos> & Friends' Co");
    expect(sample.dropped.league).toEqual(
      expect.arrayContaining(['draftDetail', 'members[].isLeagueManager', 'members[].notificationSettings', 'teams[].logo', 'teams[].transactionCounter']),
    );
  });

  it("gives each manager one made-up ID, so teams' owners still point at their members", () => {
    const original = leagueInWeek13();
    const sample = espnSample(original, fixture('boxscore-2018-week13'));
    const before = new Set(original.members!.map((m) => m.id));
    const after = new Set(sample.league.members!.map((m) => m.id));
    expect(after.size).toBe(before.size);
    // Three of the fixture's teams have owners missing from its members, and still do.
    const owned = (ids: Set<string>, league: EspnLeague) => league.teams!.map((t) => ids.has(t.primaryOwner!));
    expect(owned(after, sample.league)).toEqual(owned(before, original));
    expect(owned(after, sample.league).filter(Boolean)).toHaveLength(7);
    sample.league.teams!.forEach((t, i) => {
      const was = original.teams![i]!;
      expect(t.owners!.map((o) => o === t.primaryOwner)).toEqual(was.owners!.map((o) => o === was.primaryOwner));
    });
  });

  it('reads the same matchup, rosters and points as the unchanged answers', () => {
    const league = leagueInWeek13();
    const box = fixture('boxscore-2018-week13');
    const sample = espnSample(league, box);
    const before = matchupOf(box, league.teams!, 1, 13, 13, 12)!;
    const after = matchupOf(sample.boxscore, sample.league.teams!, 1, 13, 13, 12)!;
    expect(after.me.roster).toEqual(before.me.roster);
    expect(after.opp.roster).toEqual(before.opp.roster);
    expect([after.me.points, after.opp.points, after.isPlayoffs, after.status]).toEqual([before.me.points, before.opp.points, before.isPlayoffs, before.status]);
    expect(after.me.teamName).toBe('Team 1 Squad');
  });

  it("checks a sample the way the bridge reads it: the 2018 league's starters add up", () => {
    const check = checkSample(espnSample(leagueInWeek13(), fixture('boxscore-2018-week13')));
    expect(check).toMatchObject({ week: 13, matchupPeriodId: 13, teams: 10, mismatches: [], unreadablePlayers: 0 });
    expect(check.matchups).toBeGreaterThan(0);
    expect(check.rostered).toBeGreaterThan(0);
  });

  it("names a side whose starters don't add up to ESPN's total", () => {
    const box = fixture('boxscore-2018-week13');
    const entry = box.schedule!.find((m) => m.matchupPeriodId === 13)!;
    entry.home = { ...entry.home!, totalPoints: (entry.home!.totalPoints ?? 0) + 10 };
    const check = checkSample(espnSample(leagueInWeek13(), box));
    expect(check.mismatches).toHaveLength(1);
    expect(check.mismatches[0]!.teamId).toBe(entry.home.teamId);
  });

  it('drops values of the wrong kind and lists maps by their keys as *', () => {
    expect(trim({ id: 1, seasonId: { nested: true }, teams: 'not a list' }, LEAGUE_SHAPE)).toEqual({ id: 1 });
    expect(droppedKeys({ settings: { scoringSettings: { scoringItems: [{ statId: 1, pointsOverrides: { 16: 2 }, isReverseItem: false }] } } }, LEAGUE_SHAPE)).toEqual([
      'settings.scoringSettings.scoringItems[].isReverseItem',
    ]);
  });
});
