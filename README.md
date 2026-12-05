# Bambu SnapTap

> **Snap & Tap · Offline Bambu Lab Filament NFC Tag Writer for Android (一拍一碰 · 拓竹耗材 NFC 写卡器)**

Snap a photo of a filament spool (bundled offline Chinese+English OCR + CIELAB `ΔE2000` crosshair color sampling) to match against the **complete 348-color official Bambu Lab master catalog**, then tap a blank or reusable MIFARE Classic 1K tag (**FUID** / **CUID Gen2**) to write it directly from your Android phone — **full English + Simplified Chinese UI with automatic system language switching** (Android 13+ `locales_config.xml` per-app locale support), 100% offline, zero GMS runtime dependency, multi-ABI Release APKs (**11.04–12.08 MiB** per ABI, plus universal fallback).

---

## Features

1. **一拍 (Full-Bleed Camera-First Filament Matching)**
   - **Edge-to-Edge Camera UI & Bilingual i18n**: Full-bleed edge-to-edge camera viewfinder under transparent status bar, Light (`#F1F3F5`) & OLED Dark (`#000000`) adaptive themes, tabular numerals (`tnum`), `32dp` bottom sheets & dialogs, `>= 40–48dp` touch targets, and **full English (`res/values/strings.xml`) + Simplified Chinese (`res/values-zh/strings.xml`) localization** driven reactively by system/per-app locale (`res/xml/locales_config.xml`, `UiText`, structured `domain/` + `nfc/` localization contracts).
   - **Offline Chinese + English OCR**: Bundled Google ML Kit Text Recognition v2 (`com.google.mlkit:text-recognition-chinese:16.0.1`, containing both `Hani_ctc` and `Latn_ctc` models; zero network / zero GMS runtime required) running off the UI thread with **rotated `cropRect` viewport filtering** (ignoring off-screen neighboring spools) and **scene-aware Sticky OCR Pills** (instant frame-1 latching, neutral Chinese HUD labels, 90° filament-tilt persistence, automatic 2-frame conflicting-spool replacement & stale-finish decay, **smart dismissed-pill un-dismiss on scene change / fast absence without same-sticker bounce-back**, fiber-percentage suffix parsing like `PETG-CF15` / `PA-CF`, and boilerplate filtering).
   - **Crosshair CIELAB `ΔE2000` Sampling & Symmetric Ranking**: Zero-copy `YUV_420_888` `cropRect`-aligned central circular ROI sampler with specular glare & strand-groove rejection, 4-frame EMA stability feedback, `previewView.meteringPointFactory` tap-to-lock AE/AWB, optional `补光稳色` torch toggle, optional 2nd-color capture (`+ 取第二色`), **symmetric glare-only `kL`** (zero specialty-finish `ΔE` bias), **hard polymer thermal-safety gating**, **`PETG Basic` default for standard/economy PETG** (`PETG HF` for explicit `HF`/`高速`/`高流` or HF-only colors), `2.85mm` diameter guard, and automatic **sticker-surface (white paper / cardboard / overlapping OCR text) color de-weighting**.
   - **Top 3–5 Swatch Confirmation**: Visual swatches (solid, translucent checkerboard, 2–4 color split/gradient), `< 1 ms` material override chips, `trayGroupId`-aware spool capacity badges, and 1-tap same-polymer closest-color fallback for 0-dump official variants.

2. **色卡 (Complete 348-Color Official Master Catalog — Build-Time Packed)**
   - Merges official [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) `filaments_color_codes.json` (**342** official colors across **48** materials with official `zh`/`en` names, 5-digit SKU codes, `fila_id`/`color_code`, and RGBA hexes) with [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) (`*-dump.bin`) at build time via `scripts/sync_rfid_library.py` — **never committed to this repository**.
   - Current packed master snapshot (`Bambu-Lab-RFID-Library @ d27781108dc0` + `BambuStudio @ 2273faba1db5`): **348 total variants** (**281** built-in writable, **67** official-only 0-dump with precomputed same-polymer CIEDE2000 `closestWritableVariantId`, **6** legacy RFID-only SKUs), **9,595 unique `Data48` dumps** (768 B stride; trailers synthesized via HKDF-SHA256 at write time), **1,991 natural factory dual-tag pairs** (Block 9 `tray_uid`), **3.08 MB** combined Deflate footprint in APK.
   - Quick segmented filter (`全部官方` vs `当前可写`) plus live CN/EN/alias/code search.

