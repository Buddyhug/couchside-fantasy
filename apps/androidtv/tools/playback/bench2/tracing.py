"""Opt-in, USB-only Perfetto diagnostic for the matched 2.1.1 player."""
from datetime import datetime
import os
from pathlib import Path
import secrets
import shlex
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
    compact_sched { enabled: false }
  }
} }
data_sources { config {
  name: "linux.process_stats"
  process_stats_config { scan_all_processes_on_start: true }
} }
write_into_file: true
file_write_period_ms: 2000
""" + f"duration_ms: {SECONDS*1000}\nmax_file_size_bytes: {trace_data.MAX_BYTES}\n"


class Trace:
    def __init__(self, device, folder, name, info):
        self.device, self.info = device, info
        self.key = 'couchside-' + secrets.token_hex(12)
        self.remote = '/data/misc/perfetto-traces/' + self.key + '.perfetto-trace'
        self.path = folder / (name + '.perfetto-trace')
        self.attempted = False
        self.started = None

    def start(self, phase):
        self.device.guard()
        self.pid = int(self.device.foreground.pid)
        self.info['status'] = 'STARTING'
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

    def finish(self):
        """Finalize this key only. Never mask an earlier focus or playback error."""
        if not self.attempted:
            return
        info = self.info
        confirmed = info['status'] == 'RECORDING'
        info['status'] = 'PARTIAL'
        if confirmed:
            info['hostWindowMs'] = round(1000 * (time.monotonic() - self.started))
        tmp = self.path.with_suffix('.part')
        try:
            try:
                self.device.shell('perfetto', '--attach=' + self.key, '--stop', timeout=15)
            except Stop:
                info['issue'] = 'Trace stop unconfirmed. USB may have disconnected or a trace limit was reached.'
                return
            if not confirmed:
                info['issue'] = 'Perfetto startup was interrupted or unconfirmed.'
                return
            size = self.device.shell('stat', '-c', '%s', self.remote, timeout=6)
            if not size.isdecimal() or not 0 < int(size) <= trace_data.MAX_BYTES:
                info['issue'] = 'Trace file empty or outside the size limit.'
                return
            print('  Saving and checking the private trace on this PC...', flush=True)
            self.device.call('pull', self.remote, str(tmp), timeout=60)
            if tmp.stat().st_size != int(size):
                info['issue'] = 'Trace transfer incomplete.'
                return
            tmp.replace(self.path)
            info.update(trace_data.inspect(self.path.read_bytes(), self.pid))
            if info['schedSpanMs'] + 1500 < info['hostWindowMs']:
                info['issue'] = 'Scheduling data did not cover the full capture window.'
            elif info['lostEventBundles']:
                info['issue'] = 'Android reported lost scheduling events.'
            elif info['hostWindowMs'] >= SECONDS * 1000:
                info['issue'] = 'Trace reached its time limit.'
            else:
                info['status'] = 'CAPTURED'
        except (ValueError, TypeError):
            info['issue'] = 'Could not verify scheduling data for the suite main thread.'
        except (Stop, OSError):
            info['issue'] = 'Trace transfer failed. Check the USB cable and available disk space.'
        finally:
            try:
                self.device.shell('rm', '-f', self.remote, timeout=6)
            except (Stop, OSError):
                info['cleanupPending'] = True
                print('  USB cleanup unconfirmed. The trace expires in at most 90 seconds.')
                print('  A private trace file may remain on the TV at', self.remote)
            tmp.unlink(missing_ok=True)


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
        if info['status'] != 'CAPTURED' or info.get('cleanupPending'):
            raise Stop(info.get('issue', 'Trace cleanup could not be verified.'))


class Diagnostic:
    """Dedicated allowlist for sharing. Never scan the trace folder or touch Resume."""
    def __init__(self, root, device):
        name = 'Couchside-Trace-' + datetime.now().strftime('%Y%m%d-%H%M%S-%f')
        self.path = root / 'Results' / (name + '.zip')
        self.path.parent.mkdir(exist_ok=True)
        self.private = root / 'Private Traces' / name
        self.private.mkdir(parents=True)
        self.docs = {}
        self.run = dict(version=results.VERSION, mode='Perfetto diagnostic', hours=0,
                        plan=[results.FOCUS, 'TS', 'Guide'], sdk=int(device.sdk), status='PARTIAL',
                        apkSha256=device.build['apk'], source=device.build['source'], last='Setup', stages={},
                        perfetto={name: dict(status='NOT RUN') for name in ('TS', 'Guide')})

    def save(self):
        r = self.run
        analyses = {name: results.analyze(row, self.docs.get(name)) for name, row in r['stages'].items()}
        text = results.summary(r, analyses).replace(
            'Each stage uses a fresh playback session. Resume restarts the interrupted stage.',
            'Diagnostic only. Tracing adds overhead. Run Trace Shield.cmd again for a fresh test.')
        text += '\nPERFETTO   /   Private system traces excluded from this ZIP\n'
        for name, info in r['perfetto'].items():
            text += name + '    ' + info['status'] + '\n'
            if 'mainThreadRuns' in info:
                text += (f"Scheduling span {info['schedSpanMs']} ms    Suite main thread runs {info['mainThreadRuns']}"
                         f"    Lost event bundles {info['lostEventBundles']}\n")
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


def run(device, root):
    feeds.check_cards(root)
    device.prepare(root)
    archive = Diagnostic(root, device)
    record = archive.run
    print('Results /', archive.path.name, flush=True)
    archive.save()
    try:
        if device.sdk != '30' or not device.shell('command -v perfetto', optional=True):
            raise Stop('Trace Shield requires Android 11 with Perfetto available. Ordinary benchmarks remain available.')
        with awake(), feeds.serve(root / 'cards') as lab, device.tunnel():
            for i, name in enumerate(record['plan'], 1):
                print(f'\n[{i}/3] {name}   Verifying player...', flush=True)
                cls = Phase if name == results.FOCUS else TracePhase
                phase = cls(device, lab, archive, name)
                phase.execute()
                if name == results.FOCUS and phase.row['status'] != 'COLLECTED':
                    raise Stop('Startup needs review. Both recordings skipped.')
            record['status'] = 'REVIEW' if any(r['status'] != 'COLLECTED' for r in record['stages'].values()) else 'COLLECTED'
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
    print(f"""Couchside Labs IPTV / Perfetto for Suite {results.VERSION} / About 2-3 minutes
One USB Shield TV Pro on Android 11. Close other tests. Leave the remote idle.
Verifies or installs the isolated suite. Checks focus, then traces five fast
TS switches and Guide paging, search and return during playback.
System traces can contain other apps' names. Keep Private Traces local.
No automatic uploads or system keys. Ctrl+C stops and saves partial results.""")
    try:
        if input('Type TRACE to continue > ').strip().upper() != 'TRACE':
            return 0
        archive = run(Lab.windows(), ROOT)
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
