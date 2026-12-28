# Couchside for Android TV

The Android TV app, for the NVIDIA Shield. Since December 11, 2026 the Shield is the main TV and the Apple TV app ([../tvos/README.md](../tvos/README.md)) is paused. It's the same lean Couchside, in Kotlin: live TV from your own sources, now and next, and the player come first, then the fantasy overlay ([HANDOFF.md §4.4](../../HANDOFF.md)).

**Status:** Phase 0. Add a source, either an Xtream login (typed, or read out of a pasted link) or an M3U playlist with an XMLTV guide, such as Channels DVR. Browse its folders and channels with what's on now and next, and play a channel. Edit the channel list: hide, rename, renumber and reorder folders and channels, add favorites, and pick another guide when a match is wrong ([below](#editing-channels)). Search every source's channels and folders by name or number ([below](#searching)), and go back to the channels watched lately from Recent ([below](#recent)). See what's on over the next 12 hours in the guide grid ([below](#guide)). In the player, pick a channel's audio track and captions ([below](#audio-and-captions)). Sources are saved on the Shield, encrypted. It builds on every push ([CI](#building)).

Tried on the Shield on December 11, 2026, against a made-up test server on the PC: adding both kinds of source, folders, now and next, playing a channel, changing channels, a channel the server refuses, and removing a source. Not yet with a real provider.

The channel editor was tried on December 13, 2026 on the PC's Android emulator, with its screen set to 1920×1080, against the same test server: every kind of edit for both kinds of source, moving with the D-pad, both guide pickers, undoing, and edits kept after Couchside restarts. Not yet on the Shield itself.

Search was tried on December 13, 2026 on the Android TV emulator (Android 11, with the Shield's 192 MB for an app), against the same test server with 1,800 more made-up channels in 30 more folders: names, numbers, accents, names typed without their spaces or punctuation, folders, a search that finds more than 200, one that finds nothing, a channel list that takes seconds to load, a server that can't be reached and Try again, playing a channel found and changing channel from there, and the hold-OK menu. Not yet on the Shield itself.

Recent was tried on December 13, 2026 on the same emulator and test server: channels played from a folder and from Recent, flipping between them in the player, the order after each, focus when coming back, the hold-OK menu, a hidden folder's channel leaving Recent, and Recent kept after Couchside restarts. Not yet on the Shield itself.

Audio and captions were tried on December 13, 2026 on the same emulator, with one test channel sent to Apple's public HLS example that has CC, subtitles and three audio tracks: the menu and its lists, both kinds of captions on the picture, Back, the CC button, a pick kept when the channel plays again, the system's captions setting, and a channel with nothing to pick offering no menu. The emulator can't decode the example's two Dolby tracks, so it had only one sound and the audio list didn't show; the Shield decodes them. Not yet on the Shield itself.

The guide was tried on December 14, 2026 on the same emulator, against the test server with a guide shaped like a Sunday: programs from 30 minutes to 3¼ hours, some already on, two minutes between programs on one channel, an hour with nothing on another, and a channel with no guide. Moving through programs and channels, the timeline following and stopping at the grid's start, a 60-channel folder, Favorites, playing a channel, changing channel from the player, and Back to the guide and to the list. Not yet on the Shield itself.

Not built yet:
- App-only sources.

## Layout

| Path | What it is |
|---|---|
| `core/` | The logic with no screen: the Xtream and M3U/XMLTV clients, now and next, channel lists and their edits, and the fantasy overlay's (`fantasy/`). It's a Kotlin port of `CouchsideKit`, and its tests read CouchsideKit's fixtures (`apps/tvos/CouchsideKit/Tests/CouchsideKitTests/Fixtures/`), so both apps are checked against the same answers. Plain JVM, so its tests run anywhere. |
| `shared/` | What this app and other apps here draw with: colors and typeface (`Theme`, `Look`, `Text`), the rows and buttons a remote moves through (`Components`, `RemoteTile`, `Focus`), menus, typing, QR codes and the view a player shows in. |
| `app/` | The Android TV app: Jetpack Compose with TV Material, Media3 (ExoPlayer) for playback, OkHttp for the network and Coil for logos. |
| `app/.../data/` | `SourceStore` (the encrypted sources file), `BridgeStore` (the fantasy bridge's address, this TV's device token and the overlay's settings, encrypted the same way by `SealedFile`), `ChannelEditStore` (each source's channel edits), `RecentChannelStore` (the channels played lately) and `OkHttpGetting` (core's HTTP on OkHttp). |
| `app/.../model/` | `AppModel`: the saved sources and their edits, and the folders, channels and guides loaded from them. `VodLibrary`: their movies and shows. `PageLibrary`: what a profile's own pages show. `XtreamShelves`: what they load, kept on the Shield ([below](#lists-kept-on-the-shield)). `Opening`: what's read while Couchside opens. |
| `app/.../fantasy/` | `FantasyModel`: pairs with the fantasy bridge, keeps its WebSocket open, and holds the overlay's settings. |
| `app/.../playback/` | `LivePlayback`: ExoPlayer for one live channel or movie, with the retries described below, how much of it to load (`StreamLoadControl`), and the audio and caption tracks to pick from (`TrackChoices`). |
| `app/.../ui/` | The screens: welcome, home (Live TV and Sources), channel list, player, search (`SearchScreen`), Recent (`RecentRow`), the guide grid (`GuideScreen`), adding a source, source details, typing, the channel editor (`SourceEditorScreen`, `FolderEditorScreen`, `ChannelEditorScreen`, `GuidePickerScreen`, with their shared parts in `EditorParts.kt`), the Fantasy tab and pairing (`FantasyScreens.kt`), and the fantasy overlay on the player (`FantasyOverlay.kt`). |

The core has a few things CouchsideKit doesn't yet: it reads links with the login in their path (`/playlist/<username>/<password>/m3u_plus`), it reads gzip-compressed XMLTV guides, it reads long lists of channels, movies and shows off the main thread, straight out of the answer a row at a time (`JsonRows.kt`), it keeps what a source answered last and shows it while it asks again (`TimedLoads.kt`, `XtreamFiles.kt`, [below](#lists-kept-on-the-shield)), it leaves each show's plot and director out of a source's whole list of shows and makes one text of what many rows say (`XtreamSeries.WHOLE_ROWS`, `Repeated.kt`, same place), it asks again as other players when a server turns Couchside away (`PlayerAgent`, below), it tries a provider's link the other way, as a playlist or as an Xtream login, when the first way is turned away (`NewSource.kt`, below), it stops reading an answer held in memory at 16 MB (`MAX_RESPONSE_BYTES`, below), that limit doesn't apply to an Xtream server's whole channel list, which is read from a file (`liveStreams()` with no folder), it skips a saved guide choice it doesn't know rather than losing the source's other edits (`ChannelEdits.fromStorageBytes`), it searches channels and folders by name or number (`ChannelSearch.kt`, [below](#searching)), it keeps the channels played lately (`RecentChannels.kt`, [below](#recent)), it lays out the guide grid and moves its focus (`GuideGrid.kt`, [below](#guide)), it labels a stream's audio and caption tracks so no two read the same (`TrackLabels.kt`, [below](#audio-and-captions)), and it decides when a stream may start and how much of it to load (`LoadRules.kt`), when a channel reached with Up or Down opens (`ChannelHops` in `RemoteGestures.kt`), and which format a source is asked for first (`FormatMemory.kt`, all [below](#playback)). `ChannelFilter` looks at a name's letters before it tries the adult patterns on it, with the same answers in a fraction of the time. With that, `XtreamException.LoginRejected` keeps the HTTP status it came with, and an Xtream 4xx is worded as a refusal rather than "try again in a minute". Bring them to CouchsideKit when the Apple TV app picks up again.

The fantasy overlay's logic is new in the core and has no CouchsideKit counterpart yet (`core/.../fantasy/`): the bridge's protocol (`BridgeProtocol.kt`, docs/bridge-api.md v1), the state its messages build (`FantasyStore.kt`), the lineup's sections and tags (`Lineup.kt`), the overlay's words and numbers (`FantasyText.kt`), which game a channel shows (`GameMatch.kt`), where the panel and island go (`FantasyLayout.kt`), the bridge's HTTP calls (`BridgeHttp.kt`), what the TV keeps (`BridgeSettings.kt`), and following several teams (`TeamSwitcher.kt`, HANDOFF 4.10: the snapshot's `teams`, `teamKey` on matchups and plays, switching at once from the matchups the TV holds, other leagues' chat as unread counts, alerts for the other teams, and the Fantasy Guide ranking games by every team's players, the other teams' tagged with their league, `FantasyGuide.cards`), and one alert showing every side of a play for a player on more than one team (`Stakes.kt`; a player is matched across leagues by the bridge's crosswalk `pid`, or by name and NFL team without one). Its tests decode the bridge's own snapshot of the made-up matchup, `bridge/test/fixtures/protocol/snapshot.json`, which the bridge's tests write, so the two sides of the protocol stay in step. Port it with the rest when the Apple TV app picks up again.

The Sports tab's logic is in the core too, with no CouchsideKit counterpart (`core/.../sports/`): the bridge's `sports` messages (`SportsModels.kt`, docs/bridge-api.md, Sports tab), the leagues they build (`SportsStore.kt`), and the tab's ranking (`SportsBoard.kt`): the top game, live games by what's at stake for every followed team and their opponents (the Fantasy Guide's counts from `FantasyGuide.cards`, plus the red zone), games to come, finals, each league's live count, and which leagues' scores are behind. `BridgeProtocol.hello(sports = true)` asks the bridge for these. The app sends it on every connect since the Sports tab is in the top bar, so the bridge reads the other leagues' scoreboards while the Shield is connected (every 30 seconds with games on, every 10 minutes otherwise).

The look shared by every screen is in `ui/Theme.kt` (colors) and `ui/Look.kt` (the Quicksand typeface, the color wash behind the screens, line icons). A `FocusSurface` turns cream with the remote on it, so what is inside one takes its text colors from `RowInk`, which switches to dark ones. Quicksand is bundled under the SIL Open Font License (`app/src/main/assets/licenses/`).

What the Shield draws for each frame is kept small, and new screens should follow these rules. Write every text with the app's own `Text` (`ui/Text.kt`), never TV Material's: that one draws each text into a picture of its own first, and a page has 40 to 70 texts. Color a box with `background(color, shape)` rather than `clip(shape)` and then a background, which is one more layer. `clip`, and `clips = true` on a `FocusSurface`, are for a picture, a video or a glow that fills the shape. A page of shelves is a `ShelfPage`, and a page of posters gives its grid `ROWS_AROUND` (`ui/VodScreens.kt`): both make the next row ready before Down asks for it. A poster's title is only written behind its picture when that takes longer than 0.2 seconds to come in, and `ui/Theme.kt` measures words on a thread of its own while a row is on its way. A page nobody touches should draw nothing. An endless animation (`rememberInfiniteTransition`) has the Shield draw the screen 60 times a second for as long as it's up, so that's only for a spinner. What blinks through a game is a `BlinkingDot` (`ui/Components.kt`), which changes ten times a second.

Pictures come through one loader (`data/Pictures.kt`). Before it asks for one, `Artwork.kt` in the core looks at how large it's shown: a TMDB poster or wide picture, and an ESPN team logo, is asked for in the smallest size that fills its place, and as its address says when that size isn't there. Any other address is left alone. Pictures have download queues of their own, 16 at once for those two hosts and 6 for any other, a provider's own server among them, so a page of posters never holds up a list. About 200 posters stay in memory.

The Sports tab (`ui/SportsScreen.kt`, design/ Sports tab mockup) sits between Shows and Fantasy: day buttons, the top game across the screen (`TopGameCard`: the first on now, else the next one), then a row of game cards "For you" (followed teams' and fantasy players' games, left out when the top game is the only one) and one for each league, games on first and finished ones last (`SportsShelves.kt` in the core, which also decides the words on a card). A card is see-through like the app's others, with a glow of each team's color behind its side, and cream with the remote on it. Its clock, channel, both teams' logos, the score and your players are all on it (`GameCardFace` in `ui/SportsCards.kt`, which Home's game cards use too). The logos come from ESPN's picture host by the links the bridge sends; a team's letters stand in until its logo loads. OK on a game that's on plays its best channel, with its other channels on the same source a press of up or down away; on any other game, or one with no channel, it opens the game's page, so OK always does something. Holding OK opens the page of any game, over the whole screen (`ui/SportsGameScreen.kt`), for any league: records, score by period, top performers (the season's leaders before the start), the TV networks, where it's played and, with lines turned on in Settings, the line, beside its channels and, for either team, Follow and Hide scores (`SportsGamePage.kt` in the core decides what shows; a hidden team's page gives nothing away). In the player, a small score bar shows the game on screen in any league, with or without a fantasy matchup (`ui/SportsScoreBar.kt`): when you tune in and when the score or period changes, always, or never (Settings → Fantasy). The core finds the game (`ScoreBar.kt`) from the bridge's channel matches, else from the guide's words for the program, and leaves out hidden teams. Its scores wait for the spoiler shield's delay, and it stays away while you're paused or rewound. The day buttons go from yesterday to six days ahead: another day's games are read when picked (`GET /sports/day`, `SportsDays.kt` in the core) and shown in the same rows. Leagues opens the league choices that are also in Settings. Standings shows any shown league's tables (`GET /sports/standings`), a followed team's first; OK on a team follows it, and a hidden team's record is blank (`SportsStandings.kt` in the core). A followed team's games come first, and the player shows a toast with Watch when one starts, with or without a fantasy matchup. Hidden teams' games show no score, in any league. The rules are in the core (`SportsFollows.kt`), with tests. A banner says when a league's scores may be behind, and the tab says what's missing when the TV has no bridge address or the bridge hasn't sent scores (an older bridge doesn't). A TV with a bridge address that isn't paired yet still shows every league's scores, read with `GET /sports` every 30 seconds, and their channels, but no fantasy players until it's paired. The tab finds games' channels itself on the TV's own sources (`SportsChannels.kt` in the core, `AppModel.findSportsChannels`), for every game the bridge sent none for: all of them on a TV that isn't paired, or with a bridge that has no guide sources in `.env`. It's a port of the bridge's matcher (`bridge/src/match/sports.ts`; keep the two in step) that also covers the NFL, does without guide categories, and reads more ways of writing a channel's name; the file's comment lists the differences. An M3U source's whole guide is looked through; an Xtream source is asked about up to 60 likely channels. Settings → Fantasy → Leagues Shown picks the leagues (NBA, NHL, MLB, college football and basketball, Premier League, MLS, Champions League; the NFL always shows): the TV tells the bridge at once (`sports.leagues`), and the bridge reads a picked league even when its `SPORTS_LEAGUES` leaves it out. Until something is picked, the tab shows whatever the bridge reads. The choices are in the core (`SportsLeagueChoices.kt`). Add to Multiview on a game's page, or OK twice on its card, picks it for Multiview (up to 4, any league; OK twice again takes it off). Open Multiview, or the remote's Play key with two or more picked, plays each picked game's best channel in the Live Multiview (`Screen.Player(multiview = true)`; two side by side, more in the grid), on the source most of them are on; a source's own stream limit can lower the tiles. In the player, up and down still move through the channels it was given. Its tests decode the bridge's own `sports` messages for real Dec 21 games, `bridge/test/fixtures/protocol/sports-*.json`.

The Fantasy tab (`ui/FantasyHubScreen.kt`, the mockup's Fantasy page) is about this week's matchup: the score, projections, win chance and margin on top; then Games that matter now (live games with players from the matchup, most at stake first, up to 3; OK watches the best channel, and Multiview these opens them in the 2×2 Live Multiview), Your starters with a tag each (Live, Red zone, Halftime, Final, the kickoff time, Out, On bye; OK on a live one watches it), Heads up for starters who are out, doubtful or on bye (it says to change the lineup in your league's app: Couchside only reads it), and Still to play with whose players are in each game, plus All games in Sports. The League row below opens Standings, Around the league, Recaps, League chat, Rosters with bench and IR (you vs opponent, your lineup, or theirs), or the NFL scoreboard under it, and has the Commissioner's Room, Switch leagues, Team colors and Fantasy settings. OK on the matchup switches leagues too. Its logic is in the core (`FantasyPage.kt`), with tests.

## Playback diagnostics

The Android-only `core/playback` recorder adapts SundayRoom's bounded playback timeline and health counters. It has no CouchsideKit counterpart. Core tests use a fake monotonic clock. Keep capture code independent of player decisions and user data.

On the TV use **Settings → Playback → Playback Diagnostics**. Start recording before a new selection. **Playback Summary** reports counts and **Save Playback Report** writes a local JSON snapshot. Recording is off by default. Saved reports are not uploaded. Exporting never requires the fantasy bridge.

See the [controlled playback runbook](tools/playback/README.md) for local test streams, the ADB snapshot helper, and report verification.

### Android TV playback recovery

The request and recovery policies in `core/playback` are Android-only. They do not change the paused CouchsideKit player or the shared fixtures. Automated cross-provider recovery stays off until a provider mapping can verify a unique channel, region, language and time offset. An apparently exact guide ID or game listing alone is insufficient. Stream Guardian offers a choice on stalls, including for saved Auto settings. A failed channel keeps its place in the original list. OK retries that channel using the current source and account state.

## Building

On David's PC, open `apps/androidtv` in Android Studio, or build from PowerShell:

```powershell
cd apps\androidtv
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew :core:test :app:assembleRelease
```

The APK is `app\build\outputs\apk\release\app-release.apk`. Install that one on the Shield: it's shrunk and optimized by R8 and not debuggable, so Compose runs much faster than in a debug build. Next to it, `baselineProfiles\1\app-release.dm` is the profile that has Android 9 to 11 compile the app at install (`app/src/main/baseline-prof.txt`). It's signed with the PC's debug key (there's no release key yet), so it installs over an earlier debug build and keeps the saved sources. `:app:assembleDebug` still makes `app\build\outputs\apk\debug\app-debug.apk`, for Android Studio's debugger. The first build downloads the Android SDK platform 37.1 by itself, because Compose 1.13 and Coil 3.7 are built against it.

[androidtv.yml](../../.github/workflows/androidtv.yml) runs the same on Linux, plus the debug build, for every push and pull request that touches `apps/androidtv/` or the shared fixtures. It keeps the release APK as the run's `couchside-androidtv-release` artifact, signed with that run's throwaway key, so installing it means uninstalling the PC's build first. To read a failure:

```powershell
gh run view --log-failed
```

## Benchmark Suite 2.1

Android Labs only. Fresh full-screen Balanced live .ts selections use a 600 ms startup target. Recovery after a stall stays at 6 s. HLS, unrecognized URLs, fallback, other profiles, VOD, tiles, regular Couchside and Apple platforms retain their existing policies. Validate on hardware before any broader rollout. Select Compare TS in the kit for the reference and candidate on identical cards.

The Android-only `suite` build tests the optimized standalone player with local fixtures through USB. Its package, source library and diagnostics are isolated from Labs IPTV and regular Couchside. It has no launcher icon. Use the [matching Windows runner](tools/playback/bench2/README.md). Never install a CI build over the existing Labs app.

## Installing Couchside Labs IPTV alongside Couchside

**Build I** is the standalone Android TV player. The benchmark build type sets `BuildConfig.IPTV_ONLY` at compile time. Only this variant uses the blue **LABS · IPTV** tile and the separate `com.buddyhug.couchside.benchmark` data directory. It updates the same signed slot as Test A–E, Labs F and IPTV G–H. Regular Couchside keeps its own package and saved data.

In **Live TV**, highlight any provider name and press **OK** to fold or reopen its folders. **Left** from a folder, Favorites or Edit folders jumps to the provider name. The chevron points down when open and right when closed. Recent stays above the providers. Each viewer starts with every list open. Android TV saves folded sections by source ID in that viewer's profile. Folding leaves the provider enabled for playback, search and the guide. This sidebar preference is specific to Android TV.

IPTV uses the same live and VOD players, provider sign-in, EPG, search, replay controls, manual multiview and diagnostics. It bypasses bridge startup, remote commands, sports polling, pairing and overlay work. This also disables bridge-dependent Karaoke, AI search, extra metadata and team banners. A saved Fantasy startup choice opens Live TV subject to profile visibility. Filtering does not erase the old preferences. Android TV alone uses the player tab policy. No protocol or Apple client changes are needed.

`debug` and `release` retain the connected app. The editions still share source and some UI state types. Keep playback fixes shared. Verify the optimized benchmark package and matching profile before measuring. Only repeatable Shield playback results should drive changes to decoder preference or buffering.

On Windows, extract the [Labs kit](tools/playback/usb/labs/READ%20ME.txt). In File Explorer double-click **Install Couchside Labs.cmd**. Use **Run Couchside Benchmarks.cmd** in that folder for automated measurements or **1 - Playback.cmd** for manual timing. The benchmark scripts never change the installed APK. Use **Restore Test E.cmd** only to return to the earlier A–E kit. Save any open reports before changing builds.

For a first install from source on an Android 11 Shield, with just that device connected, run these commands from `apps/androidtv` in PowerShell.

```powershell
./gradlew :app:assembleBenchmark
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$testDir = "app\build\outputs\apk\benchmark"
& $adb install-multiple -R "$testDir\app-benchmark.apk" "$testDir\baselineProfiles\1\app-benchmark.dm"
```

Use lowercase `-r` only to update a known test build signed with the same key. Use the APK and profile from the same build. A different signing machine can cause a conflict within the test package. Never remove the regular app to resolve it. The player class still uses the original Kotlin namespace. The Android component is `com.buddyhug.couchside.benchmark/com.buddyhug.couchside.MainActivity`.

## Installing on the Shield

The Shield is plugged into the PC by USB, with USB debugging on. Install and start the app:

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install-multiple -r app\build\outputs\apk\release\app-release.apk app\build\outputs\apk\release\baselineProfiles\1\app-release.dm
& $adb shell am start -n com.buddyhug.couchside/.MainActivity
```

Couchside then has its own banner in the Shield's apps row. Both builds are signed with the PC's own debug key, so a build from another machine won't install over it until Couchside is uninstalled, and uninstalling forgets the saved sources.

**Install the `.dm` along with the APK.** It's the app's profile, and with it Android compiles the app during the install. A plain `adb install -r app-release.apk` leaves nearly all of it uncompiled until the Shield has sat idle, maybe a day later, and until then every list and menu is interpreted or compiled while you use it. The install takes a little longer for it. To see that it worked, look for `status=speed-profile` and `reason=install-dm`:

```powershell
& $adb shell dumpsys package dexopt | Select-String -Context 0,2 com.buddyhug.couchside
```

If it says something else, this compiles all of it, without the profile, and closes Couchside if someone is watching it:

```powershell
& $adb shell cmd package compile -m speed -f com.buddyhug.couchside
```

To see where time goes on the Shield, the release build can be profiled over adb (`profileable` in the manifest): `adb shell simpleperf record --app com.buddyhug.couchside -g --duration 20 -o /data/local/tmp/perf.data`, or a Perfetto trace with `atrace_apps: "com.buddyhug.couchside"`. `adb shell dumpsys gfxinfo com.buddyhug.couchside` counts the slow frames.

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

## Home

The first tab, and the screen Couchside opens on unless Settings → Profiles & Home → Startup Screen says otherwise (`HomePage.kt`, from the approved whole-app mockup). A row with nothing in it is left out:

- **The hero:** the top five movies and top five shows on the first Xtream source, turn about, as on the Movies and Shows tabs.
- **Right now:** the fantasy matchup (OK opens Fantasy), then up to 8 of today's games, on now first and followed teams' first (`SportsView.rightNow` in the core). OK plays a game that's on; one that hasn't started, or has no channel here, opens its page on the Sports tab.
- **Continue watching:** movies and episodes partway through, from every source. OK carries on.
- **Recent channels** and **My watchlist**, from every source too.

What the Sports tab and Home share (today's games, reading scores without pairing, finding and playing a game's channel) is in `SportsToday.kt`. Home waits 4 seconds before it looks for channels, since that reads whole channel lists.

## Live TV

Live TV is one screen, laid out like the guides of IPTV apps such as AnyTV and TiviMate (`LiveTvScreen.kt`, Dec 20, 2026):

- **Categories** down the left: Recent, Live NFL (the week's games a source carries, red zone first, when the bridge has matched any), then each source with its Favorites, its folders as edited, and Edit folders. Moving onto a category shows its channels at once; a folder that isn't in memory yet loads once the focus stops on it, from the Shield if it was open before.
- **Channels** in the middle: the logo on a tile, then what's on now with a bar for how far in it is, the channel's number and name, and a count of your players when the channel shows a game that matters to a followed team. OK previews a new channel and expands the current one. Holding OK offers Add to/Remove from Favorites, Show in the guide, Hide and Edit.
- **Preview** on the right: the channel picked with OK, muted, with now and next, the program's description, and your players in the game with their points. OK again shows the same stream full screen, without opening it again ([The remote](#the-remote)).
- **The guide** for a category opens with the remote's Guide or Menu key, or Show in the guide from holding OK on a folder or channel. Guide in the top bar opens it too.

It replaces the earlier list of folders, then a channel list, then the guide: the channel list and guide screens are still there for Search's folders.

## Editing channels

A source's channel list can be edited on the Shield without changing the source. In Live TV, **Edit folders** under a source in the categories opens the editor, and so does the source's own screen in Sources. Holding down OK on a folder or channel in Live TV offers the quick changes: hide it, add it to Favorites, or edit it.

- **Folders** (Xtream categories, M3U groups): show or hide, rename, put in order.
- **Channels:** show or hide, rename, renumber, put in order, move to another folder, add to Favorites. A folder's shown channels can be numbered in order from a starting number.
- **Guide**, when a channel's match is wrong: another channel's guide (Xtream), another channel in the source's XMLTV guide (M3U), or none. The picker lists 300 at a time, and searching finds the others.
- **Undo:** for a channel, a folder, or every change to a source.

To move a folder or channel, hold down OK on it and choose Move, then press up or down and it follows. OK puts it down, and Back puts it back. `MoveMode` in the core keeps the order while it moves.

It's the Apple TV app's editor ([../tvos/README.md](../tvos/README.md#editing-channels)), with the same rules for how edits apply (`EditedChannelList`), the same keys for channels (`ChannelKey`) and the same JSON, and the core runs the Swift tests, ported. What's different on the Shield:
- **Where edits are kept.** Each source's edits are a file of their own in the app's no-backup folder (`channel-edits/<source id>.json`), written off the main thread. One source's edits are still capped at 256 KB, but there's no cap on every source's together: that one comes from tvOS's small settings store, and Android doesn't clear an app's files when space runs low. Removing a source removes its file. Android backup is off, so uninstalling Couchside loses them.
- **Loading.** The Apple TV app loads an Xtream source's whole channel list. The Shield keeps loading a folder at a time, and loads the whole list only when it's needed: for Favorites, for a folder with channels moved into it, for the guide picker, and for Search. A provider with thousands of channels sends that list as one answer bigger than the 16 MB limit (below), so it goes to a file and is read a channel at a time.
- **A way in from Sources.** Live TV's way into the editor comes after every one of the source's folders, and a provider can have hundreds, so a source's screen in Sources opens the editor too. The Apple TV app has only Live TV's.
- **The remote.** Holding down OK takes the place of holding down the touch surface, and the D-pad moves a folder or channel. The editor's questions and menus open over the screen.

## Searching

**Search**, in the top bar, finds channels by name or number, and folders by name, in every source at once. It opens with the keyboard up. A source with hundreds of folders is a long way to scroll, and this is the quick way to a channel.

- **What counts.** Case, accents, spaces and punctuation don't: "tele quebec" finds Télé-Québec, "espn2" finds ESPN 2, and "ae" finds A&E. A channel is found by the name it shows, the name its source gives it when it's been renamed, or its number. A folder is found by either of its names.
- **What's found.** What Live TV shows: channels in folders that aren't hidden, and favorites wherever they are. Hidden channels, and the channels in hidden folders, aren't.
- **The order.** A channel whose number is what was typed comes first, then names that are what was typed, then names that start with it, then names with a word that starts with it, then names with every word typed, in any order, and last, names with it anywhere. Among equal matches, favorites come first, then channels in Live TV's order, then folders.
- **Long lists.** The first 200 show, with how many were found. Typing more of the name finds the others.
- **The remote.** OK on a channel plays it, and Up and Down in the player then move through the channels found in its source. Back comes back to the results, on the channel that was playing. OK on a folder opens it. Holding down OK on a channel offers to add it to Favorites or go to it in its folder.
- **Voice.** A **Speak** button beside the field opens the system's speech screen (Google's, on a Shield, which listens through the remote's mic). What was heard goes into the field, with a leading "search for", "watch", "play" and the like dropped (core `VoiceQuery`, with tests), and focus lands on the best match. The button only shows where something on the device can listen. The Assistant can also hand over words: "search Couchside for batman" opens Search with them (`android.intent.action.SEARCH`, `MainActivity.takeSearch`). The remote's mic button itself belongs to the Assistant; an app can't take it over. Not tried on the Shield yet.

Search needs each source's whole channel list, so it starts loading the lists when Search opens, while the name is still being typed. Folders show as soon as a source's folders are in, and its channels once the whole list is. The lists are [kept on the Shield](#lists-kept-on-the-shield), so only the first search ever waits for the source. The rules are in the core (`ChannelSearch.kt`), with tests; CouchsideKit doesn't have them yet.

## Movies and Shows

From the first Xtream source (`ui/VodScreens.kt`). Each tab opens with a hero (`ui/VodHero.kt`), then rows of artwork: Continue watching (movies in Movies, episodes in Shows), My watchlist, Categories as colored tiles, and a row for each of the source's first six categories. A category's tile, or See all at the end of a row, opens the whole category as a grid with the other categories along the top. Back from a movie lands on its poster.

A show opens on the episode watched last, with Resume, and its season's episodes side by side. Once an episode is finished, Couchside doesn't remember it, so Resume can't offer the one after. Trailers and critics' ratings aren't shown: sources don't send them.

- **The hero** is a top ten, from the source's own "Trending" (or "Top 100", "Popular", "Most watched") category in its order, else from its first category by rating (`VodPicks.kt` in the core, with tests). It never uses an adult category, or one the country filter hides. It turns every 9 seconds until the remote is on it; then Left and Right turn it and OK opens the title. The wide picture is the source's backdrop, or the poster at the side when it sends none.
- **New** is on titles the source added in the last two weeks, and on shows it changed in that time (`last_modified`), which is usually a new episode. At most 20 in a list, the newest, for providers that date their whole library the day they load it.
- **Titles** are under every poster. Settings → Appearance → Titles Under Posters turns them off.

Search shows movies, shows, actors and fantasy players on the left, and channels and folders on the right.

## Recent

**Recent**, a category in Live TV, lists the last 10 channels watched, from every source, the latest first. Each card shows the channel's logo, number and name, what's on now, and its folder (and its source, when there are several). OK previews the channel. Press OK again on that channel to go full screen. Up and Down then step through the other recent channels from the same source.

- **What counts.** A channel opened from a list counts at once. One reached with Up or Down in the player counts once it's been on for 5 seconds, so flicking past channels doesn't fill Recent.
- **What shows.** What Live TV shows, as with Search: a channel hidden since, or in a folder hidden since, is left out unless it's a favorite. So is a channel its source no longer has, or whose source can't be reached right now.
- **The remote.** In Live TV’s Recent list, hold OK to toggle Favorites. The separate horizontal Recent row on Home opens a channel directly.
- **Big providers.** Recent remembers each channel's folder too, so an Xtream source loads just those folders to show it, not its whole list.

Recent is kept on the Shield in one small file in the app's no-backup folder (`recent-channels.json`), as source ids, channel keys and folder ids: never a stream's address, which can carry a login. Removing a source takes its channels off Recent. The rules are in the core (`RecentChannels.kt`), with tests; CouchsideKit doesn't have them yet.

## Guide

**Guide**, in the top bar and the first row of a folder opened from Search, shows the same channels as a grid: the channels down the side, with their logos, and their programs along a timeline from the half hour that's on now to 12 hours later, two and a half hours at a time. The top bar stays over it (`ui/TopBar.kt`, shared with the tabs), also when the guide was opened from the player or a folder. OK on the Guide tab opens the categories. Above the grid, the focused program's channel, title, times, how long it has left or how soon it starts, and its description.

- **What shows.** The channels as the list shows them, edits and all. A program is as wide as it runs. One on now is brighter, and a line down the grid from the time on a pill shows the moment. A stretch the guide says nothing about shows as empty half hours. Guides often leave a minute or two between programs: a gap under 10 minutes goes to the program before it, so the focus never lands on a sliver, and the details still give the program's own times.
- **The remote.** Left and right move from program to program, and the timeline follows. Up and down move from channel to channel and keep the time, so the focus doesn't drift sideways past short programs. Holding Up stops on the first channel. Press Up again to focus the active preview, then Up for the tabs or Down to go back to the grid. With no active picture, Up goes straight to the tabs. Channel Up and Down (or Page Up and Down, or a controller's shoulder buttons) move a screenful of channels at a time, and Rewind and Fast-forward jump an hour back or ahead along the timeline. A line down the grid marks now. OK previews the channel. OK on the same channel expands it. Up and Down in the player step through the folder's channels. Back comes back to the guide, on the channel that was playing.
- **Fantasy tags.** With a matchup on, a channel the bridge matched to a game that isn't over says how many starters of every followed team are in it, and how many of their opponents' ("2 yours · 1 opp", or "Red zone · …"), a player on two teams counted once, as the Fantasy Guide counts them. A program whose title or description names both teams of such a game, and that's on at its kickoff, gets the same count on a green pill (red in the red zone), on any channel, so a replay later in the week doesn't. The rules are in the core (`GuideStakes.kt`), with tests.
- **Guide data.** As for now and next: an Xtream source's guide comes a channel at a time, for the rows on screen, and an M3U source's XMLTV guide is read for 12 hours. For Xtream, Couchside asks for 12 programs instead of 4. How far ahead a row goes depends on how much the provider sends.

The layout and moves are in the core (`GuideGrid.kt`), with tests. CouchsideKit doesn't have them, and the Apple TV app shows only now and next.

## The remote


The full-screen player supports double presses for the actions below. The double-press window in `RemoteGestures.kt` does not apply when choosing or expanding a preview in Live TV or Guide.

| Player | Press | Double press | Hold |
|---|---|---|---|
| OK | Banner, then its buttons | Last channel (`ChannelRecall`, same channel list) | Move the island; with no overlay, the Options menu |
| Up / Down (and Channel +/−) | Channel ±1, opened at once; while presses keep coming, only the channel you stop on opens (`ChannelHops`) | | Then 10 channels at a time |
| Left | Island open, focus, close | | Close the island |
| Menu | Options | Teams | Flip Overlay / Side by side |
| Guide | Fantasy Guide strip | Full TV guide | |
| Y (yellow) | Next team | Previous team | Cycle teams on or off |
| Back | Close the top layer | Leave the player to where it was opened | |
| Play/Pause, Rewind, Fast-forward (remotes that have them) | Pause or resume live TV; back 15 s; forward 15 s (or to live) | | |

**Back on a top-bar page** (Home, Live TV, Movies, Shows, Sports, Fantasy, Settings): the first Back moves focus up to that page's pill in the top bar (the page stays); Back from the bar asks "Exit Couchside?" (`HomeScreen`, `BackHandler`).


**Live TV and Guide**

| Action | Result |
|---|---|
| Highlight another channel or program | Browse without changing the picture. |
| Press OK on a different channel | Start a muted preview immediately. |
| Click the active picture, focus it and press OK, or press OK on the previewing channel | Go full screen. The selection has no time limit. |
| Hold OK on a Guide program | Open the program menu. Watch now goes straight to full screen. |
| Hold Back while browsing | Go to the current live channel, or reopen the last live channel if playback was stopped. |
| Tap Play/Pause while browsing | Expand the active preview or small window. With no active picture, resume what you watched last, including a movie or episode. |
| Hold Play/Pause on the small window | Close the window. It stays off until a full-screen player opens. |

A normal Back keeps the screen's own action. The shortcuts leave the active player, text entry, profile choice and exit confirmation alone. The live return belongs to the selected profile and keeps the channel list for Up and Down.

Live TV, Guide, the small window and full screen use one `BackgroundPlayer` in `ui/NowPlaying.kt`. Expanding the current stream changes its surface, volume and buffering policy without tuning again. Screens that hide the window, such as Settings, can release the connection. In that case returning to live TV needs a fresh tune. The small window can be disabled under Settings → Appearance & App → Picture in Picture.

**The banner's buttons.** OK shows the banner, and OK again goes to the buttons on it: pause, back 15 seconds, Favorites, captions when the stream has them, Fantasy and Trash Talk when the overlay is on, the TV guide and the menu. Left and Right move along them and OK presses one. Up, Down or Back leaves them without changing the channel, and so do 8 seconds without a press.

| Movie or episode | On the timeline | On the buttons (Down goes to them, Up or Back leaves) |
|---|---|---|
| OK | Pause or play | Press: pause, back 15 seconds, start over, next episode, Audio & subtitles, Speed & sleep, Cast |
| Left / Right | Back 15 s / ahead 30 s | Move along the buttons |
| Menu | Next episode | Next episode |

### Multiview

The player's menu has **Multiview…**: Picture-in-picture, Side by side, 2×2 grid, or One big, three small. It starts with the channel on screen, then the one watched before it. Two games picked on the Sports tab open side by side, three or four in the grid. A source's own stream limit caps the tiles, and the two layouts for two play only two streams. The logic is in the core (`LiveMultiview`, tested).

| Multiview | Press | Double press | Hold |
|---|---|---|---|
| OK | Sound from this tile | Make this game the big one, or back to equal; in picture-in-picture, swap the two | Multiview menu: layout, resize, move the small window, change, add or remove a channel, full screen |
| Arrows | Move between tiles | | |
| Channel +/− | Change this tile's channel | | Then 10 at a time |
| Fast-forward / Rewind | This tile bigger / smaller (the small window, in picture-in-picture) | | Keeps going |
| Menu | This tile full screen | | |
| Back | Leave Multiview | Leave the player | |

Resize, Move the small window and Change channel turn the arrows over to that job until OK or Back.

### Karaoke

On the Karaoke page, Down from the tabs lands on **Sing**: one press starts the song on stage or the one up next. OK on a queue row opens its menu (Find this song for one a guest only typed, Sing next, Remove).

| During a song | Songs folder song | YouTube video |
|---|---|---|
| OK | Pause, with a menu: Go on, Start over, Next singer, Back to the queue | Pause or go on (no menu: nothing may sit over YouTube's player) |
| Hold OK | Mic mixer: Mic, Echo, Tune | The same |
| Play/Pause | Pause or go on | The same |
| Left / Right | The original singer quieter or louder, once the song is split | Move a music video's words sooner or later |
| Up / Down | Where the words show; in a duet, swap the mics; in Just lyrics, the mic's level | Down hands the remote to YouTube's own buttons, such as Skip ad |
| Rewind / Fast-forward | Sound delay 20 ms less or more | |
| Back | To the queue; the singer keeps their turn | The same |

In Live TV and its Recent list, hold OK for Favorites. The separate channel lists in Search still use a double press for Favorites.

- **Lists:** the D-pad moves and OK opens. Back goes back, and each list remembers where you were.
- **Editing:** holding down OK on a folder or channel opens its menu. While something moves, up and down move it, OK puts it down and Back puts it back.
- **Top bar:** left and right across the tabs show each page the moment the remote lands on a tab, so there's no need to press OK (OK still works). Left on who's watching goes around to Settings, and Right on Settings to who's watching; holding the key stops at the end. Down goes into the page. Guide opens the same way, with the remote staying on the bar until Down, and Live TV starts no preview video until focus is in the page.
- **Recent on Home** opens a channel directly. In Live TV, the same channel opens in preview first.
- **Guide:** left and right move from program to program, up and down from channel to channel, and Up from the first row to the active preview or top bar. Left at the start opens the categories. Channel Up/Down page, Rewind/Fast-forward jump an hour. OK previews or expands the selected channel.
- **Search:** the keyboard comes up as Search opens. In the results, OK plays a channel or opens a folder, and holding down OK on a channel opens its menu.
- **Player:** Up and Down change the channel, wrapping around at the ends, and so do Channel + and −. OK or Info shows the channel banner for 4 seconds, and so do Left and Right when there's no matchup. While the banner shows, OK opens the menu: audio and captions when the channel has them to pick from ([below](#audio-and-captions)), and the fantasy overlay's layout and look. When a channel won't play, OK tries it again. OK acts when it's let go, so holding it can move the island.
- **Fantasy:** with a matchup on, Right opens the fantasy panel and Left opens and closes the island. Following several teams (HANDOFF 4.10), Left on the island focuses it first (a cream edge and "Up or down for teams"): Up and Down then switch teams, and Left again closes it. The focus ends 5 seconds after the last key, or with any other key. The yellow (Y) button steps to the next team at any time, and the player's menu has Teams. Teams also has **Sleeper username…**, which sets the Sleeper account this TV's Sleeper leagues come from (Fantasy settings has it too). The bridge checks the name with Sleeper, and Follow another team then lists those leagues. The island shows the new team's name for a moment after each switch. **Cycle teams**, in the player's menu and off by default, moves on every 10 seconds to the next team with a starter playing, while two or more are; it waits while a menu, the chat or the Guide is open. When several red-zone drives start at once, the alert and **Auto-follow red zone** pick the active team's starter first, then your other teams' starters (the alert names the team), then, with opponent threats on, the active team's opponent. In the panel, Left and Right change its tab and Up and Down scroll it. Hold OK to move the island; Back closes the panel or puts the island down ([below](#fantasy)).

## Playback

Xtream channels are asked for as HLS first, or as MPEG-TS with **Prefer HLS** turned off in Settings, and in the other format when that one fails. Once two channels in a row have only played in the other format, that source is asked for it first (`FormatMemory` in the core, with tests), so a provider that turns one format away doesn't cost a request on every channel change. If the server answers a plain address with an HLS playlist, the player retries the channel as HLS.

**How soon a channel starts.** A channel has to have 2 seconds or more ready before it plays (`LoadRules` in the core, with tests; Settings → Live Buffer), but one that comes in at least twice as fast as it plays starts with 1 second: HLS and movies fill up faster than they play, so waiting gains nothing. A raw MPEG-TS stream comes in only as fast as it's broadcast, so it keeps the longer wait, which is all the buffer it will ever have. A stall waits longer too, and the Steady setting never starts early.

A live stream that falls behind its window, ends or drops can reconnect five times in a rolling two minutes. A single failing load gets at most six transient retries. Authentication failures stop. A missing initial format can fall back to the alternate address for the same channel once. A 20-second wait without playback progress spans format changes and segment retries. Pausing, leaving the foreground or ending a movie stops that timer. Problems show in plain words and never include the stream's address.

Seekable movies keep their own position and play intent through a reconnect, a Retry and Home. Start over deliberately clears the old position. A movie that cannot seek says so while its controls are visible. A failed first open cannot delete an existing Continue watching entry.

**Signal check.** The live player's menu has "Signal check" (the movie player's bar has a button): a card at the top right with the real picture size and frame rate, the screen's refresh rate, dropped frames, rebuffers, buffer length, the stream's bitrate and the measured connection speed, and a plain verdict: Healthy, Stream starving (the feed or your connection), or Shield struggling to render (frames dropped with a full buffer). Off each time a player opens.

## Audio and captions

When a channel has more than one sound or any captions, the banner says so ("OK for audio and captions", or just one of them), and OK opens the menu. Each list opens on the track in use: pick another, or press Back to go back to the menu. The remote's menu button opens the same menu, and a remote with a CC button opens the captions straight away.

Tracks go by the stream's own name for them, or else their language. When two would read the same, what tells them apart is added: audio description or commentary, then the channels (Stereo, 5.1), then the format (Dolby Digital, AAC). Captions add CC or Subtitles. That rule is in the core (`TrackLabels.kt`), with tests.

Captions start off unless the Shield's own captions setting is on, in its Accessibility settings, and then they're in that setting's language. A pick in the player carries to the channels after, in the same language when they have it, until Couchside closes. Captions show when the stream says it has them: CC sent inside the picture without the stream saying so doesn't show yet.

## Fantasy

The fantasy overlay shows your Yahoo matchup over the game, drawn as `design/mockup.html` draws it, in the mockup's 1920 × 1080 units. It comes from your own fantasy bridge (`bridge/`), never from Yahoo directly.

- **Pairing:** in the Fantasy tab, type the bridge's address (such as `http://192.168.1.20:8787`), then Pair this TV. Scan the QR code with your phone, or open the bridge's `/pair` page and type the code, and sign in to Yahoo there. The TV waits on the bridge's socket for its device token, keeps it encrypted ([below](#logins-stay-private)) and connects with it from then on, again after 1, 2, 4, 8, 15 and then every 30 seconds when it drops. An optional **Fallback address** (Settings → Fantasy), such as the bridge's Tailscale address, is tried at once when the main one can't be reached, and the TV goes back to the main one (checked every 20 seconds) once it answers; both are the same bridge, so one pairing covers both. League picks the league to follow when you're in more than one.
- **The panel** (Right): the matchup, what you need, and My lineup, Opponent and Live feed: the win chance through the day and the scoring plays, newest first. Rows say Red zone, On screen or Root against.
- **The island** (Left): the score and win chance in a pill, and opened, what you need and your players on now. It grows a moment when points come in. It has six spots, top and bottom at the left, middle and right; the arrows move it between them while you hold it (hold OK, then OK or Back to put it down).
- **The scorebug:** the game on the channel you're watching and how many of your matchup's players are in it. Until the bridge matches channels to games (Phase 3), the TV finds the game from the guide: the program on now has to name both teams (`GameMatch.kt`).
- **Layout,** from the player's menu or the Fantasy tab: Overlay floats the panel and island over the full-screen picture. Side by side docks them in columns and puts the whole 16:9 picture in the space between, with the scorebug under it and nothing over it. The island sits at the top of a column, which Left and Right pick while you hold it. The video's view stays where it is while its frame changes, so switching doesn't restart the stream.
- **Look:** Standard, or Doo Doo & Chuckles: gold for you, brown for your opponent, 😂 and 💩 beside the teams, and the league's name in the top bar in Couchside's space. Only colors change; nothing moves. The red zone stays red.
- **When a score arrives.** While games are on, the bridge reads the scoreboard every 8 seconds and sends each game that changed, whole, and the app then makes every game's row and card again. A screen should compose only what a score changed. Three things keep it so. `compose-stability.conf` tells Compose that the classes of `core.sports` and `core.fantasy` never change once they're made, so a card handed a game equal to the one it drew is left alone: `:core` is built without the Compose compiler, which otherwise takes every new object for a change (the file says what may be listed in it). The scores (`fantasy.store.state`) are read in the smallest function that shows them, such as `TimeAndMatchup` in the top bar and `LiveTvTab`, never at the top of a screen that mostly shows something else. And a time handed down a page comes from `rememberMinuteClock`, not `Instant.now()`, which is a new value every time. With the demo game's second half played 30 times faster, the functions composed each second fell from 601 to 250 on Sports, 365 to 245 on Home, 204 to 145 on Live TV and 183 to 130 on Fantasy.

League, team and player names are plain text: Compose doesn't read markup, so a team called `Taco <Tuesday> & Co` shows just like that.

## Lists kept on the Shield

Couchside opens on what each Xtream source answered last and asks again behind it, so a screen doesn't wait for the provider. The source's folders, channels, movies, shows and title details are kept in the app's cache folder, a small file for each answer (`XtreamFiles.kt` in the core, with tests). All 13,700 channels of a big provider read back in a few milliseconds; asking for them takes seconds.

- **How new.** Folders and channels count as new for 10 minutes, and movies and shows for 12 hours. After that they still show at once, and the source is asked again behind them: from 4 seconds after Couchside opened, two answers at a time (`TimedLoads.kt`). A screen that's open changes only if something in its list did. A source that doesn't answer is asked again a minute later at the earliest, and what was there stays.
- **How long.** Two weeks after the source last sent it, and 48 MB and 500 files in all, the oldest going first. Removing a source deletes its files, and Settings → App & Backup → Refresh Guide & Artwork deletes them all.
- **What isn't.** Guides, and M3U playlists: each channel in one has its address, which can carry the login. A picture's address with the source's password in it is left out too.
- **How much memory.** A big provider has tens of thousands of titles, and the Shield gives an app 192 MB. Search, the Movies page's collections, a page of your own such as Colombia, and AI search all load everything a source has, and it stays loaded. So a source's whole list of shows comes without each show's plot and director, from the provider (`XtreamSeries.WHOLE_ROWS`) and from the file (`readWhole` in `XtreamFiles.kt`, which passes over the plots in a file an older version kept): the hero and a show's page take them from the show's own details. A category's list still has them. And what many rows say, such as a category's id, a rating, a genre or "mkv", is one text for the whole list (`Repeated.kt`). With a made-up provider of 46,000 movies and 35,000 shows, opening Movies, Shows, Search and the Colombia page kept 89 MB of lists before and 59 MB after. A field that a whole list should carry goes in `SHORT` in `XtreamModels.kt`; anything long that only a title's page reads should come from its details instead.
- **What runs for every title.** Each name is tidied when its list loads (`TitleText.shown`, the title a poster shows) and again for every search of a whole library by name (`SpanishTitles.key`, which themed collections, Spanish picks and AI search use). So `TitleText` reads a name by hand, letter by letter, and a name that needs nothing comes back as the same text. Patterns (`Regex`) did the same and made about 1 KB of garbage for each name, 255 MB the first time Search opened on that made-up provider, against 167 MB now, and took five times as long. Anything new that runs once for every title or channel should make no pattern, formatter or other helper as it goes, and its tests should hold it to what the patterns gave (`TitleTextTests.kt` keeps the old patterns for that).

A screen that shows a list reads `model.channelChanges` (or `wholeListChanges`, or `vod.changes`) in what loads it, and looks again when it goes up; `rememberChannels` (`ui/ChannelsLoad.kt`) does that for channels. The spinner only shows after 150 ms, so a list that's here never flashes one.

**As Couchside opens**, Android takes a while to make the window. Two other threads read what the first screen needs in that time (`CouchsideApplication.onCreate`): what's saved, sources and profile first (`SavedState`), then the lists behind Home's hero and Recent, the first title's details and its picture (`FirstLists`, both in `model/Opening.kt`), and beside those the HTTP clients and the typeface. The models start with all that, so Home's first frame is the whole page. The main thread waits for `FirstLists` 0.1 s at most; what isn't there by then loads as on any other screen. Something new that the first screen reads from the Shield belongs in one of those two, not in a model's constructor, which runs on the main thread.

## Profiles

Each person in the house can have a profile: their own favorites, watchlist, Continue watching and Recent. Settings, the parental PIN, the fantasy pairing and the sources' logins are shared. The Couchside icon at the left of the top bar, which shows whose profile it is, or Settings → Appearance & App → **Switch Profile**, opens "Who's watching?", where OK picks a profile, **Add profile** makes one (up to 6), and holding OK on a profile renames or deletes it. With more than one profile, the app opens on that screen. Your existing favorites, watchlist and Continue watching become the first profile ("Me", or the name typed in Settings), and nothing is moved. Backup and restore cover only the first profile.

**Sources for each profile.** With two or more sources, Settings → Sources & Channels → **Sources for** (name) turns any of them off for the profile watching now, and holding OK on a profile in "Who's watching?" → **Choose sources** does it for any profile. A source that's off is left out of Live TV, the Guide, Home, Movies, Shows, Sports, the Colombia page and Search there; its login stays, and so do the profile's favorites on it. New sources start on for everyone, and the last one can't be turned off. **Search Sources That Are Off**, on the same page and as a button on Search, has that profile's searches find things in them anyway. In the code, `AppModel.sources` is what the profile shows, `savedSources` is everything (Settings, the editors, loading), and `searchSources` is what a search looks through.

**AI search.** Search also takes a request in plain words, typed or spoken, such as "a funny heist movie in Spanish". When three or more words match no name, it asks Claude through the bridge which movies and shows fit, and shows the ones your sources have under **AI picks in your library**; **Ask AI for** does it for anything else you typed. It needs your own Claude API key as `ANTHROPIC_API_KEY` in the bridge's `.env`, and each new request is billed to it. The **AI search** pill on the Search page, or Settings → Sources & Channels → **Sources for** (name), turns it on or off for a profile.

**Tabs & Pages** (Settings → Profiles & Home) hides tabs for a profile, and adds pages of its own to the top bar, such as Colombia. A page opens on a hero and What's hot. Under those are Colombia's rows picked by name out of everything the source has, then the live folders, and the movie and show categories with any of the page's words in their name. `PageLibrary` loads them side by side and keeps them, so the next visit, and Back from a title, start with the whole page. The rows picked by name take the source's whole library, so on the first visit they come last, and they wait while the remote is on a row under them. `NameWords` in the core does the searching, with tests: it makes a page's words ready once and goes through 47,000 titles once for all the rows.

## Backup and restore

Settings → App & Backup → Backup & Restore shows an address and a code. Open the address on a phone or computer on the same network, type the code and a password (8 or more characters), then download a backup or restore one. The file holds the sources with their logins, channel edits and favorites, recent channels, settings, the watchlist and watch progress, locked with the password. The bridge pairing isn't in it, so pair again after a restore. The page is plain HTTP, served only while the screen is open.

## Logins stay private

- Sources, logins included, are saved in one file in the app's no-backup folder, encrypted with AES-GCM under a key that lives in the Android Keystore and never leaves the Shield. Android backup is off. The only copy that leaves is in a backup you save yourself, locked with your password ([above](#backup-and-restore)).
- The fantasy bridge's device token is saved the same way, in its own file under its own key. It never shows on screen or goes into logs. Pair again replaces it, and Forget this TV's sign-in drops it.
- No login shows on screen. A pasted link shows only its server, and the password shows as dots.
- `XtreamCredentials` leaves the login out of `toString()`. Stream and API addresses carry it, so they never go into logs or error messages.
- The [lists kept on the Shield](#lists-kept-on-the-shield) aren't encrypted either. They name channels and titles by number, with no server address or login, and leave out a picture's address when the password is in it.
- Channel edits and Recent aren't encrypted, because they hold no login: they name channels by their Xtream stream id or a hash of their stream address's path (`ChannelKey`), never by the address.
- Plain `http://` is allowed, because most IPTV servers and Channels DVR use it.

## Android TV playback and catalog changes in Couchside 2.0

On the 2.0 branch, the Android player remembers a successful live format after the first rendered video frame or advancing audio on an audio-only selection. Its opaque item ID and source follow the selection across format retries. READY remains a separate recovery signal. The recorder is optional.

The Android core also has a short hold on background refreshes during preparation, trim hooks for replaceable catalog lists and a strict XMLTV import path. The network reader checks space, download size, decompressed size and complete input. The local recovery parser still allows partial data. The app keeps the last valid program-search file during a failed refresh. The [Phase 1C notes](../../docs/couchside-2.0/phase-1c.md) describe current limits and remaining hardware checks.

These changes are Android-specific. The playlist identity rehearsal runs in JVM tests only. Saved channel IDs and edit formats remain compatible with the earlier Android and Apple clients.
