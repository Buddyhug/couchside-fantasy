import { readFileSync, writeFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { aboutSports } from '../src/epg/sports.js';
import type { GuideChannel, GuideProgram } from '../src/epg/types.js';
import type { Game } from '../src/feed/types.js';
import { matchChannels, type ChannelMatch, type SourceGuide } from '../src/match/channels.js';
import { aboutTheNfl } from '../src/epg/nfl.js';
import { homeMarket } from '../src/match/market.js';
import { bareName, matchSportsGames, sportsCandidatesFor } from '../src/match/sports.js';
import { SportsBoard } from '../src/sports/board.js';
import { normalizeSportsScoreboard } from '../src/sports/espn.js';
import type { SportsLeagueId } from '../src/sports/leagues.js';
import type { SportsGame } from '../src/sports/types.js';
import { sportsMessage } from '../src/ws/messages.js';

/** Real games from ESPN on Dec 21 2026 (test/fixtures/sports/README.md); channels and guides below are made up. */
function games(file: string, league: SportsLeagueId): SportsGame[] {
  return normalizeSportsScoreboard(JSON.parse(readFileSync(new URL(`./fixtures/sports/${file}`, import.meta.url), 'utf8')), league).games;
}
const NBA = games('nba-2026-12-21.json', 'nba');
const NHL = games('nhl-2026-12-21.json', 'nhl');
const NCAAF = games('ncaaf-2026-12-21.json', 'ncaaf');
const byId = (list: SportsGame[], id: string) => {
  const game = list.find((g) => g.id === id);
  if (!game) throw new Error(`no game ${id}`);
  return game;
};
/** Knicks @ Cavaliers, 7:00 PM ET (00:00 UTC), national on NBCSN. */
const NYK_CLE = byId(NBA, '401910160');
/** Trail Blazers @ Nets, 7:30 PM ET, Nets' local channel "DAZN (YES)". */
const POR_BKN = byId(NBA, '401910162');
/** Capitals @ Maple Leafs, 2:00 PM ET (19:00 UTC), on ESPN+, NHL Net and MNMT (marked "home" in ESPN's answer). */
const WSH_TOR = byId(NHL, '401892978');

const NEW_YORK = homeMarket('new-york');

const channel = (id: string, name: string, more: Partial<GuideChannel> = {}): GuideChannel => ({ id, name, guideId: `g.${id}`, ...more });
const program = (on: string, title: string, start: string, hours: number, more: Partial<GuideProgram> = {}): GuideProgram => ({
  channel: `g.${on}`,
  start,
  stop: new Date(Date.parse(start) + hours * 3_600_000).toISOString(),
  title,
  ...more,
});
const guide = (channels: GuideChannel[], programs: GuideProgram[], sourceId = 'iptv', priority = 1): SourceGuide => ({ sourceId, priority, channels, programs });
const names = (matches: ChannelMatch[], gameId?: string) => matches.filter((m) => !gameId || m.gameId === gameId).map((m) => m.channelName);
const TIP = '2026-12-22T00:00:00.000Z';

describe('Sports tab channel matching: listings', () => {
  it("matches a real NBA game to a channel whose guide lists it, and says the sport's category counts", () => {
    const g = guide(
      [channel('a', 'US: MSG HD', { group: 'USA | Sports' }), channel('b', 'US: Cooking HD')],
      [
        program('a', 'NBA Basketball', TIP, 2.5, { subTitle: 'New York Knicks at Cleveland Cavaliers', categories: ['Basketball'] }),
        program('b', 'Knicks and Cavaliers fans cook', TIP, 1),
      ],
    );
    expect(matchSportsGames([NYK_CLE], [g])).toEqual([
      { gameId: '401910160', sourceId: 'iptv', channelId: 'a', channelName: 'US: MSG HD', confidence: 0.83, isManual: false, quality: 'hd' },
    ]);
    const [best] = sportsCandidatesFor(NYK_CLE, [g]);
    expect(best!.reasons).toEqual(['both teams in the title', "the sport's category", 'a sports group']);
  });

  it('needs the sport said somewhere: two team names alone could be another sport', () => {
    const g = guide([channel('a', 'Local 9')], [program('a', 'Knicks at Cavaliers', TIP, 2.5)]);
    expect(matchSportsGames([NYK_CLE], [g])).toEqual([]);
    const said = guide([channel('a', 'Local 9')], [program('a', 'Knicks at Cavaliers', TIP, 2.5, { desc: 'NBA regular season.' })]);
    expect(names(matchSportsGames([NYK_CLE], [said]))).toEqual(['Local 9']);
  });

  it('turns down pregame shows, replays and another level of the sport', () => {
    const g = guide(
      [channel('a', 'One'), channel('b', 'Two'), channel('c', 'Three')],
      [
        program('a', 'NBA Pregame', TIP, 0.5, { subTitle: 'Knicks at Cavaliers' }),
        program('b', 'Classic NBA: Knicks at Cavaliers', TIP, 2),
        program('c', 'College Basketball', TIP, 2, { subTitle: 'Cleveland State at New York Tech' }),
      ],
    );
    expect(matchSportsGames([NYK_CLE], [g])).toEqual([]);
  });

  it('leaves out programs outside the game\'s window, and finished or postponed games', () => {
    const g = guide([channel('a', 'One')], [program('a', 'NBA Basketball', '2026-12-21T17:00:00.000Z', 2, { subTitle: 'Knicks at Cavaliers' })]);
    expect(matchSportsGames([NYK_CLE], [g])).toEqual([]);
    const on = guide([channel('a', 'One')], [program('a', 'NBA Basketball', TIP, 2.5, { subTitle: 'Knicks at Cavaliers' })]);
    expect(matchSportsGames([{ ...NYK_CLE, status: 'final' }], [on])).toEqual([]);
    expect(matchSportsGames([{ ...NYK_CLE, status: 'postponed' }], [on])).toEqual([]);
  });

  it("doesn't let a club name everyone shares settle which team it is", () => {
    const united = (abbr: string, displayName: string, location?: string) => ({ id: abbr, abbr, name: 'United', displayName, location, score: 0 });
    const soccer: SportsGame = {
      id: 'epl1',
      league: 'epl',
      start: '2026-12-21T15:00:00.000Z',
      status: 'pre',
      detail: '10:00 AM EST',
      home: united('NEW', 'Newcastle United'),
      away: united('WHU', 'West Ham United'),
      broadcasts: [],
    };
    const g = guide(
      [channel('a', 'One'), channel('b', 'Two')],
      [
        program('a', 'Premier League', '2026-12-21T15:00:00.000Z', 2, { subTitle: 'Manchester United vs. Leeds United' }),
        program('b', 'Premier League', '2026-12-21T15:00:00.000Z', 2, { subTitle: 'West Ham United vs. Newcastle United' }),
      ],
    );
    expect(names(matchSportsGames([soccer], [g]))).toEqual(['Two']);
  });
});

describe('Sports tab channel matching: event channels', () => {
  it('matches a channel named for the game when its time agrees, in a sports group or with the sport in its name', () => {
    const g = guide(
      [
        channel('e1', 'NBA 04: Knicks @ Cavaliers 7:00 PM ET', { group: 'NBA Events', guideId: undefined }),
        channel('e2', 'NBA 05: Knicks @ Cavaliers 1:00 PM ET', { group: 'NBA Events', guideId: undefined }),
        channel('e3', 'Knicks @ Cavaliers', { group: 'Movies', guideId: undefined }),
      ],
      [],
    );
    expect(names(matchSportsGames([NYK_CLE], [g]))).toEqual(['NBA 04: Knicks @ Cavaliers 7:00 PM ET']);
  });
});

describe('Sports tab channel matching: networks', () => {
  it("matches ESPN's network by the channel's name when nothing better is listed, after listings and with low confidence", () => {
    const g = guide(
      [channel('n', 'US: NBCSN HD'), channel('l', 'Sports 7'), channel('x', 'US: NBC Sports Boston')],
      [program('l', 'NBA Basketball', TIP, 2.5, { subTitle: 'Knicks at Cavaliers' })],
    );
    const matches = matchSportsGames([NYK_CLE], [g]);
    expect(matches.map((m) => [m.channelName, m.confidence])).toEqual([
      ['Sports 7', 0.5],
      ['US: NBCSN HD', 0.35],
    ]);
    expect(sportsCandidatesFor(NYK_CLE, [g])[1]!.reasons).toEqual(['ESPN lists it on NBCSN']);
  });

  it("skips a network channel whose own listing says something else is on", () => {
    const g = guide([channel('n', 'NBC Sports Network')], [program('n', 'Premier League Darts', TIP, 3)]);
    expect(matchSportsGames([NYK_CLE], [g])).toEqual([]);
    const listsIt = guide([channel('n', 'NBC Sports Network')], [program('n', 'NBA Basketball', TIP, 2.5, { subTitle: 'Knicks at Cavaliers' })]);
    expect(matchSportsGames([NYK_CLE], [listsIt]).map((m) => m.confidence)).toEqual([0.5]);
  });

  it('reads short network names and local channels, and never a streaming service', () => {
    const g = guide([channel('1', 'US: NHL Network'), channel('2', 'ESPN+ 14'), channel('3', 'MNMT'), channel('4', 'US: ESPN')], []);
    const matches = matchSportsGames([WSH_TOR], [g]);
    expect(names(matches).sort()).toEqual(['MNMT', 'US: NHL Network']);
    expect(sportsCandidatesFor(WSH_TOR, [g]).find((c) => c.channel.name === 'MNMT')!.reasons).toEqual(["ESPN lists it on MNMT (home team's channel)"]);
  });

  it('takes a network station from your home market only, or one named for the network alone', () => {
    const fox: SportsGame = { ...NYK_CLE, broadcasts: [{ name: 'FOX', market: 'national' }] };
    const g = guide(
      [channel('1', 'FOX 5 New York WNYW'), channel('2', 'FOX 29 Philadelphia'), channel('3', 'US: FOX HD'), channel('4', 'FOX News'), channel('5', 'FOX Sports 1')],
      [],
    );
    expect(names(matchSportsGames([fox], [g], NEW_YORK)).sort()).toEqual(['FOX 5 New York WNYW', 'US: FOX HD']);
    expect(names(matchSportsGames([fox], [g])).sort()).toEqual(['US: FOX HD']);
  });

  it("reads a team channel ESPN names with a streaming service's", () => {
    const g = guide([channel('1', 'US: YES Network'), channel('2', 'DAZN 1')], []);
    // "DAZN (YES)" is a streaming name, so it's left out; a provider's "YES" channel isn't matched from it.
    expect(matchSportsGames([POR_BKN], [g])).toEqual([]);
  });

  it('writes channel names the way networks are named', () => {
    expect(bareName('US: ESPN 4K 60FPS')).toBe('espn');
    expect(bareName('[US] NHL Network HD')).toBe('nhl network');
    expect(bareName('UK | Sky Sports Main Event')).toBe('sky sports main event');
    expect(bareName('ESPN+')).toBe('espn+');
  });
});

describe('Sports tab channel matching: college football and the NFL', () => {
  it('matches the live college game, and keeps the NFL out of it', () => {
    const live = NCAAF.find((g) => g.status === 'live')!;
    const start = live.start;
    const g = guide(
      [channel('a', 'ESPN College'), channel('b', 'NFL Zone')],
      [
        program('a', 'College Football', start, 3.5, { subTitle: `${live.away.displayName} at ${live.home.displayName}` }),
        program('b', 'NFL Football', start, 3.5, { subTitle: `${live.away.displayName} at ${live.home.displayName}` }),
      ],
    );
    expect(names(matchSportsGames([live], [g]))).toEqual(['ESPN College']);
  });

  it("doesn't match an NHL game to an NFL game between teams of the same name", () => {
    const nfl: Game = {
      id: 'nfl1',
      week: 16,
      kickoff: '2026-12-21T18:00:00Z',
      away: { abbr: 'CAR', name: 'Panthers' },
      home: { abbr: 'NYJ', name: 'Jets' },
      status: 'pre',
      redZone: false,
      homeScore: 0,
      awayScore: 0,
    };
    const g = guide([channel('a', 'MSG'), channel('b', 'FOX')], [
      program('a', 'NHL Hockey', '2026-12-21T18:00:00.000Z', 3, { subTitle: 'Florida Panthers at Winnipeg Jets', categories: ['Football'] }),
      program('b', 'NFL Football', '2026-12-21T18:00:00.000Z', 3.5, { subTitle: 'Carolina Panthers at New York Jets', categories: ['Football'] }),
    ]);
    expect(matchChannels([nfl], [g]).map((m) => m.channelName)).toEqual(['FOX']);
  });
});

describe("the guides keep other sports' listings", () => {
  it('keeps programs about a Sports tab league, and not the rest', () => {
    const at = (title: string, more: Partial<GuideProgram> = {}) => program('a', title, TIP, 1, more);
    expect(aboutSports(at('NBA Basketball'))).toBe(true);
    expect(aboutSports(at('Hockey Night', { categories: ['Sports'] }))).toBe(true);
    expect(aboutSports(at('Bowl game', { desc: 'College football from Texas.' }))).toBe(true);
    expect(aboutSports(at('Movie', { categories: ['Soccer'] }))).toBe(true);
    expect(aboutSports(at('The Evening News'))).toBe(false);
    expect(aboutTheNfl(at('NBA Basketball'))).toBe(false);
  });
});

describe('SportsBoard channel matches', () => {
  const league = (games: SportsGame[]) => games.map((g) => ({ ...g }));

  it('adds each league\'s matches, works them out again when the guides change, and not for a score', () => {
    const calls: string[] = [];
    let channelName = 'Sports 7';
    const board = new SportsBoard({
      leagues: ['nba'],
      matcher: (id, list) => {
        calls.push(`${id}:${list.length}`);
        return list.slice(0, 1).map((g) => ({ gameId: g.id, sourceId: 'iptv', channelId: '7', channelName, confidence: 0.5, isManual: false }));
      },
    });
    const sent: string[][] = [];
    board.onChange((s) => sent.push(s.matches.map((m) => `${s.league} ${m.gameId} ${m.channelName}`)));

    board.push('nba', league(NBA));
    expect(calls).toEqual(['nba:10']);
    expect(sent).toEqual([['nba 401910159 Sports 7']]);

    // A score moves: no new matching.
    const scored = league(NBA);
    scored[0] = { ...scored[0]!, status: 'live', home: { ...scored[0]!.home, score: 2 } };
    board.push('nba', scored);
    expect(calls).toEqual(['nba:10']);
    expect(sent).toHaveLength(2);

    // The guides change: matched again, and sent because the match moved.
    channelName = 'Sports 8';
    board.rematch();
    expect(calls).toEqual(['nba:10', 'nba:10']);
    expect(sent.at(-1)).toEqual(['nba 401910159 Sports 8']);

    // Again with nothing new: matched, but nothing sent.
    board.rematch();
    expect(sent).toHaveLength(3);

    // The NFL's channels come from the hub's own matches, never here.
    board.push('nfl', []);
    expect(calls.filter((c) => c.startsWith('nfl'))).toEqual([]);
    board.close();
  });

  it('keeps the last matches when matching fails', () => {
    let fail = false;
    const warned: string[] = [];
    const board = new SportsBoard({
      leagues: ['nhl'],
      log: { warn: (_d, message) => warned.push(message) },
      matcher: (_id, list) => {
        if (fail) throw new Error('bad guide');
        return [{ gameId: list[0]!.id, sourceId: 'iptv', channelId: '1', channelName: 'One', confidence: 0.5, isManual: false }];
      },
    });
    board.push('nhl', league(NHL));
    fail = true;
    board.rematch();
    expect(board.state().find((s) => s.league === 'nhl')!.matches.map((m) => m.channelName)).toEqual(['One']);
    expect(warned).toEqual(["a league's games couldn't be matched to channels"]);
    board.close();
  });
});

/**
 * The `sports` messages the bridge sends for the real Dec 21 games, with channels from a
 * made-up guide. The Shield's tests decode the same files (apps/androidtv core), which keeps
 * both sides of the protocol in step. After a deliberate change, run `UPDATE_FIXTURES=1 npm test`.
 */
describe('sports messages the TV apps read', () => {
  const write = (name: string, body: object) => {
    const url = new URL(`./fixtures/protocol/${name}`, import.meta.url);
    if (process.env.UPDATE_FIXTURES) writeFileSync(url, `${JSON.stringify(body, null, 2)}\n`);
    expect(body).toEqual(JSON.parse(readFileSync(url, 'utf8')));
  };

  it('writes an NBA evening with channels, and a college football afternoon going stale', () => {
    const g = guide(
      [channel('n', 'US: NBCSN HD', { number: '206' }), channel('m', 'US: MSG 4K', { group: 'USA | Sports', number: '210' })],
      [program('m', 'NBA Basketball', TIP, 2.5, { subTitle: 'New York Knicks at Cleveland Cavaliers', categories: ['Basketball'] })],
    );
    const nba = JSON.parse(sportsMessage({ league: 'nba', label: 'NBA', games: NBA, updatedAt: '2026-12-21T19:05:00.000Z', staleSince: null, matches: matchSportsGames(NBA, [g], NEW_YORK) }));
    expect(nba.matches.map((m: ChannelMatch) => m.channelName)).toEqual(['US: MSG 4K', 'US: NBCSN HD']);
    write('sports-nba.json', nba);
    write('sports-ncaaf.json', JSON.parse(sportsMessage({ league: 'ncaaf', label: 'College Football', games: NCAAF, updatedAt: '2026-12-21T19:05:00.000Z', staleSince: '2026-12-21T19:03:30.000Z', matches: [] })));
  });
});
