# Couchside 2.0 · Phase 1A baseline

**Status** — Local implementation and host checks complete. The Shield comparison is pending. Neither JVM timings nor fixture decoding measure the user’s TV.

Reference `70868cb` and Phase 1A `e926605` were built from separate local checkouts. Both use Media3 1.11.1. SundayRoom `498898e` was the reference for event recording, health counters and fixtures. Its player was left untouched. The optimized test APKs are signed with the same local debug key. They are for controlled testing only.

## What changed

- **Settings → Playback → Playback Diagnostics** starts and stops a private recording. The feature starts off. Enable it before a new selection. Summary shows counts. Save writes a JSON snapshot on the TV in the app’s external files folder. No bridge or upload is involved.
- The recorder distinguishes selection, prepare, READY, a rendered frame and audio-only output. It counts source changes, view attachments, failed starts, cancellations, retries, stalls, recovery, dropped frames, audio underruns and releases. It separates a new retry from a fallback in the same selection.
- The recorder retains up to 120 detailed events and 1,024 completed selections. Whole-run counters survive eviction. The checker recalculates grouped latency statistics, flags truncated samples and rejects unknown fields or labels.
- The controlled lab serves synthetic local streams and a timecoded movie. It has separate fault switches for a full account and an outage. The ADB helper reads only aggregate values and never sends remote keys.

## Verification

| Local check | Original | Phase 1A |
|---|---:|---:|
| Core tests passed | 829 | 837 |
| Failed or skipped core tests | 0 | 0 |
| Debug APK | 72.83 MiB | 72.88 MiB |
| Optimized release APK | 27.67 MiB | 27.69 MiB |
| Release profile metadata | Present | Present |

All four APK signatures were verified. The kit pairs each optimized build with its Android 9–11 installation profile.

The 11 development-tool tests cover the fixture, the read-only device helper with simulated ADB responses, and the report checker. The Android workflow was updated to run them and retain the matching installation profile. No cloud CI run, provider account or production distribution is implied.

### Controlled input to the actual buffer policy

The harness called both compiled versions of `LoadRules.mayStart` at 1 ms increments. The clock starts at first byte. It assumes uninterrupted delivery, normal speed, no live-offset override and no memory cap hit. Both versions produced identical decisions in all 15 cases. A faster-than-live feed can fill the quick-start buffer sooner.

| Profile | TS at 1× | HLS at 1× | HLS at 2× | HLS at 4× | Refill at 1× |
|---|---:|---:|---:|---:|---:|
| Balanced | 3,000 ms | 3,000 ms | 500 ms | 250 ms | 6,000 ms |
| Steady | 5,000 ms | 5,000 ms | 2,500 ms | 1,250 ms | 10,000 ms |
| Low latency | 1,500 ms | 1,500 ms | 500 ms | 250 ms | 3,000 ms |

These are policy thresholds on synthetic input. The 2-second warm-switch goal will need to be assessed by format. A real-time MPEG-TS stream on Balanced already needs 3 seconds of media in this scenario before decoder and display costs. Keep Balanced unchanged during measurement.

### Diagnostics and fixture evidence

A simulated 500-selection run reconciled 500 decisions, 500 prepares and 500 first frames, with no pending selections. The harness supplied 450 ms of waiting followed by READY at 1,000 ms and a frame at 1,240 ms. Those fixed values verify arithmetic. They are not measured channel-switch latencies.

The host decoded a first picture from the expected fixture in 20 HLS and 20 MPEG-TS trials. FFprobe verified 1080p H.264 with silent AAC in HLS and continuous MPEG-TS, plus a 1,260-second seekable MP4 with a running clock. Only FFmpeg and the local server are involved in the host decoding checks. Couchside’s actual Kotlin M3U and Xtream clients in both checkouts parsed the four-channel M3U, two single-slot accounts and the movie. Both reported the expected free, busy and restored sequence. Both also accepted the mismatched Canadian candidate for the US channel. This reproduces the known matching defect at the policy layer. No physical switch was observed. Testing of HDMI, real audio, power management, provider constraints and visible first picture is still outstanding.

## Before advancing

1. On a dedicated compatible Shield, repeat the same sequence with the original build, the new build with recording off, then with recording on. Use the included APK and matching profile from a single folder. The local signing key may differ from the installed app. Preserve existing data. Do not uninstall a working installation to bypass a signature mismatch.
2. Use an external clock or video for the same 20 warm switches in each pass, plus cold launch. Capture memory and UI snapshots before and after. Check manual button-to-picture observations against rendered-frame data. Do not pool cold starts, audio-only output, HLS and TS.
3. Record baseline behavior for a full account, Retry, conflicting US and Canadian guide IDs and a network drop during a movie. The matching and retry logic are still those of the reference. Keep these as Phase 1B repair items.
4. Run the guide and playback journey with the fantasy bridge unavailable. Save the report, pull it and run the checker. Keep the measured comparison open until the device results are available.

See the [playback runbook](../../apps/androidtv/tools/playback/README.md) for the full method. All tests here were local. No push, device install or merge was performed.
