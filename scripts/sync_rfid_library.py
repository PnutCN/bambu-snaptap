#!/usr/bin/env python3
# Copyright 2026 Bambu SnapTap Contributors
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
"""
Build-time RFID library fetcher & Data48 packer for Bambu SnapTap.

Fetches https://github.com/queengooborg/Bambu-Lab-RFID-Library (GPLv3) into the
gitignored third_party/ directory, validates & deduplicates all *-dump.bin files,
computes D65/2deg CIELAB values, assigns catalog-wide unique trayGroupIds for
Block 9 tray_uid factory pairs, and emits:
  app/src/main/assets/rfid/dumps.bin                    (BSRF v1 Data48, 768 B/dump)
  app/src/main/assets/rfid/catalog.json                 (compact bilingual variant index)
  app/src/main/assets/rfid/LICENSE-RFID-LIBRARY-GPLv3.txt
  app/src/main/assets/rfid/UPSTREAM_NOTICE.txt

Uses Python 3 standard library only (zero pip dependencies).
"""

from __future__ import annotations

import argparse
import collections
import datetime
import hashlib
import hmac
import json
import math
import re
import shutil
import struct
import subprocess
import sys
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

UPSTREAM_REPO_URL = "https://github.com/queengooborg/Bambu-Lab-RFID-Library.git"
DEFAULT_REPO_DIR = Path("third_party/Bambu-Lab-RFID-Library")
DEFAULT_OUT_DIR = Path("app/src/main/assets/rfid")
DEFAULT_I18N_FILE = Path(__file__).resolve().parent / "i18n_zh_aliases.json"

BSRF_MAGIC = b"BSRF"
SCHEMA_VERSION = 1
DATA48_STRIDE = 48 * 16  # 768 bytes (all 48 data blocks, trailers stripped)
HEADER_SIZE = 32
MIFARE_1K_BYTES = 1024

# Core blocks that MUST be non-zero for a valid, readable Bambu filament tag.
# Blocks 8, 10, 13, 14 are legitimately all-zero on many authentic older spools.
REQUIRED_NON_BLANK_BLOCKS = (0, 1, 2, 4, 5, 6, 9, 12)

HKDF_SALT = bytes([
    0x9A, 0x75, 0x9C, 0xF2, 0xC4, 0xF7, 0xCA, 0xFF,
    0x22, 0x2C, 0xB9, 0x76, 0x9B, 0x41, 0xBC, 0x96,
])

CLEAR_FILAMENT_LAB = (86.0, 0.0, 2.0)

# Active mainstream Bambu lines receive a mild tie-break prior in Snap matching.
MATERIAL_PRIOR: Dict[str, float] = {
    "PLA Basic": 0.04,
    "PLA Matte": 0.04,
    "PETG HF": 0.04,
    "PLA Silk+": 0.03,
    "PLA Silk": 0.02,
    "PLA Silk Multi-Color": 0.03,
    "PLA Basic Gradient": 0.03,
    "ABS": 0.03,
    "ASA": 0.03,
    "PETG Translucent": 0.03,
    "PLA Translucent": 0.03,
    "PLA-CF": 0.03,
    "PETG CF": 0.03,
    "PLA Metal": 0.02,
    "PLA Sparkle": 0.02,
    "PLA Galaxy": 0.02,
    "PLA Marble": 0.02,
    "PLA Wood": 0.02,
    "PLA Glow": 0.02,
    "PLA Tough+": 0.03,
    "ABS-GF": 0.02,
    "TPU for AMS": 0.02,
    "Support for PLA-PETG": 0.02,
    "Support for PLA (New Version)": 0.02,
    "PC": 0.02,
    "PAHT-CF": 0.02,
    "PA6-GF": 0.02,
    # Discontinued / legacy / niche lines get 0.00 prior
    "PETG Basic": 0.0,
    "PLA Tough": 0.0,
    "PLA Lite": 0.01,
    "TPU 75A (2.85mm)": 0.0,
}


@dataclass(frozen=True)
class ParsedDump:
    rel_path: str
    folder_key: Tuple[str, str, str]  # (category, material, color_name)
    uid_hex: str
    tray_uid_hex: str
    variant_id: str
    material_id: str
    filament_type: str
    detailed_type: str
    colors_rgba: Tuple[str, ...]
    alpha: int
    weight_g: int
    diameter_mm: float
    min_nozzle_mm: float
    min_hotend_c: int
    max_hotend_c: int
    bed_temp_c: int
    data48_bytes: bytes  # exact 768 bytes


