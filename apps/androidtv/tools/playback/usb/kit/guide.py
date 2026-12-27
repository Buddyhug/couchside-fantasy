"""Guided Shield measurements. All operations run locally. No remote keys, uploads or uninstalls."""
import contextlib
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import threading
import time
import zipfile
from urllib.parse import urlsplit
from lab import fixture, shield_snapshot, verify

ROOT = Path(__file__).resolve().parent
MANIFEST = json.loads((ROOT / "apk-manifest.json").read_text(encoding="utf-8"))
PKG = shield_snapshot.BENCHMARK_PACKAGE
if PKG != "com.buddyhug.couchside.benchmark" or MANIFEST.get("package") != PKG:
    raise SystemExit("This folder mixes incompatible kits. Extract into a new folder.")
BUILDS = {"reference": "A/Couchside-Test-A", "phase1a": "BC/Couchside-Test-BC"}
BUILDS["recovery"] = "D/Couchside-Test-D"
BUILDS["candidate"] = "E/Couchside-Test-E"
# Earlier APK hashes identify upgrades. Only I and its E rollback ship in the IPTV kit.
if "F" in MANIFEST:
    BUILDS["labs"] = "F/Couchside-Labs-F"
if "G" in MANIFEST:
    BUILDS["iptv-g"] = "G/Couchside-Labs-IPTV-G"
if "H" in MANIFEST:
    BUILDS["iptv-h"] = "H/Couchside-Labs-IPTV-H"
IPTV = "I" in MANIFEST
if IPTV:
    BUILDS["iptv"] = "I/Couchside-Labs-IPTV-I"
REPORT = "/sdcard/Android/data/" + PKG + "/files/playback-baseline.json"
PORT = "tcp:18787"
LABEL = {"reference": "A - Reference", "instrumented-off": "B - Phase 1A, recording off",
         "instrumented-on": "C - Phase 1A, recording on",
         "candidate": "E - Candidate, recording on"}
IPTV_LABELS = {"iptv-off": "I - IPTV, recording off", "iptv-on": "I - IPTV, recording on"}
if IPTV:
    LABEL = IPTV_LABELS


class Stop(Exception):
    pass


def choose(question, options):
    while True:
        answer = input(question).strip().lower()
        if answer in options:
            return answer


def adb(*args, check=True, timeout=35):
    result = subprocess.run(["adb", *args], capture_output=True, timeout=timeout)
    if check and result.returncode:
        raise Stop("ADB could not complete the step. Check the connection and TV authorization.")
    out = result.stdout.decode("utf-8", errors="replace").strip()
    if args[0] == "install-multiple" and result.returncode:
        known = re.search(rb"INSTALL_[A-Z_]+", result.stdout + result.stderr)
        if known:
            print("Android installation result", known[0].decode("ascii"))
        return ""
    return out


@contextlib.contextmanager
def connect():
    sdk = Path(os.environ.get("LOCALAPPDATA", str(Path.home()))) / "Android" / "Sdk" / "platform-tools"
    if not (sdk / "adb.exe").is_file() and os.name == "nt":
        raise Stop("Android Studio platform-tools missing. Install them in the default Android SDK.")
    previous_path = os.environ.get("PATH", "")
    previous_serial = os.environ.get("ANDROID_SERIAL")
    os.environ["PATH"] = str(sdk) + os.pathsep + previous_path
    try:
        os.environ.pop("ANDROID_SERIAL", None)
        print("Checking the USB cable. Approve this PC on the Shield if prompted.")
        device = adb("-d", "get-serialno", check=False)
        if not re.fullmatch(r"[a-zA-Z0-9._-]+", device) or device.lower() == "unknown":
            raise Stop("Connect just one Shield over USB, approve this computer on the TV and try again.")
        os.environ["ANDROID_SERIAL"] = device
        if adb("get-state", check=False) != "device":
            raise Stop("USB unavailable. Check for the approval prompt on your TV.")
        model = adb("shell", "getprop", "ro.product.model")
        make = adb("shell", "getprop", "ro.product.manufacturer")
        product = adb("shell", "getprop", "ro.product.device")
        if "shield" not in model.lower() or make.lower() != "nvidia" or product != "mdarcy":
            raise Stop("Expected a Shield TV Pro. No install attempted.")
        sdk_version = adb("shell", "getprop", "ro.build.version.sdk")
        if sdk_version not in ("28", "29", "30"):
            raise Stop("These install profiles require Android 9-11.")
        print("Shield TV Pro detected.")
        yield int(sdk_version)
    finally:
        os.environ["PATH"] = previous_path
        if previous_serial is None:
            os.environ.pop("ANDROID_SERIAL", None)
        else:
            os.environ["ANDROID_SERIAL"] = previous_serial


