#!/usr/bin/env python3
"""Summarize JUnit XML test results per Gradle task into a Markdown table.

Usage:
  python tools/testing/junit_summary.py --since <unix_epoch_or_iso8601> [--root .] [--details]
  python tools/testing/junit_summary.py --all [--root .] [--details]

Skips any XML file whose modification time is older than --since so stale
results from previous runs are never counted.
"""

from __future__ import annotations

import argparse
import datetime as dt
import os
import sys
import xml.etree.ElementTree as ET
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path


@dataclass
class TaskStats:
    tests: int = 0
    failures: int = 0
    errors: int = 0
    skipped: int = 0
    time_s: float = 0.0
    files: int = 0
    failed_cases: list[str] = field(default_factory=list)
    skipped_cases: list[str] = field(default_factory=list)


def parse_since(value: str) -> float:
    value = value.strip()
    try:
        return float(value)
    except ValueError:
        pass
    iso = value[:-1] + "+00:00" if value.endswith("Z") else value
    parsed = dt.datetime.fromisoformat(iso)
    if parsed.tzinfo is None:
        # Interpret naive timestamp in local timezone to match os.stat().st_mtime.
        return parsed.timestamp()
    return parsed.timestamp()


def task_name_from_xml(root: Path, xml_path: Path) -> str:
    rel = xml_path.relative_to(root)
    parts = rel.parts
    try:
        build_idx = parts.index("build")
    except ValueError:
        return str(rel.parent)
    module_parts = parts[:build_idx]
    if len(parts) > build_idx + 2 and parts[build_idx + 1] == "test-results":
        gradle_task = parts[build_idx + 2]
    else:
        gradle_task = "test"
    if not module_parts:
        return f":{gradle_task}"
    module_path = ":" + ":".join(module_parts)
    return f"{module_path}:{gradle_task}"


def collect_xml_files(root: Path) -> list[Path]:
    matches: list[Path] = []
    skip_dirs = {".git", ".gradle", ".idea", "buildSrc", "dist", "node_modules"}
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in skip_dirs]
        p = Path(dirpath)
        if p.name == "build":
            dirnames[:] = [d for d in dirnames if d == "test-results"]
            continue
        if "test-results" not in p.parts:
            continue
        # Ensure it's inside <...>/build/test-results/<task>/...
        parts = p.parts
        for i in range(len(parts) - 1):
            if parts[i] == "build" and parts[i + 1] == "test-results":
                for fn in filenames:
                    if fn.startswith("TEST-") and fn.endswith(".xml"):
                        matches.append(p / fn)
                break
    matches.sort()
    return matches


def parse_suite(xml_path: Path, stats: TaskStats) -> None:
    tree = ET.parse(xml_path)
    root_el = tree.getroot()
    suites = [root_el] if root_el.tag == "testsuite" else root_el.findall(".//testsuite")
    for suite in suites:
        stats.tests += int(suite.attrib.get("tests", "0"))
        stats.failures += int(suite.attrib.get("failures", "0"))
        stats.errors += int(suite.attrib.get("errors", "0"))
        stats.skipped += int(suite.attrib.get("skipped", "0"))
        stats.time_s += float(suite.attrib.get("time", "0.0"))
        for tc in suite.findall("testcase"):
            cls = tc.attrib.get("classname", "")
            name = tc.attrib.get("name", "")
            fq = f"{cls}.{name}" if cls else name
            failure = tc.find("failure")
            error = tc.find("error")
            skipped = tc.find("skipped")
            if failure is not None:
                msg = (failure.attrib.get("message") or "").splitlines()[0] if failure.attrib.get("message") else ""
                stats.failed_cases.append(f"{fq} [FAIL: {msg}]" if msg else f"{fq} [FAIL]")
            if error is not None:
                msg = (error.attrib.get("message") or "").splitlines()[0] if error.attrib.get("message") else ""
                stats.failed_cases.append(f"{fq} [ERROR: {msg}]" if msg else f"{fq} [ERROR]")
            if skipped is not None:
                msg = (skipped.attrib.get("message") or "").splitlines()[0] if skipped.attrib.get("message") else ""
                stats.skipped_cases.append(f"{fq} [SKIP: {msg}]" if msg else f"{fq} [SKIP]")
    stats.files += 1


def format_duration(seconds: float) -> str:
    if seconds < 60.0:
        return f"{seconds:.2f}s"
    mins = int(seconds // 60)
    rem = seconds - mins * 60
    return f"{mins}m {rem:.1f}s"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Summarize JUnit XML results per Gradle task.")
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--since", help="Skip XML files older than this start time (Unix epoch seconds or ISO-8601).")
    group.add_argument("--all", action="store_true", help="Include all XML files regardless of mtime.")
    parser.add_argument("--root", default=".", help="Repository/worktree root (default: .).")
    parser.add_argument("--details", action="store_true", help="Also list failed and skipped test cases.")
    parser.add_argument("--task-prefix", default="", help="Optional filter for task names (e.g. ':core:').")
    args = parser.parse_args(argv)

    root = Path(args.root).resolve()
    since_ts = None if args.all else parse_since(args.since)

    all_xmls = collect_xml_files(root)
    by_task: dict[str, TaskStats] = defaultdict(TaskStats)
    stale_count = 0
    fresh_count = 0

    for xml_path in all_xmls:
        if since_ts is not None:
            mtime = xml_path.stat().st_mtime
            if mtime < since_ts:
                stale_count += 1
                continue
        task = task_name_from_xml(root, xml_path)
        if args.task_prefix and not task.startswith(args.task_prefix):
            continue
        fresh_count += 1
        parse_suite(xml_path, by_task[task])

    if not by_task:
        print(f"No matching JUnit XML files found (scanned={len(all_xmls)}, stale_skipped={stale_count}).", file=sys.stderr)
        return 1

    print("| Task | Tests | Failed | Errors | Skipped | Time |")
    print("|---|---:|---:|---:|---:|---:|")

    total = TaskStats()
    for task in sorted(by_task):
        s = by_task[task]
        total.tests += s.tests
        total.failures += s.failures
        total.errors += s.errors
        total.skipped += s.skipped
        total.time_s += s.time_s
        total.files += s.files
        print(f"| `{task}` | {s.tests:,} | {s.failures} | {s.errors} | {s.skipped} | {format_duration(s.time_s)} |")

    print(
        f"| **Total ({len(by_task)} tasks, {fresh_count} XML)** | **{total.tests:,}** | **{total.failures}** | **{total.errors}** | **{total.skipped}** | **{format_duration(total.time_s)}** |"
    )
    print(f"\n_XML scanned: {len(all_xmls)}, fresh: {fresh_count}, stale skipped: {stale_count}_")

    if args.details:
        print("\n### Failures and Errors")
        any_fail = False
        for task in sorted(by_task):
            for case in by_task[task].failed_cases:
                any_fail = True
                print(f"- `{task}`: `{case}`")
        if not any_fail:
            print("- None")

        print("\n### Skipped")
        any_skip = False
        for task in sorted(by_task):
            for case in by_task[task].skipped_cases:
                any_skip = True
                print(f"- `{task}`: `{case}`")
        if not any_skip:
            print("- None")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