@dataclass
class PackStats:
    scanned_files: int = 0
    rejected_size: int = 0
    rejected_bcc: int = 0
    rejected_blank_core: int = 0
    rejected_blank_sig: int = 0
    duplicate_uids_removed: int = 0
    cross_folder_misfiles_fixed: int = 0
    repaired_missing_trailer_keys: int = 0
    output_variants: int = 0
    output_dumps: int = 0
    single_dump_variants: int = 0
    natural_factory_pairs: int = 0
    dumps_bin_raw_bytes: int = 0
    dumps_bin_deflate6_bytes: int = 0
    catalog_json_raw_bytes: int = 0
    catalog_json_deflate6_bytes: int = 0


def hkdf_sha256_bambu(uid: bytes) -> Tuple[List[bytes], List[bytes]]:
    """Derives 16 Key A (RFID-A\\0) and 16 Key B (RFID-B\\0) sector keys per deriveKeys.py."""
    def _expand(info: bytes) -> List[bytes]:
        prk = hmac.new(HKDF_SALT, uid, hashlib.sha256).digest()
        okm = bytearray()
        t = b""
        counter = 1
        while len(okm) < 96:
            t = hmac.new(prk, t + info + bytes([counter]), hashlib.sha256).digest()
            okm.extend(t)
            counter += 1
        return [bytes(okm[i * 6:(i + 1) * 6]) for i in range(16)]

    return _expand(b"RFID-A\x00"), _expand(b"RFID-B\x00")


def srgb_to_lab_d65(r: int, g: int, b: int) -> Tuple[float, float, float]:
    """IEC 61966-2-1 sRGB -> CIE XYZ (D65/2deg) -> CIELAB."""
    def _lin(c: int) -> float:
        cs = max(0, min(255, c)) / 255.0
        return cs / 12.92 if cs <= 0.04045 else ((cs + 0.055) / 1.055) ** 2.4

    rl, gl, bl = _lin(r), _lin(g), _lin(b)
    x = 0.4124564 * rl + 0.3575761 * gl + 0.1804375 * bl
    y = 0.2126729 * rl + 0.7151522 * gl + 0.0721750 * bl
    z = 0.0193339 * rl + 0.1191920 * gl + 0.9503041 * bl

    eps = 216.0 / 24389.0
    kap = 24389.0 / 27.0

    def _f(t: float) -> float:
        return t ** (1.0 / 3.0) if t > eps else (kap * t + 16.0) / 116.0

    fx = _f(x / 0.95047)
    fy = _f(y / 1.00000)
    fz = _f(z / 1.08883)
    return (
        round(116.0 * fy - 16.0, 2),
        round(500.0 * (fx - fy), 2),
        round(200.0 * (fy - fz), 2),
    )


def rgba_hex_to_lab(rgba_hex: str) -> Tuple[float, float, float]:
    r = int(rgba_hex[0:2], 16)
    g = int(rgba_hex[2:4], 16)
    b = int(rgba_hex[4:6], 16)
    a = int(rgba_hex[6:8], 16)
    if a == 0:
        return CLEAR_FILAMENT_LAB
    return srgb_to_lab_d65(r, g, b)


def rgba_hex_to_composited_lab(
    rgba_hex: str,
    bg: Tuple[int, int, int] = (216, 216, 216),
) -> Tuple[float, float, float]:
    r = int(rgba_hex[0:2], 16)
    g = int(rgba_hex[2:4], 16)
    b = int(rgba_hex[4:6], 16)
    alpha = int(rgba_hex[6:8], 16) / 255.0
    if alpha <= 0.0:
        return CLEAR_FILAMENT_LAB
    cr = int(r * alpha + bg[0] * (1.0 - alpha))
    cg = int(g * alpha + bg[1] * (1.0 - alpha))
    cb = int(b * alpha + bg[2] * (1.0 - alpha))
    return srgb_to_lab_d65(cr, cg, cb)


def extract_data48(raw_1024: bytes) -> bytes:
    """Strips the 16 sector trailers (blocks 3,7,...,63) preserving all 48 data blocks verbatim."""
    if len(raw_1024) != MIFARE_1K_BYTES:
        raise ValueError(f"Expected {MIFARE_1K_BYTES} bytes, got {len(raw_1024)}")
    out = bytearray(DATA48_STRIDE)
    dst = 0
    for sector in range(16):
        src = sector * 64
        out[dst:dst + 48] = raw_1024[src:src + 48]
        dst += 48
    return bytes(out)


