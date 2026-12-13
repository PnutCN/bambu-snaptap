#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Regression tests for the EN/ZH resource gate."""

import io
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

import check_i18n_parity as parity


EN_LABEL = '<string name="app_name">Spool SnapTap</string>'
ZH_LABEL = '<string name="app_name">耗材拍碰</string>'


class ParityTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.en = Path(tmp.name) / "en.xml"
        self.zh = Path(tmp.name) / "zh.xml"

    def run_gate(self, en, zh, en_label=EN_LABEL, zh_label=ZH_LABEL):
        self.en.write_text(f"<resources>{en_label}{en}</resources>", encoding="utf-8")
        self.zh.write_text(f"<resources>{zh_label}{zh}</resources>", encoding="utf-8")
        out = io.StringIO()
        with redirect_stdout(out):
            status = parity.main(["--en", str(self.en), "--zh", str(self.zh)])
        return status, out.getvalue()

    def compare(self, en, zh):
        return self.run_gate(f'<string name="key">{en}</string>', f'<string name="key">{zh}</string>')

    def test_indexed_reordering_and_markup(self):
        status, _ = self.compare("<b>%1$s</b> %2$d %3$.1f%%", "%3$.1f%% %2$d &amp; %1$s")
        self.assertEqual(status, 0)

    def test_ordinary_explicit_relative_and_literal(self):
        self.assertEqual(parity.arguments("%2$04d %s %<s %d %% %n"),
                         [(1, "%s"), (1, "%s"), (2, "%04d"), (2, "%d")])
        self.assertEqual(self.compare("%1$tY %&lt;tm", "%1$tm %1$tY")[0], 0)
        self.assertEqual(self.compare("100%% %s", "%1$s")[0], 0)

    def test_missing_extra_duplicate_and_empty(self):
        status, report = self.run_gate(
            '<string name="a">A</string><string name="b">B</string><string name="b"/>',
            '<string name="z"> </string><string name="b">乙</string><string>?</string>',
        )
        self.assertEqual(status, 1)
        for issue in ["missing in ZH: a", "extra in ZH: z", "duplicate key b",
                      "empty value for b", "empty value for z", "missing string name"]:
            self.assertIn(issue, report)

    def test_app_name_required_and_localized(self):
        self.assertIn("missing app_name", self.run_gate("", "", en_label="", zh_label="")[1])
        status, report = self.run_gate("", "", en_label=EN_LABEL, zh_label=EN_LABEL)
        self.assertEqual(status, 1)
        self.assertIn("ZH: expected app_name '耗材拍碰'", report)

    def test_wrong_brand_is_rejected_per_locale(self):
        wrong = '<string name="app_name">Other SnapTap</string>'
        status, report = self.run_gate("", "", en_label=wrong, zh_label=wrong)
        self.assertEqual(status, 1)
        self.assertIn("EN: expected app_name 'Spool SnapTap'", report)
        self.assertIn("ZH: expected app_name '耗材拍碰'", report)

    def test_empty_quoted_android_text(self):
        status, report = self.compare('""', '"  "')
        self.assertEqual(status, 1)
        self.assertIn("EN: empty value for key", report)
        self.assertIn("ZH: empty value for key", report)

    def test_conversion_precision_index_and_multiplicity(self):
        for en, zh in [("%s", "%d"), ("%.1f", "%.2f"), ("%s %d", "%d %s"),
                       ("%1$s %2$d", "%2$s %1$d"), ("%1$s %1$s", "%1$s"),
                       ("%1$s %2$s", "%1$s %1$s"), ("%d", "%%d"), ("%1$tY", "%1$ty")]:
            with self.subTest(en=en, zh=zh):
                status, report = self.compare(en, zh)
                self.assertEqual(status, 1)
                self.assertIn("key: format mismatch", report)

    def test_bad_formats_even_when_identical(self):
        for value in ("%0$s", "%&lt;s", "%q", "%1$", "%s %"):
            with self.subTest(value=value):
                self.assertEqual(self.compare(value, value)[0], 1)

    def test_unformatted_literal_percent(self):
        literal = '<string name="raw" formatted="false">100%</string>'
        self.assertEqual(self.run_gate(literal, literal)[0], 0)
        self.assertIn("formatted attribute", self.run_gate(literal, literal.replace("false", "true"))[1])

    def test_malformed_or_missing_file(self):
        self.assertEqual(self.run_gate("<bad>", "")[0], 1)
        self.en.unlink()
        with redirect_stdout(io.StringIO()):
            self.assertEqual(parity.main(["--en", str(self.en), "--zh", str(self.zh)]), 1)


if __name__ == "__main__":
    unittest.main()
