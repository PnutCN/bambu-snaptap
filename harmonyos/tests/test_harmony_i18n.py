# SPDX-License-Identifier: GPL-3.0-or-later
from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from harmonyos.scripts.check_harmony_i18n import (
    BRAND,
    BRAND_BY_LOCALE,
    INTERNET,
    LOCALES,
    MAIN,
    check,
    check_native_ocr,
    check_resources,
    read_strings,
)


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
            self.write(locale, self.rows_for(locale))

    def rows_for(self, locale):
        return [
            {"name": "entry_ability_label", "value": BRAND_BY_LOCALE[locale]},
            *self.rows[1:],
        ]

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
        rows = self.rows_for("zh_CN")
        rows[-1] = {"name": "message", "value": "%2$d %1$s %%"}
        self.write("zh_CN", rows)
        self.assertEqual(check(self.root), (4, []))

    def test_placeholders(self):
        for value in ("%s", "%d %s", "%d %d", "%s %d %d", "%2$s %1$d", "%%s %d"):
            with self.subTest(value=value):
                rows = self.rows_for("en_US")
                rows[-1] = {"name": "message", "value": value}
                self.write("en_US", rows)
                self.rejected("placeholder mismatch")

    def test_missing_extra_and_duplicate_keys(self):
        rows = self.rows_for("zh_CN")
        self.write("zh_CN", rows[:-1])
        self.rejected("missing key message")
        self.write("zh_CN", rows + [{"name": "extra", "value": "x"}])
        self.rejected("extra key extra")
        self.write("zh_CN", rows * 2)
        self.rejected("duplicate key")

    def test_invalid_value(self):
        for value in ("  ", None, 9):
            with self.subTest(value=value):
                rows = self.rows_for("base")
                rows[-1] = {"name": "message", "value": value}
                self.write("base", rows)
                self.rejected("empty or invalid")

    def test_brand_in_every_locale(self):
        for locale in LOCALES:
            with self.subTest(locale=locale):
                bad = self.rows_for(locale)
                bad[0] = {"name": "entry_ability_label", "value": "Other"}
                self.write(locale, bad)
                self.rejected(f"{locale}/element/string.json: entry_ability_label must be {BRAND_BY_LOCALE[locale]}")
                self.write(locale, self.rows_for(locale))

    def test_appscope_brand_and_duplicate_entry_name(self):
        for locale in LOCALES:
            self.write(locale, [{"name": "app_name", "value": "Other"}])
            errors = []
            read_strings(self.path(locale), errors, "app_name", locale=locale)
            self.assertIn(f"app_name must be {BRAND_BY_LOCALE[locale]}", errors[0])
            self.write(locale, self.rows_for(locale) + [{"name": "app_name", "value": BRAND_BY_LOCALE[locale]}])
        self.rejected("app_name belongs in AppScope")

    def test_launcher_pngs_match(self):
        bundles = []
        for root in (MAIN, MAIN.parents[2] / "AppScope"):
            media = root / "resources/base/media"
            self.assertEqual(list(media.glob("app_icon.*")), [media / "app_icon.png"])
            layered = json.loads((media / "layered_image.json").read_text(encoding="utf-8"))
            self.assertEqual(
                layered,
                {"layered-image": {"background": "$media:background", "foreground": "$media:foreground"}},
            )
            start_data = (media / "app_icon.png").read_bytes()
            bg_data = (media / "background.png").read_bytes()
            fg_data = (media / "foreground.png").read_bytes()
            for data, size in ((start_data, 512), (bg_data, 1024), (fg_data, 1024)):
                self.assertEqual(data[:8], b"\x89PNG\r\n\x1a\n")
                self.assertEqual(data[16:24], size.to_bytes(4, "big") * 2)
            # Background must be 100% opaque RGB (PNG color_type == 2), foreground must be RGBA (6)
            self.assertEqual(bg_data[25], 2)
            self.assertEqual(fg_data[25], 6)
            bundles.append((start_data, bg_data, fg_data))
        self.assertEqual(*bundles)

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
            self.write(locale, self.rows_for(locale)[:1])
        (self.root / "ets").mkdir()
        (self.root / "ets/Example.ets").write_text("Text($r('app.string.unbound'))", encoding="utf-8")
        for name in ("reason_camera", "reason_nfc_tag", "unbound"):
            self.rejected("missing required resource " + name)


if __name__ == "__main__":
    unittest.main()
