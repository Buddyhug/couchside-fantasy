import { readFileSync } from 'node:fs';
import { beforeAll, describe, expect, it } from 'vitest';
import { linesOf } from '../src/epg/download.js';
import { readM3u } from '../src/epg/m3u.js';
import type { GuideChannel, GuideProgram } from '../src/epg/types.js';
import { readXmltv } from '../src/epg/xmltv.js';
import type { Game } from '../src/feed/types.js';
import { candidatesFor, matchChannels, qualityOf, streamRank, type SourceGuide } from '../src/match/channels.js';
import { NFL_TEAMS } from '../src/match/teams.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
async function* once(text: string) {
  yield text;
}

const TEAM_NAMES = Object.fromEntries(NFL_TEAMS.map((t) => [t.abbr, t.nickname]));
function game(id: string, away: string, home: string, kickoff: string): Game {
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
  };
}

/** Sunday 20 December's games in the made-up guide, and one it doesn't list. */
const BUF_NYJ = game('g1', 'BUF', 'NYJ', '2026-12-20T18:00:00Z');
const CIN_PIT = game('g2', 'CIN', 'PIT', '2026-12-20T18:00:00Z');
const KC_DEN = game('g3', 'KC', 'DEN', '2026-12-20T21:25:00Z');
const GB_CHI = game('g4', 'GB', 'CHI', '2026-12-21T01:20:00Z');
const PHI_WSH = game('g5', 'PHI', 'WSH', '2026-12-22T01:15:00Z');
const LAR_SEA = game('g6', 'LAR', 'SEA', '2026-12-20T21:05:00Z');

let dvr: SourceGuide;
beforeAll(async () => {
  const { channels } = await readM3u(linesOf(once(fixture('playlist.m3u'))));
  const { programs } = await readXmltv(once(fixture('sunday.xml')), () => true);
  dvr = { sourceId: 'm3u', priority: 2, channels, programs };
});

const channel = (id: string, name: string, more: Partial<GuideChannel> = {}): GuideChannel => ({ id, name, guideId: 'g.example', ...more });
const program = (title: string, more: Partial<GuideProgram> = {}): GuideProgram => ({
  channel: 'g.example',
  start: '2026-12-20T18:00:00.000Z',
  stop: '2026-12-20T21:15:00.000Z',
  title,
  ...more,
});
const guide = (channels: GuideChannel[], programs: GuideProgram[], sourceId = 'iptv', priority = 1): SourceGuide => ({ sourceId, priority, channels, programs });

