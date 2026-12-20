import unittest

from summarize import p95, stats


def sample(i, latency, group):
    return dict(index=i, id=i, saved=.1, registered=.2, embedded=.4, grouped=latency, group=group,
                stage="GROUPED" if latency else "FAILED")


def trial(rows, expected):
    return dict(rows=rows, expected=expected, events=["QA_CALL review 3 200 900", "QA_CALL classify 1 429 100"])


class SummaryTest(unittest.TestCase):
    def test_incomplete_questions_stay_in_denominator(self):
        rows = [sample(i, 2, i) for i in range(18)] + [sample(18, None, None)]
        result = stats([trial(rows, 20)], 5)
        self.assertEqual(2, result["observed_p95"]["grouped"])
        self.assertFalse(result["meets"])
        self.assertEqual(18, result["passed"])
        self.assertEqual(1, result["calls"]["429"])

    def test_nearest_rank_and_exact_boundary(self):
        self.assertEqual(19, p95(range(20, 0, -1)))
        result = stats([trial([sample(i, 5, i) for i in range(19)], 20)], 5)
        self.assertTrue(result["meets"])
        self.assertEqual(5, result["p95"])

    def test_no_cross_run_joins_and_mixed_group(self):
        rows = [sample(0, 2, 10), sample(1, 2, 20), sample(2, 3, 10),
                sample(3, 3, 20), sample(4, 4, 30), sample(5, 6, 20)]
        result = stats([trial(rows, 6), trial(rows, 6)], 5)
        self.assertEqual([2, 6, 4], result["joins"])
        self.assertEqual(2, result["late"])
        self.assertFalse(result["meets"])
