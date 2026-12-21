import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { dateAndTime, dayAndTime } from '../src/cli/common.js';
import { loadConfig } from '../src/config.js';
import type { Section } from '../src/setup/check.js';
import { guideSection, NO_SOURCES } from '../src/setup/guides.js';
import type { Fetch } from '../src/yahoo/oauth.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
const SUNDAY = fixture('sunday.xml');
const PLAYLIST = fixture('playlist.m3u');
/** Noon UTC on Sunday 20 December 2026. */
const NOON = Date.parse('2026-12-20T12:00:00Z');
const at = (iso: string) => dayAndTime(Date.parse(iso));
const to = (iso: string) => dateAndTime(Date.parse(iso));

const PLAYLIST_URL = 'http://dvr.example.com:8089/devices/ANY/channels.m3u';
const XTREAM = { XTREAM_SERVER: 'iptv.example.com:8080', XTREAM_USERNAME: 'made-up-user', XTREAM_PASSWORD: 'made-up-pass' };
const DVR = 'M3U playlist at dvr.example.com';
const IPTV = 'Xtream at iptv.example.com';

type Answer = Response | Error;

/** A fetch that answers by address: the playlist, the guide it names, and an Xtream server's reads. */
function sources(overrides: { playlist?: () => Answer; guide?: () => Answer; account?: () => Answer; streams?: () => Answer } = {}): Fetch {
  return async (input) => {
    const url = new URL(String(input));
    const action = url.searchParams.get('action');
    const answer =
      url.pathname.endsWith('.m3u')
        ? (overrides.playlist?.() ?? new Response(PLAYLIST))
        : url.pathname === '/xmltv.php' || url.pathname.includes('guide')
          ? (overrides.guide?.() ?? new Response(SUNDAY))
          : action === 'get_live_categories'
            ? new Response(fixture('xtream-live-categories.json'))
            : action === 'get_live_streams'
              ? (overrides.streams?.() ?? new Response(fixture('xtream-live-streams.json')))
              : (overrides.account?.() ?? new Response(fixture('xtream-account-active.json')));
    if (answer instanceof Error) throw answer;
    return answer;
  };
}

const check = (env: Record<string, string>, fetch: Fetch = sources()) => guideSection(loadConfig(env), { fetch, now: NOON });
const texts = (section: Section) => section.findings.map((f) => `${f.mark} ${f.text}`);