def parse_dump_bytes(
    raw: bytes,
    rel_path: str,
    folder_key: Tuple[str, str, str],
) -> Tuple[Optional[ParsedDump], Optional[str], bool]:
    """
    Parses a single 1,024-byte MIFARE Classic 1K Bambu dump.
    Returns (ParsedDump | None, reject_reason | None, had_missing_or_blank_trailer_keys).
    """
    if len(raw) != MIFARE_1K_BYTES:
        return None, "size", False

    blocks = [raw[i * 16:(i + 1) * 16] for i in range(64)]

    # Verify Block 0 BCC = XOR(UID[0..3])
    uid = blocks[0][0:4]
    expected_bcc = uid[0] ^ uid[1] ^ uid[2] ^ uid[3]
    if expected_bcc != blocks[0][4]:
        return None, "bcc", False

    # Verify core required data blocks are non-blank
    for bi in REQUIRED_NON_BLANK_BLOCKS:
        if blocks[bi] == b"\x00" * 16:
            return None, "blank_core", False

    # Verify RSA-2048 signature region (Sectors 10..15 data blocks) is non-blank
    sig_blocks = [blocks[b] for b in range(40, 64) if b % 4 != 3]
    if all(blk == b"\x00" * 16 for blk in sig_blocks):
        return None, "blank_sig", False

    # Audit trailer keys (informational; Data48 regenerates clean HKDF trailers on device)
    had_missing_keys = False
    for sector in range(16):
        tr = blocks[sector * 4 + 3]
        if tr[0:6] in (b"\x00" * 6, b"\xff" * 6) or tr[10:16] in (b"\x00" * 6, b"\xff" * 6):
            had_missing_keys = True
            break

    uid_hex = uid.hex().upper()
    variant_id = blocks[1][0:8].decode("ascii", errors="replace").replace("\x00", "").strip()
    material_id = blocks[1][8:16].decode("ascii", errors="replace").replace("\x00", "").strip()
    filament_type = blocks[2].decode("ascii", errors="replace").replace("\x00", "").strip()
    detailed_type = blocks[4].decode("ascii", errors="replace").replace("\x00", "").strip()

    primary_rgba = blocks[5][0:4].hex().upper()
    alpha = blocks[5][3]
    weight_g = struct.unpack("<H", blocks[5][4:6])[0]
    diameter_raw = struct.unpack("<f", blocks[5][8:12])[0]
    diameter_mm = round(diameter_raw, 2) if (0.5 <= diameter_raw <= 4.0 and math.isfinite(diameter_raw)) else 1.75

    bed_temp_c = struct.unpack("<H", blocks[6][6:8])[0]
    max_hotend_c = struct.unpack("<H", blocks[6][8:10])[0]
    min_hotend_c = struct.unpack("<H", blocks[6][10:12])[0]

    nozzle_raw = struct.unpack("<f", blocks[8][12:16])[0]
    min_nozzle_mm = round(nozzle_raw, 1) if (0.1 <= nozzle_raw <= 2.0 and math.isfinite(nozzle_raw)) else 0.2

    tray_uid_hex = blocks[9].hex().upper()

    # Block 16: Extra / Multi-Color Info (supports 1..4 colors; colors 2..4 stored in reversed ABGR)
    colors: List[str] = [primary_rgba]
    fmt_id = struct.unpack("<H", blocks[16][0:2])[0]
    color_cnt = struct.unpack("<H", blocks[16][2:4])[0] if fmt_id == 2 else 1
    if fmt_id == 2 and 2 <= color_cnt <= 4:
        for slot in range(color_cnt - 1):
            start = 4 + slot * 4
            extra_abgr = blocks[16][start:start + 4]
            if extra_abgr != b"\x00\x00\x00\x00":
                colors.append(extra_abgr[::-1].hex().upper())

    parsed = ParsedDump(
        rel_path=rel_path,
        folder_key=folder_key,
        uid_hex=uid_hex,
        tray_uid_hex=tray_uid_hex,
        variant_id=variant_id,
        material_id=material_id,
        filament_type=filament_type,
        detailed_type=detailed_type,
        colors_rgba=tuple(colors),
        alpha=alpha,
        weight_g=weight_g if weight_g > 0 else 1000,
        diameter_mm=diameter_mm,
        min_nozzle_mm=min_nozzle_mm,
        min_hotend_c=min_hotend_c,
        max_hotend_c=max_hotend_c,
        bed_temp_c=bed_temp_c,
        data48_bytes=extract_data48(raw),
    )
    return parsed, None, had_missing_keys


