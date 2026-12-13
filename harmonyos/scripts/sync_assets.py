# SPDX-License-Identifier: GPL-3.0-or-later
"""Stage the four offline Android RFID assets, or compare without writing."""
import argparse
import hashlib
from pathlib import Path
import shutil
import sys

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ("catalog.json", "dumps.bin", "LICENSE-RFID-LIBRARY-GPLv3.txt", "UPSTREAM_NOTICE.txt")


def digest(path: Path) -> str:
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, default=ROOT.parent / "app/src/main/assets/rfid")
    parser.add_argument("--destination", type=Path, default=ROOT / "entry/src/main/resources/rawfile/rfid")
    parser.add_argument("--check", action="store_true", help="fail on missing or mismatched staged assets")
    args = parser.parse_args()
    missing = [name for name in ASSETS if not (args.source / name).is_file()]
    if missing:
        parser.error(f"Missing from {args.source}: {', '.join(missing)}")
    if not args.check:
        args.destination.mkdir(parents=True, exist_ok=True)
    failed = False
    for name in ASSETS:
        src = args.source / name
        dst = args.destination / name
        expected = digest(src)
        if not args.check:
            shutil.copyfile(src, dst)
        matches = dst.is_file() and digest(dst) == expected
        failed |= not matches
        print(f"{'OK' if matches else 'MISSING/MISMATCH'} SHA-256 {expected}  {name}")
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