describe('the Guides check', () => {
  it('notes when .env sets no sources', async () => {
    expect(await check({})).toEqual({ title: 'Guides', findings: [{ mark: 'note', text: NO_SOURCES }] });
  });

  it("reads a playlist and the guide it names, and shows the week's NFL listings", async () => {
    const section = await check({ M3U_URL: PLAYLIST_URL });
    expect(texts(section)).toEqual([
      `ok ${DVR}: 6 live channels in 3 groups.`,
      `ok ${DVR}: its guide lists 15 programs, to ${to('2026-12-22T04:15:00Z')}; 10 about the NFL in the next 7 days, such as:`,
      `note ${DVR}: 1 of those is on a guide channel missing from the channel list (no channel has its tvg-id or its name).`,
      `note ${DVR}: 2 programs in its guide couldn't be read (no start time or title), and were left out.`,
      `note ${DVR}: 4 mistakes in its guide's XML, such as bare & signs, were read past.`,
    ]);
    // Earliest first, named as the channel list names them, or else as the guide does.
    expect(section.findings[1]!.detail).toEqual([
      `${at('2026-12-20T15:00:00Z')}  World Football Channel  Premier League Football`,
      `${at('2026-12-20T16:00:00Z')}  KBBB Sports 4  The Pregame Hour`,
      `${at('2026-12-20T18:00:00Z')}  KBBB Sports 4  NFL Football: Buffalo Bills at New York Jets`,
      `${at('2026-12-20T18:00:00Z')}  WAAA Hometown 2  NFL Football: Bengals at Steelers`,
      `${at('2026-12-20T18:00:00Z')}  Big Game Network HD  Sunday Whip-Around`,
    ]);
  });

  it('checks an Xtream login first, and stops there when it is turned down', async () => {
    const section = await check(XTREAM);
    expect(texts(section).slice(0, 4)).toEqual([
      `ok ${IPTV}: the login works (2 streams at a time).`,
      `ok ${IPTV}: 3 live channels in 2 groups.`,
      `ok ${IPTV}: its guide lists 15 programs, to ${to('2026-12-22T04:15:00Z')}; 10 about the NFL in the next 7 days, such as:`,
      `note ${IPTV}: 10 of those are on guide channels missing from the channel list (no channel has its tvg-id or its name).`,
    ]);

    const refused = await check(XTREAM, sources({ account: () => new Response(fixture('xtream-account-rejected.json')) }));
    expect(texts(refused)).toEqual([`problem ${IPTV}: it turned the username and password down.`]);
    const expired = await check(XTREAM, sources({ account: () => new Response(fixture('xtream-account-expired.json')) }));
    expect(texts(expired)).toEqual([`problem ${IPTV}: it says the account is expired.`]);
  });

  it('says what failed, never the link or the login', async () => {
    const notFound = await check({ M3U_URL: PLAYLIST_URL }, sources({ playlist: () => new Response('no such playlist', { status: 404 }) }));
    expect(texts(notFound)).toEqual([
      `problem ${DVR}: its channel list couldn't be read: it answered HTTP 404.`,
      `note ${DVR}: its guide's address is in the playlist, so the guide wasn't read either.`,
    ]);

    // With its own guide address, the guide is read even so.
    const ownGuide = await check(
      { M3U_URL: PLAYLIST_URL, XMLTV_URL: 'http://dvr.example.com:8089/devices/ANY/guide/xmltv' },
      sources({ playlist: () => new Response('', { status: 404 }) }),
    );
    expect(texts(ownGuide)[1]).toMatch(/^ok .*its guide lists 15 programs/);

    const noServer = Object.assign(new TypeError('fetch failed'), { cause: Object.assign(new Error('getaddrinfo ENOTFOUND'), { code: 'ENOTFOUND' }) });
    const unreachable = await check(XTREAM, sources({ account: () => noServer }));
    expect(texts(unreachable)).toEqual([`problem ${IPTV}: its account couldn't be checked: its server's name wasn't found (ENOTFOUND).`]);

    const guideDown = await check(XTREAM, sources({ guide: () => new Response('', { status: 500 }) }));
    expect(texts(guideDown).at(-1)).toBe(`problem ${IPTV}: its guide couldn't be read: it answered HTTP 500.`);

    const turnedDown = await check(XTREAM, sources({ streams: () => new Response('{"user_info":{"auth":0}}') }));
    expect(texts(turnedDown)[1]).toBe(
      `problem ${IPTV}: its channel list couldn't be read: its channel list wasn't a list, which happens when it turns the login down.`,
    );

    for (const section of [notFound, ownGuide, unreachable, guideDown, turnedDown]) {
      expect(JSON.stringify(section)).not.toMatch(/made-up|channels\.m3u|xmltv\.php|player_api/);
    }
  });

  it("names a playlist, guide or channel list that's empty or has nothing about the NFL", async () => {
    const empty = await check({ M3U_URL: PLAYLIST_URL }, sources({ playlist: () => new Response('#EXTM3U\n') }));
    expect(texts(empty)).toEqual([
      `problem ${DVR}: its channel list has no live channels.`,
      `problem ${DVR}: its guide couldn't be read: it has no guide: the playlist names none, so set XMLTV_URL.`,
    ]);

    const noPrograms = await check(XTREAM, sources({ guide: () => new Response('<tv></tv>') }));
    expect(texts(noPrograms).at(-1)).toBe(`problem ${IPTV}: its guide has no programs in it.`);

    const news =
      '<tv><programme channel="news.example" start="20261220180000 +0000" stop="20261220190000 +0000"><title>Hometown News</title></programme></tv>';
    const noNfl = await check(XTREAM, sources({ guide: () => new Response(news) }));
    expect(texts(noNfl).at(-1)).toBe(`note ${IPTV}: its guide lists 1 program, to ${to('2026-12-20T19:00:00Z')}, and none about the NFL in the next 7 days.`);
  });

  it('says when the whole guide is over, as when it has stopped updating', async () => {
    const later = await guideSection(loadConfig(XTREAM), { fetch: sources(), now: Date.parse('2026-12-23T12:00:00Z') });
    expect(texts(later).at(-1)).toBe(`problem ${IPTV}: its guide lists 15 programs, to ${to('2026-12-22T04:15:00Z')}, all over already: it may have stopped updating.`);
  });

  it("says when no channel points to the guide or shares a name with it, since that's how programs are tied to channels", async () => {
    const playlist = '#EXTM3U url-tvg="http://dvr.example.com:8089/devices/ANY/guide/xmltv"\n#EXTINF:-1,Weather Now\nhttp://dvr.example.com/9.1\n';
    const section = await check({ M3U_URL: PLAYLIST_URL }, sources({ playlist: () => new Response(playlist) }));
    expect(texts(section)).toContain(
      `note ${DVR}: none of its channels names its guide channel (tvg-id), and none could be tied to it by name, so programs can't be tied to channels.`,
    );
  });

  it('says how many channels without a tvg-id were tied to the guide by name', async () => {
    const playlist = '#EXTM3U url-tvg="http://dvr.example.com:8089/devices/ANY/guide/xmltv"\n#EXTINF:-1,US: KBBB Sports 4 HD\nhttp://dvr.example.com/4.1\n';
    const section = await check({ M3U_URL: PLAYLIST_URL }, sources({ playlist: () => new Response(playlist) }));
    expect(texts(section)).toContain(`ok ${DVR}: 1 channel without a matching tvg-id was tied to its guide by name.`);
  });

  it("says when a source's guide is moved by its .env offset", async () => {
    const section = await check({ M3U_URL: PLAYLIST_URL, M3U_GUIDE_OFFSET_HOURS: '-1.25' });
    expect(texts(section)).toContain(`note ${DVR}: its guide's times are moved 1 hour 15 minutes earlier by its .env offset.`);
  });

  it('prints names and titles without control characters', async () => {
    const guide =
      '<tv><channel id="a"><display-name>Sneaky\u001b[2J Channel</display-name></channel>' +
      '<programme channel="a" start="20261220180000 +0000"><title>NFL Football‮</title><sub-title>Bills\u0007 at Jets</sub-title></programme></tv>';
    const section = await check(XTREAM, sources({ guide: () => new Response(guide) }));
    expect(section.findings[2]!.detail).toEqual([`${at('2026-12-20T18:00:00Z')}  Sneaky[2J Channel  NFL Football: Bills at Jets`]);
  });
});
