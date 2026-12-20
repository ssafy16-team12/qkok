"""PR 병합 결과에서 사라진 상세 SPEC 내용을 GitHub Actions에 알린다."""

import argparse
from collections import Counter
from dataclasses import dataclass
import os
from pathlib import Path
import re
import subprocess

SPEC = "docs/requirements/SPEC.md"
LINE_LIMIT = 10
BLOCK_LIMIT = 3
RECORD_LIMIT = 2
# SPEC의 구현 메모, 마이그레이션, 작업 ID가 붙은 설계 제목.
RECORD = re.compile(r"^\[구현[,\]]|^\[?Flyway V\d+|^.{0,80}\([A-Z]+-\d+\)$")
SECTION = re.compile(r"^#{1,6}\s+(\d+(?:\.\d+)*)(?:\.|\s|$)")


@dataclass(frozen=True)
class Line:
    number: int
    section: str
    block: int
    text: str


def lines(markdown):
    section = "서두"
    block = 0
    for number, raw in enumerate(markdown.splitlines(), 1):
        text = " ".join(raw.split())
        if not text:
            block += 1
            continue
        if match := SECTION.match(text):
            section = match[1][:24]
        # 표 구분선과 코드 펜스 등은 내용으로 세지 않는다.
        if text.startswith(("```", "~~~")) or not any(c.isalnum() for c in text):
            continue
        yield Line(number, section, block, text)


def compare(before, after):
    if before is None or before == after:
        return None
    if after is None:
        return "상세 SPEC 파일이 삭제되거나 경로가 변경됐습니다."

    if before.split() == after.split():
        return None

    original = list(lines(before))
    # 순서를 무시하되 같은 줄이 여러 번 나오면 등장 횟수만큼만 보존으로 인정한다.
    remaining = Counter(line.text for line in lines(after))
    if original and not remaining:
        return "상세 SPEC의 기존 내용이 모두 사라졌습니다."
    missing = []
    kept_blocks = set()
    for line in original:
        if remaining[line.text]:
            remaining[line.text] -= 1
            kept_blocks.add(line.block)
        else:
            missing.append(line)

    blocks = {line.block for line in missing} - kept_blocks
    records = [line for line in missing if RECORD.match(line.text.lstrip("-* ").rstrip("*"))]
    if len(missing) < LINE_LIMIT and len(blocks) < BLOCK_LIMIT and len(records) < RECORD_LIMIT:
        return None

    # 문서 원문을 출력하지 않고 기준 파일의 절 번호와 행만 남긴다.
    locations = {}
    for line in records + missing:
        locations.setdefault(line.section, line.number)
    samples = ", ".join(f"{s} (L{n})" for s, n in list(locations.items())[:8])
    return (f"기존 {len(missing)}줄이 삭제 또는 수정됐습니다. "
            f"전체가 바뀐 문단 {len(blocks)}개, 구현 기록 {len(records)}개. "
            f"기준 SPEC 확인 위치(최대 8곳) — {samples}")


def read_spec(revision):
    entry = subprocess.check_output(["git", "ls-tree", revision, "--", SPEC])
    if not entry:
        return None
    mode, kind, oid = entry.split(b"\t", 1)[0].split()
    if kind != b"blob" or mode == b"120000":
        return None
    return subprocess.check_output(["git", "cat-file", "blob", oid]).decode("utf-8-sig")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base")
    parser.add_argument("target")
    args = parser.parse_args()
    warning = compare(read_spec(args.base), read_spec(args.target))
    if warning:
        print(f"::warning file={SPEC},title=SPEC 변경 확인::{warning}")
        result = f"**확인 필요** — {warning}\n\n의도한 개정인지 확인하고 누락된 기록은 복구해 주세요."
    else:
        result = "기준을 넘는 삭제 또는 변경이 없습니다."
    print(result)
    if summary := os.getenv("GITHUB_STEP_SUMMARY"):
        with Path(summary).open("a", encoding="utf-8") as output:
            output.write(f"## 상세 SPEC 변경 검사\n\n{result}\n\n"
                         "줄 번호는 병합 전 기준 브랜치의 위치입니다. 경고는 병합을 차단하지 않습니다.\n")


if __name__ == "__main__":
    main()
