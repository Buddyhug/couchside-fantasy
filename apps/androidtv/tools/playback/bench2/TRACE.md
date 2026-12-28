# Trace Shield R2 | Couchside Labs IPTV | Suite 2.1.1

Use this short diagnostic to investigate pauses during channel changes and Guide browsing. Keep using Check Shield, Compare TS and Full for normal, untraced measurements. A trace adds CPU and storage overhead.

## On the Windows PC

1. Choose Extract All into a fresh local folder. Keep at least 150 MB available on the PC and 64 MB on the Shield. Use a normal Windows account with the Android SDK platform tools in their default location.
2. Connect one Shield TV Pro over USB, enable USB debugging and approve this PC on the TV. This diagnostic targets Android 11. Close other benchmark and system tracing sessions. Save any work on the TV.
3. Double-click Trace Shield.cmd, type TRACE and press Enter. To run only the startup check and Guide, type GUIDE instead. Leave the remote idle for about two to three minutes. The runner checks the isolated suite APK, installing it only if missing. It stops on a mismatch. Leave Couchside and Labs IPTV installed. No account, playlist, manual recording or PC administrator rights are needed.
4. Watch for spinner duration, audio gaps, frozen picture or missed Guide moves. Ctrl+C stops the test. Leave the window open while cleanup finishes. If you enabled USB debugging for this run, turn it off afterwards.

## What runs

- Verify the foreground app, initial TS picture, motion and recorder with zero switches and tracing off.
- After a fresh warmup, trace five local MPEG-TS switches using the experimental 600 ms target.
- Start a fresh local HLS player. Trace 24 Guide page moves with 2,000 channels, a program search and the return to the player.
- Each recording starts after warmup and ends when that playback session closes. Only the suite receives navigation. The runner uses the Shield's built-in Perfetto, no root or persistent settings changes.

## What to send back

Send only Results/Couchside-Trace-*.zip and observations from the TV. Keep a PARTIAL or REVIEW ZIP too. These checkpoints are independent of the normal Resume option. Run Trace Shield.cmd again to start fresh.

Summary.txt and Perfetto.json show the trace status, scheduling event span, main thread runs and, where available, the delay from a kernel wake event to the next run of the suite main thread. This includes wakeup processing. It is a scheduling signal, separate from first frame, video motion, stalls and UI jank. Stage offsets are PC estimates measured from the stage clock, with no frame-level synchronization. A CAPTURED trace confirms scheduling data coverage. Judge the picture on the TV. Some devices omit CPU frequency or UI tracks.

## If the trace stops early

R2 requests compact scheduler data and reads both Android encodings. If Perfetto cannot stop the named session, the runner checks that same key. It retries once if the key is still active. If the key is unavailable, it checks for a stable file, saves it and verifies its scheduling coverage. A recovered recording flags the run for REVIEW even when both files validate. Exit code 0 indicates success. Session check 2 means the key is unavailable. A missing code means the PC did not get a usable reply.

If the TS file was safely copied but the scheduling span falls short, the runner retains a PARTIAL verdict and still attempts a fresh Guide session. Focus, USB, transfer and cleanup failures can stop the run. If a trace stop is uncertain, wait at least 90 seconds before retrying. After a failed transfer, the only copy may still be on the Shield. Keep the printed file location private. Use GUIDE if you want to collect the Guide independently.

## Private system traces

The raw files TS.perfetto-trace and Guide.perfetto-trace stay under Private Traces in a folder named after the run. The diagnostic reads system scheduling, CPU frequency, process metadata and graphics and view events. These can identify other apps, threads and on-screen activity. It does not request screen recording, audio, network payloads or logcat. Nothing is uploaded automatically. Keep these files private and delete them when finished. You can inspect them locally with Perfetto UI.

The runner uses a separate random session key and device file per trace. Only that key is stopped and only that temporary file is removed. Each capture is bounded to 90 seconds and 32 MiB. A hard interruption or disconnected USB can leave a private file on the Shield even after tracing stops. Let the session expire before retrying. If cleanup fails, the terminal identifies the exact file. Do not delete other traces or stop unrelated sessions.
