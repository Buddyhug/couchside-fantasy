"""Exercise the Windows setup flow without a device, remote input or APK distribution."""
import hashlib
import importlib.util
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

from test_usb_source import load_guide


def load_setup(guide):
    path = Path(__file__).parent / 'usb/labs/labs.py'
    spec = importlib.util.spec_from_file_location('labs', path)
    module = importlib.util.module_from_spec(spec)
    with patch.dict(sys.modules, {'guide': guide}):
        spec.loader.exec_module(module)
    return module


class LabsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        root = Path(self.temp.name)
        manifest = load_guide().MANIFEST
        manifest['F'] = {'diagnostics': True}
        for stem in ('E/Couchside-Test-E', 'F/Couchside-Labs-F'):
            (root / stem).parent.mkdir()
            for ext in ('.apk', '.dm'):
                name = stem + ext
                payload = name.encode('ascii')
                (root / name).write_bytes(payload)
                manifest['files'][name] = {'sha256': hashlib.sha256(payload).hexdigest()}
        with patch.object(Path, 'read_text', return_value=json.dumps(manifest)):
            self.guide = load_guide()
        self.guide.ROOT = root
        self.setup = load_setup(self.guide)

    def test_clean_install_and_updates_are_bound_to_the_development_package(self):
        g = self.guide
        for state in ('empty', 'reference', 'phase1a', 'recovery', 'candidate', 'labs'):
            restore = state == 'labs'
            target = 'candidate' if restore else 'labs'
            with self.subTest(state=state), patch.object(g, 'installed', side_effect=[state, state, target]), \
                    patch.object(g, 'adb', return_value='Success') as adb, patch('builtins.input', return_value=''):
                self.setup.switch(restore)
                self.assertEqual(adb.call_count, 1)
                self.assertEqual(adb.call_args.args, ('install-multiple', '-R' if state == 'empty' else '-r',
                                                      '--pkg', 'com.buddyhug.couchside.benchmark', *g.files_for(target)))

    def test_refuse_unknown_and_stale_targets(self):
        g = self.guide
        for steps, restore in [(['unknown'], False), (['unknown'], True), (['empty'], True),
                               (['reference'], True), (['candidate', 'unknown'], False)]:
            with patch.object(g, 'installed', side_effect=steps), patch.object(g, 'adb') as adb, \
                    patch('builtins.input', return_value=''):
                with self.assertRaises(g.Stop):
                    self.setup.switch(restore)
                adb.assert_not_called()

    def test_unchanged_install_is_left_alone(self):
        g = self.guide
        for state in ('labs', 'candidate'):
            with patch.object(g, 'installed', return_value=state), patch.object(g, 'adb') as adb:
                self.setup.switch(state == 'candidate')
                adb.assert_not_called()

    def test_both_pairs_must_be_intact_before_install(self):
        g = self.guide
        for name in ('E/Couchside-Test-E.dm', 'F/Couchside-Labs-F.apk'):
            path = g.ROOT / name
            good = path.read_bytes()
            path.write_bytes(b'wrong')
            with patch.object(g, 'installed', return_value='candidate'), patch.object(g, 'adb') as adb:
                with self.assertRaises(g.Stop):
                    self.setup.switch(False)
                adb.assert_not_called()
            path.write_bytes(good)

    def test_verify_after_install_and_reject_a_different_result(self):
        g = self.guide
        with patch.object(g, 'installed', side_effect=['candidate', 'candidate', 'unknown']), \
                patch.object(g, 'adb', return_value='Success'), patch('builtins.input', return_value=''):
            with self.assertRaisesRegex(g.Stop, 'could not be verified'):
                self.setup.switch(False)