def classify_finish(category: str, material: str) -> str:
    m = material.lower()
    if category == "Support Material" or "support" in m or m == "pva":
        return "support"
    if "matte" in m:
        return "matte"
    if "silk" in m:
        return "silk"
    if "metal" in m:
        return "metal"
    if "sparkle" in m:
        return "sparkle"
    if "galaxy" in m:
        return "galaxy"
    if "marble" in m:
        return "marble"
    if "wood" in m:
        return "wood"
    if "glow" in m:
        return "glow"
    if "translucent" in m:
        return "translucent"
    if "-cf" in m or " cf" in m:
        return "cf"
    if "-gf" in m or " gf" in m:
        return "gf"
    if "aero" in m:
        return "aero"
    if "tough" in m:
        return "tough"
    if category == "TPU" or "tpu" in m:
        return "flexible"
    return "basic"


def classify_color_type(material: str, colors_rgba: Sequence[str], alpha: int) -> str:
    m = material.lower()
    if alpha == 0:
        return "clear"
    if alpha < 255 or "translucent" in m:
        return "translucent"
    if len(colors_rgba) >= 2:
        if "gradient" in m:
            return "gradient"
        return "dual" if len(colors_rgba) == 2 else "multi"
    return "solid"


def parse_readme_filament_codes(readme_path: Path) -> Dict[Tuple[str, str], str]:
    """Extracts (material_folder, color_folder) -> 5-digit filament code from upstream README.md."""
    codes: Dict[Tuple[str, str], str] = {}
    if not readme_path.exists():
        return codes
    text = readme_path.read_text(encoding="utf-8", errors="replace")
    # Match markdown links like [Orange](./PLA/PLA%20Basic/Orange) | 10300 |
    row_re = re.compile(r"\|\s*\[([^\]]+)\]\(\./([^)]+)\)\s*\|\s*(\d{5})\s*\|")
    from urllib.parse import unquote
    for m in row_re.finditer(text):
        rel = unquote(m.group(2))
        code = m.group(3)
        parts = [p for p in rel.split("/") if p]
        if len(parts) >= 3:
            codes[(parts[1], parts[2])] = code
    return codes


def resolve_dedup_and_misfiles(
    parsed_list: List[ParsedDump],
    stats: PackStats,
) -> Dict[Tuple[str, str, str], List[ParsedDump]]:
    """
    Applies Hygiene Rule #3:
    1) Compute each folder's dominant (variant_id, primary_rgba) signature from non-duplicated dumps.
    2) Deduplicate globally by 4-byte Block 0 UID; when a UID appears in >1 folder, assign it to
       the folder whose dominant signature matches its binary payload.
    """
    by_uid: Dict[str, List[ParsedDump]] = collections.defaultdict(list)
    for d in parsed_list:
        by_uid[d.uid_hex].append(d)

    # Dominant binary signature per folder using unique-UID dumps first
    folder_sigs: Dict[Tuple[str, str, str], collections.Counter] = collections.defaultdict(collections.Counter)
    for uid, items in by_uid.items():
        if len(items) == 1:
            it = items[0]
            folder_sigs[it.folder_key][(it.variant_id, it.colors_rgba[0])] += 1

    # Fallback for folders where all dumps were duplicated
    for uid, items in by_uid.items():
        if len(items) > 1:
            for it in items:
                if not folder_sigs[it.folder_key]:
                    folder_sigs[it.folder_key][(it.variant_id, it.colors_rgba[0])] += 1

    grouped: Dict[Tuple[str, str, str], List[ParsedDump]] = collections.defaultdict(list)
    for uid, items in sorted(by_uid.items()):
        if len(items) == 1:
            chosen = items[0]
        else:
            stats.duplicate_uids_removed += len(items) - 1
            distinct_folders = {it.folder_key for it in items}
            if len(distinct_folders) > 1:
                stats.cross_folder_misfiles_fixed += 1

                def _folder_score(it: ParsedDump) -> Tuple[int, int, str]:
                    sig = (it.variant_id, it.colors_rgba[0])
                    exact_votes = folder_sigs[it.folder_key].get(sig, 0)
                    color_votes = sum(
                        c for (_, rgba), c in folder_sigs[it.folder_key].items() if rgba == it.colors_rgba[0]
                    )
                    return (exact_votes, color_votes, it.rel_path)

                chosen = max(items, key=_folder_score)
            else:
                # Intra-folder duplicate: prefer non-"- 250g" clean path, else deterministic sorted order
                chosen = sorted(items, key=lambda x: (" - " in x.rel_path, x.rel_path))[0]

        grouped[chosen.folder_key].append(chosen)

    return grouped


