import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

from check_spec import compare, SPEC


class ChangeDetectionTest(unittest.TestCase):
    def test_move_and_line_endings(self):
        before = "\n\n".join(f"문단 {n}" for n in range(20))
        after = "\r\n\r\n".join(f"  문단   {n}" for n in reversed(range(20)))
        self.assertIsNone(compare(before, after))

    def test_rewrap(self):
        text = " ".join(f"단어{n}" for n in range(20))
        self.assertIsNone(compare(text.replace(" ", "\n"), text))

    def test_minor_edit_and_addition(self):
        self.assertIsNone(compare("시작\n\n내용", "시작\n\n개정\n\n추가"))
        self.assertIsNone(compare(None, "새 SPEC"))

    def test_deleted_file_and_empty_content(self):
        self.assertIsNotNone(compare("내용", None))
        self.assertIsNotNone(compare("내용", "\n---\n```\n"))

    def test_replacement_with_no_net_loss(self):
        old = "\n".join(f"| 기존 {n} |" for n in range(10))
        self.assertIn("10줄", compare(old, old.replace("기존", "다른")))

    def test_partial_block_and_duplicates(self):
        self.assertIsNone(compare("유지\n" + "중복\n" * 10, "유지\n중복\n"))
        self.assertIn("10줄", compare("유지\n" + "중복\n" * 11, "유지\n중복\n"))

    def test_three_blocks(self):
        self.assertIn("문단 3개", compare("첫째\n\n둘째\n\n셋째\n\n유지", "유지"))

    def test_two_records_in_one_block(self):
        old = "### 6.5 변경\n**[Flyway V13](path)**\n- **[구현, CHAT-02]** 설명"
        result = compare(old, "### 6.5 변경")
        self.assertIn("구현 기록 2개", result)
        self.assertIn("6.5 (L2)", result)

    def test_record_title_and_no_raw_markdown(self):
        old = "### 16.8 ::error::문서\n**재판정 (QA-127)**\n**Flyway V6**"
        result = compare(old, "대체 내용")
        self.assertIn("구현 기록 2개", result)
        self.assertNotIn("::error", result)


class MergeTest(unittest.TestCase):
    def test_merge_warning_and_summary_without_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            def git(*args):
                subprocess.run(["git", *args], cwd=tmp, check=True, capture_output=True)

            git("init", "-b", "develop")
            git("config", "user.name", "Test")
            git("config", "user.email", "test@example.org")
            git("config", "commit.gpgsign", "false")
            path = Path(tmp, SPEC)
            path.parent.mkdir(parents=True)
            path.write_text("기존 문단\n", encoding="utf-8")
            git("add", SPEC)
            git("commit", "-m", "base")
            git("switch", "-c", "feature")
            git("rm", SPEC)
            git("commit", "-m", "delete")
            git("switch", "develop")
            git("merge", "--no-ff", "feature", "-m", "merge")
            summary = Path(tmp, "summary")
            script = Path(__file__).resolve().with_name("check_spec.py")
            run = subprocess.run(
                [sys.executable, str(script), "HEAD^1", "HEAD"],
                cwd=tmp, check=True, capture_output=True, text=True,
                env={**os.environ, "GITHUB_STEP_SUMMARY": str(summary)},
            )
            self.assertIn(f"::warning file={SPEC}", run.stdout)
            self.assertIn("확인 필요", summary.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
