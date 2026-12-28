# Phase 1A · Android TV playback baseline

The first comparison point is Couchside `70868cb`. Use exactly the same configuration on the instrumented build. Keep Balanced, the same decoder preference and the same display mode. Turning recording on must never change buffering or fallback decisions. The recorder is Android-only and adapts SundayRoom’s `PlaybackTimeline` and `PlaybackHealth` concepts from `498898e`.

## Benchmark Suite 2.1

Use the [isolated suite](bench2/README.md) for automatic playlist setup, recording verification, checkpoint collection and stage retries. The GitHub Actions artifact bundles the matched APK, install profile, Windows runtime, test cards and runner. It leaves the installed player alone.

## Automated runs on the installed Build H

The [Windows Benchmark Suite](suite/README.md) checks the signed H APK and starts a USB-only loopback fixture. Run **Run Couchside Benchmarks.cmd** from the extracted suite. Use the four-channel **Bench H** group. Quick measures 40 HLS switches. Full includes a 20-switch recording-off control, 250 HLS and 250 MPEG-TS switches, separate format transitions and controlled failures, then Guide and optional provider checks. Endurance holds a steady channel for two hours and switches every five minutes for the remaining time up to 24 hours.

The user starts and exports the recording on the TV. The runner verifies the app foreground before each input, checks for the expected local media requests and periodically saves one ZIP under Results. Use its per-format player statistics for the measured steps. Full contains deliberate failures and transitions. Keep these runs separate from the original 20-step recordings used by compare.py. PC request latency cannot replace the original visible-picture timer.

Build a separate distributable from the verified original H archive with Python 3.11 or newer. From `apps/androidtv` run

```sh
python3 -B tools/playback/pack_suite.py Couchside-Labs-IPTV-H.zip Couchside-Benchmark-Suite-H.zip
python3 -B -m unittest discover -s tools/playback -p 'test_*.py'
```

The packer reuses the Windows runtime and test cards. It omits all APKs, installers and signing material. The automated tests simulate Android responses and time. Keep physical Shield results outside Git.

## Current Shield target · Couchside Labs IPTV I

Start with the [Build I USB instructions](usb/labs/READ%20ME.txt). The original comparison builds A–E, Labs F and IPTV G–H share I's test package. The older instructions below refer to the original kit. Only **Install Couchside Labs.cmd** and **Restore Test E.cmd** change versions in the new kit.

The combined kit includes the automated suite. After installation use **Run Couchside Benchmarks.cmd** in that same folder. The H-only suite above remains tied to its own APK. Both use the same four-channel Bench H folder. In Live TV, highlight the provider and press OK to expand a folded list. Press Left from a folder to return to the provider. Check that folding a provider leaves the live preview playing.

To package Build I, use the original E archive and an optimized benchmark APK signed with its matching key. Include the corresponding install profile. Set `tools` to the installed Android SDK build-tools version directory. From `apps/androidtv` run

```sh
app=app/build/outputs/apk/benchmark
python3 -B tools/playback/pack_labs.py "$tools" Couchside-Shield-USB-E.zip \
    "$app/app-benchmark.apk" "$app/baselineProfiles/1/app-benchmark.dm" \
    Couchside-Labs-IPTV-I.zip --revision "$(git rev-parse --short HEAD)"
```

The packer checks the signing certificate and generates a runner pinned to the packaged APK. Keep the original H archive and reports.

Check the remote separately with recording off. Preview A, highlight B and expand A from the picture. Return to the list, preview B and wait several seconds before pressing OK again. Repeat in Guide. Open another tab and hold Back, then try Play/Pause. Verify the channel, sound and Up/Down list on each return. Note any black frame, extra connection or delay. Run timed switches only after the picture is full screen and warmed up.

1. Use the same Shield, display mode, decoder, Balanced buffer and local HLS playlist for each pass. Take 20 manual switches with recording off, then 20 with recording on in the same timer tab. Compare those two manual distributions to check recording overhead. Repeat after warm-up if the second pass appears to benefit from a warm player. A cold launch needs its own stopwatch and the same saved startup screen.
2. Compare the recorded H and I passes with `compare.py` and the corresponding Git revisions. Match successful picture counts and inspect failures and cancellations before interpreting lower median or p95 times. Compare stalls, stall duration, dropped frames, reconnects, player creation and wrong-feed or black-screen observations. Internal first-frame times and manual visible-picture times measure different intervals.
3. Run Recovery and Guide Lab separately on I. Confirm a refusal never plays the wrong provider, retry resumes the intended source, and scrolling or searching the large guide preserves playback. Check foreground memory and UI frames separately from video drops. Remove the large test source before repeating the timed tests.

