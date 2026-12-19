# Couchside for Android TV

The Android TV app, for the NVIDIA Shield. Since December 11, 2026 the Shield is the main TV and the Apple TV app ([../tvos/README.md](../tvos/README.md)) is paused. It's the same lean Couchside, in Kotlin: live TV from your own sources, now and next, and the player come first, then the fantasy overlay ([HANDOFF.md §4.4](../../HANDOFF.md)).

**Status:** Phase 0. Add a source, either an Xtream login (typed, or read out of a pasted link) or an M3U playlist with an XMLTV guide, such as Channels DVR. Browse its folders and channels with what's on now and next, and play a channel. Sources are saved on the Shield, encrypted. It builds on every push ([CI](#building)).

Tried on the Shield on December 11, 2026, against a made-up test server on the PC: adding both kinds of source, folders, now and next, playing a channel, changing channels, a channel the server refuses, and removing a source. Not yet with a real provider.

Not built yet:
- The channel editor the Apple TV app has (hide, rename, renumber, reorder, favorites).
- A full guide grid. The channel list shows only now and next.
- Movies, series and app-only sources.

## Layout

| Path | What it is |
|---|---|
| `core/` | The logic with no screen: the Xtream and M3U/XMLTV clients, now and next, channel lists. It's a Kotlin port of `CouchsideKit`, and its tests read CouchsideKit's fixtures (`apps/tvos/CouchsideKit/Tests/CouchsideKitTests/Fixtures/`), so both apps are checked against the same answers. Plain JVM, so its tests run anywhere. |
| `app/` | The Android TV app: Jetpack Compose with TV Material, Media3 (ExoPlayer) for playback, OkHttp for the network and Coil for logos. |
| `app/.../data/` | `SourceStore` (the encrypted sources file) and `OkHttpGetting` (core's HTTP on OkHttp). |
| `app/.../model/` | `AppModel`: the saved sources, and the folders, channels and guides loaded from them. |
| `app/.../playback/` | `LivePlayback`: ExoPlayer for one live channel, with the retries described below. |
| `app/.../ui/` | The screens: welcome, home (Live TV and Sources), channel list, player, adding a source, source details, typing. |

The core has a few things CouchsideKit doesn't yet: it reads links with the login in their path (`/playlist/<username>/<password>/m3u_plus`), it reads gzip-compressed XMLTV guides, it decodes long channel lists off the main thread, it asks again as other players when a server turns Couchside away (`PlayerAgent`, below), it tries a provider's link the other way, as a playlist or as an Xtream login, when the first way is turned away (`NewSource.kt`, below), and it stops reading an answer held in memory at 16 MB (`MAX_RESPONSE_BYTES`, below). With that, `XtreamException.LoginRejected` keeps the HTTP status it came with, and an Xtream 4xx is worded as a refusal rather than "try again in a minute". Bring them to CouchsideKit when the Apple TV app picks up again.

## Building

On David's PC, open `apps/androidtv` in Android Studio, or build from PowerShell:

```powershell
cd apps\androidtv
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew :core:test :app:assembleDebug
```

The APK is `app\build\outputs\apk\debug\app-debug.apk`. The first build downloads the Android SDK platform 37.1 by itself, because Compose 1.13 and Coil 3.7 are built against it.

[androidtv.yml](../../.github/workflows/androidtv.yml) runs the same on Linux for every push and pull request that touches `apps/androidtv/` or the shared fixtures. To read a failure:

```powershell
gh run view --log-failed
```

## Installing on the Shield

The Shield is plugged into the PC by USB, with USB debugging on. Install and start the app:

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r app\build\outputs\apk\debug\app-debug.apk
& $adb shell am start -n com.buddyhug.couchside/.MainActivity
```

Couchside then has its own banner in the Shield's apps row. A debug build is signed with the PC's own debug key, so a build from another machine won't install over it until Couchside is uninstalled, and uninstalling forgets the saved sources.

**The Shield is shared.** Other apps run on it, and other tools may drive it over adb too. Keys from adb go to whatever app is in front, so before sending any, check that Couchside is:

```powershell
& $adb shell dumpsys activity activities | Select-String mResumedActivity
```

Don't test while someone or something else is using the Shield: their keys land in Couchside and yours land in their app.

## Adding a source

- **Add your IPTV login.** Paste the M3U link from your provider. If the login is in it, as in `…/get.php?username=…&password=…` or `…/playlist/<username>/<password>/m3u_plus`, the server, username and password fill themselves in. Otherwise type the three.
- **Add an M3U playlist.** For Channels DVR the address is `http://<server>:8089/devices/ANY/channels.m3u`. Couchside finds the guide by itself on Channels DVR, and when the playlist names one (`url-tvg`).

Each field opens a typing screen. The Shield's keyboard works with the remote, but pasting from a phone is easier: with the Google TV app (or NVIDIA's Shield TV app) open, the phone shows a keyboard whenever a field is waiting for text.

