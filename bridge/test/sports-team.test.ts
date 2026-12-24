import { describe, expect, it } from 'vitest';
import { hasTeam, monthsBetween, TeamGamesBook } from '../src/sports/teamgames.js';
import type { SportsGame } from '../src/sports/types.js';

const NOW = Date.parse('2026-03-20T12:00:00Z');

function event(id: string, home: string, away: string, date: string, state: 'pre' | 'in' | 'post') {
  const side = (homeAway: 'home' | 'away', name: string, score: number) => ({
    homeAway,
    score: String(score),
    team: { id: name, abbreviation: name.slice(0, 3).toUpperCase(), displayName: name, name },
  });
  return {
    id,
    date,
    competitions: [
      {
        competitors: [side('home', home, 0), side('away', away, 0)],
        status: { displayClock: "12'", period: 1, type: { name: 'STATUS_X', state, shortDetail: state === 'pre' ? '8:30 PM' : "12'" } },
      },
    ],
  };
}

function fake(calls: string[]) {
  return (async (url: string) => {
    calls.push(url);
    // As ESPN does: a range of dates is refused, a month isn't.
    const month = /[?&]dates=(\d{6})(?:&|$)/.exec(url)?.[1];
    if (!month) return Response.json({ code: 400, message: 'Failed to get events endpoint.' }, { status: 400 });
    if (url.includes('/fifa.friendly/') && month === '202604') return new Response('no', { status: 500 });
    if (url.includes('/fifa.friendly/') && month === '202605') {
      return Response.json({ events: [event('6', 'Colombia', 'Ecuador', '2026-05-30T01:30:00Z', 'pre'), event('7', 'Colombia', 'Japan', '2026-06-20T01:30:00Z', 'pre')] });
    }
    if (url.includes('/fifa.friendly/') && month === '202603') {
      return Response.json({
        events: [
          event('1', 'Colombia', 'Chile', '2026-03-24T01:30:00Z', 'pre'),
          event('2', 'Colombia U20', 'Peru U20', '2026-03-25T01:30:00Z', 'pre'),
          event('3', 'Brazil', 'Colombia', '2026-03-20T11:30:00Z', 'in'),
          event('4', 'Spain', 'Japan', '2026-03-26T01:30:00Z', 'pre'),
          event('5', 'Mexico', 'Colombia', '2026-03-19T20:00:00Z', 'post'),
        ],
      });
    }
    if (url.includes('/fifa.world/')) return new Response('no', { status: 404 });
    return Response.json({ events: [] });
  }) as unknown as typeof fetch;
}

describe('team games', () => {
  it('finds a national team by its exact name, and a club by part of it', () => {
    const game = (home: string, away: string) => ({ home: { displayName: home, name: home }, away: { displayName: away, name: away } }) as unknown as SportsGame;
    expect(hasTeam(game('Colombia', 'Chile'), 'Colombia', 'national')).toBe(true);
    expect(hasTeam(game('Colombia U20', 'Peru U20'), 'Colombia', 'national')).toBe(false);
    expect(hasTeam(game('SL Benfica', 'Porto'), 'Benfica', 'club')).toBe(true);
    expect(hasTeam(game('Colombia', 'Chile'), 'Co', 'club')).toBe(false);
    // However the club was typed on the TV.
    expect(hasTeam(game('Atlético Nacional', 'Millonarios'), 'Atletico Nacional', 'club')).toBe(true);
    expect(hasTeam(game('Atletico Nacional', 'Millonarios'), 'Atlético Nacional', 'club')).toBe(true);
    expect(hasTeam(game('México', 'Perú'), 'Peru', 'national')).toBe(true);
  });

  it('goes by the id when there is one, and a league has all its games', async () => {
    const game = (home: string, id: string) => ({ home: { id, displayName: home, name: home }, away: { id: '1', displayName: 'Junior', name: 'Junior' } }) as unknown as SportsGame;
    expect(hasTeam(game('Atlético Nacional', '5264'), 'Nacional', 'club', '5264')).toBe(true);
    expect(hasTeam(game('CD Nacional', '99'), 'Nacional', 'club', '5264')).toBe(false);
    const calls: string[] = [];
    const book = new TeamGamesBook({
      now: () => NOW,
      fetch: (async (url: string) => {
        calls.push(url);
        return Response.json({ events: url.includes('dates=202603') ? [event('1', 'Millonarios', 'Junior', '2026-03-22T01:30:00Z', 'pre')] : [] });
      }) as unknown as typeof fetch,
    });
    const answer = await book.read('col.1', 'league');
    expect(answer.games.map((g) => [g.id, g.note])).toEqual([['col.1:1', 'Liga BetPlay']]);
    expect(calls.every((c) => c.includes('/soccer/col.1/'))).toBe(true);
  });

  it('reads each month once for every team asked for, and again after 15 minutes', async () => {
    const calls: string[] = [];
    let now = NOW;
    const book = new TeamGamesBook({ fetch: fake(calls), now: () => now });
    await book.read('Benfica', 'club');
    const n = calls.length;
    expect(n).toBeGreaterThan(0);
    // Whatever names come in, ESPN hears nothing more.
    for (const team of ['Porto', 'Sporting', 'Real Madrid', 'made up fc']) await book.read(team, 'club');
    expect(calls).toHaveLength(n);
    now += 16 * 60_000;
    await book.read('Porto', 'club');
    expect(calls).toHaveLength(2 * n);
  });

  it('lists what is on now and next, the latest finished game, skips a competition ESPN refuses, and keeps it', async () => {
    const calls: string[] = [];
    const book = new TeamGamesBook({ fetch: fake(calls), now: () => NOW, matcher: (games) => games.map((g) => ({ gameId: g.id, sourceId: 's', channelId: 'c', channelName: 'Win Sports', confidence: 0.9, isManual: false })) });
    const answer = await book.read('Colombia', 'national');
    expect(answer.games.map((g) => g.id)).toEqual(['fifa.friendly:3', 'fifa.friendly:1', 'fifa.friendly:6']);
    expect(answer.games[0]?.status).toBe('live');
    expect(answer.games[0]?.note).toBe('Friendly');
    expect(answer.recent?.id).toBe('fifa.friendly:5');
    expect(answer.matches).toHaveLength(3);
    const n = calls.length;
    await book.read('colombia', 'national');
    expect(calls).toHaveLength(n);
  });

  it('asks for whole months, over the end of a year', () => {
    expect(monthsBetween(Date.parse('2026-12-24T18:00:00Z'), Date.parse('2027-03-09T18:00:00Z'))).toEqual(['202612', '202701', '202702', '202703']);
    expect(monthsBetween(Date.parse('2026-01-31T12:00:00Z'), Date.parse('2026-02-01T00:00:00Z'))).toEqual(['202601', '202602']);
  });

  it('throws when ESPN answers for none of the competitions', async () => {
    const book = new TeamGamesBook({ fetch: (async () => new Response('no', { status: 500 })) as unknown as typeof fetch, now: () => NOW });
    await expect(book.read('Colombia', 'national')).rejects.toThrow();
  });
});
