#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Check Android string keys, launcher names and Java Formatter arguments."""

import argparse
import re
import xml.etree.ElementTree as ET
from pathlib import Path

RES = Path(__file__).resolve().parents[1] / "app/src/main/res"
FORMAT = re.compile(
    r"%(?:(?P<index>[0-9]+)\$)?(?P<flags>[-#+ 0,(<]*)"
    r"(?P<width>[0-9]*)(?P<precision>\.[0-9]+)?"
    r"(?P<conversion>[bBhHsScCdoxXeEfgGaA%n]|[tT][HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc])"
)


def arguments(value: str) -> list[tuple[int, str]]:
    """Resolve ordinary, explicit and relative indexes, preserving repeated uses."""
    args = []
    ordinary = previous = pos = 0
    while (pos := value.find("%", pos)) != -1:
        token = FORMAT.match(value, pos)
        if not token:
            raise ValueError(f"invalid format at {value[pos:pos + 12]!r}")
        pos = token.end()
        index, flags, width, precision, conversion = token.groups()
        if conversion in ("%", "n"):  # Neither consumes an argument.
            continue
        if "<" in flags:
            if not previous or index:
                raise ValueError(f"invalid relative index in {token[0]!r}")
            flags = flags.replace("<", "")
        elif index:
            previous = int(index)
            if not 1 <= previous <= 2**31 - 1:
                raise ValueError(f"invalid argument index in {token[0]!r}")
        else:
            ordinary += 1  # Explicit indexes do not advance the ordinary counter.
            previous = ordinary
        args.append((previous, f"%{flags}{width}{precision or ''}{conversion}"))
    return sorted(args)


EXPECTED_APP_NAMES = {"EN": "Spool SnapTap", "ZH": "耗材拍碰"}


def read_strings(path: Path, locale: str, issues: list[str]) -> dict[str, tuple[str, bool]]:
    root = ET.parse(path).getroot()
    if root.tag != "resources":
        raise ValueError(f"{path}: expected <resources>")
    strings = {}
    for node in root.findall("string"):
        key = node.get("name", "").strip()
        value = "".join(node.itertext()).strip()
        if not key:
            issues.append(f"{locale}: missing string name")
            continue
        if key in strings:
            issues.append(f"{locale}: duplicate key {key}")
        if not value or (value.startswith('"') and value.endswith('"') and not value[1:-1].strip()):
            issues.append(f"{locale}: empty value for {key}")
        strings[key] = (value, node.get("formatted", "true") != "false")
    expected_brand = EXPECTED_APP_NAMES[locale]
    if "app_name" not in strings:
        issues.append(f"{locale}: missing app_name")
    elif strings["app_name"][0] != expected_brand:
        issues.append(f"{locale}: expected app_name {expected_brand!r}")
    return strings


def check(en_path: Path, zh_path: Path) -> tuple[int, list[str]]:
    issues = []
    en = read_strings(en_path, "EN", issues)
    zh = read_strings(zh_path, "ZH", issues)
    for key in sorted(en.keys() - zh.keys()):
        issues.append(f"missing in ZH: {key}")
    for key in sorted(zh.keys() - en.keys()):
        issues.append(f"extra in ZH: {key}")
    for key in sorted(en.keys() & zh.keys()):
        english, en_formatted = en[key]
        chinese, zh_formatted = zh[key]
        if en_formatted != zh_formatted:
            issues.append(f"{key}: formatted attribute differs between EN and ZH")
        elif en_formatted:
            try:
                expected = arguments(english)
                actual = arguments(chinese)
            except ValueError as exc:
                issues.append(f"{key}: {exc}")
                continue
            if expected != actual:
                issues.append(f"{key}: format mismatch: EN={expected}, ZH={actual}")
    return len(en), issues


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--en", type=Path, default=RES / "values/strings.xml")
    parser.add_argument("--zh", type=Path, default=RES / "values-zh/strings.xml")
    args = parser.parse_args(argv)
    try:
        count, issues = check(args.en, args.zh)
    except (ET.ParseError, OSError, ValueError, LookupError) as exc:
        print(f"EN/ZH parity FAILED\n  - Cannot read string resources: {exc}")
        return 1
    if issues:
        print(f"EN/ZH parity FAILED ({len(issues)} issues)")
        for issue in issues:
            print(f"  - {issue}")
        return 1
    print(
        f"EN/ZH parity OK: {count} non-empty strings, "
        f"app_name=EN:{EXPECTED_APP_NAMES['EN']!r}/ZH:{EXPECTED_APP_NAMES['ZH']!r}, matching format arguments."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
