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
  'col.1': 'Liga BetPlay',
  'col.copa': 'Copa Colombia',
  'ksa.1': 'Saudi Pro League',
  'ksa.kings.cup': "Saudi King's Cup",
  'afc.champions': 'AFC Champions League',
  'por.1': 'Primeira Liga',
  'por.taca.portugal': 'Taça de Portugal',
  'uefa.champions': 'Champions League',
  'uefa.europa': 'Europa League',
  'bra.1': 'Brasileirão',
  'conmebol.libertadores': 'Libertadores',
  'conmebol.sudamericana': 'Copa Sudamericana',
  'usa.1': 'MLS',
  'eng.1': 'Premier League',
  'esp.1': 'La Liga',
  'ita.1': 'Serie A',
  'ger.1': 'Bundesliga',
  'fra.1': 'Ligue 1',
  'mex.1': 'Liga MX',
};

/** `league` is every game of one of [CLUB]'s competitions, named by its path. */
export type TeamKind = 'national' | 'club' | 'league';

/** Whether [slug] is a competition `kind=league` can ask for. */
export const isTeamLeague = (slug: string): boolean => Object.hasOwn(CLUB, slug);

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
const RECENT_DAYS = 2;

/** No capitals or accents: "Atlético" and "Atletico" are the same club, however the TV's owner typed it. */
const norm = (text: string): string => text.toLowerCase().normalize('NFKD').replace(/\p{M}+/gu, '').replace(/[^a-z0-9]+/g, ' ').trim();
/** Every calendar month from [from] to [to], as ESPN's scoreboard takes them: "202612", "202701". */
export function monthsBetween(from: number, to: number): string[] {
  const months: string[] = [];
  const at = new Date(from);
  for (let ms = Date.UTC(at.getUTCFullYear(), at.getUTCMonth()); ms <= to; ) {
    const month = new Date(ms);
    months.push(month.toISOString().slice(0, 7).replace('-', ''));
    ms = Date.UTC(month.getUTCFullYear(), month.getUTCMonth() + 1);
  }
  return months;
}

/**
 * True when [game] has the team: by ESPN's [id] when it's known, since "Nacional" is a club in Medellín, Madeira
 * and Montevideo. Otherwise a national team by its exact name ("Colombia", not "Colombia U20"), a club by part of it.
 */
export function hasTeam(game: SportsGame, team: string, kind: TeamKind, id?: string): boolean {
  if (kind === 'league') return true;
  if (id) return game.home.id === id || game.away.id === id;
  const want = norm(team);
  if (want.length < 3) return false;
  return [game.home, game.away].some((t) => {
    const names = [t.displayName, t.name, t.location ?? ''].map(norm);
    return kind === 'national' ? names.some((n) => n === want) : names.some((n) => n.includes(want));
  });
}

/**
 * A team's games out of ESPN's public soccer scoreboards, a month at a time: only when a TV asks,
 * kept 15 minutes (a minute while one is on). ESPN answers HTTP 400 to a range of dates (seen
 * Dec 24 2026), but takes a month. The competitions are read side by side, and a month ESPN
 * doesn't answer for is skipped.
 */
export class TeamGamesBook {
  readonly #book: OnDemand<{ games: SportsGame[]; recent?: SportsGame; matches: ChannelMatch[] }>;
  readonly #fetch: typeof fetch;
  readonly #now: () => number;
  /**
   * Each competition's month, shared by every team asked for: GET /sports/team needs no pairing, so
   * the teams asked for must not decide how often ESPN is read.
   */
  readonly #months = new Map<string, { at: number; games?: SportsGame[]; reading?: Promise<SportsGame[]> }>();

