import unittest

from score_placement import score


class PlacementTest(unittest.TestCase):
    def test_counts_pairs_within_each_event_only(self):
        samples = [
            dict(input="A,B,C", groups="1,1,2", milliseconds="120,80,100"),
            dict(input="AAH", groups="1,1,1", milliseconds="130,100,110"),
        ]
        self.assertEqual(dict(n=6, tp=2, fp=2, fn=2, precision=.5, recall=.5, p95_ms=130),
                         score(samples))

    def test_all_separate_has_no_precision_and_zero_recall(self):
        result = score([dict(input="AB", groups="1,2", milliseconds="100,120")])
        self.assertIsNone(result["precision"])
        self.assertEqual(0, result["recall"])

    def test_rejects_missing_result(self):
        with self.assertRaises(ValueError):
            score([dict(run=1, input="ABB", groups="1,1", milliseconds="10,20")])
