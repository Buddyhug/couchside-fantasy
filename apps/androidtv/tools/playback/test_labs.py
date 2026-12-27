"""Exercise the Windows setup flow without a device, remote input or APK distribution."""
from contextlib import nullcontext
import hashlib
import importlib.util
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import call, patch

from pack_labs import PASSES, iptv_timer, launcher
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
        manifest['G'] = {'diagnostics': True}
        manifest['H'] = {'diagnostics': True}
        manifest['I'] = {'diagnostics': True}
        for stem in ('E/Couchside-Test-E', 'F/Couchside-Labs-F', 'G/Couchside-Labs-IPTV-G',
                     'H/Couchside-Labs-IPTV-H', 'I/Couchside-Labs-IPTV-I'):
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
        for state in ('empty', 'reference', 'phase1a', 'recovery', 'candidate', 'labs', 'iptv-g', 'iptv-h', 'iptv'):
            restore = state == 'iptv'
            target = 'candidate' if restore else 'iptv'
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
        for state in ('iptv', 'candidate'):
            with patch.object(g, 'installed', return_value=state), patch.object(g, 'adb') as adb:
                self.setup.switch(state == 'candidate')
                adb.assert_not_called()

    def test_both_pairs_must_be_intact_before_install(self):
        g = self.guide
        for name in ('E/Couchside-Test-E.dm', 'I/Couchside-Labs-IPTV-I.apk'):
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

    def test_measurement_never_installs_or_runs_on_wrong_version(self):
        g = self.guide
        for mode in (g.main, g.recovery_run, g.catalog_run):
            for state in ("unknown", "empty", "candidate", "labs", "iptv-g", "iptv-h"):
                with self.subTest(mode=mode, state=state), patch.object(g, "installed", return_value=state), \
                        patch.object(g, "install") as install, patch.object(g, "lab") as server:
                    with self.assertRaises(g.Stop):
                        mode({}, 30)
                    install.assert_not_called()
                    server.assert_not_called()

    def test_both_passes_use_the_same_h_without_an_intermediate_install(self):
        g = self.guide
        results = {}
        with patch.object(g, "installed", return_value="iptv"), patch.object(g, "check_media"), \
                patch.object(g, "lab", return_value=nullcontext()), patch.object(g, "install") as install, \
                patch.object(g, "measure") as measure, patch("builtins.input", return_value=""), \
                patch.object(g.os, "startfile", create=True):
            g.main(results, 30)
        install.assert_not_called()
        self.assertEqual(measure.call_args_list, [call(results, "iptv-off"), call(results, "iptv-on", True)])
        self.assertEqual(results["run"]["pass"], "I")
        self.assertEqual(results["run"]["starting_build"], "iptv")
        self.assertEqual(results["run"]["feed"], "HLS")

    def test_iptv_timer_and_launchers_match_the_measurements(self):
        timer = iptv_timer()
        for key, label in self.guide.LABEL.items():
            self.assertIn(f'<option value="{key}">{label}</option>', timer)
        self.assertNotIn('value="candidate"', timer)
        for name, args in PASSES.items():
            cmd = launcher(name, args).decode("ascii")
            self.assertIn('"guide.py"' + args + '\r\n', cmd)
            self.assertNotIn('"labs.py"', cmd)

    def test_recovery_and_large_guide_stay_on_verified_iptv(self):
        g = self.guide
        server = type("Server", (), {"catalog": (b"", b"x", 123)})()
        with patch.object(g, "installed", return_value="iptv"), patch.object(g, "check_media"), \
                patch.object(g, "recovery_steps") as faults, patch.object(g, "install") as install, \
                patch.object(g, "lab", return_value=nullcontext(server)), patch("builtins.input", return_value="f"):
            results = {}
            g.recovery_run(results, 30)
            faults.assert_called_once_with(results, "iptv")
            catalog = {}
            g.catalog_run(catalog, 30)
            self.assertEqual(catalog["run"]["channels"], 2000)
            self.assertEqual(catalog["run"]["programs"], 48000)
            for run in (results["run"], catalog["run"]):
                self.assertEqual(run["pass"], "I")
                self.assertEqual(run["apk_sha256"], g.MANIFEST["files"][g.BUILDS["iptv"] + ".apk"]["sha256"])
            install.assert_not_called()

    def test_switch_stats_match_report_and_missing_pictures_are_flagged(self):
        g = self.guide
        labels = dict(media="LIVE", stream="HLS", action="STEP", profile="BALANCED")
        for failed in (0, 1):
            frames = 20 - failed
            samples = [dict(labels, player=1, attempts=1, selection=i+1, startMs=i*1000, elapsedMs=100+i,
                            outcome="FIRST_FRAME" if i < frames else "FAILED") for i in range(20)]
            counts = dict.fromkeys(g.verify.EVENT, 0)
            counts.update(SELECT=20, FIRST_FRAME=frames, FAILED=failed, STALL=1)
            report = dict(durationMs=21000, pending=0, stallMs=50, droppedFrames=3, evictedSamples=0, events=[],
                          evictedEvents=sum(counts.values()), samples=samples, counts=counts)
            doc = dict(version=1, report=report, retainedFrameStats=[
                dict(labels, frames=frames, medianMs=109, p95Ms=118)])
            results = {"run": {"feed": "HLS"}}
            with patch.object(g, "raw_report", return_value=json.dumps(doc)), \
                    patch("builtins.input", side_effect=[""]), patch("builtins.print") as output:
                g.report(results, "")
            lines = [" ".join(map(str, item.args)) for item in output.call_args_list]
            self.assertTrue(any("median 109 ms, p95 118 ms" in line for line in lines))
            self.assertTrue(any("3 dropped frames" in line and "1 stalls" in line for line in lines))
            self.assertEqual(any("Flagged" in line for line in lines), bool(failed))
            self.assertEqual(results["playback-baseline"], doc)

    @unittest.skipUnless(shutil.which("node"), "The local timer test requires Node.js")
    def test_timer_compares_only_complete_matched_passes(self):
        script = Path(__file__).parent / "usb/test_timer.cjs"
        subprocess.run(["node", script], input=iptv_timer().encode("utf-8"), check=True, timeout=10)
