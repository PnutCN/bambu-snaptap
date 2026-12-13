# 耗材拍碰（Spool SnapTap）· HarmonyOS NEXT 上架指南 / AppGallery release guide

适用中国大陆个人开发者，HarmonyOS 5+、API 12+。提交前按当日控制台、属地通信管理局及审核反馈复核。

For individual developers in mainland China targeting HarmonyOS 5+ (API 12+). Recheck the console, local authority guidance and review requirements at release time.

## 1. 注册与打包 / Register and package

1. 在[华为开发者联盟](https://developer.huawei.com/consumer/cn/)注册个人开发者并完成实名认证。在 HarmonyOS 开发者中心创建免费工具应用。常规自助注册和免费应用发布按 **0 元**预算，另计自选云资源、设备和代理费用。核对[发布自检表](https://developer.huawei.com/consumer/cn/doc/app/50170/)及[开发者社区费用说明](https://developer.huawei.com/consumer/cn/forum/topic/0203228743570406186)。
2. 中文应用名称为 **耗材拍碰**（英文 `en_US` 为 **Spool SnapTap**；软著登记全称建议使用如《耗材拍碰耗材管理软件 V1.0》）。核对 AppScope 包名、版本、签名证书和发布 Profile。用 DevEco Studio 生成签名的发布 APP 包，保管好密钥。CI 的调试 HAP 用来验收，商店提交使用发布包。
3. Register and verify an individual Huawei developer account. Create a free utility, budgeting RMB 0 for standard self-service publishing. Check any optional service charges. Match the display name, bundle name, version, certificate and release profile. Submit a signed release APP built in DevEco Studio. Keep signing keys out of CI artifacts.

## 2. 单机 APP 与备案 / Offline declaration

[工信部通知](https://www.miit.gov.cn/jgsj/xgj/wjfb/art/2023/art_dd783a581c9644a4aee10afa582811db.html)针对境内提供互联网信息服务的 APP。只有在发布包完全本地运行、不提供互联网信息服务时，才按[华为单机应用指引](https://developer.huawei.com/consumer/cn/doc/app/50170/)如实选择“单机 APP”，申请按单机情形免填 APP 备案号。保留源清单、打包后权限、飞行模式录屏与数据流说明。单靠缺少网络权限不能证明豁免。若加入在线更新、分析 SDK、账号、云同步或联网页面，先重新评估备案及隐私义务。商店要求的公开隐私政策 URL 在控制台单独填写。

Declare a standalone app only while the shipped build provides no internet information service. Keep evidence of offline operation and confirm eligibility with the platform and competent authority. Reassess before adding any online feature. Provide the public privacy URL separately in store metadata when required.

## 3. 工具类软著 / Software copyright

先查看工具类别是否要求权属证明。需要时在[中国版权保护中心](https://www.ccopyright.com.cn/)实名认证，自助办理计算机软件著作权登记。[登记官费已停征](https://banshi.beijing.gov.cn/pubtask/task/1/110000000000/3e283672-76be-4c8c-98e8-0bebe9bd06bf.html?locationCode=110000000000)。准备申请表、身份证明、本人有权申报的代码、带截图的操作手册及授权证明，名称和版本保持一致。明确第三方代码与数据来源，勿把上游作品申报为个人原创，预留补正时间。

Check the category’s ownership requirements. For direct CPCC registration, prepare ID, the application form, rights documentation, eligible source extracts and a matching illustrated manual. The official registration fee is suspended. Exclude third-party ownership claims and allow time for corrections.

## 4. NFC 审核与隐私 / NFC review and privacy

商店简介建议使用“离线 3D 打印耗材配色、色卡查询、料盘标签检查和本地台账”。如实列明对自有耗材标签的备份、迁移、同步及受限恢复功能。提供机型、系统版本、测试耗材及标签型号，遮盖真实 UID 和序列号。

Suggested listing copy — “Offline 3D filament matching, color catalog, NFC spool inspection and a local ledger.” Disclose backup, migration, sync and restricted recovery for user-owned filament tags. List the phone, OS and media. Mask identifiers.

| 录屏 / Video | 演示内容 / Evidence |
| --- | --- |
| 0–15 s | 关闭移动数据和 Wi-Fi，开启 NFC。展示设置中的隐私政策和开源声明。 / Disable cellular and Wi-Fi, keep NFC on and show both notices in Settings. |
| 15–35 s | 拒绝相机后手动查色卡，再授权展示取色、CoreVisionKit OCR 和 CIELAB ΔE2000 候选。 / Deny camera, search manually, then allow camera and show local OCR and color matches. |
| 35–60 s | 在“检查”中读取自有标签并备份，遮住标识。返回“色卡”选中耗材，从料盘弹层手动加入台账。 / Inspect and back up an owned tag with identifiers masked. Select a filament in Catalog and add a manual record from its spool sheet. |
| 60–90 s | 在兼容空白标签演示同步和回读。展示 U1 固件只读、实际验签结果和错误芯片提示。 / Sync a compatible blank tag, verify the readback and show the U1 stock firmware restriction, separate signature result and wrong-chip warning. |

核对相机与 NFC 的用途、拒绝后的可用功能、数据留存与清除路径、发布者联系方式。隐私政策须与发布包一致。

Verify permission purposes, denial behavior, storage and deletion, developer contact information and consistency between the privacy notice and the shipped build.

## 5. 验收 / Test matrix

| 环境 / Target | 验收 / Checks |
| --- | --- |
| DevEco Studio 模拟器 / Emulator | API 12，中文与英文，深浅主题、大字体，四页签、半模态、相机拒绝与 OCR 不可用回退。 / Both locales, themes, large fonts, tabs, sheets, denial and fallback. |
| 华为云调试 / Cloud Debugging | 按约 300 分钟/天规划布局与生命周期测试。[官方 FAQ](https://developer.huawei.com/consumer/cn/doc/AppGallery-connect-Guides/agc-clouddebug-faq-0000001058073610/)列明部分优惠机型每账号每天 360 分钟，实际以控制台为准。 / Plan about 300 min/day. Check eligible devices and current allowance before booking. |
| 真机 / MIFARE Classic 1K | 在自有测试卡验证 CUID Block 0 保护、仅允许合格卡恢复、单/双标签中断处理，另测不支持 Classic 的手机。 / Verify Block 0 safety checks, recovery guards and interrupted one/two-tag operations on owned test media. Check a phone without Classic support. |
| 真机 / NTAG215、ISO 15693 | 核对 NTAG215 同步和回读、错误介质拒绝，OpenPrintTag 余量 0 与满重边界。 / Verify NTAG215 round-trip, media mismatch and zero/full OpenPrintTag weights on ISO 15693. |
| 真机 / CoreVisionKit | 断网测试中英文标签、暗光、无文字、切后台再返回，确认相机释放且无图像落盘。 / Test offline OCR, dim light, unlabeled filament, backgrounding, camera release and no stored frames. |

合并完整 HarmonyOS 工程后从仓库根目录运行以下命令。确认 `UiServices.actions` 已接入真机 NFC 和台账实现，未接入时界面会提示标签服务不可用。

Run from the repository root after integration. Verify that the NFC and ledger adapter is installed before recording the review video.

```sh
python3 scripts/sync_rfid_library.py
python3 harmonyos/scripts/sync_assets.py
python3 harmonyos/scripts/sync_assets.py --check
python3 harmonyos/scripts/check_harmony_i18n.py
python3 -m unittest discover -s harmonyos/tests -p 'test_*.py' -v
cd harmonyos
node --import ./tests/ets-loader.mjs --test tests/domain/*.test.mjs
node --import ./tests/nfc/ets-loader-nfc.mjs --test tests/nfc/*.test.mjs
node --import ./tests/ets-loader.mjs --test tests/integration/*.test.mjs
```

CI 默认使用 `macos-15`，可通过仓库变量 `HARMONY_MACOS_RUNNER` 覆盖。检查每个 HAP 的清单和离线文件，确保没有互联网权限，资源与测试时完全一致。

CI defaults to `macos-15`. Override it with the repository variable `HARMONY_MACOS_RUNNER` if needed. Check that every HAP contains the tested assets and notices, and that the packaged manifest omits internet access.

复核跨端协议时，在仓库根目录执行以下命令。需已配置 Android SDK、JDK 17、Node 24，并已同步离线资源。临时副本的 Kotlin 编码器与当前 ArkTS 编码器使用同一份目录、1,000 g 和 CFS 序号 000001。

For byte parity, run from the project root with the Android SDK, JDK 17, Node 24 and synced assets. The disposable Android checkout exports raw vectors for every variant and eight protocols. Both platforms use 1,000 g and CFS serial 000001.

```sh
(
  set -eu
  scratch=$(mktemp -d)
  trap 'rm -rf "$scratch"' EXIT
  git archive HEAD | tar -xf - -C "$scratch"
  cp harmonyos/tests/parity/ProtocolParityTest.kt "$scratch/app/src/test/java/"
  export PARITY_CATALOG="$PWD/harmonyos/entry/src/main/resources/rawfile/rfid/catalog.json"
  export PARITY_VECTORS="$scratch/vectors.tsv"
  (cd "$scratch" && ./gradlew :app:testDebugUnitTest --tests com.bambusnaptap.ProtocolParityTest)
  node --import ./harmonyos/tests/ets-loader.mjs harmonyos/tests/parity/compare.mjs
)
```

## 6. 发布合规 / Distribution checklist

- [ ] 对照 [GPL-3.0 第 4–6 条](https://www.gnu.org/licenses/gpl-3.0.html)，保留版权、许可、修改日期与无担保说明。 / Preserve copyright, license, dated changes and warranty notices.
- [ ] 为每个发布版本提供与二进制对应的完整源码、构建脚本、依赖说明及必要安装信息，验证下载路径和商店条款。 / Publish the matching complete source, build scripts, dependency notes and required installation information. Check availability and store terms.
- [ ] 应用与 RFID Library 使用 GPL-3.0，BambuStudio 色卡来源标注 AGPL-3.0。核对包内 `rfid/UPSTREAM_NOTICE.txt` 记录的上游提交和数据转换脚本 `scripts/sync_rfid_library.py`，确认 `rfid/LICENSE-RFID-LIBRARY-GPLv3.txt` 与 `LICENSE-BambuStudio-AGPLv3.txt` 全文均可离线查看。后者取自 [BambuStudio 2273faba 的 LICENSE](https://github.com/bambulab/BambuStudio/blob/2273faba1db5df289d62bb06884547c632bb9768/LICENSE)，上游版本变更时复核。 / Check the GPL-3.0 app and RFID Library notices separately from the AGPL-3.0 BambuStudio catalog notice. Match source revisions to the packaged notice and conversion script. Confirm both license texts are available offline.
- [ ] 核对 [RFID Library](https://github.com/queengooborg/Bambu-Lab-RFID-Library) 与 [BambuStudio](https://github.com/bambulab/BambuStudio) 的来源、版本及各自 GPL-3.0、AGPL-3.0 义务，随包保留上游声明并提供相应许可和源码。 / Record dataset revisions, retain attribution, and provide applicable licenses and corresponding sources for both upstreams.
