# Couchside for Apple TV

The tvOS app, rebuilt from scratch in December 2026 after the original source was lost. It's lean on purpose. Live TV from your own sources, a guide and the player come first, then the fantasy overlay ([HANDOFF.md §4.4](../../HANDOFF.md)).

**Status:** Xtream logins work end to end in code: add a login (typed, or read out of a pasted M3U link), browse a source's categories and channels, and play a channel in Apple's player. Sources are saved, logins included, in the Apple TV's Keychain. It compiles and the package's tests pass, but it hasn't run on an Apple TV yet; that needs TestFlight.

Not built yet:
- What's on now and next (the guide).
- The VLC fallback. Streams play as HLS (`.m3u8`), so a provider that only sends MPEG-TS won't play.
- M3U + XMLTV sources such as Channels DVR, and app-only sources.

## Building without a Mac

David has no Mac, so GitHub builds everything:

| Workflow | Runs on | What it does |
|---|---|---|
| [couchsidekit.yml](../../.github/workflows/couchsidekit.yml) | Linux, Swift 6.3.3 | `swift test` for `CouchsideKit/`, on every push and pull request that touches it. Cheap and quick. |
| [tvos.yml](../../.github/workflows/tvos.yml) | Mac, Xcode 26.6 | Generates the Xcode project with XcodeGen and compiles the app for Apple TV without code signing, on pushes that change the app. Expect a wait of up to 10 minutes for a free Mac. |

To read a failure:

```sh
gh run view --log-failed
```

Mac minutes use up GitHub's free allowance much faster than Linux minutes. Put logic that doesn't need a screen in `CouchsideKit` with tests, check the Swift carefully, and push app changes in batches.

Putting a build on the Apple TV needs the paid Apple Developer Program and TestFlight. That comes later.

## On a Mac

```sh
brew install xcodegen
cd apps/tvos
xcodegen generate
open Couchside.xcodeproj
```

`Couchside.xcodeproj` is generated from `project.yml` and isn't committed. Change `project.yml`, not the project. The package's tests run with `swift test` in `CouchsideKit/`.

## Layout

| Path | What it is |
|---|---|
| `project.yml` | XcodeGen spec: the app target, tvOS 18 as the minimum, and the `CouchsideKit` package |
| `Config/Couchside-Info.plist` | Info.plist keys Xcode can't generate: plain-HTTP loads, since most IPTV servers use HTTP |
| `Couchside/App/` | Entry point, the first screen, and the Live TV and Sources tabs |
| `Couchside/Model/` | `AppModel` (sources and loading) and `SourceStore` (the Keychain) |
| `Couchside/Setup/` | Adding, showing and removing sources |
| `Couchside/LiveTV/` | Categories, then a category's channels |
| `Couchside/Playback/` | The full-screen player |
| `CouchsideKit/` | Swift package with no UI: sources, Xtream logins, the API client and its models. Tests use made-up fixtures in `Tests/CouchsideKitTests/Fixtures/`. |

## Logins stay private

A login is only ever in the Keychain and in requests to its own server. `XtreamCredentials` hides the username and password from `description` and `dump`. API and stream URLs carry both, so never log a URL, and keep real logins, M3U links and channel lists out of fixtures and commits.
