import type { GuideProgram } from './types.js';

/**
 * Words that put a program in the running for a Sports tab game (src/match/sports.ts): the
 * leagues and sports it shows. Live guides keep these besides the NFL's (match/guides.ts),
 * so their memory grows by a day of sports listings, not the whole guide. Like aboutTheNfl,
 * it errs toward keeping too much; the matcher sorts it out.
 */
const SPORTS_WORDS = /\b(?:NBA|basketball|NHL|hockey|MLB|baseball|college football|NCAA|CFB|soccer|futbol|fútbol|Premier League|EPL|MLS|Champions League|UEFA|UCL)\b/i;

/** Whether a program's title, subtitle, description or categories could be about a Sports tab league. */
export function aboutSports(program: GuideProgram): boolean {
  return (
    SPORTS_WORDS.test(program.title) ||
    (program.subTitle !== undefined && SPORTS_WORDS.test(program.subTitle)) ||
    (program.desc !== undefined && SPORTS_WORDS.test(program.desc)) ||
    (program.categories ?? []).some((c) => SPORTS_WORDS.test(c))
  );
}
