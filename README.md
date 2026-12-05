<div align="center">

# Bambu SnapTap

**Offline filament matcher & MIFARE Classic 1K NFC tag writer for Android and Bambu Lab AMS**

[![Latest Release](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![CI Build](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![Languages](https://img.shields.io/badge/Languages-EN_%7C_ZH-555555)](README_ZH.md)

**English** | [简体中文](README_ZH.md)

</div>

---

## Overview

**Bambu SnapTap** turns an NFC-capable Android phone into a self-contained filament tag utility for Bambu Lab AMS and AMS Lite setups. Follow a fast **Snap → Confirm → Tap** workflow: point the camera at any third-party or unlabeled spool to match its label text and filament color against the official Bambu Lab catalog, confirm the target material and swatch, and tap a blank or reusable MIFARE Classic 1K tag to program it on the spot.

Everything runs **100% offline** on device—from bilingual optical character recognition and perceptual color matching to cryptographic sector key derivation—with zero cloud calls, zero telemetry, and no Google Play Services runtime requirement.

---

## Features

- **Offline Camera Matching (`Snap`)** — Combines bundled on-device English and Chinese OCR with central-crosshair CIELAB `ΔE2000` color sampling, specular glare rejection, optional dual-color capture, and polymer thermal-safety filtering to rank matching official swatches in real time.
- **Complete 348-Color Official Catalog (`Catalog`)** — Merges the official Bambu Studio color catalog across 48 filament families with community-verified signed RFID payloads. Official colors that do not yet have a bundled community dump can be unlocked locally in one tap by scanning an original spool in **Tag Inspector**, or written using the closest available swatch of the same polymer.
- **Safe FUID & CUID NFC Writing** — Derives all 16 sector keys on the fly via RFC 5869 `HKDF-SHA256`, validates Block 0 (`BCC`, `SAK`, `ATQA`) and access-bit complement nibbles before RF contact, writes Sector 0's trailer very last with tear recovery, and verifies every block via a full 64-block readback.
- **Dual-Tag Placement & AMS Auto-Refill (`Ledger`)** — Allocates factory-paired dual tags (`1/2 → 2/2` sharing Block 9 `tray_uid`) so spools read reliably in either orientation, enforces cross-spool UID exclusivity so **AMS Auto-Refill** works seamlessly across multiple spools, and reclaims UIDs when empty spools are retired.
- **Tag Inspector & Zero-Risk CUID Erase (`Inspect`)** — Decodes filament metadata, temperatures, colors, and a 16-sector ACL grid on contact. Before erasing or overwriting a CUID tag, a non-destructive Sector-0 mutability probe ensures genuine Bambu tags and locked FUID tags roll back cleanly with zero data modified.
- **Automatic Bilingual Localization** — Full English and Simplified Chinese interface following system locale settings, with native Android 13+ per-app language selection support.

---

## Download & Installation

Download the latest signed APK from [**GitHub Releases**](https://github.com/PnutCN/bambu-snaptap/releases/latest):

| APK Variant | Target Devices | Approx. Size |
| :--- | :--- | :---: |
| **`arm64-v8a`** *(Recommended)* | Modern 64-bit ARM Android phones and tablets | ~12 MB |
| **`armeabi-v7a`** | Older or entry-level 32-bit ARM Android devices | ~11 MB |
| **`x86_64`** | 64-bit x86 tablets, Chromebooks, and emulators | ~12 MB |
| **`x86`** | Legacy 32-bit x86 Android devices and emulators | ~12 MB |
| **`universal`** | All 4 architectures combined (choose if unsure) | ~24 MB |

- **Verify Integrity**: Every GitHub Release includes `SHA256SUMS.txt`. Verify your download before sideloading:
  ```bash
  sha256sum -c SHA256SUMS.txt --ignore-missing
  ```
- **Android Hardware Requirement**: Requires **Android 8.0+** (API 26+). Reading and writing tags requires an Android device with **MIFARE Classic 1K** NFC hardware support (standard on most NXP-equipped Android phones). Devices without MIFARE Classic hardware support can still browse the offline catalog and run camera matching.

---

## Supported NFC Tags & Modes

Bambu Lab AMS units use **13.56 MHz MIFARE Classic 1K** tags (`1024 B`, 4-byte UID, `SAK 0x08`, `ATQA 04 00`). Standard Android NFC APIs require **FUID** or **Gen2 CUID** (direct Block-0 write) tags; Gen1a backdoor magic tags (`0x40`/`0x43` wakeup) are not supported by Android's NFC stack.

| Tag Family | Access Bits (`GPB = 0x69`) | Behavior | Recommended Use |
| :--- | :---: | :--- | :--- |
| **FUID** *(Default — Recommended)* | `87 87 87` | Hardware write-once (OTP) Block 0 UID with official Bambu sector trailers | Highest reliability for daily AMS & AMS Lite use |
| **CUID Gen2** *(Experimental)* | `8F 07 87` *(CUID Default)* | Retains Key A trailer write permission while disabling Key B auth | Reusable tags that can be erased and rewritten |
| **CUID Gen2** *(Experimental)* | `07 87 8F` | Software full-lock across all data blocks and sector trailers | Permanent lock on spec-compliant CUID chips |
| **CUID Gen2** *(Experimental)* | `87 87 87` | Matches official Bambu sector trailers with Key B auth enabled | Control testing against AMS firmware |

> [!IMPORTANT]
> **Post-Write Block-0 Self-Test:** Certain off-spec CUID batches ignore Sector 0 access bits and leave Block 0 writable, allowing the AMS to overwrite the tag upon insertion. After every CUID write, Bambu SnapTap automatically performs a non-destructive Block-0 lock check and warns you immediately if a tag batch fails to enforce access bits.

---

## How It Works

```mermaid
flowchart LR
  A["1. Snap or Search<br/>Offline OCR + CIELAB ΔE2000"] --> B["2. Confirm Swatch<br/>348-Color Official Catalog"]
  B --> C["3. Allocate UIDs<br/>HKDF-SHA256 + Signed Payload"]
  C --> D["4. Tap NFC Tag<br/>Anti-Brick Write + Self-Test"]
  D --> E["5. Load into AMS<br/>Auto-Detect & Auto-Refill"]
```

**Build-Time Asset Packing:** Third-party RFID dumps and upstream catalog files are never committed to this Git repository (`third_party/` and `app/src/main/assets/rfid/` are gitignored). During the build, `scripts/sync_rfid_library.py` fetches the official Bambu Studio color catalog and community-contributed signed dumps, validates and deduplicates payloads into a compact `Data48` (`768 B`/dump) binary store, and lets the app synthesize sector trailers on device at write time via `HKDF-SHA256`.

---

## Building from Source

### Prerequisites

- **JDK 17**
- **Python 3.10+** (uses Python standard library only; zero `pip` packages required)
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`) configured via `ANDROID_HOME` or `local.properties` (`sdk.dir=...`)

### Quick Build

```bash
# 1. Fetch and pack the offline catalog & RFID assets (gitignored)
python3 scripts/sync_rfid_library.py

# 2. Run Python packer tests and Android JVM unit tests
python3 -m unittest discover -s scripts -p "test_*.py" -v && ./gradlew testDebugUnitTest

# 3. Build Release APKs (4 ABI splits + universal; uses debug signing if release keystore env vars are unset)
./gradlew assembleRelease
```

Install the built APK onto a connected Android device via ADB:

```bash
adb install -r app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

<details>
<summary><strong>Custom Release Signing &amp; GitHub Actions Secrets</strong></summary>

By default, local builds and CI runs fall back to Gradle's debug keystore so Release APKs can be installed directly for testing.

**GitHub Actions Repository Secrets** (`.github/workflows/build.yml`):
- `ANDROID_KEYSTORE_BASE64` — Base64-encoded `.jks` or `.keystore` file (`base64 -i release.jks | tr -d '\n'`)
- `ANDROID_KEYSTORE_PASSWORD` — Keystore password
- `ANDROID_KEY_ALIAS` — Signing key alias
- `ANDROID_KEY_PASSWORD` — Signing key password

When configured, CI decodes the keystore into `$RUNNER_TEMP` with mode `600`, signs all 5 APKs, and deletes the temporary keystore in an `always()` cleanup step. Pushes to `main` update the rolling `latest` release, `v*.*.*` tags publish versioned GitHub Releases, and pull requests run build/test verification without accessing secrets.

**Local Environment Variables** (`app/build.gradle.kts`):
- `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`
- Optional version overrides: `ANDROID_VERSION_NAME` (default `1.0.0`), `ANDROID_VERSION_CODE` (default `1`)

</details>

<details>
<summary><strong>Project Structure</strong></summary>

```text
.github/workflows/
  build.yml                     # CI pipeline: asset sync, unit tests, APK verification & GitHub Releases
scripts/
  sync_rfid_library.py          # Build-time official catalog + RFID library Data48 packer
  i18n_zh_aliases.json          # Bilingual filament names & common third-party label aliases
  test_sync_rfid_library.py     # Unit tests for catalog sync and Data48 packing
app/src/main/
  java/com/bambusnaptap/
    AppContainer.kt             # Application-scoped dependency container
    BambuSnapTapApplication.kt  # App entrypoint & startup reservation cleanup
    MainActivity.kt             # Edge-to-edge Compose host & foreground NFC dispatch
    data/                       # Offline catalog repository, Data48 store, Room ledger & DataStore settings
    domain/                     # CIEDE2000 color math, OCR normalization, filament matcher & UID allocator
    nfc/                        # HKDF-SHA256, access-bit codecs, tag probing, anti-brick writer & CUID erase
    vision/                     # CameraX YUV ROI color sampler, offline OCR analyzer & snap pipeline
    ui/                         # Material 3 Compose screens (Snap, Catalog, Write, Inspect, Ledger, Settings)
  res/
    values/strings.xml          # English UI strings (default)
    values-zh/strings.xml       # Simplified Chinese UI strings
    xml/locales_config.xml      # Android 13+ per-app language configuration
```

</details>

---

## Disclaimer, License & Credits

### Disclaimer

**Bambu SnapTap** is an independent, community-developed open-source project and is **not** affiliated with, endorsed by, or sponsored by Bambu Lab. *Bambu Lab*, *Bambu Studio*, and *AMS* are trademarks of their respective owners. Use custom NFC tags responsibly and at your own risk.

### License

- **Application Source Code & Build Scripts (`app/`, `scripts/`)**: Licensed under the [Apache License 2.0](LICENSE).
- **Build-Time Packed Datasets (`app/src/main/assets/rfid/`, gitignored)**: Distributed in binary releases as a separate passive data aggregate per GPLv3/AGPLv3 Section 5, accompanied by `LICENSE-RFID-LIBRARY-GPLv3.txt` and `UPSTREAM_NOTICE.txt` (also viewable inside the app under **Settings → Offline Catalog, NFC Diagnostics & Licenses**).

### Credits

- [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) *(GPL-3.0)* — Community-maintained collection of signed Bambu Lab filament RFID dumps.
- [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) *(AGPL-3.0)* — Official filament color catalog and RGBA metadata (`filaments_color_codes.json`).
- [`queengooborg/Bambu-Lab-RFID-Tag-Guide`](https://github.com/queengooborg/Bambu-Lab-RFID-Tag-Guide) & [`Bambu-Research-Group/RFID-Tag-Guide`](https://github.com/Bambu-Research-Group/RFID-Tag-Guide) — Community research on Bambu Lab MIFARE Classic 1K tag structure, `HKDF-SHA256` key derivation, and CUID access-bit behavior.
