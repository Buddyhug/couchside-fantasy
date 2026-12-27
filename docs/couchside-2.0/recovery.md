# Couchside 2.0 · Playback recovery

**Internal test build D** is ready for controlled Shield testing. The build is optimized and locally signed for testing. It has no performance rating yet.

## Start on the Windows PC

For the separately distributed [USB kit](../../apps/androidtv/tools/playback/usb/README.md), extract all of **Couchside-Shield-USB.zip** to a fresh folder. Keep the Shield connected by USB. Double-click **1 - Benchmark.cmd**. It accepts the known A installation and guides the A/B/C comparison. Your existing Android Studio platform tools are sufficient. The timer measures button-to-visible-picture time and the app's opt-in recorder measures selection-to-rendered-frame time.

Save the device ZIP and **Shield-Times.json** before using **2 - Recovery.cmd**. D updates B/C on the same blue Test tile and retains the test data. The regular Couchside app has its own Android ID. The second script asks before installing D and refuses an unknown APK. Both scripts use only the local USB connection. Consult **READ ME.txt** in the kit for the fault controls. Upload results only if you want them reviewed.

| Pass | Code | Purpose |
|---|---|---|
| A | Original player with the test overlay | Reference |
| B | Phase 1A with recording off | Check overhead |
| C | Same binary as B, recording on | Compare rendered frames and manual timings |
| D | Phase 1B recovery candidate | Check failures and recovery separately |

## What changed in D

- **Live TV** keeps the original selection and lineup when a provider is full. A matching name or guide ID cannot establish a specific language, region or time offset. Unattended cross-provider switching is disabled pending verified mappings. Stream Guardian asks before switching during a stall, including for saved Auto settings. The viewer can still choose another channel manually. Same-channel HLS and MPEG-TS fallback remains available.
- **Retry** rechecks the account after a refusal and resolves a fresh stream address. Duplicate presses during the check share a request. Leaving the screen or changing the selection invalidates late answers. A timeout leaves capacity unknown. Ordinary channel changes on the same provider skip the account check.
- **Movies and episodes** have per-item progress and playback intent. A momentary zero no longer erases a valid checkpoint. Explicit Start over still works. Unseekable sources display a warning. The queue prevents duplicate advances before the next episode opens.
- **Recovery** stops on authentication errors, permits a distinct same-feed format on an initial missing resource and limits each transient load to six retry delays. Reconnects are limited to five in 120 seconds. A continuous 20-second wait without playback progress ends in a visible error. Pause and background time are excluded from this clock. The existing Balanced buffering rules are unchanged.

## Checks in this workspace

| Check | Outcome |
|---|---|
| Android core | 856 passed, including 19 new tests. No skips or failures. |
| Fixture and diagnostics tools | 15 passed |
| Extracted USB kit | 14 host checks passed using simulated ADB responses and local media. Windows and the Shield were not available. |
| Android build | Optimized benchmark APK built. Signature, TV launcher, package isolation, alignment and Android 9–11 profile match verified. |
| Local HTTP | The Kotlin client reproduced the ambiguous name match. The recovery policy refused the full US slot, opened no CA stream and fetched the US manifest once after Retry. A healthy reselect produced no extra open. |
| Clock fixture | FFmpeg decoded the 21-minute synthetic film at 00:20:00.000. It has silent AAC. |
| Source patches | Both patches applied independently to their exact base Git trees and produced the committed tree. |

The host checks cover policy, file integrity and controlled server responses. Only a Shield can confirm remote handling, picture, audio, real stall durations, movie resume accuracy, memory and power transitions. Check the film while playing and paused, including Home and return. The target is within two seconds. Use a licensed multitrack title to check audio language and captions. No production provider, data or fantasy bridge was used.
