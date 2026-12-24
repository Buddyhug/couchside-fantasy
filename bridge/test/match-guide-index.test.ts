import { readFileSync } from 'node:fs';
import { beforeAll, describe, expect, it, vi } from 'vitest';
import { linesOf } from '../src/epg/download.js';
import { readM3u } from '../src/epg/m3u.js';
import type { GuideChannel, GuideProgram } from '../src/epg/types.js';
import { readXmltv } from '../src/epg/xmltv.js';
import type { Game } from '../src/feed/types.js';
import { bestFirst, candidatesFor, matchChannels, type Candidate, type SourceGuide } from '../src/match/channels.js';
import { indexOf } from '../src/match/guide-index.js';
import { homeMarket } from '../src/match/market.js';
import { matchSportsGames, sportsCandidatesFor } from '../src/match/sports.js';
import { normalizeSportsScoreboard } from '../src/sports/espn.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/${name}`, import.meta.url), 'utf8');
async function* once(text: string) {
  yield text;
}

/** A copy nothing can change: matching only reads the guide it's given. */
function frozen<T>(value: T): T {
  const copy = structuredClone(value);
  const freeze = (part: unknown): void => {
    if (typeof part !== 'object' || part === null) return;
    Object.freeze(part);
    Object.values(part).forEach(freeze);
  };
  freeze(copy);
  return copy;
}

const NEW_YORK = homeMarket('new-york')!;
const NBA = normalizeSportsScoreboard(JSON.parse(fixture('sports/nba-2026-12-21.json')), 'nba').games;
/** Knicks @ Cavaliers, 7:00 PM ET (00:00 UTC), national on NBCSN. */
const NYK_CLE = NBA.find((g) => g.id === '401910160')!;
const BUF_NYJ: Game = {
  id: 'g1',
  week: 16,
  kickoff: '2026-12-20T18:00:00Z',
  away: { abbr: 'BUF', name: 'Bills' },
  home: { abbr: 'NYJ', name: 'Jets' },
  status: 'pre',
  redZone: false,
  homeScore: 0,
  awayScore: 0,
};

let sunday: SourceGuide;
let monday: SourceGuide;
beforeAll(async () => {
  const { channels } = await readM3u(linesOf(once(fixture('epg/playlist.m3u'))));
  const { programs } = await readXmltv(once(fixture('epg/sunday.xml')), () => true);
  sunday = { sourceId: 'm3u', priority: 1, channels, programs };
  const channel = (id: string, name: string, more: Partial<GuideChannel> = {}): GuideChannel => ({ id, name, guideId: `${id}.example`, ...more });
  const program = (on: string, title: string, more: Partial<GuideProgram> = {}): GuideProgram => ({
    channel: `${on}.example`,
    start: '2026-12-22T00:00:00.000Z',
    stop: '2026-12-22T02:30:00.000Z',
    title,
    ...more,
  });
  monday = {
    sourceId: 'iptv',
    priority: 1,
    channels: [channel('a', 'US: MSG HD', { group: 'New York | Sports' }), channel('b', 'US: NBCSN FHD'), channel('c', 'NBA 3: Knicks @ Cavaliers 7:00 PM ET', { group: 'NBA' })],
    programs: [program('a', 'NBA Basketball', { subTitle: 'New York Knicks at Cleveland Cavaliers' })],
  };
});

describe('indexOf', () => {
  it('makes one index for a guide, however often it asks, and another for the next one read', () => {
    const { channels, programs } = sunday;
    const index = indexOf(sunday);
    expect(indexOf({ channels, programs })).toBe(index);
    expect(indexOf({ channels, programs: [...programs] })).not.toBe(index);
    expect(indexOf({ channels: [...channels], programs })).not.toBe(index);
  });

  it('ties each listing to every channel with its guide id, with its times read', () => {
    const channels: GuideChannel[] = [
      { id: '1', name: 'One', guideId: 'one' },
      { id: '2', name: 'NFL 02: Bills vs Jets 1:00 PM ET' },
      { id: '3', name: 'One, again', guideId: 'one' },
    ];
    const shown: GuideProgram = { channel: 'one', start: '2026-12-20T18:00:00.000Z', title: 'Shown' };
    const index = indexOf({ channels, programs: [shown, { ...shown, channel: 'elsewhere' }] });
    // Without a stop time, a program counts as on for 4 hours.
    expect(index.listed).toEqual([{ program: shown, channels: [channels[0], channels[2]], start: Date.parse('2026-12-20T18:00:00Z'), stop: Date.parse('2026-12-20T22:00:00Z') }]);
    expect(index.events).toEqual([channels[1]]);
  });

  it('works out what a key asks for once', () => {
    const index = indexOf({ channels: [], programs: [] });
    const make = vi.fn(() => undefined);
    index.once('nothing to find', make);
    index.once('nothing to find', make);
    expect(make).toHaveBeenCalledTimes(1);
    expect(index.once('something else', () => 7)).toBe(7);
  });
});

