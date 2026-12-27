# Shield USB kit sources

The [Windows instructions](kit/READ%20ME.txt) apply to the complete, extracted kit. This folder contains the scripts, timer, tests and original file manifest. The APKs, Android installation profiles, Windows runtime and synthetic media are packaged separately. Saved reports and local device identifiers stay out of source control.

Use the [playback runbook](../README.md) for Android build and fixture instructions. The source for each media server and report helper in the kit's `lab/` folder is the corresponding file in the parent directory here. The packaged kit contains identical copies of `fixture.py`, `shield_snapshot.py` and `verify.py`.

The initial standalone installer runs beside `Couchside-Test-A.apk` and `Couchside-Test-A.dm`. The complete kit recognizes A and guides the switch to B/C. After saving the baseline, run the second script for recovery tests on D or the third for a matched recording on E. You can switch between D and E. An optional fourth script tests a generated 2,000-channel guide on E after the timed comparisons. The first script offers to return to A from either build. The install target is always `com.buddyhug.couchside.benchmark`. The supplied manifest pins the original test builds and media. A rebuild with a different signing key cannot update an existing test installation. Do not uninstall a working app to change keys.
The results in this archive were produced on Linux. The data in **synthetic-trace.json** is deterministic test input for the report checker. Discard it when collecting real timings.

1. Point the `KIT` environment variable to the folder containing `guide.py`. Use Python 3, FFmpeg and an available local port 18787. Run `python3 -B -m unittest -v test_kit` from this directory. The tests mock ADB, use local HTTP endpoints and inspect install and export handling. They do not use a Shield or emulate Android. Keep the actual test guide closed during this run.
2. The repository includes the Kotlin policy tests and the Python lab tests. Run `./gradlew :core:test` under `apps/androidtv` and `python3 -B -m unittest discover -s tools/playback` from the same directory.
3. **Probe.kt** is the source for the separate local HTTP check. Use the TV core and its runtime dependencies on the classpath, including OkHttp and coroutines. Run the repository's `fixture.py` on localhost with its default port. Run the compiled `ProbeKt` main with the lab's temporary data folder as its sole argument. Use a fresh, idle fixture with no faults already enabled. The probe creates and removes its own busy marker and checks the actual US manifest. This verifies the Kotlin selection policy with a synthetic server. Its explicit prepare marker simulates an Android player call.

## Candidate E

The [large-guide exercise](../README.md#large-guide-exercise) runs only against a recognized E install. It does not change the installed package. Run it separately from the timed passes. The Test package and its data are shared across A through E. The earlier USB kit does not know E, so keep the updated scripts together.

For a JVM check of the same synthetic source, use `fixture.py --catalog` and compile [GuideProbe.kt](GuideProbe.kt) alongside the Android OkHttp adapter. The probe connects only to the local test service. It checks the full guide, playlist identity, search filtering, one cached file across two searches and cleanup. [Probe.kt](Probe.kt) continues to check the separate Xtream refusal and retry scenario.

The source-only checkout lacks the APKs, profiles, media and embedded Python runtime for `test_kit.py`. Run that suite against the fully extracted kit. Run the other Python tests directly from the source tree.

## Couchside Labs Build F

F was a branding update to the connected test player. Its archived installer remains unchanged. The G installer recognizes F by its original APK hash.

## Couchside Labs IPTV Build G

The [Windows installer](labs/READ%20ME.txt) carries G, the original synthetic media and a verified copy of E for returning to the original benchmark kit. A fresh install uses Android's no-replacement flag. An update requires a recognized APK, confirmation and a second check immediately before installation. Neither command uninstalls apps. Save unsent reports before switching builds.

The three G passes check the installed APK before opening the local USB feed. Playback uses separate timer entries for G with recording off and on. Recovery and Guide Lab run on the very same APK. Each result ZIP records the pass, feed and APK hash.

The installer reuses the embedded Windows runtime from the original E ZIP. To assemble it, build `:app:assembleBenchmark` with the original development signing key. With Python 3.11 or newer, run the following from `apps/androidtv`. Supply the unmodified E archive and a new output path. The packaging check verifies the earlier archive, the package name, both profiles and the signing certificate before writing the output.

```sh
python3 -B tools/playback/pack_labs.py "$ANDROID_HOME/build-tools/37.0.0" Couchside-Shield-USB-E.zip \
    app/build/outputs/apk/benchmark/app-benchmark.apk \
    app/build/outputs/apk/benchmark/baselineProfiles/1/app-benchmark.dm Couchside-Labs-IPTV-G.zip
```

The banner source is [labs.svg](../branding/labs.svg). Export at 320 × 180 using Open Sans Bold into the benchmark drawable folder. The companion Android vector uses the same silhouette within the adaptive icon safe zone.
