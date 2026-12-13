# Spool SnapTap · Testing and CI / 测试与持续集成

Run the local checks before a PR. Before shipping a protocol change, also test a
physical tag and its reader. 提交前先跑自动化检查。协议改动还需用实物标签和对应读卡器验收。

## Pipeline / 流水线

[build.yml](../.github/workflows/build.yml) starts two independent jobs on PRs
to `main`, pushes to `main` or `v*.*.*` tags, and manual runs. The first two
jobs must both pass before packaging. 前两项并行，任一失败都会阻止打包与发布。

```mermaid
flowchart TD
    trigger["PR · main · tag · manual"]
    trigger --> python["1 · Python tests + EN/ZH"]
    trigger --> android["2 · RFID sync + JVM tests + Lint"]
    python -->|Pass| apk["3 · Build and verify five APKs"]
    android -->|Pass + offline-rfid| apk
    apk -->|All successful builds| files["APKs + SHA256SUMS.txt"]
    files -->|Release keystore and eligible event| release["4 · GitHub Release"]
    release -->|main| rolling["latest"]
    release -->|Tag push| version["Versioned release"]
```

### Gates and failure evidence / 检查项与失败定位

1. **`python-and-i18n-checks`** checks both `values/strings.xml` and
   `values-zh/strings.xml` under `app/src/main/res`. Each key must appear once per
   locale with non-empty text. Launcher names must be `Spool SnapTap` (EN) and `耗材拍碰` (ZH). The checker compares
   argument positions, counts, conversions, flags, widths and precision, including
   text inside markup. Translators can change `%1$s · %2$d` to `%2$d · %1$s`.
   Changing `%.1f` to `%d` fails. `%%` and `%n` consume no argument. Use
   `formatted="false"` in both files for literal percent text that is never formatted.
   The current baseline covers 529 bilingual strings and 29 Python tests in
   `scripts/test_*.py`, including offline packer fixtures and release signing checks.
   修复报错中列出的缺失、重复或多余键。译文调序请保留参数编号，并用真机检查调用方传值。
2. **`android-unit-tests-and-lint`** caches both upstream repositories' inputs by
   commit and packs the catalog once. Both Android jobs use the Gradle cache.
   The JUnit summary groups suites by `data`, `domain`, `nfc`, `nfc.protocols.*`,
   `vision` and `ui` when present. Unknown suites keep their names. Missing or
   malformed reports, any failure or error, or fewer than **210 executed tests**
   fail the job. The CLI alone defaults to 1. Raise `MIN_JVM_TESTS` in the workflow
   when adding stable tests. A total floor cannot identify a deleted test replaced
   by a new one, so compare package totals and skips during review.
   After a successful sync, Lint runs even if JVM tests fail. Lint errors block
   packaging. Download `android-unit-tests` (XML, HTML, Markdown) and `android-lint`
   (HTML, XML) for up to 14 days. 跳过项不计入下限。测试失败时仍会尝试归档已有报告，
   编译失败导致报告缺失时先查 Gradle 日志。警告也要在合并前核对。
