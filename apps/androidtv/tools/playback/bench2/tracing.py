"""Opt-in, USB-only Perfetto diagnostic for the matched 2.1.1 player."""
from datetime import datetime
import os
from pathlib import Path
import secrets
import shlex
import shutil
import sys
import time
from zipfile import ZIP_DEFLATED, ZipFile

from suite import feeds
from suite.device import Stop, awake
from . import results, trace_data
from .control import Lab
from .engine import Phase

ROOT = Path(__file__).resolve().parents[1]
SECONDS = 90
CONFIG = """
buffers { size_kb: 8192 fill_policy: RING_BUFFER }
data_sources { config {
  name: "linux.ftrace"
  ftrace_config {
    ftrace_events: "sched/sched_switch"
    ftrace_events: "sched/sched_waking"
    ftrace_events: "power/cpu_frequency"
    atrace_categories: "gfx"
    atrace_categories: "view"
    compact_sched { enabled: true }
  }
} }
data_sources { config {
  name: "linux.process_stats"
  process_stats_config { scan_all_processes_on_start: true }
} }
write_into_file: true
file_write_period_ms: 2000
""" + f"duration_ms: {SECONDS*1000}\nmax_file_size_bytes: {trace_data.MAX_BYTES}\n"


MIB = 1024 * 1024
TRACE_FOLDER = '/data/misc/perfetto-traces'


def trace_free_bytes(device):
    # Ask for the available blocks and fragment size directly. Android can
    # expose the same filesystem at several mount paths.
    stat = device.shell('stat', '-f', '-c', '%a:%s', TRACE_FOLDER, optional=True, timeout=8)
    parts = stat.split(':')
    if len(parts) == 2 and all(v.isdecimal() and len(v) <= 20 for v in parts) and int(parts[1]):
        return int(parts[0]) * int(parts[1])
    # A single target, in KiB. Ignore the mount label returned by toybox.
    usage = device.shell('df', '-k', TRACE_FOLDER, timeout=8)
    for line in reversed(usage.splitlines()):
        parts = line.split()
        if (len(parts) >= 5 and parts[-2].endswith('%')
                and all(v.isdecimal() for v in parts[-5:-2])):
            return int(parts[-3]) * 1024
    raise Stop('Could not verify available Shield storage. No tracing started.')


def check_storage(device, root, stages):
    """Keep space for every PC copy and one temporary recording at a time on the TV."""
    if shutil.disk_usage(root).free < stages * trace_data.MAX_BYTES + 32 * MIB:
        raise Stop('Insufficient PC storage for the private traces. Allow 288 MiB for TRACE or 160 MiB for GUIDE.')
    if trace_free_bytes(device) < trace_data.MAX_BYTES + 64 * MIB:
        raise Stop('Insufficient Shield storage for a private trace. Allow 192 MiB of available space.')


def guide_intervals(samples):
    """Use the existing samples only. Separate each six-move block from Search and Return."""
    intervals = []
    labels = ('Open and moves 1-6', 'Moves 7-12', 'Moves 13-18', 'Moves 19-24', 'Search', 'Return')
    expected = ['Guide'] + ['Guide paging'] * 4 + ['Search', 'Guide']
    if [s['stage'] for s in samples] != expected:
        return intervals
    for label, start, end in zip(labels, samples[:-1], samples[1:], strict=True):
        item = dict(label=label, fromMs=start['atMs'], toMs=end['atMs'])
        for key in ('ui_frames', 'ui_janky_frames', 'decoderFrames'):
            a, b = start.get(key), end.get(key)
            if type(a) is int and type(b) is int and b >= a:
                item[key] = b - a
        if item.get('ui_janky_frames', 0) > item.get('ui_frames', 0):
            item.pop('ui_janky_frames', None)
        intervals.append(item)
    return intervals


def coverage_issue(info):
    """Diagnose short sessions without treating an early exit as proof of USB loss."""
    gap = info['hostWindowMs'] - info['schedSpanMs']
    info['missingSpanMs'] = max(0, gap)
    if gap > 1500:
        if info['deviceBytes'] >= .99 * info['limitBytes']:
            return 'Scheduling coverage ended near the trace file size limit.'
        return 'Scheduling data did not cover the full capture window.'
    if info['lostEventBundles']:
        return 'Android reported lost scheduling events.'
    if info['hostWindowMs'] >= SECONDS * 1000:
        return 'Trace reached its time limit.'
    return None


