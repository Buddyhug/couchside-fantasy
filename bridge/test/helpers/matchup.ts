import { readFileSync } from 'node:fs';
import type { Game } from '../../src/feed/types.js';
import type { JsonObject } from '../../src/yahoo/json.js';
import { parseRoster, parseScoreboard, type YahooMatchup } from '../../src/yahoo/matchup.js';
import { yahooFixture } from './bridge.js';

const content = (name: string) => (yahooFixture(name) as { fantasy_content: JsonObject }).fantasy_content;

/** Week 14's games in test/fixtures/feed/games-week14.json, made up to go with the made-up Yahoo matchup. */
export function week14Games(): Game[] {
  return JSON.parse(readFileSync(new URL('../fixtures/feed/games-week14.json', import.meta.url), 'utf8')) as Game[];
}

/** The made-up matchup of team 3 against team 8, as the Yahoo reader makes it from the fixtures. */
export function fixtureMatchup(): YahooMatchup {
  const board = parseScoreboard(content('api-scoreboard'), '470.l.10001.t.3');
  if (!board) throw new Error('the scoreboard fixture has no matchup for team 3');
  return {
    ...board,
    me: { ...board.me, roster: parseRoster(content('api-roster-3'), 14) },
    opp: { ...board.opp, roster: parseRoster(content('api-roster-8'), 14) },
  };
}

/** A player's Yahoo key in the fixture matchup, by name. */
export function idOf(matchup: YahooMatchup, name: string): string {
  const player = [...matchup.me.roster, ...matchup.opp.roster].find((p) => p.name === name);
  if (!player) throw new Error(`no ${name} in the fixture matchup`);
  return player.id;
}

export const MAIN_LEAGUE = { name: 'Made-up Main League', scoring: '½-PPR Superflex' };
