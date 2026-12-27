import unittest

from verify import EVENT, verify


class VerifyTest(unittest.TestCase):
    def setUp(self):
        labels = dict(media='LIVE', stream='TS', profile='BALANCED')
        events = [dict(labels, type=kind, atMs=time, player=1, selection=1, attempt=1)
                  for kind, time in [('SELECT', 0), ('OPEN', 100), ('PREPARE', 100), ('FIRST_FRAME', 420)]]
        counts = dict.fromkeys(EVENT, 0)
        for row in events:
            counts[row['type']] += 1
        self.sample = dict(labels, action='STEP', player=1, attempts=1, selection=1,
                           startMs=0, elapsedMs=420, outcome='FIRST_FRAME')
        self.report = dict(durationMs=420, pending=0, stallMs=0, droppedFrames=0,
                           evictedEvents=0, evictedSamples=0, samples=[self.sample], events=events, counts=counts)
        self.data = dict(version=1, report=self.report,
                         retainedFrameStats=[dict(labels, action='STEP', frames=1, medianMs=420, p95Ms=420)])

    def test_valid(self):
        self.assertEqual(verify(self.data)['counts']['SELECT'], 1)

    def test_unknown_fields_rejected(self):
        self.sample['url'] = 'https://example.invalid/?auth=synthetic-marker'
        with self.assertRaises(ValueError):
            verify(self.data)

    def test_no_free_text_in_labels(self):
        self.report['events'][0]['stream'] = 'synthetic-marker'
        with self.assertRaises(ValueError):
            verify(self.data)

    def test_incomplete_counts_rejected(self):
        self.report['pending'] = 1
        with self.assertRaises(ValueError):
            verify(self.data)

    def test_wrong_percentile_rejected(self):
        self.data['retainedFrameStats'][0]['p95Ms'] = 999
        with self.assertRaises(ValueError):
            verify(self.data)
