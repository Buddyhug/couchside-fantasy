"""Windows entry point. Run from the extracted kit with the bundled interpreter."""
from pathlib import Path
import os
import sys

from suite import feeds
from suite.device import Stop, awake
from .control import Lab
from .engine import Phase
from .results import Archive, CHECK, FOCUS, STAGES, VERSION

ROOT = Path(__file__).resolve().parents[1]


def choose():
    options = {'1': 'Quick', '2': 'Full', '3': 'Endurance', '4': 'Resume', '5': 'Individual', '6': 'Compare TS',
               '7': FOCUS, '8': CHECK}
    print(f"""
 COUCHSIDE LABS IPTV    /    BENCHMARK SUITE {VERSION}    /    SHIELD TV PRO

  1   Quick        40 HLS steps, automatic player timings       ~5 min
  2   Full         Control, 250 HLS + 250 TS, Recovery, Guide   ~1 hour
  3   Endurance    2 to 24 hours, first two hours steady
  4   Resume       Continue the last partial run from a stage boundary
  5   Individual   Select any single test, including USB Remote
  6   Compare TS   20 original + 20 faster TS switches          ~5 min
  7   Focus only   Check startup and export, zero switches
  8   Check Shield Focus check, then 5 reference switches if clear
  Q   Exit

Save other work on the TV first. Connect one Shield TV Pro over USB.
Keep this PC powered. Close other benchmark windows. Leave the remote idle.
The first run installs a separate test app. No accounts or playlists required.
Only the optional Remote test sends system-wide D-pad keys. Ctrl+C stops.
""")
    while True:
        key = input('Choose 1-8 or Q > ').strip().lower()
        if key == 'q':
            return None, 0
        if key in options:
            break
    mode = options[key]
    if mode == 'Individual':
        print('   '.join(f'{i} {name}' for i, name in enumerate(STAGES, 1)))
        while True:
            key = input('Test number > ').strip()
            if key in [str(i+1) for i in range(len(STAGES))]:
                mode = STAGES[int(key)-1]
                break
    hours = 0
    if mode == 'Endurance':
        while True:
            answer = input('Whole hours (2-24, Enter for 2) > ').strip() or '2'
            if answer in map(str, range(2, 25)):
                hours = int(answer)
                break
    return mode, hours


def run(device, root, mode, hours):
    feeds.check_cards(root)
    device.prepare(root)
    archive = Archive(root, device, mode, hours)
    record = archive.run
    print('Results /', archive.path.name, flush=True)
    if record['mode'] == 'Remote' and input('Type REMOTE to allow system D-pad input > ').strip() != 'REMOTE':
        raise Stop('Remote input cancelled.')
    archive.save()
    try:
        with awake(), feeds.serve(root / 'cards') as lab, device.tunnel():
            for i, name in enumerate(record['plan'], 1):
                if name in record['stages']:
                    print('Keeping completed', name)
                    continue
                print(f"\n[{i}/{len(record['plan'])}] {name}   Starting player and checking media...", flush=True)
                phase = Phase(device, lab, archive, name)
                phase.execute()
                print(' ', name, phase.row['status'], flush=True)
                if record['mode'] == CHECK and name == FOCUS and phase.row['status'] != 'COLLECTED':
                    raise Stop('Startup needs review. Five-switch validation skipped.')
            record['status'] = 'REVIEW' if any(r['status'] == 'REVIEW' for r in record['stages'].values()) else 'COLLECTED'
    except (KeyboardInterrupt, EOFError):
        record['issue'] = 'Stopped by operator. Choose Resume to restart the interrupted stage.'
    except Stop as reason:
        record['issue'] = str(reason)
    except OSError:
        record['issue'] = 'File or local server error. Check free space and close any open result ZIP.'
    except Exception as error:
        record['issue'] = 'Unexpected interruption. Check the kit version. Error type ' + type(error).__name__
    finally:
        print(archive.save())
        print('Share this ZIP and note any picture, sound or browsing issues.\n', archive.path)
    return archive.path


def main():
    try:
        if sys.argv[1:] == ['--check-shield']:
            print(f'Suite {VERSION} / Check Shield / About one minute.')
            print('First, open the original TS player and verify focus and recording with zero switches.')
            print('Only if clear, open a new session and try five reference switches. No fast pass.')
            print('Use one USB Shield TV Pro. Close other tests and leave the remote idle.')
            print('No system keys or uploads. Ctrl+C saves partial results.')
            mode, hours = CHECK, 0
        elif sys.argv[1:] == ['--compare-ts']:
            print(f'Suite {VERSION} / Compare TS / 20 reference + 20 faster switches. About 5 minutes.')
            print('Use one USB Shield TV Pro. A separate test app will open. Leave the remote idle.')
            print('Local test channels only. Ctrl+C saves partial results. No automatic uploads.')
            mode, hours = 'Compare TS', 0
        else:
            mode, hours = choose()
        if not mode:
            return 0
        if input('Type RUN to install if needed and start the suite > ').strip().upper() != 'RUN':
            return 0
        path = run(Lab.windows(), ROOT, mode, hours)
        if sys.platform == 'win32':
            try:
                os.startfile(str(path.parent))
            except OSError:
                print('Open Results manually. The result ZIP has been saved.')
        return 0
    except (KeyboardInterrupt, EOFError):
        print('Stopped. Keep any completed checkpoints.')
    except Stop as reason:
        print(reason)
    except (OSError, ValueError, KeyError):
        print('Could not read or save kit files. Check free space and use Extract All in a new folder.')
    finally:
        print('Turn off USB debugging if you enabled it for this test.')
    return 1


if __name__ == '__main__':
    sys.exit(main())
