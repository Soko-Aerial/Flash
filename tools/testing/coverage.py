#!/usr/bin/env python3
"""Read Kover's XML reports: coverage per module, coverage of the packages that keep P0 rules, and a no-regression check.

Stage 3 of docs/plans/TESTING-INFRASTRUCTURE-PLAN.md. Reports exist only after a run with -Pcoverage; see docs/testing/TESTING.md.

  python tools/testing/coverage.py table              every measured module, own tests and all tests
  python tools/testing/coverage.py critical           packages that enforce a P0 rule in BUSINESS-RULES.md
  python tools/testing/coverage.py generated          measured classes whose source file is not in the repository
  python tools/testing/coverage.py check              fail when a module is more than 0.5 points below the baseline
  python tools/testing/coverage.py check --all        the same, and fail when a baseline number was not measured
  python tools/testing/coverage.py write              write tools/testing/coverage-baseline.json from the reports

Two numbers per module:
  own   its own tests only, from <module>/build/reports/kover/report.xml. One module can be measured and checked alone.
  all   the tests of every module together, from build/reports/kover/report.xml. A class is counted in the module that holds
        its source file. This is the number that notices a deleted test in :server for code in :server:identity.

Reports older than --since (Unix time) are ignored, so a stale report cannot pass for a new one. Exit code: 0 fine, 1 a problem.
"""
from __future__ import annotations

import argparse
import json
import platform
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from datetime import date
from pathlib import Path

TOLERANCE = 0.5
KINDS = ("LINE", "BRANCH")
SOURCE = re.compile(r"^(?P<module>.+)/src/(?P<set>[^/]+)/(?:kotlin|java)/(?P<file>.+\.(?:kt|java))$")


class Count:
    """Covered and total lines and branches."""

    def __init__(self) -> None:
        self.covered = dict.fromkeys(KINDS, 0)
        self.total = dict.fromkeys(KINDS, 0)

    def add(self, node: ET.Element) -> None:
        for c in node.findall("counter"):
            kind = c.get("type")
            if kind in KINDS:
                self.covered[kind] += int(c.get("covered"))
                self.total[kind] += int(c.get("covered")) + int(c.get("missed"))

    def percent(self, kind: str) -> float:
        return round(100 * self.covered[kind] / self.total[kind], 1) if self.total[kind] else 100.0

    def as_json(self) -> dict[str, float]:
        return {k.lower(): self.percent(k) for k in KINDS}


def report_name(root: Path, path: str) -> str:
    """The name Kover gives a source file: its declared package as a path, then the file name."""
    text = (root / path).read_text(encoding="utf-8-sig", errors="replace")  # one file starts with a byte-order mark
    package = re.search(r"^package\s+([\w.`]+)", text, flags=re.M)
    return (package[1].replace("`", "").replace(".", "/") + "/" if package else "") + path.rsplit("/", 1)[-1]


def tracked_sources(root: Path) -> dict[str, str]:
    """`package/as/path/File.kt` to module path, for every production source file in git.

    Kover names a file by its declared package, which is not always its folder (:core:calling keeps two such files).
    """
    out = subprocess.run(["git", "ls-files", "*.kt", "*.java"], cwd=root, capture_output=True, text=True, check=True).stdout
    found: dict[str, str] = {}
    for line in out.splitlines():
        m = SOURCE.match(line)
        if not m or line.startswith("third_party/") or m["set"].lower().endswith("test") or "fixtures" in m["set"].lower():
            continue
        module, name = ":" + m["module"].replace("/", ":"), report_name(root, line)
        if found.setdefault(name, module) != module:
            sys.exit(f"{name} exists in {found[name]} and {module}: coverage cannot tell them apart")
    return found


def source_files(report: Path):
    """Yields (`package/dir/File.kt`, node with counters) for every source file in a report."""
    for package in ET.parse(report).getroot().findall("package"):
        for f in package.findall("sourcefile"):
            yield f"{package.get('name')}/{f.get('name')}", f


def fresh(path: Path, since: float) -> bool:
    return path.is_file() and path.stat().st_mtime >= since


def reports(root: Path, since: float) -> list[tuple[str, Path]]:
    """Fresh reports: ("own", one per module), then ("all", the merged one)."""
    modules = {m.strip(":").replace(":", "/") for m in tracked_sources(root).values()}
    found = [("own", root / m / "build/reports/kover/report.xml") for m in sorted(modules)]
    return [(scope, p) for scope, p in [*found, ("all", root / "build/reports/kover/report.xml")] if fresh(p, since)]


def measure(root: Path, since: float) -> dict[str, dict[str, Count]]:
    sources = tracked_sources(root)
    result: dict[str, dict[str, Count]] = defaultdict(dict)
    unknown: set[str] = set()
    for scope, report in reports(root, since):
        for name, node in source_files(report):
            if name in sources:
                result[sources[name]].setdefault(scope, Count()).add(node)
            else:
                unknown.add(name)
    if unknown:
        print(f"note: {len(unknown)} measured files are not in the repository and are not counted; list them with `generated`", file=sys.stderr)
    return result


