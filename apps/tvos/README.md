# Couchside for Apple TV

The tvOS app, rebuilt from scratch in December 2026 after the original source was lost. It's lean on purpose. Live TV from your own sources, a guide and the player come first, then the fantasy overlay ([HANDOFF.md §4.4](../../HANDOFF.md)).

**Status:** a bare app with one screen that shows its name and version. It compiles but hasn't run on an Apple TV yet.

## Building without a Mac

David has no Mac, so GitHub compiles the app. Every push that changes `apps/tvos/` runs [.github/workflows/tvos.yml](../../.github/workflows/tvos.yml) on a GitHub Mac with Xcode 26 and the tvOS 26 SDK. The workflow generates the Xcode project with XcodeGen, then compiles for Apple TV without code signing. To read a failure:

```sh
gh run view --log-failed
```

Mac minutes use up GitHub's free allowance much faster than Linux minutes, so batch changes and check the Swift carefully before pushing.

Putting a build on the Apple TV needs the paid Apple Developer Program and TestFlight. That comes later.

## On a Mac

```sh
brew install xcodegen
cd apps/tvos
xcodegen generate
open Couchside.xcodeproj
```

`Couchside.xcodeproj` is generated from `project.yml` and isn't committed. Change `project.yml`, not the project.

## Layout

| Path | What it is |
|---|---|
| `project.yml` | XcodeGen spec: the target, its build settings, and tvOS 18 as the minimum |
| `Couchside/App/` | The app's entry point and its first screen |
