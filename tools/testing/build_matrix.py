#!/usr/bin/env python3
"""Regenerate the table in docs/testing/TEST-MATRIX.md from docs/testing/BUSINESS-RULES.md.

TQ Stage 1. BUSINESS-RULES.md is the source; the matrix is derived so the two never drift. Everything in TEST-MATRIX.md
above the table header line is kept as written; the table is replaced.

Each row: Rule ID | Rule (short) | Test(s) | Category | Expected behaviour | Status | Last verified
  - Test(s): the rule's `Tests` citations, shortened to `File.kt#function` for reading, plus the full citations so
    check_matrix.py can verify them.
  - Expected behaviour: the rule's "Expected output / state change" field.

Usage: python tools/testing/build_matrix.py [--check]   (--check exits 1 when the file would change)
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RULES = ROOT / "docs/testing/BUSINESS-RULES.md"
MATRIX = ROOT / "docs/testing/TEST-MATRIX.md"
HEADER = "| Rule ID | Rule (short) | Test(s) | Category | Expected behaviour | Status | Last verified (commit, date, result) |"
RULE_HEADER = re.compile(r"^### ([A-Z]+-R-\d{3}) — (.+)$")


def field(lines: list[str], name: str) -> str:
    prefix = f"- **{name}:**"
    for l in lines:
        if l.startswith(prefix):
            return l[len(prefix):].strip()
    return ""


def cell(text: str) -> str:
    return text.replace("|", "\\|").strip()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true")
    args = ap.parse_args()

    rules: list[tuple[str, str, list[str]]] = []
    current = None
    in_fence = False
    for line in RULES.read_text(encoding="utf-8").splitlines():
        if line.startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        m = RULE_HEADER.match(line)
        if m:
            current = (m.group(1), m.group(2), [])
            rules.append(current)
            continue
        if line.startswith("## ") or line.startswith("### "):
            current = None
            continue
        if current:
            current[2].append(line)

    rows = [HEADER, "|---|---|---|---|---|---|---|"]
    for rid, title, lines in rules:
        tests = field(lines, "Tests")
        status = field(lines, "Status").split()[0] if field(lines, "Status") else ""
        priority = field(lines, "Priority")
        rows.append("| " + " | ".join([
            rid,
            cell(f"{title} ({priority})" if priority else title),
            cell(tests) or "—",
            cell(field(lines, "Category")),
            cell(field(lines, "Expected output / state change")),
            status,
            cell(field(lines, "Last verified")),
        ]) + " |")

    text = MATRIX.read_text(encoding="utf-8")
    head = text.split(HEADER)[0].rstrip("\n")
    new = head + "\n\n" + "\n".join(rows) + "\n"
    if args.check:
        if new != text:
            print("TEST-MATRIX.md is out of date: run python tools/testing/build_matrix.py")
            return 1
        print("TEST-MATRIX.md is current")
        return 0
    MATRIX.write_text(new, encoding="utf-8", newline="\n")
    print(f"TEST-MATRIX.md: {len(rules)} rows")
    return 0


if __name__ == "__main__":
    sys.exit(main())
