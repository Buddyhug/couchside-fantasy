# Test fixtures

Real-world samples that the bridge's tests run against. Scrub every file before adding it: no passwords, tokens, client secrets, or M3U and XMLTV URLs with credentials in them.

| Folder | What goes here | First needed |
|---|---|---|
| `yahoo/` | Yahoo Fantasy API responses: league, roster, matchup, player points | Phase 1 |
| `sundays/` | Game-day recordings from `npm run record`, one `<date>.jsonl.br` per day (see `src/replay/recording.ts`) | Phase 1, now |
| `feed/` | ESPN scoreboard answers, cut down to two games to stay small | Phase 1, now |
| `epg/` | XMLTV and M3U samples from each of your sources | Phase 3, now |
| `espn/` | ESPN fantasy API answers for a public league | Phase 5 |
| `protocol/` | What the bridge sends, for the TV apps' tests to decode | Phase 1, now |

Create each folder in the change that first uses it.

## What's here

- `sundays/2026-12-10.jsonl.br`: Thursday night's MIN @ NE, recorded live from 2:41 left in the second quarter to the final (298 updates, 47 KB). The laptop recording it slept from 10:17 to 11:23 PM ET, apart from moments at 10:45 and 11:11, so most of the fourth quarter is missing.
- `yahoo/oauth-*.json`: answers from Yahoo's token endpoint, made up in the shape of Yahoo's documented sample (no real tokens): a sign-in (`oauth-token`), a refresh with a new refresh token (`oauth-refresh`) and one without (`oauth-refresh-same-token`), and Yahoo turning a refresh token down (`oauth-invalid-grant`). Two are Yahoo's own words: `oauth-invalid-authorization-code` is the answer Yahoo documents for a sign-in code that expired or was already used, and `oauth-invalid-consumer-key` is what Yahoo answered on 14 Dec 2026 for a made-up client ID. Both come with HTTP 400.
- `yahoo/api-*.json`: Fantasy API answers (`format=json`), made up throughout (leagues, teams, managers, players and keys) in the shape of Yahoo's JSON:
  - `api-leagues` and `api-teams`: the account's leagues this season, one of them without a team of its own, and its two teams.
  - `api-settings-main` (½-PPR Superflex) and `api-settings-work` (PPR).
  - `api-scoreboard`: week 14 of the main league, two matchups under way. The opponent's name has `<`, `>` and `&` in it, as user-written names can.
  - `api-roster-3` and `api-roster-8`: both rosters of one matchup, with every slot: FLEX, superflex, K, DEF, bench and IR. Each side's starters add up to its points on the scoreboard.
  - `api-token-expired`: Yahoo turning down an access token.

  Once David's Yahoo app exists, check these against real answers. Before adding a real answer here, replace every team, manager and league name: leaguemates' names stay out of the repo.
