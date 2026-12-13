#!/usr/bin/env python3
# Copyright 2026 Bambu SnapTap Contributors
# SPDX-License-Identifier: GPL-3.0-or-later
# Licensed under the GNU General Public License v3.0 (see LICENSE).
"""Unit tests for scripts/sync_rfid_library.py."""

import io
import json
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import sync_rfid_library as packer  # noqa: E402


def build_synthetic_dump(
    uid_hex: str = "0A8BD1F2",
    variant_id: str = "A00-A0",
    material_id: str = "GFA00",
    filament_type: str = "PLA",
    detailed_type: str = "PLA Basic",
    primary_rgba: str = "FF6A13FF",
    extra_colors_rgba: tuple = (),
    weight_g: int = 1000,
    diameter_mm: float = 1.75,
    tray_uid_hex: str = "FAB16037462141379B084A128D9DADA0",
    block17_bytes: bytes = b"\x00" * 16,
    block18_bytes: bytes = b"\x00" * 16,
    legacy_b40_b41: bool = False,
    corrupt_bcc: bool = False,
    blank_block: int = -1,
    zero_trailers: bool = False,
) -> bytes:
    blocks = [bytearray(16) for _ in range(64)]

    uid = bytes.fromhex(uid_hex)
    bcc = uid[0] ^ uid[1] ^ uid[2] ^ uid[3]
    if corrupt_bcc:
        bcc ^= 0xFF
    blocks[0][0:4] = uid
    blocks[0][4] = bcc
    blocks[0][5] = 0x08
    blocks[0][6:8] = b"\x04\x00"
    blocks[0][8:16] = b"\x05\x11\x22\x33\x44\x55\x66\x90"

    blocks[1][0:8] = variant_id.encode("ascii").ljust(8, b"\x00")[:8]
    blocks[1][8:16] = material_id.encode("ascii").ljust(8, b"\x00")[:8]
    blocks[2][0:16] = filament_type.encode("ascii").ljust(16, b"\x00")[:16]
    blocks[4][0:16] = detailed_type.encode("ascii").ljust(16, b"\x00")[:16]

    blocks[5][0:4] = bytes.fromhex(primary_rgba)
    blocks[5][4:6] = struct.pack("<H", weight_g)
    blocks[5][8:12] = struct.pack("<f", diameter_mm)

    # drying_temp=55, drying_time=8, bed_type=1, bed_temp=55, max=230, min=190
    blocks[6][0:12] = struct.pack("<6H", 55, 8, 1, 55, 230, 190)
    blocks[8][12:16] = struct.pack("<f", 0.2)
    blocks[9][0:16] = bytes.fromhex(tray_uid_hex)
    blocks[10][4:6] = struct.pack("<H", 6625)
    blocks[12][0:16] = b"2025_11_22_14_17"
    blocks[13][0:8] = b"20251122"
    blocks[14][4:6] = struct.pack("<H", 330)

    # Block 16 multi-color (format=2, count=1+len(extra), extra colors reversed ABGR)
    blocks[16][0:2] = struct.pack("<H", 2)
    blocks[16][2:4] = struct.pack("<H", 1 + len(extra_colors_rgba))
    for i, c_rgba in enumerate(extra_colors_rgba[:3]):
        abgr = bytes.fromhex(c_rgba)[::-1]
        blocks[16][4 + i * 4:8 + i * 4] = abgr

    blocks[17][0:16] = block17_bytes
    blocks[18][0:16] = block18_bytes

    # RSA-2048 signature region (Sectors 10..15)
    if legacy_b40_b41:
        blocks[40][0:16] = bytes.fromhex("01D165E6112233445566778899AABBCC")
        blocks[41][0:16] = bytes.fromhex("F8365810AABBCCDDEEFF001122334455")
    else:
        blocks[40][0] = 0x01
        blocks[41][0:16] = b"\x00" * 16
    for b in range(42, 63):
        if b % 4 != 3:
            blocks[b][0:16] = bytes([(b + j) & 0xFF for j in range(16)])

    # Sector trailers
    if not zero_trailers:
        ka, kb = packer.hkdf_sha256_bambu(uid)
        for s in range(16):
            tr = blocks[s * 4 + 3]
            tr[0:6] = ka[s]
            tr[6:10] = bytes.fromhex("87878769")
            tr[10:16] = kb[s]

    if blank_block >= 0:
        blocks[blank_block] = bytearray(16)

    return b"".join(bytes(b) for b in blocks)


