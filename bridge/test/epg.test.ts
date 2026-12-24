import { readFileSync } from 'node:fs';
import { gzipSync } from 'node:zlib';
import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { downloadAll, downloadText, linesOf } from '../src/epg/download.js';
import { readM3u } from '../src/epg/m3u.js';
import { aboutTheNfl, onBetween } from '../src/epg/nfl.js';
import { guideSources, type GuideSource } from '../src/epg/sources.js';
import { GuideError, type GuideProgram } from '../src/epg/types.js';
import { readXmltv, xmltvTime, type During } from '../src/epg/xmltv.js';
import { xtreamAccount, xtreamApiUrl, xtreamChannels, xtreamGuideUrl, xtreamLogin } from '../src/epg/xtream.js';
import type { Fetch } from '../src/yahoo/oauth.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
const json = (name: string): unknown => JSON.parse(fixture(name));

const SUNDAY = fixture('sunday.xml');
const ODD = fixture('odd.xml');
const BROKEN = fixture('broken.xml');
const PLAYLIST = fixture('playlist.m3u');
const HOUR = 3_600_000;
/** Noon UTC on Sunday 20 December 2026, when the recorder would read the guides. */
const NOON = Date.parse('2026-12-20T12:00:00Z');
const theDay = (p: GuideProgram) => aboutTheNfl(p) && onBetween(p, NOON - HOUR, NOON + 16 * HOUR);

/** Text arriving a few characters at a time, splitting tags, entities and lines. */
async function* inPieces(text: string | Buffer, size = 7): AsyncGenerator<string> {
  const s = String(text);
  for (let i = 0; i < s.length; i += size) yield s.slice(i, i + size);
}

const line = (p: GuideProgram) => `${p.channel} ${p.start} ${p.title}${p.subTitle ? `: ${p.subTitle}` : ''}`;

