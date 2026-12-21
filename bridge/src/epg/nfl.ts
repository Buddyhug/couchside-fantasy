import { NFL_TEAMS } from '../match/teams.js';
import type { GuideProgram } from './types.js';

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * Words that put a program in the running for an NFL game: the league, football, the
 * ways NFL games are sold, and every team's nickname and alias. Places alone aren't
 * enough ("Dallas" is in plenty of news), so they're left to the matcher. It errs toward
 * keeping too much: other football, and pregame and postgame shows, stay in, and the
 * matcher sorts them out.
 */
const NFL_WORDS = new RegExp(
  `\\b(?:${['NFL', 'football', 'Sunday Ticket', 'Red ?Zone', ...NFL_TEAMS.flatMap((t) => [t.nickname, ...t.aliases]).map(escape)].join('|')})\\b`,
  'i',
);

/** Whether a program's title, subtitle, description or categories could be about the NFL. */
export function aboutTheNfl(program: GuideProgram): boolean {
  return (
    NFL_WORDS.test(program.title) ||
    (program.subTitle !== undefined && NFL_WORDS.test(program.subTitle)) ||
    (program.desc !== undefined && NFL_WORDS.test(program.desc)) ||
    (program.categories ?? []).some((c) => NFL_WORDS.test(c))
  );
}

/** When a program is on, in ms. Without a stop time, it counts as on for 4 hours. */
export function airtime(program: GuideProgram): { start: number; stop: number } {
  const start = Date.parse(program.start);
  return { start, stop: program.stop ? Date.parse(program.stop) : start + 4 * 3_600_000 };
}

/** Whether a program is on at any time between `from` and `to` (ms). */
export function onBetween(program: GuideProgram, from: number, to: number): boolean {
  const { start, stop } = airtime(program);
  return start < to && stop > from;
}
