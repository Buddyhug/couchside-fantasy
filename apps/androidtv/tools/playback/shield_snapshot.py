"""Read a numeric baseline from the foreground TV app. No key events or counter resets."""
import argparse
import json
import re
import subprocess
import sys

PACKAGE = "com.buddyhug.couchside"


def shell(*words):
    result = subprocess.run(["adb", "shell", *words], capture_output=True, timeout=20)
    if result.returncode:
        raise RuntimeError()
    return result.stdout.decode("utf-8", errors="replace")


def foreground():
    activity = shell("dumpsys", "activity", "activities")
    return any(PACKAGE + "/" in line for line in activity.splitlines()
               if "mResumedActivity:" in line or "topResumedActivity=" in line)


def number(text, regex):
    m = re.search(regex, text, flags=re.MULTILINE)
    return int(m[1]) if m else None


def snapshot():
    if not foreground():
        raise RuntimeError()
    sdk = shell("getprop", "ro.build.version.sdk")
    package = shell("dumpsys", "package", PACKAGE)
    mem = shell("dumpsys", "meminfo", PACKAGE)
    frames = shell("dumpsys", "gfxinfo", PACKAGE)
    if not foreground():
        raise RuntimeError()
    # Use only the application summary. Do not include raw diagnostics, paths,
    # activity names, hardware identifiers, stream details or provider data.
    summary = mem.partition("App Summary")[2]
    result = {
        "sdk": number(sdk, r"^(\d+)"),
        "version_code": number(package, r"\bversionCode=(\d+)"),
        "speed_profile_observed": "status=speed-profile" in package,
        "java_heap_pss_kb": number(summary, r"^\s*Java Heap:\s+(\d+)"),
        "native_heap_pss_kb": number(summary, r"^\s*Native Heap:\s+(\d+)"),
        "total_pss_kb": number(summary, r"^\s*TOTAL(?: PSS)?:\s+(\d+)"),
        "ui_frames": number(frames, r"Total frames rendered:\s+(\d+)"),
        "ui_janky_frames": number(frames, r"Janky frames:\s+(\d+)"),
        "ui_p95_ms": number(frames, r"95th percentile:\s+(\d+)ms"),
    }
    if result["total_pss_kb"] is None or result["ui_frames"] is None:
        raise RuntimeError()
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("build", choices=["reference", "instrumented-off", "instrumented-on"])
    parser.add_argument("point", choices=["before", "after"])
    args = parser.parse_args()
    try:
        data = snapshot()
    except (OSError, RuntimeError, subprocess.TimeoutExpired):
        sys.exit("No sample. Check ADB, the foreground app and access to memory and frame counters.")
    print(json.dumps(dict(data, build=args.build, point=args.point), indent=2))
