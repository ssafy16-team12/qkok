"""QA-184 재현 기록을 다시 채점한다. 같은 행사 내 질문 쌍만 비교한다."""
import csv
from itertools import combinations
from pathlib import Path

from summarize import p95

# 순서별 입력 문자와 정답은 docs/troubleshooting/question-clustering.md에 정의한다.
LABELS = {letter: group for group in ("ABCDEFGIJ", "HT", "KL", "M", "N", "O", "P", "QR", "S")
          for letter in group}
RECORD = Path(__file__).resolve().parents[2] / "qa-184-placement.tsv"


def score(rows):
    true_positive = false_positive = false_negative = 0
    delays = []
    for row in rows:
        labels = [LABELS[letter] for letter in row["input"].replace(",", "")]
        groups = row["groups"].split(",")
        times = list(map(int, row["milliseconds"].split(",")))
        if len(groups) != len(labels) or len(times) != len(labels):
            raise ValueError(f"행사 기록 누락 {row['run']} {row['input']}")
        delays.extend(times)
        for i, j in combinations(range(len(groups)), 2):
            same = labels[i] == labels[j]
            together = groups[i] == groups[j]
            true_positive += same and together
            false_positive += not same and together
            false_negative += same and not together
    predicted = true_positive + false_positive
    expected = true_positive + false_negative
    return dict(n=len(delays), tp=true_positive, fp=false_positive, fn=false_negative,
                precision=true_positive / predicted if predicted else None,
                recall=true_positive / expected if expected else None, p95_ms=p95(delays))


if __name__ == "__main__":
    with RECORD.open(encoding="utf-8") as stream:
        trials = list(csv.DictReader(stream, delimiter="\t"))
    for version in ("before", "after"):
        data = [r for r in trials if r["version"] == version]
        print(version, "전체", score(data))
        print(version, "3~5건", score(r for r in data if len(r["input"].replace(",", "")) <= 5))
        print(version, "20건", score(r for r in data if len(r["input"].replace(",", "")) == 20))
