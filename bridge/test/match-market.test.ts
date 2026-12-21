import { describe, expect, it } from 'vitest';
import { ConfigError, loadConfig } from '../src/config.js';
import type { GuideChannel, GuideProgram } from '../src/epg/types.js';
import type { Game } from '../src/feed/types.js';
import { candidatesFor, matchChannels, type SourceGuide } from '../src/match/channels.js';
import { homeMarket, homeMarketProblem } from '../src/match/market.js';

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
const program: GuideProgram = { channel: 'cbs', start: '2026-12-20T18:00:00.000Z', stop: '2026-12-20T21:15:00.000Z', title: 'NFL Football', subTitle: 'Bills at Jets', categories: ['Football'] };
const ch = (id: string, name: string, group?: string): GuideChannel => ({ id, name, guideId: 'cbs', ...(group ? { group } : {}) });
/** The same CBS broadcast on four cities' stations, as an IPTV provider lists it. */
const iptv: SourceGuide = {
  sourceId: 'xtream',
  priority: 1,
  channels: [ch('1', 'US: CBS 3 Philadelphia (KYW) FHD'), ch('2', 'US: CBS 4 Boston (WBZ) 4K'), ch('3', 'US: CBS 2 (WCBS) HD'), ch('4', 'US: CBS Buffalo (WIVB) HD'), ch('5', 'CBS HD', 'USA | New York Locals')],
  programs: [program],
};

describe('homeMarket', () => {
  it('knows the New York tri-state area by its places and call signs', () => {
    const ny = homeMarket('new-york')!;
    expect(ny.label).toBe('New York');
    for (const name of ['US: CBS 2 (WCBS) HD', 'FOX 5 New York', 'USA | NBC 4 NY', 'WNBC-TV', 'ABC 7 NYC', 'SNY HD', 'YES Network']) expect(ny.test(name), name).toBe(true);
    for (const name of ['US: CBS 3 Philadelphia (KYW)', 'Sunny TV', 'CNY News', 'FOX 61 Hartford', 'yes please', 'Albany WNYT']) expect(ny.test(name), name).toBe(false);
  });

  it('is New York when .env leaves it empty, and nothing for none', () => {
    expect(homeMarket(undefined)?.label).toBe('New York');
    expect(homeMarket('none')).toBeUndefined();
    expect(homeMarket('NONE')).toBeUndefined();
  });

  it('takes your own places and call signs, call signs in capitals only', () => {
    const hartford = homeMarket('Hartford, WFSB, WTNH')!;
    expect(hartford.label).toBe('Hartford, WFSB, WTNH');
    expect(hartford.test('CBS 3 hartford')).toBe(true);
    expect(hartford.test('WTNH News 8')).toBe(true);
    expect(hartford.test('wtnh')).toBe(false);
  });

  it('says what is wrong with a value, and the config turns it down', () => {
    expect(homeMarketProblem('new-york')).toBeUndefined();
    expect(homeMarketProblem('Hartford, WFSB')).toBeUndefined();
    expect(homeMarketProblem('Hartford,,WFSB')).toBe('has an empty word between commas');
    expect(() => loadConfig({ HOME_MARKET: 'Hartford,,WFSB' })).toThrow(ConfigError);
    expect(loadConfig({ HOME_MARKET: 'none' }).guides.homeMarket).toBe('none');
  });
});

describe('the home market in matching', () => {
  it("puts the home market's stations first within a source, then by quality", () => {
    const names = (home: ReturnType<typeof homeMarket>) => matchChannels([BUF_NYJ], [iptv], [], home).map((m) => m.channelName);
    expect(names(homeMarket('new-york'))).toEqual(['CBS HD', 'US: CBS 2 (WCBS) HD', 'US: CBS 4 Boston (WBZ) 4K', 'US: CBS 3 Philadelphia (KYW) FHD', 'US: CBS Buffalo (WIVB) HD']);
    // Without a market, quality alone.
    expect(names(undefined)[0]).toBe('US: CBS 4 Boston (WBZ) 4K');
    expect(candidatesFor(BUF_NYJ, [iptv], homeMarket('new-york'))[0]!.reasons).toContain('your home market (New York)');
  });

  it('never puts a home station ahead of a higher-priority source', () => {
    const dvr: SourceGuide = { sourceId: 'm3u', priority: 1, channels: [ch('9', 'KBBB Sports 4')], programs: [program] };
    const second = { ...iptv, priority: 2 };
    expect(matchChannels([BUF_NYJ], [dvr, second], [], homeMarket('new-york'))[0]!.channelName).toBe('KBBB Sports 4');
  });
});
