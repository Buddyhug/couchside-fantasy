import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { loadConfig } from '../src/config.js';
import { guideSources, type GuideSource } from '../src/epg/sources.js';
import type { Game } from '../src/feed/types.js';
import { guideSourceInfo, nextReadAt, recordGuides, type GuideRead, type RecordedChannels, type RecordedPrograms } from '../src/replay/guide-recorder.js';
import { isAnswer, type RecordedAnswer, type RecordingEntry } from '../src/replay/recording.js';
import type { Fetch } from '../src/yahoo/oauth.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
const SUNDAY = fixture('sunday.xml');
const PLAYLIST = fixture('playlist.m3u');
const PLAYLIST_URL = 'http://dvr.example.com:8089/devices/ANY/channels.m3u';
const XTREAM = { XTREAM_SERVER: 'iptv.example.com:8080', XTREAM_USERNAME: 'made-up-user', XTREAM_PASSWORD: 'made-up-pass' };

type Answer = Response | Error | Promise<Response>;

function sources(env: Record<string, string>): GuideSource[] {
  const { sources: found, problems } = guideSources(loadConfig(env));
  expect(problems).toEqual([]);
  return found;
}

/** Answers by address, like the playlist, its guide and an Xtream server would. */
function fetchFrom(answers: { playlist?: () => Answer; guide?: (signal?: AbortSignal) => Answer; streams?: () => Answer } = {}): Fetch {
  return async (input, init) => {
    const url = new URL(String(input));
    const action = url.searchParams.get('action');
    let answer: Answer;
    if (url.pathname.endsWith('.m3u')) answer = answers.playlist?.() ?? new Response(PLAYLIST);
    else if (url.pathname === '/xmltv.php' || url.pathname.includes('guide')) answer = answers.guide?.(init?.signal ?? undefined) ?? new Response(SUNDAY);
    else if (action === 'get_live_categories') answer = new Response(fixture('xtream-live-categories.json'));
    else answer = answers.streams?.() ?? new Response(fixture('xtream-live-streams.json'));
    const resolved = await answer;
    if (resolved instanceof Error) throw resolved;
    return resolved;
  };
}

/** A clock that moves only when the recorder sleeps, and ends the day at `end`. */
function day(start: string, end: string) {
  const controller = new AbortController();
  const endAt = Date.parse(end);
  let clock = Date.parse(start);
  return {
    signal: controller.signal,
    stop: () => controller.abort(),
    now: () => clock,
    sleep: async (ms: number, signal?: AbortSignal) => {
      if (signal?.aborted) throw new Error('stopped');
      clock += ms;
      if (clock >= endAt) {
        controller.abort();
        throw new Error('stopped');
      }
    },
  };
}

/** Sunday's kickoffs, ET: two at 1:00, then 4:05, 4:25 and the night game at 8:20. */
const KICKOFFS = ['2026-12-20T18:00:00Z', '2026-12-20T18:00:00Z', '2026-12-20T21:05:00Z', '2026-12-20T21:25:00Z', '2026-12-21T01:20:00Z'];
function sunday(now: () => number): () => Game[] {
  return () =>
    KICKOFFS.map((kickoff, i) => ({
      id: String(i),
      week: 16,
      kickoff,
      home: { abbr: 'NYJ', name: 'Jets' },
      away: { abbr: 'BUF', name: 'Bills' },
      status: now() < Date.parse(kickoff) ? 'pre' : 'live',
      redZone: false,
      homeScore: 0,
      awayScore: 0,
    }));
}

async function record(found: GuideSource[], fetch: Fetch, clock: ReturnType<typeof day>, games: () => Game[] | undefined = sunday(clock.now)) {
  const entries: RecordingEntry[] = [];
  const reads: GuideRead[] = [];
  const result = await recordGuides({
    write: async (entry) => {
      entries.push(entry);
    },
    sources: found,
    games,
    fetch,
    signal: clock.signal,
    now: clock.now,
    sleep: clock.sleep,
    onRead: (read) => reads.push(read),
  });
  return { entries, reads, result };
}

