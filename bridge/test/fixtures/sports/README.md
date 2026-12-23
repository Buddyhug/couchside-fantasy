# Sports tab fixtures (src/sports/)

ESPN's public scoreboards for leagues besides the NFL, trimmed to the fields the parser
reads (plus names, for people reading the tests). Public game data only: no fantasy
league, account or source is in them.

| File | What | Where it came from |
|---|---|---|
| `nba-2026-12-21.json` | Tonight's 10 NBA games, all to come, with national (NBCSN) and local broadcasts | **Real capture from David's PC** (`npm run record-sports -- --once`, Dec 21, 2026, 2:03 PM ET), trimmed |
| `nhl-2026-12-21.json` | 5 NHL games to come; NHL Net, ESPN+ and teams' local channels | Real capture, same run, trimmed |
| `ncaaf-2026-12-21.json` | A college game in the 4th quarter (4th & 1, not the red zone), 6 finals (one in 2OT, ranked teams), 5 to come | Real capture, same run: the live game, the first 6 finals and the first 5 to come of 51 |
| `nba-2026-03-31-final.json` | 3 NBA finals, with home/away local broadcasts | A real answer of `basketball/nba/scoreboard` (Mar 31, 2026), captured by a public test project, trimmed |
| `basketball-nba-20261011.json` | One NBA final, national broadcast (NBA TV) | Real answer, Oct 11, 2026, trimmed |
| `football-2026-10-11-final.json` | One football final at a neutral site | Real answer, Oct 11, 2026 (NFL scoreboard, same format as college football), trimmed |
| `soccer-eng1-20261011.json` | Premier League full time (`STATUS_FULL_TIME`) | Real answer, Oct 11, 2026, trimmed |
| `soccer-uefachampions-20220412.json` | Champions League after extra time (`STATUS_FINAL_AET`) | Real answer, trimmed |
| `soccer-uefachampions-20240417.json` | Champions League on penalties (`STATUS_FINAL_PEN`) | Real answer, trimmed |
| `standings.json` | Each league's standings (`/apis/v2/sports/…/standings`), one key per league. The NBA's is whole, the others are 3 teams a table and up to 4 tables a level | Real answers from the 2026-27 season (MLB and MLS: 2026), kept by public test projects (sportsdataverse/hoopR-nba-raw for the NBA, WillLuffey/homeplate for the rest), trimmed |
| `nba-live-edited.json` | The Mar 31 answer with one game in the 3rd, one at halftime, one to come, and one broken event | **Hand-edited** from the real one: statuses and scores changed |
| `football-live-edited.json` | A ranked team in the red zone (3rd & 7), a kickoff (down -1, must not count as red zone), a postponed game | **Hand-edited** from the real football answer |

The three Dec 21 captures also keep what a game's page shows: venue, notes, odds, records,
scores by period and each category's first leader. No basketball or hockey game was on
then, so where ESPN lists those leaders during a game is an assumption.

The hand-edited ones follow ESPN's live shapes as the NFL adapter (src/feed/espn.ts) has
seen them on real Sundays. The Dec 21 captures confirmed the shapes (every event parsed).
Replace the hand-edited ones with real captures of halftime and a red-zone drive when there are some:
`npm run record-sports -- --once` on an evening with games on saves each league's
scoreboard to `DATA_DIR/sports-samples/`.

`football-drives-edited.json` is **hand-made** in the shape of ESPN's game summary (`/apis/site/v2/sports/football/nfl/summary?event=ID`, its `drives.previous` and `drives.current`), from how ESPN's drive objects are known to look. No real capture of it exists yet: the container can't reach ESPN. Replace it with a real one from a game day, and check that `start.text` and `end.text` read like "KC 25" and that `result` is one of TD, FG, PUNT, INT, FUMBLE, DOWNS, MISSED FG, END OF HALF.
