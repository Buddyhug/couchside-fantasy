"""Exercise startup using synthetic Android responses. Never contact a real device."""
import contextlib
import json
from pathlib import Path
import tempfile
import time
import unittest
from unittest.mock import Mock, patch
from zipfile import ZipFile

from bench2 import control, focus, main, results
from suite.device import Stop
from test_suite import Clock, SimulatedLab

ACTIVE = '  mResumedActivity: ActivityRecord{acc12 u0 ' + control.ACTIVITY + ' t10}'
WINDOW = '  mCurrentFocus=Window{def12 u0 ' + control.ACTIVITY + '}'
OTHER = 'private.provider.example/.PrivateActivity'
NULL = 'mCurrentFocus=null'


class FocusTest(unittest.TestCase):
    def setUp(self):
        self.device = control.Lab('fake-adb')
        self.device.verify_build = Mock()
        self.device.ticket = None
        self.device.shell = Mock(side_effect=self.shell)
        self.pid, self.activity, self.window = '43210', ACTIVE, WINDOW
        self.trace = {}
        self.state = 22
        self.ops = []
        self.clock = Clock()
        for ctx in [patch('time.sleep', self.clock.sleep), patch('time.monotonic', self.clock.monotonic),
                    patch('builtins.print')]:
            ctx.start()
            self.addCleanup(ctx.stop)

    def shell(self, *args, **options):
        if args[:2] == ('am', 'start'):
            self.assertEqual(args[2:5], ('-W', '-n', control.ACTIVITY))
            return 'Status: ok\nActivity: ' + control.ACTIVITY
        if args[:2] == ('am', 'broadcast'):
            self.assertEqual(args[4], control.RECEIVER)
            op = args[args.index('op') + 1]
            self.ops.append(op)
            return 'Broadcast completed: result=' + str(self.state if op == 'state' else 1)
        if args == ('pidof', '-s', control.PACKAGE):
            return self.pid
        if args == ('dumpsys', 'activity', 'activities'):
            return self.activity
        if args == ('dumpsys', 'window'):
            return self.window() if callable(self.window) else self.window
        self.fail('Unexpected operation ' + args[0])

    def test_transient_null_then_two_matching_samples_before_first_state(self):
        self.window = lambda: NULL if time.monotonic() < 2 else WINDOW
        self.device.start('tsref', self.trace)
        self.assertEqual(self.ops, ['state'])
        self.assertGreaterEqual(self.trace['acquiredMs'], 2350)
        self.assertLess(self.trace['acquiredMs'], 15000)
        self.assertEqual(self.trace['history'][0]['state']['result'], 'null')
        self.assertGreaterEqual(self.trace['history'][-1]['count'], 3)
        self.assertTrue(self.trace['playerConfirmed'])
        self.assertNotIn(self.pid, json.dumps(self.trace))

    def test_android_formats_and_duplicates(self):
        for key in ('mResumedActivity:', 'topResumedActivity=', 'mResumedActivity = ', 'topResumedActivity: '):
            self.activity = ACTIVE.replace('mResumedActivity:', key) + '\n' + ACTIVE
            self.window = WINDOW.replace('Focus=', 'Focus = ')
            self.device.start('tsref', {})
        self.assertEqual(self.ops, ['state'] * 4)

    def test_ambiguous_or_foreign_focus_never_authorizes_input(self):
        cases = [
            (ACTIVE, NULL, 'null'),
            (ACTIVE, WINDOW + '\n' + NULL, 'conflict'),
            (ACTIVE + '\n' + ACTIVE.replace(control.ACTIVITY, OTHER), WINDOW, 'conflict'),
            ('mFocusedApp=' + control.ACTIVITY, WINDOW, 'missing'),
            (ACTIVE, 'mFocusedApp=' + control.ACTIVITY, 'missing'),
            (ACTIVE, 'mCurrentFocus=' + control.ACTIVITY, 'unknown'),
            (ACTIVE, WINDOW.replace(control.ACTIVITY, OTHER), 'other'),
            (ACTIVE, WINDOW.replace(control.ACTIVITY, 'com.android.systemui/.Shade'), 'system'),
            (ACTIVE, WINDOW.replace(control.ACTIVITY, 'Application Error: ' + control.ACTIVITY), 'dialog'),
            (ACTIVE, WINDOW.replace(control.ACTIVITY, 'private.app/.Main ' + control.ACTIVITY), 'other'),
            (ACTIVE, WINDOW.replace('SuiteActivity', 'SuiteActivityExtra'), 'other-couchside'),
            (ACTIVE.replace('suite21/', 'suite/'), WINDOW, 'other-couchside'),
        ]
        for activity, window, reason in cases:
            with self.subTest(reason=reason):
                self.activity, self.window = activity, window
                trace = {}
                start = self.clock.now
                with self.assertRaises(focus.FocusStop):
                    self.device.start('tsref', trace)
                self.assertAlmostEqual(self.clock.now - start, 15)
                self.assertEqual(trace['failure'], reason)
                self.assertNotIn(OTHER, json.dumps(trace))
                self.assertFalse(self.ops)

    def test_process_can_appear_during_acquisition(self):
        def delayed(*args, **options):
            if args[0] == 'pidof' and time.monotonic() < 1:
                return ''
            return self.shell(*args, **options)
        self.device.shell = Mock(side_effect=delayed)
        self.device.start('tsref', self.trace)
        self.assertEqual(self.trace['history'][0]['state']['result'], 'no-process')
        self.assertTrue(self.trace['playerConfirmed'])

    def test_deadline_during_last_dump_keeps_prior_reason(self):
        def slow(*args, **options):
            if time.monotonic() > 14:
                self.clock.sleep(options['timeout'])
                raise Stop('Timed out.')
            return self.shell(*args, **options)
        self.window = NULL
        self.device.shell = Mock(side_effect=slow)
        with self.assertRaisesRegex(focus.FocusStop, 'no foreground owner'):
            self.device.start('tsref', self.trace)
        self.assertAlmostEqual(self.clock.now, 15)

    def test_process_cannot_disappear_or_change(self):
        for pid, reason in [('', 'gone'), ('54321', 'changed')]:
            self.pid = '12345'
            def change():
                self.pid = pid
                return NULL
            self.window = change
            trace = {}
            with self.assertRaises(focus.FocusStop):
                self.device.start('tsref', trace)
            self.assertEqual(trace['failure'], reason)
            self.assertLess(self.clock.now, 2)
            self.device.finish()
            self.assertFalse(self.ops)
        self.pid = ''
        with self.assertRaises(focus.FocusStop):
            self.device.start('tsref', self.trace)
        self.assertEqual(self.trace['failure'], 'no-process')

    def test_interleaved_window_never_stabilizes(self):
        self.window = iter([NULL, WINDOW] * 30).__next__
        with self.assertRaises(focus.FocusStop):
            self.device.start('tsref', self.trace)
        self.assertFalse(self.ops)
        self.assertEqual(self.clock.now, 15)

    def test_mid_stage_loss_immediately_blocks_global_and_local_keys_and_export(self):
        self.device.start('tsref', self.trace)
        self.window = NULL
        acquired = self.clock.now
        for action in (lambda: self.device.press('up'), lambda: self.device.command('down'), self.device.save):
            with self.assertRaises(focus.FocusStop):
                action()
        self.assertEqual(self.clock.now, acquired)
        self.assertEqual(self.ops, ['state'])

    def test_app_can_independently_refuse_focus(self):
        self.state = 7
        with self.assertRaisesRegex(focus.FocusStop, 'activity itself'):
            self.device.start('tsref', self.trace)
        self.assertEqual(self.trace['failure'], 'app-rejected')
        self.assertEqual(self.ops, ['state'])

    def test_permission_error_is_distinct_and_never_echoed(self):
        self.device.shell = Mock(return_value='Error: Permission Denial ' + OTHER)
        with self.assertRaisesRegex(Stop, 'rejected') as error:
            self.device.start('tsref', self.trace)
        self.assertNotIn(OTHER, str(error.exception) + json.dumps(self.trace))
        self.assertEqual(self.trace['launch'], 'rejected')
        self.assertFalse(self.ops)

    def test_sanitized_zero_step_archive_exists_before_cleanup_and_fast_never_runs(self):
        self.device.prepare = Mock()
        self.device.serial = 'serial-secret'
        self.device.build = dict(apk='a'*64, source='1234567')
        self.device.sdk = '30'
        self.device.tunnel = contextlib.nullcontext
        self.window = WINDOW.replace(control.ACTIVITY, OTHER)
        with tempfile.TemporaryDirectory() as folder, patch('suite.feeds.check_cards'), \
                patch('suite.feeds.serve', return_value=contextlib.nullcontext(SimulatedLab())):
            root = Path(folder)
            before_end = []
            original = self.device.finish

            def finish():
                with ZipFile(max((root / 'Results').glob('*.zip'))) as archive:
                    before_end.append(json.loads(archive.read('Focus.json')))
                original()

            self.device.finish = finish
            for mode, phase in [('Compare TS', 'TS reference'), (results.CHECK, results.FOCUS)]:
                self.ops.clear()
                with ZipFile(main.run(self.device, root, mode, 0)) as archive:
                    report = json.loads(archive.read('run.json'))
                    self.assertEqual(report['status'], 'PARTIAL')
                    self.assertEqual(list(report['stages']), [phase])
                    self.assertFalse(report['stages'][phase]['commands'])
                    self.assertIn('NOT RUN', archive.read('Summary.txt').decode())
                    self.assertEqual(before_end[-1][phase]['failure'], 'other')
                    self.assertEqual(json.loads(archive.read('Focus.json')), before_end[-1])
                    self.assertEqual(self.ops, ['end'])
                    self.assertNotIn('time-saved-ms.json', archive.namelist())
                    payload = b''.join(archive.read(k) for k in archive.namelist()).decode()
                    for private in (OTHER, self.device.serial, self.pid, 'def12', 'acc12', 'mCurrentFocus'):
                        self.assertNotIn(private, payload)
