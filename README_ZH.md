<div align="center">

# Bambu SnapTap

**面向 3D 打印耗材的 100% 离线拍照识色、NFC 标签读取查验与本地耗材台账工具（兼容 AMS）**

[![最新版本](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![CI 构建](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![开源许可](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)
[![Android 版本](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![支持语言](https://img.shields.io/badge/%E8%AF%AD%E8%A8%80-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87_%7C_EN-555555)](README.md)

[English](README.md) | **简体中文**

[核心界面预览](#界面预览与核心能力) · [使用指南](#使用指南) · [配套3D打印卡扣](#配套免拆壳-3d-打印料盘卡扣) · [色卡与标签迁移](#色卡目录与可复用料盘标签备份迁移) · [下载安装](#下载与安装) · [支持标签](#支持的-nfc-标签与权限模式) · [源码构建](#从源码构建)

</div>

---

## 项目简介

**Bambu SnapTap** 是一款面向 3D 打印耗材的 **100% 纯离线** Android 实用工具，集 **离线拍照识色、NFC 标签读取查验、离线色卡目录与本地耗材台账** 于一体（兼容 AMS 与 AMS Lite 料盘工作流）。将手机镜头对准无标签或补充装耗材，即可通过端侧中英文 OCR 与 `CIELAB ΔE2000` 感知色差计算快速匹配 **AMS 兼容耗材色卡库**；轻触已有耗材 NFC 标签即可完整解析材质温度与 16 扇区状态，并在本地台账中集中管理每卷耗材与 UID 状态。

在管理可复用料盘时，应用还提供端侧 `HKDF-SHA256` 扇区密钥派生、个人已有标签的本地备份、迁移与双标同步能力；全部功能均在本地完成，无任何云端请求、无遥测上报，且完全不依赖 Google Play 服务（GMS）。

---

## 界面预览与核心能力

首屏直观展示四大核心能力 — **离线拍照识色与标签识别**、**标准色卡候选确认**、**NFC 标签读取查验** 与 **本地耗材台账管理**：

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
      <strong>3. NFC 标签读取查验</strong><br/>
      贴卡即解 UID、温度、<code>tray_uid</code>、<code>S00–S15</code> 扇区权限矩阵与防改写自检状态。
    </td>
    <td align="center" valign="top">
      <strong>4. 本地耗材与 UID 台账</strong><br/>
      记录在用料卷、AMS 槽位备注与已绑定 UID，空盘一键回收，避免自动续料冲突。
    </td>
  </tr>
</table>

---

## 核心特性

- **离线拍照识色与文字识别（`一拍`）** — 内置端侧中英文 OCR 模型与中心准星 `CIELAB ΔE2000` 实时取色，结合高光滤除、双色取样、纸盒/贴纸表面识别与基材打印温度安全门控，无需联网即可精准比对耗材材质与色彩。
- **NFC 标签查验与安全诊断（`读卡`）** — 贴卡即解析 UID、ATQA/SAK、耗材温度参数、多色色标、`tray_uid` 与 4×4 十六扇区（`S00–S15`）权限健康矩阵；支持扫描个人已有耗材标签备份至本机库，并支持带只读保护的可复写 CUID 安全重置。
- **348 色离线耗材色卡目录（`色卡`）** — 内置覆盖 48 大耗材系列的 AMS 兼容耗材色卡库与社区耗材标签配置库，支持实色、哑光、丝绸、双色渐变与半透色块预览，支持中英文色名、材质与 5 位编号检索。
- **本地耗材与 UID 台账管理（`台账`）** — 基于本地 Room 数据库记录在用料卷、自定义备注与已分配 UID，隔离跨料卷 UID 以保障 **AMS 自动续料（Auto-Refill）** 顺畅运行，空盘后支持一键回收 UID。
- **安全可靠的可复用料盘标签备份与迁移** — 基于 RFC 5869 `HKDF-SHA256` 端侧派生扇区密钥，写前严格校验 Block 0（`BCC` / `SAK` / `ATQA`）与权限位互补半字节，采用防断联锁定顺序与移卡续写，同步后执行 64 块全盘回读核验与 CUID 无损 Block-0 自检。
- **原生中英双语自适应** — 完整支持简体中文与英文界面，自动跟随系统语言切换，并适配 Android 13+ 应用内独立语言设置。

---

## 使用指南

### 第一步 · 开启 NFC 与准备标签载体

1. 在 Android 手机下拉快捷面板中开启 **NFC**（若未开启，应用顶部会显示提示条，点击即可直达系统 NFC 设置）。
2. 若仅需使用拍照识色、色卡查询或本地料卷台账，无需依赖手机 NFC 硬件；如需对已有耗材标签进行读卡查验、备份或迁移至可复用料盘，请准备 13.56 MHz MIFARE Classic 1K **FUID** *（默认推荐）* 或 **Gen2 CUID** 标签载体：
   - **25 mm 背胶 NFC 贴纸**：轻薄圆贴，适合粘贴在料盘内壁平整区域；
   - **标准 3 号水滴形 ABS NFC 钥匙扣（`40.3 × 31.8 × 3.7 mm`，13.56 MHz MIFARE Classic 1K）**：高性价比、耐用且**免拆壳**，配合下方 3D 打印快拆卡扣即可无损安装到可复用料盘内芯。
3. 可选：点击右上角设置图标（`⚙️`），按个人习惯调整默认标签类型（**FUID** / **CUID**）、默认每卷片数（**双标 2 片** / **单标 1 片**）与取景器补光偏好。

### 第二步 · 拍照识别标签文字与料丝色彩（`一拍`）

将镜头对准无标签或补充装耗材，尽量让 **规格贴纸** 与 **缠绕的耗材丝** 同时出现在取景框中：

- **离线标签 OCR 识别**：当 `PLA Matte`、`哑光`、`海蓝`、`PETG HF` 或 5 位耗材编号进入画面时，顶部会自动锁定绿色词条胶囊（`PLA ×`、`哑光 ×`、`海蓝 ×`）。轻点胶囊的 `×` 可剔除误识别词条，点击左下角 **「重扫」** 可清空全部词条。
- **中心准星 `ΔE2000` 实色采样**：将屏幕正中的圆形准星对准料丝区域，采样器会自动过滤反光高光与丝缝阴影；当外环变为绿色并显示 **「已稳色 #0879C4」** 时即表示色彩已稳定锁定。
- **取景器快捷开关**：
  - **补光稳色** — 室内色温偏黄或光线不足时开启闪光灯补光，提高识色稳定性。
  - **+ 第二色** — 针对双色或渐变丝绸耗材，先锁定主色再采样第二色。
  - **仅用文字** — 扫描外包装纸盒或仅含文字的标签时忽略准星取色，纯靠文字比对色卡。
- **候选确认与筛选**：按下底部绿色 **「一拍」** 快门冻结画面，查看融合排序后的标准耗材色卡（含 5 位编号 `#11600`、推荐喷嘴温度 `190-230°C` 与配置余量）；轻点材质胶囊（`PLA Basic`、`PLA Matte`、`PETG HF` 等）可在 `< 1 ms` 内重排，或跳转完整 348 色离线 **「色卡」** 库继续检索。

### 第三步 · NFC 读卡查验与本地台账管理（`读卡` 与 `台账`）

- **标签读取与扇区诊断（`读卡`）**：将已有耗材标签或空白 MIFARE Classic 1K 标签贴近手机 NFC 感应区，即可查看 UID、ATQA/SAK、耗材颜色/温度参数、`tray_uid`、Block-0 锁定自检状态及 `S00–S15` 十六扇区健康矩阵。
  - **个人已有标签本地备份**：若扫描到社区暂未收录的个人已有耗材标签，点击 **「导入为本地可用固件」** 即可将配置备份至本机数据库，方便后续迁移到可复用料盘。
  - **零误伤 CUID 重置**：对可复写 CUID（`8F 07 87` / `87 87 87`）执行重置为空白前，应用会先在 0 扇区执行无损可写性探测；若误触只读标签或已锁 FUID，将自动回滚权限位，确保原卡数据零受损。
- **本地耗材台账（`台账`）**：集中管理每卷在用耗材与已绑定 UID，支持添加个人备注（如 `eSUN 哑光海蓝 / AMS 槽位 1`）、为单标料卷补绑第 2 片标签，并在耗材用完后一键 **「标记用完」** 回收 UID，保障多卷同色耗材顺畅触发 **AMS 自动续料**。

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
      优先分配共享 Block 9 <code>tray_uid</code> 的同卷双 UID 配对，防断联写入并执行 64 块回读核验。
    </td>
    <td align="center" valign="top">
      <strong>校验完成与正反安装指引</strong><br/>
      在料盘内芯正反两侧安装标签实现任意方向识别，支持为同色续打料卷分配独立 UID。
    </td>
  </tr>
</table>

### 可复用料盘标签备份与迁移步骤

1. **选择目标配置**：在 **「一拍」** 确认识色结果、在 **「色卡」** 库中检索，或先在 **「读卡」** 页导入个人已有耗材标签的本地备份。若某色卡暂缺社区配置，可在 **「读卡」** 页扫描个人已有料盘本地导入，或选择同基材相近标准色卡。
2. **确认标签模式与片数**：在同步第 1 片前，可切换 **一卷双标（2 片 · 推荐）** 或 **单标（1 片）**，以及 **FUID** / **CUID** 权限模式；存在同卷双标配置时优先分配共享 Block 9 `tray_uid` 的成对 UID。
3. **分步同步（1/2 → 2/2）**：将第 1 片标签贴稳手机 NFC 感应区约 `0.8–1.5 秒`，待震动与提示音确认 64 块回读校验通过（`✓ 1/2 已写入`）后，再贴上第 2 片完成背面同步（或提前按单标完成并释放第 2 片预占 UID）。
4. **正反安装至可复用料盘**：将两片贴纸或装好水滴形钥匙扣的两个 3D 打印卡扣分别安装在 **料盘内芯正反相对的两侧**，装入 AMS / AMS Lite 时正反任意方向均可顺畅识别。

> [!TIP]
> **防断联续写与 CUID 自检保护：** 同步过程中若标签意外移开，**切勿丢弃**——重新贴回同一标签即可自动续写剩余扇区（自动跳过已写 Block 0）。使用 **CUID** 载体时，每次同步后会自动执行无损 **Block-0 锁定自检**；若检出无视权限位的非标漏写批次，将立刻暂停第 2 片并弹出红色告警及一键擦除入口，防止标签在 AMS 中受损。

---

## 下载与安装

前往 [**GitHub Releases（最新发布页）**](https://github.com/PnutCN/bambu-snaptap/releases/latest) 下载对应架构的安装包：

| APK 架构版本 | 适用设备 | 安装包体积 |
| :--- | :--- | :---: |
| **`arm64-v8a`** *（推荐）* | 主流 64 位 ARM Android 手机与平板 | ~12 MB |
| **`armeabi-v7a`** | 早期或入门级 32 位 ARM Android 设备 | ~11 MB |
| **`x86_64`** | 64 位 x86 平板、Chromebook 与桌面模拟器 | ~12 MB |
| **`x86`** | 旧款 32 位 x86 Android 设备与模拟器 | ~12 MB |
| **`universal`** | 四合一通用包（不确定设备架构时选用） | ~24 MB |

- **完整性校验**：每次发布均附带 `SHA256SUMS.txt`，安装前可校验文件哈希：
  ```bash
  sha256sum -c SHA256SUMS.txt --ignore-missing
  ```
- **硬件与系统要求**：需 **Android 8.0+**（API 26+）。NFC 读卡查验与标签同步功能要求手机 NFC 芯片具备 **MIFARE Classic 1K** 硬件协议支持（绝大多数搭载 NXP NFC 控制器的主流手机均支持）；不支持该协议的设备仍可正常使用离线拍照识色、色卡目录浏览与本地耗材台账功能。

---

## 支持的 NFC 标签与权限模式

AMS 兼容耗材料盘采用 **13.56 MHz MIFARE Classic 1K** 标签（容量 `1024 B`，4 字节 UID，`SAK 0x08`，`ATQA 04 00`）。Android 标准 NFC 接口支持 **FUID** 与 **Gen2 CUID**（免后门直写 Block 0）载体，形态上均支持常见 **25 mm 背胶贴纸** 与免拆壳的 **标准 3 号水滴形 ABS 钥匙扣（`40.3 × 31.8 × 3.7 mm`）**；不支持依赖私有唤醒指令（`0x40`/`0x43`）的 Gen1a UID 后门卡。

| 标签类型 | 扇区权限位（`GPB = 0x69`） | 行为特性 | 推荐场景 |
| :--- | :---: | :--- | :--- |
| **FUID** *（默认推荐）* | `87 87 87` | 硬件一次性锁定（OTP）Block 0 UID，采用兼容 MIFARE 扇区结构 | 日常装入 AMS / AMS Lite 最稳妥的首选方案 |
| **CUID Gen2** *（实验性）* | `8F 07 87` *（CUID 默认）* | 保留 Key A 改写扇区尾权限，同时按规范禁用 Key B 鉴权 | 需要反复重置、换色复用的个人测试或可复用料盘 |
| **CUID Gen2** *（实验性）* | `07 87 8F` | 软件层面将全部数据块与扇区尾设为只读 | 在合规 CUID 芯片上实现不可逆永久锁定 |
| **CUID Gen2** *（实验性）* | `87 87 87` | 兼容 MIFARE 扇区结构，完整保留 Key B 鉴权 | 针对 AMS 固件兼容性的对照测试 |

> [!IMPORTANT]
> **写后 Block-0 防改写自检：** 市面部分非标 CUID 批次会无视 0 扇区只读权限位，导致装入 AMS 时出现异常覆写。每次对 CUID 执行同步后，Bambu SnapTap 都会自动进行一次无损 Block-0 锁定自检；若检出漏写批次，将立刻拦截第 2 片并以红色提示提醒，避免标签接触 AMS 受损。

---

## 工作原理

```mermaid
flowchart LR
  A["1. 拍照识色或读卡<br/>离线 OCR + CIELAB ΔE2000"] --> B["2. 匹配标准色卡<br/>348 色 AMS 兼容耗材色卡库"]
  B --> C["3. 本地台账管理<br/>料卷记录与 UID 分配"]
  C --> D["4. 可选标签同步<br/>HKDF-SHA256 + Block-0 自检"]
  D --> E["5. 可复用料盘就绪<br/>AMS 识别与自动续料"]
```

**构建期离线资产打包：** 本仓库不向 Git 提交任何上游耗材色彩缓存或社区耗材标签配置数据集（`third_party/` 与 `app/src/main/assets/rfid/` 均已加入 `.gitignore`）。构建时，`scripts/sync_rfid_library.py` 会自动拉取上游开源耗材色彩元数据与社区耗材标签配置数据，经完整性校验与去重后压缩为紧凑的 `Data48`（`768 B`/份，剥离冗余扇区尾）二进制资产包，并在手机端按需通过 `HKDF-SHA256` 动态派生扇区密钥。

---

## 从源码构建

### 环境依赖

- **JDK 17**
- **Python 3.10+**（仅使用 Python 标准库，无需安装任何 `pip` 第三方包）
- **Android SDK**（需安装 `platforms;android-35` 与 `build-tools;35.0.0`，通过环境变量 `ANDROID_HOME` 或项目根目录 `local.properties` 中的 `sdk.dir=...` 指定）

### 快速构建步骤

```bash
# 1. 拉取并打包离线色卡目录与社区耗材标签配置资产（产物由 .gitignore 忽略）
python3 scripts/sync_rfid_library.py

# 2. 运行 Python 打包脚本测试与 Android JVM 单元测试
python3 -m unittest discover -s scripts -p "test_*.py" -v && ./gradlew testDebugUnitTest

# 3. 构建 Release 安装包（生成 4 个分架构包 + universal 通用包；未配置正式签名时自动回退至调试签名）
./gradlew assembleRelease
```

通过 ADB 安装至已连接的 Android 手机：

```bash
adb install -r app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

<details>
<summary><strong>自定义正式签名与 GitHub Actions 密钥配置</strong></summary>

默认情况下，本地构建与 CI 在未配置正式证书时会自动回退至 Gradle 调试签名，方便直接安装测试。如需使用自定义密钥库对正式包签名：

**GitHub Actions 仓库密钥（Repository Secrets，见 `.github/workflows/build.yml`）：**
- `ANDROID_KEYSTORE_BASE64` — `.jks` 或 `.keystore` 证书文件的 Base64 编码字符串（`base64 -i release.jks | tr -d '\n'`）
- `ANDROID_KEYSTORE_PASSWORD` — 密钥库密码
- `ANDROID_KEY_ALIAS` — 密钥别名（Key Alias）
- `ANDROID_KEY_PASSWORD` — 密钥密码

配置后，CI 会在构建阶段将证书解码至 `$RUNNER_TEMP`（权限 `600`）完成签名，并在 `always()` 清理步骤中彻底销毁临时证书文件。向 `main` 分支推送会自动更新 `latest` 滚动发布，推送 `v*.*.*` 标签会创建正式版本 Release，而 Pull Request 仅执行构建与测试校验，不接触任何签名密钥。

**本地构建环境变量（见 `app/build.gradle.kts`）：**
- `ANDROID_KEYSTORE_PATH`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD`
- 可选版本号覆盖：`ANDROID_VERSION_NAME`（默认 `1.0.0`）、`ANDROID_VERSION_CODE`（默认 `1`）

</details>

<details>
<summary><strong>项目目录结构</strong></summary>

```text
.github/workflows/
  build.yml                     # CI 流水线：上游数据同步、单元测试、APK 校验与自动发布 Release
assets/screenshots/
  en/                           # README.md 内嵌的英文界面演示截图
  zh/                           # README_ZH.md 内嵌的简体中文界面演示截图
scripts/
  sync_rfid_library.py          # 构建期色卡目录与社区标签配置 Data48 二进制打包工具
  i18n_zh_aliases.json          # 双语耗材名称映射与常见料盘标签别名表
  test_sync_rfid_library.py     # 目录同步与 Data48 打包脚本单元测试
app/src/main/
  java/com/bambusnaptap/
    AppContainer.kt             # 应用级依赖注入容器
    BambuSnapTapApplication.kt  # 应用入口与启动期未完成预占清理
    MainActivity.kt             # 全屏沉浸式 Compose 宿主与前台 NFC 调度
    data/                       # 离线色卡仓库、Data48 存储、Room 本地台账与 DataStore 设置
    domain/                     # CIEDE2000 色差计算、OCR 归一化、耗材匹配引擎与 UID 分配器
    nfc/                        # HKDF-SHA256 密钥派生、权限位编解码、标签探测、安全同步与 CUID 重置
    vision/                     # CameraX YUV 准星取色、离线 OCR 分析器与拍摄识别管线
    ui/                         # Material 3 Compose 界面（一拍、色卡、读卡、台账、写卡与设置）
  res/
    values/strings.xml          # 英文界面文案（默认基准）
    values-zh/strings.xml       # 简体中文界面文案
    xml/locales_config.xml      # Android 13+ 应用内语言声明配置
```

</details>

---

## 免责声明、开源许可与致谢

### 免责声明

**Bambu SnapTap** 是由社区独立开发的开源工具，与拓竹科技（Bambu Lab）**不存在**任何隶属、官方认可或赞助关系。文中提及的 *Bambu Lab*、*Bambu Studio* 与 *AMS* 等名称均为其各自权利人的商标。本项目仅用于个人 3D 打印耗材色彩匹配、本地台账管理，以及个人已有耗材 NFC 标签的读取、备份与可复用料盘迁移，请勿用于任何商业用途。请合理合规使用 NFC 标签，因硬件兼容性或操作不当产生的风险由使用者自行承担。

### 开源许可

- **应用源代码与构建脚本（`app/`、`scripts/`）**：基于 [GNU General Public License v3.0（GPL-3.0）](LICENSE) 开源许可发布。
- **构建期打包的离线数据集（`app/src/main/assets/rfid/`，Git 忽略）**：在二进制安装包中依据 GPLv3 / AGPLv3 第 5 条作为独立的静态数据集合（Aggregate）随附分发，包内附带完整的 `LICENSE-RFID-LIBRARY-GPLv3.txt` 与 `UPSTREAM_NOTICE.txt`（亦可在应用内 **「设置 → 离线色卡库、NFC 诊断与许可」** 中直接查看）。

### 致谢与上游引用

- [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) *(GPL-3.0)* — 社区整理维护的耗材标签配置数据集。
- [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) *(AGPL-3.0)* — 上游耗材色彩编码与 RGBA 元数据（`filaments_color_codes.json`）。
- [`queengooborg/Bambu-Lab-RFID-Tag-Guide`](https://github.com/queengooborg/Bambu-Lab-RFID-Tag-Guide) 与 [`Bambu-Research-Group/RFID-Tag-Guide`](https://github.com/Bambu-Research-Group/RFID-Tag-Guide) — 关于 MIFARE Classic 1K 耗材标签数据结构、`HKDF-SHA256` 密钥派生算法与 CUID 权限位机制的社区技术资料。