const iso = (ms: number) => new Date(ms).toISOString();
const answers = (entries: RecordingEntry[]) => entries.filter(isAnswer) as RecordedAnswer[];

describe('recordGuides', () => {
  it('reads when it starts, then 30 minutes before each kickoff, at least an hour apart', async () => {
    const clock = day('2026-12-20T13:00:00Z', '2026-12-21T05:00:00Z');
    const { entries, reads, result } = await record(sources({ M3U_URL: PLAYLIST_URL }), fetchFrom(), clock);

    // 8:00 AM ET, then before 1:00, 4:05 (4:25 is too soon after) and the night game.
    expect(reads.map((r) => iso(r.at))).toEqual(['2026-12-20T13:00:00.000Z', '2026-12-20T17:30:00.000Z', '2026-12-20T20:35:00.000Z', '2026-12-21T00:50:00.000Z']);
    expect(reads.map((r) => r.programs)).toEqual([9, 9, 7, 3]);
    // The channel list never changed, nor the programs between the first two reads.
    expect(reads.map((r) => r.changed)).toEqual([true, false, true, true]);
    expect(answers(entries).map((e) => `${e.t} ${e.source}`)).toEqual([
      '2026-12-20T13:00:00.000Z guide:m3u:channels',
      '2026-12-20T13:00:00.000Z guide:m3u:programs',
      '2026-12-20T20:35:00.000Z guide:m3u:programs',
      '2026-12-21T00:50:00.000Z guide:m3u:programs',
    ]);
    expect(result).toEqual({ reads: 4, recorded: 4, failures: 0 });
  });

  it('writes what matching needs, never a link or a login', async () => {
    // An IPTV playlist names a guide whose address holds the login.
    const playlist = PLAYLIST.replace(
      'url-tvg="http://dvr.example.com:8089/devices/ANY/guide/xmltv"',
      'url-tvg="http://iptv.example.com/xmltv.php?username=made-up-user&password=made-up-pass"',
    );
    const found = sources({ ...XTREAM, M3U_URL: PLAYLIST_URL });
    const clock = day('2026-12-20T13:00:00Z', '2026-12-20T13:01:00Z');
    const { entries, result } = await record(found, fetchFrom({ playlist: () => new Response(playlist) }), clock);

    expect(entries.map((e) => e.source)).toEqual(['guide:xtream:channels', 'guide:xtream:programs', 'guide:m3u:channels', 'guide:m3u:programs']);
    const [xtreamChannels, , m3uChannels, m3uPrograms] = answers(entries);
    expect(xtreamChannels!.body).toEqual({
      channels: [
        { id: '101', name: 'Example Sports 1', number: '1', group: 'Sports', guideId: 'sports1.example' },
        { id: '102', name: 'Example Sports 2', number: '2', group: 'Sports' },
        { id: '201', name: 'Example News', group: 'News', guideId: 'news.example' },
      ],
      skipped: 1,
    } satisfies RecordedChannels);
    expect(Object.keys(m3uChannels!.body as object)).toEqual(['channels', 'skipped']);
    const programs = m3uPrograms!.body as RecordedPrograms;
    expect(programs.window).toEqual({ from: '2026-12-20T12:00:00.000Z', to: '2026-12-21T05:00:00.000Z' });
    expect(programs.programs.map((p) => p.subTitle ?? p.title)).toContain('Buffalo Bills at New York Jets');
    expect(programs).toMatchObject({ seen: 15, unreadable: 2, xmlErrors: 4, until: '2026-12-22T04:15:00.000Z' });
    expect(result).toEqual({ reads: 1, recorded: 4, failures: 0 });

    const written = JSON.stringify(entries);
    expect(written).not.toMatch(/made-up|xmltv\.php|player_api|m3u8|http/);
    expect(guideSourceInfo(found)).toEqual([
      { id: 'guide:xtream:channels', url: 'http://iptv.example.com:8080/player_api.php' },
      { id: 'guide:xtream:programs', url: 'http://iptv.example.com:8080/xmltv.php' },
      { id: 'guide:m3u:channels', url: 'http://dvr.example.com:8089' },
      { id: 'guide:m3u:programs', url: 'http://dvr.example.com:8089' },
    ]);
  });

  it('writes what failed, without the address, and carries on with the next read', async () => {
    const found = sources({ ...XTREAM, M3U_URL: PLAYLIST_URL });
    const clock = day('2026-12-20T13:00:00Z', '2026-12-20T13:01:00Z');
    const fetch = fetchFrom({
      playlist: () => new Response('Forbidden', { status: 403 }),
      guide: () => new Response('', { status: 500 }),
    });
    const { entries, reads, result } = await record(found, fetch, clock);

    expect(entries.map((e) => (isAnswer(e) ? `answer ${e.source}` : `failure ${e.source}: ${e.error} (${e.status ?? '-'})`))).toEqual([
      'answer guide:xtream:channels',
      'failure guide:xtream:programs: it answered HTTP 500 (500)',
      'failure guide:m3u:channels: it answered HTTP 403 (403)',
      "failure guide:m3u:programs: its address is in the playlist, which couldn't be read (-)",
    ]);
    expect(reads.map((r) => r.errors)).toEqual([
      ["its guide couldn't be read: it answered HTTP 500"],
      ["its channel list couldn't be read: it answered HTTP 403", "its guide couldn't be read: its address is in the playlist, which couldn't be read"],
    ]);
    expect(result).toEqual({ reads: 1, recorded: 1, failures: 3 });
  });

  it('stops a read in flight when the day ends, writing nothing for it', async () => {
    const clock = day('2026-12-20T13:00:00Z', '2026-12-21T05:00:00Z');
    let asked!: () => void;
    const guideAsked = new Promise<void>((resolve) => (asked = resolve));
    const stalled = (signal?: AbortSignal) =>
      new Promise<Response>((_resolve, reject) => {
        asked();
        signal?.addEventListener('abort', () => reject(signal.reason));
      });
    const running = record(sources({ M3U_URL: PLAYLIST_URL }), fetchFrom({ guide: stalled }), clock);
    await guideAsked;
    clock.stop();
    const { entries, reads, result } = await running;
    expect(entries.map((e) => e.source)).toEqual(['guide:m3u:channels']);
    expect(reads).toEqual([]);
    expect(result).toEqual({ reads: 1, recorded: 1, failures: 0 });
  });
});

