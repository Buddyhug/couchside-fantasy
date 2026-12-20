# Couchside iPhone Companion & Live Activity

The iOS 17+ SwiftUI companion app (`HANDOFF.md §4.8`) paired with your Fantasy Bridge:
- **Live Matchup & ActivityKit Live Activity** on the Lock Screen and Dynamic Island (compact, minimal, and expanded views), automatically registering push-to-update tokens via `POST /device/push-token` so the bridge pushes score updates via APNs even while the app is closed.
- **Several teams** (HANDOFF 4.10): with two or more followed teams, a row of mini scoreboards tops the Matchup tab. Tap one to switch: the matchup changes at once from what the app already holds, the bridge keeps the choice (`team.select`), and chat and presence move to that league. Other leagues' chat shows as an unread badge on their team. A running Live Activity is ended and started again for the new team. Teams are added and removed on the TV (or `POST/DELETE /device/teams`).
- **Trash Talk** league chat with presence, quick taunts, and emoji reactions.
- **TV Remote** to tune NFL RedZone, switch games, toggle overlays, and nudge the Spoiler Shield on your NVIDIA Shield.
- Device tokens are kept in the iOS Keychain (never `UserDefaults`).

## Build (macOS / Xcode)

```sh
cd apps/ios
xcodegen generate
open CouchsideCompanion.xcodeproj
```

GitHub archives both targets (`CouchsideCompanion` + `CouchsideLiveActivity`) on a Mac on every push that touches `apps/ios/` (`.github/workflows/ios.yml`), unsigned, then checks the extension is embedded (`scripts/check-archive.sh`). Read failures with `gh run view --log-failed`.

## Status

Compiles on GitHub's Mac only. It has never run on an iPhone or in a simulator, never paired with a bridge, and no Live Activity has been pushed to a device: that needs the Apple Developer Program (signing, an APNs key in the bridge's `.env`).
