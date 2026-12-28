#!/usr/bin/env python3
"""Check docs/testing/BUSINESS-RULES.md and docs/testing/TEST-MATRIX.md against the code.

Stage 1 of docs/plans/TESTING-INFRASTRUCTURE-PLAN.md. Exits 0 when every check passes, 1 otherwise.

What it checks
  1. Rule IDs (`### AREA-R-nnn — title`) are unique and well formed.
  2. Every `Enforced at` reference `path:line` names a file that exists, and the line is within the file.
  3. Every cited test `path#function` names a file that exists and a function declared in it, either as
     "fun name(" or as a backtick name "fun `name`". Test citations appear in the rule's `Tests` field
     and in the matrix's Test(s) column.
  4. Every matrix row's rule ID exists in BUSINESS-RULES.md, and every rule has at least one matrix row.
  5. Every rule has a Status field with an allowed value.

Citation formats (both inside backticks):
  enforcing code: `server/master/src/main/kotlin/.../OrgJoinRequests.kt:120`
  test:           `server/master/src/test/kotlin/.../OrgJoinRequestsTest.kt#acceptingNeverMintsAnAdministrator`
A test cited as `TEST-BACKLOG:<ID>` is a device test; the checker verifies that the ID exists in
docs/testing/TEST-BACKLOG.md.

Usage: python tools/testing/check_matrix.py [--root <repo root>]
"""
from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

RULE_HEADER = re.compile(r"^### ([A-Z]+-R-\d{3}) — (.+)$")
ANY_RULE_LIKE = re.compile(r"^### ([A-Z]+-R-[^ ]+)")
ENFORCED_REF = re.compile(r"`([^`\s]+\.(?:kt|kts|js|mjs|py|sh|sql|xml|html|yml)):(\d+)`")
TEST_REF = re.compile(r"`([^`\s]+\.(?:kt|mjs|js|py))#([^`]+)`")
BACKLOG_REF = re.compile(r"`TEST-BACKLOG:([A-Z0-9][A-Z0-9-]*)`")
STATUS_LINE = re.compile(r"^- \*\*Status:\*\*\s*([A-Z]+)")
ALLOWED_STATUS = {"COVERED", "WEAK", "NONE", "AMBIGUOUS", "OBSOLETE", "WRITTEN"}
MATRIX_ROW = re.compile(r"^\|\s*([A-Z]+-R-\d{3})\s*\|")


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8", errors="surrogateescape")