describe('readXmltv', () => {
  it("keeps the day's NFL programs, read in pieces as the guide arrives", async () => {
    const read = await readXmltv(inPieces(SUNDAY), theDay);
    expect(read.programs.map(line)).toEqual([
      'kbbb.example 2026-12-20T16:00:00.000Z The Pregame Hour',
      'kbbb.example 2026-12-20T18:00:00.000Z NFL Football: Buffalo Bills at New York Jets',
      'kbbb.example 2026-12-20T21:15:00.000Z Bills Postgame Show',
      'waaa.example 2026-12-20T18:00:00.000Z NFL Football: Bengals at Steelers',
      'waaa.example 2026-12-20T21:25:00.000Z NFL Football: Kansas City Chiefs at Denver Broncos',
      'biggame.example 2026-12-20T18:00:00.000Z Sunday Whip-Around',
      'biggame.example 2026-12-21T01:20:00.000Z NFL Football: Green Bay Packers at Chicago Bears',
      'redzone.example 2026-12-20T18:00:00.000Z NFL RedZone',
      'soccer.example 2026-12-20T15:00:00.000Z Premier League Football',
    ]);
    // Monday night is past the day's end; the news isn't about the NFL.
    expect(read.seen).toBe(15);
    expect(read.unreadable).toBe(2);
    // Four bare ampersands, escaped as the guide arrives.
    expect(read.xmlErrors).toBe(4);
    // Monday night's game ends last.
    expect(read.until).toBe('2026-12-22T04:15:00.000Z');
    expect(read.channels).toEqual([
      { id: 'kbbb.example', names: ['4.1 KBBB', 'KBBB Sports 4'] },
      { id: 'waaa.example', names: ['WAAA Hometown 2'] },
      { id: 'biggame.example', names: ['Big Game Network'] },
      { id: 'redzone.example', names: ['NFL RedZone'] },
      { id: 'soccer.example', names: ['World Football Channel'] },
    ]);
  });

  it('keeps what matching needs from each program', async () => {
    const { programs } = await readXmltv(inPieces(SUNDAY, 13), theDay);
    expect(programs[1]).toEqual({
      channel: 'kbbb.example',
      start: '2026-12-20T18:00:00.000Z',
      stop: '2026-12-20T21:15:00.000Z',
      title: 'NFL Football',
      subTitle: 'Buffalo Bills at New York Jets',
      categories: ['Sports', 'Football'],
    });
    // Eastern time made UTC; CDATA read as text, with its spaces tidied.
    expect(programs[3]!.stop).toBe('2026-12-20T21:10:00.000Z');
    expect(programs[4]!.desc).toBe('<Live> from Denver: the Chiefs and the Broncos.');
    expect(programs[5]).toEqual({ channel: 'biggame.example', start: '2026-12-20T18:00:00.000Z', title: 'Sunday Whip-Around', categories: ['Football'] });
  });

  it('reads past bare ampersands, in text and attributes, and keeps the first title of several', async () => {
    const { programs, channels } = await readXmltv(inPieces(SUNDAY, 5), () => true);
    const titles = programs.map((p) => p.title);
    expect(titles).toContain('Law & Order');
    expect(titles).toContain('Hometown News & Weather');
    expect(titles).not.toContain('Fútbol Americano de la NFL');
    expect(programs.find((p) => p.title === 'Fishing Weekly')?.channel).toBe('sports&more.example');
    expect(channels).toContainEqual({ id: 'sports&more.example', names: ['Sports & More'] });
    expect(programs).toHaveLength(13);
  });

  it('waits for the next piece when one ends partway through an entity', async () => {
    const pieces = async function* () {
      yield '<tv><programme channel="a" start="20261220180000"><title>News &a';
      yield 'mp; Weather &#2';
      yield '33; &';
      yield ' more</title></programme></tv>';
    };
    const read = await readXmltv(pieces(), () => true);
    expect(read.programs.map((p) => p.title)).toEqual(['News & Weather é & more']);
    expect(read.xmlErrors).toBe(1);
  });

  it("drops a stop time that isn't after the start, and cuts long descriptions", async () => {
    const xml = `<tv><programme channel="a" start="20261220180000" stop="20261220180000"><title>T</title><desc>${'word '.repeat(100)}</desc></programme></tv>`;
    const { programs } = await readXmltv(inPieces(xml, 50), () => true);
    expect(programs[0]!.stop).toBeUndefined();
    expect(programs[0]!.desc).toHaveLength(400);
    expect(programs[0]!.desc!.endsWith('word word…')).toBe(true);
  });

  it('decodes entities a guide escaped twice or wrote inside CDATA', async () => {
    const xml = '<tv><programme channel="a" start="20261220180000"><title>Bills &amp;amp; Jets</title><desc><![CDATA[Live &amp; local]]></desc></programme></tv>';
    const { programs } = await readXmltv(inPieces(xml), () => true);
    expect(programs[0]).toMatchObject({ title: 'Bills & Jets', desc: 'Live & local' });
  });

  it('reads on to the end past stray and missing end tags', async () => {
    const read = await readXmltv(inPieces(BROKEN), (p) => !/Friday|Christmas/.test(p.title));
    expect(read.programs.map((p) => `${p.channel} ${p.start.slice(11, 16)} ${p.title}`)).toEqual([
      'a.example 18:00 A stray end tag',
      'a.example 19:00 After a stray end tag',
      'a.example 20:00 Ended twice',
      'a.example 21:00 After one that ended twice',
      'b.example 18:00 Never ended',
      'b.example 19:00 After one that never ended',
      'b.example 21:00 Inside, never ended',
      'b.example 22:00 Before a channel, and never ended',
      'd.example 18:00 In the other guide',
      'e.example 19:00 In the other guide too',
    ]);
    // A stray end tag costs its own program what comes after it, and a missing one nothing.
    expect(read.programs[0]).toMatchObject({ desc: 'The coach said' });
    expect(read.programs[0]!.categories).toBeUndefined();
    expect(read.programs[1]!.desc).toBe('All of it.');
    expect(read.programs[4]!.desc).toBeUndefined();
    // The program without a title doesn't get the next one's. A stray end tag counts once for each element it closes, not for all that follows.
    expect(read).toMatchObject({ seen: 16, unreadable: 1, xmlErrors: 17, until: '2026-12-25T19:00:00.000Z' });
    expect(read.channels).toEqual([
      { id: 'a.example', names: ['Channel A'] },
      { id: 'b.example', names: ['Channel B'] },
      { id: 'd.example', names: ['Channel D'] },
      { id: 'e.example', names: ['Channel E'] },
    ]);
  });
});

