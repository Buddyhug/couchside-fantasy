"""No physical devices. Exercise the USB policy, recorded outcomes and unshortened mode schedules."""
import contextlib
import io
import json
from pathlib import Path
from types import SimpleNamespace
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from urllib.error import HTTPError
from urllib.request import build_opener, ProxyHandler
from zipfile import ZipFile

from pack_suite import LAUNCH, add_suite
import verify
from suite import device, feeds, report, runner

ACTIVE = 'mResumedActivity: ActivityRecord{a u0 ' + device.ACTIVITY + ' t5}'
FOCUS = 'mCurrentFocus=Window{b u0 ' + device.ACTIVITY + '}'


class PackageTest(unittest.TestCase):
    def test_combined_runner_identifies_only_its_own_apk(self):
        digest = 'a' * 64
        meta = {'package': device.PKG, 'files': {
            'I/Couchside-Labs-IPTV-I.apk': {'sha256': digest},
            'cards/blue.ts': {'sha256': 'b' * 64},
        }}
        with tempfile.TemporaryDirectory() as folder:
            archive = Path(folder) / 'combined.zip'
            with ZipFile(archive, 'w') as out:
                with self.assertRaises(ValueError):
                    add_suite(out, meta, 'I', device.APK, 'abcdef0', 'BENCHMARKS.txt')
                add_suite(out, meta, 'I', digest, 'abcdef0', 'BENCHMARKS.txt')
            with ZipFile(archive) as kit:
                self.assertIn(b'-m suite.runner', kit.read(LAUNCH))
                self.assertEqual(json.loads(kit.read('cards.json')), {'blue.ts': 'b' * 64})
                kit.extractall(folder)
            # Import the extracted modules in a fresh process so they cannot use the H constants here.
            probe = """
from pathlib import Path
from suite import device, report, runner
result = report.Results(Path.cwd(), 'Quick', 0, '30')
assert runner.BUILD == result.run['build'] == 'I'
assert device.APK == result.run['apkSha256'] == 'a' * 64
assert result.run['source'] == 'abcdef0'
assert result.path.name.startswith('Couchside-I-Quick-')
result.save()
"""
            subprocess.run([sys.executable, '-B', '-c', probe], cwd=folder, check=True, timeout=15)


