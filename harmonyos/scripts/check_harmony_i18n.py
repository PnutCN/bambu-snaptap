#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Validate HarmonyOS resources and the offline permission boundary without an SDK."""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path

MAIN = Path(__file__).resolve().parents[1] / "entry/src/main"
LOCALES = ("base", "zh_CN", "en_US")
BRAND = "Spool SnapTap"
BRAND_BY_LOCALE = {"base": "耗材拍碰", "zh_CN": "耗材拍碰", "en_US": "Spool SnapTap"}
PLACEHOLDER = re.compile(r"%%|%(?:(\d+)\$)?([sd])")
REFERENCE = re.compile(r"""\$r\(['"]app\.string\.(\w+)['"]""")
INTERNET = "ohos.permission.INTERNET"


def signature(value: str) -> list[tuple[int, str]]:
    """Respect argument order, allow explicit positional reordering and ignore %%."""
    result = []
    for match in PLACEHOLDER.finditer(value):
        if match.group() != "%%":
            position = int(match[1]) if match[1] else len(result) + 1
            result.append((position, match[2]))
    return sorted(result)


def read_strings(
    path: Path,
    errors: list[str],
    brand_key: str = "entry_ability_label",
    locale: str = "en_US",
) -> dict[str, str]:
    values: dict[str, str] = {}
    try:
        payload = json.loads(path.read_text(encoding="utf-8"))
    except (ValueError, OSError) as error:
        errors.append(f"{path}: {error}")
        return values
    if not isinstance(payload, dict) or not isinstance(payload.get("string"), list):
        errors.append(f"{path}: expected a string array")
        return values
    for i, row in enumerate(payload["string"]):
        name = row.get("name") if isinstance(row, dict) else None
        if not isinstance(name, str) or not name.strip():
            errors.append(f"{path}: invalid name at row {i}")
            continue
        if name in values:
            errors.append(f"{path}: duplicate key {name}")
            continue
        value = row.get("value")
        if not isinstance(value, str) or not value.strip():
            errors.append(f"{path}: empty or invalid value for {name}")
            continue
        values[name] = value
    expected_brand = BRAND_BY_LOCALE.get(locale, BRAND)
    if brand_key == "entry_ability_label" and "app_name" in values:
        errors.append(f"{path}: app_name belongs in AppScope")
    if values.get(brand_key) != expected_brand:
        errors.append(f"{path}: {brand_key} must be {expected_brand}")
    return values


FORBIDDEN_OCR = re.compile(rb"com\.google\.mlkit|mlkit|google\.android\.gms|tflite|datatransport", re.I)
RESOURCE = re.compile(r"""\$(?:r\(['"]app\.|)(string|color|media|profile)[:.](\w+)""")


def check_native_ocr(root: Path) -> list[str]:
    errors = []
    files = list((root / "entry/src").rglob("*")) + list(root.rglob("oh-package.json5"))
    for path in files:
        if not path.is_file():
            continue
        match = FORBIDDEN_OCR.search(path.read_bytes())
        if match:
            errors.append(f"{path}: forbidden OCR dependency {match[0].decode()}")
    ocr = root / "entry/src/main/ets/vision/CoreVisionOcrService.ets"
    if not ocr.is_file() or not re.search(r"""from\s+['"]@kit\.CoreVisionKit['"]""", ocr.read_text(encoding="utf-8")):
        errors.append(f"{ocr}: missing native CoreVisionKit import")
    return errors


def check_resources(scope: Path, sources: list[Path]) -> list[str]:
    base = scope / "resources/base"
    available = {(kind, f.stem) for kind in ("media", "profile") for f in (base / kind).glob("*")
                 if f.is_file() and f.stat().st_size}
    for path in (base / "element").glob("*.json"):
        for kind, rows in json.loads(path.read_text(encoding="utf-8")).items():
            available.update((kind, row["name"]) for row in rows)
    errors = []
    for path in sources:
        for kind, name in set(RESOURCE.findall(path.read_text(encoding="utf-8"))) - available:
            errors.append(f"{path}: missing {kind}:{name} in {base}")
    return errors


