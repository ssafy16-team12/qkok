from concurrent.futures import Future
import json
import tempfile
import threading
import unittest
from unittest.mock import patch

import httpx

import compare
import parallel
from score import quality


class ParallelTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = cls.enterClassContext(tempfile.TemporaryDirectory())
        compare.compile_rules(cls.folder)

    def test_reject_conflicts_without_blocking_paraphrases(self):
        pairs = [
            ("행사장 가는 셔틀은 어디서 타죠?", "집에 갈 때 셔틀은 어디서 타죠?", "1"),
            ("참가비가 얼마인가요?", "참가비는 어떻게 결제하죠?", "1"),
            ("출석 마감은 몇 시인가요?", "현장 등록 마감은 몇 시인가요?", "1"),
            ("종이 안내 책자는 어디서 받나요?", "안내 책자 PDF는 어디서 볼 수 있나요?", "1"),
            ("자전거 대여는 어떻게 신청하죠?", "자전거 빌리는 방법은?", "0"),
            ("자전거 대여는 몇 시부터인가요?", "자전거 빌리는 방법은?", "1"),
            ("빈 자리에 앉아도 돼요?", "좌석을 선택해도 되나요?", "0"),
            ("슬라이드 파일 어디서 받죠?", "발표 자료 내려받는 곳이 어디인가요?", "0"),
        ]
        with compare.matcher(self.folder) as java:
            for a, b, flag in pairs:
                with self.subTest(first=a, second=b):
                    rows = java("@guard", "v1", a, b).split(",")
                    self.assertEqual((flag, flag), (rows[0][1], rows[1][0]))

    def test_member_conflict_blocks_even_an_approved_representative(self):
        _, decision, options = parallel.eligible(
            lambda *_: "0", ["A", "B", "C"], [[], [], [.98, .99]], {0: [0, 1]}, {2: {1}}, 2)
        self.assertEqual((-1, ()), (decision, options))

    def test_response_ids_and_local_bounds(self):
        def run(content, finish="stop"):
            def respond(req):
                body = json.loads(req.content)
                self.assertEqual("gpt-4o-mini", body["model"])
                fields = body["response_format"]["json_schema"]["schema"]["properties"]
                self.assertEqual([0, 1], fields["q2"]["enum"])
                self.assertEqual([0, 1, 2], fields["q3"]["enum"])
                return httpx.Response(200, json={"model": body["model"], "usage": {"total_tokens": 20},
                    "choices": [{"message": {"content": content}, "finish_reason": finish}]})

            with httpx.Client(transport=httpx.MockTransport(respond), base_url=compare.BASE) as client:
                return parallel.review_batch(client, ["a", "b", "c", "d"], [(2, (0,)), (3, (0, 1))])

        self.assertEqual({2: 0, 3: 2}, run('{"q3":2,"q2":0}')[0])
        for value in ['{}', '{"q2":1,"q3":0,"q4":1}', '{"q2":1,"q2":0,"q3":1}',
                      '{"q2":2,"q3":0}', '{"q2":true,"q3":1}', '{"q3":1}', 'bad']:
            with self.subTest(response=value):
                choices, info = run(value)
                self.assertEqual({}, choices)
                self.assertEqual("InvalidBatch", info["error"])
        self.assertEqual({}, run('{"q2":1,"q3":1}', "length")[0])
        for batch in [[], [(1, (0,))] * 2, [(i, (0,)) for i in range(1, 7)]]:
            self.assertRaises(ValueError, parallel.review_batch, None, [], batch)

    def test_changed_options_require_original_representative(self):
        job = Future()
        job.set_result(({5: 2}, {}))
        pending = {5: ((1, 2, 3), job)}
        self.assertEqual((2, False), parallel.confirmed(5, pending, (2, 1)))
        self.assertEqual((-1, True), parallel.confirmed(5, pending, (1, 3)))
        self.assertEqual((-1, True), parallel.confirmed(5, pending, (2, 4)))
        self.assertEqual((-1, True), parallel.confirmed(5, {}, (1,)))
        failed = Future()
        failed.set_result(({}, {"status": 429}))
        self.assertEqual((-1, False), parallel.confirmed(5, {5: ((1,), failed)}, (1,)))

    def test_four_shared_slots_ordered_commit_and_room_isolation(self):
        # 양쪽 행사에서 각 13건을 5+5+3으로 요청한다. 첫 요청을 나중 요청보다 늦게 완료시킨다.
        lock = threading.Lock()
        release = threading.Event()
        first_finished = threading.Event()
        active = peak = 0

        def respond(client, texts, batch):
            nonlocal active, peak
            ids = [i for i, _ in batch]
            with lock:
                active += 1
                peak = max(peak, active)
                if active == 4:
                    release.set()
            self.assertTrue(release.wait(5))
            if ids[0] in (2, 3):
                self.assertTrue(first_finished.wait(5))
            else:
                first_finished.set()
            for i, options in batch:
                self.assertTrue(all(j < i and j % 2 == i % 2 for j in options))
            with lock:
                active -= 1
            return {i: 0 for i in ids}, {"ids": ids}

        n = 28
        with patch("parallel.review_batch", side_effect=respond):
            rows, calls = parallel.parallel(self.folder, None, ["문의"] * n, [[.4] * n] * n, 2)
        self.assertEqual(4, peak)
        self.assertEqual([3, 3, 5, 5, 5, 5], sorted(len(c["ids"]) for c in calls))
        self.assertEqual(list(range(2, n)), sorted(i for c in calls for i in c["ids"]))
        self.assertEqual(list(range(n)), [r["group"] for r in rows])
        for room in range(2):
            elapsed = [r["elapsed"] for r in rows[room::2]]
            self.assertEqual(sorted(elapsed), elapsed)
        quality(rows, 2)