def installed():
    packages = adb("shell", "pm", "list", "packages", "-u", PKG).splitlines()
    if "package:" + PKG not in packages:
        # Android's package query must agree. Unknown or inaccessible state cannot authorize replacement.
        if packages and any(not line.startswith("package:") for line in packages):
            raise Stop("Cannot confirm installed packages.")
        if adb("shell", "pm", "path", PKG, check=False):
            return "unknown"
        return "empty"
    raw = adb("shell", "pm", "path", PKG, check=False)
    match = re.fullmatch(r"package:(/data/app/[a-zA-Z0-9_./=+~-]+/base\.apk)", raw)
    if match:
        digest = adb("shell", "sha256sum", match[1], check=False).split()
        for label in BUILDS:
            if digest and digest[0] == MANIFEST["files"][BUILDS[label] + ".apk"]["sha256"]:
                return label
    return "unknown"


def files_for(label):
    paths = []
    for ext in ("apk", "dm"):
        key = BUILDS[label] + "." + ext
        file = ROOT / key
        if not file.is_file() or hashlib.sha256(file.read_bytes()).hexdigest() != MANIFEST["files"][key]["sha256"]:
            raise Stop("Wrong or damaged test files. Extract the complete kit into an empty folder.")
        paths.append(str(file))
    return paths


def install(label, expected):
    allowed = {
        ("empty", "reference"), ("phase1a", "reference"), ("reference", "phase1a"),
        ("phase1a", "recovery"), ("recovery", "reference"), ("phase1a", "candidate"),
        ("recovery", "candidate"), ("candidate", "reference"), ("candidate", "recovery"),
    }
    if IPTV:
        prior = ("empty", "reference", "phase1a", "recovery", "candidate", "labs", "iptv-g", "iptv-h")
        allowed = {(origin, "iptv") for origin in prior}
        allowed.add(("iptv", "candidate"))
    elif "labs" in BUILDS:
        raise Stop("Use the installer from the matching Labs archive.")
    if (expected, label) not in allowed:
        raise Stop("Unsupported installation state. No changes made.")
    desc = {"reference": "A (reference)", "phase1a": "B/C (diagnostics)", "recovery": "D (recovery)",
            "candidate": "E (candidate)", "iptv": "Build I"}[label]
    name = "Couchside Labs IPTV" if label == "iptv" else "Couchside 2.0 Test"
    print("\nReady to send", name, desc, "and its Android install profile.")
    if expected != "empty":
        print("Only the test build changes. Its test playlist will carry over.")
    input("Press Enter to install on this Shield, or Ctrl+C to quit. ")
    paths = files_for(label)
    if installed() != expected:
        raise Stop("The test app changed. No installation attempted.")
    print("Sending to the Shield. Android can take a few minutes to optimize the test app...")
    result = adb("install-multiple", "-R" if expected == "empty" else "-r", "--pkg", PKG,
                 *paths, timeout=300, check=False)
    if "Success" not in result or installed() != label:
        raise Stop("Install could not be verified. Do not uninstall Couchside. Check the test tile before retrying.")
    print("Verified the installed test APK.", desc)


class Cards(fixture.Handler):
    def dispatch(self):
        path = urlsplit(self.path).path
        if self.server.catalog is not None and path in ("/large.m3u", "/large.xml.gz"):
            return super().dispatch()
        fmt = self.server.feed
        if path == ("/ts.m3u" if fmt == "ts" else "/quick.m3u"):
            group = "Shield Lab TS" if fmt == "ts" else "Shield Lab"
            base = "http://127.0.0.1:" + str(self.server.server_port)
            data = "#EXTM3U\n" + "".join(
                f'#EXTINF:-1 tvg-id="lab.{fmt}.{key}" group-title="{group}",{label}\n'
                f'{base}/live/{key}/lab/1.{fmt}\n' for key, label in (("us","A Blue US"),("ca","B Brown CA")))
            return self.send(data, "audio/x-mpegurl")
        if (path in (f"/live/us/lab/1.{fmt}", f"/live/ca/lab/1.{fmt}") or
                (fmt == "m3u8" and re.fullmatch(r"/segment/(us|ca)/[0-9]{1,10}\.ts", path))):
            return super().dispatch()
        self.send({}, status=404)


