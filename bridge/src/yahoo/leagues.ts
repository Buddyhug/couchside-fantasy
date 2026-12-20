import { TEAM_KEY } from './api.js';
import { isObject, members, number, resource, text, type JsonObject } from './json.js';

/** A league the device's Yahoo account has a team in this season, as GET /leagues gives it. */
export type LeagueSummary = {
  /** Yahoo's league key, such as 470.l.10001. */
  leagueId: string;
  /** Written by the league's commissioner: display text only, escaped wherever it's shown. */
  name: string;
  season: string;
  /** Such as "½-PPR Superflex". */
  scoring: string;
  /** Yahoo's team key of the account's own team, such as 470.l.10001.t.3. */
  myTeamId: string;
};

/** A league from users;use_login=1/games;game_keys=nfl/leagues. */
export type YahooLeague = { leagueKey: string; name: string; season: string };

/** What the scoring label is made from, out of league/{key}/settings. */
export type LeagueSettings = {
  receptionPoints: number;
  superflex: boolean;
  /**
   * The league's full scoring rules, points per unit of each stat, keyed by Sleeper's stat
   * names (`pass_yd`, `rec`, `rush_td`…). Only Sleeper leagues have them so far; a projection
   * source scores with them instead of `receptionPoints` when they are there.
   */
  scoringRules?: Readonly<Record<string, number>>;
};

/** The games in a users;use_login=1/games;… answer: with game_keys=nfl, the current NFL season's. */
function games(content: JsonObject): JsonObject[] {
  return members(content.users, 'user').flatMap((user) => members(user.games, 'game'));
}

/** The account's leagues this season. */
export function parseLeagues(content: JsonObject): YahooLeague[] {
  return games(content).flatMap((game) =>
    members(game.leagues, 'league').flatMap((league) => {
      const leagueKey = text(league.league_key);
      const name = text(league.name);
      if (!leagueKey || !name) return [];
      return [{ leagueKey, name, season: text(league.season) ?? text(game.season) ?? '' }];
    }),
  );
}

/** The league itself, from the answer to league/…/settings, which starts with the league's details. */
export function parseLeagueOf(content: JsonObject): YahooLeague | undefined {
  const league = resource(content.league);
  const leagueKey = text(league.league_key);
  const name = text(league.name);
  return leagueKey && name ? { leagueKey, name, season: text(league.season) ?? '' } : undefined;
}

/** The account's own teams this season, by league key, from users;use_login=1/games;game_keys=nfl/teams. */
export function parseMyTeams(content: JsonObject): Map<string, string> {
  const teams = new Map<string, string>();
  for (const game of games(content)) {
    for (const team of members(game.teams, 'team')) {
      const teamKey = text(team.team_key);
      if (teamKey && TEAM_KEY.test(teamKey)) teams.set(leagueKeyOf(teamKey), teamKey);
    }
  }
  return teams;
}

/** The league a team key belongs to: 470.l.10001.t.3 → 470.l.10001. */
export function leagueKeyOf(teamKey: string): string {
  return teamKey.replace(/\.t\.\d+$/, '');
}

/**
 * Points per reception and whether there's a superflex spot. Receptions are found by
 * name among the league's stat categories, then their points among its stat modifiers.
 */
export function parseSettings(content: JsonObject): LeagueSettings {
  const settings = resource(resource(content.league).settings);
  const positions = members(settings.roster_positions, 'roster_position').map((p) => text(p.position));
  const stats = (node: JsonObject[keyof JsonObject] | undefined) => members(isObject(node) ? node.stats : undefined, 'stat');
  const receptions = stats(settings.stat_categories).find((s) => text(s.name) === 'Receptions' || text(s.display_name) === 'Rec');
  const receptionId = receptions ? text(receptions.stat_id) : undefined;
  const modifier = stats(settings.stat_modifiers).find((s) => receptionId !== undefined && text(s.stat_id) === receptionId);
  return {
    receptionPoints: modifier ? (number(modifier.value) ?? 0) : 0,
    superflex: positions.includes('Q/W/R/T'),
  };
}

/** How the TV names a league's scoring: "PPR", "½-PPR Superflex", "Standard". */
export function scoringLabel({ receptionPoints, superflex }: LeagueSettings): string {
  const perReception =
    receptionPoints === 1 ? 'PPR' : receptionPoints === 0.5 ? '½-PPR' : receptionPoints > 0 ? `${receptionPoints}-PPR` : 'Standard';
  return superflex ? `${perReception} Superflex` : perReception;
}
