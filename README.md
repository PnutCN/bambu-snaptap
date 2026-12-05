# Bambu SnapTap

> **一拍一碰 · 拓竹耗材 NFC 写卡器（Android）**

Snap a photo of a filament spool (bundled offline Chinese+English OCR + CIELAB `ΔE2000` crosshair color sampling) to quickly match an official Bambu Lab RFID profile, then tap a blank or reusable MIFARE Classic 1K tag (**FUID** / **CUID Gen2**) to write it directly from your Android phone — 100% offline, zero GMS runtime dependency, `arm64-v8a` Release APK **11.64 MiB (12.20 MB)**.

---

## Features

1. **一拍 (Camera-First Filament Matching)**
   - **Offline Chinese + English OCR**: Bundled Google ML Kit Text Recognition v2 (`com.google.mlkit:text-recognition-chinese:16.0.1`, containing both `Hani_ctc` and `Latn_ctc` models; zero network / zero GMS runtime required) with **Sticky OCR Pills** (instant frame-1 latching for unambiguous polymers/finishes/colors, fiber-percentage suffix parsing like `PETG-CF15`, and cross-face persistence when rotating from flange sticker to wound filament).
   - **Crosshair CIELAB `ΔE2000` Sampling & Sticker Auto-De-weighting**: Zero-copy `YUV_420_888` central circular ROI sampler with specular glare & strand-groove rejection, 4-frame EMA stability feedback, tap-to-lock AE/AWB, optional `补光稳色` torch toggle, optional 2nd-color capture (`+ 取第二色`) for Dual/Multi-Color Silk, **hard polymer thermal-safety gating** (confirmed polymer e.g. `PETG` cannot drift to `PLA`), and automatic **sticker-surface (white paper / cardboard / overlapping OCR text) color de-weighting** (`已按标签文字优先匹配`).
   - **Top 3–5 Swatch Confirmation**: Visual swatches (solid, translucent checkerboard, 2–4 color split/gradient), `< 1 ms` material override chips, and `trayGroupId`-aware spool capacity badges.

2. **色卡 (Full Offline Official Catalog — Build-Time Packed)**
   - Pulls all official `*-dump.bin` files at build time from [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) (GPLv3) via `scripts/sync_rfid_library.py` — **never committed to this repository**.
   - Packs into lossless `Data48` `dumps.bin` (48 data blocks / 768 B stride; trailers stripped and synthesized via HKDF-SHA256 at write time) + `catalog.json` with clean-room Chinese names & 3rd-party aliases.
   - Current upstream snapshot (`d27781108dc0`): **281 variants**, **9,595 unique dumps**, **1,991 natural factory dual-tag pairs** (matching Block 9 `tray_uid`), **3.07 MB** combined Deflate footprint in APK.

3. **贴卡写入 (Anti-Brick MIFARE Classic 1K NFC Writer)**
   - **Deterministic HKDF-SHA256 Key Derivation**: Pure JVM RFC 5869 HKDF-SHA256 (`RFID-A\0` / `RFID-B\0`) synthesizes all 16 Sector Trailers at write time with complement-nibble checksum guards and Block 0 BCC/SAK/ATQA pre-flight validation.
   - **Anti-Brick Write Order & Tear Recovery**: `1/4 Pre-Auth Scan (0 RF writes)` → `2/4 47 Non-Block-0 Data Blocks` → `3/4 Block 0 (UID)` → `4/4 Sector Trailers S1–S15, then Sector 0 Block 3 VERY LAST` → `Full 64-Block Readback`. Supports `PENDING_RE_TAP_FINISH` and mid-write tear recovery (automatically skips already-fused Block 0 on FUID).
   - **Tag & Access-Bit Modes**:
     - **FUID (App Default — Recommended)**: Hardware write-once OTP Block 0 with official Bambu **`87 87 87 69`** (`010 / 101`).
     - **CUID Gen2 (Experimental)** — switchable modes + **automatic Post-Write Block-0 ACL Self-Test** (non-destructive identical-bytes write probe that flags leaky CUID batches before they touch an AMS):
       - **`8F 07 87 69`** (`010 / 001`, **CUID Default**): Experimental reusable mode (`Bambu-Lab-RFID-Tag-Guide#21`; Key A retains trailer write; Key B auth disabled per NXP Table 6 Note 1).
       - **`07 87 8F 69`** (`010 / 111`): Software full-lock mode (permanent OTP-like lock on spec-compliant CUID silicon; Key B auth enabled).
       - **`87 87 87 69`** (`010 / 101`): Official Bambu access-bit control mode (Key B auth enabled; reusable via 3-pass Key B→Key A wipe on spec-compliant CUID).
   - **Safe CUID Wipe & Overwrite (Zero-Damage Genuine/FUID Guard)**: Runs a **Sector-0-Only Non-Destructive Block-0 Mutability Probe + NAK-Reconnect Rollback** BEFORE touching Sectors 1–15. Accidentally tapping a genuine Bambu spool tag or fused FUID aborts cleanly and restores Sector 0's original ACL with **zero data loss**.

4. **读卡 (Tag Inspector) & 台账 (Spool & UID Ledger)**
   - **Tag Inspector**: Instant tap decode (UID, ATQA/SAK, filament/colors/temps/`tray_uid`, 16-sector ACL health handling `8F 07 87` Key-B plaintext readback, non-destructive Block-0 safety self-test, armed-UID CUID wipe-to-blank, 1-tap `BAMBU_UNLOCKED_RECOVERY` restore, and clone-to-new-UID).
   - **Spool & UID Ledger**: Default Dual-Tag (`1/2 → 2/2`) prioritizes natural factory Block 9 `tray_uid` pairs for orientation-free AMS loading, enforces cross-spool `(uidHex, trayGroupId)` exclusivity for **AMS Auto-Refill**, safely downgrades the 15 upstream 1-dump-only variants to Single-Tag (with opt-in same-spool mirror setting), and supports empty-spool UID reclamation.

