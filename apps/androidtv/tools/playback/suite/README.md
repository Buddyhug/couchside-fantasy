# Couchside Benchmark Suite for Shield TV Pro

Use the Windows suite with the matching signed **Couchside Labs IPTV** build already installed. The runner checks the APK hash and never installs, replaces or removes apps. The normal Couchside app stays separate. Results stay on the PC.

## Start here

1. Extract the entire suite ZIP to a new folder. Connect only the Shield TV Pro by USB, enable USB debugging and accept the Shield's authorization prompt. Use Android Studio platform-tools in the default Windows SDK location. No separate Python, FFmpeg, bridge or provider account is needed.
2. Open Labs IPTV on the TV. Choose Settings → Playback → Live Buffer → Balanced. Keep the display and decoder settings the same across tests. Save previous diagnostics before starting a fresh recording.
3. On the PC, close other lab scripts and double-click **Run Couchside Benchmarks.cmd**. Pick 1, 2 or 3. Keep the USB cable attached and the command window open. Keep laptops plugged in with the lid open.
4. When the playlist instructions appear, add **Bench H** once under Settings → Sources & Channels → Add M3U or Channels DVR. For the playlist use `http://127.0.0.1:18787/bench.m3u`. Leave Guide blank. Reuse Bench H on later runs. The PC supplies this test source while the script runs. The old two-channel Shield Lab playlist is different.
5. Follow the recording prompts under Settings → Playback → Playback Diagnostics → Record Playback. On Live TV, press OK on the provider if it is collapsed. Select the **Bench H** folder with A Blue HLS, B Brown HLS, C Blue TS and D Brown TS in that order. Use the original four-channel group. Play A full screen, pressing OK again to expand the preview if needed. Close any menu. Type **RUN** in the PC window to authorize that stage.

Leave the remote alone until prompted. Turn off other controllers and apps driving the TV. The runner checks the USB target, process, resumed app and focused window. Android keys are system-wide and another screen could take focus between a check and a key. Press **Ctrl+C** to stop before reusing the TV. The suite periodically replaces its own checkpoint ZIP, so the last completed checkpoint survives an unexpected exit.

## Modes

- **Quick** takes about five minutes plus setup. Start a fresh recording. The runner alternates 40 times between A and B and collects Android counters. No stopwatch is needed.
- **Full** takes roughly an hour plus guided steps. Start with recording OFF for 20 HLS requests. At the prompt turn it ON and select A again. The runner times 250 HLS switches and 250 MPEG-TS switches. Four transitions between groups and ten fault and return steps are tracked separately. On the brown HLS channel it simulates two service outages, a login refusal, rate limiting and a slow response. It restores the feed and requests healthy blue after each. Errors during fault injection are intentional. This tests returning to a healthy selection. The optional provider checks also exercise manual retry.
- **Endurance** accepts 2 through 24 whole hours. Start a fresh recording. First it holds A for two hours without key input. On longer runs it changes HLS channel at the two-hour mark and every five minutes afterwards. The suite samples resources about once a minute and checks the app and feed more frequently. If the Shield sleeps or leaves Labs, the run can stop early.

### Save the evidence

At the prompt, use **Save Playback Report** under Playback Diagnostics on the TV. Wait for the saved message. Leave recording enabled and press Enter on the PC. After the report is validated and stored in the ZIP, turn recording off. Bypass collection with S only if necessary. The suite will mark missing data for review.

### Full mode after the timed recording

1. With recording OFF, reuse **Guide Lab** or add an M3U source. Playlist `http://127.0.0.1:18787/large.m3u` and guide `http://127.0.0.1:18787/large.xml.gz`. Wait for its 2,000 channels and 48,000 program entries. Leave Picture in Picture enabled during this check so playback can continue in Search.
2. Play **Guide Lab 01 → Station 0001 US** full screen. Follow the prompts. Confirm the Guide grid has focus before typing **GRID**. The suite pages down and up, requests an Orbit 0001 search, samples UI counters and sends Play to return. Watch for actual results, smooth motion and the correct picture. Answer the screen checks on the PC. If the keyboard opens or focus changes, the runner may stop to protect the shared TV. Remove only the optional Guide Lab source after the run.
3. Choose Y for optional provider and movie checks. Use Settings → Sources & Channels → Add Xtream Login twice. The local server is `http://127.0.0.1:18787` for both. Use usernames `us` and `ca` with the test password `lab`. Reuse existing lab accounts. Use the lab Discovery channels via Search for direct full-screen selection. Avoid provider channels with similar names. The runner controls the server. You operate the remote and confirm the picture, retry, delayed request and clock position. The 21-minute green clock movie has silent audio. Use Enter for inconclusive if it never stalls. Save the second report at the final prompt.

## Read and return results

Send the most recent **Couchside-…zip** from **Results** and a note about anything visible or audible. No manual ZIP creation or upload is performed by the program. Turn off USB debugging if you enabled it for testing.

- Summary.txt presents the readings. COLLECTED means the scheduled collection finished. REVIEW marks missing or suspicious evidence. PARTIAL means the script stopped. None of these certify a release.
- run.json contains the schedule, key targets, feed receipts, Android counter snapshots and responses. analysis.json groups the observations. playback-baseline.json and the optional recovery.json contain validated app reports when collected.
- First frame uses the app clock, separate from PC key dispatch to first HTTP request. Neither measures HDMI display latency. The control pass cannot time rendered frames with recording off. For a manual visible-picture comparison use the matching build’s timer separately.
- Median is the lower middle and p95 uses nearest rank. Whole-run drops, stalls and error totals include fault injection in Full. UI jank and video frame drops are different. CPU is the available Android process sample, sometimes unavailable, never assumed zero. PSS is the Android memory estimate. Resource and HTTP observations alone cannot prove continuous playback or identify the picture on the TV.
- The suite uses silent, local 1080p test cards. The TS clips are paced for short switches and end after 16 seconds. Use the HLS channels for continuous viewing. Real provider behavior, sound sync, 4K, cold launches, repeated sleep/wake and the entire release matrix need separate tests.

## Troubleshooting

- If the local URL fails, wait for the script's playlist instructions. Close old lab windows, disconnect and reconnect USB and restart this runner. Keep the address as printed. The tunnel is local to this test.
- If the app hash is rejected, verify the installed edition before trying anything else. Do not uninstall regular Couchside. If focus changes, close overlays and check that no other app is sending input.
- If a run stops, keep the partial ZIP. A new run uses a new name. Save and collect any unsent TV recording before starting a new one. The app's next save overwrites its previous TV report.