class Trace:
    def __init__(self, device, folder, name, info):
        self.device, self.info = device, info
        self.key = 'couchside-' + secrets.token_hex(12)
        self.remote = TRACE_FOLDER + '/' + self.key + '.perfetto-trace'
        self.path = folder / (name + '.perfetto-trace')
        self.attempted = False
        self.started = None

    def start(self, phase):
        self.device.guard()
        self.pid = int(self.device.foreground.pid)
        self.info.update(status='STARTING', limitBytes=trace_data.MAX_BYTES)
        self.attempted = True
        # The device shell sees only fixed config and a generated hex suffix.
        # --detach passes the file to traced, which enforces both hard limits
        # even if USB disappears. No adb subprocess stays open during playback.
        try:
            self.device.shell('printf %s ' + shlex.quote(CONFIG) +
                              f' | perfetto --txt -c - -o {self.remote} --detach={self.key}', timeout=12)
            self.started = time.monotonic()
            self.info['stageOffsetMs'] = phase.elapsed()
            time.sleep(.75)
            self.device.shell('perfetto', '--is_detached=' + self.key, timeout=6)
        except Stop:
            raise Stop('Perfetto did not confirm the session. Check USB and Android tracing support. '
                       'No further navigation attempted.') from None
        self.device.guard()
        self.info['status'] = 'RECORDING'
        print('  Perfetto confirmed. Recording the test actions...', flush=True)

    def _exit(self, *args):
        # ADB normally folds all nonzero command exits into Stop. Capture just
        # Perfetto's numeric return code, never command output or the session key.
        try:
            result = self.device.shell('perfetto', *args, '>/dev/null 2>&1; echo $?', timeout=15)
        except (Stop, OSError):
            return None
        return int(result) if result.isdecimal() and len(result) <= 3 else None

    def _stop(self):
        info = self.info
        info['stopCodes'] = []
        for attempt in range(2):
            code = self._exit('--attach=' + self.key, '--stop')
            info['stopCodes'].append(code)
            if code == 0:
                return 'retried' if attempt else 'confirmed'
            # Android 11 returns 0 for an attachable key, 2 for no matching
            # session. Retry once only if this exact session is still live.
            state = self._exit('--is_detached=' + self.key)
            info.setdefault('sessionChecks', []).append(state)
            if state == 2:
                return 'unavailable'
            if state != 0:
                break
        return 'unknown'

    def _size(self):
        text = self.device.shell('stat', '-c', '%s', self.remote, timeout=6)
        if not text.isdecimal() or len(text) > 12:
            raise Stop('Trace size unavailable.')
        return int(text)

    def _collect(self, tmp):
        info = self.info
        size = info['deviceBytes'] = self._size()
        if size > trace_data.MAX_BYTES or size == 0:
            raise Stop('Trace empty or outside the size limit.')
        if info['stopState'] == 'unavailable':
            # A session can close on its own, including at a file limit.
            # Wait beyond a write period before trusting the device file.
            print('  Session no longer available. Checking for a completed trace...', flush=True)
            time.sleep(2.25)
            if self._size() != size:
                raise Stop('The device trace is still changing.')
        print('  Saving and checking the private trace on this PC...', flush=True)
        self.device.call('pull', self.remote, str(tmp), timeout=60)
        if tmp.stat().st_size != size or self._size() != size:
            raise Stop('Trace transfer incomplete or file changed.')
        tmp.replace(self.path)
        info['savedLocally'] = True
        try:
            info.update(trace_data.inspect_file(self.path, self.pid))
        except (ValueError, TypeError):
            info['issue'] = 'Could not verify scheduling data for the suite main thread.'
            return
        issue = coverage_issue(info)
        if issue:
            info['issue'] = issue
        else:
            info['status'] = 'CAPTURED'

    def finish(self):
        """Stop only our session. Keep a recovery copy if transfer is uncertain."""
        if not self.attempted:
            return
        info = self.info
        confirmed = info['status'] == 'RECORDING'
        info['status'] = 'PARTIAL'
        if confirmed:
            info['hostWindowMs'] = round(1000 * (time.monotonic() - self.started))
        tmp = self.path.with_suffix('.part')
        try:
            info['stopState'] = self._stop()
            if info['stopState'] == 'unknown':
                info['issue'] = 'Trace stop unconfirmed. Do not retry until the session expires.'
                return
            if not confirmed:
                info['issue'] = 'Perfetto startup was interrupted or unconfirmed.'
                return
            self._collect(tmp)
        except Stop as reason:
            info['issue'] = str(reason)
        except OSError:
            info['issue'] = 'Trace transfer failed. Check available disk space.'
        finally:
            # Never unlink an unconfirmed recording or the only copy of
            # a measured trace if the PC could not retrieve it.
            remove = info.get('savedLocally') or (
                not confirmed and info.get('stopState') in ('confirmed', 'retried'))
            if remove:
                try:
                    self.device.shell('rm', '-f', self.remote, timeout=6)
                except (Stop, OSError):
                    remove = False
            if not remove:
                info['cleanupPending'] = True
                print('  A private file may remain on the Shield. Keep this path local.')
                print(' ', self.remote)
            try:
                tmp.unlink(missing_ok=True)
            except OSError:
                print('  Check Private Traces for an incomplete local transfer.')


