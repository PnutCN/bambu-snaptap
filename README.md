<div align="center">

# Bambu SnapTap

**Offline filament matcher & MIFARE Classic 1K NFC tag writer for Android and Bambu Lab AMS**

[![Latest Release](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![CI Build](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![Languages](https://img.shields.io/badge/Languages-EN_%7C_ZH-555555)](README_ZH.md)

**English** | [简体中文](README_ZH.md)

[App Preview](#app-preview--core-workflow) · [How to Use](#how-to-use) · [More Screens](#catalog-tag-inspector--spool-ledger) · [Download](#download--installation) · [Supported Tags](#supported-nfc-tags--modes) · [Build from Source](#building-from-source)

</div>

---

## Overview

**Bambu SnapTap** turns an NFC-capable Android phone into a self-contained filament tag utility for Bambu Lab AMS and AMS Lite setups. Follow a fast **Snap → Confirm → Tap** workflow: point your camera at any third-party or unlabeled spool to match its label text and filament color against the official Bambu Lab catalog, confirm the target material and swatch, and tap blank or reusable MIFARE Classic 1K tags to program them on the spot.

Everything runs **100% offline** on device—from bilingual optical character recognition and perceptual `CIELAB ΔE2000` color matching to `HKDF-SHA256` sector key derivation—with zero cloud calls, zero telemetry, and no Google Play Services runtime requirement.

---

## App Preview & Core Workflow

See how a third-party **PLA Matte · Marine Blue** spool goes from camera recognition to verified dual-tag AMS readiness in seconds:

<table>
  <tr>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/01-snap-camera.png" alt="Snap Camera — Offline OCR and CIELAB Color Crosshair" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/02-match-candidates.png" alt="Candidate Confirmation — Ranked Official Bambu Swatches" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/03-tap-write.png" alt="Tap to Write — Factory Dual-UID Pair Stepper" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/en/04-write-complete.png" alt="Write Complete — Verified Tags and Dual-Side Placement" width="215" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>1. Snap &amp; Recognize</strong><br/>
      Offline OCR extracts spool label tokens while the crosshair locks the coil's <code>ΔE2000</code> color.
    </td>
    <td align="center" valign="top">
      <strong>2. Confirm Match</strong><br/>
      Review ranked official swatches with match %, hotend temps, and dual-tag UID stock.
    </td>
    <td align="center" valign="top">
      <strong>3. Tap to Write (1/2 → 2/2)</strong><br/>
      Writes a factory-paired dual UID with anti-brick ordering and full 64-block readback.
    </td>
    <td align="center" valign="top">
      <strong>4. Place &amp; Auto-Refill</strong><br/>
      Attach opposing tags inside the spool core or tap <em>Write Another Spool</em> for AMS Auto-Refill.
    </td>
  </tr>
</table>

---

## How to Use

### Step 1 · Prepare NFC & Tags

1. Turn on **NFC** in your Android device's quick settings (if NFC is off, Bambu SnapTap displays a top banner with a one-tap shortcut to system NFC settings).
2. Prepare blank 13.56 MHz MIFARE Classic 1K **FUID** *(recommended)* or **Gen2 CUID** sticker tags.
3. Optional: tap the gear icon (`⚙️`) in the top-right corner to verify your default tag type (**FUID** vs. **CUID**), default tag count (**Dual 2-tag** vs. **Single 1-tag**), and torch preference.

### Step 2 · Identify Label & Color (`Snap`)

Point the camera at your filament spool so both the **side specification sticker** and the **wound filament strands** are visible:

- **Offline Label OCR**: As soon as printed text such as `PLA Matte`, `PETG HF`, `Marine Blue`, or a 5-digit Bambu filament code enters the frame, recognized keywords latch onto the top bar as green pills (`PLA ×`, `Matte ×`, `Marine Blue ×`). Tap any pill to dismiss a false token, or tap **Reset** (`↺`) to clear all latched signals for the next spool.
- **Crosshair `ΔE2000` Color Sampling**: Aim the center reticle directly at the filament coils. Bambu SnapTap trims specular highlights and shadow grooves, turning the outer ring green (`Locked #0879C4`) once color sampling stabilizes.
- **Built-In Viewfinder Helpers**:
  - **Torch** — Stabilizes color temperature under dim or mixed indoor lighting.
  - **+ 2nd Color** — Captures a second hue for dual-color or gradient silk spools.
  - **Text Only** — Ignores crosshair color when scanning sealed boxes, cardboard spools, or printed stickers only.
- **Live Match Bar**: The bottom dark card continuously previews the Top-1 official swatch, confidence %, and match reason (e.g., `96% · OCR Mat + Color ΔE 1.4`). Tap **Write** directly to jump straight to NFC writing, or tap the big green **Snap** shutter to compare the top candidates.

### Step 3 · Confirm Match or Search the 348-Color Catalog

Tapping **Snap** freezes the frame and opens **Confirm Bambu Filament**:

- Compare the **sampled color swatch** (top-left) and **latched OCR tags** against the top ranked official Bambu swatches, complete with filament code (`#11600`), recommended nozzle temperature (`190–230°C`), and remaining dual-tag spool capacity (`60 Dual Spools`).
- Need to switch polymer family (for example, `PLA Matte` vs. `PETG HF`)? Tap any **material chip** (`All Materials`, `PLA Basic`, `PLA Matte`, `PLA Silk`...) to re-rank instantly in `< 1 ms`.
- If the desired color isn't in the top list, tap **Not listed? Search all 348 swatches** to jump into the **Catalog** tab with your detected polymer and color pre-seeded.
- For brand-new official colors marked **Official · No Dump**, tap **Write Closest Match** to program the nearest same-polymer swatch, or scan an original Bambu spool once in **Inspect** to unlock that exact color locally.

### Step 4 · Tap to Write & Attach Tags (`Tap to Write`)

Selecting any writable swatch opens the **Tap-to-Write** sheet:

1. **Verify Mode & Tag Count**: Before writing Tag 1, you can toggle **Dual (2 · Rec.)** vs. **Single (1)** or tap **Switch** to change between **FUID** and **CUID** modes. When available, SnapTap automatically allocates a **Factory Dual-UID Pair** sharing the same Block 9 `tray_uid`.
2. **Hold Tag 1 Steady (`0.8–1.5 s`)**: Hold a blank sticker against your phone's NFC antenna until haptic/sound feedback confirms **Tag 1 Written & Verified!** (`✓ 1/2 Written`) after full 64-block readback verification.
3. **Swap to Tag 2**: Move Tag 1 away and hold a second blank sticker against the NFC antenna to program the paired **2/2 Back Tag** (or tap *Finish with 1 tag & release Tag 2 UID* if you only need one sticker).
4. **Attach & Load into AMS**: Stick the two tags on **opposite inner sides of the spool core** so AMS / AMS Lite reads the spool reliably in any orientation. Programming multiple spools of the same color for **AMS Auto-Refill**? Tap **Write Another Spool** to immediately allocate a brand-new, collision-free UID pair!

> [!TIP]
> **Anti-Brick Safety Built In:** If a tag slips off the NFC antenna mid-write, **do not discard it**—hold the same tag back against your phone and Bambu SnapTap automatically resumes remaining sectors without overwriting Block 0. For **CUID** tags, SnapTap also runs an automatic post-write **Block-0 lock self-test**; if a leaky CUID batch ignores access bits, Tag 2 is halted immediately with a red warning and a one-tap erase option before the tag ever touches your AMS.

---

## Catalog, Tag Inspector & Spool Ledger

Beyond the **Snap → Confirm → Tap** flow, three dedicated tabs manage the full offline catalog, tag diagnostics, and multi-spool UID tracking:

<table>
  <tr>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/en/05-catalog.png" alt="Offline Catalog — 348 Official Bambu Colors" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/en/06-inspector.png" alt="Tag Inspector — Decoded Metadata and 16-Sector Health Grid" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/en/07-ledger.png" alt="Spool Ledger — Active Spools, UIDs and AMS Auto-Refill Tracking" width="235" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>Offline Catalog (348 Colors)</strong><br/>
      Search by color name, material, or 5-digit code across 48 families, with matte, silk, dual-color, and translucent swatches.
    </td>
    <td align="center" valign="top">
      <strong>Tag Inspector &amp; CUID Eraser</strong><br/>
      Decode UID, temps, <code>tray_uid</code>, 16-sector ACLs (<code>S00–S15</code>), Block-0 lock safety, import original spools, or erase CUIDs safely.
    </td>
    <td align="center" valign="top">
      <strong>Spool &amp; UID Ledger</strong><br/>
      Track active spools, custom AMS slot notes, and paired UIDs; mark empty spools to reclaim UIDs for future spools.
    </td>
  </tr>
</table>

- **Offline Catalog (`Catalog`)** — Switch between **All Official (348)** and **Writable (281)**, filter by polymer (`PLA`, `PETG`, `ABS`, `ASA`, `TPU`, `PA`, `PC`, `Support`) and subtype, and see real-time dual-spool UID stock before tapping **Write**.
- **Tag Inspector & Zero-Risk CUID Eraser (`Inspect`)** — Hold any genuine Bambu, FUID, CUID, or blank tag to decode its metadata and verify all 16 sectors (`S00–S15`).
  - **Import Original Spools**: Scan any genuine Bambu spool whose color isn't in the community library yet and tap **Import as Local Writable Dump** to unlock it locally.
  - **Clone or Safely Erase**: Tap **Clone to New Tag (Fresh UID)** to duplicate a filament onto blank tags, or **Erase to Blank** to reset reusable CUID tags (`8F 07 87` / `87 87 87`). A non-destructive Sector-0 mutability probe runs first so genuine Bambu tags and locked FUID tags roll back cleanly with zero data modified.
- **Spool & UID Ledger (`Ledger`)** — Guarantees cross-spool UID exclusivity so **AMS Auto-Refill** works cleanly across multiple spools of the same color. Add custom brand/slot notes (`eSUN Matte Blue / AMS Slot 1`), top up a missing 2nd tag on single-tag spools, or tap **Mark Empty** once a spool finishes to recycle its UIDs back into the available pool.

---

## Key Features

- **100% Offline Vision + OCR Engine** — Bundled on-device English & Chinese OCR combined with CIELAB `ΔE2000` crosshair color sampling, specular glare rejection, dual-color capture, cardboard/sticker auto-detection, and polymer thermal-safety filtering.
- **Complete 348-Color Official Catalog** — Merges official Bambu Studio RGBA color metadata across 48 filament families with community-verified signed RFID dumps, plus one-tap local genuine spool import.
- **Anti-Brick FUID & CUID NFC Writer** — On-device RFC 5869 `HKDF-SHA256` sector key derivation, pre-RF Block 0 (`BCC`/`SAK`/`ATQA`) and access-bit complement validation, Sector-0-trailer-last ordering with tear recovery, and full 64-block readback verification.
- **Factory Dual-Tag Pairing & AMS Auto-Refill** — Allocates factory-paired `1/2 → 2/2` tags sharing Block 9 `tray_uid`, tracks active UIDs in a local Room ledger to prevent AMS collisions, and reclaims UIDs when spools are retired.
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
> **Post-Write Block-0 Self-Test:** Certain off-spec CUID batches ignore Sector 0 access bits and leave Block 0 writable, allowing the AMS to overwrite the tag upon insertion. After every CUID write, Bambu SnapTap automatically performs a non-destructive Block-0 lock check, halts Tag 2 if a leaky batch is detected, and warns you in red before the tag ever contacts an AMS.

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
