import type { MatchupReader } from '../live/hub.js';
import type { LeagueSummary } from '../yahoo/leagues.js';

/** The fantasy sites the bridge reads (HANDOFF 4.11). */
export type ProviderId = 'yahoo' | 'sleeper' | 'espn';

/**
 * One fantasy site behind the bridge (HANDOFF 4.11). Each adapter reads its site and
 * answers in the bridge's own shapes, so the live hub, the league picker and the TVs never
 * need to know which site a team is on. Adding a site (ESPN next) is a new adapter plus
 * one line where the bridge lists its providers (app.ts).
 */
export interface FantasyProvider extends MatchupReader {
  readonly id: ProviderId;
  /** For messages and logs, like "Sleeper". */
  readonly label: string;
  /** Whether a league ID is this site's, such as `sleeper:…` for Sleeper. */
  owns(leagueId: string): boolean;
  /** Every league this season where the device's account on this site manages a team. */
  leagues(deviceId: string): Promise<LeagueSummary[]>;
  /**
   * Whether a failure is one the device must hear about even while other sites answer,
   * such as Yahoo taking its sign-in back. Others (the site being out) only skip this site.
   */
  mustReport?(err: unknown): boolean;
}