3. **`build-and-verify-apks`** downloads the same `offline-rfid` artifact (1 day).
   If it expires, rerun the full workflow. PRs use debug signing. Other builds
   use the release keystore when all four secrets are set (`ANDROID_KEYSTORE_BASE64`,
   `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`).
   Version tags and manual publication fail if a secret is missing. PR and
   `main` verification runs may use debug signing for CI artifacts only.
   The release job requires `release-keystore`, including for rolling `latest`.
   Cleanup runs even on failure. CI sets `ANDROID_VERSION_CODE` to
   `100000 + GITHUB_RUN_NUMBER` and verifies every manifest. Local builds default
   to 1 when unset. A supplied value must be a positive Int.
   版本标签和手动发布必须配置完整的生产签名。调试签名包仅用于验证，禁止发布。

   **Install and upgrade / 安装与升级**
   `com.spoolsnaptap` installs side by side with legacy `com.bambusnaptap`.
   The ledger, occupied UIDs, imports and settings remain in the old app.
   Room migrations apply within the same application ID. Keep the old app installed
   until those records have been preserved and reconciled.
   新旧应用可并存，台账、已占用 UID、导入数据和设置不会自动迁移。请先保留旧应用，
   核对旧台账以免重复分配 UID。原地升级测试需使用相同包名和签名。

   | APK check / 检查 | Required result / 通过条件 |
   |---|---|
   | Signature and size / 签名与大小 | `apksigner verify` passes for all five. Each split is strictly below 20 MiB. Universal has no size cap. |
   | Native code / 原生库 | Each split contains only its ABI and the OCR pipeline. Universal has all of `arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`. No barcode libraries, barcode models or DataTransport artifacts. |
   | Offline data / 离线资源 | Non-empty `catalog.json`, `dumps.bin`, `LICENSE-RFID-LIBRARY-GPLv3.txt` and `UPSTREAM_NOTICE.txt` under `assets/rfid/` match the sync output byte for byte. Fresh sync also downloads BambuStudio `LICENSE` at the catalog commit. Verify `LICENSE-BAMBUSTUDIO-AGPLv3.txt` byte for byte and check both notices when present. Older offline caches may lack the fifth file. |
   | Manifest / 清单 | `aapt2` finds `android:localeConfig` and no `TransportBackendDiscovery`, `JobInfoSchedulerService` or `AlarmManagerSchedulerBroadcastReceiver`. |
   | Launcher / 桌面名称 | Package `com.spoolsnaptap` has `application-label` set to `Spool SnapTap` and `application-label-zh` set to `耗材拍碰`. |

   The job stages `Spool-SnapTap-<version>-<variant>.apk` using Gradle's output
   metadata, generates and checks `SHA256SUMS.txt`, posts sizes and hashes to the
   job summary and retains `spool-snaptap-release-apks` for 30 days.
4. **`release`** alone has write permission. It rechecks the hashes, updates rolling
   `latest` on `main` pushes and publishes versioned releases on tag pushes.
   A manual run publishes only on `main` with `publish_release` enabled.
   PR 只生成构建产物。手动验证时取消勾选发布选项。下载后在产物目录执行
   `sha256sum -c SHA256SUMS.txt`（macOS 也可用 `shasum -a 256 -c SHA256SUMS.txt`）。

### JVM baseline / JVM 测试基线

The Android build runs **210 tests in 33 suites**. The 24 adapter tests cover all
nine protocols, the page bridge and the shared reader. The 16 vision tests include
one offline OCR logging check. CI counts executed tests only.
下表按 JUnit 报告列出各包的实测数量。更新下限时请同步核对这些数量。

| Package / 包 | Suites / 套件 | Tests / 测试 |
|---|---:|---:|
| data | 3 | 7 |
| domain | 4 | 40 |
| nfc | 5 | 38 |
| nfc.protocols | 1 | 3 |
| nfc.protocols.adapters | 1 | 24 |
| nfc.protocols.anycubic | 1 | 6 |
| nfc.protocols.creality | 1 | 10 |
| nfc.protocols.elegoo | 1 | 7 |
| nfc.protocols.nfcv | 1 | 8 |
| nfc.protocols.ntag | 3 | 11 |
| nfc.protocols.openprinttag | 2 | 10 |
| nfc.protocols.openspool | 1 | 4 |
| nfc.protocols.opentag3d | 1 | 4 |
| nfc.protocols.qidi | 1 | 6 |
| nfc.protocols.snapmaker | 1 | 5 |
| nfc.protocols.tigertag | 1 | 4 |
| ui | 2 | 7 |
| vision | 3 | 16 |
| **Total** | 33 | 210 |