class TracePhase(Phase):
    def begin(self):
        super().begin()  # Confirm foreground, feed, first motion, recorder and startup target first.
        self.trace.start(self)

    def execute(self):
        info = self.archive.run['perfetto'][self.name]
        self.trace = Trace(self.device, self.archive.private, self.name, info)
        if self.name == 'TS':
            self.row['expected'] = 5
        try:
            super().execute()
        finally:
            self.trace.finish()
            self.archive.save()
        if info.get('cleanupPending') or not info.get('savedLocally'):
            raise Stop(info.get('issue', 'Trace cleanup could not be verified.'))
        if info['status'] != 'CAPTURED':
            print('  Playback saved. Trace incomplete. Remaining stages can still run.', flush=True)


class Diagnostic:
    """Dedicated allowlist for sharing. Never scan the trace folder or touch Resume."""
    def __init__(self, root, device, guide_only=False):
        name = 'Couchside-Trace-' + datetime.now().strftime('%Y%m%d-%H%M%S-%f')
        self.path = root / 'Results' / (name + '.zip')
        self.path.parent.mkdir(exist_ok=True)
        self.private = root / 'Private Traces' / name
        self.private.mkdir(parents=True)
        self.docs = {}
        stages = ['Guide'] if guide_only else ['TS', 'Guide']
        self.run = dict(version=results.VERSION, mode='Perfetto diagnostic R3', hours=0,
                        plan=[results.FOCUS, *stages], sdk=int(device.sdk), status='PARTIAL',
                        apkSha256=device.build['apk'], source=device.build['source'], last='Setup', stages={},
                        perfetto={name: dict(status='NOT RUN') for name in stages})

    def save(self):
        r = self.run
        analyses = {name: results.analyze(row, self.docs.get(name)) for name, row in r['stages'].items()}
        text = results.summary(r, analyses).replace(
            'Each stage uses a fresh playback session. Resume restarts the interrupted stage.',
            'Diagnostic only. Tracing adds overhead. Run Trace Shield.cmd again for a fresh test.')
        if 'Guide' in analyses:
            intervals = guide_intervals(r['stages']['Guide']['samples'])
            if intervals:
                r['guideIntervals'] = intervals
                text += '\nGUIDE INTERVALS   /   Janky UI frames per interval and decoder progress\n'
                for entry in intervals:
                    ui = (f"{entry['ui_janky_frames']}/{entry['ui_frames']}"
                          if 'ui_janky_frames' in entry and 'ui_frames' in entry else 'unavailable')
                    text += (f"{entry['label']}    UI {ui}    "
                             f"Decoded frames {entry.get('decoderFrames', 'unavailable')}\n")
                text += 'These intervals partition the Guide total. Do not add them to the total.\n'
        text += '\nPERFETTO   /   Private system traces excluded from this ZIP\n'
        for name, info in r['perfetto'].items():
            text += name + '    ' + info['status'] + '\n'
            if 'stopState' in info:
                text += (f"Stop {info['stopState']}    Exit codes {info['stopCodes']}    "
                         f"Session checks {info.get('sessionChecks', [])}    "
                         f"Device bytes {info.get('deviceBytes', 'unknown')} of {info['limitBytes']}    "
                         f"Host window {info.get('hostWindowMs', 'unknown')} ms\n")
            if 'mainThreadRuns' in info:
                text += (f"Scheduling span {info['schedSpanMs']} ms    Suite main thread runs {info['mainThreadRuns']}"
                         f"    Lost event bundles {info['lostEventBundles']}\n"
                         f"Compact bundles {info['compactBundles']}    "
                         f"Span shortfall {info['missingSpanMs']} ms\n")
                if 'wakeSamples' not in info:
                    text += 'Main thread wake delay unavailable. No reliable sample.\n'
            if 'wakeSamples' in info:
                text += (f"Main thread wake to run    {info['wakeSamples']} samples    "
                         f"p95 {info['wakeToRunP95Ms']} ms    max {info['wakeToRunMaxMs']} ms\n")
            if info.get('issue'):
                text += info['issue'] + '\n'
            if info.get('cleanupPending'):
                text += 'Device cleanup unconfirmed. A private file may remain on the TV.\n'
        text += 'Wake to run measures CPU scheduling delay. It does not measure video latency.\n'
        tmp = self.path.with_suffix('.tmp')
        with ZipFile(tmp, 'w', ZIP_DEFLATED) as out:
            out.writestr('Summary.txt', text)
            results.write_json(out, 'run', r)
            results.write_json(out, 'Perfetto', r['perfetto'])
            results.write_json(out, 'analysis', analyses)
            results.write_json(out, 'Focus', {k: v['focus'] for k, v in r['stages'].items() if v.get('focus')})
            out.writestr('Selections.csv', results.selection_csv(self.docs))
            for name, doc in self.docs.items():
                results.write_json(out, name + '/playback-baseline', doc)
        os.replace(tmp, self.path)
        return text