class TestSyncRfidLibrary(unittest.TestCase):
    def test_cached_catalog_without_license_refreshes_both_at_same_commit(self):
        with tempfile.TemporaryDirectory() as tmp:
            cache = Path(tmp)
            sha = "ab" * 20
            (cache / "metadata.json").write_text(json.dumps({"commit": sha}))
            (cache / "filaments_color_codes.json").write_text("{}")
            license_bytes = b"GNU AFFERO GENERAL PUBLIC LICENSE\nVersion 3"
            with patch.object(packer.subprocess, "check_output", return_value=sha + " refs/heads/master"), \
                    patch.object(packer.urllib.request, "urlopen", side_effect=[
                        io.BytesIO(b'{"data":[{}]}'), io.BytesIO(license_bytes),
                    ]) as fetch:
                catalog, commit = packer.sync_official_catalog(cache, skip_fetch=False)
                self.assertEqual(sha, commit)
                self.assertIn(sha, fetch.call_args_list[0].args[0].full_url)
                self.assertEqual(packer.OFFICIAL_LICENSE_URL.format(ref=sha), fetch.call_args_list[1].args[0])
                self.assertEqual(license_bytes, (cache / "LICENSE").read_bytes())
                self.assertEqual((catalog, sha), packer.sync_official_catalog(cache, skip_fetch=False))
                self.assertEqual(2, fetch.call_count)


    def test_cielab_verified_vectors(self):
        # Verified IEC 61966-2-1 sRGB -> D65/2deg CIELAB for #FF6A13
        l, a, b = packer.rgba_hex_to_lab("FF6A13FF")
        self.assertAlmostEqual(l, 63.03, places=2)
        self.assertAlmostEqual(a, 53.39, places=2)
        self.assertAlmostEqual(b, 68.31, places=2)

        # Translucent Clear (#00000000, alpha=0) must NOT map to jet black [0,0,0]
        self.assertEqual(packer.rgba_hex_to_lab("00000000"), (86.0, 0.0, 2.0))

        # Semi-transparent Blue (#0047BB80) composited over neutral gray is lighter than raw
        raw_l, _, _ = packer.rgba_hex_to_lab("0047BB80")
        comp_l, _, _ = packer.rgba_hex_to_composited_lab("0047BB80")
        self.assertGreater(comp_l, raw_l)

    def test_hkdf_known_vector_0A8BD1F2(self):
        ka, kb = packer.hkdf_sha256_bambu(bytes.fromhex("0A8BD1F2"))
        self.assertEqual(ka[0].hex().upper(), "77DF0DE13B1A")
        self.assertEqual(kb[0].hex().upper(), "C81092004E92")
        self.assertEqual(ka[15].hex().upper(), "5A563A3676F7")
        self.assertEqual(kb[15].hex().upper(), "D8490C26EAEE")

    def test_block16_four_color_and_block17_and_legacy_b40_b41(self):
        # Dawn Radiance 4-color ABGR test
        raw = build_synthetic_dump(
            uid_hex="064DBCDE",
            variant_id="A05-M8",
            material_id="GFA05",
            detailed_type="PLA Silk",
            primary_rgba="EC984CFF",
            extra_colors_rgba=("6CD4BCFF", "A66EB9FF", "D87694FF"),
            block17_bytes=bytes.fromhex("002F03C2060000000000000000000000"),
            block18_bytes=bytes.fromhex("DEADBEEF000000000000000000000000"),
            legacy_b40_b41=True,
        )
        parsed, err, _ = packer.parse_dump_bytes(raw, "PLA/PLA Silk Multi-Color/Dawn Radiance/064DBCDE/x-dump.bin",
                                                 ("PLA", "PLA Silk Multi-Color", "Dawn Radiance"))
        self.assertIsNone(err)
        self.assertIsNotNone(parsed)
        self.assertEqual(parsed.colors_rgba, ("EC984CFF", "6CD4BCFF", "A66EB9FF", "D87694FF"))
        self.assertEqual(len(parsed.data48_bytes), 768)
        # Verify Data48 preserves Block 17 (sector 4 blk 1 -> slot 13), Block 18 (slot 14),
        # and legacy Block 40 (sector 10 blk 0 -> slot 30) & Block 41 (slot 31) verbatim!
        self.assertEqual(parsed.data48_bytes[13 * 16:14 * 16], bytes.fromhex("002F03C2060000000000000000000000"))
        self.assertEqual(parsed.data48_bytes[14 * 16:15 * 16], bytes.fromhex("DEADBEEF000000000000000000000000"))
        self.assertEqual(parsed.data48_bytes[30 * 16:31 * 16], bytes.fromhex("01D165E6112233445566778899AABBCC"))
        self.assertEqual(parsed.data48_bytes[31 * 16:32 * 16], bytes.fromhex("F8365810AABBCCDDEEFF001122334455"))

    def test_full_packer_hygiene_dedup_misfiles_depth4_and_roundtrip(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            repo.mkdir(parents=True)
            out = Path(tmp) / "out"
            (repo / "LICENSE").write_text("GPLv3 TEST LICENSE", encoding="utf-8")
            (repo / "README.md").write_text(
                "| [Orange](./PLA/PLA%20Basic/Orange) | 10300 | A00-A0 | ✅ |\n",
                encoding="utf-8",
            )

            # 1) Natural factory pair in PLA Basic/Orange (same Block 9 tray_uid, 2 UIDs)
            orange_dir = repo / "PLA/PLA Basic/Orange"
            (orange_dir / "093855FB").mkdir(parents=True)
            (orange_dir / "093855FB/hf-mf-093855FB-dump.bin").write_bytes(
                build_synthetic_dump(uid_hex="093855FB", tray_uid_hex="FAB16037462141379B084A128D9DADA0", weight_g=1000)
            )
            (orange_dir / "2922AAFB").mkdir(parents=True)
            (orange_dir / "2922AAFB/custom_name-dump.bin").write_bytes(  # non hf-mf- filename
                build_synthetic_dump(uid_hex="2922AAFB", tray_uid_hex="FAB16037462141379B084A128D9DADA0", weight_g=1000, zero_trailers=True)
            )

            # 2) Cross-folder misfiled duplicate UID 4DD364F4 (real Orange copied into Pink)
            pink_dir = repo / "PLA/PLA Basic/Pink"
            (pink_dir / "11223344").mkdir(parents=True)
            (pink_dir / "11223344/hf-mf-11223344-dump.bin").write_bytes(
                build_synthetic_dump(uid_hex="11223344", variant_id="A00-P1", primary_rgba="F55A74FF", tray_uid_hex="11111111111111111111111111111111")
            )
            misfiled_orange = build_synthetic_dump(
                uid_hex="4DD364F4", variant_id="A00-A0", primary_rgba="FF6A13FF", weight_g=250,
                tray_uid_hex="22222222222222222222222222222222",
            )
            (orange_dir / "4DD364F4").mkdir(parents=True)
            (orange_dir / "4DD364F4/hf-mf-4DD364F4-dump.bin").write_bytes(misfiled_orange)
            (pink_dir / "4DD364F4").mkdir(parents=True)
            (pink_dir / "4DD364F4/hf-mf-4DD364F4-dump.bin").write_bytes(misfiled_orange)

            # 3) Depth-4 outlier (no UID subfolder)
            misty_dir = repo / "PETG/PETG Basic/Misty Blue"
            misty_dir.mkdir(parents=True)
            (misty_dir / "hf-mf-AEAC8A73-dump.bin").write_bytes(
                build_synthetic_dump(uid_hex="AEAC8A73", variant_id="G00-B1", material_id="GFG00",
                                     filament_type="PETG", detailed_type="PETG Basic",
                                     primary_rgba="7CA8C4FF", tray_uid_hex="33333333333333333333333333333333")
            )

            # 4) Corrupt dumps (bad BCC + blank core Block 1) MUST be rejected
            (orange_dir / "BADBCC01").mkdir(parents=True)
            (orange_dir / "BADBCC01/hf-mf-BADBCC01-dump.bin").write_bytes(
                build_synthetic_dump(uid_hex="DEADBE01", corrupt_bcc=True)
            )
            (orange_dir / "BLANK001").mkdir(parents=True)
            (orange_dir / "BLANK001/hf-mf-BLANK001-dump.bin").write_bytes(
                build_synthetic_dump(uid_hex="DEADBE02", blank_block=1)
            )

            stats = packer.pack_library(repo, out, packer.DEFAULT_I18N_FILE, "abcdef1234567890")

            self.assertEqual(stats.rejected_bcc, 1)
            self.assertEqual(stats.rejected_blank_core, 1)
            self.assertEqual(stats.duplicate_uids_removed, 1)
            self.assertEqual(stats.cross_folder_misfiles_fixed, 1)
            self.assertEqual(stats.repaired_missing_trailer_keys, 1)
            self.assertEqual(stats.output_variants, 3)
            self.assertEqual(stats.output_dumps, 5)
            self.assertEqual(stats.natural_factory_pairs, 1)

            # Verify catalog.json
            cat = json.loads((out / "catalog.json").read_text(encoding="utf-8"))
            self.assertEqual(cat["dumpCount"], 5)
            by_id = {v["id"]: v for v in cat["variants"]}

            orange = by_id["PLA/PLA Basic/Orange"]
            self.assertEqual(orange["filamentCode"], "10300")
            self.assertEqual(orange["nameZh"], "橙色")
            self.assertEqual(orange["colorsLab"], [[63.03, 53.39, 68.31]])
            self.assertEqual(orange["naturalPairCount"], 1)
            # Misfiled 4DD364F4 should be in Orange (3 dumps), NOT Pink (1 dump)!
            self.assertEqual(len(orange["dumps"]), 3)
            self.assertEqual(len(by_id["PLA/PLA Basic/Pink"]["dumps"]), 1)
            self.assertIn("PETG/PETG Basic/Misty Blue", by_id)

            # Verify natural factory pair shares trayGroupId & sorts 1000g before 250g
            d0, d1, d2 = orange["dumps"]
            self.assertEqual(d0[3], 1000)
            self.assertEqual(d1[3], 1000)
            self.assertEqual(d2[3], 250)
            self.assertEqual(d0[2], d1[2])  # same trayGroupId!
            self.assertNotEqual(d0[2], d2[2])

            # Verify dumps.bin BSRF header, CRC32, and record round-trip
            raw_bin = (out / "dumps.bin").read_bytes()
            magic, ver, stride, count, flags, sha8, crc32_stored, _ = struct.unpack("<4sHHII8sII", raw_bin[:32])
            self.assertEqual(magic, b"BSRF")
            self.assertEqual(ver, 1)
            self.assertEqual(stride, 768)
            self.assertEqual(count, 5)
            self.assertEqual(flags, 0)
            self.assertEqual(sha8, b"abcdef12")
            payload = raw_bin[32:]
            self.assertEqual(len(payload), 5 * 768)
            self.assertEqual(zlib.crc32(payload) & 0xFFFFFFFF, crc32_stored)

            # Verify UID at d0[0] matches d0[1]
            rec0 = payload[d0[0] * 768:(d0[0] + 1) * 768]
            self.assertEqual(rec0[0:4].hex().upper(), d0[1])

            # Verify notice & license emitted
            self.assertTrue((out / "LICENSE-RFID-LIBRARY-GPLv3.txt").exists())
            self.assertIn("abcdef1234567890", (out / "UPSTREAM_NOTICE.txt").read_text(encoding="utf-8"))

    def test_delta_e_2000_sharma_vector(self):
        # Standard Sharma, Wu & Dalal (2005) pair #1: expected 2.0425
        de = packer.delta_e_2000((50.0, 2.6772, -79.7751), (50.0, 0.0, -82.7485))
        self.assertAlmostEqual(de, 2.0425, places=4)
        self.assertAlmostEqual(packer.delta_e_2000((63.03, 53.39, 68.31), (63.03, 53.39, 68.31)), 0.0, places=6)

    def test_official_merge_blue_gray_dedup_rescue_and_safe_closest_writable(self):
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp) / "repo"
            repo.mkdir(parents=True)
            out = Path(tmp) / "out"
            (repo / "LICENSE").write_text("GPLv3 TEST LICENSE", encoding="utf-8")

            # 1) Bug #18: Duplicate Blue Gray + Blue Grey folders MUST merge into ONE canonical variant
            bg1 = repo / "PLA/PLA Basic/Blue Gray/11111111"
            bg1.mkdir(parents=True)
            (bg1 / "hf-mf-11111111-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="11111111", variant_id="A00-B01", material_id="GFA00",
                    primary_rgba="5B6579FF", tray_uid_hex="AA" * 16,
                )
            )
            bg2 = repo / "PLA/PLA Basic/Blue Grey/22222222"
            bg2.mkdir(parents=True)
            (bg2 / "hf-mf-22222222-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="22222222", variant_id="A00-B1", material_id="GFA00",
                    primary_rgba="5B6579FF", tray_uid_hex="BB" * 16,
                )
            )

            # 2) Misfiled PLA Lite Dark Gray (A18-D1) inside PLA Lite/Gray -> rescued cleanly!
            lite_gray = repo / "PLA/PLA Lite/Gray"
            (lite_gray / "33333333").mkdir(parents=True)
            (lite_gray / "33333333/hf-mf-33333333-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="33333333", variant_id="A18-D0", material_id="GFA18",
                    detailed_type="PLA Lite", primary_rgba="999D9DFF", tray_uid_hex="CC" * 16,
                )
            )
            (lite_gray / "44444444").mkdir(parents=True)
            (lite_gray / "44444444/hf-mf-44444444-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="44444444", variant_id="A18-D1", material_id="GFA18",
                    detailed_type="PLA Lite", primary_rgba="8C8B8CFF", tray_uid_hex="DD" * 16,
                )
            )

            # 3) Legacy RFID-only SKU not in official BambuStudio JSON
            legacy_dir = repo / "PLA/PLA Basic/Green/55555555"
            legacy_dir.mkdir(parents=True)
            (legacy_dir / "hf-mf-55555555-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="55555555", variant_id="A00-G0", material_id="GFA00",
                    primary_rgba="30CC88FF", tray_uid_hex="EE" * 16,
                )
            )

            # 4) TPU 1.75mm vs TPU 2.85mm diameter isolation test
            tpu175 = repo / "TPU/TPU for AMS/Black/66666666"
            tpu175.mkdir(parents=True)
            (tpu175 / "hf-mf-66666666-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="66666666", variant_id="U02-K0", material_id="GFU02",
                    filament_type="TPU", detailed_type="TPU for AMS",
                    primary_rgba="000000FF", diameter_mm=1.75, tray_uid_hex="F1" * 16,
                )
            )
            tpu285 = repo / "TPU/TPU 75A (2.85mm)/Black/77777777"
            tpu285.mkdir(parents=True)
            (tpu285 / "hf-mf-77777777-dump.bin").write_bytes(
                build_synthetic_dump(
                    uid_hex="77777777", variant_id="U06-K00", material_id="GFU06",
                    filament_type="TPU", detailed_type="TPU 75A",
                    primary_rgba="000000FF", diameter_mm=2.85, tray_uid_hex="F2" * 16,
                )
            )

            official_json = Path(tmp) / "filaments_color_codes.json"
            official_json.write_text(
                json.dumps({
                    "data": [
                        {
                            "fila_color_code": "10602", "fila_id": "GFA00", "color_code": "B1",
                            "fila_type": "PLA Basic", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Blue Gray", "zh": "蓝灰"},
                            "fila_color": ["#5B6579FF"],
                        },
                        {
                            "fila_color_code": "16101", "fila_id": "GFA18", "color_code": "D0",
                            "fila_type": "PLA Lite", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Gray", "zh": "灰色"},
                            "fila_color": ["#999D9DFF"],
                        },
                        {
                            "fila_color_code": "16102", "fila_id": "GFA18", "color_code": "D1",
                            "fila_type": "PLA Lite", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Dark Gray", "zh": "深灰"},
                            "fila_color": ["#8C8B8CFF"],
                        },
                        {
                            "fila_color_code": "13502", "fila_id": "GFA05", "color_code": "G1",
                            "fila_type": "PLA Silk", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Green", "zh": "绿色"},
                            "fila_color": ["#4CE4A0FF"],
                        },
                        {
                            "fila_color_code": "51100", "fila_id": "GFU00", "color_code": "K0",
                            "fila_type": "TPU 95A HF", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Black", "zh": "黑色"},
                            "fila_color": ["#101820FF"],
                        },
                        {
                            "fila_color_code": "56400", "fila_id": "GFU06", "color_code": "Y00",
                            "fila_type": "TPU 75A (2.85mm)", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Lemon Yellow", "zh": "柠檬黄"},
                            "fila_color": ["#FBDB65FF"],
                        },
                        {
                            "fila_color_code": "56100", "fila_id": "GFU06", "color_code": "K00",
                            "fila_type": "TPU 75A (2.85mm)", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Black", "zh": "黑色"},
                            "fila_color": ["#000000FF"],
                        },
                        {
                            "fila_color_code": "53100", "fila_id": "GFU02", "color_code": "K0",
                            "fila_type": "TPU for AMS", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Black", "zh": "黑色"},
                            "fila_color": ["#000000FF"],
                        },
                        {
                            "fila_color_code": "76100", "fila_id": "GFT02", "color_code": "K0",
                            "fila_type": "PPS-CF", "fila_color_type": "单色",
                            "fila_color_name": {"en": "Black", "zh": "黑色"},
                            "fila_color": ["#000000FF"],
                        },
                    ]
                }),
                encoding="utf-8",
            )

            license_bytes = b"GNU AFFERO GENERAL PUBLIC LICENSE\nVersion 3\nTEST"
            (official_json.parent / "LICENSE").write_bytes(license_bytes)
            stats = packer.pack_library(
                repo, out, packer.DEFAULT_I18N_FILE,
                upstream_commit="rfid11112222",
                official_json_path=official_json,
                official_commit="studio99998888",
            )
            self.assertEqual(stats.merged_duplicate_folders, 1)
            self.assertEqual(stats.rescued_misfiled_variants, 1)
            self.assertEqual(stats.official_only_variants, 4)
            self.assertEqual(stats.legacy_rfid_only_variants, 1)

            cat = json.loads((out / "catalog.json").read_text(encoding="utf-8"))
            self.assertEqual(cat["officialCatalogCommit"], "studio99998888")
            by_id = {v["id"]: v for v in cat["variants"]}

            # Merged Blue Gray has BOTH dumps and Blue Grey alias, no Blue Grey duplicate
            self.assertNotIn("PLA/PLA Basic/Blue Grey", by_id)
            blue_gray = by_id["PLA/PLA Basic/Blue Gray"]
            self.assertEqual(len(blue_gray["dumps"]), 2)
            self.assertIn("Blue Grey", blue_gray["aliases"])
            self.assertTrue(blue_gray["isOfficial"])
            self.assertIsNone(blue_gray["closestWritableVariantId"])

            # Rescued PLA Lite/Dark Gray has its 1 dump and PLA Lite/Gray has its 1 pure dump
            self.assertEqual(len(by_id["PLA/PLA Lite/Dark Gray"]["dumps"]), 1)
            self.assertEqual(len(by_id["PLA/PLA Lite/Gray"]["dumps"]), 1)

            # Legacy RFID-only SKU marked isOfficial=False and prior=0.0 (C9)
            self.assertFalse(by_id["PLA/PLA Basic/Green"]["isOfficial"])
            self.assertEqual(by_id["PLA/PLA Basic/Green"]["prior"], 0.0)
            # Option A: Official PETG Basic prior (0.04) > PETG HF prior (0.03)
            self.assertEqual(packer.MATERIAL_PRIOR["PETG Basic"], 0.04)
            self.assertEqual(packer.MATERIAL_PRIOR["PETG HF"], 0.03)

            # C2: Material names must NEVER leak into variant.aliases
            for v in cat["variants"]:
                for al in v["aliases"]:
                    self.assertNotIn(al.lower(), {"pla basic", "pla silk", "petg-cf", "support for pla", "support for pla/petg"})

            # 0-dump official PLA Silk Green maps to nearest same-polymer writable PLA variant
            silk_green = by_id["PLA/PLA Silk/Green"]
            self.assertTrue(silk_green["isOfficial"])
            self.assertEqual(silk_green["dumps"], [])
            self.assertIn("A05-G1", silk_green["variantIds"])
            self.assertIn("A05-G01", silk_green["variantIds"])
            self.assertEqual(silk_green["closestWritableVariantId"], "PLA/PLA Basic/Green")

            # Diameter isolation: 1.75mm TPU 95A HF -> TPU for AMS (1.75mm); 2.85mm TPU 75A -> TPU 75A (2.85mm)
            self.assertEqual(by_id["TPU/TPU 95A HF/Black"]["closestWritableVariantId"], "TPU/TPU for AMS/Black")
            self.assertEqual(by_id["TPU/TPU 75A (2.85mm)/Lemon Yellow"]["closestWritableVariantId"], "TPU/TPU 75A (2.85mm)/Black")

            # Thermal safety: PPS-CF (no writable PPS dumps) MUST NOT fall back to lower-temp polymer!
            self.assertIsNone(by_id["PPS/PPS-CF/Black"]["closestWritableVariantId"])

            # Notice cites both upstream repos & commits
            notice = (out / "UPSTREAM_NOTICE.txt").read_text(encoding="utf-8")
            self.assertIn("rfid11112222", notice)
            self.assertIn("studio99998888", notice)
            self.assertIn("BambuStudio", notice)
            self.assertIn("Spool SnapTap", notice)
            self.assertNotIn("Bambu SnapTap", notice)
            self.assertIn("AGPL-3.0", notice)
            self.assertIn(packer.STUDIO_LICENSE_NAME, notice)
            self.assertEqual(license_bytes, (out / packer.STUDIO_LICENSE_NAME).read_bytes())
            (official_json.parent / "LICENSE").unlink()
            packer.pack_library(repo, out, packer.DEFAULT_I18N_FILE, "rfid11112222", official_json_path=official_json)
            self.assertFalse((out / packer.STUDIO_LICENSE_NAME).exists())
            self.assertIn("BambuStudio/master/LICENSE", (out / "UPSTREAM_NOTICE.txt").read_text())


if __name__ == "__main__":
    unittest.main()
