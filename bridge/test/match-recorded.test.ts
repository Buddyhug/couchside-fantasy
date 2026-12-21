import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { dayAndTime } from '../src/cli/common.js';
import { loadConfig } from '../src/config.js';
import { guideSources } from '../src/epg/sources.js';
import { ESPN_SCOREBOARD_SOURCE, ESPN_SCOREBOARD_URL } from '../src/feed/espn.js';
import type { Game } from '../src/feed/types.js';
import { matchChannels } from '../src/match/channels.js';
import { matchReport, recordedDay, type RecordedDay } from '../src/match/recorded.js';
import { NFL_TEAMS } from '../src/match/teams.js';
import { guideSourceInfo, recordGuides } from '../src/replay/guide-recorder.js';
import type { RecordingEntry, RecordingHeader } from '../src/replay/recording.js';
import type { Fetch } from '../src/yahoo/oauth.js';
import { espnBoard } from './helpers/espn.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
const NICKNAMES = Object.fromEntries(NFL_TEAMS.map((t) => [t.abbr, t.nickname]));
const at = (iso: string) => dayAndTime(Date.parse(iso));

type Scheduled = { id: string; away: string; home: string; kickoff: string };
/** Week 16 on ESPN's scoreboard: Thursday's game, Sunday's, and Monday night's, not in kickoff order. */
const WEEK: Scheduled[] = [
  { id: '7', away: 'PHI', home: 'WSH', kickoff: '2026-12-22T01:15:00Z' },
  { id: '1', away: 'LAC', home: 'DEN', kickoff: '2026-12-18T01:15:00Z' },
  { id: '2', away: 'BUF', home: 'NYJ', kickoff: '2026-12-20T18:00:00Z' },
  { id: '3', away: 'CIN', home: 'PIT', kickoff: '2026-12-20T18:00:00Z' },
  { id: '4', away: 'LAR', home: 'SEA', kickoff: '2026-12-20T21:05:00Z' },
  { id: '5', away: 'KC', home: 'DEN', kickoff: '2026-12-20T21:25:00Z' },
  { id: '6', away: 'GB', home: 'CHI', kickoff: '2026-12-21T01:20:00Z' },
];

/** ESPN's answer for the week, with real teams in place of the helper's made-up ones. */
function board(games: Scheduled[]): unknown {
  const body = espnBoard(
    games.map((g) => ({ id: g.id, kickoff: g.kickoff, state: 'pre' as const })),
    16,
  ) as { events: { competitions: { competitors: { homeAway: string; team: unknown }[] }[] }[] };
  body.events.forEach((event, i) => {
    for (const side of event.competitions[0]!.competitors) {
      const abbr = side.homeAway === 'home' ? games[i]!.home : games[i]!.away;
      side.team = { id: abbr, abbreviation: abbr, shortDisplayName: NICKNAMES[abbr] };
    }
  });
  return body;
}

const fetchWith =
  (playlist: string): Fetch =>
  async (input) => {
    const url = new URL(String(input));
    return new Response(url.pathname.endsWith('.m3u') ? fixture(playlist) : fixture('sunday.xml'));
  };

/** A Sunday recorded the way npm run record does it: the scoreboard, then the guide recorder's reads through the day. */
async function recordSunday(playlist = 'playlist.m3u'): Promise<{ header: RecordingHeader; entries: RecordingEntry[] }> {
  const env: Record<string, string> = { M3U_URL: 'http://dvr.example.com:8089/devices/ANY/channels.m3u' };
  if (playlist !== 'playlist.m3u') env.XMLTV_URL = 'http://dvr.example.com:8089/guide.xml';
  const { sources } = guideSources(loadConfig(env));
  const header: RecordingHeader = {
    recording: 1,
    started: '2026-12-20T13:00:00.000Z',
    sources: [{ id: ESPN_SCOREBOARD_SOURCE, url: ESPN_SCOREBOARD_URL }, ...guideSourceInfo(sources)],
    tool: 'test',
  };
  const entries: RecordingEntry[] = [{ t: '2026-12-20T13:00:00.000Z', source: ESPN_SCOREBOARD_SOURCE, status: 200, body: board(WEEK) }];
  let clock = Date.parse('2026-12-20T13:00:00Z');
  const stop = new AbortController();
  const games: Game[] = [];
  await recordGuides({
    write: async (entry) => {
      entries.push(entry);
    },
    sources,
    games: () => games,
    fetch: fetchWith(playlist),
    signal: stop.signal,
    now: () => clock,
    sleep: async (ms) => {
      clock += ms;
      if (clock >= Date.parse('2026-12-21T05:00:00Z')) {
        stop.abort();
        throw new Error('stopped');
      }
    },
  });
  // A read that failed, as when the provider is down for a moment, and a scoreboard read that failed, which isn't the guides'.
  entries.push({ t: '2026-12-20T20:35:00.000Z', source: 'guide:m3u:programs', error: 'it answered HTTP 503', status: 503 });
  entries.push({ t: '2026-12-20T20:36:00.000Z', source: ESPN_SCOREBOARD_SOURCE, error: 'timed out' });
  return { header, entries };
}