def run(device, root, guide_only=False):
    feeds.check_cards(root)
    device.prepare(root)
    archive = Diagnostic(root, device, guide_only)
    record = archive.run
    print('Results /', archive.path.name, flush=True)
    archive.save()
    try:
        if device.sdk != '30' or not device.shell('command -v perfetto', optional=True):
            raise Stop('Trace Shield requires Android 11 with Perfetto available. Ordinary benchmarks remain available.')
        check_storage(device, root, len(record['perfetto']))
        with awake(), feeds.serve(root / 'cards') as lab, device.tunnel():
            for i, name in enumerate(record['plan'], 1):
                print(f"\n[{i}/{len(record['plan'])}] {name}   Verifying player...", flush=True)
                cls = Phase if name == results.FOCUS else TracePhase
                phase = cls(device, lab, archive, name)
                phase.execute()
                if name == results.FOCUS and phase.row['status'] != 'COLLECTED':
                    raise Stop('Startup needs review. Tracing skipped.')
            traces = record['perfetto'].values()
            if any(t['status'] != 'CAPTURED' for t in traces):
                record['issue'] = 'Playback stages completed. At least one system trace was incomplete.'
            elif (any(r['status'] != 'COLLECTED' for r in record['stages'].values())
                  or any(t['stopState'] != 'confirmed' for t in traces)):
                record['status'] = 'REVIEW'
            else:
                record['status'] = 'COLLECTED'
    except (KeyboardInterrupt, EOFError):
        record['issue'] = 'Stopped by operator. Earlier checkpoints retained.'
    except Stop as reason:
        record['issue'] = str(reason)
    except OSError:
        record['issue'] = 'File or server error. Check free space and close any open results.'
    finally:
        print(archive.save())
        print('Share only the results ZIP. Keep Private Traces on this PC.\n', archive.path)
    return archive


def main():
    print(f"""Couchside Labs IPTV / Perfetto R3 for Suite {results.VERSION} / About 2-3 minutes
One USB Shield TV Pro on Android 11. Close other tests. Leave the remote idle.
Verifies or installs the isolated suite and checks focus before tracing.
TRACE   Five fast TS switches, then Guide paging, search and live return.
GUIDE   Just Guide paging, search and return with live playback.
Private trace limit 128 MiB each. The runner checks PC and Shield storage.
System traces can contain other apps' names. Keep Private Traces local.
No automatic uploads or system keys. Ctrl+C stops and saves partial results.""")
    try:
        choice = input('Type TRACE or GUIDE to continue > ').strip().upper()
        if choice not in ('TRACE', 'GUIDE'):
            return 0
        archive = run(Lab.windows(), ROOT, guide_only=choice == 'GUIDE')
        if sys.platform == 'win32':
            try:
                os.startfile(str(archive.path.parent))
            except OSError:
                print('Open the Results folder manually.')
        return 1 if archive.run['status'] == 'PARTIAL' else 0
    except (KeyboardInterrupt, EOFError):
        print('Stopped. Keep completed checkpoints.')
    except Stop as reason:
        print(reason)
    except (OSError, ValueError, KeyError):
        print('Check free space and extract the complete kit to a new folder.')
    finally:
        print('Turn off USB debugging if you enabled it for this test.')
    return 1


if __name__ == '__main__':
    sys.exit(main())
