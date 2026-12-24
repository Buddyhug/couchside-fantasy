import { describe, expect, it } from 'vitest';
import { hasTeam, TeamGamesBook } from '../src/sports/teamgames.js';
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
    if (url.includes('/fifa.friendly/')) {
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
  });

  it('lists what is on now and next, the latest finished game, skips a competition ESPN refuses, and keeps it', async () => {
    const calls: string[] = [];
    const book = new TeamGamesBook({ fetch: fake(calls), now: () => NOW, matcher: (games) => games.map((g) => ({ gameId: g.id, sourceId: 's', channelId: 'c', channelName: 'Win Sports', confidence: 0.9, isManual: false })) });
    const answer = await book.read('Colombia', 'national');
    expect(answer.games.map((g) => g.id)).toEqual(['fifa.friendly:3', 'fifa.friendly:1']);
    expect(answer.games[0]?.status).toBe('live');
    expect(answer.games[0]?.note).toBe('Friendly');
    expect(answer.recent?.id).toBe('fifa.friendly:5');
    expect(answer.matches).toHaveLength(2);
    expect(calls.some((c) => c.includes('dates=20260319-'))).toBe(true);
    const n = calls.length;
    await book.read('colombia', 'national');
    expect(calls).toHaveLength(n);
  });

  it('throws when ESPN answers for none of the competitions', async () => {
    const book = new TeamGamesBook({ fetch: (async () => new Response('no', { status: 500 })) as unknown as typeof fetch, now: () => NOW });
    await expect(book.read('Colombia', 'national')).rejects.toThrow();
  });
});