describe('nextReadAt', () => {
  const game = (kickoff: string, status: Game['status'] = 'pre'): Game => ({
    id: kickoff,
    week: 16,
    kickoff,
    home: { abbr: 'NYJ', name: 'Jets' },
    away: { abbr: 'BUF', name: 'Bills' },
    status,
    redZone: false,
    homeScore: 0,
    awayScore: 0,
  });
  const read = Date.parse('2026-12-20T17:00:00Z');

  it('picks the first kickoff whose read comes an hour or more after the last', () => {
    expect(nextReadAt([game('2026-12-20T18:00:00Z'), game('2026-12-20T18:30:00Z'), game('2026-12-20T21:05:00Z')], read)).toBe(
      Date.parse('2026-12-20T18:00:00Z'),
    );
    expect(nextReadAt([game('2026-12-20T18:29:00Z'), game('2026-12-20T21:05:00Z')], read)).toBe(Date.parse('2026-12-20T20:35:00Z'));
  });

  it('leaves out games under way or over, and has nothing when none is left', () => {
    expect(nextReadAt([game('2026-12-20T21:05:00Z', 'live'), game('2026-12-20T21:25:00Z', 'final')], read)).toBeUndefined();
    expect(nextReadAt([], read)).toBeUndefined();
    expect(nextReadAt(undefined, read)).toBeUndefined();
  });
});