The bundled ML Kit recognizer links the DataTransport logging API during setup.
Gradle excludes the transport libraries. The Java classes under
`app/src/main/java/com/google/android/datatransport/` supply only the signatures
used by this OCR version and discard events locally. After an OCR dependency
upgrade, check these signatures, run the release build and test recognition offline.
升级 ML Kit 时需复查日志接口兼容性，并在真机断网状态下验证文字识别。

## Local pre-commit / 本地提交前检查

Use Python 3.10+ (stdlib only), Git, JDK 17 and Android SDK 35 with Build Tools.
Run from the repository root. 设置 `ANDROID_HOME` 或在本地 `local.properties` 配置
`sdk.dir`。首次同步及下载 Gradle 依赖需要网络。不要提交密钥、缓存或生成的 RFID 数据。

```sh
set -e
python3 scripts/check_i18n_parity.py
python3 -m unittest discover -s scripts -p "test_*.py" -v
python3 scripts/sync_rfid_library.py
./gradlew testDebugUnitTest --console=plain
python3 scripts/verify_test_results.py \
  --junit-dir app/build/test-results/testDebugUnitTest \
  --min-tests 210 --summary-out app/build/reports/junit.md
./gradlew lintDebug --stacktrace
./gradlew assembleRelease --stacktrace
```

With both upstream inputs already cached, use `python3 scripts/sync_rfid_library.py --skip-fetch`
for an offline rebuild. To investigate a failure, rerun the failing Gradle task with
`--rerun-tasks --stacktrace`. Run the verifier separately after a failing test task.
Open `app/build/reports/tests/testDebugUnitTest/index.html` or
`app/build/reports/lint-results-debug.html`. 构建完成后，五个安装包在
`app/build/outputs/apk/release/`。本地打包后仍需查看 CI 的 APK 检查结果。

## Hardware acceptance / 真机验收

Record one row per device, reader firmware, protocol and language. Start offline
after installation, with NFC enabled. Repeat key paths in English and 简体中文.
On Android 13+ change the per-app language and reopen the app. Check the launcher,
quantities, units, error dialogs and recovery prompts. Test a supported phone,
a phone without the required tag technology, and the no-NFC/permission-denied UI.
在断网状态检查离线目录。没有硬件或功能尚未开放时记录 **Blocked** 或 **N/A** 并注明原因，
不能把模拟测试或协议名称出现在菜单中记为真机通过。

Use known reference spools and expendable writable test tags. Keep originals
read-only. For **each** enabled writer, confirm the selected protocol before writing,
read back after removing and retapping, then use the intended reader or printer to
check material and color. For read-only support verify no write is offered. Try a
wrong-family and a malformed or locked fixture. Neither should cause a write,
an AMS fallback or a false success. 只用自有测试耗材和可牺牲的空白标签。对比操作前后的
标签内容与台账。中断后换卡必须被拒绝，重新扫描原卡时按界面提示恢复或明确报错。

For each non-AMS writer, present a non-empty tag and cancel the warning.
Check unchanged bytes, wrong-UID refusal, expiry after ten seconds, and one
successful confirmed retap of the original UID. Only the replaced side should
leave the active ledger. Check the protocol controls at large font sizes with
TalkBack and verify a minimum 48 dp touch height.
非空标签默认拒写。确认仅对原 UID 的下一次贴卡有效，取消、换卡和关闭弹层均撤销授权。