class DeviceTest(unittest.TestCase):
    def test_exact_identity(self):
        self.assertTrue(device.focused(ACTIVE, FOCUS))
        for bad in ('com.buddyhug.couchside/.MainActivity', device.ACTIVITY + '.test',
                    'other.' + device.ACTIVITY, device.PKG + '/.OtherActivity'):
            self.assertFalse(device.focused(ACTIVE.replace(device.ACTIVITY, bad), FOCUS))
            self.assertFalse(device.focused(ACTIVE, FOCUS.replace(device.ACTIVITY, bad)))
        self.assertFalse(device.focused(ACTIVE, 'mCurrentFocus=null'))
        self.assertFalse(device.focused(ACTIVE + '\nmResumedActivity: other/.App', FOCUS))

    def test_bad_apk_device_and_sdk_are_rejected(self):
        ok = ['usb-unit', 'device', 'NVIDIA', 'mdarcy', 'SHIELD Android TV', '30',
              'package:/data/app/~~folder/bench-xyz/base.apk', device.APK + '  base.apk']
        for i, value in [(0, 'unknown'), (0, '100.100.100.100:5555'), (3, 'other'), (5, '33'),
                         (6, 'package:/tmp/other.apk'), (7, '0' * 64), (1, 'offline')]:
            usb = device.Shield('adb')
            steps = ok.copy()
            steps[i] = value
            usb.call = Mock(side_effect=steps)
            with self.assertRaises(device.Stop):
                usb.connect()
        usb = device.Shield('adb')
        usb.call = Mock(side_effect=ok)
        usb.connect()
        self.assertEqual(usb.serial, 'usb-unit')

    def test_every_press_rechecks_foreground_and_process(self):
        for pid, focus in [('123', 'mCurrentFocus=null'), ('456', FOCUS)]:
            usb = device.Shield('adb')
            usb.call = Mock(side_effect=['123', ACTIVE, FOCUS, '', pid, ACTIVE, focus])
            usb.press('up')
            with self.assertRaises(device.Stop):
                usb.press('down')
            self.assertEqual([c.args for c in usb.call.call_args_list if 'input' in c.args],
                             [('shell', 'input', 'keyevent', '19')])
            with self.assertRaises(KeyError):
                usb.press('home')

    def test_search_requires_focus_and_fixed_target(self):
        usb = device.Shield('adb')
        usb.call = Mock(side_effect=['123', ACTIVE, FOCUS, '', '123', ACTIVE, 'mCurrentFocus=null'])
        usb.search_guide()
        self.assertIn(device.ACTIVITY, usb.call.call_args.args)
        self.assertIn("'Orbit 0001'", usb.call.call_args.args)
        with self.assertRaises(device.Stop):
            usb.search_guide()

    def test_reverse_owned_only(self):
        usb = device.Shield('adb')
        usb.call = Mock(side_effect=device.Stop('busy'))
        with self.assertRaises(device.Stop), usb.tunnel():
            self.fail()
        self.assertEqual(usb.call.call_count, 1)
        self.assertIn('--no-rebind', usb.call.call_args.args)
        usb.call = Mock()
        with self.assertRaises(KeyboardInterrupt), usb.tunnel():
            raise KeyboardInterrupt
        self.assertEqual(usb.call.call_args.args, ('reverse', '--remove', device.PORT))

    def test_adb_binding_and_scrubbed_environment(self):
        usb = device.Shield('adb')
        with patch('subprocess.run', return_value=SimpleNamespace(stdout=b'ok', returncode=0)) as call, \
                patch.dict(device.os.environ, {'ADB_SERVER_SOCKET': 'sentinel'}):
            usb.call('get-serialno')
            self.assertEqual(call.call_args.args[0][1], '-d')
            usb.serial = 'unit'
            usb.call('get-state')
            self.assertEqual(call.call_args.args[0], ['adb', '-s', 'unit', 'get-state'])
            self.assertNotIn('ADB_SERVER_SOCKET', call.call_args.kwargs['env'])

    def test_cpu_parser_and_missing_values(self):
        self.assertEqual(device.cpu_percent('  7.3% 876/' + device.PKG + ': 4.1% user'), 7.3)
        self.assertIsNone(device.cpu_percent('  10% 123/' + device.PKG + '.test: other'))