**Servers that answer only players they know.** Some providers turn away apps they don't recognize, often with a bare HTTP 404 that doesn't say why. When adding a source gets an answer like that (a 4xx other than 408 and 429, or a web page where the playlist or the login check should be), Couchside asks again as VLC, then as a generic Android app (OkHttp's own User-Agent), then as a web browser, and keeps the first one the server answers. The source's lists, guide and streams are then asked for the same way, and the Sources tab says so ("asks as VLC"). It doesn't ask again for a login the server read and turned down, or when the server is down (5xx), so a wrong password still costs one request. When every player is turned away, the problem says so, which points at the address or the login instead. Logos still go out as Couchside.

**Either the link or the login is enough.** A provider's M3U link carries the same login as its Xtream details, but some providers answer only one way of asking: they turn playlist downloads away and answer the Xtream login check, or the other way round. So when every player is turned away, Couchside tries the other way with the same link (`checkXtreamSource`, `checkM3USource` in `NewSource.kt`), and saves the source as whichever worked: an M3U link pasted on the M3U screen can be saved as an Xtream login, and a link pasted on the Xtream screen as an M3U playlist. On the Xtream screen it only does that while the fields still hold the login the link filled in, not one typed over it. When the other way says the login is wrong or the account has run out, that's the problem shown; otherwise the first way's problem is, saying the other was tried too.

**Big playlists.** An answer Couchside holds in memory stops at 16 MB (`MAX_RESPONSE_BYTES` and `readAtMost` in `Http.kt`). A provider's playlist that lists every movie and series too can run to 100 MB, and a 91 MB one once made the Shield run out of memory and close Couchside. A playlist over the limit is now a problem that says so, and when its link carries an Xtream login, Couchside adds that login instead, the same way as above, since an Xtream login loads its channels a folder at a time. Guides go to a file and are read from there, so the limit doesn't apply to them.

## The remote

- **Lists:** the D-pad moves and OK opens. Back goes back, and each list remembers where you were.
- **Player:** Up and Down change the channel, wrapping around at the ends, and so do Channel + and −. OK, Left, Right or Info shows the channel banner for 4 seconds. When a channel won't play, OK tries it again.

## Playback

Xtream channels are asked for as MPEG-TS when the provider allows it, since ExoPlayer plays it directly (Apple's player can't). If the server answers with an HLS playlist instead, the player retries the channel as HLS. When a live stream falls behind its window, ends or drops, it reconnects, at most 3 times a minute. Problems show in plain words and never include the stream's address.

## Logins stay private

- Sources, logins included, are saved in one file in the app's no-backup folder, encrypted with AES-GCM under a key that lives in the Android Keystore and never leaves the Shield. Android backup is off.
- No login shows on screen. A pasted link shows only its server, and the password shows as dots.
- `XtreamCredentials` leaves the login out of `toString()`. Stream and API addresses carry it, so they never go into logs or error messages.
- Plain `http://` is allowed, because most IPTV servers and Channels DVR use it.