class RecoveryLab(fixture.Lab):
    fault = ""
    def flag(self, name):
        return self.fault == name


@contextlib.contextmanager
def lab(ts=False, recovery=False, catalog=False):
    with RecoveryLab(ROOT / "cards", 18787) as server:
        if catalog:
            server.catalog = fixture.guide_catalog(server.server_port)
        if not recovery:
            server.RequestHandlerClass = Cards
        server.feed = "ts" if ts else "m3u8"
        adb("reverse", "--no-rebind", PORT, PORT)
        try:
            worker = threading.Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                yield server
            finally:
                server.shutdown()
                worker.join()
        finally:
            try:
                adb("reverse", "--remove", PORT)
            except (Stop, OSError, subprocess.TimeoutExpired):
                print("Tunnel cleanup failed. Turn off debugging and disconnect the test device.")


def snapshot(results, name, point):
    while True:
        try:
            sample = shield_snapshot.snapshot(PKG)
            results[name + "-" + point] = dict(sample, build=name, point=point)
            print("Captured", point, "memory and UI frame counts.")
            return
        except (RuntimeError, OSError, subprocess.TimeoutExpired):
            if choose("No sample. Bring Couchside 2.0 Test to full screen. Enter retries, S skips: ", ("","s")) == "s":
                return


def raw_report():
    return adb("exec-out", "cat", REPORT, check=False)


def report(results, old, recovery=False):
    print("\nOn TV go to Settings > Playback > Playback Diagnostics > Save Playback Report.")
    print("Wait for 'Saved playback-baseline.json on this TV.' Keep Record Playback on for now.")
    while True:
        if choose("Enter to fetch and check the report, or S to skip: ", ("","s")) == "s":
            print("Report skipped. Keep a separate copy before starting another recording.")
            return
        raw = raw_report()
        if not raw or raw == old:
            print("No new report detected. Check the TV's save confirmation and try again.")
            continue
        try:
            doc = verify.decode(raw)
            data = verify.verify(doc)
        except (ValueError, KeyError, IndexError, TypeError, AttributeError, RecursionError):
            print("Could not validate a new report. Check the save and device access. No raw data copied.")
            continue
        results["playback-baseline"] = doc
        if IPTV:
            counts = data["counts"]
            print("Whole recording:", counts["STALL"], "stalls,", data["stallMs"], "ms in closed stalls,",
                  data["droppedFrames"], "dropped frames,", counts["RECONNECT"], "reconnects,",
                  counts["ERROR"], "errors,", counts["CREATED"], "players created.")
        if recovery:
            print("Validated recovery report. Turn Record Playback off on the TV.")
            return
        steps = [i for i in data["samples"] if i["action"]=="STEP" and i["media"]=="LIVE"]
        print("Validated report.",len(steps),"completed live channel steps,",data["pending"],"pending.")
        if IPTV:
            for row in doc["retainedFrameStats"]:
                if row["action"] == "STEP" and row["media"] == "LIVE":
                    print(row["stream"], row["profile"], "first frame:", row["frames"], "pictures, median",
                          row["medianMs"], "ms, p95", row["p95Ms"], "ms.")
            print("Switch outcomes:", {kind: sum(row["outcome"] == kind for row in steps)
                                        for kind in sorted(verify.OUTCOME)})
        if (len(steps) != 20 or data["pending"] or data["evictedSamples"] or
                (IPTV and (len({step["player"] for step in steps}) != 1 or
                           any(step["outcome"] != "FIRST_FRAME" for step in steps))) or
                any(step["stream"] != results["run"]["feed"] or step["profile"] != "BALANCED" for step in steps)):
            print("Flagged for review. Send partial results with a note about what happened.")
        print("Turn Record Playback off now. The saved file remains on the Shield until replaced or removed.")
        return