describe('matchChannels', () => {
  it("finds each game's channel in a real-shaped guide, and none for a game it doesn't list", () => {
    expect(matchChannels([BUF_NYJ, CIN_PIT, KC_DEN, GB_CHI, PHI_WSH, LAR_SEA], [dvr])).toEqual([
      { gameId: 'g1', sourceId: 'm3u', channelId: '4.1', channelNumber: 4.1, channelName: 'KBBB Sports 4', confidence: 0.67, isManual: false },
      { gameId: 'g2', sourceId: 'm3u', channelId: '2.1', channelNumber: 2.1, channelName: 'WAAA Hometown 2', confidence: 0.67, isManual: false },
      { gameId: 'g3', sourceId: 'm3u', channelId: '2.1', channelNumber: 2.1, channelName: 'WAAA Hometown 2', confidence: 0.5, isManual: false },
      {
        gameId: 'g4',
        sourceId: 'm3u',
        channelId: '6070',
        channelNumber: 6070,
        channelName: 'Big Game Network HD',
        confidence: 0.67,
        isManual: false,
        quality: 'hd',
      },
      { gameId: 'g5', sourceId: 'm3u', channelId: '2.1', channelNumber: 2.1, channelName: 'WAAA Hometown 2', confidence: 0.5, isManual: false },
    ]);
  });

  it('leaves out shows that name no teams, and scores the pregame show below the game', () => {
    const found = candidatesFor(BUF_NYJ, [dvr]);
    // RedZone and the whip-around name no teams; the postgame show names one.
    expect(found.map((c) => `${c.channel.name}: ${c.program.subTitle ?? c.program.title} (${c.score})`)).toEqual([
      'KBBB Sports 4: Buffalo Bills at New York Jets (4)',
    ]);
    expect(found[0]!.reasons).toEqual(['both teams in the title', 'a football category']);

    const pregameOnly = { ...dvr, programs: dvr.programs.filter((p) => p.title === 'The Pregame Hour') };
    expect(candidatesFor(BUF_NYJ, [pregameOnly]).map((c) => [c.score, c.accepted, c.reasons])).toEqual([
      [-3, false, ['both teams, one only in the description', 'not the game itself ("Pregame")']],
    ]);
  });

  it('scores replays, classics and highlights out, however good the channel', () => {
    const uhd = [channel('1', 'Sports 1 UHD', { group: 'USA | Sports' })];
    for (const title of ['NFL Classic: Bills at Jets', 'Bills at Jets (Replay)', 'NFL Highlights: Bills vs Jets', 'Bills-Jets Post-Game', 'NFL RedZone: Bills at Jets and more']) {
      const [found] = candidatesFor(BUF_NYJ, [guide(uhd, [program(title, { categories: ['Football'] })])]);
      expect(found, title).toMatchObject({ score: 1, accepted: false });
    }
    const [highlights] = candidatesFor(BUF_NYJ, [guide(uhd, [program('Bills at Jets', { categories: ['Football', 'Highlights'] })])]);
    expect(highlights).toMatchObject({ score: 1, accepted: false, reasons: ['both teams in the title', 'a football category', 'not the game itself ("Highlights")', 'a sports group', 'a UHD channel'] });
  });

  it("scores college games out: their teams share the NFL's nicknames", () => {
    const sports = [channel('1', 'Sports 1', { group: 'Sports' })];
    const denCar = game('g8', 'DEN', 'CAR', '2026-12-20T18:00:00Z');
    const bowl = program('College Football', { subTitle: 'Boise State Broncos at Pittsburgh Panthers', categories: ['Football'] });
    expect(candidatesFor(denCar, [guide(sports, [bowl])])[0]).toMatchObject({ score: 0, accepted: false });
    expect(candidatesFor(denCar, [guide(sports, [program('Broncos at Panthers', { categories: ['Football', 'College'] })])])[0]).toMatchObject({ accepted: false });
  });

  it('keeps the best listing on a channel: the game, not the shows around it', () => {
    const channels = [channel('1', 'Sports 1')];
    const listings = [
      program('Bills-Jets Pregame', { start: '2026-12-20T17:30:00.000Z', stop: '2026-12-20T18:00:00.000Z' }),
      program('NFL Football: Bills at Jets', { categories: ['Football'] }),
      program('Bills at Jets (Replay)', { start: '2026-12-20T21:15:00.000Z', stop: '2026-12-21T00:30:00.000Z' }),
    ];
    expect(candidatesFor(BUF_NYJ, [guide(channels, listings)]).map((c) => [c.program.title, c.score])).toEqual([['NFL Football: Bills at Jets', 4]]);
  });

  it('takes teams named only in the description when something else backs it up', () => {
    const listing = program('NFL Football', { desc: 'The Bills visit the Jets in a game with playoff stakes.' });
    const sports = guide([channel('1', 'Sports 1', { group: 'Sports' })], [listing]);
    const local = guide([channel('1', 'Hometown 1', { group: 'Local' })], [listing]);
    expect(candidatesFor(BUF_NYJ, [sports])[0]).toMatchObject({ score: 3, accepted: true, reasons: ['both teams, one only in the description', 'a sports group'] });
    expect(candidatesFor(BUF_NYJ, [local])[0]).toMatchObject({ score: 2, accepted: false });
    // One team in the title and the other only in the description counts the same.
    const half = program('NFL Football: Jets Host a Rival', { desc: 'The Bills visit the Jets.' });
    expect(candidatesFor(BUF_NYJ, [guide([channel('1', 'Hometown 1')], [half])])[0]).toMatchObject({ score: 2, reasons: ['both teams, one only in the description'] });
  });

  it('wants football named when a team is named only by its place or abbreviation', () => {
    const sports = [channel('1', 'Sports 1', { group: 'Sports' })];
    const basketball = program('Los Angeles at Seattle', { categories: ['Basketball'] });
    expect(candidatesFor(LAR_SEA, [guide(sports, [basketball])])).toEqual([]);
    const abbreviated = program('NFL: LAR @ SEA');
    expect(candidatesFor(LAR_SEA, [guide(sports, [abbreviated])])[0]).toMatchObject({ score: 4, accepted: true });
    const placesOnly = program('NFL Football: Los Angeles at Seattle');
    expect(candidatesFor(LAR_SEA, [guide(sports, [placesOnly])])[0]).toMatchObject({ score: 4, accepted: true });
    // Football can be said by a category or the description.
    expect(candidatesFor(LAR_SEA, [guide(sports, [program('Los Angeles at Seattle', { categories: ['Football'] })])])[0]).toMatchObject({ score: 5 });
    expect(candidatesFor(LAR_SEA, [guide(sports, [program('Los Angeles at Seattle', { desc: 'NFL action from Seattle.' })])])[0]).toMatchObject({ score: 4 });
    // One team by its nickname isn't enough when the other is only a place: Winnipeg's Jets play hockey in Seattle.
    const nyjSea = game('g9', 'NYJ', 'SEA', '2026-12-20T18:00:00Z');
    expect(candidatesFor(nyjSea, [guide(sports, [program('Jets at Seattle', { categories: ['Hockey'] })])])).toEqual([]);
    expect(candidatesFor(nyjSea, [guide(sports, [program('Jets at Seattle', { categories: ['Football'] })])])).toHaveLength(1);
    // Abbreviations count in capitals only, so "no" isn't New Orleans.
    expect(candidatesFor(game('g7', 'NO', 'ATL', '2026-12-20T18:00:00Z'), [guide(sports, [program('NFL Football: no Falcons news')])])).toEqual([]);
  });

  it('knows teams by nickname or alias, in any case', () => {
    const sports = [channel('1', 'Sports 1', { group: 'Sports' })];
    expect(candidatesFor(BUF_NYJ, [guide(sports, [program('NFL FOOTBALL: BILLS AT JETS')])])[0]).toMatchObject({ score: 4 });
    expect(candidatesFor(game('g10', 'SF', 'TB', '2026-12-20T18:00:00Z'), [guide(sports, [program('Niners at Bucs')])])[0]).toMatchObject({ score: 4 });
  });

  it("never takes an empty team name from ESPN for one that's always there", () => {
    const nameless: Game = { ...BUF_NYJ, home: { abbr: ' ', name: '' } };
    expect(matchChannels([nameless], [dvr])).toEqual([]);
  });

  it('puts a manual pick first, then sorts by source priority and quality', () => {
    const iptv = guide(
      [channel('11', 'Sports 1'), channel('12', 'Sports 1 4K'), channel('13', 'Sports 1 SD')],
      [program('NFL Football', { subTitle: 'Bills at Jets', categories: ['Football'] })],
      'iptv',
      1,
    );
    const order = (overrides = []) => matchChannels([BUF_NYJ], [dvr, iptv], overrides).map((m) => `${m.sourceId} ${m.channelName}${m.isManual ? ' (picked)' : ''}`);
    // Each source's best: higher priority first, then UHD, HD, unsaid (most providers' are HD) and SD.
    expect(order()).toEqual(['iptv Sports 1 4K', 'iptv Sports 1', 'iptv Sports 1 SD', 'm3u KBBB Sports 4']);

    const picked = matchChannels([BUF_NYJ], [dvr, iptv], [{ gameId: 'g1', sourceId: 'm3u', channelId: 'redzone.example' }]);
    expect(picked[0]).toEqual({ gameId: 'g1', sourceId: 'm3u', channelId: 'redzone.example', channelName: 'NFL RedZone', confidence: 1, isManual: true });
    expect(picked).toHaveLength(5);

    // A pick that also matched isn't listed twice; a pick of a channel that's gone is passed over.
    const again = matchChannels([BUF_NYJ], [dvr, iptv], [{ gameId: 'g1', sourceId: 'iptv', channelId: '11' }]);
    expect(again.map((m) => `${m.channelName}${m.isManual ? ' (picked)' : ''}`)).toEqual(['Sports 1 (picked)', 'Sports 1 4K', 'Sports 1 SD', 'KBBB Sports 4']);
    expect(matchChannels([BUF_NYJ], [dvr, iptv], [{ gameId: 'g1', sourceId: 'iptv', channelId: 'gone' }])).toHaveLength(4);

    // A pick is for its own game only.
    const two = matchChannels([CIN_PIT, BUF_NYJ], [dvr], [{ gameId: 'g1', sourceId: 'm3u', channelId: '6070' }]);
    expect(two.map((m) => `${m.gameId} ${m.channelName}${m.isManual ? ' (picked)' : ''}`)).toEqual(['g2 WAAA Hometown 2', 'g1 Big Game Network HD (picked)', 'g1 KBBB Sports 4']);
  });

  it('ranks streams by what their names promise: 4K, FHD, HD, unsaid, SD; 60 fps ahead, spare copies behind', () => {
    const names = ['Sports 1 SD', 'Sports 1 (Backup) FHD', 'Sports 1', 'Sports 1 HD', 'Sports 1 FHD', 'Sports 1 720p 60fps', 'Sports 1 HD', 'Sports 1 UHD', 'Sports 1 1080p'];
    const iptv = guide(
      names.map((name, i) => channel(String(i), name)),
      [program('NFL Football', { subTitle: 'Bills at Jets', categories: ['Football'] })],
    );
    expect(matchChannels([BUF_NYJ], [iptv]).map((m) => m.channelName)).toEqual([
      'Sports 1 UHD',
      'Sports 1 1080p',
      'Sports 1 FHD',
      'Sports 1 (Backup) FHD',
      'Sports 1 720p 60fps',
      'Sports 1 HD',
      'Sports 1 HD',
      'Sports 1',
      'Sports 1 SD',
    ]);
    expect(streamRank('Sports 1 UHD')).toBeLessThan(streamRank('Sports 1 FHD'));
  });

  it('puts the better score first within a source and quality', () => {
    const listing = program('NFL Football: Bills at Jets');
    const iptv = guide([channel('1', 'Arena 1', { number: '1' }), channel('2', 'Sports 2', { number: '2', group: 'Sports' })], [listing]);
    expect(matchChannels([BUF_NYJ], [iptv]).map((m) => [m.channelName, m.confidence])).toEqual([
      ['Sports 2', 0.67],
      ['Arena 1', 0.5],
    ]);
  });

  it('lists accepted candidates first, whatever their source', () => {
    const nearMiss = guide([channel('1', 'Hometown 1')], [program('NFL Football', { desc: 'The Bills visit the Jets.' })], 'iptv', 1);
    expect(candidatesFor(BUF_NYJ, [nearMiss, dvr]).map((c) => `${c.sourceId} ${c.accepted}`)).toEqual(['m3u true', 'iptv false']);
  });

  it('carries a listing to every channel with its guide id, up to 10 for a game', () => {
    const many = Array.from({ length: 12 }, (_, i) => channel(String(i + 1), `Local ${i + 1}`, { number: String(i + 1) }));
    const listing = program('NFL Football: Buffalo Bills at New York Jets');
    const matches = matchChannels([BUF_NYJ], [guide(many, [listing])]);
    expect(matches.map((m) => m.channelName)).toEqual(['Local 1', 'Local 2', 'Local 3', 'Local 4', 'Local 5', 'Local 6', 'Local 7', 'Local 8', 'Local 9', 'Local 10']);
  });

  it("passes over listings on guide channels no channel points to, and listings outside the game's time", () => {
    const channels = [channel('1', 'Sports 1')];
    const elsewhere = program('NFL Football: Bills at Jets', { channel: 'other.example' });
    const tooLate = program('NFL Football: Bills at Jets', { start: '2026-12-20T22:00:00.000Z', stop: '2026-12-21T01:00:00.000Z' });
    const early = program('NFL Football: Bills at Jets', { start: '2026-12-20T16:00:00.000Z', stop: '2026-12-20T17:30:00.000Z' });
    expect(candidatesFor(BUF_NYJ, [guide(channels, [elsewhere, tooLate, early])])).toEqual([]);
    const justInTime = program('NFL Football: Bills at Jets', { start: '2026-12-20T17:00:00.000Z', stop: '2026-12-20T17:31:00.000Z' });
    expect(candidatesFor(BUF_NYJ, [guide(channels, [justInTime])])).toHaveLength(1);
    const lateStart = program('NFL Football: Bills at Jets', { start: '2026-12-20T21:59:00.000Z', stop: '2026-12-21T01:00:00.000Z' });
    expect(candidatesFor(BUF_NYJ, [guide(channels, [lateStart])])).toHaveLength(1);
  });

  it("names a team ESPN abbreviates in a way the table doesn't know by ESPN's own name", () => {
    const renamed: Game = { ...PHI_WSH, home: { abbr: 'WAS', name: 'Commanders' } };
    expect(matchChannels([renamed], [dvr]).map((m) => m.channelName)).toEqual(['WAAA Hometown 2']);
  });
});