---

## Verified Build & Size Metrics

| Check | Verified Result |
|---|---|
| Python packer tests (`scripts/test_sync_rfid_library.py`) | **4 / 4 PASS** |
| Packed RFID catalog (`d27781108dc0`) | **281 variants · 9,595 dumps · 1,991 natural pairs** |
| Android JVM unit tests (`./gradlew testDebugUnitTest`) | **60 / 60 PASS** (`nfc/` 25, `domain/` 22, `vision/` 10, `data/` 3; 0 compiler warnings) |
| Release `arm64-v8a` APK (`app-release.apk`) | **12,205,233 B (11.64 MiB / 12.21 MB)** — 7.8 MB under 20 MB gate |
| 12-photo real-spool benchmark (exact catalog, `n=10`) | **10 / 10 (100%) Hit@1** (both instant 1-frame & 2-frame sticker capture; `12/12` Polymer@1) |
| APK composition | `lib/arm64-v8a/*.so` 4.22 MiB (`useLegacyPackaging=true`), `assets/rfid/*` 2.94 MiB, `classes.dex` 2.02 MiB, `assets/mlkit*` 1.84 MiB, res/other 0.54 MiB |
| Hygiene & signing | `arm64-v8a` only · zero barcode libs · ML Kit `datatransport` schedulers stripped · `apksigner` verified |

---

## Local Build & Install (macOS / Linux)

### Prerequisites
- **JDK 17** (`java -version`)
- **Python 3.10+** (stdlib only, no pip packages required)
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`, `platform-tools`) configured in `local.properties` (`sdk.dir=...`) or `ANDROID_HOME`
  - On macOS with Homebrew:
    ```bash
    brew install --cask android-commandlinetools
    yes | sdkmanager --sdk_root=/opt/homebrew/share/android-commandlinetools --licenses
    sdkmanager --sdk_root=/opt/homebrew/share/android-commandlinetools "platform-tools" "platforms;android-35" "build-tools;35.0.0"
    ```

### Build Steps
```bash
# 1. Sync & pack upstream Bambu Lab RFID dumps (gitignored)
python3 scripts/sync_rfid_library.py
python3 -m unittest discover -s scripts -p "test_*.py" -v

# 2. Run all JVM unit tests
./gradlew testDebugUnitTest

# 3. Build arm64-v8a Release APK (falls back to debug signing if KEYSTORE_* env vars are unset)
./gradlew assembleRelease

# 4. Install onto USB-connected Android phone (e.g., Xiaomi 14 HyperOS)
adb install -r app/build/outputs/apk/release/app-release.apk
```

---

## Safe Hardware Testing Protocol (Xiaomi 14 + Bambu AMS Gen 1)

1. **Phone-Only Loopback (1 Reusable CUID, `8F 07 87`)**:
   - Switch Settings to **CUID (Experimental) → `8F 07 87`**.
   - Write a swatch from `色卡` or `一拍`, verify the **Post-Write Block-0 ACL Self-Test** badge:
     - `✅ 通过 AMS 安全硅片自检` → silicon enforces Block-0 ACL; safe to proceed to AMS.
     - `⚠️ 漏写 CUID 批次警告` → silicon ignores Block-0 ACL; do **not** insert into AMS (likely to be soft-bricked).
   - Inspect in `读卡`, test CUID overwrite & wipe-to-blank, and optionally verify safe read-only rollback against a genuine Bambu tag (data remains 100% intact).
2. **Real AMS Compatibility Gate (`8F 07 87` & `87 87 87` Control)**:
   - Mount the self-tested CUID on a spool, load into AMS Gen 1, verify automatic filament/color recognition, then immediately remove and re-inspect in `读卡` to confirm Block 0 & all 16 sectors remain intact.
3. **Irreversible Lock / Production Rollout**:
   - Only after confirming your CUID batch survives AMS, test `07 87 8F` (permanent CUID lock) or write production **FUID (`87 87 87`)** tags, including dual-tag (`1/2 → 2/2`) 0°/180° loading and 2-spool same-color **AMS Auto-Refill**.

---

## Project Layout

```text
scripts/
  sync_rfid_library.py        # Build-time upstream fetcher & Data48 packer (Apache-2.0)
  i18n_zh_aliases.json        # Clean-room Chinese names & 3rd-party filament aliases
  test_sync_rfid_library.py   # Python unit tests
app/src/main/java/com/bambusnaptap/
  nfc/                        # HKDF-SHA256, AccessBits, TagProbe, MifareWriteEngine, CuidWipeEngine, NfcController
  data/                       # CatalogRepository, DumpStore (BSRF Data48), Room ledger, SettingsDataStore
  domain/                     # ColorMath (CIEDE2000), OcrNormalizer, FilamentMatcher, UidAllocator
  vision/                     # ColorRoiSampler (YUV->Lab), OcrAnalyzer (ML Kit CN+EN), SnapAnalysisPipeline
  ui/                         # Compose Material 3 screens: snap, catalog, write, inspector, ledger, settings
.github/workflows/build.yml   # CI build, tests, and < 20 MiB arm64-only APK gate
```

---

## License & Upstream Attribution

- **Application source code & `scripts/`**: Licensed under the [Apache License 2.0](LICENSE).
- **Build-time packed RFID data (`app/src/main/assets/rfid/`, gitignored)**: Derived at build time from [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) (GPLv3) and bundled as a separate data aggregate accompanied by `LICENSE-RFID-LIBRARY-GPLv3.txt` and `UPSTREAM_NOTICE.txt` (viewable in **Settings → Licenses & Notices**).
