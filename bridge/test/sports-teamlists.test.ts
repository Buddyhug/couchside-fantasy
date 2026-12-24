import { describe, expect, it } from 'vitest';
import { isPickable, TeamLists } from '../src/sports/teamlists.js';

const answer = (...teams: [string, string, string?][]) =>
  Response.json({ sports: [{ leagues: [{ teams: teams.map(([id, displayName, logo]) => ({ team: { id, displayName, ...(logo ? { logos: [{ href: logo }] } : {}) } })) }] }] });

describe('team lists', () => {
  it("lists a league's teams by name, with https logos only, and keeps them a day", async () => {
    let calls = 0;
    let now = 0;
    const lists = new TeamLists({
      now: () => now,
      fetch: (async () => {
        calls += 1;
        return answer(['2', 'Millonarios', 'https://a.espncdn.com/2.png'], ['1', 'Atlético Nacional', 'http://x/1.png']);
      }) as unknown as typeof fetch,
    });
    expect(await lists.read('col.1')).toEqual([{ id: '1', name: 'Atlético Nacional' }, { id: '2', name: 'Millonarios', logo: 'https://a.espncdn.com/2.png' }]);
    now += 23 * 3_600_000;
    await lists.read('col.1');
    expect(calls).toBe(1);
  });

  it('gathers national teams from several competitions, once each, whichever of them fail', async () => {
    const lists = new TeamLists({
      fetch: (async (url: string) => {
        if (url.includes('/fifa.world/')) return new Response('no', { status: 500 });
        return url.includes('/conmebol.america/') ? answer(['208', 'Colombia'], ['9', 'Mexico']) : answer(['208', 'Colombia'], ['7', 'Bolivia']);
      }) as unknown as typeof fetch,
    });
    expect((await lists.read('national')).map((t) => t.name)).toEqual(['Bolivia', 'Colombia', 'Mexico']);
  });

  it('throws when there are none, and only knows its own leagues', async () => {
    const lists = new TeamLists({ fetch: (async () => answer()) as unknown as typeof fetch });
    await expect(lists.read('por.1')).rejects.toThrow();
    expect(isPickable('col.1')).toBe(true);
    expect(isPickable('../nfl')).toBe(false);
    expect(isPickable('toString')).toBe(false);
  });
});