- `protocol/snapshot.json`: the `snapshot` the bridge sends for the made-up matchup and games, written by `test/live-ws.test.ts`. The TV apps' tests decode the same file, so both sides of the protocol stay in step (HANDOFF §5). After a deliberate protocol change, run `UPDATE_FIXTURES=1 npm test` and review the diff.
- `protocol/sports-nba.json`, `protocol/sports-ncaaf.json`: `sports` messages for the real Dec 21 2026 NBA evening (with channels from a made-up guide) and college football afternoon (marked stale), written by `test/match-sports.test.ts` the same way. The Shield's core tests decode them.
- `feed/games-week14.json`: week 14's games in the protocol's `Game` shape, made up to go with the made-up Yahoo matchup on a Sunday at 5:40 PM ET: the early games over, two late games live (one with PHI in the red zone), one at halftime, Sunday night still to come, and NYJ on a bye. Its teams are real, and its scores aren't.
- `feed/espn-scoreboard-*.json`: single answers from the same night. Each keeps that game and the first Sunday game: `live` (a down in progress), `redzone` (MIN 1st & 10 at the NE 15), `kickoff` (ESPN's red-zone flag during a kickoff, which the adapter ignores), `half` and `final`.
- `epg/sunday.xml`: an XMLTV guide for Sunday 20 Dec 2026, made up in the shape Channels DVR and IPTV providers write. It has games under "NFL Football" with the teams in the subtitle or the title, pregame and postgame shows, RedZone, a whip-around show with no stop time, a Monday night game past the day's end, and other football. It also has the mistakes real guides make: bare ampersands (in text and in a channel id), times in Eastern and in UTC with and without an offset, a start time that can't be read, a program with no title, CDATA, and a second title in Spanish.
- `epg/odd.xml`: an XMLTV guide with everything XML allows and few guides write, made up to check that reading a guide for one day (`during`) gives what reading all of it would. It has attributes in any order and quotes, programs that end or start right at the day's edges, stop times that can't be right, eleven programs that can't be read, and end tags and whole programs that are only text: in CDATA, comments and a processing instruction.
- `epg/playlist.m3u`: an M3U playlist in Channels DVR's shape (a `url-tvg` header; `channel-id`, `channel-number`, `tvg-chno`, `tvg-id` and a `group-title` with a comma inside its quotes). It adds what IPTV playlists have: an `#EXTGRP` line, a film and a series whose links hold made-up login placeholders (never kept), and entries with no name.
- `epg/xtream-*.json`: Xtream Codes answers, copied from the Apple TV kit's made-up fixtures in `apps/tvos/CouchsideKit/Tests/CouchsideKitTests/Fixtures/xtream/`. They hold an active, an expired and a refused account, plus live categories and streams whose ids are numbers, strings and nulls.

  The guide readers' tests use them, and so do the matcher's (`test/match-channels.test.ts`): each of the five games in `sunday.xml` has to land on its channel in `playlist.m3u`. When a real Sunday shows the matcher a listing it gets wrong, add a made-up listing of the same shape to `sunday.xml`, with a test.

  Before adding a real guide or playlist from your own sources, replace its channel names and ids with made-up ones and remove every link: a provider's links carry your login.
- `sleeper/projections-2026-15.json`: ten real rows of Sleeper's public week-15 2026 projections (`api.sleeper.app/projections/nfl/2026/15`), two QBs, RBs, WRs and TEs, a kicker and a defense, with the ADP fields dropped. Public NFL data, nothing from a league.
- `sleeper/league-ppr.json`: a made-up Sleeper league with Sleeper's default PPR `scoring_settings`. Scored by those rules, every row above lands within 0.1 of Sleeper's own `pts_ppr` (and of `pts_half_ppr` with `rec: 0.5`); `test/sleeper-scoring.test.ts` checks it.
- `sleeper/players.json`: 22 entries in the shape of Sleeper's `/players/nfl` (public NFL data, nothing from a league), plus one that doesn't parse. Hand-cut for the crosswalk tests (`test/match-crosswalk.test.ts`): Kenneth Walker III with no ESPN ID, two Josh Allens at different positions, two defenses, and Derrick Henry on his current team. The ESPN and Yahoo IDs are illustrative.
- `espn/league-2018.json` and `espn/boxscore-2018-week13.json`: real answers from ESPN's fantasy API (`lm-api-reads.fantasy.espn.com/apis/v3/games/ffl/...`) for a public 2018 league, taken from the test data of the MIT-licensed [espn-api](https://github.com/cwendt94/espn-api) project (`tests/football/unit/data/league_2018_data.json` and `league_boxscore_2018.json`, Copyright (c) 2019 Christian Wendt). Cut down to the fields the adapter reads, with only week 13's stat lines kept. Every league, team and manager name is replaced with a made-up one, two with `<`, `&` and `'` in them. Player names and points are real NFL data. The starters on each side add up to ESPN's score for it. The league answer was read after the season (scoring period 18), so the tests move it to week 13 to match the boxscore. Before 2024 ESPN sent `location` + `nickname` for a team, and since then one `name`. To add a current answer next to these, run `npm run espn-sample -- <league ID or link>` on a network that reaches ESPN (David's PC): it saves `league-<season>.json` and `boxscore-<season>-week<N>.json` in `bridge/data/espn-samples/` with only the fields the adapter reads, and every league, team and manager name and manager ID replaced (`src/espn/sample.ts`). It also says whether each side's starters add up and which fields ESPN sent that the bridge doesn't read. Look the files over, then copy them here.