Investigate repeatable regressions before adding features. APK size, host tests and synthetic feeds alone cannot establish Shield latency or sustained playback reliability. Preserve the original benchmark APKs and matching install profiles.

## What is measured

**Record Playback** starts a fresh in-memory run. It is off by default. Enable it before selecting a new feed. Turning it off or exiting the process clears memory. An explicitly saved report stays on the device until replaced or removed. Capture starts inside the running app, so measure cold launch separately with an external timer or video. No bridge or provider account is necessary.

- The selection time is recorded before hop settling and provider preflight, at preview selection, live player navigation, VOD launch or explicit Retry. A short press in the guide can tune the preview. Expanding a healthy preview changes its attachment without adding a tune. Coalesced commands cancelled in the coroutine before opening appear as CANCELLED with no attempt.
- SELECT identifies a request. OPEN identifies an actual source replacement. Format fallback keeps the request and changes the attempt. Retry starts a linked request. An automatic reconnect or resuming a stopped media item can add PREPARE without another OPEN. A newly observed, already running player need not have a CREATED event.
- FIRST_FRAME uses Media3’s monotonic render time, independently from READY. TV display or HDMI delays need a visual cross-check. Audio-only progress is reported separately. A duplicate callback after moving the video does not count as a second first frame.
- `counts` covers the run. `events` retains the last 120 events and `samples` the last 1,024 completed commands. Check `pending`, `evictedEvents` and `evictedSamples`. Save shorter batches for detailed investigations. `retainedFrameStats` uses nearest-rank median and p95 by media, action, container and buffer preset. Only successful video starts contribute. Report failures, cancellations and audio-only results alongside them.
- Times are milliseconds relative to the start of the recording. In each sample, `prepareMs`, `readyMs` and `elapsedMs` are offsets from selection. A missing time means no corresponding callback had been observed by that point. A frame can arrive before READY. The event history preserves callback order. Closed stalls contribute to `stallMs`. Stopping or pausing ends a stall without declaring recovery.
- ATTACHED counts bindings to a player view, including the first one. For a layout test compare counter differences before and after. It is distinct from decoder creation. The report accepts numbers and fixed labels only. No addresses, credentials, channel names or raw exception text are included.

## Controlled fixture

