import type { LeagueInfo } from '../yahoo/reader.js';
import type { LeagueSummary } from '../yahoo/leagues.js';
import type { ScoreboardMatchup, YahooMatchup } from '../yahoo/matchup.js';
import type { FantasyProvider } from './types.js';

export type ProvidersLog = { warn(details: object, message: string): void };

/**
 * Every fantasy site the bridge reads, as one reader (HANDOFF 4.11). Reads go to the site
 * that owns the league or team; the league list is every site's leagues together.
 *
 * One site failing doesn't take the others down: `leagues` skips a site that fails and
 * lists the rest, so Sleeper being out never hides your Yahoo leagues (or the other way
 * round). It throws the site's error instead when that site says the device must hear it
 * (`mustReport`, such as a Yahoo sign-out), or when no site listed any league.
 */
export class Providers {
  readonly #providers: readonly FantasyProvider[];
  readonly #log: ProvidersLog | undefined;

  constructor(providers: readonly (FantasyProvider | null | undefined)[], log?: ProvidersLog) {
    this.#providers = providers.filter((p): p is FantasyProvider => Boolean(p));
    this.#log = log;
  }

  get size(): number {
    return this.#providers.length;
  }

  /** The site that owns a league or team ID, or undefined when none is set up. */
  owner(id: string): FantasyProvider | undefined {
    return this.#providers.find((p) => p.owns(id));
  }

  async leagues(deviceId: string): Promise<LeagueSummary[]> {
    const answers = await Promise.allSettled(this.#providers.map((p) => p.leagues(deviceId)));
    const out: LeagueSummary[] = [];
    const failures: { provider: FantasyProvider; err: unknown }[] = [];
    answers.forEach((answer, i) => {
      if (answer.status === 'fulfilled') out.push(...answer.value);
      else failures.push({ provider: this.#providers[i]!, err: answer.reason });
    });
    if (failures.length === 0) return out;
    const urgent = failures.find(({ provider, err }) => provider.mustReport?.(err));
    if (urgent) throw urgent.err;
    if (out.length === 0) throw failures[0]!.err;
    for (const { provider, err } of failures) {
      this.#log?.warn({ provider: provider.id, err: errorName(err) }, "a fantasy site's leagues couldn't be read; listing the others");
    }
    return out;
  }

  async league(deviceId: string, leagueId: string): Promise<LeagueInfo | undefined> {
    return this.owner(leagueId)?.league(deviceId, leagueId);
  }

  async scoreboard(deviceId: string, leagueId: string, teamId: string): Promise<ScoreboardMatchup | null> {
    return (await this.owner(leagueId)?.scoreboard(deviceId, leagueId, teamId)) ?? null;
  }

  async rosters(deviceId: string, board: ScoreboardMatchup): Promise<YahooMatchup> {
    // Team IDs carry their site like league IDs do: `sleeper:…` for Sleeper, Yahoo's own otherwise.
    const provider = this.owner(board.me.teamId);
    if (!provider) throw new Error(`No fantasy site is set up for team ${board.me.teamId}.`);
    return provider.rosters(deviceId, board);
  }
}

/** An error's class name only: messages from a site can carry a URL or user name. */
function errorName(err: unknown): string {
  return err instanceof Error ? err.name : typeof err;
}
