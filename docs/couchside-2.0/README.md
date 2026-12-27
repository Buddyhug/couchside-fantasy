# Couchside 2.0

The `couchside-2.0` branch contains the Android TV diagnostics, the original Test builds A through E and **Couchside Labs F**. **Physical Shield validation remains open.** Balanced buffering is unchanged. Save A/B/C before testing recovery or the new candidate.

The [Labs USB installer](../../apps/androidtv/tools/playback/usb/README.md#couchside-labs-build-f) updates the development tile and includes a return to E for the previous comparison kit. F changes its branding. Playback and the regular Couchside installation are unchanged.

## Where to start

- [Technical audit of Couchside and SundayRoom](foundation-audit.md) and [Phase 1 implementation plan](plan.md)
- [Phase 1A baseline](baseline.md), [Phase 1B recovery](recovery.md), [Phase 1C playback and guide checks](phase-1c.md) and [deferred TV features](../TV-FEATURE-BACKLOG.md)
- [Android TV instructions](../../apps/androidtv/README.md), [playback lab](../../apps/androidtv/tools/playback/README.md) and [Windows USB kit sources](../../apps/androidtv/tools/playback/usb/README.md)
- [Interactive design prototype](../../design/couchside-2.0/demo.html) and [SundayRoom comparison](../../design/couchside-2.0/comparison.html). Download the HTML files and open them locally. The prototype uses mock content.

## Reproducing the comparison

| Pass | Source | What to check |
|---|---|---|
| A | `70868cb` plus only the benchmark build type and resource overlay from `3200c15` | Original player |
| B | `3200c15` with recording off | Overhead with the recorder idle |
| C | Same APK as B, recording on | First picture and playback health |
| D | `0c05178` | Refusal, Retry, movie recovery and bounded reconnects |
| E | `6887d81` | Confirmed playback, background catalog work and XMLTV import safety |
| F | `179518d` | Couchside Labs branding and compatibility with E |

The optimized test builds use `com.buddyhug.couchside.benchmark`. They share the Test tile and its data. Use the matching Android installation profile for each APK. The packaged kit is distributed separately. Build outputs, signing keys and personal device reports are excluded from source control.

## Evidence

See the [E development checks](checks/phase-1c.txt) and [remaining hardware checks](phase-1c.md#device-sequence). The earlier evidence below belongs to the baseline and D.

The [core suites](checks/core-tests.csv), [host checks](checks/host-tests.txt) and [local HTTP probe](checks/local-http.txt) document the development checks. The [20-minute frame](checks/clock-20-min.png) comes from the synthetic movie. The [reference](checks/reference-policy.csv) and [candidate](checks/candidate-policy.csv) policy tables use controlled inputs. The [host decode checks](checks/host-decoder.csv) and [earlier test suites](checks/unit-suites.csv) cover Phase 1A. None of these times measure a physical Shield.
