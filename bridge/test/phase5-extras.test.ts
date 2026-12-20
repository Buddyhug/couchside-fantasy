import { describe, expect, it } from 'vitest';
import type { Play } from '../src/chat/types.js';
import { LightsNotifier } from '../src/lights/webhook.js';
import { SleeperLeagues } from '../src/sleeper/adapter.js';
import { SleeperApi } from '../src/sleeper/api.js';
import { sleeperProvider, yahooProvider } from '../src/providers/adapters.js';
import { Providers } from '../src/providers/registry.js';
import type { Fetch } from '../src/yahoo/oauth.js';

describe('LightsNotifier', () => {
  const basePlay: Play = {
    id: 'p1',
    gameId: 'g1',
    wallTime: '2026-12-20T18:30:00Z',
    kind: 'score',
    playerId: 'pl1',
    side: 'me',
    text: 'Chase +6.5',
    fantasyPoints: 6.5,
  };

  it('POSTs a touchdown payload for qualifying my-side scores and ignores opponent or small plays', async () => {
    const calls: { url: string; body: unknown }[] = [];
    const fetch: Fetch = async (input, init) => {
      calls.push({ url: String(input), body: JSON.parse(String(init?.body)) });
      return new Response('ok', { status: 200 });
    };
    const lights = new LightsNotifier({ url: 'http://ha.local:8123/api/webhook/secret-token', minPoints: 4.0, fetch });

    expect(await lights.notify({ ...basePlay, side: 'opp' })).toBe(false);
    expect(await lights.notify({ ...basePlay, fantasyPoints: 1.5 })).toBe(false);
    expect(await lights.notify({ ...basePlay, kind: 'redzone' })).toBe(false);
    expect(calls).toHaveLength(0);

    expect(await lights.notify(basePlay)).toBe(true);
    expect(calls).toHaveLength(1);
    expect(calls[0]!.body).toMatchObject({ event: 'touchdown', side: 'me', fantasyPoints: 6.5, text: 'Chase +6.5' });
  });

  it('logs only the host (never the secret path) when the webhook fails', async () => {
    const warnings: object[] = [];
    const fetch: Fetch = async () => new Response('', { status: 500 });
    const lights = new LightsNotifier({
      url: 'http://ha.local:8123/api/webhook/super-secret-path',
      fetch,
      log: { warn: (details) => warnings.push(details) },
    });

    expect(await lights.notify(basePlay)).toBe(false);
    expect(JSON.stringify(warnings)).not.toContain('super-secret-path');
    expect(warnings).toEqual([{ host: 'ha.local', status: 500 }]);
  });
});

describe('Providers', () => {
  it('merges Yahoo and Sleeper leagues and routes reads by prefix', async () => {
    const yahooStub = {
      leagues: async () => [{ leagueId: '470.l.1', name: 'Yahoo Main', season: '2026', scoring: '½-PPR', myTeamId: '470.l.1.t.1' }],
      league: async () => ({ leagueId: '470.l.1', name: 'Yahoo Main', season: '2026', scoring: '½-PPR', myTeamId: '470.l.1.t.1', settings: { receptionPoints: 0.5, superflex: false } }),
      scoreboard: async () => null,
      rosters: async () => {
        throw new Error('unused');
      },
    };
    const sleeperFetch: Fetch = async (input) => {
      const p = new URL(String(input)).pathname;
      const map: Record<string, unknown> = {
        '/v1/user/david': { user_id: 'u1', username: 'david' },
        '/v1/state/nfl': { season: '2026', week: 15 },
        '/v1/user/u1/leagues/nfl/2026': [{ league_id: '99', name: 'Sleeper Side', season: '2026', scoring_settings: { rec: 1 }, roster_positions: ['QB'] }],
        '/v1/league/99/rosters': [{ roster_id: 1, owner_id: 'u1', starters: [], players: [] }],
      };
      return new Response(JSON.stringify(map[p] ?? null), { status: 200 });
    };
    const sleeper = new SleeperLeagues({ api: new SleeperApi(sleeperFetch), username: 'david', players: () => undefined });
    const combined = new Providers([yahooProvider(yahooStub), sleeperProvider(sleeper)]);

    const list = await combined.leagues('dev1');
    expect(list.map((l) => l.leagueId)).toEqual(['470.l.1', 'sleeper:99']);
    expect((await combined.league('dev1', '470.l.1'))?.name).toBe('Yahoo Main');
    expect((await combined.league('dev1', 'sleeper:99'))?.name).toBe('Sleeper Side');
  });

  it("lists the other sites' leagues when one site fails, and throws only when all of them do", async () => {
    const league = (id: string) => ({ leagueId: id, name: id, season: '2026', scoring: 'PPR', myTeamId: `${id}.t.1` });
    const site = (id: 'yahoo' | 'sleeper', prefix: string, answer: () => Promise<ReturnType<typeof league>[]>) => ({
      id,
      label: id,
      owns: (x: string) => (prefix ? x.startsWith(prefix) : !x.startsWith('sleeper:')),
      leagues: answer,
      league: async () => undefined,
      scoreboard: async () => null,
      rosters: async () => {
        throw new Error('unused');
      },
    });
    const down = new Error('Sleeper answered HTTP 503');
    const warnings: object[] = [];
    const some = new Providers(
      [site('yahoo', '', async () => [league('470.l.1')]), site('sleeper', 'sleeper:', async () => Promise.reject(down))],
      { warn: (details) => warnings.push(details) },
    );
    expect((await some.leagues('dev1')).map((l) => l.leagueId)).toEqual(['470.l.1']);
    expect(warnings).toEqual([{ provider: 'sleeper', err: 'Error' }]);
    expect(some.owner('sleeper:99')?.id).toBe('sleeper');
    expect(some.owner('470.l.1')?.id).toBe('yahoo');

    const none = new Providers([site('yahoo', '', async () => Promise.reject(down)), site('sleeper', 'sleeper:', async () => [])]);
    await expect(none.leagues('dev1')).rejects.toBe(down);

    // A failure the site says the device must hear wins over other sites' leagues.
    const signedOut = new Error('Yahoo signed this device out');
    const urgent = new Providers([
      { ...site('yahoo', '', async () => Promise.reject(signedOut)), mustReport: (err: unknown) => err === signedOut },
      site('sleeper', 'sleeper:', async () => [league('sleeper:9')]),
    ]);
    await expect(urgent.leagues('dev1')).rejects.toBe(signedOut);
  });
});
