import argparse
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path


def lint_issue_counts(path: Path) -> tuple[int, int]:
    if not path.is_file():
        raise FileNotFoundError(path)
    root = ElementTree.parse(path).getroot()
    issues = list(root.iter("issue"))
    errors = sum(issue.get("severity") in {"Error", "Fatal"} for issue in issues)
    warnings = sum(issue.get("severity") == "Warning" for issue in issues)
    return errors, warnings


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(
        description="Fail when Android lint reports exceed the repository warning budget."
    )
    parser.add_argument("report", type=Path)
    parser.add_argument("--max-warnings", type=int, default=260)
    args = parser.parse_args(argv)

    try:
        errors, warnings = lint_issue_counts(args.report)
    except (FileNotFoundError, ElementTree.ParseError) as failure:
        print(f"Lint report check failed: {failure}", file=sys.stderr)
        return 2

    print(f"Android lint: {errors} errors, {warnings} warnings; warning budget: {args.max_warnings}")
    if errors:
        print(f"Android lint error(s) found: {errors}", file=sys.stderr)
        return 1
    if warnings > args.max_warnings:
        print(
            f"Lint warning budget exceeded by {warnings - args.max_warnings}",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
