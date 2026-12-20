import json
import tempfile
import unittest
from unittest.mock import patch

import httpx

import compare
from score import p95, quality, usage


class ComparisonTest(unittest.TestCase):
    def test_rejection_and_invalid_responses_do_not_merge(self):
        for answer in [0, 1, 2, True, "1", None]:
            with self.subTest(answer=answer):
                def respond(req):
                    request = json.loads(req.content)
                    self.assertEqual([0, 1], request["response_format"]["json_schema"]["schema"]
                                     ["properties"]["choice"]["enum"])
                    return httpx.Response(200, json={
                        "model": "gpt-4o-mini-2024-07-18", "usage": {"total_tokens": 7},
                        "choices": [{"message": {"content": json.dumps({"choice": answer})},
                                     "finish_reason": "stop"}]})

                with httpx.Client(transport=httpx.MockTransport(respond), base_url=compare.BASE) as client:
                    choice, info = compare.review(client, "gpt-4o-mini", "질문", ["후보"])
                    valid = type(answer) is int and answer in (0, 1)
                    self.assertEqual(answer if valid else 0, choice)
                    self.assertEqual(not valid, "error" in info)

    def test_rate_limit_is_visible(self):
        transport = httpx.MockTransport(lambda _: httpx.Response(429))
        with httpx.Client(transport=transport, base_url=compare.BASE) as client:
            choice, info = compare.review(client, "gpt-4o", "질문", ["후보"])
        self.assertEqual(0, choice)
        self.assertEqual((1, 1, 1, 0), usage([info])[:4])

    def test_contaminated_group_and_different_rooms(self):
        def line(i, group):
            return {"i": i, "group": group, "top": [group] if group != i else []}

        rows = [line(i, g) for i, g in enumerate([0, 1, 0, 0, 4, 0])]
        self.assertEqual(((1, 3, 4), (2, 6, 6), [3, 5]), quality(rows, 1))
        self.assertRaises(ValueError, quality, rows, 2)
        self.assertEqual(((1, 1, 1), (1, 1, 1), []), quality(rows[:3], 2))
        self.assertEqual(19, p95(range(20, 0, -1)))

    def test_pinned_rules_and_sequential_replay(self):
        with tempfile.TemporaryDirectory() as folder:
            compare.compile_rules(folder)
            with compare.matcher(folder) as java:
                self.assertNotIn("12345678", java("번호 12345678은?"))
            texts = ["행사장 어디예요?", "행사장 어디예요?", "장소 알려주세요", "휴식 시간은?"]
            matrix = [[1], [1], [.41, .41], [.2, .2, .2]]
            with patch("compare.review", return_value=(1, {})) as review:
                rows = compare.replay(folder, None, "gpt-4o", texts, matrix, range(4))
                review.assert_called_once_with(None, "gpt-4o", texts[2], [texts[0]])
                self.assertEqual([0, 0, 0, 3], [r["group"] for r in rows])
            for name, (sample, rooms) in compare.cases().items():
                empty = [{"i": i, "group": i, "top": []} for i in range(len(sample))]
                joins, pairs, _ = quality(empty, rooms)
                self.assertEqual((33, 33) if name == "two" else (40, 60), (joins[2], pairs[2]))
