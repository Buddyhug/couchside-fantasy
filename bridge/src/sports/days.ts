import type { ChannelMatch } from '../match/channels.js';
import type { SportsLeagueState } from './board.js';
import { SPORTS_LEAGUES, type SportsLeagueId } from './leagues.js';
import { OnDemand } from './ondemand.js';
import type { SportsGame } from './types.js';

/** `GET /sports/day`'s answer: a day's games by league, in the shape of today's (docs/bridge-api.md, Sports tab). */
export type SportsDay = {
  /** YYYY-MM-DD, as asked. */
  date: string;
  leagues: SportsLeagueState[];
  /** Labels of the leagues ESPN gave nothing for. */
  missing: string[];
};

/** How far from today a TV may ask. */
const MAX_DAYS = 7;
const DAY_MS = 24 * 60 * 60_000;

/** `date` when it's a real YYYY-MM-DD within a week of now (a day more, for time zones), else undefined. */
export function sportsDayOf(date: unknown, now: number): string | undefined {
  if (typeof date !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(date)) return undefined;
  const at = Date.parse(`${date}T12:00:00Z`);
  if (Number.isNaN(at) || new Date(at).toISOString().slice(0, 10) !== date) return undefined;
  return Math.abs(at - now) <= (MAX_DAYS + 1) * DAY_MS ? date : undefined;
}

/**
 * Other days' games, read from ESPN when a TV looks at one. A day whose games are all over
 * is kept for an hour, one with a game on for a minute, any other for 10 minutes.
 */
export class SportsDays {
  readonly #book: OnDemand<{ games: SportsGame[]; matches: ChannelMatch[] }>;

  constructor(options: {
    games: (league: SportsLeagueId, date: string) => Promise<SportsGame[]>;
    /** Works out channels for games to come, as for today's. The NFL's are in `matches`. */
    matcher?: (league: SportsLeagueId, games: readonly SportsGame[]) => ChannelMatch[];
    now?: () => number;
  }) {
    this.#book = new OnDemand({
      ...(options.now ? { now: options.now } : {}),
      freshMs: ({ games }) => {
        if (games.some((g) => g.status === 'live' || g.status === 'half')) return 60_000;
        return games.length > 0 && games.every((g) => g.status === 'final' || g.status === 'postponed') ? 60 * 60_000 : 10 * 60_000;
      },
      read: async (key) => {
        const [date, league] = key.split('/') as [string, SportsLeagueId];
        const games = await options.games(league, date);
        const matches = league !== 'nfl' && games.some((g) => g.status !== 'final' && g.status !== 'postponed') ? (options.matcher?.(league, games) ?? []) : [];
        return { games, matches };
      },
    });
  }

  /** Throws when ESPN gave nothing for any league. */
  async read(date: string, leagues: readonly SportsLeagueId[]): Promise<SportsDay> {
    const read = await Promise.allSettled(leagues.map((league) => this.#book.get(`${date}/${league}`)));
    const day: SportsDay = { date, leagues: [], missing: [] };
    read.forEach((answer, i) => {
      const league = leagues[i]!;
      const { label } = SPORTS_LEAGUES[league];
      if (answer.status === 'rejected') day.missing.push(label);
      else day.leagues.push({ league, label, ...answer.value.value, updatedAt: new Date(answer.value.at).toISOString(), staleSince: null });
    });
    if (day.leagues.length === 0) throw new Error(`ESPN gave no games for ${date}`);
    return day;
  }
}
