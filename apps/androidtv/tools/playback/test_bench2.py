"""No attached TV. Exercise the real schedules and archive logic with a virtual clock."""
import base64
import contextlib
import gzip
import json
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile

from bench2 import control, engine, main, results
from suite.device import Stop
from test_suite import Clock, recording, SimulatedLab


class Model:
    serial = 'unit-usb-not-for-export'
    build = dict(apk='a'*64, source='1234567')
    sdk = '30'

    def __init__(self, lab):
        self.lab = lab
        self.modes = []
        self.stopped = 0
        self.keys = []
        self.saves = 0
        self.fail = None

    def prepare(self, root):
        pass

    @contextlib.contextmanager
    def tunnel(self):
        yield

    def start(self, mode, trace=None):
        self.modes.append(mode)
        self.t0 = time.monotonic()
        self.lab.target = {'guide': 'guide', 'ts': 'c', 'tsref': 'c'}.get(mode, 'a')
        self.state = 22 if mode in ('ts', 'tsref') else 20
        self.steps = [('FULL', 'TS' if mode in ('ts', 'tsref') else 'HLS', 'FIRST_FRAME')]
        self.times = [0]

    def sample(self):
        return dict(total_pss_kb=132000, ui_frames=100, ui_janky_frames=1, cpu_percent=5.5)

    def expect(self, code):
        if code != self.state:
            raise Stop('Wrong screen')

    def press(self, op):
        self.keys.append(op)
        self.command(op)
        return time.monotonic()

    def command(self, op, **options):
        if op in ('up', 'down'):
            if self.fail and self.fail == (self.modes[-1], len(self.steps)):
                raise Stop('Interrupted USB')
            self.state += 1 if op == 'down' else -1
            self.lab.target = 'abcd'[self.state - 20]
            fmt = 'TS' if self.state > 21 else 'HLS'
            self.steps.append(('STEP', fmt, 'FAILED' if self.lab.opening_fault else 'FIRST_FRAME'))
            self.times.append(round(1000*(time.monotonic()-self.t0)))
        elif op == 'grid':
            self.state = 100
        elif op in ('next', 'previous'):
            self.state += 10 if op == 'next' else -10
        elif op == 'search':
            self.state = 33
        elif op == 'return':
            self.state = 20
        elif op == 'frames':
            return 100 + int(time.monotonic() * 25)
        elif op != 'state':
            raise AssertionError(op)
        return self.state

    def save(self):
        assert self.modes[-1] != 'control'
        self.saves += 1
        doc = recording(self.steps, round((time.monotonic()-self.t0)*1000))
        for sample, ms in zip(doc['report']['samples'], self.times):
            sample['startMs'] = ms
            if sample['stream'] == 'TS':
                sample['tsTargetMs'] = 3000 if self.modes[-1] == 'tsref' else 600
            if sample['outcome'] == 'FIRST_FRAME':
                ready = sample.get('tsTargetMs', 250)
                sample.update(readyMs=ready, motionMs=ready+90, spinnerMs=ready-150)
        return doc

    def finish(self):
        self.stopped += 1


