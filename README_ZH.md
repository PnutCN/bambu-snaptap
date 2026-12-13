<div align="center">

# 耗材拍碰 · Spool SnapTap

**面向 3D 打印耗材的 100% 离线拍照识色、多品牌 NFC 标签读取查验与本地耗材台账工具（Android & HarmonyOS NEXT 原生双端 · 默认兼容 AMS）**

[![最新版本](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![Android CI](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=Android%20CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![HarmonyOS CI](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/harmonyos-ci.yml?branch=main&label=HarmonyOS%20CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/harmonyos-ci.yml)
[![开源许可](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android 版本](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![HarmonyOS NEXT](https://img.shields.io/badge/HarmonyOS_NEXT-API_12%2B-0A59F7)](harmonyos/)
[![支持语言](https://img.shields.io/badge/%E8%AF%AD%E8%A8%80-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87_%7C_EN-555555)](README.md)

[English](README.md) | **简体中文**

[核心界面预览](#界面预览与核心能力) · [支持生态与协议](#支持的打印机生态与-nfc-协议) · [使用指南](#使用指南) · [配套3D打印卡扣](#配套免拆壳-3d-打印料盘卡扣) · [色卡与标签迁移](#色卡目录与可复用料盘标签备份迁移) · [鸿蒙原生版](#harmonyos-next-原生鸿蒙版) · [下载安装](#下载与安装) · [源码构建](#从源码构建)

</div>

---

## 项目简介

**耗材拍碰（Spool SnapTap）** 是一款面向 3D 打印耗材的 **100% 纯离线** 开源 **Android & HarmonyOS NEXT** 实用工具，集 **离线拍照识色、多品牌 NFC 标签读取查验、348 色离线目录与本地耗材台账** 于一体——**默认模式保持 AMS 兼容（AMS / AMS Lite）**，并全面兼容 **10 大主流打印机生态与开源耗材标签协议**。将手机镜头对准无标签或补充装耗材，即可通过端侧中英文 OCR 与 `CIELAB ΔE2000` 感知色差计算快速匹配 **AMS 兼容耗材色卡库**；轻触已有耗材标签即可跨 MIFARE Classic 1K、NTAG21x 与 ISO 15693 读取参数并在本地台账中统一管理料卷与 UID 状态。

在管理可复用料盘时，应用还提供端侧 `HKDF-SHA256` 扇区密钥派生、个人已有标签的本地备份、迁移与防误覆写同步能力；全部功能均在设备本地完成，鸿蒙版零 `INTERNET` 网络权限、无任何云端请求、无遥测上报，且不依赖 Google Play 服务（GMS）。

---

## 界面预览与核心能力

首屏直观展示四大核心能力 — **离线拍照识色与标签识别**、**标准色卡候选确认**、**多品牌 NFC 标签查验** 与 **本地耗材台账管理**：

<table>
  <tr>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/01-snap-camera.png" alt="一拍识色 — 离线 OCR 标签词条与准星实时取色" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/02-match-candidates.png" alt="匹配确认 — 融合排序的 AMS 兼容耗材色卡候选" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/06-inspector.png" alt="标签查验 — 元数据解码与 16 扇区健康矩阵" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/07-ledger.png" alt="耗材台账 — 在用料卷、槽位备注与 UID 回收管理" width="215" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>1. 离线拍照识色与 OCR</strong><br/>
      离线提取标签词条，中心准星锁定料丝 <code>ΔE2000</code> 实色并实时预览最相近色卡。
    </td>
    <td align="center" valign="top">
      <strong>2. 标准色卡比对确认</strong><br/>
      对比匹配度、色差值、喷嘴温度与配置余量，支持按材质胶囊即时筛选。
    </td>
    <td align="center" valign="top">
      <strong>3. 多品牌 NFC 标签查验</strong><br/>
      贴卡即解 UID、温度、颜色、<code>tray_uid</code>、<code>S00–S15</code> 权限矩阵、余量克数与验签状态。
    </td>
    <td align="center" valign="top">
      <strong>4. 本地耗材与 UID 台账</strong><br/>
      按协议徽标分类管理在用料卷、槽位备注与已绑定 UID，空盘一键回收。
    </td>
  </tr>
</table>

---

## 支持的打印机生态与 NFC 协议

应用开箱**默认启用 AMS 兼容（`AMS_COMPATIBLE`）**，随时可在顶部协议徽标或 **设置** 中一键切换其他生态：

| 打印机生态 / 开源标准 | 芯片与射频族 | 支持能力 | 说明 |
| :--- | :---: | :--- | :--- |
| **AMS 兼容** *（默认）* | MIFARE Classic 1K | 查验、本地备份、双标同步、安全 CUID 重置 | 默认 FUID（`87 87 87`）；CUID 具备写后 Block-0 自检与断联续写 |
| **创想三维 Creality CFS** *(K2 Plus / Hi)* | MIFARE Classic 1K | 查验、单/双标同步 | 内置 66 种材料表，支持明文与 UID 派生 AES-128-ECB 加密格式 |
| **纵维立方 Anycubic ACE Pro** *(Kobra 3 / S1)* | NTAG21x (NFC-A) | 查验、同步 | 200 SKU 目录与第 20 页 ABGR 色彩编码；**无需 MIFARE Classic 硬件** |
| **启迪 QIDI Box** | MIFARE Classic 1K | 查验、同步 | 35 种材料与 24 色映射 |
| **智能派 Elegoo** | NTAG21x (NFC-A) | 查验、同步 | 兼容 CANVAS（第 16 页）与 EPC-256（第 4 页）双格式 |
| **Snapmaker U1** | MIFARE Classic 1K | **只读查验与本地备份** | 独立展示真实 RSA 验签状态（有效/无效/无签名/未知）；原厂固件只读 |
| **OpenPrintTag** *（开放标准）* | ISO 15693 (NFC-V) | 查验、同步、剩余重量记录 | 基于 Type-5 NDEF 的 RFC 8949 CBOR 编解码，写命令强制 UID 寻址 |
| **OpenTag3D** *（开放标准）* | NTAG215 / NTAG216 | 查验、同步 | 紧凑二进制结构，自动校验 ≥ 504 B 芯片容量 |
| **OpenSpool** *（开放标准）* | NTAG21x (NFC-A) | 查验、同步 | NDEF JSON 格式 |
| **TigerTag** *（开放标准）* | NTAG21x (NFC-A) | 查验、同步 | 二进制多色与材料元数据格式 |

> [!NOTE]
> **双端逐字节零差异保障：** Android（Kotlin）与 HarmonyOS NEXT（ArkTS）对 348 色 × 8 套非 AMS 协议共 **2,784 组**编码结果经自动化交叉比对实现 **0 字节差异**；全部非 AMS 写入路径均内置写前只读检查，遇到非空或异种协议标签默认 **0 写入拦截**，必须对同 UID 二次确认后才允许覆盖。

---

## 核心特性

- **离线拍照识色与文字识别（`一拍`）** — Android 端内置端侧中英文 OCR，HarmonyOS NEXT 端直接调用系统原生 **`@kit.CoreVisionKit`**（零第三方模型体积），配合中心准星 `CIELAB ΔE2000` 采样、高光滤除、双色取样与基材温度安全过滤，无需联网精准识色。
- **多品牌 NFC 标签查验与安全诊断（`读卡`）** — 跨 MIFARE Classic 1K、NTAG21x、ISO 15693 三大射频族解析耗材参数、颜色与温度；支持 AMS 16 扇区健康矩阵、OpenPrintTag 剩余克数进度条、Snapmaker U1 验签状态展示与带只读保护的可复写 CUID 安全重置。
- **348 色离线耗材色卡目录（`色卡`）** — 覆盖 48 大耗材系列，支持实色、哑光、丝绸、双色渐变与半透预览，支持中英文色名、材质与 5 位编号检索。
- **本地耗材与 UID 台账管理（`台账`）** — 本地持久化存储（Android Room / 鸿蒙 ArkData RDB），按协议徽标（`AMS` / `CFS` / `ACE` / `QIDI` / `OpenPrintTag` 等）与材质分类筛选，保障多卷同色耗材 UID 隔离与自动续料顺畅运行，空盘后支持一键回收 UID。
- **安全可靠的可复用料盘标签备份与迁移** — 端侧 `HKDF-SHA256` 派生密钥、写前非空与异种标签保护、断联持久化防重复烧录同一 UID、写后回读核验与 CUID Block-0 防漏锁自检。
- **鸿蒙 NEXT 设计规范与中英双语自适应** — 统一遵循鸿蒙 NEXT 视觉与交互规范（浅/深色自适应、48 dp/vp 触控热区、圆角分组卡片、半模态弹窗），支持简体中文与英文自动切换。

---

## 使用指南

### 第一步 · 开启 NFC 与准备标签载体

1. 在手机下拉快捷面板中开启 **NFC**（未开启时顶部会显示提示条）。
2. 若仅需拍照识色、色卡查询或本地料卷台账，无需依赖手机 NFC 硬件；如需读卡查验、备份或迁移至可复用料盘：
   - **AMS / 创想 CFS / QIDI / U1**：准备 13.56 MHz MIFARE Classic 1K 标签（AMS 推荐 **FUID** 或 **Gen2 CUID**；CFS/QIDI 使用普通 Classic 1K 即可）：
     - **25 mm 背胶 NFC 贴纸**：轻薄圆贴，适合粘贴在料盘内壁平整区域；
     - **标准 3 号水滴形 ABS NFC 钥匙扣（`40.3 × 31.8 × 3.7 mm`，13.56 MHz MIFARE Classic 1K）**：高性价比、耐用且**免拆壳**，配合下方 3D 打印快拆卡扣即可无损安装到可复用料盘内芯。
   - **纵维 ACE / Elegoo / OpenSpool / TigerTag**：NTAG213 / 215 / 216 贴纸或卡片（**OpenTag3D** 需 NTAG215/216 ≥ 504 B），**即使手机不支持 MIFARE Classic 硬件也可正常使用**。
   - **OpenPrintTag**：ISO 15693（NFC-V）标签，同样**不依赖 MIFARE Classic 硬件**。
3. 点击顶部协议徽标或右上角设置图标（`⚙️`），按需切换打印机生态（默认 **AMS 兼容**）、标签介质（**FUID** / **CUID**）与每卷片数。

### 第二步 · 拍照识别标签文字与料丝色彩（`一拍`）

将镜头对准无标签或补充装耗材，尽量让 **规格贴纸** 与 **缠绕的耗材丝** 同时进入取景框：

- **离线标签 OCR 识别**：自动锁定 `PLA Matte`、`哑光`、`海蓝`、`PETG HF` 或 5 位编号为绿色词条胶囊，轻点 `×` 可剔除误识别词条。
- **中心准星 `ΔE2000` 实色采样**：自动过滤反光高光与丝缝阴影，外环变绿即表示稳色锁定。
- **候选确认与筛选**：按下快门查看融合排序后的标准色卡，支持 `< 1 ms` 材质胶囊筛选或跳转 348 色离线 **「色卡」** 库。

### 第三步 · 多品牌 NFC 读卡查验与本地台账管理（`读卡` 与 `台账`）

- **标签读取与诊断（`读卡`）**：贴近手机 NFC 感应区即解码耗材规格、颜色与温度；支持 AMS 16 扇区健康矩阵、个人已有标签本地备份与带只读探测保护的 CUID 重置。
- **本地耗材台账（`台账`）**：按生态徽标和材质筛选在用料卷，记录槽位备注与已绑定 UID，用完后点击 **「标记用完」** 即可回收 UID。

---

## 配套免拆壳 3D 打印料盘卡扣

如果你倾向使用高性价比、耐用且**免拆壳**的 **标准 3 号水滴形 ABS NFC 钥匙扣（`40.3 × 31.8 × 3.7 mm`，13.56 MHz MIFARE Classic 1K）** 替代背胶贴纸，可以搭配配套的 **3D 打印快拆料盘卡扣** 使用：

- **360° 全封闭内凹 C 形环槽**：完整包覆并卡紧标准 `40.3 × 31.8 × 3.7 mm` 水滴形钥匙扣，无需撬壳、无需胶水，稳固防脱落。
- **贴合标准料盘内凹球面**：底部弧面贴合可复用料盘内芯结构，与卷绕耗材丝无干涉。
- **兼容 Ø55 mm 中心圆筒干燥盒**：为料盘中心圆孔留出完整空间，装入常见的 `Ø55 mm` 硅胶干燥盒毫无干涉。
- **约 3.4 g 零支撑一体打印**：单件耗材仅约 `3.4 g`，免支撑快速打印，料盘用完后可快拆并直接转移至下一卷可复用料盘循环使用。
- **3D 模型下载**：`[MakerWorld 模型链接待填]` *（模型文件独立发布于 MakerWorld，本代码仓库不包含 STL 文件）*。

---

## 色卡目录与可复用料盘标签备份迁移

除核心识色、读卡查验与台账管理外，应用内置 348 色离线目录，并支持在更换可复用料盘时进行双标配对备份与迁移：

<table>
  <tr>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/zh/05-catalog.png" alt="离线色卡库 — 348 色 AMS 兼容耗材目录" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/zh/03-tap-write.png" alt="标签备份与迁移 — 同卷双 UID 配对同步" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/zh/04-write-complete.png" alt="同步完成 — 校验通过与正反安装指引" width="235" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>离线色卡库（348 色）</strong><br/>
      按色名、材质与 5 位编号检索 48 大系列，直观区分哑光、丝绸、双色渐变与半透色块。
    </td>
    <td align="center" valign="top">
      <strong>可复用料盘标签同步（1/2 → 2/2）</strong><br/>
      优先分配共享 Block 9 <code>tray_uid</code> 的同卷双 UID 配对，内置异种防覆写与全盘回读核验。
    </td>
    <td align="center" valign="top">
      <strong>校验完成与正反安装指引</strong><br/>
      在料盘内芯正反两侧安装标签实现任意方向识别，支持为同色续打料卷分配独立 UID。
    </td>
  </tr>
</table>

> [!TIP]
> **内置多重安全保护：** 写入中途移卡时**切勿丢弃**，系统会持久化未完成状态防止将同一 UID 误烧到第二张卡，重新贴回同一标签即可安全续写。使用 **CUID** 时写后自动执行无损 **Block-0 锁定自检**，检出漏锁批次立刻阻断第 2 片并红色告警；非 AMS 协议遇到非空或异种标签默认 **0 写入拦截**，确认同 UID 后才会覆盖。

---

## HarmonyOS NEXT 原生鸿蒙版

本仓库在 [`harmonyos/`](harmonyos/) 目录下同步提供完整的 **HarmonyOS NEXT（API 12+ / HarmonyOS 5+）** 原生 ArkTS / ArkUI Stage 工程：

- **100% 鸿蒙原生 Kit，零 Google / ML Kit 依赖**：
  - 离线 OCR 直接调用鸿蒙系统原生 **`@kit.CoreVisionKit`（`textRecognition`）**（端侧离线，无需在包内塞入 OCR 模型）
  - 相机预览与防反光取色基于 **`@kit.CameraKit` + `@kit.ImageKit`**
  - 全协议 NFC 读写基于 **`@kit.ConnectivityKit`**（仅需普通系统授权权限 `ohos.permission.NFC_TAG`，无需 ACL 审批）
  - 本地台账与配置基于 **`@kit.ArkData`**（`relationalStore` + `preferences`）
- **纯离线单机合规**：不申请 `ohos.permission.INTERNET`（符合华为应用市场纯离线单机 APP 免备案要求），内置独立隐私说明与 GPL-3.0 / AGPL-3.0 开源许可声明。
- **上架与真机验证清单**：详见 [`docs/HARMONYOS_APPGALLERY.md`](docs/HARMONYOS_APPGALLERY.md)。

---

## 下载与安装

前往 [**GitHub Releases（最新发布页）**](https://github.com/PnutCN/bambu-snaptap/releases/latest) 下载对应架构的 Android 安装包：

| APK 架构版本 | 适用设备 | 安装包体积 |
| :--- | :--- | :---: |
| **`arm64-v8a`** *（推荐）* | 主流 64 位 ARM Android 手机与平板 | ~12 MB |
| **`armeabi-v7a`** | 早期或入门级 32 位 ARM Android 设备 | ~11 MB |
| **`x86_64`** | 64 位 x86 平板、Chromebook 与桌面模拟器 | ~12 MB |
| **`x86`** | 旧款 32 位 x86 Android 设备与模拟器 | ~12 MB |
| **`universal`** | 四合一通用包（不确定设备架构时选用） | ~24 MB |

- **完整性校验**：
  ```bash
  sha256sum -c SHA256SUMS.txt --ignore-missing
  ```
- **硬件与升级说明**：
  - **Android**：需 **Android 8.0+**（API 26+）。AMS / CFS / QIDI / U1 需要 MIFARE Classic 1K 硬件支持；**NTAG21x**（ACE / Elegoo / OpenTag3D / OpenSpool / TigerTag）与 **ISO 15693**（OpenPrintTag）在普通支持 NFC 的 Android 手机上均可直接使用，无需 MIFARE Classic 芯片。
  - **旧版 `Bambu SnapTap`（`com.bambusnaptap`）用户提示**：`耗材拍碰 / Spool SnapTap` 使用新包名 `com.spoolsnaptap`，会与旧版并行安装，不会覆盖旧版应用沙箱里的台账数据；请在确认迁移或核对完旧版记录后再卸载旧应用。

---

## 支持的 AMS 标签权限模式

AMS 兼容耗材料盘采用 **13.56 MHz MIFARE Classic 1K** 标签（`1024 B`，4 字节 UID，`SAK 0x08`，`ATQA 04 00`）。标准手机 NFC 接口支持 **FUID** 与 **Gen2 CUID**（免后门直写 Block 0）载体，支持 **25 mm 背胶贴纸** 与 **标准 3 号水滴形 ABS 钥匙扣（`40.3 × 31.8 × 3.7 mm`）**；不支持 Gen1a 后门卡（`0x40`/`0x43`）。

| 标签类型 | 扇区权限位（`GPB = 0x69`） | 行为特性 | 推荐场景 |
| :--- | :---: | :--- | :--- |
| **FUID** *（默认推荐）* | `87 87 87` | 硬件一次性锁定（OTP）Block 0 UID，采用兼容 MIFARE 扇区结构 | 日常装入 AMS / AMS Lite 最稳妥的首选方案 |
| **CUID Gen2** *（实验性）* | `8F 07 87` *（CUID 默认）* | 保留 Key A 改写扇区尾权限，同时按规范禁用 Key B 鉴权 | 需要反复重置、换色复用的个人测试或可复用料盘 |
| **CUID Gen2** *（实验性）* | `07 87 8F` | 软件层面将全部数据块与扇区尾设为只读 | 在合规 CUID 芯片上实现不可逆永久锁定 |
| **CUID Gen2** *（实验性）* | `87 87 87` | 兼容 MIFARE 扇区结构，完整保留 Key B 鉴权 | 针对 AMS 固件兼容性的对照测试 |

---

## 从源码构建

完整的四阶段 CI 流水线、自动化质量门禁与真机验收清单见 [`docs/TESTING_AND_CI.md`](docs/TESTING_AND_CI.md) 与 [`docs/HARMONYOS_APPGALLERY.md`](docs/HARMONYOS_APPGALLERY.md)。

### Android（`app/`）

```bash
# 1. 拉取并打包离线色卡目录与社区耗材标签配置资产（产物由 .gitignore 忽略）
python3 scripts/sync_rfid_library.py

# 2. 运行双语校验、Python 单测、Android JVM 单测与 Lint
python3 scripts/check_i18n_parity.py
python3 -m unittest discover -s scripts -p "test_*.py" -v
./gradlew testDebugUnitTest lintDebug
python3 scripts/verify_test_results.py --junit-dir app/build/test-results/testDebugUnitTest --min-tests 210

# 3. 构建 Release 安装包（4 个分架构包 + universal 通用包）
./gradlew assembleRelease
```

### HarmonyOS NEXT（`harmonyos/`）

```bash
# 1. 将离线 RFID 资产同步到鸿蒙 rawfile 目录（产物由 .gitignore 忽略）
python3 harmonyos/scripts/sync_assets.py --source app/src/main/assets/rfid

# 2. 运行鸿蒙三语/零网络权限/零 Google OCR 门禁与 Node 24 ArkTS 单元及集成测试
python3 harmonyos/scripts/check_harmony_i18n.py
python3 -m unittest discover -s harmonyos/tests -p "test_*.py" -v
node --import ./harmonyos/tests/ets-loader.mjs --test harmonyos/tests/domain/*.test.mjs
node --import ./harmonyos/tests/nfc/ets-loader-nfc.mjs --test harmonyos/tests/nfc/*.test.mjs
node --import ./harmonyos/tests/ets-loader.mjs --test harmonyos/tests/integration/*.test.mjs

# 3. 编译打包 HAP（需安装 DevEco Studio 或 HarmonyOS Command Line Tools）
cd harmonyos && ohpm install --all && hvigorw assembleHap --no-daemon
```

<details>
<summary><strong>签名与 GitHub Actions CI 配置</strong></summary>

- **Android CI（`.github/workflows/build.yml`）**：四阶段流水线（双语校验 + Python 测试 → JVM 单测与最小用例数防回归门禁 → Android Lint → 多 ABI Release APK 体检）。正式 `v*.*.*` 标签发布强制要求配置生产签名密钥（`ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`）并注入单调递增 `ANDROID_VERSION_CODE`；PR 与开发构建允许回退调试签名用于验收。
- **HarmonyOS CI（`.github/workflows/harmonyos-ci.yml`）**：自动校验零 `INTERNET` 权限、零 Google/ML Kit OCR 依赖、三语一致性、Python 与 Node 24 ArkTS 全套单测，并在 `macos-15` 上使用 `hvigorw assembleHap --no-daemon` 真实打包校验 `.hap`。

</details>

---

## 免责声明、开源许可与致谢

### 用途说明与免责声明

**耗材拍碰（Spool SnapTap）** 是由社区独立开发的开源工具，与 Bambu Lab、创想三维（Creality）、纵维立方（Anycubic）、启迪（QIDI）、智能派（Elegoo）、Snapmaker 及 Prusa Research 等厂商**不存在**任何隶属、官方认可或赞助关系，文中提及的品牌与生态名称均为其各自权利人的商标。本项目仅用于个人 3D 打印耗材色彩匹配、本地台账管理，以及个人已有耗材 NFC 标签的读取、备份与可复用料盘迁移，请勿用于任何商业用途。请合理合规使用 NFC 标签，因硬件兼容性或操作不当产生的风险由使用者自行承担。*（以上为合规使用指引，不构成对下文 GPL-3.0 开源许可证权利条款的额外限制。）*

### 开源许可

- **应用源代码与构建脚本（`app/`、`harmonyos/`、`scripts/`）**：基于 [GNU General Public License v3.0（GPL-3.0）](LICENSE) 开源许可发布。
- **构建期打包的离线数据集（Git 忽略）**：在二进制安装包中依据 GPLv3 / AGPLv3 第 5 条作为独立的静态数据集合（Aggregate）随附分发，随包附带 `LICENSE-RFID-LIBRARY-GPLv3.txt`、`LICENSE-BambuStudio-AGPLv3.txt`（上游同步时自动打包）与 `UPSTREAM_NOTICE.txt`（亦可在双端应用内 **「设置 → 开源许可」** 中查看）。

### 致谢与上游引用

- [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) *(GPL-3.0)* — 社区整理维护的耗材标签配置数据集。
- [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) *(AGPL-3.0)* — 上游耗材色彩编码与 RGBA 元数据（`filaments_color_codes.json`）。
- [`queengooborg/Bambu-Lab-RFID-Tag-Guide`](https://github.com/queengooborg/Bambu-Lab-RFID-Tag-Guide) 与 [`Bambu-Research-Group/RFID-Tag-Guide`](https://github.com/Bambu-Research-Group/RFID-Tag-Guide) — 关于 MIFARE Classic 1K 耗材标签数据结构与 `HKDF-SHA256` 密钥派生算法的社区技术资料。
- **OpenPrintTag**、**OpenTag3D**、**OpenSpool**、**TigerTag**、**Creality CFS**、**Anycubic ACE Pro**、**QIDI Box**、**Elegoo** 与 **Snapmaker U1** 社区开源协议规范文档。