def pack_library(
    repo_dir: Path,
    out_dir: Path,
    i18n_path: Path,
    upstream_commit: str,
) -> PackStats:
    stats = PackStats()
    i18n_raw = json.loads(i18n_path.read_text(encoding="utf-8"))
    color_i18n: Dict[str, Dict[str, object]] = i18n_raw.get("colors", {})
    readme_codes = parse_readme_filament_codes(repo_dir / "README.md")

    dump_files = sorted(repo_dir.rglob("*-dump.bin"))
    parsed_list: List[ParsedDump] = []

    for path in dump_files:
        rel = path.relative_to(repo_dir)
        parts = rel.parts
        # Hygiene Rule #1: parse (category, material, color) from parts[0:3] (handles depth-4 outliers!)
        if len(parts) < 4:
            continue
        stats.scanned_files += 1
        folder_key = (parts[0], parts[1], parts[2])
        raw = path.read_bytes()
        parsed, reject_reason, had_missing_keys = parse_dump_bytes(raw, str(rel), folder_key)
        if had_missing_keys:
            stats.repaired_missing_trailer_keys += 1
        if parsed is None:
            if reject_reason == "size":
                stats.rejected_size += 1
            elif reject_reason == "bcc":
                stats.rejected_bcc += 1
            elif reject_reason == "blank_core":
                stats.rejected_blank_core += 1
            elif reject_reason == "blank_sig":
                stats.rejected_blank_sig += 1
            continue
        parsed_list.append(parsed)

    grouped = resolve_dedup_and_misfiles(parsed_list, stats)

    # Assign catalog-wide globally unique trayGroupId per distinct 16-byte Block 9 tray_uid
    tray_group_ids: Dict[str, int] = {}
    next_group_id = 1

    def get_tray_group_id(tray_uid_hex: str) -> int:
        nonlocal next_group_id
        gid = tray_group_ids.get(tray_uid_hex)
        if gid is None:
            gid = next_group_id
            tray_group_ids[tray_uid_hex] = gid
            next_group_id += 1
        return gid

    # Sort variants deterministically with mainstream PLA/PETG first for optimal Deflate locality
    cat_order = {"PLA": 0, "PETG": 1, "ABS": 2, "ASA": 3, "TPU": 4, "PC": 5, "PA": 6, "Support Material": 7}
    sorted_keys = sorted(
        grouped.keys(),
        key=lambda k: (cat_order.get(k[0], 99), -MATERIAL_PRIOR.get(k[1], 0.0), k[1], k[2]),
    )

    dumps_payload = bytearray()
    variants_json: List[Dict[str, object]] = []
    dump_index = 0

    for folder_key in sorted_keys:
        cat, mat, color_en = folder_key
        items = grouped[folder_key]
        if not items:
            continue

        # Sort dumps inside variant: weight desc (1000g first), tray_uid, uid_hex
        items.sort(key=lambda d: (-d.weight_g, d.tray_uid_hex, d.uid_hex))

        # Representative metadata via majority vote across dumps in this variant
        rep_colors = collections.Counter(d.colors_rgba for d in items).most_common(1)[0][0]
        rep_alpha = int(rep_colors[0][6:8], 16)
        rep_min_hotend = collections.Counter(d.min_hotend_c for d in items if d.min_hotend_c > 0).most_common(1)
        rep_max_hotend = collections.Counter(d.max_hotend_c for d in items if d.max_hotend_c > 0).most_common(1)
        rep_bed = collections.Counter(d.bed_temp_c for d in items).most_common(1)
        rep_diam = collections.Counter(d.diameter_mm for d in items).most_common(1)[0][0]
        rep_nozzle = collections.Counter(d.min_nozzle_mm for d in items).most_common(1)[0][0]

        mat_ids = sorted({d.material_id for d in items if d.material_id})
        var_ids = sorted({d.variant_id for d in items if d.variant_id})

        i18n_entry = color_i18n.get(color_en, {})
        name_zh = str(i18n_entry.get("zh", color_en))
        aliases = list(i18n_entry.get("aliases", []))

        finish = classify_finish(cat, mat)
        color_type = classify_color_type(mat, rep_colors, rep_alpha)
        colors_lab = [list(rgba_hex_to_lab(c)) for c in rep_colors]
        colors_lab_comp = (
            [list(rgba_hex_to_composited_lab(c)) for c in rep_colors]
            if (0 < rep_alpha < 255)
            else None
        )

        # Build dump tuple entries & append Data48 payloads
        group_counts: collections.Counter = collections.Counter()
        dump_tuples: List[List[object]] = []
        for d in items:
            gid = get_tray_group_id(d.tray_uid_hex)
            group_counts[gid] += 1
            dump_tuples.append([dump_index, d.uid_hex, gid, d.weight_g])
            dumps_payload.extend(d.data48_bytes)
            dump_index += 1

        natural_pairs = sum(1 for c in group_counts.values() if c >= 2)
        stats.natural_factory_pairs += natural_pairs
        if len(items) <= 1:
            stats.single_dump_variants += 1

        variant_obj: Dict[str, object] = {
            "id": f"{cat}/{mat}/{color_en}",
            "category": cat,
            "material": mat,
            "materialIds": mat_ids,
            "variantIds": var_ids,
            "filamentCode": readme_codes.get((mat, color_en)),
            "nameEn": color_en,
            "nameZh": name_zh,
            "aliases": aliases,
            "finish": finish,
            "colorType": color_type,
            "colorsRgba": list(rep_colors),
            "colorsLab": colors_lab,
            "colorsLabComposited": colors_lab_comp,
            "alpha": rep_alpha,
            "minHotendC": rep_min_hotend[0][0] if rep_min_hotend else 190,
            "maxHotendC": rep_max_hotend[0][0] if rep_max_hotend else 230,
            "bedTempC": rep_bed[0][0] if rep_bed else 55,
            "diameterMm": rep_diam,
            "minNozzleMm": rep_nozzle,
            "prior": MATERIAL_PRIOR.get(mat, 0.01),
            "naturalPairCount": natural_pairs,
            "dumps": dump_tuples,
        }
        variants_json.append(variant_obj)

    stats.output_variants = len(variants_json)
    stats.output_dumps = dump_index

    # Assemble dumps.bin (32-byte header + Data48 payload)
    payload_bytes = bytes(dumps_payload)
    crc32_val = zlib.crc32(payload_bytes) & 0xFFFFFFFF
    commit_prefix = upstream_commit[:8].encode("ascii", errors="ignore").ljust(8, b"\x00")[:8]
    header = struct.pack(
        "<4sHHII8sII",
        BSRF_MAGIC,
        SCHEMA_VERSION,
        DATA48_STRIDE,
        dump_index,
        0,  # flags = 0 (plain Data48, Deflated by APK)
        commit_prefix,
        crc32_val,
        0,  # reserved
    )
    assert len(header) == HEADER_SIZE
    dumps_bin_bytes = header + payload_bytes

    built_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    catalog_obj = {
        "schemaVersion": SCHEMA_VERSION,
        "upstreamCommit": upstream_commit,
        "builtAt": built_at,
        "dumpCount": dump_index,
        "variants": variants_json,
    }
    catalog_bytes = json.dumps(catalog_obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")

    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "dumps.bin").write_bytes(dumps_bin_bytes)
    (out_dir / "catalog.json").write_bytes(catalog_bytes)

    # Copy upstream GPLv3 license & emit clear GPLv3 Data Aggregate notice
    upstream_license = repo_dir / "LICENSE"
    license_dest = out_dir / "LICENSE-RFID-LIBRARY-GPLv3.txt"
    if upstream_license.exists():
        shutil.copyfile(upstream_license, license_dest)
    else:
        license_dest.write_text(
            "GNU General Public License v3.0 (GPL-3.0)\n"
            "See https://github.com/queengooborg/Bambu-Lab-RFID-Library/blob/main/LICENSE\n",
            encoding="utf-8",
        )

    notice_text = (
        "Bambu SnapTap — Upstream RFID Dataset Notice (GPLv3 Data Aggregate)\n"
        "===================================================================\n\n"
        "The offline RFID dump dataset in this directory (dumps.bin, catalog.json) is\n"
        "packed at build time from the community-maintained repository:\n\n"
        f"  Repository : {UPSTREAM_REPO_URL}\n"
        "  License    : GNU General Public License v3.0 (GPL-3.0)\n"
        f"  Commit SHA : {upstream_commit}\n"
        f"  Built At   : {built_at}\n"
        f"  Contents   : {stats.output_variants} filament variants, {stats.output_dumps} unique Data48 dumps\n\n"
        "Per GPLv3 Section 5 (Aggregate), this passive dataset is packaged alongside\n"
        "the Apache-2.0 Bambu SnapTap application and is NOT linked as program code.\n"
        "You may inspect, replace, or rebuild this dataset from upstream source using:\n\n"
        "  python3 scripts/sync_rfid_library.py\n\n"
        "Full license text is bundled in LICENSE-RFID-LIBRARY-GPLv3.txt.\n"
    )
    (out_dir / "UPSTREAM_NOTICE.txt").write_text(notice_text, encoding="utf-8")

    stats.dumps_bin_raw_bytes = len(dumps_bin_bytes)
    stats.dumps_bin_deflate6_bytes = len(zlib.compress(dumps_bin_bytes, 6))
    stats.catalog_json_raw_bytes = len(catalog_bytes)
    stats.catalog_json_deflate6_bytes = len(zlib.compress(catalog_bytes, 6))
    return stats


