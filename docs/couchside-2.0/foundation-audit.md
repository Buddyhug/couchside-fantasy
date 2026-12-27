# Couchside vs SundayRoom | IPTV foundation audit

**Keep Couchside’s Android TV code, extract its playback and catalog components, and adapt SundayRoom’s playback measurements and testing tools. Build the new TV interface on top in stages.** A third app would duplicate tested provider, guide and remote behavior. The biggest remaining uncertainty is how well each player delivers real streams on the Shield. A controlled device comparison can answer that with the existing apps.

This revises my earlier preference for SundayRoom. Its persistent player and diagnostics are genuine strengths. Following the calls from channel selection through first frame, guide loading and recovery reveals considerably more working IPTV infrastructure in Couchside. Both use Media3 1.11.1. Replacing that engine or merging the two application shells has little technical justification.

## Scope and confidence

I treated everyday, non-fantasy IPTV on NVIDIA Shield as the decision criterion. I reviewed the Android paths for startup, source import, guide, selection, playback, recovery, profiles, storage, security, packaging and tests. I sampled the companion, bridge and Apple boundaries for dependencies and reuse. I did not review every line of the secondary apps, conduct penetration testing or test a live provider. No real account data was used. All work ran against isolated copies of the two main branches.

| Project | Audited commit | Android layout |
|---|---|---|
| [Couchside](https://github.com/Buddyhug/couchside-fantasy/tree/70868cbf7d28f5ad701f580c87c0282ba5e27415) | `70868cb` | Android app, reusable Kotlin/JVM core, shared Compose UI |
| [SundayRoom](https://github.com/Buddyhug/SundayRoom/tree/498898eeb1ce218a46b4c3c6dbbaef7354b99553) | `498898e` | One Android app module with separate build types and reusable data classes |

The HTML concepts were excluded. They demonstrate interaction design. No current Shield, HDMI receiver, emulator or live account was connected. Confidence is high on the channel retention limits and control flow, moderate on the engineering choice, and open on actual frame delivery, time to first picture and reliability. Historical device observations are identified separately.

## What decides the choice

| Area | Couchside | SundayRoom | Decision |
|---|---|---|---|
| Single-channel viewing | Shared preview, picture-in-picture and full-screen live player. Explicit stop and resume. | One persistent player and host moved between screens. Tracks surface changes. | Keep Couchside, measure session continuity the SundayRoom way. |
| Channel changes | Coalesces rapid hops. Same-source changes normally skip account preflight. | With active credentials, an ordinary switch to a different Xtream URL queues a status check alongside other network tasks. | Couchside has less work on the critical path. |
| Recovery | Alternate HLS/TS formats, format memory per source, separate load and reconnect budgets, capacity backup. | Watchdog, account policy and a candidate planner. Automatic fallback is restricted to RedZone names in the activity. | Couchside, after protecting regional identity and VOD position. |
| Player features | Custom load control, optional software decoders, track selection, frame-rate matching, multiview, seekable live controls. | Default load control with profiles, explicit DASH dependency, subtitle workflows. | Keep Couchside. Test DASH separately if the actual sources require it. |
| Scale | Channel-indexed XMLTV, windowed SAX parser, lazy guide rows, category fetches and file-backed Xtream parsing. | Whole-document XML parsing, repeated guide scans, fixed channel caps and eager UI construction. | Strong advantage for Couchside on large lineups. |
| Local state | Encrypted source storage, per-profile files and bounded Xtream file cache. M3U lacks equivalent durable caching. | SQLite state, household and sync contracts. Guide and playlist stored as single text values. | Keep Couchside’s source store. Add a focused index for high-volume data. |
| Diagnostics | Drops, audio underruns, bandwidth, signal checks and crash notes. | Attempt history, first frame, surface moves, recovery and comparison tooling. | SundayRoom has the stronger measurement model. |
| Change risk | Better module boundaries, but a very large player screen and cross-feature dependencies. | Strong individual domain types concentrated into one large activity at runtime. | Extract narrowly from Couchside. |
| Non-TV clients | Mature bridge interfaces, iOS companion and separate paused tvOS work. | Explicit TV/mobile variants, Apple players, companion and metadata sync. | Reassess independently for each client. No wholesale port. |

## Reproducible findings

@@RESULTS@@

### Why the guide differs

The benchmark asks for the current program, the next program and the full program list for the first 100 channels. It does not time the guide UI. Both implementations returned the expected 100 current/next pairs and 1,200 program rows. The difference is where work happens.

* **Couchside** groups entries by channel at import. A lookup resolves the channel, reads its list, and sorts that small list for now/next. Normal M3U loading downloads XMLTV to a temporary file, recognizes gzip, and retains a 12-hour window refreshed after two hours. Guide rows load as they come into view. See @P:xmltv/XMLTVGuide.kt:39-150@, @P:guide/GuideProgram.kt:39-47@, @K:model/AppModel.kt:1570-1579@ and @K:ui/GuideScreen.kt:609-620@.
* **SundayRoom** builds a DOM, keeps one flat list and scans it separately for current, next and the row. Sorting repeatedly parses timestamps. With 100 rows and 12,000 programs, those three calls can visit **3.6 million list entries** before sorting or drawing. The activity calls them synchronously, including when building the guide during startup. See @J:data/XmlTv.kt:19-76@ and @J:MainActivity.kt:4780-4814@.

**Interpretation.** Couchside’s index is a better starting point. The fixture fits both parsers and their respective input types. Faster lookup here does not establish a specific on-TV frame rate or channel switch time. SundayRoom could eliminate much of this difference with one precomputed index and parsed timestamps.

### Four correctness probes

1. **Couchside accepted a cross-region candidate.** A US Discovery channel with guide ID `discovery.us` matched a Canadian Discovery channel with ID `discovery.ca` when it was the only candidate. @P:channels/ProviderCapacity.kt:29-68@ removes country and quality tags and still accepts a name fallback when nonempty IDs disagree. @K:model/AppModel.kt:1408-1428@ and @K:ui/PlayerScreen.kt:286-319@ make this relevant to automatic backup selection. A matching label cannot establish identical content. Require a verified mapping or explicit confirmation when identifiers conflict. Include region, language and timeshift in the decision.
2. **SundayRoom’s manual mapping can merge listings.** An explicit change from channel A to B returned entries for both A and B. @J:data/XmlTv.kt:23-29@ uses an inclusive match. Make a user override authoritative, then fall back to ID or name only if no override is present. Add a fixture with overlapping shows.
3. **SundayRoom’s M3U cache preserved a dummy authorization parameter.** The encoder kept a fictional value from a synthetic URL. This is a storage-format test. I did not read a real playlist or demonstrate that a device backup left the device. See S2 below.
4. **Couchside can detach favorites from a renewed channel.** With two distinct stream paths, rotating a dummy authorization value changed zero of two channel keys. With one shared path and distinct channel IDs in the query, rotating only the same dummy value changed both keys. @P:channels/ChannelKey.kt:17-37@ includes the entire query to distinguish shared paths. @P:channels/ChannelList.kt:90-98@ and @P:channels/ChannelEdits.kt:37-38@ show why the change matters. Use a durable provider ID scoped to the source when available. Keep stable channel selectors when removing volatile credentials, migrate prior aliases and flag ambiguous matches. The test demonstrated key changes. It did not delete any saved viewer data.

## Fix before making Couchside the long-term base

### C1 · High · The player can lose a movie’s position during automatic recovery

The shared error listener dispatches recoverable failures after readiness to `reconnect()`. That method calls `seekToDefaultPosition()` for both live and on-demand playback. The manual VOD retry path separately attempts to preserve position. A transient failure can therefore send a film back to its default start. The forced-HLS branch also rebuilds through the live loader. This is a code-path finding. The exact jump depends on the timeline.

**Change.** Keep live-edge recovery specific to live streams. For VOD, retain the last valid position, subtitle/audio selections, speed and pause state. Test a mid-film network loss, failed initial HLS detection and a reconnect while paused. See @K:playback/LivePlayback.kt:373-406@, @K:playback/LivePlayback.kt:608-615@ and @K:playback/LivePlayback.kt:759-770@.

### C2 · High · Live retry can lose its target when the provider is full

When the provider is full and no backup is available, the screen calls `playback.fail()`. This calls `clear()`, which nulls the requested URL. The OK handler routes failed playback to `retry()`, which exits if the request is absent. The failure message can remain even after a slot is freed. Ordinary errors that retain their URL take a different path.

**Change.** Preserve the logical channel request independently from the currently open media item. Retry should re-resolve the source and recheck capacity. Test a one-slot account, a refusal, then a free slot and one press of OK. See @K:ui/PlayerScreen.kt:335-346@, @K:ui/PlayerScreen.kt:1307-1314@ and @K:playback/LivePlayback.kt:608-639@.

### C3 · High · Three backup mechanisms need one channel identity policy

Format fallback, provider capacity and the sports-specific Stream Guardian solve different problems. The latter needs a game ID and fantasy match list. Regular channels do not get the same automatic health-based switching. The regional mismatch above makes expanding that behavior risky. A capacity switch also replaces the active channel list with a single item, so the original surfing context can be lost.

**Change.** Separate the logical channel from its playable feeds. Keep the original list and remote focus. Allow automatic switches only inside a verified group. Track attempted feeds, cooldown and current connection ownership per tune. Never silently switch region or time offset. Keep profile and parental rules enforced on the destination. See @K:ui/PlayerScreen.kt:286-294@, @K:ui/PlayerScreen.kt:1063-1102@ and @P:FormatMemory.kt:1-32@.

### C4 · High · Catalog memory and cold-start behavior need a budget

Whole Xtream lists go to disk before row parsing. This is useful, but the resulting Kotlin lists still occupy memory. The Xtream cache has a 48 MiB and 500-file target, while M3U fetching uses the ordinary 16 MiB response cap and whole-body parsing. The M3U timed cache has no durable shelf equivalent. A source can have fewer than 100,000 channels and still exceed that byte limit. Large temporary guide downloads have no equivalent byte limit in the copy loop.

**Change.** Introduce a bounded streaming M3U import, atomically swap validated snapshots, persist an indexed per-source guide and search catalog, and keep the prior successful snapshot on failed refresh. Enforce disk and expanded-guide limits. Keep only visible pages and a measured cache resident. Do not migrate small working preference stores simply to standardize on a database.

Sources include @P:xtream/XtreamClient.kt:121-146@, @P:xtream/XtreamFiles.kt:237-255@, @P:xtream/XtreamFiles.kt:302-310@, @P:Http.kt:51-75@, @P:m3u/M3UClient.kt:23-51@, @K:model/AppModel.kt:914-924@, @K:model/VodLibrary.kt:86-107@ and @K:data/OkHttpGetting.kt:41-70@.

**Historical evidence.** The [Couchside handoff](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/docs/NEXT-AGENT.md#L50-L52) describes six out-of-memory exits on an earlier build, subsequent mitigations and a 192 MB app heap on the owner’s Shield. It reports an improvement in late UI frames on an older revision. The historical incidents do not establish a crash rate for the current revision.

### C5 · Medium · Decouple the TV from companion features

The live engine has its own class and the JVM core is independently testable. However, the 2,534-line player screen consumes fantasy state, sports, chat, remote commands and playback routing. Navigation injects movie collections, discovery and team feeds through `FantasyModel`. The activity starts and stops that model with the UI. A bridge outage should only remove optional enhancements.

**Change.** Put tune, retry, source selection, lifecycle and playback events behind one session interface. Give catalog enrichment and optional overlays their own interfaces with offline defaults. Prove launch, playback, guide and VOD with no pairing and an unreachable bridge. Keep unrelated permissions and karaoke wiring out of a pure IPTV variant. See @K:MainActivity.kt:73-88@, @K:ui/Navigation.kt:328-339@, @K:ui/PlayerScreen.kt:347-357@ and @K:ui/NowPlaying.kt:157-232@.

### C6 · Medium · Measure the first visible frame and release properly

The live player records readiness, rebuffering, dropped frames, bandwidth and audio underruns. Its format-success callback fires at Media3 READY, which may precede visible video. The live stream client has its own pool and dispatcher and forces HTTP/1.1. These are useful engineering choices to measure on the actual provider. The release configuration uses R8 and a baseline profile but signs with a debug key. Establish a protected, stable signing identity and an upgrade plan before distributing builds.

Sources include @K:CouchsideApplication.kt:101-122@, @K:playback/LivePlayback.kt:330-350@, @K:playback/LivePlayback.kt:457-483@ and @A:app/build.gradle.kts:38-59@.

## SundayRoom findings

### S1 · High · Retrying an ordinary failed channel can be a no-op

The player error callback exposes Retry but does not clear the current playback channel. The button calls `retryCurrentOrNextFeed()`. When there is no eligible alternative, that method calls `playChannel(current)`. A same-URL guard returns before `setMediaItem` or `prepare`. This guard protects healthy streams during ordinary navigation, but the explicit retry needs to bypass it. A separate VOD retry button calls prepare directly.

**Fix if retained.** Distinguish a user retry from selection, allow it in failed or idle states, and count one additional prepare per deliberate retry. Keep a healthy reselect at zero additional prepares. The automatic failover path currently rejects any channel without “RedZone” in its name. See @J:MainActivity.kt:589-605@, @J:MainActivity.kt:1388@, @J:MainActivity.kt:3632-3648@ and @J:MainActivity.kt:3795-3833@.

### S2 · High · Playlist persistence conflicts with the repository’s own credential rules

The Xtream credential store uses the Android Keystore. The separate M3U flow encodes the full playback URL, writes a plaintext SQLite payload, and has file and preference fallbacks. Selection also writes the last non-Xtream URL. The main manifest enables backup. A signed provider URL may function as a credential. Actual backup eligibility depends on the OS, storage location and any exclusions. This review found no evidence of an actual leak.

**Fix.** Store stable IDs in history and preferences. Encrypt unavoidable URL material, prevent backup of secrets, replace plaintext fallbacks and migrate existing records safely. Exercise restore, source replacement and expired links with synthetic markers. Both apps permit cleartext traffic globally for provider compatibility. Restrict sensitive services to HTTPS and make any insecure local-source exception explicit.

See @J:data/Playlist.kt:155-173@, @J:MainActivity.kt:738-756@, @J:MainActivity.kt:3678-3689@, @J:data/LocalStateDatabase.kt:128-160@, @J:data/XtreamCredentialStore.kt:28-49@ and @S:app/src/main/AndroidManifest.xml:6-14@. Compare @K:data/SealedFile.kt:19-72@, @K:data/SourceStore.kt:14-27@ and @A:app/src/main/AndroidManifest.xml:40-48@. Couchside’s encrypted source file does not by itself certify every artwork cache, backup or log.

### S3 · High · Import, storage and guide rendering have separate limits

* M3U parsing and decoding default to 5,000 entries and can replace earlier entries with RedZone matches. The Xtream live parser also truncates after sorting. The guide then prioritizes favorites and RedZone and takes 100 channels. Filtering in the channel list can reach other retained entries. The guide’s normal view is still limited.
* On launch, `onCreate` reads preferences and restores playlists and guide data synchronously, then constructs the screens. The fallback list eagerly evaluates multiple inputs. A single guide can be read from SQLite as one text field and parsed into a DOM. SQLite is useful here for state, but there is no indexed query per channel and time window on this path. Large single rows also warrant Android cursor-window tests.
* Xtream reads a complete response as text and builds a JSON array before taking its limit. Increasing the caps alone could make memory pressure worse.

**Fix.** Split durable storage by source and entity. Parse off the main thread into a staging index, switch snapshots atomically, use indexed time ranges and render visible rows only. Expose total, retained and rejected counts. See @J:data/Playlist.kt:43-53@, @J:data/Playlist.kt:108-127@, @J:data/Xtream.kt:65-104@, @J:data/Xtream.kt:314-329@, @J:MainActivity.kt:471-519@, @J:MainActivity.kt:647-704@, @J:MainActivity.kt:1237-1256@ and @J:MainActivity.kt:4913-4921@.

### S4 · High · Channel changes depend on unrelated work

A new Xtream tune requests connection status before playback. The check runs on the activity’s single-thread network executor used for other work, including library loads. Timeouts on the Xtream HTTP path are 15 seconds for connect and 20 for read. The visible delay depends on provider latency and queue length. A request gate can discard a stale result but cannot remove the cost of work already running. Television playback itself is on Media3’s separate path.

**Fix.** Separate tune-critical work from imports and enrichments. Keep the current feed until policy approves a change. Reuse recent account information where permitted, with a strict time budget. Invalidate stale checks on every newer live or VOD intent. Include the time before `playbackTimeline.startAttempt()` in latency reporting. See @J:MainActivity.kt:403@, @J:MainActivity.kt:933-943@, @J:MainActivity.kt:2860-2878@ and @J:MainActivity.kt:3687-3739@.

### S5 · High · Lifecycle and source identity need explicit ownership

* The persistent host is a useful design. However, hiding it only changes target and visibility. Activity teardown releases the player, and I found no corresponding live-session stop policy in `onStop` or `onPause` in this activity. Leaving the app may retain audio, network or decoder resources. Validate on-device with Home, sleep, picture-in-picture and switching apps. See @J:MainActivity.kt:3340-3357@, @J:MainActivity.kt:3598-3618@ and @J:MainActivity.kt:6290-6317@.
* The activity builds a channel key with the provider **kind** and stream ID or guide ID. Two Xtream accounts can both have stream 42. A new login replaces the active list. The current key can associate edits or favorites with the wrong account. Include a stable source instance ID in identity and migrate unambiguous entries only. See @J:MainActivity.kt:2086-2092@, @J:MainActivity.kt:5172-5185@, @J:data/ContentIdentity.kt:5-26@ and @J:data/ChannelCustomizationCodec.kt:61-72@.
* The manual guide override probe returned both original and replacement entries. Correct that before importing its guide editor logic.

### S6 · Medium · Modular data classes do not guarantee a modular application

SundayRoom has useful provider, subtitle, sync, playback and household types. Its 6,426-line activity still coordinates playback, lifecycle, imports, storage, screen construction, metadata and remote actions. It accounts for about 36% of the 17,670 Kotlin lines under app/src/main in this snapshot. The operational seams matter more than the line count. Moving the player to a new UI would first require disentangling these responsibilities. Couchside’s large UI files create a similar risk at a smaller scope.

The Android TV build type inherits debug settings. The release configuration disables shrinking. Local D8 output also warned about Kotlin metadata rewriting. Align Android Gradle Plugin, Kotlin and D8 versions and establish a release-like benchmark variant. See @S:app/build.gradle.kts:18-65@ and @S:build.gradle.kts:1-4@.

## What to preserve and what to replace

**Preserve from Couchside**

* Media3 source factories, decoder options, per-source format preference, short-circuiting of failed formats, rapid-hop logic, connection ownership and lifecycle handling. @K:playback/LivePlayback.kt:180-210@, @K:playback/LivePlayback.kt:640-678@ and @P:RemoteGestures.kt:53-69@.
* Guide parser and index, cached provider loads, source editor, profile scoping, channel keys, remote focus behavior and the working live/VOD distinction. Address the shared-path key instability demonstrated above. @P:channels/ChannelKey.kt:14-38@.
* Separate stream networking and custom loading policy, with measured limits. Balanced targets up to 32 MiB of buffered media. Quick start depends on arrival rate and source behavior. Measure the effect on startup time. @P:BufferProfile.kt:19-26@ and @P:LoadRules.kt:77-116@.
* Existing multiview support behind an opt-in resource policy. Normal playback pauses while tiles create their own players. Count memory and actual active connections per source and decoder, including during transitions. @K:ui/PlayerScreen.kt:251-260@ and @K:ui/MultiviewView.kt:281-316@.

**Adapt from SundayRoom**

* Its bounded timeline, monotonic clock, real first-frame callback, attempt IDs, prepare and surface counts, health summaries and offline comparison tools. Add a timestamp at remote selection before any waiting. See @J:data/PlaybackTimeline.kt:37-100@, @J:MainActivity.kt:607-612@ and @S:prototype/PlaybackQualityComparator.py:1-28@.
* Its data contracts for provider identity, user-owned channel edits, sync conflicts and subtitles. Preserve the split between provider snapshots and household preferences. Correct identity scoping and storage before reuse.
* Playlist Studio and companion tools as independent utilities. Use the network simulator and remote scripts as test inputs. Do not import the activity or adopt the existing whole-payload storage scheme.

**Keep optional**

Couchside’s TypeScript bridge already separates provider data from video delivery. Keep it behind event and enrichment interfaces. SundayRoom’s LAN companion and sync tooling offer useful ideas for optional metadata portability. Neither server should participate in ordinary tuning. Apple clients should share domain contracts, fixture data and timing definitions. Android UI and playback implementations should stay native. No Apple device results are implied. See @B:bridge/src/app.ts:465-514@, @S:docs/Architecture.md:21-32@ and @S:docs/Fantasy-Provider-Gates.md:1-15@.

Some SundayRoom work is already represented in Couchside. The source explicitly credits SundayRoom in @P:BufferProfile.kt:1-9@, @P:channels/ProviderCapacity.kt:5-10@ and @P:channels/ChannelFilter.kt:4-12@. Avoid porting the same logic twice.

## How to build the next version

Use one product and one owner for ordinary playback. Start with the smallest complete viewing journey. A viewer opens the last channel, browses the guide while it plays, tunes another channel, returns from full screen with focus intact and can recover from a network interruption. All of this must work with no companion, fantasy login or metadata server.

| Order | Work | Condition for moving on |
|---|---|---|
| 1. Establish a baseline | Preserve both audited revisions. Instrument selection, prepare, first rendered frame, stalls, audio, surface, decoder, reconnect, release and memory. Add only opaque session and attempt IDs. | Can compare a successful tune, a failed tune and a cancelled tune on both builds from redacted traces. |
| 2. Repair the player | Add failing tests for C1–C3 and the playlist key probe. Centralize the current request, active feed and connection count in a session owner. Keep one regular live player. | Every deliberate retry has a target. No cross-region substitutions. Paused movies stay paused at their previous position. Stale callbacks never replace the latest choice. |
| 3. Protect catalog and user data | Introduce indexed snapshots by source, channel and time. Keep profile edits, parental rules, favorites and progress separate. Stream imports in the background. Bound images, disk, memory and guide expansion. | A failed, interrupted or empty refresh leaves the old guide usable. Reordering and renewing links preserve edits. An ambiguous match prompts the user. No signed URLs appear in plaintext exports or logs. |
| 4. Deliver an IPTV-only TV interface | Start with Live, Guide, Search, Favorites, Movies, Series and Settings. Move one screen at a time behind a switch. Preserve the player and focus across preview, guide and full screen. | The new interface passes the same playback and remote checks as the old one. No pairing, server or sports account required. |
| 5. Add optional services | Enable second players only on tested devices with spare provider capacity. Attach personalization, sports and fantasy through read-only events and optional overlays. | A disconnected service, slow score update or overlay crash cannot interrupt the active session. Repeat the device tests with features on and off. |

**Migration and rollback.** Keep existing installs usable. Version the catalog schema, make the import idempotent, compare source and favorite counts, then atomically switch the active snapshot. Leave the previous snapshot readable until the upgrade is verified. Test interrupted upgrades and rollback before retiring old IDs. Plan an explicit transfer or re-enrollment if Android signing changes prevent an in-place update. Keep secrets out of the migration report.

## What would prove the decision on a Shield?

SundayRoom reports 31 of 31 checks over five physical Shield cycles in @S:docs/Shield-Milestone.md:99-101@. That is valuable evidence for the remote journey and persistent surface. The project also identifies remaining playback experiments in @S:docs/Playback-Quality-Review.md:5-20@. Couchside reports UI frame timings and earlier memory problems. Those exercises used different builds and workloads. No defensible on-device ranking follows from them.

Run the following on the same Shield, firmware, display, receiver, network and provider plan. First use a controlled local stream server, then repeat with an authorized provider. Alternate build order. Use optimized builds with comparable compiler settings, and verify Couchside’s [installation baseline profile](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/docs/NEXT-AGENT.md#L49) was applied. Separate cold launches, warm resumes, format changes and same-format hops. Keep the original defaults as one baseline.

| Experiment | Measurements and proposed acceptance criteria |
|---|---|
| Start and tune | At least 30 cold starts per build and 500 switches, including rapid bursts. Measure remote press through first rendered frame, first audio, READY and live delay separately. Publish median, p95, failure rate and cancelled attempts by source and format. Use a provisional p95 goal of 2 seconds for warm same-format switches on a controlled short-keyframe feed. Show failed tunes separately so slow failures cannot improve the percentile. |
| Buffering and quality | HLS and continuous MPEG-TS, H.264 and HEVC, 1080p and supported 4K, AAC and Dolby audio, captions, stereo and receiver passthrough. Add DASH if needed. Count stalls and stalled seconds per hour after startup, video drops, audio underruns, sync drift and decoder changes. Target zero stalls on a known stable local feed. Compare provider runs separately. |
| Failure and recovery | Simulate disconnections, stale responses, a 403, a full account, a slow guide refresh and a damaged playlist. Restore the network during VOD playback and while paused. Require bounded retries, clear errors, zero wrong-channel switches and resume within two seconds of the saved position on a seekable test title. |
| Remote and lifecycle | Browse 100 times between preview, guide and full screen. Exercise Back, Home, sleep, wake, app switching and picture-in-picture. Require zero extra prepares on layout-only navigation, no unexpected audio, no leaked subscription slots and consistent focus. Verify provider connections at the server as well as in the player. |
| Memory and responsiveness | Load a representative full catalog with artwork and guide, then stress larger fixtures. Run a 24-hour soak with refreshes, zapping and VOD. Track heap, process memory, native allocations, decoder count, garbage collection, storage, late UI frames and input delay. Require zero crashes, hangs, out-of-memory exits and sustained growth across equivalent cycles. |

These are proposed product targets. Current results do not establish that either app meets them. Keep the first-frame metric separate from Media3 readiness. Confirm with visual observation when HDMI mode changes or buffering may still hide the picture.

## When to reconsider

* **Choose SundayRoom** if the scope becomes a small curated lineup focused on its single-player Game Day workflow and companion tools, and it wins the controlled tests after the retry, credentials and identity issues are addressed. That scope reduces the impact of its guide limits.
* **Consider a fresh playback module** if isolated Couchside still misses agreed targets after focused fixes. Compare it with a minimal Media3 screen using identical feeds, codecs, buffering and device settings. If both struggle, investigate source quality, network and decoder limits first. If only the reference succeeds, replace the component that measurements implicate.
* **Start an entirely new app** only if those experiments also show that the working catalog, provider and playback code cannot be separated or maintained economically. Current evidence supports retaining those parts.

**First change I would approve** — add a redacted, monotonic remote-to-first-frame trace to Couchside and regression cases for retry, VOD recovery and channel identity. Keep the existing UI as the comparison build. This gives the redesign a measurable definition of success.
