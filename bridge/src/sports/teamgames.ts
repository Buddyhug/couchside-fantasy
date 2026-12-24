import type { ChannelMatch } from '../match/channels.js';
import { normalizeSportsScoreboard } from './espn.js';
import { OnDemand } from './ondemand.js';
import type { SportsGame } from './types.js';

/** What a team's games are looked for in: ESPN's soccer competitions, by their scoreboard path. */
const NATIONAL: Record<string, string> = {
  'fifa.world': 'World Cup',
  'fifa.worldq.conmebol': 'World Cup qualifying',
  'conmebol.america': 'Copa América',
  'fifa.friendly': 'Friendly',
  'concacaf.gold': 'Gold Cup',
};
const CLUB: Record<string, string> = {
  'por.1': 'Primeira Liga',
  'uefa.champions': 'Champions League',
  'uefa.europa': 'Europa League',
  'bra.1': 'Brasileirão',
  'conmebol.libertadores': 'Libertadores',
  'usa.1': 'MLS',
  'eng.1': 'Premier League',
  'esp.1': 'La Liga',
  'ita.1': 'Serie A',
  'ger.1': 'Bundesliga',
  'fra.1': 'Ligue 1',
  'mex.1': 'Liga MX',
};

export type TeamKind = 'national' | 'club';

/** `GET /sports/team`'s answer (docs/bridge-api.md): what's on and next for one team, and where. */
export type TeamGames = {
  team: string;
  kind: TeamKind;
  /** On now, then coming up: at most four, soonest first. */
  games: SportsGame[];
  /** The latest one that finished in the last two days, if any. */
  recent?: SportsGame;
  matches: ChannelMatch[];
  updatedAt: string;
};

const DAY_MS = 24 * 60 * 60_000;
const WINDOW_AHEAD_DAYS = 75;

const norm = (text: string): string => text.toLowerCase().normalize('NFKD').replace(/[^a-z0-9]+/g, ' ').trim();
const ymd = (ms: number): string => new Date(ms).toISOString().slice(0, 10).replaceAll('-', '');

/** True when [game] has the team: a national team by its exact name ("Colombia", not "Colombia U20"), a club by part of it. */
export function hasTeam(game: SportsGame, team: string, kind: TeamKind): boolean {
  const want = norm(team);
  if (want.length < 3) return false;
  return [game.home, game.away].some((t) => {
    const names = [t.displayName, t.name, t.location ?? ''].map(norm);
    return kind === 'national' ? names.some((n) => n === want) : names.some((n) => n.includes(want));
  });
}

/**
 * A team's games out of ESPN's public soccer scoreboards for a date range: only when a TV asks,
 * kept 15 minutes (a minute while one is on). The scoreboards are read side by side, and a
 * competition ESPN doesn't answer for is skipped.
 */
export class TeamGamesBook {
  readonly #book: OnDemand<{ games: SportsGame[]; recent?: SportsGame; matches: ChannelMatch[] }>;
  readonly #fetch: typeof fetch;
  readonly #now: () => number;

  constructor(options: { fetch?: typeof fetch; now?: () => number; matcher?: (games: readonly SportsGame[]) => ChannelMatch[] } = {}) {
    this.#fetch = options.fetch ?? fetch;
    this.#now = options.now ?? Date.now;
    this.#book = new OnDemand({
      now: this.#now,
      freshMs: ({ games }) => (games.some((g) => g.status === 'live' || g.status === 'half') ? 60_000 : 15 * 60_000),
      read: async (key) => {
        const [kind, ...rest] = key.split('|') as [TeamKind, ...string[]];
        const team = rest.join('|');
        const found = await this.#read(team, kind);
        const matches = found.games.some((g) => g.status !== 'final' && g.status !== 'postponed') ? (options.matcher?.(found.games) ?? []) : [];
        return { ...found, matches };
      },
    });
  }

  async read(team: string, kind: TeamKind): Promise<TeamGames> {
    const { value, at } = await this.#book.get(`${kind}|${norm(team)}`);
    return { team, kind, ...value, updatedAt: new Date(at).toISOString() };
  }

  async #read(team: string, kind: TeamKind): Promise<{ games: SportsGame[]; recent?: SportsGame }> {
    const places = kind === 'national' ? NATIONAL : CLUB;
    const now = this.#now();
    const range = `${ymd(now - DAY_MS)}-${ymd(now + WINDOW_AHEAD_DAYS * DAY_MS)}`;
    const answers = await Promise.allSettled(
      Object.entries(places).map(async ([slug, label]) => {
        const url = `https://site.api.espn.com/apis/site/v2/sports/soccer/${slug}/scoreboard?dates=${range}&limit=300`;
        const res = await this.#fetch(url, { signal: AbortSignal.timeout(8000) });
        if (!res.ok) throw new Error(`ESPN's ${slug} scoreboard answered HTTP ${res.status}`);
        const { games } = normalizeSportsScoreboard(await res.json(), 'epl');
        // Ids are unique within a competition only, and the matcher takes the sport from the league, so these ride as 'epl'.
        return games.filter((g) => hasTeam(g, team, kind)).map((g) => ({ ...g, id: `${slug}:${g.id}`, note: g.note ?? label }));
      }),
    );
    if (answers.every((a) => a.status === 'rejected')) throw new Error(`ESPN gave no games for ${team}`);
    const all = answers.flatMap((a) => (a.status === 'fulfilled' ? a.value : [])).sort((a, b) => a.start.localeCompare(b.start));
    const coming = all.filter((g) => g.status !== 'final' && g.status !== 'postponed');
    const recent = all.filter((g) => g.status === 'final' && Date.parse(g.start) > now - 2 * DAY_MS).at(-1);
    return { games: coming.slice(0, 4), ...(recent ? { recent } : {}) };
  }
}
