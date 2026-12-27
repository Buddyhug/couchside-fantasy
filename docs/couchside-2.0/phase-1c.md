# Phase 1C · Shield candidate E

## Current decision

Use E for internal Shield testing after saving A, B and C. Keep the production install in place. The first question is whether the new code preserves playback and the correct feed under load. A speed improvement still needs device evidence.

## What changed in E

| Area | Behavior to verify |
|---|---|
| Playback confirmation | Only the first rendered picture or advancing audio with audio selected and no selected video teaches a live format. The event must belong to the current item and the original source. A late callback, READY alone or a move between surfaces must not change a preference. |
| Catalog refresh | Background refreshes wait during startup for up to six seconds. Output, pause, stop, failure and release end the hold early. Existing holds still count. First loads and explicit refreshes remain available. |
| Retained memory | Replaced lists release their initial completed load. Unchanged Xtream files can skip decoding. Android memory pressure can drop replaceable whole libraries and trim category caches while keeping the disk copies. |
| Guide safety | The Android transport counts actual bytes regardless of the declared response size. The parser independently counts uncompressed input, checks for a complete stream and rejects partial XML or damaged gzip trailers. Program search keeps a usable file until its replacement has parsed. |
| Comparison | The host comparator checks run completeness, observed live player continuity, selection counts and build or preset pairing. It reports time to preparation and first picture from the accepted selection. A failed tune cannot improve the picture sample count. |

The guide limits are provisional. The transport accepts up to 128 MiB on disk and reserves 32 MiB of free space. The streaming parser accepts up to 256 MiB after decompression and 65,536 characters in a single text field. The M3U response cap remains 16 MiB. These are input limits. Peak heap also depends on retained channels, descriptions and the active time window. The synthetic guide is about 9.8 MiB uncompressed. Check real sizes and Shield headroom before changing the limits.

The search cache normally refreshes after two hours. A failed replacement with an older valid file delays another attempt for five minutes. Removing a source or clearing caches prevents late downloads from restoring that file.

## Device sequence

1. Extract the complete updated Windows kit into a new directory. Keep USB debugging available locally, leave the fantasy bridge unpaired and close playback in the regular app. Use only the blue Test tile.
2. Keep the original A/B/C baseline if already saved. Otherwise run **1 - Benchmark**. Compare input-to-picture externally across those passes. D remains the separate refusal, retry and movie recovery check in **2 - Recovery**.
3. Run **3 - Candidate** from a recognized B/C or D test install. It offers E and can repeat E without reinstalling. Save the new timer file and E device ZIP. Compare C against E with the [matched-batch tool](../../apps/androidtv/tools/playback/README.md#comparing-two-recordings). Use commits `3200c15` and `6887d81`. Check the same feed, display, decoder, preset and test sequence first.
4. Run **4 - Guide Lab** only after the timed comparison. Follow the [guide exercise](../../apps/androidtv/tools/playback/README.md#large-guide-exercise). The guide and playlist are generated locally. The PC collects foreground memory and UI samples. This exercise can miss brief peaks. Observe picture continuity and remote focus directly.
5. Repeat the live pass with preview, full screen, the guide and in-app picture-in-picture. Verify one live player, then sleep, resume, enter VOD and switch profiles. Check for silent background streams. Repeat with an audio-only source if available. Confirm the bridge being unpaired, offline or reconnected causes no extra tune or focus change.

A twenty-switch run is a smoke test. The [full plan](plan.md) still requires matched longer batches, endurance and representative provider tests. Keep real captures outside Git.

## Playlist identity and rollback

The JVM rehearsal covers shared M3U paths with rotating tokens, reordered rows, ambiguous query parameters, two accounts, separate viewer edits, hidden channels, guide choices, favorites and recents. A temporary versioned draft maps a unique selector to the original opaque key. Tests exercise interrupted staging, repeat activation and removal of that draft on the host.

**Activation stays off.** The rehearsal demonstrated that an older reader with only refreshed signed URLs can retain the edit file but fail to resolve its keys. No customer data is rewritten. Before enabling aliases, test every profile and parental rule with disposable Android stores. Retain unknown edits, require an unambiguous one-to-one mapping and prove later edits still resolve after rollback. If any restriction cannot be resolved, block activation and preserve the earlier snapshot.

## Signing and distribution

E uses the internal benchmark package. Run the [offline build checks](../../apps/androidtv/tools/playback/README.md#checking-a-locally-built-test-apk) against an earlier Test APK before replacing it. The USB guide also checks the installed APK digest and the local APK/profile pair. An unfamiliar install stops the update. Keep the installed app and its data when signatures differ.

Before external distribution, select the permanent package and signing owner. Use a protected signing service with restricted access, a recovery copy and a documented rotation process. Record public certificate fingerprints separately from secrets. Test signed upgrades, interrupted writes and data rollback with disposable profiles and the intended distribution channel. A development signing key and a CI-generated APK are unsuitable for production updates.
