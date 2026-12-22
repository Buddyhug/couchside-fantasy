import type { Game } from '../feed/types.js';
import type { SportsGame, SportsStatus } from './types.js';

/**
 * The game feed's NFL games (src/feed/, or a replay) as Sports tab games, so the tab's NFL
 * is the same as the rest of the bridge's, recorded day included. The NFL's channels come
 * in `matches`, as they always have.
 */
export function nflSportsGames(games: readonly Game[]): SportsGame[] {
  return games.map((g) => {
    const status: SportsStatus = g.status;
    const out: SportsGame = {
      id: g.id,
      league: 'nfl',
      start: g.kickoff,
      status,
      detail: detailOf(g),
      home: { id: g.home.abbr, abbr: g.home.abbr, name: g.home.name, displayName: g.home.name, score: g.homeScore },
      away: { id: g.away.abbr, abbr: g.away.abbr, name: g.away.name, displayName: g.away.name, score: g.awayScore },
      broadcasts: [],
    };
    if (g.line) out.line = g.line;
    if (g.overUnder !== undefined) out.overUnder = g.overUnder;
    const x = g.extras;
    if (x?.venue) out.venue = x.venue;
    if (x?.note) out.note = x.note;
    if (x?.leaders) out.leaders = x.leaders;
    for (const side of ['home', 'away'] as const) {
      if (x?.[side].record) out[side].record = x[side].record;
      if (x?.[side].color) out[side].color = x[side].color;
      if (x?.[side].logo) out[side].logo = x[side].logo;
      if (g.status !== 'pre' && x?.[side].periods) out[side].periods = x[side].periods;
    }
    if (g.quarter !== undefined) out.period = g.quarter;
    if (g.status === 'live' && g.clock) out.clock = g.clock;
    if (g.status === 'live') {
      if (g.offense) out.possession = g.offense;
      out.redZone = g.redZone;
      if (g.down !== undefined) {
        const nth = ['1st', '2nd', '3rd', '4th'][g.down - 1];
        const spot = g.yardLine ? ` at ${g.yardLine}` : '';
        out.downDistance = g.distance !== undefined ? `${nth} & ${g.distance}${spot}` : `${nth} down${spot}`;
      }
    }
    return out;
  });
}

function detailOf(g: Game): string {
  const q = g.quarter === undefined ? '' : g.quarter > 4 ? 'OT' : `Q${g.quarter}`;
  switch (g.status) {
    case 'pre':
      return '';
    case 'half':
      return 'Halftime';
    case 'final':
      return g.quarter !== undefined && g.quarter > 4 ? 'Final/OT' : 'Final';
    case 'live':
      return [q, g.clock].filter(Boolean).join(' ');
  }
}
