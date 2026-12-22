import tempfile
import unittest
from pathlib import Path

import check_lint_report


class CheckLintReportTest(unittest.TestCase):
    def test_counts_issues_and_enforces_budget(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "lint-results.xml"
            report.write_text(
                '<issues><issue severity="Warning"/><issue severity="Warning"/>'
                '<issue severity="Warning"/></issues>',
                encoding="utf-8",
            )
            self.assertEqual((0, 3), check_lint_report.lint_issue_counts(report))
            self.assertEqual(0, check_lint_report.main([str(report), "--max-warnings", "3"]))
            self.assertEqual(1, check_lint_report.main([str(report), "--max-warnings", "2"]))

    def test_errors_fail_even_when_warning_budget_is_not_exceeded(self):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory) / "lint-results.xml"
            report.write_text('<issues><issue severity="Error"/></issues>', encoding="utf-8")
            self.assertEqual(1, check_lint_report.main([str(report), "--max-warnings", "260"]))

    def test_missing_report_is_an_error(self):
        self.assertEqual(
            2,
            check_lint_report.main(["/not/a/real/lint-report.xml"]),
        )


if __name__ == "__main__":
    unittest.main()