| Ecosystem / 体系 | Fixture and action / 操作 | Acceptance / 验收标准 |
|---|---|---|
| AMS / AMS Lite · FUID | Start with the default mode. Test single and dual tags. Retap tag 1 as tag 2, then use a fresh second tag. | Reject duplicates. Inspect both sides, confirm distinct UIDs and one ledger entry for the spool. 两个方向装卷都能读出同一耗材，已锁 FUID 不可覆盖。 |
| AMS · CUID | Test a compliant reusable tag. Cancel overwrite, let confirmation expire, then confirm with the same tag. Interrupt a data write on a spare. | No change on cancel or timeout. Resume on the original, check lock result, readback, wipe and UID accounting. 擦除后复读为空白，台账只回收一次。 |
| AMS · leaky CUID | Use a known failing batch in dual mode. Try the wrong tag at the erase prompt, then the original. | Lock self-test warns and halts tag 2. Reject wrong UID. Verify erase before reclaim. **禁止将漏锁标签装入 AMS。** |
| Creality CFS | Compare two known material/color combinations with the corresponding CFS slots. | Correct profile after unload/reinsert. 不串槽，未知材料有明确提示。 |
| Anycubic ACE Pro | Read two reference spools in succession and compare with the ACE Pro display. | The second scan replaces the first material and color. 换卷后不沿用旧数据。 |
| QIDI Box | Compare a labeled sample with the box display after a slot change and reconnect. | Correct material and slot, unsupported fields stay unknown. 无依据的温度值不得自动填充。 |
| Elegoo | Scan a supported reference and an unrecognized revision, then rescan the reference. | Supported fields match the label. 未知版本安全拒绝，下一次扫描可恢复。 |
| Snapmaker U1 | Check two distinct spools and compare valid, invalid, unsigned and unknown RSA states. | Stock read-only status stays separate. 原厂固件只读状态和验签结果分别显示，不提供导出。 |
| OpenPrintTag · ISO 15693 | Use an NFC-V capable phone, reference tag and independent reader. Repeat on a phone without NFC-V. | Compare decoded fields and units. 不支持 NFC-V 时明确提示且不尝试其他写入。 |
| OpenTag3D | Read a known fixture, then a truncated fixture. Compare supported fields with an independent decoder. | Preserve supported values on round trip. 截断数据不可显示为成功。 |
| OpenSpool | Compare a known-good record with an unrelated record on the same tag technology. | Only the matching record loads a profile. 非目标记录保持原样。 |
| TigerTag | Compare a known sample and an unsupported version with a reference reader. | Correct identity and supported fields. 未识别版本不覆盖已有数据。 |

### Camera, OCR and color / 相机、文字识别与取色

Use the same labeled reference spool and framing for three captures per condition.
Record the recognized tokens, sampled hex color, top candidate, rank of the reference
and displayed ΔE where available. Compare against the previous build on the same phone.
记录机型、光源、补光灯状态和偏色方向。识别不确定时需能改选，确认前不得写卡。

| Scene / 场景 | Procedure and expected result / 操作与预期 |
|---|---|
| Diffuse daylight / 自然散射光 | Scan English and Chinese labels, material suffixes and a five-digit code offline. Check the reference swatch and material. 移除错误词条并重置，旧结果应清空。 |
| Dim, warm and mixed lighting / 暗光、暖光与混合光 | Repeat with the torch off and on. Record lock stability and ranking changes. 开关补光、重新对焦后能继续取色，无闪退或旧画面残留。 |
| Gloss, shadows and translucent filament / 高光、阴影与半透明 | Move the reticle between glare, spool rim and filament. Compare a shaded retake on a neutral background. 反光或背景误判可通过重拍、手动搜索纠正。 |
| Dual or gradient / 双色与渐变 | Capture both hues separately, reverse order, then reset. 两次色样均可核对，下一卷不保留第二色。 |
| Text only, blur and permissions / 纯文字、模糊与权限 | Use text-only on a box, obscure the label, deny camera access, then grant and resume. 纯文字不采用纸盒颜色，无相机仍可浏览目录，不自动确认错误候选。 |

### Evidence / 验收记录

```text
Commit / APK SHA-256 | Phone / Android / ABI | Locale | Reader / firmware
Protocol / fixture ID | Read / write / recovery | Expected | Actual
Lighting / torch / OCR / color | Pass / Fail / Blocked / N/A | Issue / evidence
```

Redact UIDs, keys and personal data from screenshots and logs. Report wrong-tag
writes, unguarded lock failures or mismatched readback before release.
出现误写、漏锁未拦截或复读不一致时停止该流程，保留脱敏证据并登记缺陷。