def function_declared(source: str, name: str) -> bool:
    name = name.strip()
    if name.startswith("`") and name.endswith("`"):
        name = name[1:-1]
    escaped = re.escape(name)
    patterns = [
        rf"\bfun\s+(?:<[^>]*>\s*)?{escaped}\s*\(",          # fun name(
        rf"\bfun\s+(?:<[^>]*>\s*)?`{escaped}`\s*\(",        # fun `name with spaces`(
        rf"\btest\(\s*['\"]{escaped}['\"]",                  # node:test test('name', ...)
        rf"\bit\(\s*['\"]{escaped}['\"]",
        rf"\bdef\s+{escaped}\s*\(",                          # python
    ]
    return any(re.search(p, source) for p in patterns)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", default=str(Path(__file__).resolve().parents[2]))
    args = parser.parse_args()
    root = Path(args.root)
    rules_path = root / "docs/testing/BUSINESS-RULES.md"
    matrix_path = root / "docs/testing/TEST-MATRIX.md"
    backlog_path = root / "docs/testing/TEST-BACKLOG.md"

    errors: list[str] = []
    rules_text = read(rules_path)
    matrix_text = read(matrix_path)
    backlog_text = read(backlog_path) if backlog_path.exists() else ""
    file_cache: dict[str, str | None] = {}

    def source_of(rel: str) -> str | None:
        if rel not in file_cache:
            p = root / rel
            file_cache[rel] = read(p) if p.is_file() else None
        return file_cache[rel]

    def check_test_refs(text: str, where: str) -> int:
        count = 0
        for rel, fn in TEST_REF.findall(text):
            count += 1
            src = source_of(rel)
            if src is None:
                errors.append(f"{where}: test file not found: {rel}")
            elif not function_declared(src, fn):
                errors.append(f"{where}: function '{fn}' not declared in {rel}")
        for test_id in BACKLOG_REF.findall(text):
            count += 1
            if not re.search(rf"\b{re.escape(test_id)}\b", backlog_text):
                errors.append(f"{where}: TEST-BACKLOG id not found: {test_id}")
        return count

    # --- BUSINESS-RULES.md -------------------------------------------------------------
    rules: dict[str, str] = {}
    current: str | None = None
    blocks: dict[str, list[str]] = {}
    in_fence = False
    for lineno, line in enumerate(rules_text.splitlines(), start=1):
        if line.startswith("```"):
            in_fence = not in_fence
            continue
        if in_fence:
            continue
        m = RULE_HEADER.match(line)
        if m:
            rid = m.group(1)
            if rid in rules:
                errors.append(f"BUSINESS-RULES.md:{lineno}: duplicate rule id {rid}")
            rules[rid] = m.group(2)
            current = rid
            blocks[rid] = []
            continue
        if ANY_RULE_LIKE.match(line):
            errors.append(f"BUSINESS-RULES.md:{lineno}: malformed rule header: {line.strip()}")
            current = None
            continue
        if line.startswith("## ") or line.startswith("### "):
            current = None
            continue
        if current:
            blocks[current].append(line)

    for rid, lines in blocks.items():
        body = "\n".join(lines)
        enforced = [l for l in lines if l.startswith("- **Enforced at:**")]
        if not enforced:
            errors.append(f"{rid}: no 'Enforced at' field")
        for l in enforced:
            refs = ENFORCED_REF.findall(l)
            if not refs:
                errors.append(f"{rid}: 'Enforced at' has no `path:line` reference")
            for rel, line_no in refs:
                src = source_of(rel)
                if src is None:
                    errors.append(f"{rid}: enforcing file not found: {rel}")
                    continue
                n_lines = src.count("\n") + (0 if src.endswith("\n") else 1)
                if not 1 <= int(line_no) <= n_lines:
                    errors.append(f"{rid}: {rel}:{line_no} is outside the file ({n_lines} lines)")
        check_test_refs("\n".join(l for l in lines if l.startswith("- **Tests:**")), rid)
        statuses = [STATUS_LINE.match(l) for l in lines]
        statuses = [s.group(1) for s in statuses if s]
        if not statuses:
            errors.append(f"{rid}: no Status field")
        elif statuses[0] not in ALLOWED_STATUS:
            errors.append(f"{rid}: status '{statuses[0]}' is not one of {sorted(ALLOWED_STATUS)}")

    # --- TEST-MATRIX.md ----------------------------------------------------------------
    matrix_ids: set[str] = set()
    rows = 0
    for lineno, line in enumerate(matrix_text.splitlines(), start=1):
        m = MATRIX_ROW.match(line)
        if not m:
            continue
        rows += 1
        rid = m.group(1)
        matrix_ids.add(rid)
        if rid not in rules:
            errors.append(f"TEST-MATRIX.md:{lineno}: rule {rid} is not in BUSINESS-RULES.md")
        check_test_refs(line, f"TEST-MATRIX.md:{lineno}")
    for rid in rules:
        if rid not in matrix_ids:
            errors.append(f"{rid}: no row in TEST-MATRIX.md")

    # --- report ------------------------------------------------------------------------
    by_area: dict[str, int] = {}
    for rid in rules:
        area = rid.split("-R-")[0]
        by_area[area] = by_area.get(area, 0) + 1
    status_count: dict[str, int] = {}
    for rid, lines in blocks.items():
        for l in lines:
            s = STATUS_LINE.match(l)
            if s:
                status_count[s.group(1)] = status_count.get(s.group(1), 0) + 1
                break
    print(f"rules: {len(rules)}  matrix rows: {rows}")
    print("by area: " + ", ".join(f"{a} {n}" for a, n in sorted(by_area.items())))
    print("by status: " + ", ".join(f"{s} {n}" for s, n in sorted(status_count.items())))
    if errors:
        print(f"\n{len(errors)} problem(s):")
        for e in errors:
            print("  " + e)
        return 1
    print("check_matrix: OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
