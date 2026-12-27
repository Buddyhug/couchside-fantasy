# Couchside Labs IPTV · Benchmark Suite 2.0

## First run on Windows

1. Sign in to GitHub as a collaborator. Download the Couchside-Benchmark-Suite-2 artifact from a successful Shield Benchmark Suite 2.0 run on couchside-2.0. Use Extract All to a new writable folder.
2. Connect one NVIDIA Shield TV Pro (mdarcy, Android 9–11) to the PC by USB. Enable USB debugging and accept the prompt on the TV. The PC needs Android Studio platform-tools in its usual location under LocalAppData. Keep both devices awake and the HDMI display on.
3. Close earlier benchmark windows. Save anything in use on the TV. Double-click Run Couchside 2.cmd, choose 1 for Quick and type RUN. The runner verifies the kit, connects over USB, installs the separate test app and its matching install profile if absent, then opens the TV player. No manual login, provider setup, Record Playback toggle or Save step is needed.
4. Leave the remote alone. Watch for black screens, frozen pictures, wrong colors or stutters. The local US and CA cards are silent by design. Check audible playback separately using your normal sources.
5. When complete, attach the newest Couchside-2-*.zip in Results with any observations. Results stay on your PC. Turn off USB debugging when done.

The test package com.buddyhug.couchside.suite has no launcher icon. The USB runner is its entry point. Your regular player, Build H and saved sources stay separate. Keep this extracted kit for repeats. The APK is signed for this CI run. Other runs can have a different key. The launcher refuses to replace a different APK and never uninstalls anything.

## Tests

- Quick runs 40 HLS switches in about five minutes. Confirm the Summary has first-frame figures before proceeding.
- Full runs the unrecorded 20-step HLS control, 250 measured HLS steps, 250 measured MPEG-TS steps, four format transitions, five controlled service failures and returns, then Guide. Allow roughly an hour plus setup. Control reports transport and Android metrics only. The two healthy sections use independent fresh players. Fault traffic belongs only to Recovery.
- Endurance accepts 2–24 whole hours. First two hours have no channel input. Longer runs switch every five minutes after that. USB checks continue even during the steady period.
- Resume reads the most recent partial checkpoint for this Shield, SDK and kit. It preserves the original ZIP, copies the uninterrupted prefix of collected stages and restarts the interrupted or flagged stage with a fresh player. A continuous endurance run restarts from the beginning. Resume before starting another test.
- Individual reruns any single test. Guide uses 2,000 channels and 48,000 synthetic entries, checks 24 page movements, searches for a known title and verifies the return to the player. Decoder frame counts check video progress at sample intervals. Check the picture visually as well.
- Remote is an optional 40-switch HLS comparison using actual Android input keyevents. Type REMOTE separately. Android input is system-wide and another window can gain focus between a check and a key. Stop with Ctrl+C before using other apps. All other tests use commands scoped to the suite activity.

## Interpreting results

The Android app loads the local playlist, checks every address in order and plays the starting channel full screen. Each measured stage requires a fresh, validated first video frame on Balanced before timing switches. The host checks the app, process, window, active channel, media and recording state. The app returns each compressed report directly over USB. No shared storage access is needed. The PC requests a snapshot before the first switch, after the first measured batch step, then every ten switches, at other phase checkpoints and on completion. It attempts a final export if interrupted. Losing the cable or process can lose work since the previous checkpoint.

Summary.txt separates player selection-to-render time from PC dispatch-to-request time. First frame excludes HDMI display latency. UI jank counters are separate from dropped video frames. CPU and memory are sampled. A silent synthetic feed does not measure provider quality or audio sync. This suite uses the player revision in build.json. Keep these measurements separate from old H runs. The original H kit retains its optional guided account-limit and movie checks.

COLLECTED indicates completed scheduled evidence. REVIEW means inspect the listed anomalies. PARTIAL means the stage stopped. The raw validated reports live inside each stage folder. run.json contains schedules, media receipts and numeric device samples. analysis.json contains timing groups and resource summaries. No test certifies a release. Compare repeat runs under identical conditions.

## Troubleshooting

- If setup fails, close all old suite windows, reconnect USB and check Shield authorization. Port 18787 must be available on the PC and device. The runner owns only its own USB reverse mapping.
- Keep the command window open. Ctrl+C stops the run. After an unexpected disconnect wait two minutes for the lab to close before resuming. If Windows blocks a checkpoint, close any open ZIP preview and check free space.
- Never paste a provider URL, password or token. Only loopback media is used. Review the ZIP before sharing. Keep the local resume pointer on the PC.