def sync_upstream_repo(repo_dir: Path, skip_fetch: bool) -> str:
    if not skip_fetch:
        if (repo_dir / ".git").exists():
            subprocess.run(["git", "-C", str(repo_dir), "fetch", "--depth", "1", "origin"], check=True)
            subprocess.run(["git", "-C", str(repo_dir), "reset", "--hard", "FETCH_HEAD"], check=True)
        else:
            repo_dir.parent.mkdir(parents=True, exist_ok=True)
            subprocess.run(["git", "clone", "--depth", "1", UPSTREAM_REPO_URL, str(repo_dir)], check=True)

    if (repo_dir / ".git").exists():
        out = subprocess.check_output(["git", "-C", str(repo_dir), "rev-parse", "HEAD"], text=True).strip()
        return out
    return "local-test"


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Sync & pack Bambu-Lab-RFID-Library into Android assets.")
    parser.add_argument("--repo-dir", type=Path, default=DEFAULT_REPO_DIR)
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    parser.add_argument("--i18n", type=Path, default=DEFAULT_I18N_FILE)
    parser.add_argument("--skip-fetch", action="store_true", help="Use already-cloned local repo without git fetch")
    args = parser.parse_args(argv)

    commit = sync_upstream_repo(args.repo_dir, skip_fetch=args.skip_fetch)
    stats = pack_library(args.repo_dir, args.out_dir, args.i18n, commit)

    print(f"Synced Bambu-Lab-RFID-Library @ {commit[:12]}")
    print(f"  Scanned *-dump.bin : {stats.scanned_files}")
    print(f"  Rejected           : size={stats.rejected_size}, bcc={stats.rejected_bcc}, "
          f"blank_core={stats.rejected_blank_core}, blank_sig={stats.rejected_blank_sig}")
    print(f"  Deduped / Fixed    : dup_uids={stats.duplicate_uids_removed}, "
          f"cross_folder_misfiles={stats.cross_folder_misfiles_fixed}, "
          f"repaired_keys={stats.repaired_missing_trailer_keys}")
    print(f"  Output Catalog     : {stats.output_variants} variants ({stats.single_dump_variants} single-dump), "
          f"{stats.output_dumps} unique dumps, {stats.natural_factory_pairs} natural factory pairs")
    print(f"  dumps.bin          : {stats.dumps_bin_raw_bytes:,} B raw -> "
          f"{stats.dumps_bin_deflate6_bytes:,} B Deflate-6 ({stats.dumps_bin_deflate6_bytes / 1e6:.2f} MB)")
    print(f"  catalog.json       : {stats.catalog_json_raw_bytes:,} B raw -> "
          f"{stats.catalog_json_deflate6_bytes:,} B Deflate-6 ({stats.catalog_json_deflate6_bytes / 1e3:.1f} KB)")
    total_cmp = stats.dumps_bin_deflate6_bytes + stats.catalog_json_deflate6_bytes
    print(f"  Combined APK impact: {total_cmp:,} B ({total_cmp / 1e6:.2f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
