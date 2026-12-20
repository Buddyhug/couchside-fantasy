# Couchside iPhone Companion & Live Activity

The iOS 17+ SwiftUI companion app (`HANDOFF.md §4.8`) paired with your Fantasy Bridge:
- **Live Matchup & ActivityKit Live Activity** on the Lock Screen and Dynamic Island (compact, minimal, and expanded views), automatically registering push-to-update tokens via `POST /device/push-token` so the bridge pushes score updates via APNs even while the app is closed.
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
