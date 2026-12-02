#!/usr/bin/env python3
"""Turn a ktlint JSON report into GitHub annotations, failing only on new code.

The game code predates ktlint and is edited concurrently on other branches, so a
line-number baseline would constantly go stale. Instead, findings on lines that
this change adds or modifies (git diff against BASE) are error annotations and
fail the job; findings on untouched lines are only listed in the log/summary.

Usage: ktlint_gate.py <ktlint-report.json> [BASE_REF]
Without BASE_REF nothing fails (report only; used by scheduled runs).
"""
import json
import os
import re
import subprocess
import sys


def changed_lines(base: str) -> dict[str, set[int]]:
    diff = subprocess.run(
        ["git", "diff", "--unified=0", "--no-color", f"{base}...HEAD", "--", "*.kt", "*.kts"],
        check=True, capture_output=True, text=True,
    ).stdout
    result: dict[str, set[int]] = {}
    current = None
    for line in diff.splitlines():
        if line.startswith("+++ "):
            path = line[4:]
            current = path[2:] if path.startswith("b/") else None
            if current:
                result.setdefault(current, set())
        elif line.startswith("@@") and current:
            m = re.search(r"\+(\d+)(?:,(\d+))?", line)
            start, count = int(m.group(1)), int(m.group(2) or "1")
            result[current].update(range(start, start + count))
    return result


def main() -> int:
    report_path = sys.argv[1]
    base = sys.argv[2] if len(sys.argv) > 2 and sys.argv[2] else None
    with open(report_path, encoding="utf-8") as f:
        report = json.load(f)

    touched = changed_lines(base) if base else {}
    root = os.getcwd() + os.sep
    new, old = 0, 0
    for entry in report:
        path = entry["file"].removeprefix(root)
        for err in entry["errors"]:
            msg = f"{err['message']} ({err['rule']})".replace("%", "%25").replace("\n", " ")
            is_new = err["line"] in touched.get(path, ())
            new += is_new
            old += not is_new
            if is_new:
                print(f"::error file={path},line={err['line']},col={err['column']},title=ktlint::{msg}")
            else:  # plain log line: keeps PR annotations focused on new code
                print(f"(pre-existing) {path}:{err['line']}:{err['column']}: {msg}")

    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    text = (
        f"### ktlint\n\n- New findings on changed lines: **{new}**\n"
        f"- Pre-existing findings on untouched lines: {old} (not blocking)\n"
        f"- Compared against: `{base or 'n/a (report only)'}`\n"
    )
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(text)
    print(text)
    if new:
        print("Fix with: ktlint --format <file> (see docs/CI.md)")
    return 1 if new else 0


if __name__ == "__main__":
    sys.exit(main())
