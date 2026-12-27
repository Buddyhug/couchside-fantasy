import copy
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

from compare import Unmatched, compare
from verify import EVENT, load, verify

ROOT = Path(__file__).parent
COMMITS = ('abcdef1', 'aaaaaaa')


def trace(player=1, profile='BALANCED', outcomes=('FIRST_FRAME',), elapsed=1240):
    common = dict(media='LIVE', stream='TS', profile=profile)
    counts = dict.fromkeys(EVENT, 0)
    samples, events = [], []
    for i, outcome in enumerate(outcomes):
        start = 10000 + 3000 * i
        sample = dict(common, selection=i+1, player=player, startMs=start, prepareMs=450, readyMs=1000,
                      elapsedMs=elapsed, action='STEP', attempts=1, outcome=outcome)
        samples.append(sample)
        for kind, at in (('SELECT', start), ('OPEN', start+450), ('PREPARE', start+450),
                         ('READY', start+1000), (outcome, start+elapsed)):
            events.append(dict(common, player=player, selection=i+1, attempt=i+1, type=kind, atMs=at))
            counts[kind] += 1
    stats = [] if not counts['FIRST_FRAME'] else [
        dict(common, action='STEP', frames=counts['FIRST_FRAME'], medianMs=elapsed, p95Ms=elapsed)]
    return dict(version=1, retainedFrameStats=stats,
                report=dict(durationMs=events[-1]['atMs'], counts=counts, samples=samples, events=events,
                            pending=0, evictedSamples=0, evictedEvents=0, stallMs=0, droppedFrames=0))


class ComparisonTest(unittest.TestCase):
    def test_first_picture_and_preparation_are_relative_to_selection(self):
        group = compare(trace(), trace(player=7, elapsed=1100), COMMITS)['groups'][0]
        self.assertEqual(group['before']['picture']['medianMs'], 1240)
        self.assertEqual(group['before']['prepare']['medianMs'], 450)
        self.assertEqual(group['change']['picture']['p95Ms'], -140)
        self.assertEqual(group['change']['prepare']['medianMs'], 0)

    def test_preset_comparison_requires_same_commit(self):
        a, b = trace(), trace(profile='STEADY')
        self.assertEqual(compare(a, b, ('abcdef1', 'abcdef1'), 'preset')['presets'], ['BALANCED', 'STEADY'])
        for args in [(a, b, COMMITS, 'preset'), (a, a, COMMITS, 'preset'), (a, b, COMMITS),
                     (a, a, ('abcdef1', 'abcdef1234')), (a, a, ('someone', 'unknown'))]:
            with self.assertRaises(Unmatched):
                compare(*args)

    def test_failed_cancelled_and_radio_selections_are_counted_separately(self):
        new = trace(outcomes=('AUDIO_ONLY', 'CANCELLED', 'FAILED'))
        old = trace(outcomes=('FIRST_FRAME',)*3)
        new['report']['samples'][0]['attempts'] = 2
        group = compare(old, new, COMMITS)['groups'][0]
        self.assertTrue(group['unequalFrameCounts'])
        self.assertIsNone(group['change']['picture'])
        for field in ('multipleAttempts', 'audioOnly', 'cancelled', 'failed'):
            self.assertEqual(group['after'][field], 1)

    def test_changed_player_and_mismatched_groups_are_refused(self):
        a = trace(outcomes=('FIRST_FRAME',)*2)
        b = copy.deepcopy(a)
        b['report']['samples'][1]['player'] = 2
        with self.assertRaisesRegex(Unmatched, 'player changed'):
            compare(a, b, COMMITS)
        with self.assertRaisesRegex(Unmatched, 'counts differ'):
            compare(a, trace(), COMMITS)
        b = trace()
        b['report']['samples'][0]['action'] = b['retainedFrameStats'][0]['action'] = 'FULL'
        with self.assertRaisesRegex(Unmatched, 'counts differ'):
            compare(trace(), b, COMMITS)

    def test_pending_or_evicted_samples_are_rejected_but_a_short_event_ring_is_normal(self):
        full = load(ROOT / 'usb/synthetic-trace.json')
        group = compare(full, full, COMMITS)['groups'][0]
        self.assertEqual(group['before']['frames'], 500)
        for field in ('pending', 'evictedSamples'):
            doc = copy.deepcopy(full)
            report = doc['report']
            report['counts']['SELECT'] += 1
            report['evictedEvents'] += 1
            report[field] += 1
            if field == 'evictedSamples':
                report['evictedEvents'] += 1
                report['counts']['FAILED'] += 1
            with self.assertRaisesRegex(Unmatched, 'Incomplete'):
                compare(full, doc, COMMITS)

    def test_invalid_schema_and_missing_preparation_are_rejected(self):
        for key, bad in [('version', True), ('version', 1.0), ('retainedFrameStats', {})]:
            with self.assertRaises(ValueError):
                verify(dict(trace(), **{key: bad}))
        doc = trace()
        doc['report']['durationMs'] -= 1
        with self.assertRaises(ValueError):
            verify(doc)
        doc = trace()
        doc['report']['samples'][0].pop('prepareMs')
        with self.assertRaisesRegex(Unmatched, 'preparation'):
            compare(doc, trace(), COMMITS)

    def test_rejected_file_contents_and_paths_are_never_echoed(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / 'private-name.json'
            data = trace()
            data['report']['samples'][0]['url'] = 'private-name'
            for text in (json.dumps(data), '{"private-name": 0,"private-name": 1}'):
                path.write_text(text, encoding='utf-8')
                result = subprocess.run([sys.executable, '-B', str(ROOT / 'compare.py'), str(path), str(path),
                                         '--builds', *COMMITS], capture_output=True, text=True)
                self.assertNotEqual(result.returncode, 0)
                self.assertNotIn('private-name', result.stdout + result.stderr)
                self.assertIn('Rejected', result.stderr)
