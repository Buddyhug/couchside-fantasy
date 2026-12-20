# Next agent: start here

*Last updated: Dec 20, 2026, 21:40 UTC, by Antigravity (iPhone ESPN Leagues UI + PRs #100–#105 landed). Update this file in the same PR whenever a PR merges or a thread's state changes.*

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
- **The bridge is not deployed anywhere yet.** There's no `bridge/.env` on any machine. David creates it himself from `.env.example`, including his own `COMMISSIONER_PIN` and `ADMIN_TOKEN`. Never ask for secret values, and never write `.env`.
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
  - #101: Shield Live TV unified hub (`LiveTvScreen.kt` — categories, channels, muted preview, Channels/Guide switch).
  - #102: iPhone Live Activity only pushes updates when displayed state changes; skip redraws on unchanged WebSocket connection state.
  - #103, #104, #105: ESPN `mSettings` scoring rules mapping (`scoringRules`), ESPN native per-player weekly projections wired into `LiveHub` (Sleeper fallback), and ESPN league standings (`fetchEspnStandings` + `readBoxscores`).
  - iPhone ESPN League UI (`apps/ios/CouchsideCompanion/EspnLeaguesView.swift`): add/remove public ESPN leagues by ID or URL, pick team (`mine` highlighted), and set/clear sealed private-league cookies (`espn_s2`/`SWID`) via `/device/espn` and `/device/espn/cookies`.

## Open PRs and who owns them

| PR | What | Owner (project thread) | State |
|---|---|---|---|
| #98 | Shield: R8-optimized release build signed with the debug key (install `app-release.apk`; CI keeps it as an artifact); `SpoilerBuffer.displayed` keeps object identity so the overlay doesn't recompose every second; blinking dots/spinner read animation in draw | Claude ("Speed up the Shield app and bridge") | Open (ready). Needs a run on the Shield from David's Windows PC (playback, AC-3, VOD, overlay, pairing) before merge — WSL host has a different debug keystore and cannot `adb install -r` without wiping saved Xtream login |
| #99 | Shield: second performance pass (stacked on #98 `perf/shield-smoothness`) | Claude ("Second performance sweep, extra high") | Draft, stacked on #98; wait for #98 to land first |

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

1. **Land remaining open PRs** once verified on the Shield (#98, then stacked #99).
2. **First real run (needs David at home).** He creates `bridge/.env`, then runs `npm run check`, `npm run pair` and `npm run follow` against his Yahoo league, then installs the Shield APK. Then tick Phase 1 boxes with dated notes, only if they pass.
3. **Record a Sunday** with `npm run record` on David's PC (it waits for kickoff). Then measure channel matching with `npm run matches -- <recording>`. HANDOFF's "90% matching" box needs that measurement.
4. **4.11 providers:** done. `bridge/src/providers/` has the `FantasyProvider` interface, Yahoo and Sleeper adapters, and the `Providers` registry, which routes by ID and lists the other sites' leagues when one site is out. The player crosswalk is done too (#88). ESPN's adapter is `espnProvider` in `providers/adapters.ts`. The backup of Claude's earlier provider sketch (a fuller interface with `link`/`fetchMatchups`) is in project files at `couchside/pc-backup-2026-12-20/`.
5. **ESPN fantasy adapter.** Public leagues are done on the bridge (`bridge/src/espn/`, migration 12): a device adds a league by ID or link and picks its team (`/device/espn` routes in `docs/bridge-api.md`), and its matchup, rosters and points come from ESPN's `mMatchupScore`/`mScoreboard` views. The fixtures are real ESPN answers for a public 2018 league from the MIT espn-api project's test data, with the names replaced (`bridge/test/fixtures/README.md`). The Shield, pairing-page (#94), and iPhone UIs for adding/removing a league are done, ESPN `mSettings` scoring items are mapped to `scoringRules` (#103), ESPN's native per-player weekly projections flow into `LiveHub` (#104, with Sleeper as fallback when missing), and ESPN standings are wired (#105). Still to do: the Apple TV UI; a current 2026 answer as a fixture, captured on David's network (the Claude cloud container can't reach `lm-api-reads.fantasy.espn.com`); David wants both public and private leagues (Dec 20). Private leagues are built on the bridge (migration 13 `espn_cookies`, sealed per device; `/device/espn/cookies`; the pairing page's "Private league?" boxes; iPhone Private League Cookies section; bridge-wide `ESPN_S2`/`ESPN_SWID` in `.env` as the fallback, which is how the Shield gets them, since typing cookies with a remote isn't practical). Not yet tried against a real private league.
6. **Multi-team:** done on the Shield and iPhone; the Apple TV app still follows one team. Players on two followed teams are matched by the bridge's crosswalk `pid` (#88), or by name and NFL team when one has none. Done: island team focus (#80), Cycle teams (#81), iPhone switching (#82), auto-follow tiers (#84), Guide team chips (#85), two-sided alerts (#86).
7. **Shield multiview spike**: measure how many streams the Shield decodes at once (HANDOFF 4.7), and record the result with a date.

## Useful facts

- Run bridge tests in a cloud container: clone main, then `cd bridge && npm ci --ignore-scripts && npx vitest run && npx tsc -p tsconfig.json`.
- `gh pr` and GraphQL may be unavailable in agent sandboxes. Use REST: `gh api repos/Buddyhug/couchside-fantasy/pulls -F draft=true -F body=@file`, and merge with `gh api -X PUT .../pulls/N/merge -f merge_method=squash`.
- Git on Windows stores LF and checks out CRLF.
- Replay for demos: `cd bridge && npm run dev -- --replay test/fixtures/sundays/2026-12-10.jsonl.br --demo-league`.
