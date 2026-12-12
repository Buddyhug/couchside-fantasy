# Couchside for Apple TV

The tvOS app, rebuilt from scratch in December 2026 after the original source was lost. It's lean on purpose. Live TV from your own sources, a guide and the player come first, then the fantasy overlay ([HANDOFF.md §4.4](../../HANDOFF.md)).

**Paused since December 11, 2026.** The NVIDIA Shield is the main TV now, and TV work happens first in the Android TV app ([../androidtv/README.md](../androidtv/README.md)), whose logic is a Kotlin port of `CouchsideKit` tested against the same fixtures. This app stays as it is until TestFlight can reach the Apple TV.

**Status:** Live TV works end to end in code from two kinds of source: an Xtream login (typed, or read out of a pasted M3U link), and an M3U playlist with an XMLTV guide, such as Channels DVR ([M3U playlists](#m3u-playlists)). Browse a source's categories or groups and their channels with what's on now and next, and play a channel in Apple's player. Each source's folders and channels can be hidden, renamed, renumbered, put in order, moved between folders, made favorites or given another guide, and the edits stay on the Apple TV ([Editing channels](#editing-channels)). Sources are saved, logins and addresses included, in the Apple TV's Keychain. It has a placeholder icon and Top Shelf image, and every push builds it the way a TestFlight upload does. It hasn't run on an Apple TV yet: the [TestFlight](#testflight) workflow is ready, and waits on the Apple Developer account.

Not built yet:
- A full guide grid. The channel list shows only now and next.
- The VLC fallback. Streams play as HLS (`.m3u8`), so a provider that only sends MPEG-TS won't play.
- Compressed (`.gz`) XMLTV guides, and app-only sources.

## Building without a Mac

David has no Mac, so GitHub builds everything:

| Workflow | Runs on | What it does |
|---|---|---|
| [couchsidekit.yml](../../.github/workflows/couchsidekit.yml) | Linux, Swift 6.3.3 | `swift test` for `CouchsideKit/`, on every push and pull request that touches it. Cheap and quick. |
| [tvos.yml](../../.github/workflows/tvos.yml) | Mac, Xcode 26.6 | On pushes that change the app: generates the Xcode project with XcodeGen, archives the app in Release without code signing (`scripts/archive.sh`), and checks the archive for the icons, Top Shelf images and Info.plist keys App Store Connect requires (`scripts/check-archive.sh`). Expect a wait of up to 10 minutes for a free Mac. |
| [testflight.yml](../../.github/workflows/testflight.yml) | Mac, Xcode 26.6 | Started by hand. The same archive and check, then signs it with Apple's cloud signing and uploads it to TestFlight (`scripts/upload-testflight.sh`). See [TestFlight](#testflight). |

To read a failure:

```sh
gh run view --log-failed
```

Mac minutes use up GitHub's free allowance much faster than Linux minutes. Put logic that doesn't need a screen in `CouchsideKit` with tests, check the Swift carefully, and push app changes in batches.

## TestFlight

TestFlight is how a build gets onto the Apple TV without a Mac. [testflight.yml](../../.github/workflows/testflight.yml) archives the app unsigned, then `xcodebuild -exportArchive` signs it with the team's cloud-managed distribution certificate and uploads it, using an App Store Connect API key. Nothing to sign with is stored anywhere, so there are no certificates to renew or lose.

### One-time setup

After Apple approves the Apple Developer Program membership, in a browser:

1. **Register the app ID.** At [developer.apple.com/account](https://developer.apple.com/account), open Certificates, IDs & Profiles, then Identifiers, then **+**. Choose App IDs, then App. Description: `Couchside`. Bundle ID: Explicit, `com.buddyhug.couchside`. Tick no capabilities, then register it.
2. **Create the app.** At [appstoreconnect.apple.com](https://appstoreconnect.apple.com), open Apps, then **+**, then New App. Platform: tvOS. Name: `Couchside`. App Store names are unique across all apps, so if it's taken use something like `Couchside TV`; the Home Screen still says Couchside. Primary language: English (U.S.). Bundle ID: `com.buddyhug.couchside`. SKU: `couchside`. User access: Full Access.
3. **Create an API key.** In App Store Connect, open Users and Access, then Integrations, then App Store Connect API, Team Keys. The first time, the account holder has to request access. Generate a key named `GitHub TestFlight` with the **Admin** role: cloud signing refuses lower roles. Download the `.p8` file (Apple allows one download), and note the Key ID and the Issuer ID shown on that page.
4. **Find the Team ID.** At [developer.apple.com/account](https://developer.apple.com/account), under Membership details. It's 10 characters.
5. **Add four repository secrets.** On GitHub, open the repo's Settings, then Secrets and variables, then Actions, then New repository secret, once for each:

   | Name | Value |
   |---|---|
   | `ASC_KEY_ID` | The Key ID |
   | `ASC_ISSUER_ID` | The Issuer ID |
   | `ASC_KEY_P8` | The whole `.p8` file opened in Notepad, including the BEGIN and END lines |
   | `APPLE_TEAM_ID` | The Team ID |

   Then put the `.p8` file in a password manager or delete it. A lost or leaked key can be revoked in App Store Connect and replaced. The key never goes in the repo, a chat or a log.
6. **Set up internal testing.** In App Store Connect, open Couchside, then TestFlight, then Internal Testing, and add a group with yourself in it. Turn on automatic distribution, so every new build reaches the group.
7. **On the Apple TV**, install TestFlight from the App Store, signed in with the same Apple ID. Couchside shows up in it after the first build is processed.

### Uploading a build

The workflow can only be started once `testflight.yml` is on `main`. Then: on GitHub, Actions, TestFlight, Run workflow, and pick the branch. Or:

```sh
gh workflow run testflight.yml --repo Buddyhug/couchside-fantasy --ref main
```

The build number is the workflow's run number, so each upload is higher than the last. Apple processes a build before it appears, usually within half an hour. TestFlight builds expire after 90 days.

### If the upload fails

`gh run view --log-failed` shows the step that failed. When signing or the upload fails, the run keeps Xcode's distribution logs for 7 days as the `distribution-logs` artifact. Common causes:

- No app in App Store Connect for `com.buddyhug.couchside`, or the app ID isn't registered (steps 1 and 2).
- "Cloud signing permission error": the API key's role isn't Admin.
- An agreement waiting to be accepted in the developer account or App Store Connect.
- A missing secret. The workflow checks for all four before it uses a Mac.

### Replacing the placeholder icon

The icon and Top Shelf images in `Couchside/Assets.xcassets/App Icon & Top Shelf Image.brandassets` are placeholders drawn from the mockup's brand mark. To replace them, keep the file names and sizes, or update each folder's `Contents.json`:

| Asset | Sizes | Rules |
|---|---|---|
| Home Screen icon (`App Icon.imagestack`) | 400×240 and 800×480 | 2 to 5 layers; the back layer opaque and full size |
| App Store icon (`App Icon - App Store.imagestack`) | 1280×768 | The same layers, larger |
| Top Shelf image | 1920×720 and 3840×1440 | Opaque |
| Wide Top Shelf image | 2320×720 and 4640×1440 | Opaque |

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
| `Config/Couchside-Info.plist` | Info.plist keys Xcode can't generate: plain-HTTP loads, since most IPTV servers use HTTP, and the export compliance answer |
| `scripts/` | The archive, the archive check and the TestFlight upload, run by the workflows |
| `Couchside/Assets.xcassets/` | The layered icon and the Top Shelf images (placeholders) |
| `Couchside/App/` | Entry point, the first screen, and the Live TV and Sources tabs |
| `Couchside/Model/` | `AppModel` (sources, loading and channel edits), `LiveChannel` (channels from either kind of source), `ChannelEditStore` (edits in the app's settings) and `SourceStore` (the Keychain) |
| `Couchside/Setup/` | Adding an Xtream login or an M3U playlist, and showing and removing sources |
| `Couchside/LiveTV/` | A source's favorites and folders, then their channels with what's on now and next. `Editor/` holds the channel editor. |
| `Couchside/Playback/` | The full-screen player |
| `CouchsideKit/` | Swift package with no UI: sources, Xtream logins and their API client, M3U playlists and XMLTV guides, the guide (now and next, and the caches), and channel lists with their edits (`Channels/`). Tests use made-up fixtures in `Tests/CouchsideKitTests/Fixtures/`. |

## M3U playlists

Adding an M3U source checks it with its server before saving it (`M3UClient.checkNewSource`):
- The playlist needs channels with http or https streams. Others, such as rtmp, are left out.
- A Channels DVR playlist (`/devices/<device>/channels.m3u`) is asked for `format=hls`: otherwise its streams are MPEG-TS, which Apple's player can't play.
- A guide address typed in has to read as XMLTV and list at least one of the playlist's channels. With none typed, Couchside tries the guide the playlist names in its header (`url-tvg`, `x-tvg-url` or `tvg-url`), then Channels DVR's own (`/devices/<device>/guide/xmltv`), and keeps the first that lists some of the channels. A source can have no guide.
- Streams at a time is the user's to set: for Channels DVR, how many tuners it has.

A playlist's groups (`group-title`, or `#EXTGRP`) are its folders, in the order they first appear. Channels without a group come last, as Other channels, or as All channels when nothing has a group. Channel numbers come from `tvg-chno` or `channel-number`.

A channel finds its programs in the guide by `tvg-id`, then by `tvg-id` in any case, then by name (`tvg-name`, then the name shown), ignoring case, spaces, punctuation and a trailing HD, FHD, UHD, SD or 4K. Guide times without a time zone are UTC.

## Now and next

Each channel row shows the program on now with a progress bar and the next one with its start time, and works both out again each minute from the programs it has. Where the programs come from depends on the source.

An M3U source's guide is one XMLTV file for all its channels, so `SharedValue` in `CouchsideKit` downloads it once for every row. It keeps 12 hours of programs from when it loads, and loads it again 2 hours later. A failed load keeps the programs it had and is tried again after 5 minutes.

An Xtream channel row asks its server for the channel's short guide (`get_short_epg`): the program on now and the next few. A long channel list could send the server hundreds of guide requests, so `GuideCache` in `CouchsideKit` keeps them down:
- At most 4 guide requests run at once. A row that scrolls away before its turn doesn't send one.
- A guide is kept until its last program starts, 30 minutes at most and 5 at least. A row that comes back into view uses the kept guide.
- A failed request keeps the programs the row had and tries again after 5 minutes.

Panels send guide text as base64 or as plain text without saying which. The whole answer is read as base64 only if every title and description in it decodes to readable text.

## Editing channels

A source's channel list can be edited on the Apple TV without changing the source. In Live TV, **Edit folders and channels** under a source opens the editor. Holding down a folder or channel in Live TV offers the quick changes: hide it, add it to Favorites, or edit it.

- **Folders** (Xtream categories, M3U groups): show or hide, rename, put in order.
- **Channels:** show or hide, rename, renumber, put in order, move to another folder, add to Favorites. A folder's shown channels can be numbered in order from a starting number.
- **Guide**, when a channel's match is wrong: another channel's guide (Xtream), another channel in the source's XMLTV guide (M3U), or none.
- **Undo:** for a channel, a folder, or every change to a source.

To move a folder or channel, hold it down and choose Move, then swipe up or down and it follows. Click to put it down, or press Menu to put it back. The Siri Remote can't drag, so this works like moving apps on the Home Screen ([HANDOFF.md §4.4](../../HANDOFF.md)). `MoveMode` in `CouchsideKit` keeps the order while it moves. Other controls are off until it's put down.

How edits apply (`EditedChannelList`):
- An order set in Couchside comes first. Folders and channels the source adds later follow, in the source's order.
- A channel moved into a folder comes after the folder's own channels until the folder is put in order. If the source drops the folder it moved to, it shows in its own folder again.
- Favorites come first in Live TV, in their own order, even from hidden folders. Hidden channels are left out of them.

Edits name channels by a key, never by their stream addresses, which can carry a login (`ChannelKey`):
- Xtream: the stream id.
- M3U: `u` and a 64-bit FNV-1a hash of the stream address's path. When channels share a path, the query is added, then `#2`, `#3` and so on. A provider that changes its stream addresses gives those channels new keys, and their edits stop applying.
- Folders go by their Xtream category id or their M3U group name.

Edits are kept per source in the app's settings on the Apple TV (`UserDefaults`, key `channelEdits.<source id>`), as JSON. tvOS can clear an app's files when space runs low, but not its settings. Settings are small on tvOS: it warns an app past 512 KB and stops it at 1 MB. So one source's edits are capped at 256 KB, and every source's together at 400 KB. Hiding a folder takes far less room than hiding its channels one by one. Removing a source removes its edits. They aren't synced or backed up, so deleting the app loses them.

## Logins stay private

A login is only ever in the Keychain and in requests to its own server. `XtreamCredentials` hides the username and password from `description` and `dump`. API and stream URLs carry both, so never log a URL, and keep real logins, M3U links and channel lists out of fixtures and commits.

M3U addresses can carry a login too, in the query. `M3UAddress` shows only its hosts in `description` and `dump`, and `M3UChannel` only its id and name, never its stream address.