describe('readXmltv for a time', () => {
  /** The guide as read for a time, and as read whole, keeping what's on then. They should be the same. */
  async function bothWays(text: string, size: number, during: During, offset = 0) {
    const keep = (p: GuideProgram) => p.title !== 'Fishing Weekly';
    const whole = await readXmltv(inPieces(text, size), (p) => onBetween(p, during.from, during.to) && keep(p), offset);
    return { whole, read: await readXmltv(inPieces(text, size), keep, offset, during) };
  }
  const THE_DAY = { from: NOON - HOUR, to: NOON + 16 * HOUR };

  it("keeps and counts what it would have from the whole guide, however its text arrives", async () => {
    const times = [THE_DAY, { from: NOON - 100 * HOUR, to: NOON - 40 * HOUR }, { from: NOON, to: NOON }, { from: 0, to: NOON * 2 }];
    for (const text of [SUNDAY, ODD]) {
      for (const during of times) {
        for (const size of [1, 2, 3, 7, 50, 999, text.length]) {
          const { whole, read } = await bothWays(text, size, during);
          expect(read, `${size} characters at a time`).toEqual(whole);
        }
        const moved = await bothWays(text, 40, during, -90);
        expect(moved.read).toEqual(moved.whole);
      }
    }
  });

  it('keeps the same from a guide with broken tags', async () => {
    for (const during of [THE_DAY, { from: NOON - 100 * HOUR, to: NOON - 40 * HOUR }, { from: 0, to: NOON * 2 }]) {
      for (const size of [1, 7, 50, 999, BROKEN.length]) {
        const { whole, read } = await bothWays(BROKEN, size, during);
        // It doesn't see the mistakes in the programs it passes over.
        expect(read, `${size} characters at a time`).toEqual({ ...whole, xmlErrors: read.xmlErrors });
        expect(read.xmlErrors).toBeLessThanOrEqual(whole.xmlErrors);
      }
    }
  });

  it('reads the odd ways to write a guide', async () => {
    const { read } = await bothWays(ODD, 200, THE_DAY);
    expect(read.programs.map((p) => p.title)).toEqual([
      'Sunday Football',
      'Sunday Football in Central time',
      'Over a second later',
      'On a second earlier',
      'No stop time, less than four hours before',
      'Stops before it starts',
      'Quoted',
      'Sunday & Football',
    ]);
    // The bare ampersands in CDATA count as mistakes too, though XML allows them there.
    expect(read).toMatchObject({ seen: 30, unreadable: 11, xmlErrors: 3, until: '2026-12-29T07:30:00.000Z' });
  });

  it("doesn't parse a program that's on at another time, so a mistake in one costs nothing", async () => {
    const program = (day: number, title: string, desc: string) => `<programme start="202612${day}180000" channel="a"><title>${title}</title><desc>${desc}</desc></programme>`;
    const xml = `<tv><channel id="a"/>${program(18, 'Friday', 'He said </b> and left')}${program(20, 'Sunday', 'x')}${program(27, 'Next Sunday', '2 < 3')}</tv>`;
    const { whole, read } = await bothWays(xml, 30, THE_DAY);
    expect(read).toMatchObject({ seen: 3, unreadable: 0, xmlErrors: 0, until: '2026-12-27T18:00:00.000Z' });
    expect(read.programs.map((p) => p.title)).toEqual(['Sunday']);
    expect(whole.xmlErrors).toBeGreaterThan(0);
  });

  it('reads on after a program that never ends', async () => {
    const program = (day: number, title: string) => `<programme start="202612${day}180000" channel="a"><title>${title}</title></programme>`;
    const start = `<tv><channel id="a"/>${program(18, 'Friday')}${program(20, 'Sunday')}`;
    const open = '<programme start="20261218200000" channel="a"><title>No end tag</title>';
    // Another program starts inside it; or its text goes on for longer than any program's.
    for (const rest of [`${program(18, 'Later')}${program(20, 'Sunday night')}`, `<desc>${'word '.repeat(60_000)}</desc>${program(20, 'Sunday night')}`, '']) {
      for (const size of [4_000, 65_536, 1_000_000]) {
        const { whole, read } = await bothWays(`${start}${open}${rest}</tv>`, size, THE_DAY);
        expect(read).toEqual(whole);
        expect(read.programs.map((p) => p.title)).toEqual(rest ? ['Sunday', 'Sunday night'] : ['Sunday']);
      }
    }
  });
});