def measure(results, name, recording=False):
    print("\n---", LABEL[name], "---")
    old = raw_report() if recording else ""
    if recording:
        print("Settings > Playback > Playback Diagnostics. Start a fresh Record Playback session.")
        print("If already on, save anything you need first. Then turn it off and back on.")
    elif name in ("instrumented-off", "iptv-off"):
        print("Settings > Playback > Playback Diagnostics. Confirm Record Playback is OFF.")
    group = "Shield Lab TS" if results["run"]["feed"] == "TS" else "Shield Lab"
    print("In the development app, open Live TV >", group, "> A Blue US.")
    if IPTV:
        print("If Blue is already in preview, press OK once on Blue. Otherwise press OK to preview, then OK again for full screen.")
    else:
        print("Press OK again if previewing.")
    print("Keep decoder, display and Balanced buffer unchanged. In the timer choose Lab",results["run"]["feed"])
    print("Wait 10 seconds. In Shield-Timer.html select", LABEL[name] + ".")
    input("Keep the development app in full screen. Press Enter HERE for the BEFORE reading. ")
    snapshot(results, name, "before")
    print("In the timer, hold Space as you tap Down. Release on the new picture.")
    print("Wait five seconds, then repeat with Up. Do ten pairs, 20 attempts total.")
    print("Leave playback full screen. Download the timer data before closing the tab.")
    input("After 20 attempts press Enter HERE for the AFTER reading. ")
    snapshot(results, name, "after")
    if recording:
        report(results, old)


def check_media():
    for key, meta in MANIFEST["files"].items():
        if key.startswith("cards/"):
            card=ROOT / key
            if not card.is_file() or hashlib.sha256(card.read_bytes()).hexdigest() != meta["sha256"]:
                raise Stop("Test media missing or damaged. Extract the complete kit again.")


def require_iptv():
    # A benchmark pass must never replace an app, even with another known test build.
    if installed() != "iptv":
        raise Stop("Install Couchside Labs IPTV I first. No app was changed.")
    files_for("iptv")
    check_media()


def recovery_run(results, sdk):
    if IPTV:
        require_iptv()
        found = target = "iptv"
    else:
        found = prepare_recovery()
        if found is None:
            return
        target = "recovery"
    results["run"] = dict(sdk=sdk, package=PKG, feed="Recovery", starting_build=found,
                          apk_sha256=MANIFEST["files"][BUILDS[target]+".apk"]["sha256"])
    if IPTV:
        results["run"]["pass"] = "I"
    recovery_steps(results, target)


def prepare_recovery():
    found = installed()
    if found not in ("phase1a", "recovery", "candidate"):
        raise Stop("Run 1 - Benchmark first. Recovery requires a recognized B/C, D or E build. Nothing changed.")
    check_media()
    files_for("recovery")
    if found != "recovery":
        print("D changes only the Test tile. Save any previous results first.")
        if choose("Type D to try recovery, or Enter to keep the current build. ", ("d","")) != "d":
            return None
        install("recovery", found)
    return found


def recovery_steps(results, target):
    old = raw_report()
    with lab(recovery=True) as server:
        print("""
Open the development app.
In this app, add two local Xtream sources with these made-up details.
Server      http://127.0.0.1:18787
First       US Lab     username us     password lab
Second      CA Lab     username ca     password lab
Settings > Playback > Playback Diagnostics > Record Playback. Start a fresh session.
Leave this window open. See READ ME.txt for the full sequence.

1  Simulate a full US account. Select US Lab from another source. Expect refusal.
0  Restore the feed. Press OK once on the TV. Verify the blue US picture.
2  Interrupt media requests. Try on the clock movie near 20 minutes, then use 0.
3  Delay US account checks. Change channels while a check is pending.
4  Return HTTP 401 on US live. Expect a failure without a cross-provider switch.
5  Return HTTP 429 on US live. Check bounded retries.
S  Capture memory and frame counts with the player in front.
F  Finish and collect your saved diagnostics. All faults reset on exit.
""")
        modes = {"0":"", "1":"busy", "2":"outage", "3":"slow-account", "4":"auth", "5":"rate-limit"}
        actions = []
        results["observations"] = {"changes": actions}
        while True:
            choice = choose("Select 0-5, S or F > ", [*modes, "s", "f"])
            if choice == "f":
                server.fault = ""
                with server.lock:
                    results["observations"]["requests"] = dict(server.counts)
                report(results, old, recovery=True)
                return
            if choice == "s":
                snapshot(results, target, str(len(results)))
            else:
                server.fault = modes[choice]
                if len(actions) < 256:
                    actions.append({"time_s": int(time.monotonic()-server.started), "mode": int(choice)})
                print("Lab mode", server.fault or "normal")


