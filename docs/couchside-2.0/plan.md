# Couchside 2.0 · Phase 1 implementation plan

**Build a dependable IPTV player on the existing Couchside Android TV app.** A viewer should be able to start a stream, browse the guide, switch channels, recover from a network interruption and resume a movie without losing their place. That entire journey must work on the NVIDIA Shield with the companion bridge offline.

**First engineering change** — measure remote selection through the first rendered frame on the existing player. **First behavior fix** — prevent a full account from quietly sending someone to the wrong broadcast. Fix the Retry button and movie recovery next. Keep Balanced buffering unchanged until these fixes are measured.

Starting points verified on GitHub are [Couchside `70868cb`](https://github.com/Buddyhug/couchside-fantasy/tree/70868cbf7d28f5ad701f580c87c0282ba5e27415) and [SundayRoom `498898e`](https://github.com/Buddyhug/SundayRoom/tree/498898eeb1ce218a46b4c3c6dbbaef7354b99553). This is the original planning snapshot. See the [current status](README.md) for implementation and verification.

## 1. Sequence and scope

| Order | Deliverable | Work items | Estimated hands-on effort |
|---|---|---|---|
| 1 | A repeatable starting measurement | P01–P03 | 3–5 days |
| 2 | Safe fallback, working Retry, preserved movie progress and bounded retries | P04–P07 | 7–11 days |
| 3 | Reliable channel switching, stable favorites and bounded memory | P08–P10 | 6–10 days |
| 4 | Reusable test tools, isolation checks and Shield sign-off | P11–P13 | 4–7 days |

**Planning range** — 20–33 engineering days for one experienced Android engineer with a Shield and controlled feeds. Allow a further 24 hours of unattended playback for the final soak and time for any repairs. Re-estimate after P03 and P07. These are rough estimates for prioritization. The item numbers identify work units, each of which can require several focused pull requests.

**Priorities.** P0 work fixes correctness and gives us a reliable baseline. P1 work is also required for the Phase 1 release. The numbering shows the default sequence, with prerequisites listed on each item. For an internal build after P06, limit testing to controlled fixtures until retry limits are verified.

**What ships first.** After P03, keep a comparison APK with diagnostics enabled. P04–P06 make the first useful repair build for internal use. If a wrong-feed incident is active, ship the conservative P04 guard independently from P01 while the measurement work continues. P11 can start as soon as P03 exports a stable trace. Run the short device checks after each behavioral change.

**Keep** Media3 1.11.1, the existing Compose screens, per-source format memory, the shared live player, existing VOD and multiview paths, encrypted source storage and the current guide parser. Protect existing features with smoke tests. Phase 1 does not add multiview modes, new decoders, a new UI, a full catalog database, new sports features or cloud dependencies. Preserve the existing fantasy integration while taking it out of ordinary playback decisions.

## 2. What to take from SundayRoom

| Source | Bring into Couchside | Integration decision |
|---|---|---|
| [PlaybackTimeline.kt L37–100](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/main/java/com/sundayroom/app/data/PlaybackTimeline.kt#L37-L100) and [PlaybackTimelineTest.kt L17–77](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/test/java/com/sundayroom/app/data/PlaybackTimelineTest.kt#L17-L77) | Bounded event history, injectable monotonic time, attempt IDs, lifecycle counters and repeatable tests | **P02.** Adapt into pure Kotlin in `:core`. Keep 120 recent events initially. Count all attempts separately so older evictions never distort a long run. |
| [MainActivity.kt L607–613](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/main/java/com/sundayroom/app/MainActivity.kt#L607-L613) and [MainActivity.kt L3339–3353](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/main/java/com/sundayroom/app/MainActivity.kt#L3339-L3353) | First-frame callback and surface-move counting | **P03.** Instrument Couchside’s existing player and actual video attachment points. Track player instances independently of screens. |
| [PlaybackHealth.kt L31–80](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/main/java/com/sundayroom/app/data/PlaybackHealth.kt#L31-L80) and [PlaybackHealthTest.kt L1–24](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/test/java/com/sundayroom/app/data/PlaybackHealthTest.kt#L1-L24) | Attempts, stalls, errors, recoveries and useful status summaries | **P02 and P11.** Retain Couchside’s [SignalCheck.kt L9–48](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/SignalCheck.kt#L9-L48) for current conditions. Add session metrics without a competing health badge. Replace SundayRoom’s average-only startup rule with distributions by feed and action. |
| [SourceFailover.kt L3–66](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/app/src/main/java/com/sundayroom/app/data/SourceFailover.kt#L3-L66) | Explicit reasons for staying, switching, asking or refusing | **P04 and P05.** Borrow the decision vocabulary and test cases. Couchside owns identity, parental rules, capacity and retry budgets. |
| [PlaybackTimelineInspector.py L58–81](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/prototype/PlaybackTimelineInspector.py#L58-L81) and [PlaybackQualityComparator.py L24–79](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/prototype/PlaybackQualityComparator.py#L24-L79) | Trace validation, comparison reports, performance regression checks | **P11.** Adapt the Python utilities and tests into development tools outside the APK. Support same-profile build comparisons and multiple attempts. |
| [NetworkSimulator.py L1–37](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/prototype/NetworkSimulator.py#L1-L37) and [RemoteControlSimulator.py L1–37](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/prototype/RemoteControlSimulator.py#L1-L37) | Deterministic scenarios for lost connections, obsolete responses, focus and player continuity | **P11.** Translate scenarios to Couchside inputs. Run them against production decision code. Use a real fixture server and Shield to check the player. |
| [Playback-Quality-Review.md L19–37](https://github.com/Buddyhug/SundayRoom/blob/498898eeb1ce218a46b4c3c6dbbaef7354b99553/docs/Playback-Quality-Review.md#L19-L37) | One-variable experiments, local redacted reports and explicit rollback | **P13.** Use Balanced as the reference. Compare another profile only after the same-profile test passes. |

**Leave in SundayRoom.** Its large activity, RedZone-only recovery, provider check before ordinary Xtream switches, flat guide scans, 5,000-channel retention rule and raw playlist URL cache would bring back known limitations. Defer Playlist Studio, household sync and subtitle expansion. [BufferProfile.kt L1–23](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/BufferProfile.kt#L1-L23), [ProviderCapacity.kt L5–18](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/channels/ProviderCapacity.kt#L5-L18) and [ChannelFilter.kt L4–12](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/channels/ChannelFilter.kt#L4-L12) already incorporate SundayRoom ideas.

## 3. Baseline and diagnostics

### P01 · Freeze the reference and write failure cases

**Priority P0 · Android and QA · Start here.** Preserve the current commit, release APK, installation profile, selected decoder, buffer preset and a redacted device manifest. Use dummy M3U and Xtream accounts on a local server. Make a fixed 1080p feed available in HLS and MPEG-TS, a seekable movie with a visible timecode, a one-slot account and two same-name channels with different regions. Capture the visible behavior before touching the implementation.

- [ ] Keep reproduction steps for a full account with no backup, US and Canadian channels with conflicting IDs, a mid-film outage, and two shared-path playlist links with rotating tokens. Record expected versus observed outcomes. Mark any unobserved device behavior as pending.
- [ ] Run the existing core suite and build both APK variants. Record the current results rather than hard-coding the prior audit’s 829 passing core tests as a permanent target. Save the baseline privately.
- [ ] Establish an offline viewing path using the local test server with no paired bridge. Verify the sample content gives a distinguishable picture and an independent count of active streams.

### P02 · Adapt the recorder and test it without Android

**Priority P0 · Kotlin core · After P01.** Add proposed `core/playback/PlaybackTrace.kt` and `PlaybackMetrics.kt` under the existing package. Inject a monotonic clock. Allocate a new player instance ID on creation, a selection ID per accepted user action and an attempt ID per actual media open. Automatic fallback keeps the selection ID. A deliberate retry gets a new selection ID linked to its predecessor.

- [ ] Prove with fake time that duplicate frame callbacks count once, READY alone produces no frame, and a cancelled selection or late frame from a previous item cannot complete a new one.
- [ ] Test 121 events in the 120-event ring, 500 selections, skipped attempts, buffer duration and a session boundary. Retain bounded counters and latency histograms outside the ring. Report incomplete or truncated data explicitly.
- [ ] Allow only numeric fields and enumerated labels. Reject raw error text, track titles, URLs, source and account names, tokens and headers before recording. Seed synthetic secret markers and verify absence in logs and exports.

### P03 · Measure selection through first picture

**Priority P0 · Android player · After P02.** Start at the accepted command in [GuideScreen.kt L533–548](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/GuideScreen.kt#L533-L548) and [PlayerScreen.kt L972–998](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/PlayerScreen.kt#L972-L998), before any delay or capacity lookup. Include live list, preview, full-screen, VOD and Retry entry points. Capture source selection, prepare, READY, rendered frame, playback interruption, reconnect, failure, cancellation and release. See [NowPlaying.kt L157–232](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/NowPlaying.kt#L157-L232) and [LivePlayback.kt L330–407](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/playback/LivePlayback.kt#L330-L407).

Start the VOD timer on selection, before URL resolution. Use a non-sensitive media item ID and correlate Media3 analytics events with the correct item and generation. Track output attachment changes separately. A new surface can cause a second first-frame callback for the same item. Keep the existing READY-driven behavior unchanged in the reference build.

- [ ] Distinguish the time spent waiting to open, preparing and waiting for a rendered frame. Classify audio-only channels separately. Confirm visually that a rendered callback tracks the Shield picture, especially during display-mode changes.
- [ ] Count actual prepares, media source replacements, player creation, output changes and releases. Expose an opt-in local diagnostic export with no automatic uploads. Provide an off switch and keep export work off the playback thread.
- [ ] Save a baseline from the instrumented build. Compare capture on and off using 20 identical switches before relying on the recorder. Investigate any reproducible overhead or extra prepares.

## 4. Fix the playback failures first

### P04 · Refuse an unverified automatic backup

**Priority P0 · Core policy then Android integration · First change to behavior.** The audit reproduced a US Discovery request matching a Canadian feed with a different guide ID. [ProviderCapacity.kt L29–68](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/channels/ProviderCapacity.kt#L29-L68) normalizes country and quality tags. The existing [ChannelFilterTests.kt L144–170](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/test/kotlin/com/buddyhug/couchside/core/ChannelFilterTests.kt#L144-L170) deliberately allows name fallback. Retain that behavior for suggestions. Add a stricter decision for unattended switches at [AppModel.kt L1408–1428](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/model/AppModel.kt#L1408-L1428).

Use the original channel as the viewer’s selection. A backup is only the feed playing it. Accept an automatic switch only for a unique, trusted cross-source match with compatible region, language and time offset and an eligible destination. Treat missing or conflicting evidence as unverified. A verified mapping may relate different provider IDs. If the source offers no trustworthy evidence, show the existing failure with Retry and allow manual selection. Defer a mapping editor.

- [ ] Test conflicting IDs, East versus West, delayed feeds, duplicate matches, missing IDs, a valid match, blocked profiles and full destinations. Reject a candidate already attempted for this selection.
- [ ] Preserve the original list, index, previous-channel behavior and return focus. Replace the single-item list substitution in [PlayerScreen.kt L286–319](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/PlayerScreen.kt#L286-L319). Verify the next channel still belongs to the original lineup.
- [ ] No wrong automatic selections in the fixture matrix. If uncertain, disable cross-provider automatic switching and preserve same-channel HLS/TS recovery.

### P05 · Make one press of Retry work

**Priority P0 · Android session owner · After P04.** In [PlayerScreen.kt L335–346](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/PlayerScreen.kt#L335-L346) a full account can call `fail()`, which clears the URL that [LivePlayback.kt L608–639](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/playback/LivePlayback.kt#L608-L639) expects on retry. [NowPlaying.kt L184–207](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/NowPlaying.kt#L184-L207) already retains a tuned target. Use that owner for a logical request containing source, channel and generation. Resolve the current address when needed. Keep capacity checks off the ordinary same-source path. For an explicit retry after refusal, cancel any stale capacity check and reuse the existing 2.5-second account-check timeout in [AppModel.kt L1388–1398](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/model/AppModel.kt#L1388-L1398). Treat unknown capacity as unknown, never as proof that a backup is required. Keep it out of persistent storage and diagnostics.

- [ ] Route the failed-state OK action at [PlayerScreen.kt L1307–1314](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/PlayerScreen.kt#L1307-L1314) through the same eligibility and capacity logic used for tuning. Keep a failed request retryable. Clear it on explicit stop, account removal or profile change.
- [ ] Simulate a full account, refusal, freed slot and one OK press. Expect one fresh open and one prepare on the healthy fixture. Repeated OK while pending must remain a single request. Reselecting a healthy channel must add zero prepares.
- [ ] While the capacity response is delayed, select B or leave the screen. The old answer must never reopen A. Repeatedly full accounts show a useful reason without an automatic loop.

### P06 · Recover a movie at the right position

**Priority P0 · Core recovery policy then Android player · After P03.** Separate live-edge behavior from seekable VOD in [LivePlayback.kt L373–406](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/playback/LivePlayback.kt#L373-L406) and [LivePlayback.kt L759–771](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/playback/LivePlayback.kt#L759-L771). Keep a last valid resume point for the current item. Preserve the user’s intended play or pause state, speed, audio language and captions. Avoid relying on `isPlaying` while buffering. Route forced HLS detection, manual retry, automatic reconnect and foreground return through the correct media path.

- [ ] Interrupt a timecoded film at 20 minutes during play and while paused. On a seekable fixture, resume within two seconds, keeping the exact selected episode and preferences. Check explicit seek-to-zero, first-open failure and an unknown duration.
- [ ] Exercise Home and return, a forced-HLS movie, end of episode, Back and a live catch-up clip. Check [VodPlayerScreen.kt L115–193](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/VodPlayerScreen.kt#L115-L193) never stores a transient zero over good progress or advances the queue twice.
- [ ] A non-seekable source must disclose that resume is unavailable. Live reconnect still returns to the correct live feed. Never apply a previous item’s position to the next movie.

### P07 · Give each recovery path a stopping condition

**Priority P0 · Core policy then Android adapter · After P05 and P06.** [LivePlayback.kt L759–815](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/playback/LivePlayback.kt#L759-L815) has a five-reconnect window of 120 seconds and six retry delays. The delay index currently clamps to the final delay. In [Media3’s load policy](https://developer.android.com/reference/androidx/media3/exoplayer/upstream/LoadErrorHandlingPolicy), a minimum retry count does not enforce a ceiling. Verify actual loader behavior. Keep the current nominal limits for the first experiment.

- [ ] Unit-test the first six permitted transient load retries and make a seventh failure return `C.TIME_UNSET`. Ensure a new segment cannot reset the selection’s overall no-progress deadline. Verify five reconnects in 120 seconds, refusal of a sixth and expiry of old entries.
- [ ] On a controlled 401/403, stop blind retries. Let a capacity diagnosis run once where relevant. For a format-specific 404, allow only a distinct eligible same-feed fallback. Cover 408, 429, 5xx, timeouts, invalid media and natural VOD completion separately.
- [ ] Test a 20-second continuous no-progress deadline as a starting value, aligned with the existing buffering timeout. It must survive format changes within one selection. Pause, cancellation and backgrounding must not trigger it. Coordinate with Media3 so only one recovery path acts.

## 5. Make everyday viewing dependable

### P08 · Preserve a single live session across the TV

**Priority P1 · Android player · After P05 and P07.** Consolidate selection, failure and recovery into a small session owner behind `BackgroundPlayer`. Screens send commands and render state. Keep one player for ordinary live viewing. Preserve separate VOD ownership and the explicit multiview handoff. Move one responsibility per change. No general rewrite of [PlayerScreen.kt L261–320](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/PlayerScreen.kt#L261-L320) is needed.

- [ ] Keep [RemoteGestures.kt L49–69](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/RemoteGestures.kt#L49-L69) behavior. A single step opens immediately. During a burst, superseded steps after the initial hop must never open later. Measure the current 450 ms settling delay separately. Keep same-source switching free of new account checks.
- [ ] At [NowPlaying.kt L157–202](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/NowPlaying.kt#L157-L202) distinguish READY from acknowledged video output. Record format success once per confirmed feed using its original source ID. Audio-only playback needs its own evidence of progress. Switching surfaces or receiving an old callback must never teach [FormatMemory.kt L10–31](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/FormatMemory.kt#L10-L31) the wrong preference.
- [ ] Verify preview, in-app picture-in-picture, guide and full screen share the same player. Count true surface reattachments separately from player creation. Verify no hidden stream survives Home, sleep, VOD entry or profile change. Recheck after the delayed release in [LivePlayback.kt L658–677](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/playback/LivePlayback.kt#L658-L677).

### P09 · Keep favorites and edits attached to the right channel

**Priority P1 · Core identity then Android storage · After P04.** [ChannelKey.kt L17–37](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/channels/ChannelKey.kt#L17-L37) includes the whole query when several channels share one path. Rotating only authorization changed both keys in the audit fixture. [ChannelListTests.kt L87–107](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/test/kotlin/com/buddyhug/couchside/core/ChannelListTests.kt#L87-L107) covers shared paths and rotating tokens separately. Add the combined case first.

Keep source instance, viewer profile and channel identity distinct. Prefer a unique, stable provider selector. Where a shared path needs a query selector, use known stable identity fields only. Never strip all query parameters or infer identity by removing arbitrary fields. Unknown or ambiguous cases must retain their old records for explicit resolution.

- [ ] Read both current and proposed keys against the same snapshot. Persist a source-scoped alias only for one-to-one matches. If older signed links have already expired and no trustworthy mapping remains, retain the orphaned edit. Do not claim automatic recovery of unknown old keys.
- [ ] Stage a versioned mapping with counts and an atomic activation marker. Cover [ChannelEditStore.kt L21–42](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/data/ChannelEditStore.kt#L21-L42), [RecentChannelStore.kt L19–48](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/data/RecentChannelStore.kt#L19-L48) and [ChannelEdits.kt L22–45](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/channels/ChannelEdits.kt#L22-L45). Test profile isolation, renamed channels, guide choices, hidden rules, favorites, reordering, duplicate IDs, refreshed links and two accounts with the same stream number.
- [ ] Rehearse interrupted upgrade, repeat migration and rollback on a disposable profile. Prove existing data and subsequent edits survive the supported rollback path. Keep legacy writes compatible or delay activation. Unresolved parental restrictions must never expose a blocked item.

### P10 · Protect playback during large catalog operations

**Priority P1 · Android data and Kotlin parsers · After P03.** Recreate live viewing while opening Movies, Shows, Search and the guide. Measure the retained lists behind [VodLibrary.kt L86–107](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/model/VodLibrary.kt#L86-L107) and [VodLibrary.kt L273–291](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/model/VodLibrary.kt#L273-L291). Forty cached lists can vary greatly in size. [AppModel.kt L1488–1498](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/model/AppModel.kt#L1488-L1498) already demonstrates how to release whole libraries and pause background reloads.

- [ ] Capture baseline and peak managed heap, process memory, native memory, decoder count and pause times by operation. On the actual device record the heap class. Use measured headroom to limit retained rows or bytes and concurrent work. Evict inactive whole lists first. Never evict the current playback request or delete the good disk cache under memory pressure.
- [ ] Use existing [TimedLoads.kt L40–61](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/TimedLoads.kt#L40-L61) controls to delay low-priority refreshes during a tune. Release holds on success, error, cancellation and screen exit. Verify manual refresh still completes and background loads cannot starve the next channel.
- [ ] Bound bytes written by [OkHttpGetting.kt L41–70](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/data/OkHttpGetting.kt#L41-L70) for guide imports and bytes consumed after decompression in [XMLTVGuide.kt L105–135](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/core/src/main/kotlin/com/buddyhug/couchside/core/xmltv/XMLTVGuide.kt#L105-L135). Select limits against real fixture sizes and free disk. Exercise cancellation, oversized plain and gzip guides, invalid XML and low disk. Delete partial files and keep the previous usable guide. Respect the existing 16 MiB M3U response limit until the Phase 2 streaming import.

## 6. Test tools and release work

### P11 · Turn the SundayRoom tools into regression tests

**Priority P1 · Developer tools and CI · Start after P03.** Proposed location is `apps/androidtv/tools/playback/`. Port just the inspector, comparator, relevant fixtures and their tests. Give Couchside’s trace a versioned schema. Use relative monotonic milliseconds, anonymous player, selection and attempt numbers, event type, media kind, container, buffer preset, buffered time, output state and a bounded reason code. Publish a versioned synthetic example alongside the parser. The SundayRoom inspector only recognizes its existing event types and row format. Add an explicit adapter if retaining old fixtures.

- [ ] Calculate latency from the selection timestamp for each attempt group. For example, a selection at 10,000 ms, prepare at 10,450, READY at 11,000 and first frame at 11,240 should report **1,240 ms** to picture and **450 ms** before preparation. A second frame after a layout move must leave that result unchanged.
- [ ] Support two comparison modes. For a code change, compare different build IDs using the same preset. For a buffer experiment, change one preset on the same build. Check player identity continuity within each run. Random IDs are expected to differ across processes. Compare equivalent sample groups and flag incomplete traces.
- [ ] Adapt SundayRoom’s loss, delayed reply, disconnect and remote-focus scenarios into test inputs. Run the decisions in Kotlin and compare the resulting event sequences to expected fixtures. A simulator validating itself cannot establish Android behavior.
- [ ] Add tooling tests to [androidtv.yml L32–52](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/.github/workflows/androidtv.yml#L32-L52) when the tools land. Keep Python out of the APK. Fail CI for unsafe fields, missing outcomes or invalid schemas. Store only synthetic fixtures in Git.

### P12 · Verify independence from the bridge and protect upgrades

**Priority P1 · App integration and release engineering · After P06, P08 and P09.** Exercise [MainActivity.kt L73–88](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/MainActivity.kt#L73-L88), [Navigation.kt L328–339](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/src/main/kotlin/com/buddyhug/couchside/ui/Navigation.kt#L328-L339) and the optional overlay paths with a paired bridge, no pairing and an unreachable bridge. Keep enrichment and fantasy updates outside the playback session. Supply empty defaults where a missing service would otherwise block a command.

- [ ] Launch, open the last channel, search, browse the guide, play VOD and return to live with the bridge unavailable. Disconnect and reconnect it mid-stream. Check for zero extra prepares, retunes and focus jumps. With existing features enabled, smoke-test overlays and multiview entry and exit.
- [ ] [build.gradle.kts L38–59](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/apps/androidtv/app/build.gradle.kts#L38-L59) signs release builds with a debug key. Compare certificate fingerprints before installing over a valued profile. Use an isolated test device or package if incompatible. Do not uninstall a working app to bypass a mismatch.
- [ ] Record a protected signing and migration plan before external distribution. Rehearse forward and backward data compatibility on test installs. Leave production key rotation and public distribution outside this internal milestone.

### P13 · Run the Shield comparison and decide

**Priority P1 · Device QA and release owner · After P01–P12.** Compare the P03 reference with the candidate, both optimized and on Balanced. Alternate run order and match the device, display, receiver, firmware, network, feed, tracks, keyframe interval and decoder preference. Separate local controlled data from authorized provider observations.

- [ ] Complete the device matrix below. Save the anonymized run summary, both commit IDs, profile installation status, fixture revision and exceptions with the release decision.
- [ ] If startup alone misses its proposed target, isolate the delay among selection, capacity, network, preparation, decoding and display switching. If buffering dominates, check source throughput and codec load first. Change one variable at a time and repeat the relevant rows.
- [ ] Keep Balanced unless a measured alternative improves the chosen metric without increasing wrong tunes, failed starts, stalls, dropped frames, live delay or resource use. If blocked, revert the responsible change and repeat the failing scenario before moving on.

## 7. Shield acceptance matrix

**Hard requirements** protect content, data and session integrity. **Performance targets** are proposed for this milestone. Calibrate them against P03 before judging the candidate. The audit’s JVM guide timings do not predict on-device channel-switch speed.

| Scenario | Minimum exercise per build | Pass condition |
|---|---|---|
| Start and switch | 30 cold launches with a saved test channel. 500 committed switches split evenly between short-keyframe HLS and MPEG-TS. Run 25 additional held-key bursts. | Zero wrong feeds or unexpected failures on healthy fixtures. Report median and p95 by format, cold versus warm and cross-source separately. Proposed warm same-format p95 ≤2 s on the local feed. |
| Browse without retuning | 100 preview → full screen → guide → return cycles, including Back, held keys and healthy reselect. | Zero extra prepares or item replacements for layout alone. Same player instance. Focus returns to the expected row. No extra active subscription on a one-slot source. |
| Recover correctly | Repeat each P04–P07 scenario five times. Include a three-second outage, a long outage and delayed responses arriving after a newer selection. | Correct channel, bounded work, working manual retry and no stale takeover. Seekable VOD within ±2 s with play state intact. No unrequested playback after stop. |
| Picture, sound and captions | 1080p H.264, supported 4K HEVC, AAC stereo, Dolby passthrough where available, captions and audio-only. Include display-rate switching. | No silent track change, persistent black screen or new sync issue. Record dropped frames, underruns, live delay when measurable and observed display gaps. Mark unsupported cases explicitly. |
| Memory and lifecycle | 20 identical catalog and profile cycles, 20 Home or sleep returns, heavy guide refreshes, bridge unavailable and profile changes. | No crashes, hangs, lingering audio or unauthorized content. Record settled memory and decoder counts. Investigate a rising trend across equivalent cycles. Require a plateau with agreed headroom before sign-off. |
| Long viewing | Two hours on a stable local feed per build. Then a 24-hour candidate soak with repeated channel switches, VOD, backgrounding and guide refreshes. | Target zero involuntary stalls during the stable run. Zero crashes, out-of-memory exits, unbounded retries, leaked slots or sustained resource growth in the soak. |

**Counting rules.** Record attempted, completed, failed, cancelled and pending selections. Totals must reconcile. Give latency percentiles for successful attempts alongside failure and cancellation rates. Count stalls after first output and exclude user pause, deliberate seek and background time. Report stalled seconds per playback hour. Check subscriptions on the test server. Parallel HTTP segment requests do not necessarily mean multiple subscriptions.

**Field check.** Repeat a smaller live channel and VOD journey with an authorized provider during normal and busy periods. Document server and device limitations separately. If hardware, provider access or required receiver testing is unavailable, keep the corresponding result open.

## 8. Execution and release decision

Use small, independently reversible changes. Follow [AGENTS.md L1–13](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/AGENTS.md#L1-L13) and [CLAUDE.md L5–15](https://github.com/Buddyhug/couchside-fantasy/blob/70868cbf7d28f5ad701f580c87c0282ba5e27415/CLAUDE.md#L5-L15). Keep each pull request to one module, update the handoff, document shared logic differences in the Android TV README and require green CI. Add the failure reproduction before its fix in the same change. A core policy can land unused before the Android integration. The Android app currently has no dedicated test source sets. Introduce a fake player command adapter for repeatable tests and add the Gradle dependencies for a focused Android instrumentation suite. Run its local tests in CI and its device cases on the Shield. Introduce Android adapter tests where an actual player callback or lifecycle transition is essential. Pure Kotlin tests cannot prove those paths.

From `apps/androidtv`, use the existing Android workflow commands.

```bash
./gradlew :core:test :app:assembleDebug :app:assembleRelease --console=plain
```

Once the Android tests exist, run `./gradlew :app:testDebugUnitTest` in CI. On a dedicated test Shield with a compatible package, `./gradlew :app:connectedDebugAndroidTest` exercises the instrumentation cases. Use release builds for performance comparisons.

For the proposed tooling, add this command once P11 lands.

```bash
python3 -m unittest discover -s tools/playback -p 'test_*.py'
```

On a compatible test Shield, install the optimized APK with the profile generated by the same build. Confirm the foreground application before sending remote inputs on a shared device. Check the compiler status for the installed package.

```bash
adb install-multiple -r app/build/outputs/apk/release/app-release.apk app/build/outputs/apk/release/baselineProfiles/1/app-release.dm
adb shell am start -n com.buddyhug.couchside/.MainActivity
adb shell dumpsys activity activities | grep mResumedActivity
adb shell dumpsys package com.buddyhug.couchside | grep -i 'speed-profile'
```

**Release record.** Attach a short report with build pair, device and fixture settings, sample counts, latency percentiles, stall time, retry outcomes, player and subscription counts, memory peaks and settled values, failed cases, rollback build and reviewer. Keep credentials, raw request logs and playlist URLs out of it.

**Go to Phase 2** when the candidate passes the correctness and privacy checks, the migration and rollback are rehearsed, the device run is complete, and the release owner accepts the measured performance against the agreed targets. If a performance target needs revision, document why and repeat the comparison. A wrong feed, lost progress, exposed secret, repeated crash or broken restore blocks promotion.

**Rollback order.** Disable diagnostic export if it affects playback, restore the reference buffer preset, disable unverified automatic backup paths and revert the smallest responsible change. Retain the last compatible app and data snapshot. Never restore a known unsafe match or discard a viewer’s edits to make a downgrade work.
