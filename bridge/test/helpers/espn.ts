/**
 * Builds small scoreboards in ESPN's shape, for tests that need to script a game day.
 * Real answers live in fixtures/feed/; these keep only the fields the adapter reads.
 */
export type FakeGame = {
  id: string;
  kickoff: string;
  state: 'pre' | 'in' | 'post';
  /** ESPN's status name, such as STATUS_HALFTIME. Defaults follow the state. */
  name?: string;
  home?: number;
  away?: number;
  period?: number;
  clock?: string;
  redZone?: boolean;
  offense?: 'home' | 'away';
};

const DEFAULT_NAMES = { pre: 'STATUS_SCHEDULED', in: 'STATUS_IN_PROGRESS', post: 'STATUS_FINAL' } as const;

export function espnBoard(games: FakeGame[], week = 14): unknown {
  return {
    week: { number: week },
    events: games.map((g) => ({
      id: g.id,
      date: g.kickoff,
      week: { number: week },
      competitions: [
        {
          competitors: [
            { homeAway: 'home', score: String(g.home ?? 0), team: team(g.id, 'H') },
            { homeAway: 'away', score: String(g.away ?? 0), team: team(g.id, 'A') },
          ],
          status: {
            displayClock: g.clock ?? '15:00',
            period: g.period ?? (g.state === 'pre' ? 0 : 1),
            type: { name: g.name ?? DEFAULT_NAMES[g.state], state: g.state },
          },
          ...(g.state === 'in'
            ? {
                situation: {
                  down: 1,
                  distance: 10,
                  possessionText: `H${g.id} 25`,
                  isRedZone: g.redZone ?? false,
                  possession: `${g.id}${g.offense === 'away' ? 'A' : 'H'}`,
                },
              }
            : {}),
        },
      ],
    })),
  };
}

function team(id: string, side: 'H' | 'A') {
  return { id: `${id}${side}`, abbreviation: `${side}${id}`, shortDisplayName: `${side === 'H' ? 'Home' : 'Away'} ${id}` };
}

/** A clock that only moves when told to, and a sleep that moves it. */
export function fakeClock(start: string | number) {
  let now = typeof start === 'number' ? start : Date.parse(start);
  return {
    now: () => now,
    advance: (ms: number) => {
      now += ms;
    },
    sleep: async (ms: number, signal?: AbortSignal) => {
      if (signal?.aborted) throw new Error('aborted');
      now += ms;
    },
  };
}

export function json(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), { status, headers: { 'content-type': 'application/json' } });
}
