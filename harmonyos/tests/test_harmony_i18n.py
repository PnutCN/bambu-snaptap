# SPDX-License-Identifier: GPL-3.0-or-later
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from harmonyos.scripts.check_harmony_i18n import BRAND, INTERNET, LOCALES, MAIN, check, check_native_ocr, check_resources, read_strings


class HarmonyResourceTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.rows = [
            {"name": "entry_ability_label", "value": BRAND},
            {"name": "reason_camera", "value": "Scan filament"},
            {"name": "reason_nfc_tag", "value": "Inspect spool"},
            {"name": "message", "value": "%s %d %%"},
        ]
        for locale in LOCALES:
            self.write(locale, self.rows)

    def path(self, locale):
        return self.root / "resources" / locale / "element/string.json"

    def write(self, locale, rows):
        file = self.path(locale)
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(json.dumps({"string": rows}), encoding="utf-8")

    def rejected(self, expected):
        _, errors = check(self.root)
        self.assertIn(expected, "\n".join(errors))

    def test_native_ocr_includes_nested_packages_and_all_source_sets(self):
        ocr = self.root / "entry/src/main/ets/vision/CoreVisionOcrService.ets"
        ocr.parent.mkdir(parents=True)
        self.assertTrue(check_native_ocr(self.root))
        ocr.write_text("import { textRecognition } from '@kit.CoreVisionKit'")
        for name in ("entry/src/test/fixture.txt", "oh-package.json5", "extra/oh-package.json5"):
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            for term in ("com.google.mlkit", "MLKit", "google.android.gms", "tflite", "datatransport"):
                path.write_text(term)
                self.assertIn("forbidden OCR dependency", check_native_ocr(self.root)[0])
            path.unlink()
        self.assertEqual(check_native_ocr(self.root), [])

    def test_missing_media_and_profile(self):
        manifest = self.root / "app.json5"
        manifest.write_text('{"icon":"$media:app_icon","label":"$string:entry_ability_label","pages":"$profile:main_pages"}')
        self.assertEqual(len(check_resources(self.root, [manifest])), 2)

    def test_repository(self):
        count, errors = check(MAIN)
        self.assertEqual(errors, [])
        self.assertGreater(count, 0)

    def test_missing_manifest_and_indexed_reordering(self):
        self.rows[-1]["value"] = "%2$d %1$s %%"
        self.write("zh_CN", self.rows)
        self.assertEqual(check(self.root), (4, []))

    def test_placeholders(self):
        for value in ("%s", "%d %s", "%d %d", "%s %d %d", "%2$s %1$d", "%%s %d"):
            with self.subTest(value=value):
                self.rows[-1]["value"] = value
                self.write("en_US", self.rows)
                self.rejected("placeholder mismatch")

    def test_missing_extra_and_duplicate_keys(self):
        self.write("zh_CN", self.rows[:-1])
        self.rejected("missing key message")
        self.write("zh_CN", self.rows + [{"name": "extra", "value": "x"}])
        self.rejected("extra key extra")
        self.write("zh_CN", self.rows * 2)
        self.rejected("duplicate key")

    def test_invalid_value(self):
        for value in ("  ", None, 9):
            with self.subTest(value=value):
                self.rows[-1]["value"] = value
                self.write("base", self.rows)
                self.rejected("empty or invalid")

    def test_brand_in_every_locale(self):
        self.rows[0]["value"] = "Other"
        for locale in LOCALES:
            with self.subTest(locale=locale):
                self.write(locale, self.rows)
                self.rejected(f"{locale}/element/string.json: entry_ability_label")

    def test_appscope_brand_and_duplicate_entry_name(self):
        for locale in LOCALES:
            self.write(locale, [{"name": "app_name", "value": "Other"}])
            errors = []
            read_strings(self.path(locale), errors, "app_name")
            self.assertIn("app_name must be Spool SnapTap", errors[0])
            self.write(locale, self.rows + [{"name": "app_name", "value": BRAND}])
        self.rejected("app_name belongs in AppScope")

    def test_launcher_pngs_match(self):
        icons = []
        for root in (MAIN, MAIN.parents[2] / "AppScope"):
            media = root / "resources/base/media"
            self.assertEqual(list(media.glob("app_icon.*")), [media / "app_icon.png"])
            data = (media / "app_icon.png").read_bytes()
            self.assertEqual(data[:8], b"\x89PNG\r\n\x1a\n")
            self.assertEqual(data[16:24], (512).to_bytes(4, "big") * 2)
            icons.append(data)
        self.assertEqual(*icons)

    def test_missing_file_invalid_json_and_schema(self):
        file = self.path("zh_CN")
        file.unlink()
        self.rejected("zh_CN")
        for data in ("{", "[]", '{"string":{}}', '{"string":[null]}'):
            with self.subTest(data=data):
                file.write_text(data, encoding="utf-8")
                self.rejected("zh_CN")

    def test_permission_and_escaped_permission(self):
        file = self.root / "module.json5"
        file.write_text("{name:'ohos.permission.NFC_TAG',}", encoding="utf-8")
        self.assertEqual(check(self.root), (4, []))
        for permission in (INTERNET, r"ohos.permission.\u0049NTERNET", r"ohos.permission.\x49NTERNET"):
            with self.subTest(permission=permission):
                file.write_text("{name:'" + permission + "'}", encoding="utf-8")
                self.rejected("forbidden")

    def test_referenced_and_required_resources(self):
        for locale in LOCALES:
            self.write(locale, self.rows[:1])
        (self.root / "ets").mkdir()
        (self.root / "ets/Example.ets").write_text("Text($r('app.string.unbound'))", encoding="utf-8")
        for name in ("reason_camera", "reason_nfc_tag", "unbound"):
            self.rejected("missing required resource " + name)


if __name__ == "__main__":
    unittest.main()
