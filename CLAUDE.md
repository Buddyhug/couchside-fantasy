# Working rules for coding sessions

Read `docs/NEXT-AGENT.md` first (current state, open PRs, next tasks), then `HANDOFF.md`, then `docs/bridge-api.md`. Open `design/mockup.html` when building any screen. It is the visual and behavior source of truth.

## How to work
- Build in the order of HANDOFF §8 and stop at each phase's checklist (§7). Don't start a phase before the previous checklist passes.
- One module per PR or commit. Every change to the bridge comes with tests that use fixtures in `bridge/test/fixtures/`.
- Build **replay mode** (HANDOFF 4.1) early and use it for every demo. Never depend on a live Sunday to test.
- Keep the WebSocket protocol in `docs/bridge-api.md` up to date in the same change that alters it.

## Platform notes
- Since Dec 11, 2026 the NVIDIA Shield (Android 11) is the main TV and the Apple TV app is paused. Build TV features in `apps/androidtv/` first. Its `core` module is a Kotlin port of CouchsideKit, tested against the same fixtures: when shared logic or fixtures change, change both, or note the difference in `apps/androidtv/README.md`.
- The Shield is shared with other apps and tools, and adb sends keys to whatever app is in front. Before sending any, check that Couchside is in front (`adb shell dumpsys activity activities | grep mResumedActivity`), and stop if something else is driving it.
- The tvOS and iOS apps only build with Xcode on a Mac, and David has no Mac. Every push that touches `apps/tvos/` compiles on a GitHub Mac (`.github/workflows/tvos.yml`); read failures with `gh run view --log-failed`. Mac minutes are limited, so write the Swift carefully and push changes in batches.
- tvOS cannot draw over other apps. Don't try; the iPhone Live Activity covers that case.
- The Siri Remote has no free dragging. Use focus, swipes and long-press move mode (HANDOFF 4.4).

## Never
- Put secrets (Yahoo client secret, Yahoo tokens, ESPN `espn_s2`/`SWID` cookies, APNs key, IPTV credentials, M3U URLs with passwords) in code, logs, fixtures or commits. Use `.env`; `.env.example` holds placeholders only.
- Add channels, providers or anything that points to or ranks unlicensed streaming services. Couchside ships empty, and users add their own lawful sources.
- Show fantasy league, team or owner names unescaped. They're user-written text.
- Change roster or lineup data on Yahoo, ESPN or Sleeper. The bridge only reads.

## Commands (fill in as they become real)
- Bridge (Node 24 LTS): `cd bridge && npm ci --ignore-scripts && npm test`, then `npm run dev` for a local server at http://localhost:8787/health
- Bridge starting with Windows, on David's PC: `cd bridge && npm run autostart` (a Startup-folder shortcut to `scripts/run-bridge.ps1`; `-- -Restart` after a pull, `-- -Status`, `-- -Remove`; log in `bridge/data/autostart.log`).
- Bridge in Docker: `cd bridge && cp .env.example .env && docker compose up --build -d`
- Bridge type check: `npm run typecheck` (also covers the tests)
- Record a game day: `cd bridge && npm run record`. It waits for kickoff and stops after the day's last game. It records ESPN's scoreboard, Yahoo for each team a paired device follows once `.env` has the Yahoo values, and the channel lists and NFL listings of the guide sources David puts in `.env` (`XTREAM_*`, `M3U_URL`, `XMLTV_URL`; never ask for their values). Recordings go to `bridge/data/recordings/` and hold real league data: never commit them. `npm run matches -- <recording>` then shows which channel the matcher picks for each game, from the recorded guides.
- Pair a device without the TV app: with the bridge running and the four Phase 1 values in `.env`, `cd bridge && npm run pair`, then open the printed link on a phone. The device token lands in `bridge/data/device-token`; never print or commit it. `npm run follow` then picks the league to follow. `npm run check` says what `.env`, the Yahoo app or the pairing still need, without printing secrets, and shows the matchup a TV would get, then what the guide sources list (`--no-guides` skips reading them).
- Replay: `npm run replay -- <recording> --speed 5`, for example `test/fixtures/sundays/2026-12-10.jsonl.br`, a real game. `--from 16:25` jumps ahead.
- Demo league, to try a TV with no Yahoo account or `.env`: `cd bridge && npm run dev -- --replay test/fixtures/sundays/2026-12-10.jsonl.br --demo-league`. Opening the TV's pairing link pairs it, with no sign-in, and it follows a made-up matchup played out by the recording (bridge/README.md, The demo league).
- Bridge on a replay, for demos: `npm run dev -- --replay <recording> --speed 5` serves the recorded games over the WebSocket instead of ESPN's, and Yahoo's recorded answers instead of Yahoo's when the recording has them.
- Android TV, on David's PC in PowerShell: `cd apps\androidtv`, set `JAVA_HOME` to `C:\Program Files\Android\Android Studio\jbr` and `ANDROID_HOME` to `$env:LOCALAPPDATA\Android\Sdk`, then `.\gradlew :core:test :app:assembleDebug`. GitHub runs the same on Linux (`.github/workflows/androidtv.yml`).
- Shield (USB debugging on, adb in `%LOCALAPPDATA%\Android\Sdk\platform-tools`): build `.\gradlew :app:assembleRelease`, then `adb install-multiple -r app\build\outputs\apk\release\app-release.apk app\build\outputs\apk\release\baselineProfiles\1\app-release.dm`, then `adb shell am start -n com.buddyhug.couchside/.MainActivity`. Always install the `.dm` with the APK: without it Android compiles almost none of the app, and every screen stutters.
- Couchside Karaoke, its own app in `karaoke/`: same `JAVA_HOME` and `ANDROID_HOME`, then `cd karaoke` and `.\gradlew :karaoke:assembleRelease`. `karaoke/README.md` has the install commands.
- CouchsideKit (the tvOS app's logic, no UI): `cd apps/tvos/CouchsideKit && swift test`. On GitHub it runs on Linux (`.github/workflows/couchsidekit.yml`), so put testable logic there rather than in the app.
- TestFlight: `gh workflow run testflight.yml --ref <branch>`, once `testflight.yml` is on main and the four App Store Connect secrets are set (`apps/tvos/README.md`, TestFlight). David adds the secrets himself; never ask for the API key.
- tvOS: push, and GitHub archives and checks it (`.github/workflows/tvos.yml`). On a Mac: `cd apps/tvos && xcodegen generate`, then open `Couchside.xcodeproj` and target Apple TV 4K. The project is generated, so change `project.yml`, not the `.xcodeproj`.
