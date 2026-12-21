import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { automapGuideIds, nameSimilarity, tidyChannelName } from '../src/epg/automap.js';
import { linesOf } from '../src/epg/download.js';
import { readM3u } from '../src/epg/m3u.js';
import type { GuideChannel } from '../src/epg/types.js';
import { readXmltv } from '../src/epg/xmltv.js';
import type { Game } from '../src/feed/types.js';
import { candidatesFor, matchChannels } from '../src/match/channels.js';

const fixture = (name: string) => readFileSync(new URL(`./fixtures/epg/${name}`, import.meta.url), 'utf8');
async function* once(text: string) {
  yield text;
}

const channel = (id: string, name: string, guideId?: string): GuideChannel => (guideId ? { id, name, guideId } : { id, name });

describe('tidyChannelName', () => {
  it('drops country tags, quality, brackets and punctuation', () => {
    expect(tidyChannelName('US: KBBB Sports 4 FHD')).toBe('kbbb sports 4');
    expect(tidyChannelName('USA | WAAA Hometown 2 HD')).toBe('waaa hometown 2');
    expect(tidyChannelName('Big Game Network USA (Backup)')).toBe('big game network usa');
    expect(tidyChannelName('NFL Red Zone 4K')).toBe('nfl red zone');
    expect(tidyChannelName('Sports & More')).toBe('sports and more');
    expect(tidyChannelName('UK - Sky Sports Main Event 1080p')).toBe('sky sports main event');
  });

  it("keeps a network's name that looks like a country tag", () => {
    expect(tidyChannelName('CBS: Hometown')).toBe('cbs hometown');
  });

  it('keeps the name when tidying would leave nothing', () => {
    expect(tidyChannelName('HD')).toBe('hd');
  });
});

describe('nameSimilarity', () => {
  it('is 1 for the same letters and drops with each difference', () => {
    expect(nameSimilarity('nfl redzone', 'nfl red zone')).toBe(1);
    expect(nameSimilarity('big game network usa', 'big game network')).toBeGreaterThan(0.85);
    expect(nameSimilarity('world football channel', 'world football')).toBeLessThan(0.85);
    expect(nameSimilarity('abc', 'xyz')).toBe(0);
  });
});

describe('automapGuideIds', () => {
  it('ties a real-shaped playlist without tvg-ids to its guide by name', async () => {
    const { channels } = await readM3u(linesOf(once(fixture('playlist-no-ids.m3u'))));
    const guide = await readXmltv(once(fixture('sunday.xml')), () => true);
    const { channels: mapped, tied } = automapGuideIds(channels, guide.channels);

    expect(tied).toEqual([
      { channelId: 'US: KBBB Sports 4 FHD', guideId: 'kbbb.example', by: 'name' },
      { channelId: 'WAAA.EXAMPLE', guideId: 'waaa.example', by: 'id-case' },
      { channelId: 'biggame.old', guideId: 'biggame.example', by: 'similar-name' },
      { channelId: 'NFL Red Zone 4K', guideId: 'redzone.example', by: 'name' },
    ]);
    // Hometown 3 isn't Hometown 2, and the West feed isn't the guide's Hometown News 24.
    expect(mapped.find((c) => c.name === 'WAAA Hometown 3 HD')?.guideId).toBeUndefined();
    expect(mapped.find((c) => c.name === 'Hometown News 24 West')?.guideId).toBeUndefined();
    expect(mapped.find((c) => c.name === 'US: KBBB Sports 4 FHD')).toMatchObject({ guideId: 'kbbb.example', guideIdBy: 'name' });
  });

  it("never changes a guide id the guide knows, even when the name says otherwise", () => {
    const channels = [channel('1', 'KBBB Sports 4', 'waaa.example')];
    const { channels: mapped, tied } = automapGuideIds(channels, [
      { id: 'kbbb.example', names: ['KBBB Sports 4'] },
      { id: 'waaa.example', names: ['WAAA Hometown 2'] },
    ]);
    expect(mapped).toEqual(channels);
    expect(tied).toEqual([]);
  });

  it('ties nothing when two guide channels share the name', () => {
    const { tied } = automapGuideIds(
      [channel('1', 'FOX HD')],
      [
        { id: 'fox.east', names: ['FOX'] },
        { id: 'fox.other', names: ['Fox'] },
      ],
    );
    expect(tied).toEqual([]);
  });

  it('ties nothing when two close names are about as close', () => {
    const { tied } = automapGuideIds(
      [channel('1', 'Big Game Networks')],
      [
        { id: 'a', names: ['Big Game Network'] },
        { id: 'b', names: ['Big Game Networks X'] },
      ],
    );
    expect(tied).toEqual([]);
  });

  it('keeps numbers apart: FOX 5 is not FOX 9', () => {
    const { tied } = automapGuideIds([channel('1', 'FOX 5 New York')], [{ id: 'kmsp', names: ['FOX 9 New York'] }]);
    expect(tied).toEqual([]);
  });

  it('ties a close name of another length, and leaves one too short to be close', () => {
    const guide = [
      { id: 'main', names: ['Hometown Sports Networks'] },
      { id: 'short', names: ['Hometown'] },
      { id: 'other-number', names: ['Hometown Sports Network 2'] },
    ];
    const { tied } = automapGuideIds([channel('a', 'US: Hometown Sports Network HD'), channel('b', 'Home')], guide);
    expect(tied).toEqual([{ channelId: 'a', guideId: 'main', by: 'similar-name' }]);
  });

  it('does nothing without a guide', () => {
    const channels = [channel('1', 'KBBB Sports 4')];
    expect(automapGuideIds(channels, [])).toEqual({ channels, tied: [] });
  });
});

describe('matching with automapped channels', () => {
  const game: Game = {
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

  it('finds a game on a channel the playlist gave no tvg-id, which it could not before', async () => {
    const { channels } = await readM3u(linesOf(once(fixture('playlist-no-ids.m3u'))));
    const guide = await readXmltv(once(fixture('sunday.xml')), () => true);
    const before = { sourceId: 'xtream', priority: 1, channels, programs: guide.programs };
    expect(matchChannels([game], [before])).toEqual([]);

    const after = { ...before, channels: automapGuideIds(channels, guide.channels).channels };
    expect(matchChannels([game], [after])).toEqual([
      { gameId: 'g1', sourceId: 'xtream', channelId: 'US: KBBB Sports 4 FHD', channelNumber: 104, channelName: 'US: KBBB Sports 4 FHD', confidence: 0.67, isManual: false, quality: 'hd' },
    ]);
    expect(candidatesFor(game, [after])[0]?.reasons).toContain('tied to the guide by its name');
  });
});
