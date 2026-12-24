import { z } from 'zod';
import { OnDemand } from './ondemand.js';

/** What the TV's team picker offers: a competition's teams, by ESPN's path for it. Colombia's come first. */
export const PICKABLE = {
  'col.1': 'Liga BetPlay',
  national: 'National teams',
  'por.1': 'Primeira Liga',
  'esp.1': 'La Liga',
  'eng.1': 'Premier League',
  'ita.1': 'Serie A',
  'ger.1': 'Bundesliga',
  'fra.1': 'Ligue 1',
  'mex.1': 'Liga MX',
  'bra.1': 'Brasileirão',
  'usa.1': 'MLS',
  'ksa.1': 'Saudi Pro League',
} as const;

export type PickableLeague = keyof typeof PICKABLE;

export const isPickable = (league: string): league is PickableLeague => Object.hasOwn(PICKABLE, league);

/** National teams are gathered from these: no one competition has them all. */
const NATIONAL_FROM = ['fifa.world', 'conmebol.america', 'fifa.worldq.conmebol'];

/** A team to pick. The id is ESPN's, the same in every soccer competition. */
export type PickableTeam = { id: string; name: string; logo?: string };

const teamsAnswer = z.object({
  sports: z.array(
    z.object({
      leagues: z.array(
        z.object({
          teams: z.array(
            z.object({
              team: z.object({
                id: z.string(),
                displayName: z.string(),
                logos: z.array(z.object({ href: z.string() })).optional().catch(undefined),
              }),
            }),
          ),
        }),
      ),
    }),
  ),
});

const DAY_MS = 24 * 60 * 60_000;

/** The teams of ESPN's soccer competitions, read when a TV opens the picker and kept a day. */
export class TeamLists {
  readonly #book: OnDemand<PickableTeam[]>;
  readonly #fetch: typeof fetch;

  constructor(options: { fetch?: typeof fetch; now?: () => number } = {}) {
    this.#fetch = options.fetch ?? fetch;
    this.#book = new OnDemand({ ...(options.now ? { now: options.now } : {}), freshMs: () => DAY_MS, read: (league) => this.#read(league as PickableLeague) });
  }

  async read(league: PickableLeague): Promise<PickableTeam[]> {
    return (await this.#book.get(league)).value;
  }

  async #read(league: PickableLeague): Promise<PickableTeam[]> {
    const answers = await Promise.allSettled((league === 'national' ? NATIONAL_FROM : [league]).map((slug) => this.#teams(slug)));
    const found = new Map<string, PickableTeam>();
    for (const a of answers) if (a.status === 'fulfilled') for (const team of a.value) found.set(team.id, team);
    // A list that came back empty isn't worth keeping for a day.
    if (found.size === 0) throw new Error(`ESPN gave no teams for ${league}`);
    return [...found.values()].sort((a, b) => a.name.localeCompare(b.name, 'es'));
  }

  async #teams(slug: string): Promise<PickableTeam[]> {
    const res = await this.#fetch(`https://site.api.espn.com/apis/site/v2/sports/soccer/${slug}/teams?limit=200`, { signal: AbortSignal.timeout(8000) });
    if (!res.ok) throw new Error(`ESPN's ${slug} teams answered HTTP ${res.status}`);
    const { sports } = teamsAnswer.parse(await res.json());
    return sports.flatMap((s) => s.leagues.flatMap((l) => l.teams)).map(({ team }) => {
      const logo = team.logos?.find((l) => l.href.startsWith('https://'))?.href;
      return { id: team.id, name: team.displayName, ...(logo ? { logo } : {}) };
    });
  }
}