  constructor(options: { fetch?: typeof fetch; now?: () => number; matcher?: (games: readonly SportsGame[]) => ChannelMatch[] } = {}) {
    this.#fetch = options.fetch ?? fetch;
    this.#now = options.now ?? Date.now;
    this.#book = new OnDemand({
      now: this.#now,
      freshMs: ({ games }) => (games.some((g) => g.status === 'live' || g.status === 'half') ? 60_000 : 15 * 60_000),
      read: async (key) => {
        const [kind, id, ...rest] = key.split('|') as [TeamKind, string, ...string[]];
        const found = await this.#read(rest.join('|'), kind, id || undefined);
        const matches = found.games.some((g) => g.status !== 'final' && g.status !== 'postponed') ? (options.matcher?.(found.games) ?? []) : [];
        return { ...found, matches };
      },
    });
  }

  /** [id] is ESPN's for the team, when the TV has it. For a league, [team] is its path. */
  async read(team: string, kind: TeamKind, id?: string): Promise<TeamGames> {
    const { value, at } = await this.#book.get(`${kind}|${id ?? ''}|${kind === 'league' ? team : norm(team)}`);
    return { team, kind, ...value, updatedAt: new Date(at).toISOString() };
  }

  async #read(team: string, kind: TeamKind, id?: string): Promise<{ games: SportsGame[]; recent?: SportsGame }> {
    const places = kind === 'national' ? NATIONAL : kind === 'league' ? { [team]: CLUB[team] ?? team } : CLUB;
    const now = this.#now();
    const from = now - RECENT_DAYS * DAY_MS;
    const to = now + WINDOW_AHEAD_DAYS * DAY_MS;
    const months = monthsBetween(from, to);
    let answered = false;
    const found = new Map<string, SportsGame>();
    await Promise.all(
      Object.entries(places).map(async ([slug, label]) => {
        // One month after another, so ESPN gets one request per competition at a time.
        for (const month of months) {
          const games = await this.#keptMonth(slug, month).catch(() => null);
          if (!games) continue;
          answered = true;
          for (const g of games) {
            const start = Date.parse(g.start);
            // Ids are unique within a competition only, and the matcher takes the sport from the league, so these ride as 'epl'.
            if (start >= from && start <= to && hasTeam(g, team, kind, id)) found.set(`${slug}:${g.id}`, { ...g, id: `${slug}:${g.id}`, note: g.note ?? label });
          }
        }
      }),
    );
    if (!answered) throw new Error(`ESPN gave no games for ${team}`);
    const all = [...found.values()].sort((a, b) => a.start.localeCompare(b.start));
    const coming = all.filter((g) => g.status !== 'final' && g.status !== 'postponed');
    const recent = all.filter((g) => g.status === 'final').at(-1);
    return { games: coming.slice(0, 4), ...(recent ? { recent } : {}) };
  }

  /** [#month], read at most once in 15 minutes (a minute while one of its games is on), and once in 30 seconds after a failure. */
  async #keptMonth(slug: string, month: string): Promise<SportsGame[]> {
    const key = `${slug}|${month}`;
    const now = this.#now();
    // Months gone by are never asked for again.
    for (const [k, v] of this.#months) if (!v.reading && now - v.at > DAY_MS) this.#months.delete(k);
    let kept = this.#months.get(key);
    if (!kept) this.#months.set(key, (kept = { at: -DAY_MS }));
    const entry = kept;
    const freshMs = entry.games === undefined ? 30_000 : entry.games.some((g) => g.status === 'live' || g.status === 'half') ? 60_000 : 15 * 60_000;
    if (now - entry.at < freshMs) {
      if (entry.games) return entry.games;
      throw new Error(`ESPN's ${slug} scoreboard failed a moment ago`);
    }
    entry.reading ??= this.#month(slug, month)
      .then(
        (games) => {
          entry.games = games;
          return games;
        },
        (err: unknown) => {
          // An older answer stands in while ESPN fails.
          if (entry.games) return entry.games;
          throw err;
        },
      )
      .finally(() => {
        entry.at = this.#now();
        entry.reading = undefined;
      });
    return entry.reading;
  }

  /** One competition's games in [month] ("202612"). */
  async #month(slug: string, month: string): Promise<SportsGame[]> {
    const url = `https://site.api.espn.com/apis/site/v2/sports/soccer/${slug}/scoreboard?dates=${month}&limit=300`;
    const res = await this.#fetch(url, { signal: AbortSignal.timeout(8000) });
    if (!res.ok) throw new Error(`ESPN's ${slug} scoreboard answered HTTP ${res.status}`);
    return normalizeSportsScoreboard(await res.json(), 'epl').games;
  }
}
