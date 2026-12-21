import { describe, expect, it } from 'vitest';
import type { GuideChannel, GuideProgram } from '../src/epg/types.js';
import type { Game } from '../src/feed/types.js';
import { candidatesFor, matchChannels, type SourceGuide } from '../src/match/channels.js';
import { eventTiming, EVENT_SHAPE } from '../src/match/events.js';
import { NFL_TEAMS } from '../src/match/teams.js';

const NICK = Object.fromEntries(NFL_TEAMS.map((t) => [t.abbr, t.nickname]));
function game(id: string, away: string, home: string, kickoff: string): Game {
  return { id, week: 16, kickoff, away: { abbr: away, name: NICK[away] ?? away }, home: { abbr: home, name: NICK[home] ?? home }, status: 'pre', redZone: false, homeScore: 0, awayScore: 0 };
}
/** 1:00 PM ET, 4:25 PM ET and 8:20 PM ET on Sunday 20 December 2026. */
const LAR_DAL = game('g1', 'LAR', 'DAL', '2026-12-20T18:00:00Z');
const BUF_NYJ = game('g2', 'BUF', 'NYJ', '2026-12-20T21:25:00Z');
const GB_CHI = game('g3', 'GB', 'CHI', '2026-12-21T01:20:00Z');
const KICKOFF = Date.parse(LAR_DAL.kickoff);

const ch = (id: string, name: string, more: Partial<GuideChannel> = {}): GuideChannel => ({ id, name, ...more });
const guide = (channels: GuideChannel[], programs: GuideProgram[] = []): SourceGuide => ({ sourceId: 'xtream', priority: 1, channels, programs });

describe('eventTiming', () => {
  it('reads times with am/pm, minutes or a zone, and checks them against the kickoff', () => {
    expect(eventTiming('NFL 03: Rams @ Cowboys 1:00 PM ET', KICKOFF)).toEqual({ hasDate: false, hasTime: true, agrees: true });
    expect(eventTiming('NFL 03: Rams @ Cowboys 1PM', KICKOFF)).toEqual({ hasDate: false, hasTime: true, agrees: true });
    expect(eventTiming('Rams @ Cowboys 10:00 AM PT', KICKOFF)).toMatchObject({ agrees: true });
    expect(eventTiming('Rams @ Cowboys 12:00 PM CT', KICKOFF)).toMatchObject({ agrees: true });
    expect(eventTiming('Rams @ Cowboys 18:00 UTC', KICKOFF)).toMatchObject({ agrees: true });
    expect(eventTiming('Rams @ Cowboys 4:25 PM ET', KICKOFF)).toMatchObject({ hasTime: true, agrees: false });
  });

  it("doesn't take a channel number for a time", () => {
    expect(eventTiming('NFL 03: Rams @ Cowboys', KICKOFF)).toEqual({ hasDate: false, hasTime: false, agrees: true });
  });

  it("reads dates, in Eastern time or UTC, and turns down another day's", () => {
    expect(eventTiming('BUF vs NYJ (12/20)', KICKOFF)).toEqual({ hasDate: true, hasTime: false, agrees: true });
    expect(eventTiming('Bills vs Jets Dec 20th', KICKOFF)).toMatchObject({ hasDate: true, agrees: true });
    expect(eventTiming('Bills vs Jets 20 December', KICKOFF)).toMatchObject({ hasDate: true, agrees: true });
    expect(eventTiming('Bills vs Jets 12/13', KICKOFF)).toMatchObject({ hasDate: true, agrees: false });
    expect(eventTiming('Bills vs Jets 12/13 1:00 PM', KICKOFF)).toMatchObject({ hasDate: true, hasTime: true, agrees: false });
    // 8:20 PM ET on the 20th is the 21st in UTC: either day agrees.
    expect(eventTiming('Packers @ Bears 12/20 8:20 PM', Date.parse(GB_CHI.kickoff))).toMatchObject({ agrees: true });
    expect(eventTiming('Packers @ Bears 12/21', Date.parse(GB_CHI.kickoff))).toMatchObject({ agrees: true });
  });

  it('knows the shape of a game name', () => {
    expect(EVENT_SHAPE.test('Rams @ Cowboys')).toBe(true);
    expect(EVENT_SHAPE.test('BUF vs. NYJ')).toBe(true);
    expect(EVENT_SHAPE.test('Packers at Bears')).toBe(true);
    expect(EVENT_SHAPE.test('ESPN HD')).toBe(false);
  });
});

describe('event channels in the matcher', () => {
  it('matches a game on a channel named for it that has no listings', () => {
    const g = guide([ch('301', 'NFL 03: Rams @ Cowboys 1:00 PM ET', { group: 'USA | NFL Game Pass' }), ch('302', 'NFL 04: Bills @ Jets 4:25 PM ET', { group: 'USA | NFL Game Pass' })]);
    expect(matchChannels([LAR_DAL, BUF_NYJ], [g])).toEqual([
      { gameId: 'g1', sourceId: 'xtream', channelId: '301', channelName: 'NFL 03: Rams @ Cowboys 1:00 PM ET', confidence: 0.83, isManual: false },
      { gameId: 'g2', sourceId: 'xtream', channelId: '302', channelName: 'NFL 04: Bills @ Jets 4:25 PM ET', confidence: 0.83, isManual: false },
    ]);
    expect(candidatesFor(LAR_DAL, [g])[0]!.reasons).toEqual(['an event channel named for the game', 'its time agrees with the kickoff', 'a sports group']);
  });

  it("leaves out a name from another day or another kickoff, and the shows that aren't the game", () => {
    const g = guide([
      ch('1', 'Rams @ Cowboys 12/13'),
      ch('2', 'Rams @ Cowboys 8:20 PM ET'),
      ch('3', 'Rams @ Cowboys Pregame'),
      ch('4', 'Rams @ Cowboys Replay'),
      ch('5', 'Rams Cowboys'),
    ]);
    expect(matchChannels([LAR_DAL], [g])).toEqual([]);
  });

  it('wants NFL or football said when a team is named only by its place or abbreviation', () => {
    expect(matchChannels([LAR_DAL], [guide([ch('1', 'LAR @ DAL')])])).toEqual([]);
    expect(matchChannels([LAR_DAL], [guide([ch('1', 'NFL: LAR @ DAL')])])).toMatchObject([{ channelId: '1' }]);
    expect(matchChannels([LAR_DAL], [guide([ch('1', 'LAR @ DAL', { group: 'NFL Sunday' })])])).toMatchObject([{ channelId: '1' }]);
  });

  it("keeps a channel's listing when it scores better than its name", () => {
    const listed = ch('1', 'Rams @ Cowboys', { guideId: 'ev1' });
    const program: GuideProgram = { channel: 'ev1', start: '2026-12-20T18:00:00.000Z', stop: '2026-12-20T21:15:00.000Z', title: 'NFL Football', subTitle: 'Los Angeles Rams at Dallas Cowboys', categories: ['Football'] };
    const [best] = candidatesFor(LAR_DAL, [guide([listed], [program])]);
    expect(best!.program).toBe(program);
    expect(best!.score).toBe(4);
  });
});