describe('xmltvTime', () => {
  it('reads XMLTV times, with or without seconds and an offset', () => {
    expect(xmltvTime('20261220130000 -0500')).toBe('2026-12-20T18:00:00.000Z');
    expect(xmltvTime('20261220180000')).toBe('2026-12-20T18:00:00.000Z');
    expect(xmltvTime('202612201800 +0000')).toBe('2026-12-20T18:00:00.000Z');
    expect(xmltvTime('20261220180000 +0530')).toBe('2026-12-20T12:30:00.000Z');
    expect(xmltvTime('20261231233000 -0100')).toBe('2027-01-01T00:30:00.000Z');
  });

  it("refuses times that aren't XMLTV's, or dates that don't exist", () => {
    for (const bad of ['2026-12-20 19:00', '20260231120000 +0000', '20261320120000 +0000', '20261220250000', '', 'soon']) {
      expect(xmltvTime(bad), bad).toBeUndefined();
    }
    expect(xmltvTime(undefined)).toBeUndefined();
  });
});

describe('aboutTheNfl', () => {
  const program = (more: Partial<GuideProgram>): GuideProgram => ({ channel: 'c', start: '2026-12-20T18:00:00.000Z', title: 'Sunday', ...more });

  it('finds the NFL in any of the text fields, by league, team or alias', () => {
    expect(aboutTheNfl(program({ subTitle: 'Packers at Bears' }))).toBe(true);
    expect(aboutTheNfl(program({ title: 'Niners Postgame Live' }))).toBe(true);
    expect(aboutTheNfl(program({ desc: 'The Bucs host the Jags.' }))).toBe(true);
    expect(aboutTheNfl(program({ categories: ['Sports', 'NFL'] }))).toBe(true);
    expect(aboutTheNfl(program({ title: 'Commanders Kickoff Show' }))).toBe(true);
  });

  it('leaves out a place alone, and words that only contain a team name', () => {
    expect(aboutTheNfl(program({ title: 'Dallas Morning News', desc: 'Weather for New York and Los Angeles.' }))).toBe(false);
    expect(aboutTheNfl(program({ title: 'Ramsay in the Kitchen', subTitle: 'The Billsby Family' }))).toBe(false);
    expect(aboutTheNfl(program({ title: 'Sunday Movie' }))).toBe(false);
  });
});

describe('onBetween', () => {
  const at = (hhmm: string) => Date.parse(`2026-12-20T${hhmm}:00Z`);
  const program = (start: string, stop?: string): GuideProgram => ({
    channel: 'c',
    start: `2026-12-20T${start}:00.000Z`,
    ...(stop ? { stop: `2026-12-20T${stop}:00.000Z` } : {}),
    title: 'NFL Football',
  });

  it('counts a program on when any of it falls in the time', () => {
    expect(onBetween(program('18:00', '21:15'), at('21:00'), at('23:00'))).toBe(true);
    expect(onBetween(program('18:00', '21:15'), at('21:15'), at('23:00'))).toBe(false);
    expect(onBetween(program('18:00', '21:15'), at('12:00'), at('18:00'))).toBe(false);
  });

  it('gives a program with no stop time 4 hours', () => {
    expect(onBetween(program('10:00'), at('13:59'), at('20:00'))).toBe(true);
    expect(onBetween(program('10:00'), at('14:00'), at('20:00'))).toBe(false);
  });
});

