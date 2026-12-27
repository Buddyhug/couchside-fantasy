"""Checks that run from a source checkout, without Android tools, media, a real APK or a USB device."""
import importlib.util
from pathlib import Path
import sys
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import fixture
import shield_snapshot
import verify


def load_guide():
    source = Path(__file__).parent / 'usb/kit/guide.py'
    spec = importlib.util.spec_from_file_location('shield_guide', source)
    module = importlib.util.module_from_spec(spec)
    lab = SimpleNamespace(fixture=fixture, shield_snapshot=shield_snapshot, verify=verify)
    with patch.dict(sys.modules, {'lab': lab}):
        spec.loader.exec_module(module)
    return module


class UsbSourceTest(unittest.TestCase):
    def setUp(self):
        self.guide = load_guide()

    def test_matching_test_identity_and_profiles(self):
        guide = self.guide
        self.assertEqual(guide.PKG, 'com.buddyhug.couchside.benchmark')
        self.assertEqual(set(guide.BUILDS), {'reference', 'phase1a', 'recovery', 'candidate'})
        certs, digests = set(), set()
        for stem in guide.BUILDS.values():
            label = stem.split('/')[0]
            meta = guide.MANIFEST[label]
            self.assertEqual(meta['diagnostics'], label != 'A')
            self.assertRegex(meta['signingCertificateSha256'], '^[0-9a-f]{64}$')
            certs.add(meta['signingCertificateSha256'])
            for ext in ('.apk', '.dm'):
                part = guide.MANIFEST['files'][stem + ext]
                self.assertGreater(part['bytes'], 0)
                self.assertRegex(part['sha256'], '^[0-9a-f]{64}$')
                digests.add(part['sha256'])
        self.assertEqual(len(certs), 1)
        self.assertEqual(len(digests), len(guide.BUILDS)*2)

    def test_unrecognized_installation_and_regular_package_block_every_mode(self):
        guide = self.guide
        for mode in (guide.main, guide.recovery_run, guide.catalog_run):
            with patch.object(guide, 'installed', return_value='unknown'), patch.object(guide, 'adb') as adb:
                with self.assertRaises(guide.Stop):
                    mode({}, 30)
                adb.assert_not_called()
        with patch.object(guide, 'adb') as adb:
            for label in guide.BUILDS:
                with self.assertRaises(guide.Stop):
                    guide.install(label, shield_snapshot.PACKAGE)
            adb.assert_not_called()

    def test_a_known_test_app_changing_after_confirmation_blocks_update(self):
        guide = self.guide
        with patch.object(guide, 'installed', return_value='unknown'), patch.object(guide, 'adb') as adb, \
                patch.object(guide, 'files_for', return_value=[]), patch('builtins.input', return_value=''):
            with self.assertRaisesRegex(guide.Stop, 'app changed'):
                guide.install('candidate', 'recovery')
            adb.assert_not_called()

    def test_timer_and_candidate_use_the_same_label(self):
        guide = self.guide
        timer = (guide.ROOT / 'Shield-Timer.html').read_text(encoding='utf-8')
        for key in guide.LABEL:
            self.assertIn(f'<option value="{key}">', timer)