describe('matching with a guide already asked', () => {
  it('gives the same answers again, for any market, and leaves the guide as it was', () => {
    const [football, basketball] = [frozen(sunday), frozen(monday)];
    const ask = () => [
      candidatesFor(BUF_NYJ, [football]),
      candidatesFor(BUF_NYJ, [football], NEW_YORK),
      sportsCandidatesFor(NYK_CLE, [basketball]),
      sportsCandidatesFor(NYK_CLE, [basketball], NEW_YORK),
    ];
    const first = ask();
    expect(first.map((found) => found.length)).toEqual([1, 1, 3, 3]);
    expect(ask()).toEqual(first);
    // And the same as from a guide no one has asked yet.
    expect(sportsCandidatesFor(NYK_CLE, [frozen(monday)], NEW_YORK)).toEqual(first[3]);
  });

  it("goes by the next guide once it's read", () => {
    expect(matchChannels([BUF_NYJ], [sunday]).map((m) => m.channelName)).toEqual(['KBBB Sports 4']);
    const moved = sunday.programs.map((p) => (p.channel === 'kbbb.example' ? { ...p, channel: 'biggame.example' } : p));
    expect(matchChannels([BUF_NYJ], [{ ...sunday, programs: moved }]).map((m) => m.channelName)).toEqual(['Big Game Network HD']);

    expect(matchSportsGames([NYK_CLE], [monday]).map((m) => m.channelId)).toEqual(['a', 'c', 'b']);
    const without = monday.channels.filter((c) => c.id !== 'a');
    expect(matchSportsGames([NYK_CLE], [{ ...monday, channels: without }]).map((m) => m.channelId)).toEqual(['c', 'b']);
  });
});

describe('bestFirst', () => {
  const candidate = (name: string, more: Partial<Candidate> & { number?: string; group?: string } = {}): Candidate => {
    const { number, group, ...rest } = more;
    const program: GuideProgram = { channel: 'x', start: '2026-12-20T18:00:00.000Z', title: 'NFL Football' };
    return { sourceId: 'iptv', priority: 1, channel: { id: name, name, ...(number ? { number } : {}), ...(group ? { group } : {}) }, program, score: 4, accepted: true, reasons: [], ...rest };
  };
  const names = (found: readonly Candidate[]) => found.map((c) => c.channel.name);

  it('sorts by source, home market, quality, score, number and name, with the accepted ones ahead', () => {
    const found = [
      candidate('Not it', { accepted: false }),
      candidate('Second source 4K', { priority: 2 }),
      candidate('B'),
      candidate('A'),
      candidate('Numbered', { number: '7' }),
      candidate('Numbered lower', { number: '6.1' }),
      candidate('Surer', { score: 5 }),
      candidate('Better HD', { score: 3 }),
      candidate('New York station', { score: 3 }),
    ];
    expect(names(bestFirst(found, NEW_YORK))).toEqual(['New York station', 'Better HD', 'Surer', 'Numbered lower', 'Numbered', 'A', 'B', 'Second source 4K', 'Not it']);
    expect(found.filter((c) => c.reasons.length > 0).map((c) => [c.channel.name, c.reasons])).toEqual([['New York station', [`your home market (${NEW_YORK.label})`]]]);
  });

  it("puts what the caller asks for ahead of all but being accepted", () => {
    const found = [candidate('A 4K'), candidate('B', { score: 3 }), candidate('C', { score: 3, accepted: false })];
    expect(names(bestFirst(found, undefined, (a, b) => a.score - b.score))).toEqual(['B', 'A 4K', 'C']);
  });
});