describe('readM3u', () => {
  it('reads the live channels, never their links', async () => {
    const read = await readM3u(linesOf(inPieces(PLAYLIST)));
    expect(read.channels).toEqual([
      { id: '2.1', name: 'WAAA Hometown 2', number: '2.1', group: 'Local', guideId: 'waaa.example' },
      { id: '4.1', name: 'KBBB Sports 4', number: '4.1', group: 'Local', guideId: 'kbbb.example' },
      { id: '6070', name: 'Big Game Network HD', number: '6070', group: 'TV Everywhere, Sports', guideId: 'biggame.example' },
      { id: 'Weather Now', name: 'Weather Now', number: '9.1' },
      { id: 'redzone.example', name: 'NFL RedZone', group: 'Sports', guideId: 'redzone.example' },
      { id: 'Name Only', name: 'Name Only' },
    ]);
    // A film, a series and an entry with no name.
    expect(read.skipped).toBe(3);
    expect(read.guideUrl).toBe('http://dvr.example.com:8089/devices/ANY/guide/xmltv');
    expect(JSON.stringify(read)).not.toMatch(/made-up|m3u8|channels\/2\.1/);
  });

  it('takes the first of several guide links', async () => {
    const read = await readM3u(linesOf(inPieces('#EXTM3U x-tvg-url="http://guide.example/a.xml.gz, http://guide.example/b.xml.gz"\n')));
    expect(read.guideUrl).toBe('http://guide.example/a.xml.gz');
  });

  it('reads a playlist with a byte order mark and Windows line ends', async () => {
    const text = '﻿#EXTM3U\r\n#EXTINF:-1 group-title="News",One\r\nhttp://tv.example/1\r\n#EXTINF:-1,Two\r\nhttp://tv.example/2';
    const read = await readM3u(linesOf(inPieces(text, 3)));
    expect(read).toEqual({ channels: [{ id: 'One', name: 'One', group: 'News' }, { id: 'Two', name: 'Two' }], skipped: 0 });
  });
});

describe('Xtream', () => {
  it('tidies a login as the TV apps do', () => {
    expect(xtreamLogin('iptv.example.com:8080', ' made-up-user ', 'made-up-pass')).toEqual({
      server: 'http://iptv.example.com:8080',
      host: 'iptv.example.com',
      username: 'made-up-user',
      password: 'made-up-pass',
    });
    // A whole link from the provider carries the login.
    expect(xtreamLogin('http://iptv.example.com:8080/get.php?username=made-up-user&password=made-up-pass&type=m3u_plus')).toMatchObject({
      server: 'http://iptv.example.com:8080',
      username: 'made-up-user',
      password: 'made-up-pass',
    });
    expect(xtreamLogin('https://someone:secret@iptv.example.com/panel/player_api.php/', 'u', 'p')).toMatchObject({ server: 'https://iptv.example.com/panel' });
  });

  it("names what's missing from a login without repeating it", () => {
    expect(xtreamLogin('', 'u', 'p')).toEqual({ problem: 'XTREAM_SERVER is empty.' });
    expect(xtreamLogin('iptv.example.com')).toEqual({ problem: 'XTREAM_USERNAME and XTREAM_PASSWORD are needed with XTREAM_SERVER.' });
    expect(xtreamLogin('ftp://iptv.example.com', 'u', 'p')).toEqual({ problem: "XTREAM_SERVER isn't an http or https address." });
  });

  it('puts the login in its API and guide links, encoded', () => {
    const login = xtreamLogin('iptv.example.com', 'made-up-user', 'p&ss word') as Exclude<ReturnType<typeof xtreamLogin>, { problem: string }>;
    expect(xtreamApiUrl(login, 'get_live_streams')).toBe(
      'http://iptv.example.com/player_api.php?username=made-up-user&password=p%26ss+word&action=get_live_streams',
    );
    expect(xtreamGuideUrl(login)).toBe('http://iptv.example.com/xmltv.php?username=made-up-user&password=p%26ss+word');
  });

  it("reads the account's state", () => {
    expect(xtreamAccount(json('xtream-account-active.json'))).toEqual({ ok: true, status: 'Active', maxConnections: 2 });
    expect(xtreamAccount(json('xtream-account-expired.json'))).toEqual({ ok: false, why: 'it says the account is expired' });
    expect(xtreamAccount(json('xtream-account-rejected.json'))).toEqual({ ok: false, why: 'it turned the username and password down' });
    expect(xtreamAccount([])).toEqual({ ok: false, why: "its answer wasn't an Xtream account" });
  });

  it('reads channels and groups written every which way', () => {
    expect(xtreamChannels(json('xtream-live-categories.json'), json('xtream-live-streams.json'))).toEqual({
      channels: [
        { id: '101', name: 'Example Sports 1', number: '1', group: 'Sports', guideId: 'sports1.example' },
        { id: '102', name: 'Example Sports 2', number: '2', group: 'Sports' },
        { id: '201', name: 'Example News', group: 'News', guideId: 'news.example' },
      ],
      skipped: 1,
    });
  });
});

