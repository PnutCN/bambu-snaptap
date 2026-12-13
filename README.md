<div align="center">

# Bambu SnapTap

**100% offline 3D printing filament color matcher, NFC tag inspector & local spool ledger for Android (AMS-compatible)**

[![Latest Release](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![CI Build](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![Languages](https://img.shields.io/badge/Languages-EN_%7C_ZH-555555)](README_ZH.md)

**English** | [简体中文](README_ZH.md)

[App Preview](#app-preview--core-capabilities) · [How to Use](#how-to-use) · [3D-Printed Spool Clip](#companion-tool-free-3d-printed-spool-clip) · [Catalog & Tag Sync](#catalog--reusable-spool-tag-backup) · [Download](#download--installation) · [Supported Tags](#supported-nfc-tags--modes) · [Build from Source](#building-from-source)

</div>

---

## Overview

**Bambu SnapTap** is a **100% offline** Android utility designed for 3D printing filament color matching, MIFARE Classic 1K NFC tag inspection, and local spool inventory management in AMS and AMS Lite workflows. Point your phone's camera at any unlabeled or refill spool to match its printed label text and coil color against an **AMS-compatible filament color catalog** using on-device bilingual OCR and perceptual `CIELAB ΔE2000` color sampling, inspect existing filament tags down to all 16 sector ACLs, and track active spools and UIDs in a local ledger.

When managing reusable spools, Bambu SnapTap also supports backing up, migrating, and syncing compatible NFC tag profiles on device via RFC 5869 `HKDF-SHA256`—with zero cloud calls, zero telemetry, and no Google Play Services runtime requirement.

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
      <strong>3. NFC Tag Inspector</strong><br/>
      Decode UID, temps, <code>tray_uid</code>, 16-sector ACLs (<code>S00–S15</code>), and Block-0 lock safety on tap.
    </td>
    <td align="center" valign="top">
      <strong>4. Local Spool Ledger</strong><br/>
      Track active spools, custom AMS slot notes, and paired UIDs; reclaim UIDs when spools run empty.
    </td>
  </tr>
</table>

---

## Key Features

- **Offline Camera Color & Label Matching (`Snap`)** — Combines bundled on-device English & Chinese OCR with central-crosshair `CIELAB ΔE2000` color sampling, specular glare rejection, optional dual-color capture, cardboard/sticker detection, and polymer thermal-safety filtering.
- **NFC Tag Inspector & Diagnostics (`Inspect`)** — Decodes UID, ATQA/SAK, filament temperatures, colors, `tray_uid`, and a 4×4 `S00–S15` sector ACL health matrix on contact. Supports backing up your own existing filament tags to a local profile pool and performing read-only-safe CUID resets.
- **348-Color Offline Filament Catalog (`Catalog`)** — Browse and search an AMS-compatible filament color catalog spanning 48 material families with solid, matte, silk, dual-color, and translucent swatch previews, paired with community filament tag profiles.
- **Local Spool & UID Ledger (`Ledger`)** — Tracks active spools, custom slot notes, and assigned UIDs in an on-device Room database to prevent UID collisions across spools, support smooth AMS Auto-Refill, and reclaim UIDs when empty spools are retired.
- **Safe Reusable-Spool Tag Backup & Migration** — On-device RFC 5869 `HKDF-SHA256` key derivation, pre-RF Block 0 (`BCC`/`SAK`/`ATQA`) and access-bit complement checks, tear-safe sector-locking order with automatic resume, 64-block readback verification, and post-write Block-0 self-testing for CUID media.
- **Automatic Bilingual Localization** — Full English and Simplified Chinese interface following system locale settings, with native Android 13+ per-app language selection support.

---

## How to Use

### Step 1 · Prepare NFC & Compatible Tag Media

1. Enable **NFC** in your Android device's quick settings (if NFC is off, Bambu SnapTap shows a top banner with a one-tap shortcut to system NFC settings).
2. If you only need camera color matching, catalog browsing, or spool inventory tracking, no NFC hardware is required. For tag inspection, backup, or migration onto reusable spools, prepare 13.56 MHz MIFARE Classic 1K **FUID** *(recommended)* or **Gen2 CUID** media:
   - **25 mm adhesive NFC stickers** — thin circular labels suited for flat inner spool surfaces; or
   - **Standard Size-3 teardrop ABS NFC keyfobs (`40.3 × 31.8 × 3.7 mm`, 13.56 MHz MIFARE Classic 1K)** — durable, cost-effective, and ready to mount without opening the shell when paired with the companion 3D-printed spool clip below.
3. Optional: tap the gear icon (`⚙️`) in the top-right corner to configure default tag media (**FUID** vs. **CUID**), tag count (**Dual 2-tag** vs. **Single 1-tag**), and camera torch preference.

### Step 2 · Identify Label & Color (`Snap`)

Point the camera at your unlabeled or refill spool so both any **specification sticker** and the **wound filament coils** are visible:

- **Offline Label OCR**: Printed keywords such as `PLA Matte`, `PETG HF`, `Marine Blue`, or 5-digit filament codes latch automatically onto the top bar as green pills (`PLA ×`, `Matte ×`, `Marine Blue ×`). Tap any pill to dismiss a false token, or tap **Reset** (`↺`) to clear signals before the next spool.
- **Crosshair `ΔE2000` Color Sampling**: Aim the center reticle at the filament strands. Specular highlights and coil shadow grooves are filtered automatically, turning the outer ring green (`Locked #0879C4`) once sampling stabilizes.
- **Viewfinder Helpers**:
  - **Torch** — Stabilizes color temperature under dim or mixed indoor lighting.
  - **+ 2nd Color** — Captures a secondary hue for dual-color or gradient silk filaments.
  - **Text Only** — Ignores crosshair color when scanning sealed boxes, cardboard rims, or text-only labels.
- **Live Top-1 Bar & Swatch Confirmation**: Tap the green **Snap** shutter to freeze the frame and open the ranked candidate sheet (`Confirm` view). Compare the sampled swatch against top standard filament swatches (`#11600`, `190–230°C`), tap material chips (`PLA Basic`, `PLA Matte`, `PETG HF`...) to re-rank in `< 1 ms`, or jump into the full 348-color offline **Catalog**.

### Step 3 · Inspect Existing Tags & Track Your Inventory (`Inspect` & `Ledger`)

- **Inspect (`Inspect` tab)**: Hold any existing filament tag or blank MIFARE Classic 1K tag against your phone's NFC antenna to inspect UID, ATQA/SAK, decoded material/temperature specs, `tray_uid`, Block-0 lock status, and the 16-sector health grid (`S00–S15`).
  - **Back Up Your Own Spools Locally**: When scanning an existing filament spool whose color does not yet have a bundled community profile, tap **Import as Local Writable Dump** to back up its profile locally on your device for personal reusable-spool migration.
  - **Read-Only-Safe CUID Reset**: Before resetting reusable CUID tags (`8F 07 87` / `87 87 87`) back to blank, a non-destructive Sector-0 mutability probe runs first so read-only existing tags and locked FUID tags roll back untouched with zero data modified.
- **Spool Ledger (`Ledger` tab)**: Review all active spools, add personal notes (e.g., `eSUN Matte Blue / AMS Slot 1`), keep UIDs unique across spools so **AMS Auto-Refill** works smoothly, top up a missing 2nd tag on single-tag spools, and tap **Mark Empty** once a spool finishes to reclaim its UIDs back into your local pool.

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

In addition to live camera matching, inspection, and ledger tracking, Bambu SnapTap includes a full 348-color offline catalog and guided **dual-tag backup & migration** for reusable spools:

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
      Sync paired dual UIDs (sharing Block 9 <code>tray_uid</code>) with anti-brick sector ordering and full 64-block readback.
    </td>
    <td align="center" valign="top">
      <strong>Verified Placement &amp; Auto-Refill</strong><br/>
      Mount tags on opposite inner spool sides for omnidirectional reading, or sync another spool with a distinct UID pair.
    </td>
  </tr>
</table>

### Migrating or Syncing Tags onto a Reusable Spool

1. **Select a Profile**: Pick a confirmed swatch from **Snap**, choose one from **Catalog**, or back up one of your own existing tags via **Inspect**. For catalog colors without a community profile yet, you can either import your own spool locally in **Inspect** or select the closest same-polymer swatch.
2. **Choose Media Mode & Tag Count**: Before syncing Tag 1, toggle **Dual (2 · Rec.)** vs. **Single (1)** or switch between **FUID** and **CUID** modes. When available, SnapTap pairs two UIDs sharing the same Block 9 `tray_uid`.
3. **Sync Tag 1 → Tag 2 (`0.8–1.5 s` each)**: Hold Tag 1 steady against the NFC antenna until full 64-block readback verification completes (`✓ 1/2 Written`), then swap to Tag 2 (or finish with 1 tag and immediately release Tag 2's reserved UID).
4. **Mount on Opposite Inner Sides**: Attach the two stickers—or snap two tool-free keyfob clips—onto **opposite inner sides of the spool core** so AMS / AMS Lite detects the spool in any orientation.

> [!TIP]
> **Built-In Tear Recovery & CUID Guard:** If a tag slips away mid-sync, **do not discard it**—re-tap the same tag and Bambu SnapTap automatically resumes remaining sectors without rewriting Block 0. For **CUID** tags, an automatic post-write **Block-0 lock self-test** halts Tag 2 with a red warning and one-tap erase option if an off-spec batch leaves Block 0 writable.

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
- **Android Hardware Requirement**: Requires **Android 8.0+** (API 26+). Reading and syncing NFC tags requires an Android device with **MIFARE Classic 1K** NFC hardware support (standard on most NXP-equipped Android phones). Devices without MIFARE Classic hardware support can still browse the offline catalog, run camera color matching, and manage the spool ledger.

---

## Supported NFC Tags & Modes

AMS-compatible filament spools use **13.56 MHz MIFARE Classic 1K** tags (`1024 B`, 4-byte UID, `SAK 0x08`, `ATQA 04 00`). Standard Android NFC APIs support **FUID** and **Gen2 CUID** (direct Block-0 write) media—in both **25 mm sticker** and **Size-3 teardrop ABS keyfob (`40.3 × 31.8 × 3.7 mm`)** form factors. Gen1a backdoor magic tags (`0x40`/`0x43` wakeup) are not supported by Android's NFC stack.

| Tag Family | Access Bits (`GPB = 0x69`) | Behavior | Recommended Use |
| :--- | :---: | :--- | :--- |
| **FUID** *(Default — Recommended)* | `87 87 87` | Hardware write-once (OTP) Block 0 UID with compatible MIFARE sector structure | Highest reliability for daily AMS & AMS Lite use |
| **CUID Gen2** *(Experimental)* | `8F 07 87` *(CUID Default)* | Retains Key A trailer write permission while disabling Key B auth | Reusable tags that can be reset and resynced |
| **CUID Gen2** *(Experimental)* | `07 87 8F` | Software full-lock across all data blocks and sector trailers | Permanent lock on spec-compliant CUID chips |
| **CUID Gen2** *(Experimental)* | `87 87 87` | Compatible MIFARE sector structure with Key B auth enabled | Control testing against AMS firmware |

> [!IMPORTANT]
> **Post-Write Block-0 Self-Test:** Certain off-spec CUID batches ignore Sector 0 access bits and leave Block 0 writable, which can cause data corruption when loaded into an AMS. After every CUID sync, Bambu SnapTap automatically runs a non-destructive Block-0 lock check, halts Tag 2 if a leaky batch is detected, and alerts you in red before the tag contacts an AMS.

---

## How It Works

```mermaid
flowchart LR
  A["1. Snap or Inspect<br/>Offline OCR + CIELAB ΔE2000"] --> B["2. Match Swatch<br/>348-Color AMS-Compatible Catalog"]
  B --> C["3. Track in Ledger<br/>Local Spool & UID Allocation"]
  C --> D["4. Optional Tag Sync<br/>HKDF-SHA256 + Block-0 Self-Test"]
  D --> E["5. Reusable Spool Ready<br/>AMS Detection & Auto-Refill"]
```

**Build-Time Asset Packing:** Upstream filament color metadata and community filament tag profiles are never committed to this Git repository (`third_party/` and `app/src/main/assets/rfid/` are gitignored). During the build, `scripts/sync_rfid_library.py` fetches upstream open-source color definitions and community filament tag profiles, validates and deduplicates payloads into a compact `Data48` (`768 B`/profile) binary store, and derives sector trailers on device via `HKDF-SHA256`.

---

## Building from Source

### Prerequisites

- **JDK 17**
- **Python 3.10+** (uses Python standard library only; zero `pip` packages required)
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`) configured via `ANDROID_HOME` or `local.properties` (`sdk.dir=...`)

### Quick Build

```bash
# 1. Fetch and pack the offline color catalog & community tag profile assets (gitignored)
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
- `ANDROID_KEY_PASSWORD` — Key password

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
assets/screenshots/
  en/                           # English UI showcase screenshots embedded in README.md
  zh/                           # Simplified Chinese UI showcase screenshots embedded in README_ZH.md
scripts/
  sync_rfid_library.py          # Build-time color catalog + community tag profile Data48 packer
  i18n_zh_aliases.json          # Bilingual filament names & common spool label aliases
  test_sync_rfid_library.py     # Unit tests for catalog sync and Data48 packing
app/src/main/
  java/com/bambusnaptap/
    AppContainer.kt             # Application-scoped dependency container
    BambuSnapTapApplication.kt  # App entrypoint & startup reservation cleanup
    MainActivity.kt             # Edge-to-edge Compose host & foreground NFC dispatch
    data/                       # Offline catalog repository, Data48 store, Room ledger & DataStore settings
    domain/                     # CIEDE2000 color math, OCR normalization, filament matcher & UID allocator
    nfc/                        # HKDF-SHA256, access-bit codecs, tag probing, anti-brick sync & CUID reset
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

**Bambu SnapTap** is an independent, community-developed open-source project and is **not** affiliated with, endorsed by, or sponsored by Bambu Lab. *Bambu Lab*, *Bambu Studio*, and *AMS* are trademarks of their respective owners. This project is intended solely for personal filament inventory management, color matching, and inspecting, backing up, or migrating your own existing filament NFC tags onto reusable spools. It is not intended for commercial use or circumventing proprietary systems. Use NFC tags responsibly and at your own risk.

### License

- **Application Source Code & Build Scripts (`app/`, `scripts/`)**: Licensed under the [GNU General Public License v3.0 (GPL-3.0)](LICENSE).
- **Build-Time Packed Datasets (`app/src/main/assets/rfid/`, gitignored)**: Distributed in binary releases as a separate passive data aggregate per GPLv3/AGPLv3 Section 5, accompanied by `LICENSE-RFID-LIBRARY-GPLv3.txt` and `UPSTREAM_NOTICE.txt` (also viewable inside the app under **Settings → Offline Catalog, NFC Diagnostics & Licenses**).

### Credits

- [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) *(GPL-3.0)* — Community-maintained collection of filament tag profiles.
- [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) *(AGPL-3.0)* — Upstream filament color catalog and RGBA metadata (`filaments_color_codes.json`).
- [`queengooborg/Bambu-Lab-RFID-Tag-Guide`](https://github.com/queengooborg/Bambu-Lab-RFID-Tag-Guide) & [`Bambu-Research-Group/RFID-Tag-Guide`](https://github.com/Bambu-Research-Group/RFID-Tag-Guide) — Community documentation on MIFARE Classic 1K filament tag structure, `HKDF-SHA256` key derivation, and CUID access-bit behavior.
