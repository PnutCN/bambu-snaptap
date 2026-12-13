#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Summarize Gradle JUnit XML and enforce a minimum number of executed tests."""

import argparse
import html
import sys
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

DEFAULT_DIR = Path("app/build/test-results/testDebugUnitTest")


def group_name(suite: str) -> str:
    """Keep protocol packages separate, independent of the application namespace."""
    parts = suite.split(".")
    for i, part in enumerate(parts):
        if parts[i:i + 2] == ["nfc", "protocols"]:
            return ".".join(parts[i:-1]) if i + 2 < len(parts) else "nfc.protocols"
        if part in {"data", "domain", "nfc", "vision", "ui"}:
            return part
    return suite


def suite_counts(suite: ET.Element) -> Counter:
    cases = suite.findall("testcase")
    if not cases and "tests" not in suite.attrib:
        raise ValueError("missing test count and testcases")
    counts = Counter(suites=1)
    observed = {
        "tests": len(cases),
        "failures": len(suite.findall("testcase/failure")),
        "errors": len(suite.findall("testcase/error")),
        "skipped": len(suite.findall("testcase/skipped")),
    }
    for key, number in observed.items():
        declared = int(suite.get(key, str(number)))
        if declared < 0 or (cases and declared != number):
            raise ValueError(f"inconsistent {key}={declared} ({number} in testcases)")
        counts[key] = declared
    counts["executed"] = counts["tests"] - counts["skipped"]
    if counts["executed"] < counts["failures"] + counts["errors"]:
        raise ValueError("failures, errors and skips exceed total tests")
    return counts


def summarize(directory: Path, minimum: int) -> tuple[str, bool]:
    groups = defaultdict(Counter)
    total = Counter()
    issues = []
    seen = set()
    files = sorted(directory.glob("TEST-*.xml"))
    if not files:
        issues.append(f"No TEST-*.xml reports in {directory}")
    for path in files:
        try:
            root = ET.parse(path).getroot()
            suites = root.findall("testsuite") if root.tag == "testsuites" else [root]
            if not suites:
                raise ValueError("empty testsuites")
            report = Counter()
            for suite in suites:
                name = suite.get("name", "").strip()
                if suite.tag != "testsuite" or not name or suite.find("testsuite") is not None:
                    raise ValueError("expected a named Gradle testsuite")
                if name in seen:
                    raise ValueError(f"duplicate suite: {name}")
                counts = suite_counts(suite)
                seen.add(name)
                report.update(counts)
                groups[group_name(name)].update(counts)
                total.update(counts)
                if counts["failures"] or counts["errors"]:
                    issues.append(f"{name}: {counts['failures']} failures, {counts['errors']} errors")
            if root.tag == "testsuites":
                for key in ("tests", "failures", "errors", "skipped"):
                    if key in root.attrib and int(root.attrib[key]) != report[key]:
                        raise ValueError(f"inconsistent testsuites total for {key}")
        except (ET.ParseError, OSError, ValueError, LookupError) as exc:
            issues.append(f"{path.name}: {exc}")

    if total["executed"] < minimum:
        issues.append(f"Executed tests: {total['executed']}, minimum: {minimum} (skips excluded)")

    lines = [
        "## Android JVM tests",
        "",
        "| Package / suite | Suites | Tests | Executed | Skipped | Failures | Errors |",
        "|:---|---:|---:|---:|---:|---:|---:|",
    ]
    for name, counts in sorted(groups.items()) + [("**Total**", total)]:
        name = html.escape(name).replace("|", "&#124;").replace("\n", " ")
        lines.append(
            f"| {name} | {counts['suites']} | {counts['tests']} | {counts['executed']} "
            f"| {counts['skipped']} | {counts['failures']} | {counts['errors']} |"
        )
    state = "FAIL" if issues else "PASS"
    lines.extend(["", f"**{state}** · Minimum executed tests: {minimum}", ""])
    lines.extend(f"- {html.escape(issue)}" for issue in issues)
    return "\n".join(lines).rstrip() + "\n", not issues


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--junit-dir", type=Path, default=DEFAULT_DIR)
    parser.add_argument("--summary-out", type=Path, help="Write Markdown (also printed to stdout)")
    parser.add_argument("--min-tests", type=int, default=1, help="Minimum executed tests (default: 1)")
    args = parser.parse_args(argv)
    if args.min_tests < 1:
        parser.error("--min-tests must be positive")
    try:
        summary, passed = summarize(args.junit_dir, args.min_tests)
        print(summary, end="")
        if args.summary_out:
            args.summary_out.parent.mkdir(parents=True, exist_ok=True)
            args.summary_out.write_text(summary, encoding="utf-8")
    except OSError as exc:
        print(f"JUnit report I/O error: {exc}", file=sys.stderr)
        return 1
    return 0 if passed else 1


if __name__ == "__main__":
    raise SystemExit(main())
