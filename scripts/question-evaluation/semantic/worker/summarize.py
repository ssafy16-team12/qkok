"""채팅 단위 p95와 같은 행사 안의 편입 정답을 재계산한다. 미완료는 목표 미충족으로 센다."""
from collections import Counter
import json
import math
from pathlib import Path
import sys


def p95(samples):
    return sorted(samples)[math.ceil(len(samples) * .95) - 1] if samples else None


def stats(trials, target):
    expected = passed = joined = correct = possible = late = 0
    calls = Counter()
    stages = Counter()
    extra = Counter()
    delays = {field: [] for field in ["saved", "registered", "embedded", "grouped", "after_embedding"]}
    for trial in trials:
        rows = trial["rows"]
        n = trial["expected"]
        expected += n
        # 각 표본은 같은 정답 3문장이 두 방에 번갈아 들어간다. 누락이 있어도 분모는 유지한다.
        possible += n // 3
        members = {}
        for row in sorted(rows, key=lambda item: item["id"]):
            stages[row["stage"]] += 1
            for field in ("saved", "registered", "embedded", "grouped"):
                if row[field] is not None:
                    delays[field].append(row[field])
            if row["grouped"] is None:
                continue
            if row["grouped"] <= target:
                passed += 1
            else:
                late += 1
            delays["after_embedding"].append(row["grouped"] - row["embedded"])
            previous = members.setdefault(row["group"], [])
            label = row["index"] % 2, row["index"] // 3
            if previous:
                joined += 1
                correct += all(other == label for other in previous)
            previous.append(label)
        for line in trial["events"]:
            if line.startswith("QA_CALL "):
                _, stage, size, status, _ = line.split()
                calls[stage] += 1
                calls[stage + "_items"] += int(size)
                calls["errors"] += status != "200"
                calls["429"] += status == "429"
            else:
                extra[line] += 1
    complete = len(delays["grouped"])
    elapsed = delays["grouped"] + [math.inf] * (expected - complete)
    return dict(expected=expected, complete=complete, passed=passed, late=late,
                p95=p95(elapsed), target=target, meets=p95(elapsed) <= target,
                observed_p95={k: p95(v) for k, v in delays.items()},
                joins=[correct, joined, possible], calls=dict(calls), stages=dict(stages), extra=dict(extra))


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    bursts = []
    for path in sorted(folder.glob("*.json")):
        trial = json.loads(path.read_text())
        if trial["preset"] == "smoke":
            continue
        print(path.stem, trial["counts"], trial["duration"], trial["pending"],
              stats([trial], 5 if trial["preset"] == "normal" else 10))
        if trial["preset"] == "burst" and trial["mixed"]:
            bursts.append(trial)
    if bursts:
        print("burst pooled", stats(bursts, 10))
