#!/usr/bin/env python3
# Copyright 2026 Bambu SnapTap Contributors
# SPDX-License-Identifier: GPL-3.0-or-later
# Licensed under the GNU General Public License v3.0 (see LICENSE).
"""
Build-time Official Bambu Catalog + RFID Dump Library fetcher & Data48 packer for Spool SnapTap.

Merges two upstream passive datasets into Android assets at build time:
  1) https://github.com/queengooborg/Bambu-Lab-RFID-Library (GPLv3) -> live *-dump.bin payloads
  2) https://github.com/bambulab/BambuStudio (AGPLv3) filaments_color_codes.json -> official
     342-color Bambu Lab master catalog (bilingual ZH/EN names, 5-digit codes, RFID metadata, RGBA)

Validates & deduplicates all *-dump.bin files, merges duplicate upstream folders (e.g. Blue Gray/Grey,
PETG Translucent Clear), rescues misfiled official variants, computes D65/2deg CIELAB values and
same-polymer CIEDE2000 closestWritableVariantId fallbacks for 0-dump official SKUs, assigns
catalog-wide unique trayGroupIds for Block 9 tray_uid factory pairs, and emits:
  app/src/main/assets/rfid/dumps.bin                    (BSRF v1 Data48, 768 B/dump)
  app/src/main/assets/rfid/catalog.json                 (compact bilingual 348-variant index)
  app/src/main/assets/rfid/LICENSE-RFID-LIBRARY-GPLv3.txt
  app/src/main/assets/rfid/LICENSE-BAMBUSTUDIO-AGPLv3.txt (when BambuStudio is included)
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
import urllib.error
import urllib.request
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

UPSTREAM_REPO_URL = "https://github.com/queengooborg/Bambu-Lab-RFID-Library.git"
OFFICIAL_STUDIO_REPO_URL = "https://github.com/bambulab/BambuStudio.git"
OFFICIAL_LICENSE_URL = "https://raw.githubusercontent.com/bambulab/BambuStudio/{ref}/LICENSE"
STUDIO_LICENSE_NAME = "LICENSE-BAMBUSTUDIO-AGPLv3.txt"
OFFICIAL_COLORS_RAW_URL_TEMPLATE = (
    "https://raw.githubusercontent.com/bambulab/BambuStudio/{ref}/"
    "resources/profiles/BBL/filament/filaments_color_codes.json"
)

DEFAULT_REPO_DIR = Path("third_party/Bambu-Lab-RFID-Library")
DEFAULT_BAMBUSTUDIO_DIR = Path("third_party/bambustudio")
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

# Upstream RFID repo duplicate folders that refer to the exact same official SKU (Bug #18).
CANONICAL_FOLDER_ALIASES: Dict[Tuple[str, str, str], Tuple[str, str, str]] = {
    ("PLA", "PLA Basic", "Blue Grey"): ("PLA", "PLA Basic", "Blue Gray"),
    ("PETG", "PETG Translucent", "Translucent Clear"): ("PETG", "PETG Translucent", "Clear"),
}

# Preserve search aliases when merging duplicate folder names.
MERGED_FOLDER_EXTRA_ALIASES: Dict[Tuple[str, str, str], List[str]] = {
    ("PLA", "PLA Basic", "Blue Gray"): ["Blue Grey"],
    ("PETG", "PETG Translucent", "Clear"): ["Translucent Clear"],
}

# Mapping from RFID library material folder names to BambuStudio official fila_type values.
RFID_MATERIAL_TO_OFFICIAL: Dict[str, str] = {
    "PETG CF": "PETG-CF",
    "PLA Basic Gradient": "PLA Basic",
    "PLA Silk Multi-Color": "PLA Silk",
    "Support for PA-PET": "Support for PA/PET",
    "Support for PLA-PETG": "Support for PLA/PETG",
    "Support for PLA (New Version)": "Support for PLA",
}

# Reverse map when creating new official-only entries for materials whose folder uses '-' instead of '/'.
OFFICIAL_MATERIAL_NORMALIZED: Dict[str, str] = {
    "PETG-CF": "PETG CF",
    "Support for PA/PET": "Support for PA-PET",
    "Support for PLA/PETG": "Support for PLA-PETG",
}

# Targeted corrections for confirmed upstream BambuStudio ZH mistranslations (C12).
OFFICIAL_ZH_OVERRIDES: Dict[Tuple[str, str], str] = {
    ("PETG Matte", "Cyan"): "青色",
}

# Thermal/diameter/nozzle fallback specs for 0-dump official materials that have no live dumps yet:
# (min_hotend_c, max_hotend_c, bed_temp_c, diameter_mm, min_nozzle_mm)
OFFICIAL_MATERIAL_SPECS: Dict[str, Tuple[int, int, int, float, float]] = {
    "PLA Dynamic": (190, 230, 55, 1.75, 0.2),
    "PLA Basic": (190, 230, 55, 1.75, 0.2),
    "PLA Matte": (190, 230, 55, 1.75, 0.2),
    "PLA Silk": (210, 240, 55, 1.75, 0.2),
    "PLA Tough": (190, 230, 55, 1.75, 0.2),
    "PLA Aero": (220, 260, 55, 1.75, 0.4),
    "PLA Lite": (190, 230, 55, 1.75, 0.2),
    "PLA-CF": (210, 240, 55, 1.75, 0.4),
    "PETG Basic": (230, 260, 70, 1.75, 0.2),
    "PETG HF": (230, 260, 70, 1.75, 0.2),
    "PETG Matte": (230, 260, 70, 1.75, 0.2),
    "ABS": (240, 270, 80, 1.75, 0.2),
    "ABS-GF": (240, 270, 80, 1.75, 0.4),
    "PA6-CF": (260, 290, 100, 1.75, 0.4),
    "PA6-GF": (260, 290, 100, 1.75, 0.4),
    "PPA-CF": (280, 310, 100, 1.75, 0.4),
    "PET-CF": (260, 290, 80, 1.75, 0.4),
    "PPS-CF": (310, 340, 100, 1.75, 0.4),
    "TPU 95A": (200, 240, 35, 1.75, 0.4),
    "TPU 95A HF": (220, 240, 35, 1.75, 0.4),
    "TPU 90A": (210, 240, 35, 1.75, 0.4),
    "TPU 85A": (210, 240, 35, 1.75, 0.4),
    "TPU 75A (2.85mm)": (200, 250, 35, 2.85, 0.2),
}

# Active mainstream Bambu lines receive a mild tie-break prior in Snap matching.
MATERIAL_PRIOR: Dict[str, float] = {
    "PLA Basic": 0.04,
    "PLA Matte": 0.04,
    "PETG Basic": 0.04,
    "PETG HF": 0.03,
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
    "PETG Matte": 0.02,
    "PLA Metal": 0.02,
    "PLA Sparkle": 0.02,
    "PLA Galaxy": 0.02,
    "PLA Marble": 0.02,
    "PLA Wood": 0.02,
    "PLA Glow": 0.02,
    "PLA Tough+": 0.03,
    "ABS-GF": 0.02,
    "TPU for AMS": 0.02,
    "TPU 95A HF": 0.02,
    "TPU 95A": 0.01,
    "TPU 90A": 0.01,
    "TPU 85A": 0.01,
    "Support for PLA-PETG": 0.02,
    "Support for PLA (New Version)": 0.02,
    "PC": 0.02,
    "PAHT-CF": 0.02,
    "PA6-GF": 0.02,
    "PA6-CF": 0.01,
    "PPA-CF": 0.01,
    "PET-CF": 0.01,
    "PPS-CF": 0.01,
    "PLA Dynamic": 0.01,
    # Discontinued / legacy / niche lines get 0.00 prior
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


@dataclass(frozen=True)
class OfficialFilamentEntry:
    filament_code: str
    fila_id: str
    color_code: str
    fila_type: str
    color_type_raw: str
    name_en: str
    name_zh: str
    colors_rgba: Tuple[str, ...]

    @property
    def canonical_variant_id(self) -> str:
        prefix = self.fila_id[2:] if self.fila_id.upper().startswith("GF") else self.fila_id
        return f"{prefix}-{self.color_code}".upper()


@dataclass
class PackStats:
    scanned_files: int = 0
    rejected_size: int = 0
    rejected_bcc: int = 0
    rejected_blank_core: int = 0
    rejected_blank_sig: int = 0
    duplicate_uids_removed: int = 0
    cross_folder_misfiles_fixed: int = 0
    merged_duplicate_folders: int = 0
    rescued_misfiled_variants: int = 0
    repaired_missing_trailer_keys: int = 0
    output_variants: int = 0
    writable_variants: int = 0
    official_variants: int = 0
    official_only_variants: int = 0
    legacy_rfid_only_variants: int = 0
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


def delta_e_2000(
    lab1: Sequence[float],
    lab2: Sequence[float],
    kl: float = 1.0,
    kc: float = 1.0,
    kh: float = 1.0,
) -> float:
    """Exact CIEDE2000 color difference (Sharma, Wu, Dalal 2005)."""
    l1, a1, b1 = float(lab1[0]), float(lab1[1]), float(lab1[2])
    l2, a2, b2 = float(lab2[0]), float(lab2[1]), float(lab2[2])

    c1 = math.hypot(a1, b1)
    c2 = math.hypot(a2, b2)
    c_bar = 0.5 * (c1 + c2)
    c_bar7 = c_bar ** 7
    pow25_7 = 25.0 ** 7
    g = 0.5 * (1.0 - math.sqrt(c_bar7 / (c_bar7 + pow25_7)))

    a1p = (1.0 + g) * a1
    a2p = (1.0 + g) * a2
    c1p = math.hypot(a1p, b1)
    c2p = math.hypot(a2p, b2)

    def _hp(b: float, ap: float) -> float:
        if abs(b) < 1e-12 and abs(ap) < 1e-12:
            return 0.0
        deg = math.degrees(math.atan2(b, ap))
        return deg + 360.0 if deg < 0.0 else deg

    h1p = _hp(b1, a1p)
    h2p = _hp(b2, a2p)

    dlp = l2 - l1
    dcp = c2p - c1p

    if c1p * c2p == 0.0:
        dhp = 0.0
    else:
        dh = h2p - h1p
        if abs(dh) <= 180.0:
            dhp = dh
        elif dh > 180.0:
            dhp = dh - 360.0
        else:
            dhp = dh + 360.0

    d_big_hp = 2.0 * math.sqrt(c1p * c2p) * math.sin(math.radians(dhp * 0.5))

    lp_bar = 0.5 * (l1 + l2)
    cp_bar = 0.5 * (c1p + c2p)

    if c1p * c2p == 0.0:
        hp_bar = h1p + h2p
    else:
        h_sum = h1p + h2p
        if abs(h1p - h2p) <= 180.0:
            hp_bar = 0.5 * h_sum
        elif h_sum < 360.0:
            hp_bar = 0.5 * (h_sum + 360.0)
        else:
            hp_bar = 0.5 * (h_sum - 360.0)

    t = (
        1.0
        - 0.17 * math.cos(math.radians(hp_bar - 30.0))
        + 0.24 * math.cos(math.radians(2.0 * hp_bar))
        + 0.32 * math.cos(math.radians(3.0 * hp_bar + 6.0))
        - 0.20 * math.cos(math.radians(4.0 * hp_bar - 63.0))
    )
    d_theta = 30.0 * math.exp(-(((hp_bar - 275.0) / 25.0) ** 2))
    cp_bar7 = cp_bar ** 7
    rc = 2.0 * math.sqrt(cp_bar7 / (cp_bar7 + pow25_7))

    lp_minus_50_sq = (lp_bar - 50.0) ** 2
    sl = 1.0 + (0.015 * lp_minus_50_sq) / math.sqrt(20.0 + lp_minus_50_sq)
    sc = 1.0 + 0.045 * cp_bar
    sh = 1.0 + 0.015 * cp_bar * t
    rt = -math.sin(math.radians(2.0 * d_theta)) * rc

    tl = dlp / (kl * sl)
    tc = dcp / (kc * sc)
    th = d_big_hp / (kh * sh)
    return math.sqrt(max(0.0, tl * tl + tc * tc + th * th + rt * tc * th))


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


def infer_category_from_material(material: str) -> str:
    m = material.strip().lower()
    if "support" in m or m == "pva":
        return "Support Material"
    if m.startswith("petg"):
        return "PETG"
    if m.startswith("pet-") or m == "pet":
        return "PET"
    if m.startswith("pps"):
        return "PPS"
    if m.startswith("pla"):
        return "PLA"
    if m.startswith("abs"):
        return "ABS"
    if m.startswith("asa"):
        return "ASA"
    if m.startswith("tpu"):
        return "TPU"
    if m.startswith("pc"):
        return "PC"
    if m.startswith("pa") or m.startswith("ppa"):
        return "PA"
    return "PLA"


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


def classify_color_type(
    material: str,
    colors_rgba: Sequence[str],
    alpha: int,
    official_color_type_raw: str = "",
) -> str:
    m = material.lower()
    if alpha == 0:
        return "clear"
    if alpha < 255 or "translucent" in m:
        return "translucent"
    if len(colors_rgba) >= 2:
        if "gradient" in m or official_color_type_raw == "渐变色":
            return "gradient"
        return "dual" if len(colors_rgba) == 2 else "multi"
    return "solid"


def parse_readme_filament_codes(readme_path: Path) -> Dict[Tuple[str, str], str]:
    """Extracts (material_folder, color_folder) -> 5-digit filament code from upstream README.md."""
    codes: Dict[Tuple[str, str], str] = {}
    if not readme_path.exists():
        return codes
    text = readme_path.read_text(encoding="utf-8", errors="replace")
    row_re = re.compile(r"\|\s*\[([^\]]+)\]\(\./([^)]+)\)\s*\|\s*(\d{5})\s*\|")
    from urllib.parse import unquote
    for m in row_re.finditer(text):
        rel = unquote(m.group(2))
        code = m.group(3)
        parts = [p for p in rel.split("/") if p]
        if len(parts) >= 3:
            codes[(parts[1], parts[2])] = code
    return codes


def load_official_catalog(official_json_path: Optional[Path]) -> List[OfficialFilamentEntry]:
    """Loads BambuStudio filaments_color_codes.json into typed entries."""
    if official_json_path is None or not official_json_path.exists():
        return []
    raw = json.loads(official_json_path.read_text(encoding="utf-8"))
    rows = raw.get("data", []) if isinstance(raw, dict) else []
    entries: List[OfficialFilamentEntry] = []
    for row in rows:
        code = str(row.get("fila_color_code", "")).strip()
        fila_id = str(row.get("fila_id", "")).strip().upper()
        color_code = str(row.get("color_code", "")).strip().upper()
        fila_type = str(row.get("fila_type", "")).strip()
        color_type_raw = str(row.get("fila_color_type", "")).strip()
        names = row.get("fila_color_name") or {}
        name_en = str(names.get("en", "")).strip()
        name_zh = str(names.get("zh", "")).strip() or name_en
        rgba_list = tuple(
            str(c).lstrip("#").strip().upper()
            for c in (row.get("fila_color") or [])
            if str(c).strip()
        )
        if not code or not fila_type or not name_en or not rgba_list:
            continue
        entries.append(
            OfficialFilamentEntry(
                filament_code=code,
                fila_id=fila_id,
                color_code=color_code,
                fila_type=fila_type,
                color_type_raw=color_type_raw,
                name_en=name_en,
                name_zh=name_zh,
                colors_rgba=rgba_list,
            )
        )
    return entries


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

    folder_sigs: Dict[Tuple[str, str, str], collections.Counter] = collections.defaultdict(collections.Counter)
    for uid, items in by_uid.items():
        if len(items) == 1:
            it = items[0]
            folder_sigs[it.folder_key][(it.variant_id, it.colors_rgba[0])] += 1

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
                chosen = sorted(items, key=lambda x: (" - " in x.rel_path, x.rel_path))[0]

        grouped[chosen.folder_key].append(chosen)

    return grouped


def rescue_misfiled_official_variants(
    grouped: Dict[Tuple[str, str, str], List[ParsedDump]],
    official_entries: List[OfficialFilamentEntry],
    stats: PackStats,
) -> Tuple[Dict[Tuple[str, str, str], OfficialFilamentEntry], List[OfficialFilamentEntry]]:
    """
    Links RFID folders to official BambuStudio entries, rescues any dumps whose exact
    (material_id, variant_id, primary_rgba) match an unmatched official entry (e.g.
    PLA Lite Dark Gray A18-D1 inside PLA Lite/Gray, PLA Palette Key A20-K00 inside Magenta),
    and returns:
      - folder_to_official: map from folder_key -> OfficialFilamentEntry
      - unmatched_official: official entries with 0 bundled dumps
    """
    if not official_entries:
        return {}, []

    official_by_mat_en: Dict[Tuple[str, str], OfficialFilamentEntry] = {
        (e.fila_type.lower(), e.name_en.lower()): e for e in official_entries
    }
    official_by_exact_id: Dict[Tuple[str, str], OfficialFilamentEntry] = {
        (e.fila_id.upper(), e.canonical_variant_id): e for e in official_entries
    }

    folder_to_official: Dict[Tuple[str, str, str], OfficialFilamentEntry] = {}
    matched_codes = set()
    for fk in list(grouped.keys()):
        official_mat = RFID_MATERIAL_TO_OFFICIAL.get(fk[1], fk[1])
        hit = official_by_mat_en.get((official_mat.lower(), fk[2].lower()))
        if hit is not None:
            folder_to_official[fk] = hit
            matched_codes.add(hit.filament_code)

    # Rescue exact-signature dumps belonging to official variants missing their own folder
    rescued_buckets: Dict[Tuple[str, str, str], List[ParsedDump]] = collections.defaultdict(list)
    rescued_official_map: Dict[Tuple[str, str, str], OfficialFilamentEntry] = {}
    for fk in list(grouped.keys()):
        remaining: List[ParsedDump] = []
        for d in grouped[fk]:
            off = official_by_exact_id.get((d.material_id.upper(), d.variant_id.upper()))
            if (
                off is not None
                and off.filament_code not in matched_codes
                and d.colors_rgba[0] == off.colors_rgba[0]
            ):
                norm_mat = OFFICIAL_MATERIAL_NORMALIZED.get(off.fila_type, off.fila_type)
                new_fk = (infer_category_from_material(norm_mat), norm_mat, off.name_en)
                rescued_buckets[new_fk].append(d)
                rescued_official_map[new_fk] = off
            else:
                remaining.append(d)
        if remaining:
            grouped[fk] = remaining
        else:
            del grouped[fk]

    for new_fk, items in rescued_buckets.items():
        grouped[new_fk].extend(items)
        off = rescued_official_map[new_fk]
        folder_to_official[new_fk] = off
        matched_codes.add(off.filament_code)
        stats.rescued_misfiled_variants += 1

    unmatched_official = [e for e in official_entries if e.filament_code not in matched_codes]
    return folder_to_official, unmatched_official


def _merge_aliases(
    name_en: str,
    name_zh: str,
    i18n_entry: Dict[str, object],
    extra: Sequence[str] = (),
) -> List[str]:
    seen = {name_en.strip().lower(), name_zh.strip().lower()}
    out: List[str] = []

    def _add(val: str) -> None:
        v = val.strip()
        if not v:
            return
        low = v.lower()
        if low not in seen:
            seen.add(low)
            out.append(v)

    i18n_zh = str(i18n_entry.get("zh", "")).strip()
    if i18n_zh:
        _add(i18n_zh)
    for a in i18n_entry.get("aliases", []) or []:
        _add(str(a))
    for a in extra:
        _add(a)
    return out


def _alternate_variant_id(variant_id: str) -> Optional[str]:
    """Converts A00-B1 <-> A00-B01 so 0-dump official tags match both factory batch formats."""
    if "-" not in variant_id:
        return None
    prefix, code = variant_id.split("-", 1)
    if len(code) == 2 and code[0].isalpha() and code[1].isdigit():
        return f"{prefix}-{code[0]}0{code[1]}".upper()
    if len(code) == 3 and code[0].isalpha() and code[1] == "0" and code[2].isdigit():
        return f"{prefix}-{code[0]}{code[2]}".upper()
    return None


def compute_closest_writable_fallbacks(variants_json: List[Dict[str, object]]) -> None:
    """
    Populates closestWritableVariantId for every 0-dump official variant using exact CIEDE2000
    restricted to same base polymer (category) AND same filament diameter (thermal + diameter safe).
    """
    writable = [v for v in variants_json if v["dumps"]]
    for v in variants_json:
        if v["dumps"]:
            v["closestWritableVariantId"] = None
            continue
        v_cat = str(v["category"])
        v_diam = float(v["diameterMm"])
        v_mat = str(v["material"])
        v_finish = str(v["finish"])
        v_lab = v["colorsLab"][0]  # type: ignore[index]

        pool = [
            w for w in writable
            if str(w["category"]) == v_cat and abs(float(w["diameterMm"]) - v_diam) < 0.05
        ]
        if not pool:
            v["closestWritableVariantId"] = None
            continue

        v_is_multi = len(v["colorsRgba"]) > 1  # type: ignore[arg-type]
        v_is_trans = int(v["alpha"]) < 255  # type: ignore[arg-type]
        v_is_fiber = v_finish in ("cf", "gf")

        def _fallback_cost(w: Dict[str, object]) -> Tuple[float, int, int, int, str]:
            de = delta_e_2000(v_lab, w["colorsLab"][0])  # type: ignore[index]
            w_is_multi = len(w["colorsRgba"]) > 1  # type: ignore[arg-type]
            w_is_trans = int(w["alpha"]) < 255  # type: ignore[arg-type]
            w_finish = str(w["finish"])
            w_is_fiber = w_finish in ("cf", "gf")
            penalty = 0.0
            if not v_is_multi and w_is_multi:
                penalty += 10.0
            if not v_is_trans and w_is_trans:
                penalty += 4.0
            if v_is_fiber != w_is_fiber:
                penalty += 4.0
            if v_finish not in ("marble", "wood", "glow") and w_finish in ("marble", "wood", "glow"):
                penalty += 4.0
            return (
                round(de + penalty, 4),
                0 if str(w["material"]) == v_mat else 1,
                0 if w_finish == v_finish else 1,
                -len(w["dumps"]),  # type: ignore[arg-type]
                str(w["id"]),
            )

        best = min(pool, key=_fallback_cost)
        v["closestWritableVariantId"] = str(best["id"])


def pack_library(
    repo_dir: Path,
    out_dir: Path,
    i18n_path: Path,
    upstream_commit: str,
    official_json_path: Optional[Path] = None,
    official_commit: str = "",
) -> PackStats:
    stats = PackStats()
    i18n_raw = json.loads(i18n_path.read_text(encoding="utf-8"))
    color_i18n: Dict[str, Dict[str, object]] = i18n_raw.get("colors", {})
    readme_codes = parse_readme_filament_codes(repo_dir / "README.md")
    official_entries = load_official_catalog(official_json_path)

    dump_files = sorted(repo_dir.rglob("*-dump.bin"))
    parsed_list: List[ParsedDump] = []
    merged_source_folders = set()

    for path in dump_files:
        rel = path.relative_to(repo_dir)
        parts = rel.parts
        # Hygiene Rule #1: parse (category, material, color) from parts[0:3] (handles depth-4 outliers!)
        if len(parts) < 4:
            continue
        stats.scanned_files += 1
        raw_folder_key = (parts[0], parts[1], parts[2])
        folder_key = CANONICAL_FOLDER_ALIASES.get(raw_folder_key, raw_folder_key)
        if folder_key != raw_folder_key:
            merged_source_folders.add(raw_folder_key)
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

    stats.merged_duplicate_folders = len(merged_source_folders)
    grouped = resolve_dedup_and_misfiles(parsed_list, stats)
    folder_to_official, unmatched_official = rescue_misfiled_official_variants(grouped, official_entries, stats)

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

    cat_order = {
        "PLA": 0, "PETG": 1, "ABS": 2, "ASA": 3, "TPU": 4,
        "PC": 5, "PA": 6, "PET": 7, "PPS": 8, "Support Material": 9,
    }
    sorted_keys = sorted(
        grouped.keys(),
        key=lambda k: (cat_order.get(k[0], 99), -MATERIAL_PRIOR.get(k[1], 0.0), k[1], k[2]),
    )

    dumps_payload = bytearray()
    variants_json: List[Dict[str, object]] = []
    dump_index = 0
    material_live_specs: Dict[str, Tuple[int, int, int, float, float]] = {}
    claimed_variant_ids: set[str] = set()

    for folder_key in sorted_keys:
        cat, mat, color_en = folder_key
        items = grouped[folder_key]
        if not items:
            continue

        items.sort(key=lambda d: (-d.weight_g, d.tray_uid_hex, d.uid_hex))

        rep_colors = collections.Counter(d.colors_rgba for d in items).most_common(1)[0][0]
        rep_alpha = int(rep_colors[0][6:8], 16)
        rep_min_hotend = collections.Counter(d.min_hotend_c for d in items if d.min_hotend_c > 0).most_common(1)
        rep_max_hotend = collections.Counter(d.max_hotend_c for d in items if d.max_hotend_c > 0).most_common(1)
        rep_bed = collections.Counter(d.bed_temp_c for d in items).most_common(1)
        rep_diam = collections.Counter(d.diameter_mm for d in items).most_common(1)[0][0]
        rep_nozzle = collections.Counter(d.min_nozzle_mm for d in items).most_common(1)[0][0]

        min_h = rep_min_hotend[0][0] if rep_min_hotend else 190
        max_h = rep_max_hotend[0][0] if rep_max_hotend else 230
        bed_t = rep_bed[0][0] if rep_bed else 55
        material_live_specs.setdefault(mat, (min_h, max_h, bed_t, rep_diam, rep_nozzle))

        off = folder_to_official.get(folder_key)
        is_official = (off is not None) or (not official_entries)

        # C3: Authentic official BambuStudio color fallback when older dumps encoded 00000000
        # for non-clear colors (e.g. PC/Clear Black #68686580, Support for PLA-PETG/Black #000000FF).
        if rep_colors[0] == "00000000" and off is not None and off.colors_rgba[0] != "00000000":
            rep_colors = off.colors_rgba
            rep_alpha = int(rep_colors[0][6:8], 16)

        mat_ids_set = {d.material_id.upper() for d in items if d.material_id}
        var_ids_set = {d.variant_id.upper() for d in items if d.variant_id}
        if off is not None:
            if off.fila_id:
                mat_ids_set.add(off.fila_id.upper())
            var_ids_set.add(off.canonical_variant_id)

        claimed_variant_ids.update(var_ids_set)

        i18n_entry = color_i18n.get(color_en, {})
        raw_name_zh = off.name_zh if (off is not None and off.name_zh) else str(i18n_entry.get("zh", color_en))
        name_zh = OFFICIAL_ZH_OVERRIDES.get((mat, color_en), raw_name_zh)
        # C2: Never inject material/fila_type names (e.g. "PLA Basic", "PLA Silk", "PETG-CF") into
        # variant.aliases — CatalogRepository.search() normalizes punctuation in material directly.
        extra_aliases = list(MERGED_FOLDER_EXTRA_ALIASES.get(folder_key, []))
        aliases = _merge_aliases(color_en, name_zh, i18n_entry, extra_aliases)

        filament_code = off.filament_code if off is not None else readme_codes.get((mat, color_en))
        finish = classify_finish(cat, mat)
        color_type = classify_color_type(
            mat, rep_colors, rep_alpha, off.color_type_raw if off is not None else ""
        )
        colors_lab = [list(rgba_hex_to_lab(c)) for c in rep_colors]
        colors_lab_comp = (
            [list(rgba_hex_to_composited_lab(c)) for c in rep_colors]
            if (0 < rep_alpha < 255)
            else None
        )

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
        if len(items) == 1:
            stats.single_dump_variants += 1
        if is_official:
            stats.official_variants += 1
        else:
            stats.legacy_rfid_only_variants += 1

        variants_json.append({
            "id": f"{cat}/{mat}/{color_en}",
            "category": cat,
            "material": mat,
            "materialIds": sorted(mat_ids_set),
            "variantIds": sorted(var_ids_set),
            "filamentCode": filament_code,
            "nameEn": color_en,
            "nameZh": name_zh,
            "aliases": aliases,
            "finish": finish,
            "colorType": color_type,
            "colorsRgba": list(rep_colors),
            "colorsLab": colors_lab,
            "colorsLabComposited": colors_lab_comp,
            "alpha": rep_alpha,
            "minHotendC": min_h,
            "maxHotendC": max_h,
            "bedTempC": bed_t,
            "diameterMm": rep_diam,
            "minNozzleMm": rep_nozzle,
            "prior": MATERIAL_PRIOR.get(mat, 0.01) if is_official else 0.0,
            "naturalPairCount": natural_pairs,
            "isOfficial": is_official,
            "closestWritableVariantId": None,
            "dumps": dump_tuples,
        })

    # Pre-claim canonical IDs of unmatched official entries so alternates never collide
    for off in unmatched_official:
        claimed_variant_ids.add(off.canonical_variant_id)

    # Append all 0-dump official BambuStudio variants
    for off in sorted(
        unmatched_official,
        key=lambda e: (
            cat_order.get(infer_category_from_material(e.fila_type), 99),
            -MATERIAL_PRIOR.get(OFFICIAL_MATERIAL_NORMALIZED.get(e.fila_type, e.fila_type), 0.0),
            e.fila_type,
            e.name_en,
        ),
    ):
        mat = OFFICIAL_MATERIAL_NORMALIZED.get(off.fila_type, off.fila_type)
        cat = infer_category_from_material(mat)
        specs = (
            material_live_specs.get(mat)
            or OFFICIAL_MATERIAL_SPECS.get(mat)
            or OFFICIAL_MATERIAL_SPECS.get(off.fila_type)
            or (200, 240, 55, 1.75, 0.2)
        )
        min_h, max_h, bed_t, diam, nozzle = specs
        rep_colors = off.colors_rgba
        rep_alpha = int(rep_colors[0][6:8], 16)
        finish = classify_finish(cat, mat)
        color_type = classify_color_type(mat, rep_colors, rep_alpha, off.color_type_raw)
        colors_lab = [list(rgba_hex_to_lab(c)) for c in rep_colors]
        colors_lab_comp = (
            [list(rgba_hex_to_composited_lab(c)) for c in rep_colors]
            if (0 < rep_alpha < 255)
            else None
        )

        var_ids = [off.canonical_variant_id]
        alt_vid = _alternate_variant_id(off.canonical_variant_id)
        if alt_vid is not None and alt_vid not in claimed_variant_ids:
            var_ids.append(alt_vid)
            claimed_variant_ids.add(alt_vid)

        i18n_entry = color_i18n.get(off.name_en, {})
        resolved_zh = OFFICIAL_ZH_OVERRIDES.get((mat, off.name_en), off.name_zh)
        aliases = _merge_aliases(off.name_en, resolved_zh, i18n_entry)

        stats.official_variants += 1
        stats.official_only_variants += 1
        variants_json.append({
            "id": f"{cat}/{mat}/{off.name_en}",
            "category": cat,
            "material": mat,
            "materialIds": [off.fila_id] if off.fila_id else [],
            "variantIds": sorted(var_ids),
            "filamentCode": off.filament_code,
            "nameEn": off.name_en,
            "nameZh": resolved_zh,
            "aliases": aliases,
            "finish": finish,
            "colorType": color_type,
            "colorsRgba": list(rep_colors),
            "colorsLab": colors_lab,
            "colorsLabComposited": colors_lab_comp,
            "alpha": rep_alpha,
            "minHotendC": min_h,
            "maxHotendC": max_h,
            "bedTempC": bed_t,
            "diameterMm": diam,
            "minNozzleMm": nozzle,
            "prior": MATERIAL_PRIOR.get(mat, 0.01),
            "naturalPairCount": 0,
            "isOfficial": True,
            "closestWritableVariantId": None,
            "dumps": [],
        })

    # Re-sort combined catalog deterministically (writable variants stay in dumps.bin index order)
    variants_json.sort(
        key=lambda v: (
            cat_order.get(str(v["category"]), 99),
            -float(v["prior"]),  # type: ignore[arg-type]
            str(v["material"]),
            str(v["nameEn"]),
        )
    )

    compute_closest_writable_fallbacks(variants_json)

    stats.output_variants = len(variants_json)
    stats.writable_variants = sum(1 for v in variants_json if v["dumps"])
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
        "officialCatalogCommit": official_commit,
        "builtAt": built_at,
        "dumpCount": dump_index,
        "variants": variants_json,
    }
    catalog_bytes = json.dumps(catalog_obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")

    out_dir.mkdir(parents=True, exist_ok=True)
    (out_dir / "dumps.bin").write_bytes(dumps_bin_bytes)
    (out_dir / "catalog.json").write_bytes(catalog_bytes)

    # Copy upstream GPLv3 license & emit clear Data Aggregate notice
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

    official_section = ""
    studio_dest = out_dir / STUDIO_LICENSE_NAME
    studio_source = official_json_path.parent / "LICENSE" if official_json_path else None
    if official_entries and studio_source and studio_source.is_file():
        shutil.copyfile(studio_source, studio_dest)
    else:
        studio_dest.unlink(missing_ok=True)
    if official_entries:
        license_ref = STUDIO_LICENSE_NAME if studio_dest.exists() else OFFICIAL_LICENSE_URL.format(ref="master")
        official_section = (
            "\n2) Official Bambu Lab Filament Color & Metadata Catalog\n"
            f"   Repository : {OFFICIAL_STUDIO_REPO_URL}\n"
            "   File       : resources/profiles/BBL/filament/filaments_color_codes.json\n"
            "   License    : GNU Affero General Public License v3.0 (AGPL-3.0)\n"
            f"   Text       : {license_ref}\n"
            f"   Commit SHA : {official_commit or 'local-cache'}\n"
            f"   Entries    : {len(official_entries)} official variants "
            f"({stats.official_only_variants} catalog-only awaiting local spool import)\n"
        )

    notice_text = (
        "Spool SnapTap — Upstream RFID & Catalog Dataset Notice (Data Aggregate)\n"
        "=======================================================================\n\n"
        "The offline datasets in this directory (dumps.bin, catalog.json) are\n"
        "packed at build time from passive upstream repositories:\n\n"
        "1) Community Bambu Lab RFID Dump Library\n"
        f"   Repository : {UPSTREAM_REPO_URL}\n"
        "   License    : GNU General Public License v3.0 (GPL-3.0)\n"
        f"   Commit SHA : {upstream_commit}\n"
        f"   Built At   : {built_at}\n"
        f"   Contents   : {stats.output_variants} total variants "
        f"({stats.writable_variants} writable / {stats.official_only_variants} official-only), "
        f"{stats.output_dumps} unique Data48 dumps\n"
        f"{official_section}\n"
        "Spool SnapTap (GPL-3.0) bundles these datasets as offline assets. The packer\n"
        "validates and deduplicates dumps, extracts Data48 blocks, merges catalog\n"
        "entries and translations, and computes color matches. Rebuild with:\n\n"
        "  python3 scripts/sync_rfid_library.py\n\n"
        "Full GPLv3 license text is bundled in LICENSE-RFID-LIBRARY-GPLv3.txt.\n"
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


def sync_official_catalog(
    bambustudio_dir: Path,
    skip_fetch: bool,
) -> Tuple[Optional[Path], str]:
    """Fetches & caches BambuStudio filaments_color_codes.json using stdlib + git ls-remote."""
    json_path = bambustudio_dir / "filaments_color_codes.json"
    meta_path = bambustudio_dir / "metadata.json"
    license_path = bambustudio_dir / "LICENSE"

    cached_commit = ""
    if meta_path.exists():
        try:
            cached_commit = str(json.loads(meta_path.read_text(encoding="utf-8")).get("commit", "")).strip()
        except Exception:
            cached_commit = ""

    if skip_fetch:
        if json_path.exists():
            return json_path, cached_commit or "local-cache"
        return None, ""

    remote_sha = ""
    try:
        out = subprocess.check_output(
            ["git", "ls-remote", OFFICIAL_STUDIO_REPO_URL, "refs/heads/master"],
            text=True,
            timeout=20,
        ).strip()
        if out:
            remote_sha = out.split()[0]
    except Exception:
        remote_sha = ""

    # Old caches may contain the catalog without the license. Refresh both at the same ref.
    complete_cache = json_path.is_file() and license_path.is_file()
    if remote_sha and remote_sha == cached_commit and complete_cache:
        return json_path, cached_commit

    ref = remote_sha or "master"
    url = OFFICIAL_COLORS_RAW_URL_TEMPLATE.format(ref=ref)
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "bambu-snaptap-packer/1.0"})
        with urllib.request.urlopen(req, timeout=30) as resp:
            raw_bytes = resp.read()
        # Validate JSON structure before overwriting cache
        parsed = json.loads(raw_bytes.decode("utf-8"))
        if not isinstance(parsed, dict) or not isinstance(parsed.get("data"), list) or not parsed["data"]:
            raise ValueError("Unexpected BambuStudio filaments_color_codes.json structure")
        license_url = OFFICIAL_LICENSE_URL.format(ref=ref)
        with urllib.request.urlopen(license_url, timeout=30) as resp:
            license_bytes = resp.read()
        if b"GNU AFFERO GENERAL PUBLIC LICENSE" not in license_bytes or b"Version 3" not in license_bytes:
            raise ValueError("Unexpected BambuStudio LICENSE")
        bambustudio_dir.mkdir(parents=True, exist_ok=True)
        json_path.write_bytes(raw_bytes)
        license_path.write_bytes(license_bytes)
        commit_val = ref
        meta_path.write_text(
            json.dumps(
                {
                    "commit": commit_val,
                    "fetchedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                    "sourceUrl": url,
                },
                indent=2,
            ) + "\n",
            encoding="utf-8",
        )
        return json_path, commit_val
    except Exception as exc:
        if complete_cache:
            print(f"WARNING: Failed to refresh BambuStudio official catalog ({exc}); using cache.", file=sys.stderr)
            return json_path, cached_commit or "local-cache"
        raise


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Sync & pack Official Bambu Catalog + RFID Library into Android assets.")
    parser.add_argument("--repo-dir", type=Path, default=DEFAULT_REPO_DIR)
    parser.add_argument("--bambustudio-dir", type=Path, default=DEFAULT_BAMBUSTUDIO_DIR)
    parser.add_argument("--official-json", type=Path, default=None, help="Optional explicit path to filaments_color_codes.json")
    parser.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    parser.add_argument("--i18n", type=Path, default=DEFAULT_I18N_FILE)
    parser.add_argument("--skip-fetch", action="store_true", help="Use already-cached local repos without network fetch")
    args = parser.parse_args(argv)

    commit = sync_upstream_repo(args.repo_dir, skip_fetch=args.skip_fetch)
    if args.official_json is not None:
        official_path: Optional[Path] = args.official_json
        official_commit = "custom-file"
    else:
        official_path, official_commit = sync_official_catalog(args.bambustudio_dir, skip_fetch=args.skip_fetch)

    stats = pack_library(
        args.repo_dir,
        args.out_dir,
        args.i18n,
        commit,
        official_json_path=official_path,
        official_commit=official_commit,
    )

    print(f"Synced Bambu-Lab-RFID-Library @ {commit[:12]} + BambuStudio @ {official_commit[:12]}")
    print(f"  Scanned *-dump.bin : {stats.scanned_files}")
    print(f"  Rejected           : size={stats.rejected_size}, bcc={stats.rejected_bcc}, "
          f"blank_core={stats.rejected_blank_core}, blank_sig={stats.rejected_blank_sig}")
    print(f"  Hygiene / Merge    : dup_uids={stats.duplicate_uids_removed}, "
          f"cross_folder_misfiles={stats.cross_folder_misfiles_fixed}, "
          f"merged_dup_folders={stats.merged_duplicate_folders}, "
          f"rescued_variants={stats.rescued_misfiled_variants}, "
          f"repaired_keys={stats.repaired_missing_trailer_keys}")
    print(f"  Output Catalog     : {stats.output_variants} total variants "
          f"({stats.writable_variants} writable, {stats.official_only_variants} official-only, "
          f"{stats.legacy_rfid_only_variants} legacy-rfid-only, {stats.single_dump_variants} single-dump), "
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
