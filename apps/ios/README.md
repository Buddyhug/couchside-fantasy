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

A ready-to-enable macOS GitHub Actions workflow is included at `apps/ios/ci/ios.yml`. Copy it to `.github/workflows/ios.yml` (with a token that has `workflow` scope, or via the GitHub web UI) to archive both targets (`CouchsideCompanion` + `CouchsideLiveActivity`) on macOS CI on every push touching `apps/ios/`.