describe('qualityOf', () => {
  it('reads UHD, HD and SD from a channel name', () => {
    expect(['Sports 4K', 'Sports UHD', 'Sports FHD', 'Sports HD', 'Sports 1080p', 'Sports SD', 'Sports', 'HDTV Classics', 'SDSU Sports'].map(qualityOf)).toEqual([
      'uhd',
      'uhd',
      'hd',
      'hd',
      'hd',
      'sd',
      undefined,
      undefined,
      undefined,
    ]);
  });
});

describe('matching a whole week at once', () => {
  it("gives each game what it gets on its own", () => {
    const week = [BUF_NYJ, CIN_PIT, KC_DEN, GB_CHI, PHI_WSH, LAR_SEA];
    const together = matchChannels(week, [dvr]);
    expect(together.length).toBeGreaterThan(0);
    expect(together).toEqual(week.flatMap((g) => matchChannels([g], [dvr])));
  });

  it('skips a program whose times cannot be read', () => {
    const broken: GuideProgram = { channel: 'x', start: 'soon', title: 'NFL Football: Bills at Jets', categories: ['Football'] };
    const guide: SourceGuide = { sourceId: 's', priority: 1, channels: [{ id: '1', name: 'Channel One', guideId: 'x' }], programs: [broken] };
    expect(matchChannels([BUF_NYJ], [guide])).toEqual([]);
    expect(matchChannels([BUF_NYJ], [{ ...guide, programs: [{ ...broken, start: BUF_NYJ.kickoff }] }])).toHaveLength(1);
  });
});
