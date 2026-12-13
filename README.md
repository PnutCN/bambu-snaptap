<div align="center">

# Spool SnapTap

**100% offline 3D printing filament color matcher, multi-brand NFC tag inspector & local spool ledger for Android & HarmonyOS NEXT (AMS-compatible by default)**

[![Latest Release](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![Android CI](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=Android%20CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![HarmonyOS CI](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/harmonyos-ci.yml?branch=main&label=HarmonyOS%20CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/harmonyos-ci.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![HarmonyOS NEXT](https://img.shields.io/badge/HarmonyOS_NEXT-API_12%2B-0A59F7)](harmonyos/)
[![Languages](https://img.shields.io/badge/Languages-EN_%7C_ZH-555555)](README_ZH.md)

**English** | [简体中文](README_ZH.md)

[App Preview](#app-preview--core-capabilities) · [Supported Ecosystems](#supported-ecosystems--nfc-protocols) · [How to Use](#how-to-use) · [3D-Printed Spool Clip](#companion-tool-free-3d-printed-spool-clip) · [Catalog & Tag Sync](#catalog--reusable-spool-tag-backup) · [HarmonyOS NEXT](#harmonyos-next-native-edition) · [Download](#download--installation) · [Build & CI](#building-from-source)

</div>

---

## Overview

**Spool SnapTap** *(Chinese name: **耗材拍碰**)* is a **100% offline**, open-source **Android & HarmonyOS NEXT** utility designed for 3D printing filament color matching, multi-brand NFC tag inspection, and local spool inventory management — with **AMS-compatible workflows as the default mode** and full support for **10 printer ecosystems & open filament tag standards**. Point your phone's camera at any unlabeled or refill spool to match its printed label text and coil color against a 348-color offline filament catalog using on-device bilingual OCR and perceptual `CIELAB ΔE2000` color sampling, inspect existing filament tags across MIFARE Classic 1K, NTAG21x, and ISO 15693 media, and track active spools and UIDs in a local ledger.

When managing reusable spools, Spool SnapTap also supports backing up, migrating, and syncing compatible NFC tag profiles on device — with zero internet permissions on HarmonyOS NEXT, zero cloud calls, zero telemetry, and no Google Play Services runtime requirement.

---

## App Preview & Core Capabilities

Core offline workflow at a glance — **camera color & OCR matching**, **candidate swatch confirmation**, **NFC tag diagnostics**, and **local spool inventory tracking**:

<table>
  <tr>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/01-snap-camera.png" alt="Snap Camera — Offline OCR and CIELAB Color Crosshair" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/02-match-candidates.png" alt="Candidate Confirmation — Ranked Standard Filament Swatches" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/06-inspector.png" alt="Tag Inspector — Decoded Metadata and 16-Sector Health Grid" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/07-ledger.png" alt="Spool Ledger — Active Spools, Notes and UID Inventory" width="215" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>1. Offline Camera Matching</strong><br/>
      On-device OCR extracts label keywords while the crosshair locks the coil's <code>ΔE2000</code> color in real time.
    </td>
    <td align="center" valign="top">
      <strong>2. Swatch Confirmation</strong><br/>
      Compare ranked standard filament swatches with match %, hotend temps, and profile availability.
    </td>
    <td align="center" valign="top">
      <strong>3. Multi-Brand NFC Inspector</strong><br/>
      Decode UID, temps, colors, <code>tray_uid</code>, 16-sector ACLs, OpenPrintTag weight, and signature status on tap.
    </td>
    <td align="center" valign="top">
      <strong>4. Local Spool Ledger</strong><br/>
      Track active spools with protocol badges, notes, and paired UIDs; reclaim UIDs when spools run empty.
    </td>
  </tr>
</table>

---

## Supported Ecosystems & NFC Protocols

**AMS-Compatible (`AMS_COMPATIBLE`)** remains the default out-of-the-box mode. Switch protocols anytime from **Settings** or the quick ecosystem switcher pill:

| Ecosystem / Standard | Chip / RF Family | Capabilities | Notes |
| :--- | :---: | :--- | :--- |
| **AMS-Compatible** *(Default)* | MIFARE Classic 1K | Inspect, Local Backup, Dual-Tag Sync, Safe CUID Reset | FUID (`87 87 87`) default; Gen2 CUID with post-write Block-0 self-test & tear recovery |
| **Creality CFS** *(K2 Plus / Hi)* | MIFARE Classic 1K | Inspect, 1/2-Tag Sync | 66 material profiles; plain factory-key & UID-derived AES-128-ECB support |
| **Anycubic ACE Pro** *(Kobra 3 / S1)* | NTAG21x (NFC-A) | Inspect, Sync | 200 SKU catalog with page-20 ABGR color encoding; works without MIFARE Classic hardware |
| **QIDI Box** | MIFARE Classic 1K | Inspect, Sync | 35 materials & 24 colors |
| **Elegoo** | NTAG21x (NFC-A) | Inspect, Sync | Supports CANVAS (page 16) and EPC-256 (page 4) layouts |
| **Snapmaker U1** | MIFARE Classic 1K | **Inspect & Backup Only** | Displays exact RSA signature state (`VALID`/`INVALID`/`UNSIGNED`/`UNKNOWN`); read-only on stock firmware |
| **OpenPrintTag** *(Open Standard)* | ISO 15693 (NFC-V) | Inspect, Sync, Remaining Weight | RFC 8949 CBOR over Type-5 NDEF with addressed-UID write safety & remaining-gram tracking |
| **OpenTag3D** *(Open Standard)* | NTAG215 / NTAG216 | Inspect, Sync | Compact binary payload; automatically enforces ≥ 504 B capacity |
| **OpenSpool** *(Open Standard)* | NTAG21x (NFC-A) | Inspect, Sync | JSON-over-NDEF profile format |
| **TigerTag** *(Open Standard)* | NTAG21x (NFC-A) | Inspect, Sync | Binary multi-color & material metadata layout |

> [!NOTE]
> **Cross-Platform Byte-Level Parity:** All 8 non-AMS writable encoders are verified across all 348 catalog variants (`2,784` test pairs) with **0 byte divergences** between Android (Kotlin) and HarmonyOS NEXT (ArkTS). All non-AMS writers also run a read-only pre-check and require explicit UID-scoped confirmation before overwriting any non-blank or foreign-protocol tag.

---

## Key Features

- **Offline Camera Color & Label Matching (`Snap`)** — On-device bilingual EN/ZH OCR (bundled offline recognizer on Android; native system `@kit.CoreVisionKit` on HarmonyOS NEXT with zero bundled model bloat) combined with `CIELAB ΔE2000` crosshair sampling, specular glare rejection, dual-color capture, and thermal-safety filtering.
- **Multi-Brand NFC Tag Inspector & Diagnostics (`Inspect`)** — Decodes MIFARE Classic 1K, NTAG21x, and ISO 15693 tags on contact, displaying material specs, colors, temperatures, `S00–S15` sector health (AMS), remaining grams (OpenPrintTag), and RSA signature state (Snapmaker U1). Supports local backup and read-only-safe CUID resets.
- **348-Color Offline Filament Catalog (`Catalog`)** — Browse and search an AMS-compatible filament color catalog spanning 48 material families with matte, silk, dual-color, and translucent swatch previews.
- **Local Spool & UID Ledger (`Ledger`)** — Tracks active spools with ecosystem badge pills (`AMS`, `CFS`, `ACE`, `QIDI`, `OpenPrintTag`...), custom notes, and assigned UIDs in local on-device storage (Room on Android; ArkData RDB on HarmonyOS) to prevent UID collisions and support smooth Auto-Refill.
- **Safe Reusable-Spool Tag Backup & Migration** — On-device RFC 5869 `HKDF-SHA256` key derivation, non-blank pre-write checks (zero writes on rejected/foreign tags), tear-safe sector locking with persistent reservation tracking, full readback verification, and post-write Block-0 self-testing for CUID media.
- **HarmonyOS NEXT Visual Design & Bilingual Localization** — Follows HarmonyOS NEXT design tokens (light & dark themes, 48 dp/vp touch targets, inset grouped cards, semi-modal sheets) with automatic English and Simplified Chinese localization.

---

## How to Use

### Step 1 · Prepare NFC & Compatible Tag Media

1. Enable **NFC** in your phone's quick settings (if NFC is off, Spool SnapTap displays a top banner with a shortcut to NFC settings).
2. If you only need camera color matching, catalog browsing, or spool inventory tracking, no NFC hardware is required. For NFC inspection or reusable-spool migration:
   - **AMS / Creality CFS / QIDI / Snapmaker U1**: 13.56 MHz MIFARE Classic 1K (**FUID** *recommended* or **Gen2 CUID** for AMS; standard Classic 1K for CFS/QIDI):
     - **25 mm adhesive NFC stickers** — thin circular labels suited for flat inner spool surfaces; or
     - **Standard Size-3 teardrop ABS NFC keyfobs (`40.3 × 31.8 × 3.7 mm`, 13.56 MHz MIFARE Classic 1K)** — durable, cost-effective, and ready to mount without opening the shell when paired with the companion 3D-printed spool clip below.
   - **Anycubic ACE / Elegoo / OpenSpool / TigerTag**: NTAG213 / NTAG215 / NTAG216 stickers or tags (**OpenTag3D** requires NTAG215/216 ≥ 504 B). Works even on phones without NXP MIFARE Classic hardware!
   - **OpenPrintTag**: ISO 15693 (NFC-V) tags (e.g., ST25TV / ICODE SLIX2). Works even on phones without MIFARE Classic hardware!
3. Tap the ecosystem badge pill or gear icon (`⚙️`) to pick your printer ecosystem (default: **AMS-Compatible**), media mode (**FUID** vs. **CUID**), and tag count (**Dual 2-tag** vs. **Single 1-tag**).

### Step 2 · Identify Label & Color (`Snap`)

Point the camera at your unlabeled or refill spool so both any **specification sticker** and the **wound filament coils** are visible:

- **Offline Label OCR**: Printed keywords such as `PLA Matte`, `PETG HF`, `Marine Blue`, or 5-digit filament codes latch automatically as green pills. Tap any pill to dismiss a false token, or tap **Reset** (`↺`) before the next spool.
- **Crosshair `ΔE2000` Color Sampling**: Aim the center reticle at the filament strands. Specular highlights and coil shadow grooves are filtered automatically (`Locked #0879C4`).
- **Swatch Confirmation**: Tap **Snap** to review ranked standard filament swatches, filter by material family in `< 1 ms`, or browse the full 348-color offline **Catalog**.

### Step 3 · Inspect Existing Tags & Track Your Inventory (`Inspect` & `Ledger`)

- **Inspect (`Inspect` tab)**: Tap any supported filament tag to view decoded specs, color dots, temperatures, `S00–S15` sector health (AMS), remaining weight (OpenPrintTag), or RSA signature state (Snapmaker U1). Supports local backup of your own existing tags and read-only-safe CUID resets.
- **Spool Ledger (`Ledger` tab)**: Filter active spools by ecosystem badge or material family, track assigned UIDs and custom slot notes, and tap **Mark Empty** once a spool finishes to reclaim its UIDs back into your local pool.

---

## Companion Tool-Free 3D-Printed Spool Clip

For makers who prefer durable, low-cost **Size-3 teardrop ABS NFC keyfobs (`40.3 × 31.8 × 3.7 mm`)** over adhesive stickers—without cracking open the keyfob shell—a companion **3D-printed quick-release spool clip** is available separately on MakerWorld:

- **360° Enclosed Recessed C-Groove** — Fully wraps and locks standard `40.3 × 31.8 × 3.7 mm` teardrop ABS keyfobs with zero disassembly and no glue required.
- **Contoured to Spool Inner Concave Dome** — Matches the curved inner wall of standard reusable spools for a rattle-free snap fit that never interferes with filament winding.
- **Ø55 mm Center Desiccant Box Compatible** — Leaves full clearance inside the central hub for standard `Ø55 mm` cylindrical silica-gel desiccant pods.
- **~3.4 g Support-Free Print** — Prints cleanly in one piece without supports and detaches quickly to transfer onto the next reusable spool.
- **3D Model Download**: `[MakerWorld Model Link — Coming Soon]` *(printable model files are hosted on MakerWorld and are not stored in this repository)*.

---

## Catalog & Reusable Spool Tag Backup

In addition to live camera matching, inspection, and ledger tracking, Spool SnapTap includes a full 348-color offline catalog and guided **dual-tag backup & migration** for reusable spools:

<table>
  <tr>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/en/05-catalog.png" alt="Offline Catalog — 348 AMS-Compatible Filament Swatches" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/en/03-tap-write.png" alt="Tag Backup and Migration — Paired Dual-UID Stepper" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/en/04-write-complete.png" alt="Sync Complete — Verified Tags and Opposing-Side Placement" width="235" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>Offline Catalog (348 Colors)</strong><br/>
      Search 48 material families by color name, polymer, or 5-digit code with matte, silk, dual-color, and translucent previews.
    </td>
    <td align="center" valign="top">
      <strong>Reusable Spool Tag Sync (1/2 → 2/2)</strong><br/>
      Sync paired dual UIDs (sharing Block 9 <code>tray_uid</code>) with anti-brick sector ordering, overwrite protection, and readback verification.
    </td>
    <td align="center" valign="top">
      <strong>Verified Placement &amp; Auto-Refill</strong><br/>
      Mount tags on opposite inner spool sides for omnidirectional reading, or sync another spool with a distinct UID pair.
    </td>
  </tr>
</table>

> [!TIP]
> **Built-In Safety Guards:** If a tag slips away mid-sync, **do not discard it**—re-tap the same tag to resume remaining sectors without reusing the UID on another card. For **CUID** tags, an automatic post-write **Block-0 lock self-test** halts Tag 2 with a red warning if an off-spec batch leaves Block 0 writable. For non-AMS protocols, any non-blank or foreign-protocol tag is rejected with **0 RF writes** until explicitly confirmed for that exact UID.

---

## HarmonyOS NEXT Native Edition

The repository includes a full native **HarmonyOS NEXT (API 12+ / HarmonyOS 5+)** ArkTS/ArkUI Stage application under [`harmonyos/`](harmonyos/):

- **100% Native HarmonyOS Kits — Zero Google/ML Kit Dependencies**:
  - Offline OCR via **`@kit.CoreVisionKit` (`textRecognition`)** — built-in on-device system OCR with zero bundled model overhead
  - Camera & glare-filtered swatch sampling via **`@kit.CameraKit` + `@kit.ImageKit`**
  - Foreground NFC across MIFARE Classic 1K, NTAG21x, and ISO 15693 via **`@kit.ConnectivityKit`** (`ohos.permission.NFC_TAG` — normal system-granted permission, no ACL required)
  - Local spool ledger & settings via **`@kit.ArkData`** (`relationalStore` + `preferences`)
- **Pure Offline Compliance**: Declares **no `ohos.permission.INTERNET`** (qualifying as a pure offline single-player app) and ships with built-in Privacy Policy and GPL-3.0 / AGPL-3.0 open-source notices.
- **Launch & Real-Device Testing Guide**: See [`docs/HARMONYOS_APPGALLERY.md`](docs/HARMONYOS_APPGALLERY.md).

---

## Download & Installation

Download the latest signed Android APK from [**GitHub Releases**](https://github.com/PnutCN/bambu-snaptap/releases/latest):

| APK Variant | Target Devices | Approx. Size |
| :--- | :--- | :---: |
| **`arm64-v8a`** *(Recommended)* | Modern 64-bit ARM Android phones and tablets | ~12 MB |
| **`armeabi-v7a`** | Older or entry-level 32-bit ARM Android devices | ~11 MB |
| **`x86_64`** | 64-bit x86 tablets, Chromebooks, and emulators | ~12 MB |
| **`x86`** | Legacy 32-bit x86 Android devices and emulators | ~12 MB |
| **`universal`** | All 4 architectures combined (choose if unsure) | ~24 MB |

- **Verify Integrity**:
  ```bash
  sha256sum -c SHA256SUMS.txt --ignore-missing
  ```
- **Hardware Requirements**:
  - **Android**: Requires **Android 8.0+** (API 26+). MIFARE Classic protocols (AMS, CFS, QIDI, U1) require MIFARE Classic NFC hardware; **NTAG21x** (Anycubic ACE, Elegoo, OpenTag3D, OpenSpool, TigerTag) and **ISO 15693** (OpenPrintTag) work on standard NFC Android phones even without NXP MIFARE Classic support. Camera matching, catalog browsing, and ledger tracking require no NFC hardware.
  - **Upgrading from Legacy `Bambu SnapTap` (`com.bambusnaptap`)**: `Spool SnapTap` uses application ID `com.spoolsnaptap` and installs side-by-side without overwriting an existing `com.bambusnaptap` install; keep the older app installed until you have checked your existing ledger records.

---

## Supported AMS Tag Modes

AMS-compatible spools use **13.56 MHz MIFARE Classic 1K** tags (`1024 B`, 4-byte UID, `SAK 0x08`, `ATQA 04 00`). Standard mobile NFC APIs support **FUID** and **Gen2 CUID** (direct Block-0 write) media—in both **25 mm sticker** and **Size-3 teardrop ABS keyfob (`40.3 × 31.8 × 3.7 mm`)** form factors. Gen1a backdoor magic tags (`0x40`/`0x43`) are not supported.

| Tag Family | Access Bits (`GPB = 0x69`) | Behavior | Recommended Use |
| :--- | :---: | :--- | :--- |
| **FUID** *(Default — Recommended)* | `87 87 87` | Hardware write-once (OTP) Block 0 UID with compatible MIFARE sector structure | Highest reliability for daily AMS & AMS Lite use |
| **CUID Gen2** *(Experimental)* | `8F 07 87` *(CUID Default)* | Retains Key A trailer write permission while disabling Key B auth | Reusable tags that can be reset and resynced |
| **CUID Gen2** *(Experimental)* | `07 87 8F` | Software full-lock across all data blocks and sector trailers | Permanent lock on spec-compliant CUID chips |
| **CUID Gen2** *(Experimental)* | `87 87 87` | Compatible MIFARE sector structure with Key B auth enabled | Control testing against AMS firmware |

---

## Building from Source

Detailed CI architecture, quality gates, and device QA playbooks live in [`docs/TESTING_AND_CI.md`](docs/TESTING_AND_CI.md) and [`docs/HARMONYOS_APPGALLERY.md`](docs/HARMONYOS_APPGALLERY.md).

### Android (`app/`)

```bash
# 1. Fetch and pack offline color catalog & community tag profile assets (gitignored)
python3 scripts/sync_rfid_library.py

# 2. Run i18n parity, Python unit tests, Android JVM unit tests, and Lint
python3 scripts/check_i18n_parity.py
python3 -m unittest discover -s scripts -p "test_*.py" -v
./gradlew testDebugUnitTest lintDebug
python3 scripts/verify_test_results.py --junit-dir app/build/test-results/testDebugUnitTest --min-tests 210

# 3. Build Release APKs (4 ABI splits + universal)
./gradlew assembleRelease
```

### HarmonyOS NEXT (`harmonyos/`)

```bash
# 1. Sync offline RFID assets into HarmonyOS rawfile directory (gitignored)
python3 harmonyos/scripts/sync_assets.py --source app/src/main/assets/rfid

# 2. Run HarmonyOS i18n/offline/no-Google-OCR gates and Node 24 ArkTS unit & integration tests
python3 harmonyos/scripts/check_harmony_i18n.py
python3 -m unittest discover -s harmonyos/tests -p "test_*.py" -v
node --import ./harmonyos/tests/ets-loader.mjs --test harmonyos/tests/domain/*.test.mjs
node --import ./harmonyos/tests/nfc/ets-loader-nfc.mjs --test harmonyos/tests/nfc/*.test.mjs
node --import ./harmonyos/tests/ets-loader.mjs --test harmonyos/tests/integration/*.test.mjs

# 3. Assemble HAP (requires DevEco Studio / HarmonyOS Command Line Tools)
cd harmonyos && ohpm install --all && hvigorw assembleHap --no-daemon
```

<details>
<summary><strong>Signing &amp; GitHub Actions Workflows</strong></summary>

- **Android CI (`.github/workflows/build.yml`)**: Runs 4 stages (i18n parity + Python tests → JVM tests with JUnit regression floor → Android Lint → Multi-ABI Release APK build & hygiene verification). Public `v*.*.*` tag releases strictly require production signing secrets (`ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`) and inject a monotonic `ANDROID_VERSION_CODE`; PR / branch builds fall back to debug signing for local verification.
- **HarmonyOS CI (`.github/workflows/harmonyos-ci.yml`)**: Runs offline permission checks (`ohos.permission.INTERNET` prohibited), zero-Google/ML-Kit OCR checks, 3-locale string parity, Python & Node 24 ArkTS tests, and real `hvigorw assembleHap --no-daemon` packaging on macOS (`macos-15`).

</details>

---

## Disclaimer, License & Credits

### Intended Use & Disclaimer

**Spool SnapTap** is an independent, community-developed open-source project and is **not** affiliated with, endorsed by, or sponsored by Bambu Lab, Creality, Anycubic, QIDI, Elegoo, Snapmaker, or Prusa Research. All product and ecosystem names are trademarks of their respective owners. This project is intended solely for personal filament inventory management, color matching, and inspecting, backing up, or migrating your own existing filament NFC tags onto reusable spools. It is not intended for commercial use or circumventing proprietary systems. Use NFC tags responsibly and at your own risk. *(Note: the statement above describes intended usage guidance and does not add restrictions beyond the GPL-3.0 license below.)*

### License

- **Application Source Code & Build Scripts (`app/`, `harmonyos/`, `scripts/`)**: Licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
- **Build-Time Packed Datasets (gitignored)**: Distributed in binary releases as a separate passive data aggregate per GPLv3/AGPLv3 Section 5, accompanied by `LICENSE-RFID-LIBRARY-GPLv3.txt`, `LICENSE-BambuStudio-AGPLv3.txt` (when synced from upstream), and `UPSTREAM_NOTICE.txt` (also viewable inside both apps under **Settings → Licenses**).

### Credits

- [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) *(GPL-3.0)* — Community-maintained collection of filament tag profiles.
- [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) *(AGPL-3.0)* — Upstream filament color catalog and RGBA metadata (`filaments_color_codes.json`).
- [`queengooborg/Bambu-Lab-RFID-Tag-Guide`](https://github.com/queengooborg/Bambu-Lab-RFID-Tag-Guide) & [`Bambu-Research-Group/RFID-Tag-Guide`](https://github.com/Bambu-Research-Group/RFID-Tag-Guide) — Community documentation on MIFARE Classic 1K filament tag structure and `HKDF-SHA256` key derivation.
- Community open specifications & protocol references for **OpenPrintTag**, **OpenTag3D**, **OpenSpool**, **TigerTag**, **Creality CFS**, **Anycubic ACE Pro**, **QIDI Box**, **Elegoo**, and **Snapmaker U1**.
