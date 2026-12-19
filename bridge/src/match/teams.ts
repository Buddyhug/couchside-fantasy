/**
 * The 32 NFL teams as TV guides name them (HANDOFF 4.3: "Note the dataset in code").
 *
 * `abbr` is ESPN's, as the game feed gives it (`TeamRef.abbr`). `place` and `nickname`
 * are how listings usually write a team; `aliases` holds the other names they use. Two
 * places are shared, New York and Los Angeles, so a place alone never settles which
 * team a listing means. All 32 abbreviations and nicknames were checked against ESPN's
 * scoreboard on 14 Dec 2026 (the feed fixtures and the 10 Dec recording).
 */
export type NflTeam = { abbr: string; place: string; nickname: string; aliases: string[] };

export const NFL_TEAMS: readonly NflTeam[] = [
  { abbr: 'ARI', place: 'Arizona', nickname: 'Cardinals', aliases: [] },
  { abbr: 'ATL', place: 'Atlanta', nickname: 'Falcons', aliases: [] },
  { abbr: 'BAL', place: 'Baltimore', nickname: 'Ravens', aliases: [] },
  { abbr: 'BUF', place: 'Buffalo', nickname: 'Bills', aliases: [] },
  { abbr: 'CAR', place: 'Carolina', nickname: 'Panthers', aliases: [] },
  { abbr: 'CHI', place: 'Chicago', nickname: 'Bears', aliases: [] },
  { abbr: 'CIN', place: 'Cincinnati', nickname: 'Bengals', aliases: [] },
  { abbr: 'CLE', place: 'Cleveland', nickname: 'Browns', aliases: [] },
  { abbr: 'DAL', place: 'Dallas', nickname: 'Cowboys', aliases: [] },
  { abbr: 'DEN', place: 'Denver', nickname: 'Broncos', aliases: [] },
  { abbr: 'DET', place: 'Detroit', nickname: 'Lions', aliases: [] },
  { abbr: 'GB', place: 'Green Bay', nickname: 'Packers', aliases: [] },
  { abbr: 'HOU', place: 'Houston', nickname: 'Texans', aliases: [] },
  { abbr: 'IND', place: 'Indianapolis', nickname: 'Colts', aliases: [] },
  { abbr: 'JAX', place: 'Jacksonville', nickname: 'Jaguars', aliases: ['Jags'] },
  { abbr: 'KC', place: 'Kansas City', nickname: 'Chiefs', aliases: [] },
  { abbr: 'LV', place: 'Las Vegas', nickname: 'Raiders', aliases: [] },
  { abbr: 'LAC', place: 'Los Angeles', nickname: 'Chargers', aliases: [] },
  { abbr: 'LAR', place: 'Los Angeles', nickname: 'Rams', aliases: [] },
  { abbr: 'MIA', place: 'Miami', nickname: 'Dolphins', aliases: [] },
  { abbr: 'MIN', place: 'Minnesota', nickname: 'Vikings', aliases: [] },
  { abbr: 'NE', place: 'New England', nickname: 'Patriots', aliases: ['Pats'] },
  { abbr: 'NO', place: 'New Orleans', nickname: 'Saints', aliases: [] },
  { abbr: 'NYG', place: 'New York', nickname: 'Giants', aliases: [] },
  { abbr: 'NYJ', place: 'New York', nickname: 'Jets', aliases: [] },
  { abbr: 'PHI', place: 'Philadelphia', nickname: 'Eagles', aliases: [] },
  { abbr: 'PIT', place: 'Pittsburgh', nickname: 'Steelers', aliases: [] },
  { abbr: 'SF', place: 'San Francisco', nickname: '49ers', aliases: ['Niners'] },
  { abbr: 'SEA', place: 'Seattle', nickname: 'Seahawks', aliases: [] },
  { abbr: 'TB', place: 'Tampa Bay', nickname: 'Buccaneers', aliases: ['Bucs'] },
  { abbr: 'TEN', place: 'Tennessee', nickname: 'Titans', aliases: [] },
  { abbr: 'WSH', place: 'Washington', nickname: 'Commanders', aliases: [] },
];