class FeedTest(unittest.TestCase):
    def test_local_http_routes_and_faults(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            for name in ('us', 'ca'):
                for i in ['', *range(8)]:
                    (root / f'{name}{i}.ts').write_bytes(b'G' * 188)
            with feeds.serve(root, 0) as lab:
                base = 'http://127.0.0.1:' + str(lab.server_port)
                def fetch(path):
                    with build_opener(ProxyHandler({})).open(base + path, timeout=3) as r:
                        return r.read()
                playlist = fetch('/bench.m3u').decode().splitlines()
                self.assertEqual(playlist[2::2], [base + '/bench/' + key for key in
                                                 ['a.m3u8', 'b.m3u8', 'c.ts', 'd.ts']])
                segment = fetch('/bench/a.m3u8').decode().split('/segment/')[1].splitlines()[0]
                self.assertEqual(fetch('/segment/' + segment), b'G' * 188)
                self.assertTrue(lab.after(0, 'a', 'media'))
                self.assertEqual(lab.active(), 'a')
                for fault, code in feeds.DENIAL.items():
                    lab.opening_fault = fault
                    with self.assertRaises(HTTPError) as err:
                        fetch('/bench/b.m3u8')
                    self.assertEqual(err.exception.code, code)
                    self.assertTrue(lab.after(0, 'b', fault))
                lab.opening_fault = ''
                self.assertIn(b'#EXTM3U', fetch('/bench/b.m3u8'))
                self.assertEqual(fetch('/bench/c.ts'), b'G' * 188)
                self.assertEqual(lab.active(), 'c')
                fetch('/live/us/lab/1.m3u8?channel=1')
                self.assertEqual(lab.active(), 'guide')
                fetch('/live/us/lab/1.m3u8?channel=2')
                self.assertEqual(lab.active(), 'other')
            self.assertTrue(lab.closing.is_set())

    def test_corrupt_cards(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / 'cards.json').write_text('{}')
            with self.assertRaises(device.Stop):
                feeds.check_cards(root)


class Clock:
    now = 0.0

    def monotonic(self):
        return self.now

    def sleep(self, duration):
        self.now += duration


def recording(steps, duration):
    samples = []
    counts = dict.fromkeys(verify.EVENT, 0)
    for i, (action, fmt, outcome) in enumerate(steps):
        counts['SELECT'] += 1
        counts[outcome] += 1
        samples.append(dict(selection=i+1, player=1, media='LIVE', stream=fmt, profile='BALANCED',
                            action=action, outcome=outcome, attempts=1, elapsedMs=210, startMs=i*1000))
    stats = []
    for action, fmt in sorted({(a, f) for a, f, o in steps if o == 'FIRST_FRAME'}):
        n = steps.count((action, fmt, 'FIRST_FRAME'))
        stats.append(dict(media='LIVE', stream=fmt, action=action, profile='BALANCED',
                          frames=n, medianMs=210, p95Ms=210))
    trace = dict(samples=samples, events=[], pending=0, durationMs=duration, stallMs=0, droppedFrames=0,
                 evictedEvents=sum(counts.values()), evictedSamples=0, counts=counts)
    return dict(version=1, report=trace, retainedFrameStats=stats)


class SimulatedLab:
    server_port = 18787
    fault = ''
    opening_fault = ''
    target = 'a'

    def active(self):
        return self.target

    def after(self, at, key, kind):
        return [at + .1] if key == self.target or (key == 'a' and self.target == 'guide') else []

    def counts_copy(self):
        return {}


class SimulatedShield:
    sdk = '30'

    def __init__(self, clock, lab):
        self.clock = clock
        self.lab = lab
        self.keys = []
        self.steps = []
        self.times = []
        self.record = False
        self.cleaned = False
        self.searched = False

    def connect(self):
        pass

    @contextlib.contextmanager
    def tunnel(self):
        try:
            yield
        finally:
            self.cleaned = True

    def verify_build(self):
        pass

    def guard(self):
        pass

    def sample(self):
        return dict(total_pss_kb=112000, cpu_percent=6, ui_frames=100)

    def press(self, key):
        self.keys.append((key, self.clock.now))
        if key in ('up', 'down'):
            pos = 'abcd'.index(self.lab.target) + (1 if key == 'down' else -1)
            self.lab.target = 'abcd'[pos % 4]
            if self.record:
                fmt = 'HLS' if self.lab.target in 'ab' else 'TS'
                outcome = 'FAILED' if self.lab.opening_fault in feeds.DENIAL else 'FIRST_FRAME'
                self.steps.append(('STEP', fmt, outcome))
                self.times.append(round(self.clock.now * 1000))
        return self.clock.now

    def search_guide(self):
        self.searched = True

    def read_report(self):
        if not self.record:
            self.record = True
            return ''
        doc = recording([('FULL', 'HLS', 'FIRST_FRAME'), *self.steps], round(self.clock.now*1000))
        for t, row in zip(self.times, doc['report']['samples'][1:]):
            row['startMs'] = t
        return json.dumps(doc)


class ModeTest(unittest.TestCase):
    def simulate(self, mode, hours=0, stop=None, extra=False):
        clock = Clock()
        lab = SimulatedLab()
        usb = SimulatedShield(clock, lab)
        def input_line(question):
            if 'Type RUN' in question:
                lab.target = 'guide' if 'Station' in question else 'a'
                return 'run'
            if 'GRID' in question:
                return 'grid'
            if 'extra checks' in question:
                return 'y' if extra else 'n'
            if 'unsure' in question:
                return 'y'
            return ''
        press = usb.press
        if stop:
            def interrupt(key):
                if len(usb.keys) == 3:
                    if stop == 'lost':
                        raise device.Stop('Lost focus.')
                    if stop == 'wrong':
                        return clock.now
                    raise KeyboardInterrupt
                return press(key)
            usb.press = interrupt
        with tempfile.TemporaryDirectory() as tmp, patch.object(runner, 'time', clock), \
                patch.object(report, 'time', clock), patch.object(feeds, 'check_cards'), \
                patch.object(feeds, 'serve', return_value=contextlib.nullcontext(lab)), \
                patch.object(runner.fixture, 'guide_catalog', return_value=('one', 'two')), \
                patch('builtins.input', side_effect=input_line), contextlib.redirect_stdout(io.StringIO()):
            ok = runner.run_suite(usb, Path(tmp), mode, hours)
            files = list((Path(tmp) / 'Results').glob('*.zip'))
            self.assertEqual(len(files), 1)
            with ZipFile(files[0]) as z:
                self.assertIsNone(z.testzip())
                run = json.loads(z.read('run.json'))
                analysis = json.loads(z.read('analysis.json'))
                self.assertIn('Summary.txt', z.namelist())
                if not stop:
                    self.assertIn('playback-baseline.json', z.namelist())
                    if extra:
                        self.assertIn('recovery.json', z.namelist())
        self.assertTrue(usb.cleaned)
        self.assertEqual(lab.fault, '')
        self.assertEqual(lab.opening_fault, '')
        self.assertEqual(ok, not stop)
        self.assertEqual(run['status'], 'PARTIAL' if stop else 'COLLECTED', run['notes'] + analysis['review'])
        return run, analysis, usb

    def test_quick(self):
        run, info, usb = self.simulate('Quick')
        self.assertEqual([x[0] for x in usb.keys], ['down', 'up']*20)
        self.assertEqual(info['playback']['HLS']['pictures'], 40)
        self.assertEqual(run['recordedMs'], 240000)

    def test_full_including_guided_extras(self):
        run, info, usb = self.simulate('Full', extra=True)
        self.assertEqual(info['observedSteps'], 514)
        self.assertEqual([info['playback'][k]['pictures'] for k in ('HLS', 'TS')], [250, 250])
        self.assertEqual(len(info['interventions']), 10)
        self.assertTrue(usb.searched)
        self.assertEqual(len([k for k, _ in usb.keys if k.startswith('page')]), 24)
        self.assertEqual(len(run['commands']), 534)

    def test_endurance_2_and_24_hours(self):
        for hours, hops in [(2, 0), (24, 264)]:
            run, info, usb = self.simulate('Endurance', hours)
            self.assertEqual(run['recordedMs'], hours * 3600000)
            self.assertEqual(len(usb.keys), hops)
            self.assertTrue(all(ms >= 7200 for _, ms in usb.keys))
            self.assertEqual(len(run['samples']), hours * 60 + 1)

    def test_partial_results(self):
        for reason in ('interrupt', 'lost', 'wrong'):
            run, info, usb = self.simulate('Quick', stop=reason)
            self.assertEqual(len(usb.keys), 3)

    def test_menu_rejects_invalid_choices(self):
        with patch('builtins.input', side_effect=['', '12', '3', '1', '25', '24']), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(runner.select_mode(), ('Endurance', 24))


class ReportTest(unittest.TestCase):
    def test_does_not_accept_stale_or_unknown_fields(self):
        doc = recording([('STEP', 'HLS', 'FIRST_FRAME')], 10000)
        raw = json.dumps(doc)
        self.assertIsNone(report.checked(raw, raw))
        self.assertIsNotNone(report.checked(raw, ''))
        doc['report']['account'] = 'synthetic-marker'
        self.assertIsNone(report.checked(json.dumps(doc), ''))

    def test_unavailable_counters_and_reset_are_not_zeros(self):
        rows = [dict(stage='test', total_pss_kb=None, ui_frames=90, ui_janky_frames=7),
                dict(stage='test', total_pss_kb=120000, ui_frames=3, ui_janky_frames=0)]
        result = report.resources(rows)['test']
        self.assertIsNone(result['startPssKB'])
        self.assertEqual(result['peakPssKB'], 120000)
        self.assertIsNone(result['peakCpuPercent'])
        self.assertNotIn('renderedUI', result)

    def test_misaligned_timings_do_not_get_paired(self):
        doc = recording([('STEP', 'HLS', 'FIRST_FRAME')]*2, 20000)
        run = dict(mode='Quick', commands=[dict(stage='healthy', format='HLS', sentAtMs=n)
                                          for n in (100, 8200)])
        result = report.evaluate(run, doc)
        self.assertTrue(result['review'])
        self.assertFalse(result['playback'])

    def test_mismatch_and_missing_reports(self):
        doc = recording([('STEP', 'HLS', 'FIRST_FRAME')], 10000)
        run = dict(mode='Quick', commands=[dict(stage='healthy', format='TS')])
        for data in (None, doc):
            result = report.evaluate(run, data)
            self.assertTrue(result['review'])
            self.assertFalse(result['playback'])
        run['commands'] = []
        self.assertTrue(report.evaluate(run, doc)['review'])