Use the [Couchside 2.0 Test build](../../README.md#installing-couchside-labs-alongside-couchside) for all three passes on the same Shield. It has a blue **2.0 TEST** tile and its own data directory. Do not pair it or import your real backup. Stop video in the regular app before testing. Use the test APK and its matching baseline `.dm` from the same build.

To reproduce the reference, create a separate checkout at `70868cb`. Copy only the `benchmark` build type from `app/build.gradle.kts` and the `app/src/benchmark/` overlay into that checkout. Build `:app:assembleBenchmark` there for pass A. Build the same task from the diagnostics checkout for B and C. Use the same local signing key. Both have version code 1. Identify them by the APK digest and the presence of Playback Diagnostics. Install A first and update it with B/C. No further install is needed between B and C.

The following commands use the standalone lab. When using the packaged Windows guide, let it manage the feed, ADB reverse, snapshots and report. Its two-card HLS address is `http://127.0.0.1:18787/quick.m3u`. Run the standalone lab separately for the other scenarios.

On the development PC, use Python 3, ADB and FFmpeg with libx264, drawtext and AAC. From this directory run

```sh
python3 -B -m unittest discover -s . -p 'test_*.py'
adb reverse tcp:18787 tcp:18787
python3 fixture.py
```

Wait for the serving message. The fixture generates local test cards with a running clock, silent audio, one-second live keyframes and a 21-minute seekable film. It listens only on loopback. The server prints its temporary directory. Stopping it with Ctrl+C removes the generated files. Use only fictional lab identifiers.

1. With the bridge unpaired, add M3U `http://127.0.0.1:18787/playlist.m3u`. It lists two HLS channels followed by two MPEG-TS channels. Check the US and CA labels on the picture. Stay within the same format for switch timing.
2. For the movie or capacity scenario, use a separate clean test profile or installation with the M3U disabled. Add Xtream at `http://127.0.0.1:18787`, username `us` and password `lab`. The API reports a single slot. For cross-region tests add a second source using `ca` and `lab`. The two Discovery labels are deliberately similar and their guide IDs conflict.
3. To simulate a full account, create an empty file named `busy` in the printed directory before opening US. It reports one active connection and rejects new US live opens. Remove the file and press OK once. Test first without the second source, then with it. Record the actual outcome. The retry and identity repairs belong to Phase 1B.
4. For VOD, seek to 20 minutes. Create a file named `outage` in the same directory to interrupt media requests. Remove it to restore service. Try both playing and paused. Buffered material can delay the effect. Repeat on live TV. The fixture’s fault flags simulate server responses, not a physical network disconnection.
5. `http://127.0.0.1:18787/stats` reports local counters. TS opens and current connections are measured directly. HLS manifests and segments are HTTP requests, not reliable counts of provider slots. Use the slot flag for deterministic refusal.
6. At the end, stop the server, remove the test sources and run `adb reverse --remove tcp:18787`. Before any automated key presses verify the resumed activity belongs to Couchside on the intended device. Stop if another app or person is using the Shield.

## Capture on the Shield

1. Record the commit, hardware model, OS, decoder choice, screen mode, audio path, profile, feed type and fixture version in the run notes. Exclude account and device identifiers.
2. On the reference build time 20 identical warm switches externally, including time from the accepted remote press. Repeat on the instrumented build with recording disabled, then enabled. Use the same sequence and external method in all three passes. Alternate order on a second run. Compare latency distributions, stalls, CPU and memory before interpreting differences.
3. On the instrumented build open **Settings → Playback → Playback Diagnostics → Record Playback**. Start a new channel. Switch between US and CA, browse without retuning, return to full screen, then try Retry, VOD and sleep/wake. Save a short session for event-level review and a separate long session for totals.
4. Return to the same settings section. **Playback Summary** shows totals. **Save Playback Report** writes an explicit snapshot in the background. Copy it before another save. From the development PC run

```sh
adb pull /sdcard/Android/data/com.buddyhug.couchside.benchmark/files/playback-baseline.json playback-baseline.json
python3 verify.py playback-baseline.json
```

5. Turn off recording. The checker rejects unexpected labels, raw text fields and inconsistent statistics. It flags pending or truncated samples. A successful check validates the record, not the picture. Keep real field reports out of Git.

**Next decision.** Only use a recording for comparisons if the external on/off pass shows no repeatable overhead, unexpected prepares or changed content. Keep device and host results separate. Measure the 500-switch matrix and endurance run at Phase 1 sign-off. Do not change presets to compensate for missing measurements.

### Comparing two recordings

Extract each device ZIP into its own folder. Use the saved `playback-baseline.json` files for the recorded passes. A, B and the IPTV builds with recording off have external timer data only. Run these examples from `apps/androidtv` with the source IDs for the original kits. Use your actual revisions if testing rebuilt APKs.

```sh
python3 -B tools/playback/compare.py C/playback-baseline.json E/playback-baseline.json --builds 3200c15 6887d81
python3 -B tools/playback/compare.py E/playback-baseline.json G/playback-baseline.json --builds 6887d81 1ef66af
python3 -B tools/playback/compare.py G/playback-baseline.json H/playback-baseline.json --builds 1ef66af 2365885
python3 -B tools/playback/compare.py balanced.json steady.json --mode preset --builds 1ef66af 1ef66af
```

The v1 report contains no commit or device identifier. Supply the correct Git IDs and match the Shield, lab feed, test sequence, decoder and display settings yourself. Run one uninterrupted session per file. Build mode requires two different commits with the same buffer preset. Preset mode requires a single commit with different presets. An incomplete recording, mixed presets, a live player change or unmatched selection groups stops comparison. The short event ring may wrap while the selection samples stay complete.

The JSON groups results by media, action and stream. Picture and prepare times start at selection. Each figure uses only selections that rendered a picture. A negative change means fewer milliseconds in the second run. Check failed, cancelled, audio-only and multiple-attempt counts first. Unequal frame counts can bias the comparison. A missing distribution means no picture was recorded. Compare whole-run counters only over matched durations. The tool makes no automatic performance verdict.


### Optional read-only device snapshots

With the app in front, run these from the PC. Repeat with `instrumented-off` and `instrumented-on`, giving the outputs distinct filenames.

```sh
python3 shield_snapshot.py --benchmark reference before > reference-before.json
# Perform the fixed sequence manually, leaving Couchside in front.
python3 shield_snapshot.py --benchmark reference after > reference-after.json
```

Use `--benchmark` for every test pass. Omitting it selects the regular package for older installations. The helper checks the foreground app before and after reading ADB statistics. It sends no keys, resets no counters and keeps raw output out of the report. Check its exit code. A missing sample means no usable observation. The memory fields show point-in-time proportional set size (PSS). Compare before and after frame and jank counts only within a continuous process. Discard the pair if counters reset. The UI p95 is cumulative and cannot be subtracted or used as a video-frame statistic. Check profile installation independently if `speed_profile_observed` is false.

## Phase 1B recovery checks

Keep the A/B/C comparison reproducible. Use the reference overlay for A and the diagnostics branch at `3200c15` for B and C. Run D from the recovery branch only after saving the baseline, using the same optimized benchmark build type, signing key and corresponding Android installation profile. D updates the blue Test tile. The everyday installation remains separate. Never combine the fault runs with channel timing samples.

Use the loopback lab above. Change one flag file at a time in its printed temporary directory and remove it to restore normal behavior. These inputs exercise the player without a provider or the fantasy bridge.

| Flag | Trigger | Expected on D |
|---|---|---|
| `busy` | Select US from a different source while CA has room | No CA picture or automatic list change. Remove the flag and press OK once. Expect one US open and prepare on a healthy fixture. Reselecting the healthy channel should add neither. |
| `slow-account` | US account response delayed by three seconds | Change the selection or press Back before 2.5 seconds. No late tune. If left alone an unknown slot count permits only the requested channel. |
| `auth` | US live returns 401 | Failure without automatic reconnect or alternate format. A manual Retry can check capacity again. |
| `hls404` | Only US HLS manifest returns 404 | With HLS first and TS available, expect a single switch to TS for the same channel. The TS fixture requires FFmpeg. |
| `rate-limit` | US live returns 429 | Bounded load retries. Check request counts and time to failure. |
| `outage` | Media unavailable with HTTP 503 | After any buffer drains, check the 20-second continuous no-progress limit. Restore service and retry. Repeat mid-movie, paused, after Home and after Start over. |

For the film use the visible clock around 00:20:00. Record the last visible timestamp and the first recovered timestamp. Accept at most two seconds of error on this seekable fixture. Check play intent and speed. The generated fixture has silent AAC and no subtitle choices. Verify language and captions separately with a licensed multitrack source. Test natural episode completion and non-seekable input separately. No fixture request count proves that the decoder rendered a frame.

Run the core suite and the fixture tests before building D. The Linux core tests use simulated time. Physical-device tests are still required for lifecycle callbacks, actual HTTP retry counts, HDMI output and performance.

### Large-guide exercise

Run this after collecting the timed passes. Use **4 - Guide Lab** from the E kit with E installed. The script reads the foreground Test package, never sends a key or installs an APK, and serves two familiar test pictures over USB. Keep the bridge unpaired. The optional source uses these addresses on the Shield.

| Field | Value |
|---|---|
| Name | Guide Lab |
| Playlist | `http://127.0.0.1:18787/large.m3u` |
| Guide | `http://127.0.0.1:18787/large.xml.gz` |

1. Play A Blue US in Shield Lab for 30 seconds. Press **1** on the PC before adding the optional source.
2. Add Guide Lab and start Station 0001 US. Press **2** as you open and scroll the listings.
3. Press **3** as you start a program search for `Orbit 0001`. Check the result belongs to the expected station.
4. Return to full screen. Wait 30 seconds, press **4**, then **F** when sampling finishes. Save the Guide ZIP separately from the timed results. Remove the optional source from Test before repeating the baseline.

Each stage attempts four foreground-only samples spaced by at least two seconds. Only numeric values, flags and fixed labels are copied. The largest observed PSS is a sampled value. Short spikes can be missed. UI frame counts accumulate over the process lifetime. ADB sampling itself uses resources, so keep these observations separate from channel timing. Note any loss of video or sound, frozen focus, incorrect match or unexpected reload alongside the ZIP.

To exercise the data path on a development machine, run `python3 -B tools/playback/fixture.py --catalog`. This also serves the small recovery fixture. The [Kotlin guide probe](usb/GuideProbe.kt) uses the Android OkHttp adapter, the JVM core and a temporary directory on the host. Compile it together with `app/src/main/kotlin/com/buddyhug/couchside/data/OkHttpGetting.kt` and the core JAR, OkHttp, Okio, coroutines and Kotlin serialization on the classpath. Run `GuideProbeKt` with the same classpath. Synthetic listings are generated relative to the current UTC hour. Restart the server if it has been running for an hour.

### Checking a locally built Test APK

Use JDK 17 or newer and the SDK build tools for the build. The folder, APK, matching API 28–30 profile and prior Test APK below are examples. Use the actual SDK version directory and files you intend to compare.

```sh
python3 -B tools/playback/check_test_build.py "$ANDROID_HOME/build-tools/37.0.0" \
    app/build/outputs/apk/benchmark/app-benchmark.apk \
    app/build/outputs/apk/benchmark/baselineProfiles/1/app-benchmark.dm \
    --previous previous-test.apk
```

The current APK must carry the Couchside Labs IPTV name and pass the standalone manifest and DEX checks. A previous APK may be named Couchside Labs or Couchside 2.0 Test. The checker reads compiled manifests, signing certificates, package alignment and the DEX reference inside the install profile. It runs offline and never connects to a TV. Omitting `--previous` skips signer continuity. A matching certificate alone cannot establish data compatibility. Keep the main app installed and preserve existing data if any check fails.
