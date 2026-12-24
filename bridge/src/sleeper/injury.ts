/**
 * Sleeper's injury words as the short codes the matchup carries (`injuryStatus`), and which of
 * two sites' codes to show. Sleeper marks every NFL player in public, so its status can stand
 * beside a Yahoo or ESPN league's own, which is sometimes later.
 */
export function injuryCode(status: string | null | undefined): string | undefined {
  const text = status?.trim();
  if (!text) return undefined;
  switch (text.toUpperCase()) {
    case 'OUT':
      return 'O';
    case 'DOUBTFUL':
      return 'D';
    case 'QUESTIONABLE':
      return 'Q';
    case 'SUS':
    case 'SUSPENDED':
      return 'SUSP';
    case 'IR':
    case 'PUP':
      return text.toUpperCase();
    default:
      return text;
  }
}

/** Won't play: out, inactive, not active, suspended, or on a reserve list (Yahoo's IR-R, PUP-P, NFI-R…). */
const WONT_PLAY = /^(?:O|OUT|NA|INACTIVE|SUSP|IR|PUP|NFI)(?:-[A-Z]+)?$/;

/** 3 won't play, 2 doubtful, 1 questionable, 0 anything else. */
function severity(code: string | undefined): number {
  const c = code?.trim().toUpperCase() ?? '';
  if (WONT_PLAY.test(c)) return 3;
  if (c === 'D' || c === 'DOUBTFUL') return 2;
  if (c === 'Q' || c === 'QUESTIONABLE') return 1;
  return 0;
}

/** The more serious of the league's own status and Sleeper's; the league's when they're level. */
export function worseInjury(league: string | undefined, sleeper: string | undefined): string | undefined {
  return severity(sleeper) > severity(league) ? sleeper : (league ?? sleeper);
}
