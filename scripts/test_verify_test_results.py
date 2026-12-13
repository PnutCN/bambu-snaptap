#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Regression tests for Gradle JUnit reporting and enforcement."""

import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

import verify_test_results as verifier


class ReportTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.directory = Path(tmp.name)

    def write(self, xml, name="TEST-example.xml"):
        (self.directory / name).write_text(xml, encoding="utf-8")

    def run_gate(self, *args):
        out = io.StringIO()
        with redirect_stdout(out):
            status = verifier.main(["--junit-dir", str(self.directory), *args])
        return status, out.getvalue()

    def test_gradle_packages_and_protocols_across_namespaces(self):
        for pkg in ["data", "domain", "vision", "ui", "nfc", "nfc.protocols",
                    "nfc.protocols.cfs", "nfc.protocols.opentag3d"]:
            for base in ["com.bambusnaptap", "com.spoolsnaptap"]:
                self.assertEqual(verifier.group_name(f"{base}.{pkg}.ReaderTest"), pkg)
        self.assertEqual(verifier.group_name("com.spoolsnaptap.ui.settings.SettingsTest"), "ui")
        self.assertEqual(verifier.group_name("OtherTest"), "OtherTest")

    def test_totals_grouping_and_output_file(self):
        self.write('<testsuite name="com.example.domain.ATest" tests="2"><testcase/><testcase/></testsuite>')
        self.write('<testsuites tests="3"><testsuite name="com.example.domain.BTest" tests="2"/>'
                   '<testsuite name="com.example.nfc.protocols.cfs.CTest" tests="1"/></testsuites>',
                   "TEST-more.xml")
        self.write("ignored", "unrelated.xml")
        summary = self.directory / "out/summary.md"
        status, report = self.run_gate("--summary-out", str(summary), "--min-tests", "5")
        self.assertEqual(status, 0)
        self.assertEqual(summary.read_text(encoding="utf-8"), report)
        self.assertIn("| domain | 2 | 4 | 4 | 0 | 0 | 0 |", report)
        self.assertIn("| nfc.protocols.cfs | 1 | 1 |", report)
        self.assertIn("| **Total** | 3 | 5 | 5 | 0 | 0 | 0 |", report)

    def test_skips_do_not_meet_floor(self):
        self.write('<testsuite name="Skipped" tests="2" skipped="1">'
                   '<testcase/><testcase><skipped/></testcase></testsuite>')
        self.assertEqual(self.run_gate("--min-tests", "1")[0], 0)
        status, report = self.run_gate("--min-tests", "2")
        self.assertEqual(status, 1)
        self.assertIn("Executed tests: 1, minimum: 2", report)
        self.write('<testsuite name="Skipped" tests="2" skipped="2"/>')
        self.assertEqual(self.run_gate()[0], 1)

    def test_errors_and_failures_each_block_and_write_summary(self):
        summary = self.directory / "summary.md"
        for tag in ["error", "failure"]:
            with self.subTest(tag=tag):
                self.write(f'<testsuite name="Broken"><testcase><{tag}/></testcase></testsuite>')
                status, report = self.run_gate("--summary-out", str(summary))
                self.assertEqual(status, 1)
                self.assertIn("**FAIL**", report)
                self.assertIn(f"1 {tag}s", summary.read_text(encoding="utf-8"))
                self.write(f'<testsuite name="Broken" tests="2" {tag}s="1"/>')
                self.assertEqual(self.run_gate()[0], 1)

    def test_absent_or_empty_reports(self):
        self.assertIn("No TEST-*.xml", self.run_gate()[1])
        self.write('<testsuite name="Empty" tests="0"/>')
        self.assertEqual(self.run_gate()[0], 1)

    def test_duplicate_suite_cannot_inflate_floor(self):
        suite = '<testsuite name="SameTest" tests="5"/>'
        self.write(suite)
        self.write(suite, "TEST-copy.xml")
        status, report = self.run_gate("--min-tests", "10")
        self.assertEqual(status, 1)
        self.assertIn("duplicate suite: SameTest", report)
        self.assertIn("Executed tests: 5, minimum: 10", report)

    def test_bad_file_fails_even_alongside_valid_suite(self):
        self.write('<testsuite name="Good" tests="9"/>', "TEST-good.xml")
        for bad in ["<bad", "<other/>", "<testsuites/>", '<testsuite tests="100"/>',
                    '<testsuite name="Bad"/>',
                    '<testsuites errors="1"><testsuite name="Bad" tests="1"/></testsuites>',
                    '<testsuite name="Bad" tests="-1"/>', '<testsuite name="Bad" tests="nan"/>',
                    '<testsuite name="Bad" tests="1" skipped="2"/>',
                    '<testsuite name="Bad" tests="9"><testcase/></testsuite>',
                    '<testsuite name="Bad" failures="0"><testcase><failure/></testcase></testsuite>']:
            with self.subTest(bad=bad):
                self.write(bad)
                status, report = self.run_gate()
                self.assertEqual(status, 1)
                self.assertIn("TEST-example.xml", report)
                self.assertIn("| Good |", report)


if __name__ == "__main__":
    unittest.main()
