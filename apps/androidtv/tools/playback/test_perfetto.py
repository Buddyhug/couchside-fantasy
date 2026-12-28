"""Perfetto protocol, privacy and whole-run simulations. No physical ADB."""
from contextlib import nullcontext
import json
from pathlib import Path
import tempfile
import time
from types import SimpleNamespace
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from bench2 import trace_data, tracing
from suite.device import Stop
from test_bench2 import Model
from test_suite import Clock, SimulatedLab


def number(n):
    return bytes([n]) if n < 128 else bytes([(n & 127) | 128]) + number(n >> 7)


def field(tag, value):
    if isinstance(value, int):
        return number(tag * 8) + number(value)
    return number(tag * 8 + 2) + number(len(value)) + value


def capture(span=45, pid=71, loss=False):
    def event(time_ns, waking=False):
        thread = field(1, b'private-thread-name') + field(2 if waking else 6, pid)
        return field(2, field(1, time_ns) + field(20 if waking else 4, thread))
    # A wake on one CPU arrives later in the file than the run on another.
    bundle = event(100) + event(3_000_000) + event(span * 10**9)
    if loss:
        bundle += field(3, 1)
    return field(1, field(1, bundle)) + field(1, field(1, event(500_000, True)))


class TraceFormat(unittest.TestCase):
    def test_cross_cpu_and_loss(self):
        info = trace_data.inspect(capture(), 71)
        self.assertEqual(info['wakeToRunP95Ms'], 2.5)
        self.assertEqual(info['mainThreadRuns'], 3)
        self.assertEqual(info['schedSpanMs'], 45000)
        self.assertNotIn('wakeToRunP95Ms', trace_data.inspect(capture(loss=True), 71))

    def test_reject_empty_malformed_wrong_process_and_non_ftrace(self):
        for data in [b'', b'\x80' * 12, b'\x00', capture()[:-1], capture(pid=73), field(1, field(8, 4))]:
            with self.assertRaises(ValueError):
                trace_data.inspect(data, 71)

    def test_compact_scheduler_delta_clocks_and_mixed_bundles(self):
        def packed(key, *values):
            return field(key, b''.join(number(n) for n in values))
        switches = packed(1, 200, 5000000, 1000000) + packed(3, 12, 71, 3)
        wakes = packed(7, 200, 2000000) + packed(8, 25, 71)
        packet = field(1, field(1, field(4, switches + wakes)))
        info = trace_data.inspect(packet, 71)
        self.assertEqual(info['mainThreadRuns'], 1)
        self.assertEqual(info['compactBundles'], 1)
        self.assertEqual(info['wakeToRunMaxMs'], 3)
        self.assertEqual(info['schedSpanMs'], 6)
        self.assertEqual(trace_data.inspect(packet + capture(), 71)['mainThreadRuns'], 4)
        with self.assertRaises(ValueError):
            trace_data.inspect(field(1, field(1, field(4, switches + packed(7, 1000)))), 71)

    def test_r2_shield_trace_limit_and_coverage_shortfalls(self):
        # Numeric observations only. No user traces, device names or PIDs.
        for size, span, window, gap in [(33538353, 27843, 36333, 8490),
                                        (33548548, 28957, 48210, 19253)]:
            row = dict(deviceBytes=size, limitBytes=32 * tracing.MIB, schedSpanMs=span,
                       hostWindowMs=window, lostEventBundles=0)
            self.assertIn('file size limit', tracing.coverage_issue(row))
            self.assertEqual(row['missingSpanMs'], gap)
            row['limitBytes'] = trace_data.MAX_BYTES
            self.assertNotIn('limit', tracing.coverage_issue(row))
            self.assertLess(size * 90000 / span, trace_data.MAX_BYTES)
            row.update(schedSpanMs=window, deviceBytes=round(size * window / span))
            self.assertIsNone(tracing.coverage_issue(row))

    def test_mapped_trace_exceeds_r2_limit_and_releases_file_on_parser_error(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / 'private.trace'
            with path.open('wb') as f:
                # TracePacket with a large unknown field, then real scheduling messages.
                length = 33 * tracing.MIB
                prefix = number((99 << 3) | 2) + number(length)
                f.write(number(10) + number(length + len(prefix)) + prefix)
                f.seek(length, 1)
                f.write(capture())
            self.assertEqual(trace_data.inspect_file(path, 71)['bytes'], path.stat().st_size)
            with self.assertRaises(ValueError):
                trace_data.inspect_file(path, 72)
            path.write_bytes(capture()[:-1])
            with self.assertRaises(ValueError):
                trace_data.inspect_file(path, 71)
            path.unlink()

    def test_guide_intervals_do_not_overcount_and_reject_resets(self):
        rows = [dict(stage=stage, atMs=i * 1000, ui_frames=rendered, ui_janky_frames=jank, decoderFrames=i*20)
                for i, (stage, rendered, jank) in enumerate(zip(
                    ['Guide'] + ['Guide paging'] * 4 + ['Search', 'Guide'],
                    [547, 563, 575, 582, 588, 763, 788], [170, 183, 192, 198, 203, 219, 221], strict=True))]
        intervals = tracing.guide_intervals(rows)
        self.assertEqual([i['ui_janky_frames'] for i in intervals], [13, 9, 6, 5, 16, 2])
        self.assertEqual(sum(i['ui_frames'] for i in intervals), 241)
        self.assertEqual(sum(i['ui_janky_frames'] for i in intervals), 51)
        self.assertEqual(sum(i['decoderFrames'] for i in intervals), 120)
        self.assertFalse(tracing.guide_intervals(rows[:-1]))
        rows[-1].update(ui_frames=0, ui_janky_frames=0, decoderFrames=None)
        self.assertNotIn('ui_frames', tracing.guide_intervals(rows)[-1])
        self.assertNotIn('decoderFrames', tracing.guide_intervals(rows)[-1])

    def test_consent_precedes_adb(self):
        with patch('builtins.input', return_value='RUN'), patch.object(tracing.Lab, 'windows') as adb:
            self.assertEqual(tracing.main(), 0)
            adb.assert_not_called()


class Host(Model):
    def __init__(self, lab):
        super().__init__(lab)
        self.foreground = SimpleNamespace(pid='71')
        self.calls = []
        self.error = None
        self.raw = capture()
        self.next_raw = None
        self.codes = []
        self.sizes = []
        self.statfs = ''
        self.disk = '/dev/block/fake 5212401 2000000 3212401 38% /data'

    def guard(self):
        if self.error == 'focus':
            raise Stop('Focus lost')

    def shell(self, *args, **kwargs):
        self.calls.append(args)
        if self.error and self.error in ' '.join(args):
            raise Stop('USB interrupted')
        if args[-1] == '>/dev/null 2>&1; echo $?':
            return self.codes.pop(0) if self.codes else '0'
        if args == ('stat', '-f', '-c', '%a:%s', tracing.TRACE_FOLDER):
            return self.statfs
        if args == ('df', '-k', tracing.TRACE_FOLDER):
            return self.disk
        if args[0] == 'stat':
            return str(self.sizes.pop(0) if self.sizes else len(self.raw))
        return 'perfetto' if args[0] == 'command -v perfetto' else ''

    def call(self, verb, source, dest, **kwargs):
        self.calls.append((verb, source))
        if self.error == verb:
            raise Stop('USB interrupted')
        Path(dest).write_bytes(self.raw)
        if self.next_raw:
            self.raw, self.next_raw = self.next_raw, None
            self.sizes = [Path(dest).stat().st_size]


class DiagnosticTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.lab = SimulatedLab()
        self.device = Host(self.lab)
        clock = Clock()
        self.pc = SimpleNamespace(free=512 * tracing.MIB)
        for ctx in [patch('bench2.tracing.shutil.disk_usage', return_value=self.pc),
                    patch('time.sleep', clock.sleep), patch('time.monotonic', clock.monotonic),
                    patch('builtins.print'), patch('suite.feeds.check_cards'),
                    patch('fixture.guide_catalog', return_value=()), patch('bench2.tracing.awake', nullcontext),
                    patch('suite.feeds.serve', return_value=nullcontext(self.lab))]:
            ctx.start()
            self.addCleanup(ctx.stop)

    def collect(self, guide_only=False):
        archive = tracing.run(self.device, self.root, guide_only)
        self.assertFalse(self.device.keys)
        with ZipFile(archive.path) as z:
            self.assertIsNone(z.testzip())
            data = b''.join(z.read(n) for n in z.namelist())
            for secret in (b'private-thread-name', b'/data/misc/', self.device.serial.encode()):
                self.assertNotIn(secret, data)
            self.assertFalse(any(n.endswith('.perfetto-trace') for n in z.namelist()))
            self.assertEqual(json.loads(z.read('Perfetto.json')), archive.run['perfetto'])
            self.assertNotIn('Resume', z.read('Summary.txt').decode())
            self.assertEqual(json.loads(z.read('run.json')), archive.run)
        return archive

    def test_ts_guide_separate_keys_and_private_files(self):
        pointer = self.root / 'Results' / 'last-partial.local'
        pointer.parent.mkdir()
        pointer.write_bytes(b'untouched')
        archive = self.collect()
        self.assertEqual(archive.run['status'], 'COLLECTED', archive.run.get('issue'))
        self.assertEqual(self.device.modes, ['tsref', 'ts', 'guide'])
        self.assertEqual(len(archive.run['stages']['TS']['commands']), 5)
        self.assertEqual(archive.run['stages']['Guide']['checks']['pageMoves'], 24)
        self.assertEqual(pointer.read_bytes(), b'untouched')
        starts = [args[0] for args in self.device.calls if '--detach=' in args[0]]
        self.assertEqual(len(set(starts)), 2)
        for start in starts:
            key = start.split('--detach=')[1]
            self.assertRegex(key, r'^couchside-[0-9a-f]{24}$')
            self.assertIn('duration_ms: 90000', start)
            self.assertIn('max_file_size_bytes: 134217728', start)
            self.assertNotIn('logcat', start)
            self.assertIn('compact_sched { enabled: true }', start)
            self.assertIn(('perfetto', '--attach=' + key, '--stop'), [args[:3] for args in self.device.calls])
            self.assertIn(('rm', '-f', '/data/misc/perfetto-traces/' + key + '.perfetto-trace'), self.device.calls)
        for stage in ['TS', 'Guide']:
            self.assertEqual((archive.private / (stage + '.perfetto-trace')).read_bytes(), self.device.raw)
            self.assertEqual(archive.run['perfetto'][stage]['status'], 'CAPTURED')

    def test_failure_blocks_actions_and_still_cleans_up(self):
        self.device.error = '--is_detached='
        archive = self.collect()
        self.assertEqual(archive.run['status'], 'PARTIAL')
        self.assertEqual(self.device.modes, ['tsref', 'ts'])
        self.assertEqual(self.device.calls[-1][0], 'rm')
        self.assertEqual(archive.run['stages']['TS']['commands'], [])

    def test_no_trace_when_focus_guard_fails(self):
        self.device.error = 'focus'
        self.assertEqual(self.collect().run['status'], 'PARTIAL')
        self.assertEqual(self.device.calls, [('command -v perfetto',),
                                             ('stat', '-f', '-c', '%a:%s', tracing.TRACE_FOLDER),
                                             ('df', '-k', tracing.TRACE_FOLDER)])

    def test_usb_disconnect_retains_prior_selection_checkpoint(self):
        self.device.fail = ('ts', 3)
        self.device.codes = ['1', '1']
        archive = self.collect()
        self.assertEqual(archive.run['status'], 'PARTIAL')
        self.assertEqual(archive.run['issue'], 'Interrupted USB')
        self.assertEqual(archive.run['perfetto']['TS']['status'], 'PARTIAL')
        self.assertEqual(len(archive.docs['TS']['report']['samples']), 3)
        self.assertTrue(archive.run['perfetto']['TS']['cleanupPending'])
        self.assertNotIn('rm', [args[0] for args in self.device.calls])

    def test_ctrl_c_stops_scoped_session(self):
        with patch.object(tracing.TracePhase, 'switches', side_effect=KeyboardInterrupt):
            archive = self.collect()
        self.assertEqual(archive.run['status'], 'PARTIAL')
        self.assertIn('operator', archive.run['issue'])
        self.assertTrue(any('--stop' in call for call in self.device.calls))
        self.assertEqual(self.device.calls[-1][0], 'rm')

    def test_pull_failure_does_not_lose_player_results(self):
        self.device.error = 'pull'
        archive = self.collect()
        self.assertEqual(archive.run['status'], 'PARTIAL')
        self.assertEqual(archive.run['stages']['TS']['status'], 'COLLECTED')
        self.assertNotIn('rm', [args[0] for args in self.device.calls])
        self.assertTrue(archive.run['perfetto']['TS']['cleanupPending'])
        self.assertFalse(list(archive.private.iterdir()))

    def test_bad_trace_does_not_count_as_success(self):
        for raw in [b'', capture()[:-1], capture(span=1), capture(loss=True)]:
            self.device.raw = raw
            time.sleep(.01)
            archive = self.collect()
            self.assertEqual(archive.run['status'], 'PARTIAL')
            self.assertEqual('Guide' in archive.run['stages'], bool(raw))

    def test_early_close_salvages_trace_and_keeps_guide(self):
        self.device.codes = ['2', '2', '0']
        archive = self.collect()
        ts = archive.run['perfetto']['TS']
        self.assertEqual(archive.run['status'], 'REVIEW')
        self.assertEqual(ts['stopState'], 'unavailable')
        self.assertEqual(ts['stopCodes'], [2])
        self.assertEqual(ts['sessionChecks'], [2])
        self.assertEqual(ts['deviceBytes'], len(self.device.raw))
        self.assertEqual(ts['status'], 'CAPTURED')
        self.assertEqual(archive.run['perfetto']['Guide']['status'], 'CAPTURED')
        self.assertEqual((archive.private / 'TS.perfetto-trace').read_bytes(), self.device.raw)
        ops = [args[0] for args in self.device.calls]
        self.assertLess(ops.index('pull'), ops.index('rm'))

    def test_active_session_retries_once_using_same_key(self):
        self.device.codes = ['1', '0', '0', '0']
        run = self.collect().run
        self.assertEqual(run['status'], 'REVIEW')
        self.assertEqual(run['perfetto']['TS']['stopCodes'], [1, 0])
        self.assertEqual(run['perfetto']['TS']['stopState'], 'retried')
        stops = [a for a in self.device.calls if '--stop' in a]
        self.assertEqual(len(stops), 3)
        self.assertEqual(stops[0], stops[1])
        self.assertNotEqual(stops[0], stops[2])

    def test_unknown_session_or_lost_adb_does_not_pull_or_unlink(self):
        for codes in [['1', '0', '1', '0'], ['1', '1'], ['unknown', 'unknown']]:
            self.device.calls.clear()
            self.device.codes = codes
            run = self.collect().run
            self.assertEqual(run['status'], 'PARTIAL')
            self.assertTrue(run['perfetto']['TS']['cleanupPending'])
            self.assertFalse(any(a[0] in ('pull', 'rm') for a in self.device.calls))
            self.assertNotIn('Guide', run['stages'])

    def test_changing_file_is_never_removed(self):
        self.device.codes = ['2', '2']
        self.device.sizes = [1024, 2048]
        run = self.collect().run
        self.assertIn('changing', run['issue'])
        self.assertFalse(any(a[0] in ('pull', 'rm') for a in self.device.calls))
        self.assertEqual(run['status'], 'PARTIAL')

    def test_guide_option_gates_on_focus_and_never_switches(self):
        archive = self.collect(guide_only=True)
        self.assertEqual(archive.run['status'], 'COLLECTED')
        self.assertEqual(self.device.modes, ['tsref', 'guide'])
        self.assertEqual(list(archive.run['perfetto']), ['Guide'])
        self.assertEqual(archive.run['stages']['Guide']['checks']['pageMoves'], 24)
        self.assertEqual(len(list(archive.private.iterdir())), 1)

    def test_remote_copy_retained_if_transfer_wrong_length(self):
        self.device.sizes = [len(self.device.raw) + 1]
        archive = self.collect()
        self.assertEqual(archive.run['status'], 'PARTIAL')
        self.assertNotIn('rm', [args[0] for args in self.device.calls])
        self.assertFalse(list(archive.private.iterdir()))

    def test_closed_short_trace_does_not_prevent_next_independent_stage(self):
        self.device.codes = ['2', '2', '0']
        self.device.raw = capture(span=10)
        self.device.next_raw = capture(span=45)
        archive = self.collect()
        self.assertEqual(archive.run['status'], 'PARTIAL')
        self.assertEqual(archive.run['perfetto']['TS']['status'], 'PARTIAL')
        self.assertEqual(archive.run['perfetto']['Guide']['status'], 'CAPTURED')
        self.assertEqual(archive.run['stages']['Guide']['checks']['pageMoves'], 24)

    def test_file_system_blocks_and_android_alternate_mount(self):
        self.device.statfs = '65536:4096'
        self.assertEqual(tracing.trace_free_bytes(self.device), 256 * tracing.MIB)
        self.device.statfs = '0:4096'
        self.assertEqual(tracing.trace_free_bytes(self.device), 0)
        self.device.statfs = '123:0'
        self.device.disk = 'Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-8 1200000 900000 300000 75% /data/user/0'
        self.assertEqual(tracing.trace_free_bytes(self.device), 300000 * 1024)
        self.assertEqual(self.collect().run['status'], 'COLLECTED')

    def test_low_space_or_unavailable_measurement_never_starts_player(self):
        self.pc.free = 287 * tracing.MIB
        self.assertIn('PC storage', self.collect().run['issue'])
        self.pc.free = 288 * tracing.MIB
        self.device.disk = '/dev/dm-x 800000 700000 100000 88% /data'
        self.assertIn('Shield storage', self.collect().run['issue'])
        self.device.disk = 'unrecognized'
        self.assertIn('verify available', self.collect().run['issue'])
        self.assertFalse(self.device.modes)

    def test_guide_only_accounts_for_one_local_trace(self):
        self.pc.free = 160 * tracing.MIB
        run = self.collect(guide_only=True).run
        self.assertEqual(run['status'], 'COLLECTED')
        self.assertEqual(run['perfetto']['Guide']['limitBytes'], 134217728)
        self.assertEqual(len(run['guideIntervals']), 6)

    def test_unsupported_system(self):
        self.device.sdk = '28'
        self.assertEqual(self.collect().run['status'], 'PARTIAL')
        self.assertFalse(self.device.modes)
        self.assertFalse(self.device.calls)


if __name__ == '__main__':
    unittest.main()
