import json
import unittest
from unittest.mock import patch

import shield_snapshot as device


class SnapshotTest(unittest.TestCase):
    def test_aggregate_only(self):
        active = 'mResumedActivity: ActivityRecord{abc u0 com.buddyhug.couchside/.MainActivity}'
        fake = [active, '30', 'versionCode=1 status=speed-profile account=synthetic-marker',
                'App Summary\nJava Heap: 32000\n Native Heap: 6000\n TOTAL PSS: 105000 TOTAL RSS: 106000',
                'Total frames rendered: 400\nJanky frames: 12 (3.0%)\n95th percentile: 14ms', active]
        with patch.object(device, 'shell', side_effect=fake):
            data = device.snapshot()
        self.assertEqual(105000, data['total_pss_kb'])
        self.assertEqual(14, data['ui_p95_ms'])
        self.assertEqual(12, data['ui_janky_frames'])
        self.assertTrue(data['speed_profile_observed'])
        self.assertNotIn('synthetic-marker', json.dumps(data))

    def test_wrong_foreground_stops_read(self):
        with patch.object(device, 'shell', return_value='mResumedActivity: another.app/.Main') as shell:
            with self.assertRaises(RuntimeError):
                device.snapshot()
            shell.assert_called_once()

    def test_benchmark_stats_are_scoped_to_test_package(self):
        test_id = 'com.buddyhug.couchside.benchmark'
        activity = 'topResumedActivity=ActivityRecord{abc u0 ' + test_id + '/com.buddyhug.couchside.MainActivity}'
        fake = [activity, '30', 'versionCode=1', 'App Summary\n TOTAL PSS: 75890',
                'Total frames rendered: 100', activity]
        with patch.object(device, 'shell', side_effect=fake) as shell:
            self.assertEqual(75890, device.snapshot(device.BENCHMARK_PACKAGE)['total_pss_kb'])
            self.assertEqual([call.args for call in shell.call_args_list[2:5]],
                             [('dumpsys', name, test_id) for name in ('package', 'meminfo', 'gfxinfo')])
        with patch.object(device, 'shell', return_value=activity):
            self.assertFalse(device.foreground())

    def test_benchmark_rejects_normal_app_and_other_lookalikes(self):
        for app in [device.PACKAGE, 'other.' + device.BENCHMARK_PACKAGE, device.BENCHMARK_PACKAGE + '.demo']:
            with patch.object(device, 'shell', return_value=f'mResumedActivity: {app}/.MainActivity') as shell:
                with self.assertRaises(RuntimeError):
                    device.snapshot(device.BENCHMARK_PACKAGE)
                shell.assert_called_once()