type Route = (url: URL) => Response | Error | Promise<Response>;

/** A fetch that answers by address, and remembers what it was asked. */
function sourceFetch(route: Route): { fetch: Fetch; asked: string[] } {
  const asked: string[] = [];
  const fake: Fetch = async (input, init) => {
    const url = new URL(String(input));
    asked.push(url.href);
    if (init?.signal?.aborted) throw init.signal.reason;
    const answer = await route(url);
    if (answer instanceof Error) throw answer;
    return answer;
  };
  return { fetch: fake, asked };
}

const XTREAM_ENV = { XTREAM_SERVER: 'iptv.example.com:8080', XTREAM_USERNAME: 'made-up-user', XTREAM_PASSWORD: 'made-up-pass' };

function xtreamRoutes(url: URL): Response {
  if (url.pathname === '/xmltv.php') return new Response(SUNDAY);
  const action = url.searchParams.get('action');
  if (action === 'get_live_categories') return new Response(fixture('xtream-live-categories.json'));
  if (action === 'get_live_streams') return new Response(fixture('xtream-live-streams.json'));
  if (action === null) return new Response(fixture('xtream-account-active.json'));
  return new Response('', { status: 404 });
}

function only(env: Record<string, string>): GuideSource {
  const { sources, problems } = guideSources(loadConfig(env));
  expect(problems).toEqual([]);
  expect(sources).toHaveLength(1);
  return sources[0]!;
}