3. **贴卡写入 (Anti-Brick MIFARE Classic 1K NFC Writer)**
   - **Deterministic HKDF-SHA256 Key Derivation**: Pure JVM RFC 5869 HKDF-SHA256 (`RFID-A\0` / `RFID-B\0`) synthesizes all 16 Sector Trailers at write time with complement-nibble checksum guards and Block 0 BCC/SAK/ATQA pre-flight validation.
   - **Anti-Brick Write Order & Full Tear Recovery**: `1/4 Pre-Auth Scan (0 RF writes)` → `2/4 47 Non-Block-0 Data Blocks` → `3/4 Block 0 (UID)` → `4/4 Sector Trailers S1–S15, then Sector 0 Block 3 VERY LAST` → `Full 64-Block Readback`. Handles `PENDING_RE_TAP_FINISH`, Step-5 readback tear recovery, same-UID FUID re-tap verification, and RF micro-bounce busy-drop guarding.
   - **Tag & Access-Bit Modes**:
     - **FUID (App Default — Recommended)**: Hardware write-once OTP Block 0 with official Bambu **`87 87 87 69`** (`010 / 101`).
     - **CUID Gen2 (Experimental)** — switchable modes + **automatic Post-Write Block-0 ACL Self-Test** (non-destructive identical-bytes write probe that flags leaky CUID batches before they touch an AMS):
       - **`8F 07 87 69`** (`010 / 001`, **CUID Default**): Experimental reusable mode (`Bambu-Lab-RFID-Tag-Guide#21`; Key A retains trailer write; Key B auth disabled per NXP Table 6 Note 1).
       - **`07 87 8F 69`** (`010 / 111`): Software full-lock mode (permanent OTP-like lock on spec-compliant CUID silicon; Key B auth enabled).
       - **`87 87 87 69`** (`010 / 101`): Official Bambu access-bit control mode (Key B auth enabled; reusable via 3-pass Key B→Key A wipe on spec-compliant CUID).
   - **Safe CUID Wipe & Overwrite (Zero-Damage Genuine/FUID Guard)**: Runs a **Sector-0-Only Non-Destructive Block-0 Mutability Probe + NAK-Reconnect Rollback** BEFORE touching Sectors 1–15 (including `PARTIAL_TEAR` recovery). Accidentally tapping a genuine Bambu spool tag or fused FUID aborts cleanly and restores Sector 0's original ACL with **zero data loss**.

4. **读卡 (Tag Inspector + Local Genuine Dump Import) & 台账 (Spool & UID Ledger)**
   - **Tag Inspector**: Instant tap decode (UID, ATQA/SAK, filament/colors/temps/`tray_uid`, clean **4×4 `S00`–`S15` sector ACL grid** handling `8F 07 87` Key-B plaintext readback, non-destructive Block-0 safety self-test, armed-UID CUID wipe-to-blank, 1-tap `BAMBU_UNLOCKED_RECOVERY` restore, and clone-to-new-UID).
   - **Local Genuine Spool Dump Import**: Tapping any genuine official Bambu spool captures its lossless 768-byte `Data48` payload (including Blocks 40–62 RSA-2048 signature) and offers 1-tap **`导入为本地可用固件`** into Room (`user_imported_dumps`, DB v2 with `MIGRATION_1_2`) — immediately unlocking any of the 67 official-only colors for cloning!
   - **Spool & UID Ledger**: Default Dual-Tag (`1/2 → 2/2`) prioritizes natural factory Block 9 `tray_uid` pairs for orientation-free AMS loading, enforces cross-spool `(uidHex, trayGroupId)` exclusivity for **AMS Auto-Refill**, safely handles single-dump variants (with opt-in same-spool mirror setting), and supports empty-spool UID reclamation.

---

## Verified Build, Test & Benchmark Metrics