def catalog_run(results, sdk):
    target = "iptv" if IPTV else "candidate"
    if IPTV:
        require_iptv()
    else:
        if installed() != target:
            raise Stop("Use 3 - Candidate first. Guide Lab needs a verified E test build. Nothing changed.")
        check_media()
    print("Building a local guide for", fixture.LAB_CHANNELS, "channels. No installation or upload.")
    with lab(catalog=True) as server:
        results["run"] = dict(sdk=sdk, package=PKG, feed="Guide", channels=fixture.LAB_CHANNELS,
                              programs=fixture.LAB_CHANNELS*fixture.LAB_HOURS,
                              gzip_bytes=len(server.catalog[1]), xml_bytes=server.catalog[2],
                              apk_sha256=MANIFEST["files"][BUILDS[target] + ".apk"]["sha256"])
        if IPTV:
            results["run"]["pass"] = "I"
        print("""
Open the development app. Keep this window open for the entire pass.
Turn recording OFF. Keep the same decoder and Balanced buffer.
Use the existing Shield Lab playlist and play A Blue US for 30 seconds.
Enter 1 below for a baseline before adding the large source.

In the development app add an M3U playlist named Guide Lab. Use these local addresses.
    Playlist    http://127.0.0.1:18787/large.m3u
    Guide       http://127.0.0.1:18787/large.xml.gz
If already added, reuse the existing source. Do not add duplicates.

Start Station 0001 US and keep it playing. Keep the player in front.
Each number takes four samples. Start the indicated action right away.
2  Open and scroll through the Guide Lab listings.
3  In Search, include programs and search for Orbit 0001.
4  Return to full screen and let playback settle for 30 seconds before sampling.
F  Finish. Remove only the optional Guide Lab source after this pass.
""")
        samples = []
        results["catalog"] = samples
        stages = {"1": "baseline", "2": "guide", "3": "search", "4": "return"}
        start = time.monotonic()
        while True:
            key = choose("Enter 1-4 to sample or F to finish > ", [*stages, "f"])
            if key == "f":
                return
            stage = stages[key]
            print("Sampling", stage, "now. Keep the test app visible.")
            batch = []
            for index in range(4):
                if index:
                    time.sleep(2)
                try:
                    reading = shield_snapshot.snapshot(PKG)
                except (RuntimeError, OSError, subprocess.TimeoutExpired):
                    print("Sample unavailable. Check that the development app is in front and try this step again.")
                    break
                samples.append(dict(reading, stage=stage, elapsed_ms=int((time.monotonic()-start)*1000)))
                batch.append(reading["total_pss_kb"])
            if batch:
                print(len(batch), "samples. Highest observed total PSS", max(batch), "KB.")


