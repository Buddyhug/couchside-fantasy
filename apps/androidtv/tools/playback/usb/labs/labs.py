"""Standalone installer for the isolated Shield development package. Runs beside guide.py."""
import argparse
import subprocess

import guide


def switch(restore):
    if not guide.IPTV:
        raise guide.Stop("Extract the complete Couchside Labs installer into its own folder.")
    target = "candidate" if restore else "iptv"
    current = guide.installed()
    if current == "unknown":
        raise guide.Stop("Unrecognized development build. Nothing changed. Keep both apps installed.")
    if restore and current not in ("iptv", "candidate"):
        raise guide.Stop("Restoring Build E requires Couchside Labs IPTV G. Nothing changed.")
    if current != target:
        # Check both pairs before changing the installed app, including the return path.
        guide.files_for("candidate")
        guide.files_for("iptv")
        if current != "empty":
            print("Save any open benchmark report first. The development app will close during the update.")
        guide.install(target, current)
    else:
        print("The requested build is already installed.")
    if restore:
        print("Open the yellow 2.0 TEST tile to run the original benchmarks.")
    else:
        print("Open Couchside Labs IPTV on your Shield. Look for the blue couch with a white play button.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--restore-e", action="store_true")
    args = parser.parse_args()
    print("Couchside Labs IPTV G  |  NVIDIA Shield TV Pro  |  USB")
    print("Only the separate development app can change. Regular Couchside stays installed.")
    try:
        with guide.connect():
            switch(args.restore_e)
    except guide.Stop as reason:
        raise SystemExit(str(reason))
    except (KeyboardInterrupt, EOFError):
        raise SystemExit("Stopped. Check the Shield before retrying.")
    except (OSError, subprocess.TimeoutExpired):
        raise SystemExit("Check the extracted files, USB connection and Android platform-tools.")
    finally:
        print("If you enabled debugging for this update, turn it off when finished.")


if __name__ == "__main__":
    main()