class Suite2Test(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.lab = SimulatedLab()
        self.device = Model(self.lab)
        clock = Clock()
        for ctx in [patch('time.sleep', clock.sleep), patch('time.monotonic', clock.monotonic),
                    patch('builtins.print'), patch('suite.feeds.check_cards'),
                    patch('fixture.guide_catalog', return_value=()), patch('suite.device.awake', contextlib.nullcontext),
                    patch('suite.feeds.serve', side_effect=lambda folder: contextlib.nullcontext(self.lab))]:
            ctx.start()
            self.addCleanup(ctx.stop)

    def collect(self, name, hours=0):
        path = main.run(self.device, self.root, name, hours)
        with ZipFile(path) as z:
            self.assertIsNone(z.testzip())
            self.assertNotIn(self.device.serial, z.read('run.json').decode())
            self.files = z.namelist()
            self.selection_csv = z.read('Selections.csv').decode()
            self.summary = z.read('Summary.txt').decode()
            self.analysis = json.loads(z.read('analysis.json'))
            return json.loads(z.read('run.json'))

    def test_full_has_500_measured_steps_and_no_manual_save_or_remote_keys(self):
        run = self.collect('Full')
        self.assertEqual(run['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['control', 'live', 'ts', 'live', 'guide'])
        self.assertFalse(self.device.keys)
        self.assertEqual(self.device.stopped, 5)
        for fmt in ('HLS', 'TS'):
            self.assertEqual(self.analysis[fmt]['playback'][fmt]['pictures'], 250)
            self.assertIn(fmt + '/playback-baseline.json', self.files)
        self.assertNotIn('Control/playback-baseline.json', self.files)
        self.assertEqual(len(self.analysis['Recovery']['interventions']), 10)
        self.assertEqual(run['stages']['Guide']['checks']['pageMoves'], 24)
        self.assertIn('programsFound=True', self.summary)
        self.assertFalse(self.lab.opening_fault)

    def test_comparison_uses_separate_players_and_measures_every_tune(self):
        run = self.collect('Compare TS')
        self.assertEqual(run['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['tsref', 'ts'])
        self.assertFalse(self.device.keys)
        self.assertEqual(len(self.selection_csv.splitlines()), 43)
        self.assertIn('time-saved-ms.json', self.files)
        self.assertIn('Confirmed motion    median +2400', self.summary)
        self.assertEqual(self.analysis['TS fast']['underOneSecond'], 20)
        self.assertEqual(self.analysis['TS reference']['underOneSecond'], 0)
        self.assertEqual(self.analysis['TS fast']['spinnerCount'], 20)

    def test_comparison_resumes_after_interruption_without_mixing_passes(self):
        self.device.fail = ('ts', 3)
        self.assertEqual(self.collect('Compare TS')['status'], 'PARTIAL')
        self.assertNotIn('time-saved-ms.json', self.files)
        self.device.fail = None
        resumed = self.collect('Resume')
        self.assertEqual(resumed['resumedStages'], ['TS reference'])
        self.assertEqual(resumed['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['tsref', 'ts', 'ts'])

    def test_comparison_withholds_difference_on_missing_motion_or_drops(self):
        save = self.device.save

        def damaged():
            doc = save()
            if len(self.device.steps) > 1:
                if self.device.modes[-1] == 'ts':
                    doc['report']['samples'][-1].pop('motionMs')
                else:
                    doc['report']['droppedFrames'] = 1
            return doc
        self.device.save = damaged
        self.assertEqual(self.collect('Compare TS')['status'], 'REVIEW', self.summary)
        self.assertNotIn('time-saved-ms.json', self.files)
        self.assertIn('Incomplete switch or motion data', self.summary)
        self.assertIn('Check video frame drops', self.summary)

    def test_quick_and_explicit_remote_remain_separate(self):
        self.assertEqual(self.collect('Quick')['status'], 'COLLECTED')
        self.assertFalse(self.device.keys)
        with patch('builtins.input', return_value='NO'), self.assertRaises(Stop):
            self.collect('Remote')
        with patch('builtins.input', return_value='REMOTE'):
            self.assertEqual(self.collect('Remote')['status'], 'COLLECTED')
        self.assertEqual(self.device.keys, ['down', 'up'] * 20)

    def test_disconnect_restarts_only_unfinished_stages_in_a_new_archive(self):
        self.device.fail = ('ts', 12)
        first = self.collect('Full')
        self.assertEqual(first['status'], 'PARTIAL')
        self.assertEqual(first['last'], 'TS')
        self.assertIn('TS/playback-baseline.json', self.files)
        self.assertNotIn('Guide/playback-baseline.json', self.files)
        self.device.fail = None
        self.device.modes.clear()
        saved = self.collect('Resume')
        self.assertEqual(saved['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['ts', 'live', 'guide'])
        self.assertEqual(saved['resumedStages'], ['Control', 'HLS'])
        self.assertEqual(len(list((self.root/'Results').glob('*.zip'))), 2)

    def test_resume_rejects_wrong_shield_or_changed_zip(self):
        self.device.fail = ('live', 1)
        self.collect('Quick')
        self.device.serial = 'different'
        with self.assertRaises(Stop):
            self.collect('Resume')
        self.device.serial = Model.serial
        next((self.root/'Results').glob('*.zip')).write_bytes(b'broken')
        with self.assertRaises(Stop):
            self.collect('Resume')

    def test_missing_frame_stops_before_keys(self):
        self.device.save = Mock(return_value=recording([('FULL', 'HLS', 'FAILED')], 4000))
        self.assertEqual(self.collect('Quick')['status'], 'PARTIAL')
        self.assertIn('Initial Balanced video frame', self.summary)
        self.assertEqual(len(self.device.steps), 1)
        self.assertEqual(self.device.stopped, 1)

    def test_two_hours_without_input_and_periodic_24_hour_schedule(self):
        with patch.object(results.Archive, 'save'), patch.object(engine.Phase, 'checkpoint'):
            for hours in (2, 24):
                obj = results.Archive(self.root, self.device, 'Endurance', hours)
                phase = engine.Phase(self.device, self.lab, obj, 'Endurance')
                self.device.start('live')
                phase.started = time.monotonic()
                phase.endurance()
                self.assertEqual(len(phase.row['commands']), (hours-2)*12)
                self.assertTrue(all(t >= 7200000 for t in self.device.times[1:]))

    def test_recording_replies_work_without_external_storage(self):
        device = control.Lab('dummy')
        device.ticket = '1'*24
        device.seq = 0
        device.guard = Mock()
        doc = recording([('FULL', 'HLS', 'FIRST_FRAME')], 2000)
        data = json.dumps(dict(ticket=device.ticket, seq=1, capture=doc)).encode()

        def response(compressed):
            return 'Broadcast completed: result=1, data="' + base64.b64encode(compressed).decode() + '"'

        device.shell = Mock(return_value=response(gzip.compress(data)))
        device.call = Mock(side_effect=AssertionError('Tried to read shared storage'))
        self.assertEqual(device.save(), doc)
        device.shell.assert_called_once()
        self.assertEqual(device.seq, 1)
        for invalid in (b'', b'wrong', gzip.compress(data)[:-1], gzip.compress(data) + b'x',
                        gzip.compress(b'a' * 2_000_001)):
            self.assertFalse(control.unpack(response(invalid)))

    def test_fresh_numeric_capture_only(self):
        doc = recording([('FULL', 'HLS', 'FIRST_FRAME')], 2000)
        raw = json.dumps(dict(ticket='x', seq=1, capture=doc))
        self.assertEqual(control.capture(raw, 'x', 1), doc)
        self.assertIsNone(control.capture(raw, 'y', 1))
        self.assertIsNone(control.capture(raw, 'x', 2))
        self.assertIsNone(control.capture('broken', 'x', 1))
        doc['report']['private'] = 'never export this'
        self.assertIsNone(control.capture(json.dumps(dict(ticket='x', seq=1, capture=doc)), 'x', 1))

    def test_rejected_early_foreground_loss_and_stale_export(self):
        device = control.Lab('dummy')
        device.ticket = '1'*24
        device.seq = 0
        device.guard = Mock(side_effect=Stop('lost'))
        device.shell = Mock()
        with self.assertRaises(Stop):
            device.command('down')
        device.shell.assert_not_called()
        device.guard = Mock()
        device.shell.return_value = 'Broadcast completed: result=1'
        device.call = Mock(return_value='{}')
        with self.assertRaises(Stop):
            device.save()
        self.assertEqual(device.seq, 3)
        device.shell.return_value = 'Broadcast completed: result=8'
        with self.assertRaisesRegex(Stop, 'Recording state'):
            device.command('state')

    def test_only_clean_install_is_allowed(self):
        device = control.Lab('dummy')
        device.root = self.root
        device.build = Model.build
        device.call = Mock(return_value='Success')
        for value in ('bad', 'a'*64):
            device.installed = Mock(return_value=value)
            if value == 'bad':
                with self.assertRaises(Stop):
                    device.connected()
            else:
                device.connected()
            device.call.assert_not_called()
        device.installed = Mock(side_effect=[None, 'a'*64])
        with patch('bench2.control.identity', return_value=device.build):
            device.connected()
        self.assertEqual(device.call.call_args.args[:4], ('install-multiple', '-R', '--pkg', control.PACKAGE))

    def test_focus_only_opens_reference_and_exports_without_any_switch(self):
        run = self.collect(results.FOCUS)
        self.assertEqual(run['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['tsref'])
        self.assertEqual(len(self.device.steps), 1)
        self.assertFalse(self.device.keys)
        self.assertEqual(self.device.stopped, 1)
        self.assertIn('Focus diagnostic/playback-baseline.json', self.files)
        self.assertNotIn('time-saved-ms.json', self.files)

    def test_shield_check_confirms_focus_then_five_reference_steps_only(self):
        run = self.collect(results.CHECK)
        self.assertEqual(run['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['tsref', 'tsref'])
        self.assertEqual(self.device.stopped, 2)
        self.assertFalse(self.device.keys)
        self.assertFalse(run['stages'][results.FOCUS]['commands'])
        self.assertEqual(self.analysis[results.VALIDATE]['playback']['TS']['pictures'], 5)
        self.assertEqual(len(self.selection_csv.splitlines()), 8)
        self.assertNotIn('time-saved-ms.json', self.files)

    def test_diagnostic_review_prevents_validation_and_resume_rechecks_focus(self):
        original = self.device.save
        def drop():
            data = original()
            data['report']['droppedFrames'] = 1
            return data
        self.device.save = drop
        self.assertEqual(self.collect(results.CHECK)['status'], 'PARTIAL', self.summary)
        self.assertEqual(self.device.modes, ['tsref'])
        self.assertIn('TS validation    NOT RUN', self.summary)
        self.device.save = original
        self.assertEqual(self.collect('Resume')['status'], 'COLLECTED', self.summary)
        self.assertEqual(self.device.modes, ['tsref'] * 3)

    def test_validation_resume_requires_a_fresh_diagnostic(self):
        self.device.fail = ('tsref', 2)
        self.assertEqual(self.collect(results.CHECK)['status'], 'PARTIAL', self.summary)
        self.device.fail = None
        resumed = self.collect('Resume')
        self.assertEqual(resumed['status'], 'COLLECTED', self.summary)
        self.assertEqual(resumed['resumedStages'], [])
        self.assertEqual(self.device.modes, ['tsref'] * 4)
