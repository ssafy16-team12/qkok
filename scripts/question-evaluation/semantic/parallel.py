"""QA-125. large + GPT-4o mini 순차/병렬 비교. --live 실행 시 GMS 크레딧 사용."""
import argparse
from concurrent.futures import ThreadPoolExecutor
from itertools import batched
import json
import math
from pathlib import Path
import tempfile
from time import monotonic

from compare import (PROMPT, RULES, candidates, cases, compile_rules, connect, embed,
                     matcher, replay, request, source)
from score import report

MODEL = "gpt-4o-mini"
BATCH = 5
CONCURRENCY = 4


def unique_fields(pairs):
    result = dict(pairs)
    if len(result) != len(pairs):
        raise ValueError("Duplicate ID")
    return result


def review_batch(client, texts, batch):
    """한 행사에서만 모은 질문별로 허용된 후보 번호가 다르다."""
    if not 1 <= len(batch) <= BATCH or len(dict(batch)) != len(batch):
        raise ValueError("Invalid batch")
    payload = {}
    fields = {}
    for i, options in batch:
        key = f"q{i}"
        payload[key] = {"질문": texts[i], "후보": {str(n): texts[g] for n, g in enumerate(options, 1)}}
        fields[key] = {"type": "integer", "enum": list(range(len(options) + 1))}
    schema = {"type": "object", "properties": fields, "required": list(fields), "additionalProperties": False}
    data, info = request(client, "chat/completions", MODEL, temperature=0, messages=[
        {"role": "system", "content": PROMPT + "\n각 ID를 독립적으로 판단한다. 다른 ID의 후보는 무시한다. 후보가 하나여도 대상이 다르면 0이다."},
        {"role": "user", "content": json.dumps(payload, ensure_ascii=False)}],
        response_format={"type": "json_schema", "json_schema": {
            "name": "reviews", "strict": True, "schema": schema}})
    info["ids"] = [i for i, _ in batch]
    if data is not None:
        try:
            answer = data["choices"][0]
            values = json.loads(answer["message"]["content"], object_pairs_hook=unique_fields)
            if (answer["finish_reason"] == "stop" and isinstance(values, dict) and values.keys() == fields.keys()
                    and all(type(v) is int and v in fields[k]["enum"] for k, v in values.items())):
                return {i: values[f"q{i}"] for i, _ in batch}, info
        except (ValueError, TypeError, KeyError, IndexError):
            pass
        info["error"] = "InvalidBatch"
    return {}, info


def eligible(java, texts, matrix, groups, blocked, i):
    ranked, nearest, rule = candidates(java, texts, matrix[i], groups, i)
    top = ranked[:3]
    # 대표뿐 아니라 이미 묶인 다른 질문과도 답변 조건이 충돌하면 거절한다.
    options = tuple(g for g in top if nearest[g] >= .35 and blocked[i].isdisjoint(groups[g]))
    return top, rule if rule in options else -1, options


def confirmed(i, pending, options):
    """후보가 줄거나 순서가 바뀌면 최초 요청의 대표 ID로 확인한다."""
    if i not in pending:
        return -1, True
    original, job = pending[i]
    if not set(options).issubset(original):
        return -1, True
    values, _ = job.result()
    choice = values.get(i, 0)
    if not choice:
        return -1, False
    selected = original[choice - 1]
    return (selected, False) if selected in options else (-1, True)


def parallel_room(folder, client, pool, texts, matrix, indices):
    with matcher(folder) as java:
        start = monotonic()
        guards = java("@guard", "v1", *(texts[i] for i in indices)).split(",")
        blocked = {i: {j for j, flag in zip(indices, row, strict=True) if flag == "1"}
                   for i, row in zip(indices, guards, strict=True)}

        # Java만으로 임시 배정해 서로 독립적인 판정 요청을 준비한다. 아직 결과를 확정하지 않는다.
        provisional = {}
        queries = []
        for i in indices:
            _, rule, options = eligible(java, texts, matrix, provisional, blocked, i)
            if rule == -1 and options:
                queries.append((i, options))
            provisional.setdefault(i if rule == -1 else rule, []).append(i)

        pending = {}
        futures = []
        for batch in batched(queries, BATCH):
            job = pool.submit(review_batch, client, texts, batch)
            futures.append(job)
            for i, options in batch:
                pending[i] = options, job

        # 응답 순서와 무관하게 앞 질문을 확정한 후 후보를 다시 찾는다.
        groups = {}
        decisions = []
        for i in indices:
            top, rule, options = eligible(java, texts, matrix, groups, blocked, i)
            row = {"i": i, "top": top, "rule": rule}
            group = rule
            if rule == -1 and options:
                group, row["stale"] = confirmed(i, pending, options)
            key = i if group == -1 else group
            groups.setdefault(key, []).append(i)
            row.update(group=key, elapsed=round(1000 * (monotonic() - start), 2))
            decisions.append(row)
        return decisions, [job.result()[1] for job in futures]


def parallel(folder, client, texts, matrix, rooms):
    # 행사별 순서 관리 스레드와 GMS 호출 스레드를 분리한다. 모든 행사가 호출 한도를 공유한다.
    with ThreadPoolExecutor(CONCURRENCY) as pool, ThreadPoolExecutor(rooms) as coordinators:
        jobs = [coordinators.submit(parallel_room, folder, client, pool, texts, matrix,
                                    range(room, len(texts), rooms)) for room in range(rooms)]
        results = [job.result() for job in jobs]
    rows = sorted([r for decisions, _ in results for r in decisions], key=lambda r: r["i"])
    return rows, [info for _, calls in results for info in calls]


def scenarios():
    samples = cases()
    lines = source(RULES, "scripts/question-evaluation/qa-122-check.tsv").splitlines()[1:]
    samples["check"] = ([line.split("\t")[2] for line in lines], 1)
    extra = json.loads(source(RULES, "scripts/question-evaluation/qa-122-cases.json"))
    samples["fresh"] = ([s for topic in extra for s in topic["chats"][:6]], 1)
    if len(samples["check"][0]) != 60 or len(samples["fresh"][0]) != 72:
        raise ValueError("Unexpected fixture")
    return samples


def run(folder, client, name, samples, rooms):
    with matcher(folder) as java:
        texts = [java(s) for s in samples]
    with ThreadPoolExecutor(CONCURRENCY) as pool:
        batches = list(pool.map(lambda offset: embed(client, "large", texts, offset), range(0, len(texts), 5)))
        vectors = [v for batch, _ in batches for v in batch]
        matrix = [[math.sumprod(a, b) for b in vectors] for a in vectors]
        tasks = [pool.submit(replay, folder, client, MODEL, texts, matrix,
                             range(r, len(texts), rooms)) for r in range(rooms)]
        before = sorted([row for job in tasks for row in job.result()], key=lambda row: row["i"])
    after, calls = parallel(folder, client, texts, matrix, rooms)
    return {"case": name, "size": "large", "rooms": rooms, "embedding": [info for _, info in batches],
            "runs": {"before": before, "after": after}, "batches": {"after": calls}}


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--live", type=Path, required=True, help="새 결과 디렉터리. GMS 크레딧 사용")
    args = parser.parse_args()
    args.live.mkdir()
    with tempfile.TemporaryDirectory() as folder, connect() as client:
        compile_rules(folder)
        for name, (samples, rooms) in scenarios().items():
            result = run(folder, client, name, samples, rooms)
            (args.live / f"{name}.json").write_text(json.dumps(result), encoding="utf8")
            report(result)