def check_layered_icons(root: Path) -> list[str]:
    """Enforce HarmonyOS NEXT 1024x1024 layered_image spec (opaque bg + RGBA fg) across AppScope and entry."""
    errors: list[str] = []
    scopes = [root / "AppScope/resources/base/media", root / "entry/src/main/resources/base/media"]
    snapshots: list[dict[str, bytes]] = []
    for media in scopes:
        snap: dict[str, bytes] = {}
        layered_path = media / "layered_image.json"
        if not layered_path.is_file():
            errors.append(f"{layered_path}: missing HarmonyOS layered_image.json")
            continue
        try:
            layered = json.loads(layered_path.read_text(encoding="utf-8")).get("layered-image", {})
        except (ValueError, OSError) as exc:
            errors.append(f"{layered_path}: invalid JSON ({exc})")
            continue
        if layered.get("background") != "$media:background" or layered.get("foreground") != "$media:foreground":
            errors.append(f"{layered_path}: must reference $media:background and $media:foreground")
        snap["layered_image.json"] = layered_path.read_bytes()
        for fname, expected_size, expected_color_types in (
            ("background.png", 1024, (2,)),        # RGB (100% opaque, no alpha channel)
            ("foreground.png", 1024, (6,)),        # RGBA (transparent background)
            ("app_icon.png", 512, (2, 6)),         # startWindowIcon PNG
        ):
            p = media / fname
            if not p.is_file():
                errors.append(f"{p}: missing icon asset")
                continue
            data = p.read_bytes()
            if data[:8] != b"\x89PNG\r\n\x1a\n" or len(data) < 26:
                errors.append(f"{p}: invalid PNG header")
                continue
            w = int.from_bytes(data[16:20], "big")
            h = int.from_bytes(data[20:24], "big")
            color_type = data[25]
            if (w, h) != (expected_size, expected_size):
                errors.append(f"{p}: expected {expected_size}x{expected_size}, got {w}x{h}")
            if color_type not in expected_color_types:
                errors.append(f"{p}: unexpected PNG color_type {color_type} (expected {expected_color_types})")
            snap[fname] = data
        snapshots.append(snap)
    if len(snapshots) == 2 and snapshots[0] != snapshots[1]:
        errors.append("AppScope and entry launcher icon assets must match identically")
    return errors


def check(main: Path = MAIN) -> tuple[int, list[str]]:
    errors: list[str] = []
    tables = {locale: read_strings(main / "resources" / locale / "element/string.json", errors, locale=locale)
              for locale in LOCALES}
    base = tables["base"]
    for locale in LOCALES[1:]:
        other = tables[locale]
        for key in sorted(base.keys() ^ other.keys()):
            errors.append(f"{locale}: {'missing' if key in base else 'extra'} key {key}")
        for key in sorted(base.keys() & other.keys()):
            if signature(base[key]) != signature(other[key]):
                errors.append(f"{locale}: placeholder mismatch for {key}")
    required = {"reason_camera", "reason_nfc_tag"}
    for source in (main / "ets").rglob("*.ets"):
        required.update(REFERENCE.findall(source.read_text(encoding="utf-8")))
    for name in sorted(required - base.keys()):
        errors.append(f"base: missing required resource {name}")

    manifest = main / "module.json5"
    if manifest.is_file():
        # JSON5 permits single quotes, comments, unquoted keys and Unicode escapes.
        raw = manifest.read_text(encoding="utf-8")
        decoded = re.sub(r"\\u([A-Fa-f0-9]{4})|\\x([A-Fa-f0-9]{2})",
                         lambda m: chr(int(m[1] or m[2], 16)), raw)
        if INTERNET in decoded:
            errors.append(f"{manifest}: forbidden {INTERNET}")
    if main.parent.name == "src" and main.parent.parent.name == "entry":
        root = main.parents[2]
        app = root / "AppScope"
        for locale in LOCALES:
            read_strings(app / "resources" / locale / "element/string.json", errors, "app_name", locale=locale)
        errors.extend(check_native_ocr(root))
        errors.extend(check_layered_icons(root))
        errors.extend(check_resources(app, [app / "app.json5"]))
        errors.extend(check_resources(main, [manifest, *(main / "ets").rglob("*.ets")]))
    return len(base), errors


def main() -> int:
    count, errors = check()
    for message in errors:
        print(message, file=sys.stderr)
    print(f"HarmonyOS i18n: {count} keys x {len(LOCALES)} locales, {len(errors)} errors")
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