| Check | Verified Result |
|---|---|
| Python packer tests (`scripts/test_sync_rfid_library.py`) | **6 / 6 PASS** |
| Official Master Catalog (`d27781108dc0` + `2273faba1db5`) | **348 variants** (`281` writable · `67` official-only · `6` legacy) · **9,595 dumps** · **1,991 factory pairs** |
| Android JVM unit tests (`./gradlew testDebugUnitTest`) | **97 / 97 PASS** (`nfc/` 38, `domain/` 39, `vision/` 15, `data/` 5; **0 Kotlin warnings**, incl. Android-ICU, 5-digit/Shore-A, Option A PETG Basic, smart pill un-dismiss & bilingual i18n contracts) |
| Release Split APKs (`arm64-v8a` / `armeabi-v7a` / `x86_64` / `x86`) | **11.89 MiB** (`12,468,009 B`) · **11.04 MiB** (`11,573,071 B`) · **11.96 MiB** (`12,540,114 B`) · **12.08 MiB** (`12,663,747 B`) — all **< 20 MiB gate** |
| Release Universal APK (`universal`) | **23.97 MiB** (`25,133,544 B`) — bundles all 4 mainstream ABIs as a fallback |
| Localization (`en` default + `zh` + `locales_config.xml`) | **428 / 428** key & format-specifier parity · **0** CJK leaks in English strings or UI/ViewModel state · app name **`Bambu SnapTap`** in EN & ZH · Android 13+ per-app locale selector ready |
| 12-photo real-spool benchmark on 348 variants (exact `n=10`) | **10 / 10 (100%) Hit@1** · **11 / 12 Hit@3** · **12 / 12 Polymer@1 & All Top-5** |
| 5,939-case 348-color stress matrix & 27 3rd-party labels | **27 / 27 (100%) Exact #1** · `0` PA-CF polymer / `2.85mm` / `PLA PRO` / `丝绸白` / `Clear` hijacks · **8 / 8 WCAG-AA contrast PASS** |
| Hygiene & signing | Strict per-ABI `.so` isolation · zero barcode libs · ML Kit `datatransport` schedulers stripped · `allowBackup=false` · `apksigner` PASS on all 5 APKs |

---

## Supported Android Architectures (Multi-ABI APKs)

Every GitHub Actions run and tagged GitHub Release builds **4 lean per-ABI split APKs** (`< 20 MiB` each) plus a **Universal fallback APK** and `SHA256SUMS.txt`:

| APK Variant | Target Devices | Release Size |
|---|---|---|
| `arm64-v8a` *(Recommended)* | Modern 64-bit ARM Android phones (Xiaomi, Pixel, Samsung, OnePlus, OPPO, vivo, etc.) | **11.89 MiB** |
| `armeabi-v7a` | Older / budget 32-bit ARM Android phones | **11.04 MiB** |
| `x86_64` | 64-bit x86 Android tablets, Chromebooks, Windows Subsystem for Android, emulators | **11.96 MiB** |
| `x86` | Legacy 32-bit x86 Android devices & emulators | **12.08 MiB** |
| `universal` | All 4 ABIs combined (choose if unsure of your device architecture) | **23.97 MiB** |

---

## GitHub Actions CI & Automated Releases

`.github/workflows/build.yml` runs on every push to `main`, pull request, manual `workflow_dispatch`, and `v*.*.*` tag:

1. Syncs & caches upstream `Bambu-Lab-RFID-Library` + `BambuStudio` color catalog by upstream commit SHA, then packs `Data48` assets.
2. Runs Python packer tests (`6/6`) and Android JVM unit tests (`97/97`).
3. Builds all 5 Release APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`, `universal`), verifies `< 20 MiB` on every split ABI, strict native ABI isolation, `apksigner verify`, packed RFID assets, `localeConfig`, stripped ML Kit `datatransport` telemetry, and `Bambu SnapTap` EN/ZH labels.
4. Publishes renamed APKs (`Bambu-SnapTap-<version>-<abi>.apk`) + `SHA256SUMS.txt` as workflow artifacts, automatically updates the rolling **`latest`** GitHub Release on every push to `main`, and publishes immutable versioned **GitHub Releases** on `v*.*.*` tags (pull requests build and verify only — never release).

### Optional Release Keystore Signing (Repository Secrets)

By default, CI and local builds fall back to Gradle's debug keystore so test APKs can be sideloaded immediately. To sign release APKs with your own keystore in GitHub Actions, configure these 4 Repository Secrets:

- `ANDROID_KEYSTORE_BASE64` — Base64-encoded `.jks` / `.keystore` file (`base64 -i release.jks | tr -d '\n'`)
- `ANDROID_KEYSTORE_PASSWORD` — Keystore password
- `ANDROID_KEY_ALIAS` — Signing key alias
- `ANDROID_KEY_PASSWORD` — Key password

The decoded keystore is stored only in `$RUNNER_TEMP` with mode `600`, never runs on pull requests, and is always deleted in an `if: always()` cleanup step.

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
# 1. Sync & pack official Bambu Studio color catalog + upstream RFID dumps (gitignored)
python3 scripts/sync_rfid_library.py
python3 -m unittest discover -s scripts -p "test_*.py" -v

# 2. Run all JVM unit tests
./gradlew testDebugUnitTest

# 3. Build all 5 Release APKs (4 ABI splits + universal; falls back to debug signing if ANDROID_KEYSTORE_* env vars are unset)
./gradlew assembleRelease

# 4. Install onto USB-connected Android phone (e.g., 64-bit ARM device)
adb install -r app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

---

## Safe Hardware Testing Protocol (Xiaomi 14 + Bambu AMS Gen 1)

1. **Phone-Only Loopback (1 Reusable CUID, `8F 07 87`)**:
   - Switch Settings to **CUID (Experimental) → `8F 07 87`**.
   - Write a swatch from `色卡` or `一拍`, verify the **Post-Write Block-0 ACL Self-Test** badge:
     - `✅ 通过 AMS 安全硅片自检` → silicon enforces Block-0 ACL; safe to proceed to AMS.
     - `⚠️ 漏写 CUID 批次警告` → silicon ignores Block-0 ACL; do **not** insert into AMS (likely to be soft-bricked).
   - Inspect in `读卡`, test CUID overwrite & wipe-to-blank, and optionally verify safe read-only rollback against a genuine Bambu tag (data remains 100% intact) or test 1-tap `导入为本地可用固件`.
2. **Real AMS Compatibility Gate (`8F 07 87` & `87 87 87` Control)**:
   - Mount the self-tested CUID on a spool, load into AMS Gen 1, verify automatic filament/color recognition, then immediately remove and re-inspect in `读卡` to confirm Block 0 & all 16 sectors remain intact.
3. **Irreversible Lock / Production Rollout**:
   - Only after confirming your CUID batch survives AMS, test `07 87 8F` (permanent CUID lock) or write production **FUID (`87 87 87`)** tags, including dual-tag (`1/2 → 2/2`) 0°/180° loading and 2-spool same-color **AMS Auto-Refill**.

---

## Project Layout

```text
scripts/
  sync_rfid_library.py        # Build-time official catalog + RFID library Data48 packer (Apache-2.0)
  i18n_zh_aliases.json        # Clean-room Chinese names & 3rd-party filament aliases
  test_sync_rfid_library.py   # Python unit tests
app/src/main/java/com/bambusnaptap/
  BambuSnapTapApplication.kt  # Process-wide singleton AppContainer + startup stale-reservation cleanup
  nfc/                        # HKDF-SHA256, AccessBits, TagProbe (+ rawData48), MifareWriteEngine, CuidWipeEngine, NfcController
  data/                       # CatalogRepository (348 variants), DumpStore (Data48 + local imports), Room v2, SettingsDataStore
  domain/                     # ColorMath (CIEDE2000), OcrNormalizer (cached regex), FilamentMatcher, UidAllocator
  vision/                     # ColorRoiSampler (cropRect YUV->Lab), OcrAnalyzer (bg Executor + bbox), SnapAnalysisPipeline
  ui/                         # Jetpack Compose Material 3 screens (snap, catalog, write, inspector, ledger, settings) + i18n/ (UiText, MatchStrings, NfcStrings)
app/src/main/res/
  values/strings.xml          # Default English strings (428 keys)
  values-zh/strings.xml       # Simplified Chinese strings (428 keys, 1:1 parity)
  xml/locales_config.xml      # Android 13+ native system & per-app locale declaration (en, zh)
.github/workflows/build.yml   # Multi-ABI CI build, tests, hygiene/signing gate & auto GitHub Releases (main -> latest, v*.*.*)
```

---

## License & Upstream Attribution

- **Application source code & `scripts/`**: Licensed under the [Apache License 2.0](LICENSE).
- **Build-time packed catalog & RFID data (`app/src/main/assets/rfid/`, gitignored)**:
  - Official filament color metadata synced at build time from [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) (`resources/profiles/BBL/filament/filaments_color_codes.json`, AGPL-3.0).
  - Signed RFID tag dumps synced at build time from [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) (GPL-3.0).
  - Bundled as a separate build-time data aggregate accompanied by `LICENSE-RFID-LIBRARY-GPLv3.txt` and `UPSTREAM_NOTICE.txt` (viewable in **Settings → Licenses & Notices**).