async function* each<T>(items: T[]): AsyncGenerator<T> {
  yield* items;
}

describe('recordedDay', () => {
  it("puts a recorded Sunday's games and guides back together", async () => {
    const { header, entries } = await recordSunday();
    const day = await recordedDay(header, each(entries));
    expect(day.games.map((g) => `${g.away.abbr} @ ${g.home.abbr}`)).toEqual(['LAC @ DEN', 'BUF @ NYJ', 'CIN @ PIT', 'LAR @ SEA', 'KC @ DEN', 'GB @ CHI', 'PHI @ WSH']);
    expect(day.guides.map((g) => [g.sourceId, g.priority, g.channels.length, g.programs.length])).toEqual([['m3u', 1, 6, 9]]);
    expect(day.covered).toEqual({ from: Date.parse('2026-12-20T12:00:00Z'), to: Date.parse('2026-12-21T05:00:00Z') });
    expect(day.failures).toBe(1);
  });

  it('ties channels without a usable tvg-id to the recorded guide by name, as the live bridge does', async () => {
    const { header, entries } = await recordSunday('playlist-no-ids.m3u');
    const day = await recordedDay(header, each(entries));
    const [buffalo] = matchChannels(day.games.filter((g) => g.id === '2'), day.guides);
    expect(buffalo).toMatchObject({ gameId: '2', channelName: 'US: KBBB Sports 4 FHD' });
  });

  it("puts every read's programs together, and lists sources in the header's order", async () => {
    const header: RecordingHeader = {
      recording: 1,
      started: '2026-12-20T13:00:00.000Z',
      sources: ['guide:xtream:channels', 'guide:xtream:programs', 'guide:m3u:channels', 'guide:m3u:programs'].map((id) => ({ id, url: 'http://example.com' })),
      tool: 'test',
    };
    const listing = (title: string, start: string) => ({ channel: 'a', start, title });
    const read = (t: string, from: string, to: string, titles: [string, string][]): RecordingEntry => ({
      t,
      source: 'guide:m3u:programs',
      status: 200,
      body: { window: { from, to }, programs: titles.map(([title, start]) => listing(title, start)) },
    });
    const day = await recordedDay(
      header,
      each([
        read('2026-12-20T13:00:00Z', '2026-12-20T12:00:00Z', '2026-12-21T04:00:00Z', [['Early', '2026-12-20T18:00:00Z'], ['Late', '2026-12-20T21:25:00Z']]),
        read('2026-12-20T20:35:00Z', '2026-12-20T19:35:00Z', '2026-12-21T12:35:00Z', [['Late', '2026-12-20T21:25:00Z'], ['Early', '2026-12-21T06:00:00Z'], ['Night', '2026-12-21T01:20:00Z']]),
        { t: '2026-12-20T13:00:00Z', source: ESPN_SCOREBOARD_SOURCE, status: 200, body: { error: 'not a scoreboard' } },
        { t: '2026-12-20T13:00:00Z', source: 'guide:m3u:channels', status: 200, body: { channels: [{ id: '1', name: 'One', guideId: 'a' }], skipped: 0 } },
        { t: '2026-12-20T13:00:00Z', source: 'guide:m3u:channels', status: 200, body: { channels: 'not a channel list' } },
      ]),
    );
    expect(day.guides.map((g) => [g.sourceId, g.priority])).toEqual([
      ['xtream', 1],
      ['m3u', 2],
    ]);
    // A listing seen in two reads is kept once; a show on twice is kept twice.
    expect(day.guides[1]!.programs.map((p) => `${p.title} ${p.start.slice(11, 16)}`)).toEqual(['Early 18:00', 'Late 21:25', 'Early 06:00', 'Night 01:20']);
    expect(day.games).toEqual([]);
    expect(day.guides[1]!.channels).toEqual([{ id: '1', name: 'One', guideId: 'a' }]);
    expect(day.covered).toEqual({ from: Date.parse('2026-12-20T12:00:00Z'), to: Date.parse('2026-12-21T12:35:00Z') });
  });
});

