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


def read_strings(path: Path, errors: list[str]) -> dict[str, str]:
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
    if values.get("app_name") != BRAND:
        errors.append(f"{path}: app_name must be {BRAND}")
    return values


def check(main: Path = MAIN) -> tuple[int, list[str]]:
    errors: list[str] = []
    tables = {locale: read_strings(main / "resources" / locale / "element/string.json", errors)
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
    return len(base), errors


def main() -> int:
    count, errors = check()
    for message in errors:
        print(message, file=sys.stderr)
    print(f"HarmonyOS i18n: {count} keys x {len(LOCALES)} locales, {len(errors)} errors")
    return int(bool(errors))


if __name__ == "__main__":
    sys.exit(main())