def main(results, sdk, ts=False, candidate=False):
    if sdk not in (28, 29, 30):
        raise Stop("The supplied install profiles require Android 9-11.")
    if ts and not shutil.which("ffmpeg"):
        raise Stop("The extra TS run needs ffmpeg on PATH. Use the normal HLS run without --ts.")
    if IPTV:
        require_iptv()
        found = "iptv"
    else:
        found = installed()
        if found == "unknown":
            raise Stop("Unrecognized test app or unreadable APK. No install. Leave your regular Couchside intact.")
        for label in BUILDS:
            files_for(label)
        check_media()
    if IPTV:
        candidate = False
    elif candidate:
        if found not in ("phase1a", "recovery", "candidate"):
            raise Stop("Run 1 - Benchmark first. E requires a recognized B/C, D or E build. Nothing changed.")
        if found != "candidate":
            print("Save earlier results before changing the TEST tile.")
            if choose("Type E to try the candidate, or Enter to keep the current build. ", ("e", "")) != "e":
                return
            install("candidate", found)
    elif found in ("recovery", "candidate"):
        if choose("Replace the current Test build with A for a fresh comparison? [y/N] ", ("y", "n", "")) != "y":
            return
    print("Target:", PKG, "   Test app state:", found)
    results["run"] = dict(sdk=sdk, package=PKG, feed="TS" if ts else "HLS", starting_build=found,
                          apk_sha256={k: MANIFEST["files"][v + ".apk"]["sha256"] for k, v in BUILDS.items()})
    if candidate:
        results["run"]["pass"] = "E"
    if IPTV:
        results["run"]["pass"] = "I"
    start_a = not IPTV and not candidate and (found != "phase1a" or choose(
        "B/C is installed. Run the full comparison from A (replace only Test)? [Y/n] ", ("y","n","")) != "n")
    if start_a and found != "reference":
        install("reference", found)
    with lab(ts):
        print("Open Couchside Labs IPTV on the Shield." if IPTV else "Open the blue Couchside 2.0 Test tile with the yellow badge.")
        print("Choose Add an M3U playlist if this lab source isn't already present.")
        print("Playlist address   http://127.0.0.1:18787/" + ("ts.m3u" if ts else "quick.m3u"))
        print("Name   " + ("Shield Lab TS" if ts else "Shield Lab") + "       Guide   leave empty       Select Connect")
        print("Keep this window open and the PC awake. Use only the test cards.")
        if os.name == "nt":
            try:
                os.startfile(str(ROOT / "Shield-Timer.html"))
            except OSError:
                print("Open Shield-Timer.html manually in your browser.")
        if start_a:
            measure(results, "reference")
            install("phase1a", "reference")
            print("Reopen Couchside 2.0 Test. Reuse the same playlist.")
        if IPTV:
            measure(results, "iptv-off")
            print("Keep the same feed, decoder, display and buffer. Switch the timer to I - IPTV, recording on.")
            measure(results, "iptv-on", True)
        elif candidate:
            measure(results, "candidate", True)
        else:
            measure(results, "instrumented-off")
            measure(results, "instrumented-on", True)
        input("Download the timer results now. Press Enter to stop the feed and write the device ZIP. ")


def save(results):
    if not any(key != "run" for key in results):
        print("No device samples saved. Send your timer file if you have one.")
        return
    build = results["run"].get("pass")
    prefix = f"Shield-Device-{build}-" if build in ("E", "I") else "Shield-Device-"
    filename = ROOT / (prefix + results["run"]["feed"] + "-" + time.strftime("%Y%m%d-%H%M%S") + ".zip")
    with zipfile.ZipFile(filename, "x", compression=zipfile.ZIP_DEFLATED) as z:
        for key, data in results.items():
            z.writestr(key + ".json", json.dumps(data, indent=2, allow_nan=False))
    print("Device data saved next to guide.py as",filename.name)
    if results["run"]["feed"] in ("Recovery", "Guide"):
        print("Attach this ZIP and describe what appeared on the TV.")
    else:
        print("Attach this ZIP and the latest Shield-Times.json from Downloads in the chat.")


if __name__ == "__main__":
    results = {}
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--recovery", action="store_true")
    mode.add_argument("--candidate", action="store_true")
    mode.add_argument("--catalog", action="store_true")
    parser.add_argument("--ts", action="store_true", help="Extra MPEG-TS pass with FFmpeg on PATH")
    args = parser.parse_args()
    print("Couchside Labs IPTV I | Shield playback" if IPTV else "Couchside 2.0 Test | Shield benchmark")
    print("Your regular app is separate. No remote keys, screen captures or uploads.")
    try:
        with connect() as sdk:
            if args.catalog:
                catalog_run(results, sdk)
            elif args.recovery:
                recovery_run(results, sdk)
            else:
                main(results, sdk, args.ts, args.candidate)
    except Stop as error:
        print(error)
    except (KeyboardInterrupt, EOFError):
        print("\nStopped. Any completed device samples will be saved.")
    except (OSError, subprocess.TimeoutExpired):
        print("Check the extracted folder, ADB connection and whether local port 18787 is busy.")
    finally:
        save(results)
        print("Switch off debugging if you enabled it for this test.")