describe('guideSources', () => {
  it('reads an Xtream source: its account, channels and guide', async () => {
    const source = only(XTREAM_ENV);
    expect(source.label).toBe('Xtream at iptv.example.com');
    expect(source.places).toEqual({ channels: 'http://iptv.example.com:8080/player_api.php', guide: 'http://iptv.example.com:8080/xmltv.php' });

    const { fetch, asked } = sourceFetch(xtreamRoutes);
    expect(await source.account!({ fetch })).toEqual({ ok: true, status: 'Active', maxConnections: 2 });
    expect((await source.channels({ fetch })).channels).toHaveLength(3);
    expect((await source.guide(theDay, { fetch })).programs).toHaveLength(9);
    expect(asked).toEqual([
      'http://iptv.example.com:8080/player_api.php?username=made-up-user&password=made-up-pass',
      'http://iptv.example.com:8080/player_api.php?username=made-up-user&password=made-up-pass&action=get_live_categories',
      'http://iptv.example.com:8080/player_api.php?username=made-up-user&password=made-up-pass&action=get_live_streams',
      'http://iptv.example.com:8080/xmltv.php?username=made-up-user&password=made-up-pass',
    ]);
  });

  it("moves a source's guide by its .env offset, before the day's programs are picked", async () => {
    const { fetch } = sourceFetch(xtreamRoutes);
    const plain = await only(XTREAM_ENV).guide(() => true, { fetch });
    const late = only({ ...XTREAM_ENV, XTREAM_GUIDE_OFFSET_HOURS: '-1' });
    expect(late.offsetMinutes).toBe(-60);
    const moved = await late.guide(() => true, { fetch });
    const bills = (read: typeof plain) => read.programs.find((p) => p.subTitle === 'Buffalo Bills at New York Jets')!;
    expect(bills(plain)).toMatchObject({ start: '2026-12-20T18:00:00.000Z', stop: '2026-12-20T21:15:00.000Z' });
    expect(bills(moved)).toMatchObject({ start: '2026-12-20T17:00:00.000Z', stop: '2026-12-20T20:15:00.000Z' });
    expect(Date.parse(moved.until!)).toBe(Date.parse(plain.until!) - 3_600_000);
    // The other source's offset doesn't touch it.
    expect(only({ ...XTREAM_ENV, M3U_GUIDE_OFFSET_HOURS: '2' }).offsetMinutes).toBe(0);
  });

  it('reads a gzipped guide', async () => {
    const { fetch } = sourceFetch(() => new Response(gzipSync(SUNDAY)));
    expect((await only(XTREAM_ENV).guide(theDay, { fetch })).programs).toHaveLength(9);
  });

  it('says when Xtream turns the login down, without repeating it', async () => {
    const source = only(XTREAM_ENV);
    const refused = sourceFetch((url) =>
      url.searchParams.get('action') === 'get_live_streams' ? new Response('{"user_info":{"auth":0}}') : new Response('[]'),
    );
    const err = await source.channels({ fetch: refused.fetch }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(GuideError);
    expect((err as GuideError).reason).toBe('login');

    const forbidden = sourceFetch(() => new Response('Forbidden for made-up-user', { status: 403 }));
    const httpErr = (await source.guide(theDay, { fetch: forbidden.fetch }).catch((e: unknown) => e)) as GuideError;
    expect(httpErr.message).toBe('it answered HTTP 403');
    expect(httpErr.status).toBe(403);
  });

  it("reads an M3U playlist, then the guide it names, unless XMLTV_URL says otherwise", async () => {
    const playlistUrl = 'http://dvr.example.com:8089/devices/ANY/channels.m3u';
    const { fetch, asked } = sourceFetch((url) => (url.pathname.endsWith('.m3u') ? new Response(PLAYLIST) : new Response(SUNDAY)));

    const source = only({ M3U_URL: playlistUrl });
    expect(source.label).toBe('M3U playlist at dvr.example.com');
    const { channels, guideUrl } = await source.channels({ fetch });
    expect(channels).toHaveLength(6);
    expect((await source.guide(theDay, { fetch }, guideUrl)).programs).toHaveLength(9);
    expect(asked.at(-1)).toBe('http://dvr.example.com:8089/devices/ANY/guide/xmltv');

    expect(source.places).toEqual({ channels: 'http://dvr.example.com:8089', guide: 'http://dvr.example.com:8089' });
    // A link from .env is cut to its server: its path or query can hold a login.
    const iptv = only({ M3U_URL: 'http://iptv.example.com/get.php?username=made-up-user&password=made-up-pass&type=m3u_plus' });
    expect(iptv.places).toEqual({ channels: 'http://iptv.example.com', guide: 'http://iptv.example.com' });

    const own = only({ M3U_URL: playlistUrl, XMLTV_URL: 'https://guide.example.org/sunday.xml.gz' });
    expect(own.places.guide).toBe('https://guide.example.org');
    await own.guide(theDay, { fetch }, guideUrl);
    expect(asked.at(-1)).toBe('https://guide.example.org/sunday.xml.gz');

    const err = (await source.guide(theDay, { fetch }).catch((e: unknown) => e)) as GuideError;
    expect(err.message).toBe('it has no guide: the playlist names none, so set XMLTV_URL');
  });

  it('reads a guide the playlist names by a path on its own server, and only web links', async () => {
    const source = only({ M3U_URL: 'http://dvr.example.com:8089/devices/ANY/channels.m3u' });
    const { fetch, asked } = sourceFetch((url) =>
      url.pathname.endsWith('.m3u') ? new Response('#EXTM3U url-tvg="/devices/ANY/guide/xmltv"\n') : new Response(SUNDAY),
    );
    const { guideUrl } = await source.channels({ fetch });
    expect((await source.guide(theDay, { fetch }, guideUrl)).programs).toHaveLength(9);
    expect(asked.at(-1)).toBe('http://dvr.example.com:8089/devices/ANY/guide/xmltv');

    const err = (await source.guide(theDay, { fetch }, 'file:///etc/passwd').catch((e: unknown) => e)) as GuideError;
    expect(err.message).toBe("the guide its playlist names isn't an http or https link, so set XMLTV_URL");
    expect(asked).toHaveLength(2);
  });

  it('names settings that are missing a partner', () => {
    expect(guideSources(loadConfig({})).sources).toEqual([]);
    expect(guideSources(loadConfig({ XTREAM_USERNAME: 'u', XTREAM_PASSWORD: 'p' })).problems).toEqual(['XTREAM_SERVER is empty.']);
    expect(guideSources(loadConfig({ XMLTV_URL: 'http://dvr.example.com/guide.xml' })).problems).toEqual([
      'XMLTV_URL is set without M3U_URL, the playlist it goes with.',
    ]);
  });
});

describe('downloadText', () => {
  const options = (fetch: Fetch, more: { maxBytes?: number; timeoutMs?: number; signal?: AbortSignal } = {}) => ({
    fetch,
    maxBytes: 1_048_576,
    timeoutMs: 5_000,
    ...more,
  });
  const failure = (work: Promise<unknown>) => work.then(() => undefined, (err: unknown) => err as Error);
  const secret = 'http://iptv.example.com/xmltv.php?username=made-up-user&password=made-up-pass';

  it('stops at its size limit', async () => {
    const { fetch } = sourceFetch(() => new Response('x'.repeat(5000)));
    const err = await failure(downloadAll(secret, options(fetch, { maxBytes: 4096 })));
    expect(err).toBeInstanceOf(GuideError);
    expect(err!.message).toBe("it's bigger than 0 MB");
  });

  it('gives up after its time limit', async () => {
    const stalled: Fetch = (_input, init) =>
      new Promise((_resolve, reject) => init?.signal?.addEventListener('abort', () => reject(init.signal!.reason)));
    const err = await failure(downloadAll(secret, options(stalled, { timeoutMs: 50 })));
    expect(err!.message).toBe('it took longer than 0 seconds');
    expect((err as GuideError).reason).toBe('timeout');
  });

  it("says when the server's name isn't found, never the link", async () => {
    const { fetch } = sourceFetch(() => new TypeError('fetch failed', { cause: Object.assign(new Error(`getaddrinfo ENOTFOUND`), { code: 'ENOTFOUND' }) }));
    const err = await failure(downloadAll(secret, options(fetch)));
    expect(err!.message).toBe("its server's name wasn't found (ENOTFOUND)");
    expect(err!.message).not.toContain('made-up');
  });

  it("passes the caller's own stop through", async () => {
    const stop = new AbortController();
    stop.abort(new Error('stopped by the recorder'));
    const { fetch } = sourceFetch(() => new Response('never read'));
    const err = await failure(downloadAll(secret, options(fetch, { signal: stop.signal })));
    expect(err!.message).toBe('stopped by the recorder');
  });

  it('turns a gzip that won\'t unzip into a format problem', async () => {
    const broken = Buffer.concat([gzipSync(SUNDAY).subarray(0, 40), Buffer.from('not gzip at all')]);
    const { fetch } = sourceFetch(() => new Response(broken));
    const err = await failure(downloadAll(secret, options(fetch)));
    expect(err).toBeInstanceOf(GuideError);
    expect((err as GuideError).reason).toBe('format');
  });

  it('yields text as it arrives', async () => {
    const { fetch } = sourceFetch(() => new Response('line one\r\nline two\nlast'));
    const lines: string[] = [];
    for await (const l of linesOf(downloadText(secret, options(fetch)))) lines.push(l);
    expect(lines).toEqual(['line one', 'line two', 'last']);
  });
});
