# Couchside Labs IPTV · Benchmark Suite 2.1

## First run on Windows

1. Sign in to GitHub as a collaborator. Download the Couchside-Benchmark-Suite-2.1 artifact from a successful Shield Benchmark Suite 2.1 run on couchside-2.0. Use Extract All to a new writable folder.
2. Connect one NVIDIA Shield TV Pro (mdarcy, Android 9–11) to the PC by USB. Enable USB debugging and accept the prompt on the TV. The PC needs Android Studio platform-tools in its usual location under LocalAppData. Keep both devices awake and the HDMI display on.
3. Close earlier benchmark windows. Save anything in use on the TV. Double-click Compare TS.cmd and type RUN. Allow about five minutes. The runner verifies the kit, connects over USB, installs the separate test app and its matching install profile if absent, then opens the TV player. No manual login, provider setup, Record Playback toggle or Save step is needed.
4. Leave the remote alone. Watch for black screens, frozen pictures, wrong colors or stutters. The local US and CA cards are silent by design. Check audible playback separately using your normal sources.
5. When complete, attach the newest Couchside-2-*.zip in Results with any observations. Results stay on your PC. Turn off USB debugging when done.

The test package com.buddyhug.couchside.suite21 has no launcher icon. The USB runner is its entry point. Your regular player, Build H and saved sources stay separate. Keep this extracted kit for repeats. The APK is signed for this CI run. Other runs can have a different key. The launcher refuses to replace a different APK and never uninstalls anything.

## MPEG-TS startup comparison

The shortcut and option 6 in Run Couchside 2.cmd run the same test. No administrator privileges are needed. Suite 2.1 can coexist with Suite 2.0. Keep this kit separate. Start a fresh comparison instead of resuming a 2.0 ZIP.

Two fresh sessions alternate the same two locally paced TS cards for 20 switches each, six seconds per channel. Reference uses the original 3,000 ms startup buffer. Fast uses 600 ms. Both use Balanced with a 6,000 ms rebuffer target. The same APK records each session. Initial tunes are listed separately. This fixed-order test can be affected by device warmup. The short local streams cannot prove stability with a real provider.

Summary.txt shows lower medians, nearest-rank p95, how often motion took under one second, spinner counts, stalls, video drops and times saved. Positive time saved means faster. Review flags or incomplete captures withhold the aggregate comparison. Selections.csv includes each selection, including warmups and deliberate faults. Missing measurements stay blank. Windows 10053 messages from interrupted TS card writes after a successful write are counted. Responses cut short within three seconds trigger review.

First frame can be a still picture. READY is the player state. Confirmed motion requires both, then at least two more video output buffers and 40 ms of playback clock progress while playing. Sampling every 30 ms makes this an upper estimate of motion onset. Spinner duration measures how long the loading arc is composed after its 150 ms display delay, up to startup. This cannot measure HDMI delay, screen freezes or audible sync. Observe the TV as well.

## Other tests in Run Couchside 2.cmd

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
