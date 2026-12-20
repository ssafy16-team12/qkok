"""QA-122와 같은 편입·쌍 지표를 계산한다. 정답은 채점할 때만 사용한다."""
import argparse
import json
import math
from pathlib import Path


def p95(values):
    return sorted(values)[math.ceil(len(values) * .95) - 1] if values else None


def quality(rows, rooms):
    joins = correct = possible = tp = fp = positives = 0
    wrong = []
    for i, row in enumerate(rows):
        previous = list(range(i % rooms, i, rooms))
        if row["i"] != i or any(j not in previous or rows[j]["group"] != j for j in row["top"]):
            raise ValueError("Unexpected input order or group candidate")
        if row["group"] != i and row["group"] not in row["top"]:
            raise ValueError("Unknown group")
        truth = {j for j in previous if i // 3 == j // 3}
        members = {j for j in previous if row["group"] == rows[j]["group"]}
        tp += len(members & truth)
        fp += len(members - truth)
        positives += len(truth)
        possible += bool(truth)
        if members:
            joins += 1
            if members <= truth:
                correct += 1
            else:
                wrong.append(i)
    return (correct, joins, possible), (tp, tp + fp, positives), wrong


def show(counts):
    good, found, possible = counts
    precision = f"{100 * good / found:.1f}" if found else "-"
    recall = f"{100 * good / possible:.1f}" if possible else "-"
    return f"{good}/{found}/{possible} {precision}% {recall}%"


def usage(calls):
    errors = sum("error" in c for c in calls)
    limited = sum(c.get("status") == 429 for c in calls)
    tokens = sum(c.get("tokens", 0) for c in calls)
    return len(calls), errors, limited, tokens, p95([c["ms"] for c in calls])


def report(data):
    print(data["case"], data["size"], "embedding", *usage(data["embedding"]))
    for model, rows in data["runs"].items():
        joins, pairs, wrong = quality(rows, data["rooms"])
        calls = data.get("batches", {}).get(model, [r["call"] for r in rows if "call" in r])
        print(model, show(joins), show(pairs), *usage(calls), p95([r["elapsed"] for r in rows]), wrong)
        if model in data.get("batches", {}):
            print("batch sizes", [len(c["ids"]) for c in calls], "stale", [r["i"] for r in rows if r.get("stale")])


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    for path in sorted(parser.parse_args().directory.glob("*.json")):
        report(json.loads(path.read_text(encoding="utf8")))
