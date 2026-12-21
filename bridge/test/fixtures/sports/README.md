# Sports tab fixtures (src/sports/)

ESPN's public scoreboards for leagues besides the NFL, trimmed to the fields the parser
reads (plus names, for people reading the tests). Public game data only: no fantasy
league, account or source is in them.

| File | What | Where it came from |
|---|---|---|
| `nba-2026-03-31-final.json` | 3 NBA finals, with home/away local broadcasts | A real answer of `basketball/nba/scoreboard` (Mar 31, 2026), captured by a public test project, trimmed |
| `basketball-nba-20261011.json` | One NBA final, national broadcast (NBA TV) | Real answer, Oct 11, 2026, trimmed |
| `football-2026-10-11-final.json` | One football final at a neutral site | Real answer, Oct 11, 2026 (NFL scoreboard, same format as college football), trimmed |
| `soccer-eng1-20261011.json` | Premier League full time (`STATUS_FULL_TIME`) | Real answer, Oct 11, 2026, trimmed |
| `soccer-uefachampions-20220412.json` | Champions League after extra time (`STATUS_FINAL_AET`) | Real answer, trimmed |
| `soccer-uefachampions-20240417.json` | Champions League on penalties (`STATUS_FINAL_PEN`) | Real answer, trimmed |
| `nba-live-edited.json` | The Mar 31 answer with one game in the 3rd, one at halftime, one to come, and one broken event | **Hand-edited** from the real one: statuses and scores changed |
| `football-live-edited.json` | A ranked team in the red zone (3rd & 7), a kickoff (down -1, must not count as red zone), a postponed game | **Hand-edited** from the real football answer |

The hand-edited ones follow ESPN's live shapes as the NFL adapter (src/feed/espn.ts) has
seen them on real Sundays. Replace them with real captures when there are some:
`npm run record-sports -- --once` on an evening with games on saves each league's
scoreboard to `DATA_DIR/sports-samples/`.