def critical(root: Path, since: float) -> list[tuple[str, str, int, Count]]:
    """(module, package, number of P0 rules, coverage by all tests) for each package that enforces a P0 rule."""
    merged = root / "build/reports/kover/report.xml"
    if not fresh(merged, since):
        sys.exit("no build/reports/kover/report.xml: run koverXmlReport for the root project first")
    rules: dict[tuple[str, str], set[str]] = defaultdict(set)
    text = (root / "docs/testing/BUSINESS-RULES.md").read_text(encoding="utf-8", errors="surrogateescape")
    for block in re.split(r"^### ", text, flags=re.M)[1:]:
        if "- **Priority:** P0" not in block:
            continue
        enforced = re.search(r"^- \*\*Enforced at:\*\*(.*)$", block, flags=re.M)
        for path in re.findall(r"`([^`:]+)(?::\d+)?`", enforced[1] if enforced else ""):
            m = SOURCE.match(path)
            if m:
                rules[(":" + m["module"].replace("/", ":"), report_name(root, path).rpartition("/")[0])].add(block.split()[0])
    sources, counts = tracked_sources(root), defaultdict(Count)
    for name, node in source_files(merged):
        key = (sources.get(name, ""), name.rsplit("/", 1)[0])
        if key in rules:
            counts[key].add(node)
    return [(m, p.replace("/", "."), len(ids), counts[(m, p)]) for (m, p), ids in sorted(rules.items()) if counts[(m, p)].total["LINE"]]


def cell(count: Count | None, kind: str) -> str:
    return f"{count.percent(kind):.1f}%" if count else "—"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("command", choices=("table", "critical", "generated", "check", "write"))
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--baseline", type=Path, help="default: tools/testing/coverage-baseline.json")
    parser.add_argument("--since", type=float, default=0.0, help="ignore reports older than this Unix time")
    parser.add_argument("--all", action="store_true", help="check: every number in the baseline must have been measured")
    args = parser.parse_args()
    root: Path = args.root
    baseline_file: Path = args.baseline or root / "tools/testing/coverage-baseline.json"

    if args.command == "critical":
        print("| Module | Package | P0 rules | Lines | Branches |\n|---|---|---:|---:|---:|")
        for module, package, n, count in critical(root, args.since):
            print(f"| `{module}` | `{package}` | {n} | {cell(count, 'LINE')} | {cell(count, 'BRANCH')} |")
        return 0

    if args.command == "generated":
        sources = tracked_sources(root)
        for scope, report in reports(root, args.since):
            for name in sorted({n for n, _ in source_files(report) if n not in sources}):
                print(f"{report.parents[3].relative_to(root) if scope == 'own' else 'all modules'}\t{name}")
        return 0

    measured = measure(root, args.since)
    if not measured:
        sys.exit("no Kover report found: run the koverXmlReport tasks with -Pcoverage first")

    if args.command == "table":
        print("| Module | Lines of code | Lines, own tests | Branches, own tests | Lines, all tests | Branches, all tests |")
        print("|---|---:|---:|---:|---:|---:|")
        for module, by in sorted(measured.items()):
            own, every = by.get("own"), by.get("all")
            size = (every or own).total["LINE"]
            print(f"| `{module}` | {size:,} | {cell(own, 'LINE')} | {cell(own, 'BRANCH')} | {cell(every, 'LINE')} | {cell(every, 'BRANCH')} |")
        total = Count()
        for by in measured.values():
            for kind in KINDS:
                if "all" in by:
                    total.covered[kind] += by["all"].covered[kind]
                    total.total[kind] += by["all"].total[kind]
        if total.total["LINE"]:
            print(f"| **Total** | {total.total['LINE']:,} | | | {cell(total, 'LINE')} | {cell(total, 'BRANCH')} |")
        return 0

    if args.command == "write":
        commit = subprocess.run(["git", "rev-parse", "--short", "HEAD"], cwd=root, capture_output=True, text=True).stdout.strip()
        data = {
            "measured": {"date": date.today().isoformat(), "commit": commit, "system": platform.system()},
            "modules": {m: {k: c.as_json() for k, c in sorted(by.items())} for m, by in sorted(measured.items())},
        }
        baseline_file.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        print(f"{baseline_file}: {len(measured)} modules")
        return 0

    baseline = json.loads(baseline_file.read_text(encoding="utf-8"))["modules"]
    problems, compared = [], 0
    for module, by in sorted(baseline.items()):
        for scope, numbers in by.items():
            count = measured.get(module, {}).get(scope)
            if count is None:
                if args.all:
                    problems.append(f"{module} ({scope} tests): in the baseline but not measured")
                continue
            for kind, before in numbers.items():
                compared += 1
                now = count.percent(kind.upper())
                if now < before - TOLERANCE:
                    problems.append(f"{module} ({scope} tests): {kind} coverage {now}%, baseline {before}%")
    for module in sorted(set(measured) - set(baseline)):
        problems.append(f"{module}: measured but not in the baseline; run `coverage.py write`")
    print("\n".join(problems) if problems else f"coverage: {compared} numbers at or above the baseline (tolerance {TOLERANCE} points)")
    if not compared and not problems:
        sys.exit("nothing was compared")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
