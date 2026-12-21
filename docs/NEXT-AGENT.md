# Next agent: start here

*Last updated: Dec 21, 2026, 20:35 UTC, by Claude (thread "Review and improve the Sports tab plan"): Sports tab (#131–#137) and the rearranged Fantasy page (#140) are on main; David installed e265212 on the Shield but it isn't paired, so the Sports tab now shows scores without pairing (PR `fix/sports-unpaired`). Update this file in the same PR whenever a PR merges or a thread's state changes.*

This is a cold-start handoff for any AI agent (Claude, Gemini or another) that picks up Couchside without the earlier conversations. Read it first. Then read `CLAUDE.md` (the working rules), `HANDOFF.md` (the design) and `docs/bridge-api.md` (the protocol). Where they differ, `CLAUDE.md` wins on rules and `docs/bridge-api.md` wins on the protocol.

## What Couchside is

It's a fantasy-football companion for live TV.
- **Bridge** (`bridge/`, Node 24 / TypeScript, Fastify, SQLite): reads Yahoo (and Sleeper) fantasy data and ESPN's NFL scoreboard, then pushes matchups and games to TVs over a WebSocket.
- **Shield app** (`apps/androidtv/`, Kotlin): the main TV since Dec 11.
- **Apple TV app** (`apps/tvos/`): paused at Phase 0.
- **iPhone companion** (`apps/ios/`): compiles on a GitHub Mac since #68 (`.github/workflows/ios.yml`, push-only, archive checked by `apps/ios/scripts/check-archive.sh`). It has never run on an iPhone or simulator: that needs the Apple Developer Program. It sends `hello {teams:true}`, switches between followed teams from a strip on the Matchup tab, and can add/remove public or private ESPN leagues (`/device/espn` and `/device/espn/cookies`).

The owner is David (GitHub `Buddyhug`). He has no Mac.

**Source of truth: GitHub `Buddyhug/couchside-fantasy`, branch `main`.** David's PC copy (`C:\Users\dtrue\couchside-fantasy`) was brought up to main on Dec 20, but it falls behind whenever PRs merge.

## State of main (see "Recently merged" for the latest PR)

- Bridge: all tests pass (`cd bridge && npm ci --ignore-scripts && npm test`, then `npm run typecheck`). CI: `bridge.yml` (tests, plus a `docker compose up` → `/health` job).
- Shield: `:core:test :app:assembleDebug` pass on GitHub (`androidtv.yml`). The container can't build Android, because dl.google.com is blocked, so rely on CI.
- **The bridge runs on David's Windows PC** (`C:\Users\dtrue\couchside-fantasy\bridge`, `npm run dev`, port 8787), since Dec 20. Phones and the Shield reach it over **Tailscale Serve** (`tailscale serve --bg 8787`); its https address is `PUBLIC_URL` in David's `bridge/.env`. Don't write that address, or anything from `.env`, into the repo. David made `.env` himself (`ADMIN_TOKEN`, `COMMISSIONER_PIN`, `TOKEN_ENCRYPTION_KEY`, `ESPN_S2`/`ESPN_SWID`, `PUBLIC_URL`, Yahoo client ID and secret). Never ask for secret values, and never write `.env`.
- **Two bridge addresses on the Shield (Dec 21, PR for "local then Tailscale"):** Settings → Fantasy has a main address (home network, e.g. `http://<PC LAN IP>:8787`) and an optional **Fallback address** (the Tailscale https one). The WebSocket tries the main one first; a failure tries the fallback at once, and if both fail it waits (1, 2, 4… 30 s) and starts at the main one again. While on the fallback, the TV asks the main address's `/health` every 20 s and moves the socket back when it answers. HTTP calls that can't reach the active address try the other one and move the socket if it works. Logic: core `BridgeFailover.kt` (tests), wiring in `FantasyModel.kt`. The device token belongs to the bridge, not an address, so it works on both and stays when either address is edited to one the TV already had; a different host with no match still clears it. Not yet tried on the Shield.
- **Port 8787 clash:** a Gemini/Antigravity demo bridge running in WSL once took port 8787 on the PC and hid the real bridge. It's stopped now. Before starting a second bridge, check nothing else listens there (`netstat -ano | findstr :8787` in PowerShell); use another `PORT` for experiments.
- **Yahoo:** pairing through the Yahoo sign-in works. Reading leagues answers **403 until Yahoo approves Fantasy API access**: David applied on Dec 20 at https://sports.yahoo.com/developer/access/ (Yahoo reviews by hand, with no timeline). Until then, use ESPN and Sleeper leagues, and the demo league for TV tests. When approved, run `npm run check`, then `npm run follow`.
- **Shield:** **unverified.** Gemini (Antigravity) wrote that the release APK (`app-release.apk`, R8, signed with David's PC debug key) was tried on the Shield on Dec 20, 2026: live playback, AC-3/Dolby audio, 3 streams in 2×2 Multiview, the bridge health check, the top bar, the full-screen guide and categories drawer, TV Insights, Movies/Shows with Cast/Actor screens, unified Search and the 4-category Settings. David hasn't confirmed that he ran those tests, and #117–#121 merged after it, so treat all of it as untested until he does. Also still to try: the Fantasy overlay with live Yahoo/ESPN/Sleeper data, and audio-follows-red-zone.
- Recently merged:
  - #66: admin console, Commissioner's Room and standings now locked.
  - #67: HANDOFF 4.10/4.11 design notes.
  - #70: game feed backoff, `feed` stale message, "Scores ● Delayed" on the Shield.
  - #71: GroupMe webhook off without a secret.
  - #72: the bridge closes sockets that have gone quiet.
  - #69: Sleeper projections scored by each league's own rules, and a Sleeper username per device (`/device/sleeper`, migration 10 `sleeper_accounts`).
  - #74: `/health` reports the ESPN feed (`games.feed`), and `npm run check` flags a failing feed.
  - #75, #76: this file.
  - #77: Commissioner PIN guessing locked out. After 5 wrong PINs per address in 15 minutes, every PIN from that address gets 429 (`src/commissioner/pin.ts`, shared with standings).
  - #73: following up to 8 teams with a switcher on the bridge and the Shield (HANDOFF 4.10). It adds migration 11 `device_teams`, the `teams` snapshot field, `teamKey` on messages, `team.select`, and `/device/teams`. The old protocol still works for clients that don't send `hello {teams:true}`.
  - #68: HANDOFF §7 ticks only boxes with evidence (6 of 24); the iPhone app compiles on a GitHub Mac (`ios.yml`).
  - #80, #81: on the Shield, Left focuses the island and Up/Down switch teams; a Cycle teams setting (off by default) rotates through live teams every 10 seconds.
  - #82: iPhone multi-team: a team strip on the Matchup tab, `hello {teams:true}`, unread badges, Live Activity follows the switch.
  - #84: Shield red-zone alerts and auto-follow rank drives by tier: the active team's starters, then other followed teams' (labeled), then the active team's opponents (`AlertCenter.TIER_*`).
  - #85: the Shield's Fantasy Guide ranks games by every followed team's distinct starters and tags other teams' players with their league (`FantasyGuide.cards(..., teams, activeTeamKey)`).
  - #86: a Shield scoring alert for a player on several followed teams shows every side, `+6.5 Team A · −6.0 Team B`, each by its league's points (`Stakes.kt`, 90-second window; name + NFL team matching until the 4.11 crosswalk).
  - #88: player crosswalk (HANDOFF 4.11, `bridge/src/match/crosswalk.ts`): Sleeper's `/players/nfl` read daily, Sleeper's ESPN/Yahoo IDs, then a unique name + team + position match. Every `FantasyPlayer` carries `pid` (Sleeper's player ID); the Shield's `Stakes.playerKey` uses it.
  - Sleeper failures are named and retried: `sleeper_unavailable` (retried in 30 to 60 seconds) and `sleeper_error`, instead of "couldn't read from Yahoo" and a 5-minute wait. The Shield's status line names the matchup's provider.
  - `FantasyProvider` interface and `Providers` registry (`bridge/src/providers/`), replacing `sleeper/combined.ts`. `GET /leagues` keeps listing Yahoo leagues while Sleeper is out, and the other way round.
  - #91: Sleeper username from the TV (Teams menu → Sleeper username…, and Fantasy settings) and from the phone's page after the Yahoo sign-in (`POST /pair/sleeper`, one-time 15-minute ticket), both through `saveSleeperUsername` in `bridge/src/sleeper/routes.ts`.
  - Public ESPN leagues on the bridge (`bridge/src/espn/`, migration 12 `espn_leagues`, `/device/espn` routes, `espn_unavailable`/`espn_private`/`espn_error` on the WebSocket).
  - Private ESPN leagues: `espn_s2`/`SWID` per device (migration 13 `espn_cookies`, sealed), `/device/espn/cookies`, the pairing page's "Private league?" boxes, and `ESPN_S2`/`ESPN_SWID` in `.env` for devices without their own. `espn_denied` when ESPN turns them down.
  - #96: Shield TV guide and Live TV. Guide tags count every followed team (core `GuideStakes`, from `FantasyGuide.cards`), a game's program cells get a stripe and tag when they air at kickoff, a NOW line, Channel Up/Down/Page/L1/R1 paging and Rewind/Fast-forward hour jumps (`GuideGrid.page`/`jump`). Live TV has a "TV guide" row per source and "Open in TV guide" on a folder's menu; Quick-Tune ranks by every team. Not yet tried on the Shield.
  - #94: add a public ESPN league from the TV (Teams menu → ESPN league…: type the ID or paste the link, pick the team, and the TV follows it; change team or remove there too; Fantasy settings has an add row) and from the phone's page after the Yahoo sign-in (`POST /pair/espn`, same ticket as the Sleeper step). Core `EspnLeagues.kt`; long `ActionMenu`s scroll now.
  - #97, #100: bridge stale-first returning-TV snapshots, shared weekly Sleeper projections with `ProjectionSource.warmWeek`, and concurrent Sleeper roster/league loads.
  - #98, #99: Shield R8-optimized release build (`app-release.apk`, signed with debug key), `SpoilerBuffer.displayed` object identity, draw-phase blinking dots/spinner, overlay redraw elimination, and cheaper guide tags.
  - #101: Shield Live TV unified hub (`LiveTvScreen.kt` — categories, channels, muted preview, Channels/Guide switch).
  - #102: iPhone Live Activity only pushes updates when displayed state changes; skip redraws on unchanged WebSocket connection state.
  - #103, #104, #105: ESPN `mSettings` scoring rules mapping (`scoringRules`), ESPN native per-player weekly projections wired into `LiveHub` (Sleeper fallback), and ESPN league standings (`fetchEspnStandings` + `readBoxscores`).
  - #106: iPhone ESPN League UI (`apps/ios/CouchsideCompanion/EspnLeaguesView.swift`): add/remove public ESPN leagues by ID or URL, pick team (`mine` highlighted), and set/clear sealed private-league cookies (`espn_s2`/`SWID`) via `/device/espn` and `/device/espn/cookies`.
  - #107–#115 (Antigravity): Shield full-screen TV guide with a 3-hour timeline, a categories drawer (Recent, Favorites, All, Folders), a reordered top bar with the TV Guide and a Sources gear, 4-category Settings with Fantasy Stats and a Commissioner hub, TV Insights overlay with cast shelves and search by actor, and top-bar pill fixes. Reported as tried on the Shield Dec 20, 2026 by Gemini; unconfirmed by David.
  - #117: unified Search into one screen (`openSearch()` opens `Screen.Search` directly; removed duplicate inline Movies/Shows search bars).
  - #118: standalone 2×2 Live TV Multiview (`📺 2×2 Live Multiview` in the player OK menu, Arrows move, OK switches audio, CH± swaps tile channel, Menu full-screen, Back exit); respects `source.maxStreams`. Gemini reported 3 smooth streams on the Shield on Dec 20, 2026 (unconfirmed by David; 3 is the provider's limit). #119 caps tiles at `source.maxStreams`, not yet installed on the Shield.
  - #122: guide auto-mapper (StreamForge port plan, feature 1). Channels without a usable `tvg-id` get one from the guide's channel names (`bridge/src/epg/automap.ts`): id in other letter case, tidied name, then a close name (0.85 Dice, same numbers and feed). Used live, in replays and `npm run matches`; `npm run check` counts them.
  - #123: event channels (port plan, feature 2). Channels named for a game ("NFL 03: Rams @ Cowboys 1:00 PM ET") match it without listings (`bridge/src/match/events.ts`); a date or time in the name must agree with the kickoff.
  - #124: per-source guide offset (port plan, feature 3): `XTREAM_GUIDE_OFFSET_HOURS` / `M3U_GUIDE_OFFSET_HOURS` (-12 to 12, steps of 0.25) move a source's programs as its guide is read.
  - #125: stream ranking (port plan, feature 4): `streamRank` orders a game's channels within a source 4K, 1080/FHD, HD/720p, unsaid, SD (50/60 fps a little ahead, "Backup"/"ALT" a little behind). The Shield's Stream Guardian follows that order, skipping unhealthy channels.
  - #126: home market (port plan, feature 5): `HOME_MARKET` (default `new-york`, the tri-state area) puts that market's stations first among a game's channels from one source.
  - #120: ESPN scoring map fix (Claude, after auditing #103): D/ST points-allowed tiers keep ESPN's edges (14–17, 18–21, 22–27, 35–45, 46+; Sleeper's projected raw `pts_allow` picks the tier in `scoreByRules`), yards-allowed tiers 128–136 map to Sleeper's `yds_allow_*`, 68 is fumbles (73 is turnovers, unmapped), and `def_td` comes from 94, else 93/103/104. Only used when ESPN sends no projection of its own for a player.
  - #127 (Antigravity): Shield Fantasy Hub cards, pills and chips scale a little on focus without being clipped (horizontal padding moved into the lists' `contentPadding`). Audited by Claude Dec 21: fine; not yet tried on the Shield.
  - #128 (Claude): `npm run espn-sample` saves a real ESPN league as a scrubbed fixture (`bridge/src/espn/sample.ts`, `bridge/src/cli/espn-sample.ts`) and updates `NEXT-AGENT.md` / `HANDOFF.md`.
  - #129: Gemini (Antigravity) wrap-up and handoff back to Claude (docs only).
  - #131 (Claude): Sports tab step 1 of 5, the bridge's multi-league scoreboard (`bridge/src/sports/`, `sports` WebSocket message, `GET /sports`, `SPORTS_LEAGUES`, `npm run record-sports`, replay). Real Dec 21 NBA, NHL and college scoreboards from David's PC are fixtures since step 2.
  - #133 (Claude): Sports tab step 2 of 5, channels for every league's games (`bridge/src/match/sports.ts`: listings, event channels, then ESPN's network names with HOME_MARKET for ABC/CBS/FOX/NBC), `matches` on each `sports` league; the NFL matcher turns down other sports' programs. Not yet tried against David's real guides.
  - #135 (Claude): Sports tab step 3 of 5, the Shield core reads `sports` messages (`core/.../sports/`: `SportsModels`, `SportsStore`, `SportsBoard` ranking by fantasy stakes from `FantasyGuide.cards`); the bridge writes `protocol/sports-*.json` for the Shield's tests.
  - #132 (Claude): Shield Settings restyled as grouped rows (Chillio/AnyTV style). Not yet checked on the Shield.
  - #134 (Claude): Shield remote redesign: press, double press and hold on each key (`core/.../RemoteGestures.kt`); double press OK in the Live TV list adds a favorite, double press OK in the player goes to the last channel, double press Back leaves the player. Not yet checked on the Shield.
  - #136 (Claude): Sports tab step 4 of 5, the Shield's Sports tab (`ui/SportsScreen.kt`, between Shows and Fantasy): league buttons, spotlight with Watch and Pick channel, Live now, Coming up, Finals; the hello sends `sports: true`. Not yet tried on the Shield.
  - #137 (Claude): Sports tab step 5 of 5, games picked on the Sports tab (Add to Multiview, or OK twice) open in the existing 2×2 Live Multiview (`Screen.Player(multiview = true)`). Not yet tried on the Shield.
  - #140 (Claude): the Fantasy page rearranged around the matchup like the mockup (core `FantasyPage.kt`). David installed it Dec 21 but his TV isn't paired (Yahoo leagues still 403), so he sees only the no-matchup card and the League row.
  - #121: Shield claims audit (Claude): HANDOFF's Phase 1 "plays David's own source" box unticked and the Dec 20 Shield results marked unverified until David confirms them. The live 2×2 Multiview keeps its tiles when Android rebuilds the screen (`liveMultiviewSlots` is saved), and closes instead of leaving a black screen when no tile's channel is left.

## Open PRs and who owns them

| PR | What | Owner (project thread) | State |
|---|---|---|---|
| `fix/sports-unpaired` | Sports tab shows scores on a TV that isn't paired (bridge `GET /sports` answers without a token, with no `matches`; the Shield reads it every 30 s). #140 (Fantasy page) merged Dec 21 20:13 UTC. Merges itself on green CI. Other threads may have their own PRs: check GitHub. | Claude | CI |

Closed without merging: #130 (Gemini's Shield Sports tab, branch `feat/sports-page` kept for parts). David chose (Dec 21) to rebuild it through the bridge, now done (#131, #133, #135, #136, #137): 1 bridge scoreboard for every league, 2 bridge channel matching for any sport (network-name tier + HOME_MARKET), 3 Shield `SportsStore` and ranking (stakes from `FantasyGuide.cards`), 4 Shield Sports tab screen (reuses #130's layout), 5 the existing Multiview takes picked games. No new Multiview screen, and the Shield never polls ESPN itself.

## Gemini (Antigravity) wrap-up — Dec 21, 2026

- **What Gemini changed:** All prior Gemini/Antigravity PRs (`#107–#115`, `#117–#119`, and `#127`) are already merged to `main` and audited by Claude. No new code work was started after `#127`, and the Antigravity checkout has no uncommitted changes or unpushed feature branches.
- **Open PRs:** Only `docs/gemini-handoff-dec21` (this handoff note), left open for Claude to review and ask David before merging. No other PRs are open on GitHub.
- **Known bugs / caveats:**
  - All Dec 20–21 Shield UI/Multiview/Fantasy Hub changes (`#107–#115`, `#117–#119`, `#121`, `#127`) are still **unverified on-device by David**; `HANDOFF.md` boxes were intentionally left untouched.
  - Shield multiview decode limit beyond 3 streams is still unmeasured (3 was the provider connection limit).
  - Real 2026 ESPN public/private league responses and the StreamForge-ported bridge features (`#122–#126`) have not yet been exercised against David's live sources/leagues.
- **What Gemini would do next:** Follow "Next tasks, in order" below—starting with pulling `main` on David's Windows PC, restarting the bridge, rebuilding/installing `app-release.apk` on the Shield to verify playback, live UI, 2×2 Multiview, and Fantasy Hub focus scaling, then running `npm run espn-sample` against David's real ESPN league to capture a scrubbed 2026 fixture.

**Migrations:** 10 is `sleeper_accounts` (#69), 11 is `device_teams` (#73), 12 is `espn_leagues` (#93) and 13 is `espn_cookies` (private ESPN leagues). The next one is 14. Migrations are append-only: never edit one that's already on main, and check main's highest number just before merging.

## Rules (non-negotiable)

1. **Green CI before merge.** On Dec 19 many PRs were merged with red CI. Don't repeat that. A failing job gets fixed at its root cause. Never skip, disable or weaken a test to get green. Squash-merge.
2. **No secrets anywhere.** That covers code, logs, fixtures, commits, PR text and chat: Yahoo client secret and tokens, ESPN `espn_s2`/`SWID`, APNs key, IPTV credentials, M3U URLs with passwords, device tokens, `ADMIN_TOKEN`, `COMMISSIONER_PIN`. Use `.env`, with placeholders only in `.env.example`. Game-day recordings in `bridge/data/recordings/` hold real league data, so never commit them.
3. **No public hosting.** The bridge runs at home, and phones reach it over Tailscale (HANDOFF §6). Don't add Fly.io, Render, Heroku or other public deploy files. They were removed on purpose in #66. Admin and Commissioner pages stay off unless their token or PIN is set.
4. **Don't tick HANDOFF boxes without evidence.** A box gets ticked only with a CI job or a dated "tried on <date>" note that proves it. "Built" isn't "verified". Nothing has been tried on a real Sunday with a real league yet.
5. **Read-only on fantasy providers.** Never change rosters, lineups or anything else on Yahoo, ESPN or Sleeper.
6. **No unlicensed streams.** Don't add channels, providers or anything that points to or ranks unlicensed streaming services. Couchside ships empty.
7. **Escape user-written text.** League, team and owner names are user-written: escape them in HTML, and show them as plain text on TVs.
8. **One module per PR**, with tests that use fixtures in `bridge/test/fixtures/`. Update `docs/bridge-api.md` in the same PR that changes the protocol. When Shield `core` logic that mirrors CouchsideKit changes, change both or note the difference in `apps/androidtv/README.md`.
9. **The Shield is shared.** Before sending adb keys, check that Couchside is in front (`adb shell dumpsys activity activities | grep mResumedActivity`).
10. Don't open, merge or push to another thread's PR unless that work is handed to you. Check this table first.

## Next tasks, in order

1. **Test on the Shield (needs David).** Install latest `main` (`cd apps\androidtv`, then `.\gradlew :app:assembleRelease`, then `adb install -r app\build\outputs\apk\release\app-release.apk`; see `CLAUDE.md` for `JAVA_HOME`/`ANDROID_HOME`). Check that Couchside is in front before sending adb keys. Try playback, AC-3, VOD, the overlay, pairing, and the Live TV/guide screens from #96, #101 and #107–#121, plus 2×2 Live Multiview (#118, #119, #121). Fix what breaks, one PR each, green CI first.
2. **Follow ESPN and Sleeper leagues meanwhile.** From the Shield's Teams menu (ESPN league…, Sleeper username…) or the pairing page. Private ESPN leagues use `ESPN_S2`/`ESPN_SWID` from `.env`. This is the first test against real ESPN answers: if a field differs from the 2018 fixtures, capture a current answer on David's network with `npm run espn-sample -- <league ID or link>` (names and manager IDs replaced, only the fields the adapter reads; it says whether the starters add up and which fields ESPN sent that the bridge leaves out), add it to `bridge/test/fixtures/espn/` and fix the adapter.
3. **Yahoo, once Yahoo approves Fantasy API access.** `npm run check`, `npm run follow`, then compare the TV's matchup with Yahoo's app. Tick Phase 1 boxes only with dated notes.
4. **Record a Sunday** with `npm run record` on David's PC (it waits for kickoff). Then measure channel matching with `npm run matches -- <recording>`. HANDOFF's "90% matching" box needs that measurement.
5. **4.11 providers:** done. `bridge/src/providers/` has the `FantasyProvider` interface, Yahoo and Sleeper adapters, and the `Providers` registry, which routes by ID and lists the other sites' leagues when one site is out. The player crosswalk is done too (#88). ESPN's adapter is `espnProvider` in `providers/adapters.ts`. The backup of Claude's earlier provider sketch (a fuller interface with `link`/`fetchMatchups`) is in project files at `couchside/pc-backup-2026-12-20/`.
6. **ESPN fantasy adapter.** Public leagues are done on the bridge (`bridge/src/espn/`, migration 12): a device adds a league by ID or link and picks its team (`/device/espn` routes in `docs/bridge-api.md`), and its matchup, rosters and points come from ESPN's `mMatchupScore`/`mScoreboard` views. The fixtures are real ESPN answers for a public 2018 league from the MIT espn-api project's test data, with the names replaced (`bridge/test/fixtures/README.md`). The Shield, pairing-page (#94), and iPhone UIs for adding/removing a league are done, ESPN `mSettings` scoring items are mapped to `scoringRules` (#103), ESPN's native per-player weekly projections flow into `LiveHub` (#104, with Sleeper as fallback when missing), and ESPN standings are wired (#105). Still to do: the Apple TV UI; a current 2026 answer as a fixture, captured on David's network with `npm run espn-sample` (the Claude cloud container can't reach `lm-api-reads.fantasy.espn.com`); David wants both public and private leagues (Dec 20). Private leagues are built on the bridge (migration 13 `espn_cookies`, sealed per device; `/device/espn/cookies`; the pairing page's "Private league?" boxes; iPhone Private League Cookies section; bridge-wide `ESPN_S2`/`ESPN_SWID` in `.env` as the fallback, which is how the Shield gets them, since typing cookies with a remote isn't practical). Not yet tried against a real private league.
7. **Multi-team:** done on the Shield and iPhone; the Apple TV app still follows one team. Players on two followed teams are matched by the bridge's crosswalk `pid` (#88), or by name and NFL team when one has none. Done: island team focus (#80), Cycle teams (#81), iPhone switching (#82), auto-follow tiers (#84), Guide team chips (#85), two-sided alerts (#86).
8. **Shield multiview spike:** not measured. Gemini's Dec 20 report of 3 smooth streams is unconfirmed by David, and 3 is his provider's connection limit, not the Shield's decode limit. Measuring the Shield's own limit needs a source that allows more streams. Audio-follows-red-zone still needs a live Sunday or replay try.

10. **Sports tab (multi-sport): built, untested on the Shield.** Steps 1–5 are built: the bridge reads ESPN's public scoreboards for `SPORTS_LEAGUES` (`bridge/src/sports/`, `sports` WS message, `GET /sports`, `npm run record-sports`), matches each league's games to channels (`bridge/src/match/sports.ts`, HOME_MARKET for ABC/CBS/FOX/NBC), the Shield core ranks them (`core/.../sports/SportsBoard.kt`) and the Shield shows the Sports tab (`ui/SportsScreen.kt`). Design: the mockup canvas https://claude.ai/artifact/EtGJNWED1zwbzR2w2wuYo9 (Sports tab, and a Fantasy page rearranged around the matchup, not built). Step 5 (#137): games picked on the Sports tab open in the existing 2×2 Live Multiview, any league, up to 4, on the source most picks are on. The rearranged Fantasy page (David said go, Dec 21) is built: `ui/FantasyHubScreen.kt` with its logic in core `FantasyPage.kt` (tests in `FantasyPageTests.kt`): matchup header with the bridge's win chance, then Games that matter now (live games with this matchup's players, Watch on the best channel, Multiview these N), Your starters (LIVE / RED ZONE / FINAL / kickoff / OUT tags), Heads up (starters out, doubtful or on bye; it says to change the lineup in the league's app, since Couchside only reads) and Still to play, then a League row whose tiles open Standings, Around the league, Recaps, League chat, Rosters with bench and IR, the NFL scoreboard, or the Commissioner's Room. None of the Sports tab or the new Fantasy page is tried on the Shield or against David's real guides yet; `npm run record` doesn't record other leagues' guides, so `npm run matches` covers the NFL only.

9. **StreamForge port plan: done** (#122–#126, merged Dec 21). David's StreamForge IPTV editor is **not** merged in: its Xtream Codes server, multi-user accounts and stream relaying stay out (legal/terms risk, public hosting, plaintext provider passwords). Its five ideas were rebuilt in the bridge in TypeScript: guide auto-mapper (#122), event channels matched to the game feed (#123), per-source guide offset (#124), stream ranking for the Shield's Stream Guardian (#125), and home market, default New York tri-state (#126). None has been tried against David's real sources yet: `npm run check` lists the guides, and a recorded Sunday (task 4) measures matching.

## For Gemini (or any agent) picking this up

- Work on GitHub `Buddyhug/couchside-fantasy`: branch from `main`, one change per PR, squash-merge only when CI is green. Read `CLAUDE.md` first; it wins on rules.
- David's PC folder falls behind `main` whenever PRs merge. He updates it with `git pull` in `C:\Users\dtrue\couchside-fantasy`, then `cd bridge`, `npm ci --ignore-scripts`, and restarts `npm run dev`.
- Never commit `.env`, `bridge/data/` (database, device token, recordings) or any value from them, and don't ask David to paste secrets into chat.
- The bridge only reads Yahoo, ESPN and Sleeper. Never change rosters or lineups.
- Update this file in the same PR whenever a PR merges or the state above changes.

## Useful facts

- Run bridge tests in a cloud container: clone main, then `cd bridge && npm ci --ignore-scripts && npx vitest run && npx tsc -p tsconfig.json`.
- `gh pr` and GraphQL may be unavailable in agent sandboxes. Use REST: `gh api repos/Buddyhug/couchside-fantasy/pulls -F draft=true -F body=@file`, and merge with `gh api -X PUT .../pulls/N/merge -f merge_method=squash`.
- Git on Windows stores LF and checks out CRLF.
- Replay for demos: `cd bridge && npm run dev -- --replay test/fixtures/sundays/2026-12-10.jsonl.br --demo-league`.