describe('matchReport', () => {
  it("lists each game in the guides' time with its channel, or says none was found", async () => {
    const { header, entries } = await recordSunday();
    const report = matchReport(await recordedDay(header, each(entries)), { why: true });
    expect(report.lines).toEqual([
      `${at('2026-12-20T18:00:00Z')}  BUF @ NYJ`,
      '    KBBB Sports 4 (m3u 4.1, 0.67)',
      '    why: "NFL Football: Buffalo Bills at New York Jets": both teams in the title, a football category',
      `${at('2026-12-20T18:00:00Z')}  CIN @ PIT`,
      '    WAAA Hometown 2 (m3u 2.1, 0.67)',
      '    why: "NFL Football: Bengals at Steelers": both teams in the title, a football category',
      `${at('2026-12-20T21:05:00Z')}  LAR @ SEA`,
      '    no channel found: no listing names both teams around kickoff',
      `${at('2026-12-20T21:25:00Z')}  KC @ DEN`,
      '    WAAA Hometown 2 (m3u 2.1, 0.5)',
      '    why: "NFL Football: Kansas City Chiefs at Denver Broncos": both teams in the title',
      `${at('2026-12-21T01:20:00Z')}  GB @ CHI`,
      '    Big Game Network HD (m3u 6070, 0.67)',
      '    why: "NFL Football: Green Bay Packers at Chicago Bears": both teams in the title, a sports group',
    ]);
    // Thursday's and Monday's games are outside the guides' time.
    expect(report).toMatchObject({ covered: 5, matched: 4, outside: 2 });

    // A game already under way when the guides were first read is covered: its listing is still in them.
    const underWay = matchReport({ ...(await recordedDay(header, each(entries))), covered: { from: Date.parse('2026-12-20T21:59:00Z'), to: Date.parse('2026-12-21T05:00:00Z') } });
    expect(underWay.lines[0]).toBe(`${at('2026-12-20T18:00:00Z')}  BUF @ NYJ`);
    expect(matchReport({ ...(await recordedDay(header, each(entries))), covered: { from: Date.parse('2026-12-20T22:00:00Z'), to: Date.parse('2026-12-21T05:00:00Z') } }).lines[0]).toBe(
      `${at('2026-12-20T21:05:00Z')}  LAR @ SEA`,
    );
  });

  it("shows the closest listings for a game without a channel, at most 4 channels for one with many, and the provider's text safely", () => {
    const game: Game = {
      id: 'g',
      week: 16,
      kickoff: '2026-12-20T18:00:00.000Z',
      away: { abbr: 'BUF', name: 'Bills' },
      home: { abbr: 'NYJ', name: 'Jets' },
      status: 'pre',
      redZone: false,
      homeScore: 0,
      awayScore: 0,
    };
    const near = (name: string) => ({ id: name, name, guideId: 'near' });
    const nearMiss: RecordedDay = {
      games: [game],
      guides: [
        {
          sourceId: 'iptv',
          priority: 1,
          channels: [near('Hometown 1\u001b[31m'), near('Hometown 2')],
          programs: [{ channel: 'near', start: '2026-12-20T18:00:00.000Z', title: 'NFL\u0007 Football', desc: 'The Bills visit the Jets.' }],
        },
      ],
      covered: { from: Date.parse('2026-12-20T12:00:00Z'), to: Date.parse('2026-12-21T04:00:00Z') },
      failures: 0,
    };
    expect(matchReport(nearMiss).lines.slice(1)).toEqual([
      '    no channel found. Closest:',
      '    Hometown 1[31m: "NFL Football", 2: both teams, one only in the description',
      '    Hometown 2: "NFL Football", 2: both teams, one only in the description',
    ]);

    const many: RecordedDay = {
      ...nearMiss,
      guides: [
        {
          sourceId: 'iptv',
          priority: 1,
          channels: Array.from({ length: 6 }, (_, i) => ({ id: String(i + 1), name: `Local\u0007 ${i + 1}`, number: String(i + 1), guideId: 'g' })),
          programs: [{ channel: 'g', start: '2026-12-20T18:00:00.000Z', title: 'NFL Football: Bills at Jets' }],
        },
      ],
    };
    expect(matchReport(many).lines.slice(1)).toEqual([
      '    Local 1 (iptv 1, 0.5)',
      '    also Local 2 (iptv 2, 0.5)',
      '    also Local 3 (iptv 3, 0.5)',
      '    also Local 4 (iptv 4, 0.5)',
      '    and 2 more',
    ]);
  });
});
