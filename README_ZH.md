<div align="center">

# Bambu SnapTap

**面向 Android 与拓竹 AMS 的纯离线耗材识别与 MIFARE Classic 1K NFC 写卡工具**

[![最新版本](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![CI 构建](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![开源许可](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android 版本](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![支持语言](https://img.shields.io/badge/%E8%AF%AD%E8%A8%80-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87_%7C_EN-555555)](README.md)

[English](README.md) | **简体中文**

[界面预览](#界面预览与核心流程) · [使用指南](#使用指南) · [更多功能界面](#色卡库标签查验与料卷台账) · [下载安装](#下载与安装) · [支持标签](#支持的-nfc-标签与权限模式) · [源码构建](#从源码构建)

</div>

---

## 项目简介

**Bambu SnapTap** 将支持 NFC 的 Android 手机变成专为拓竹（Bambu Lab）AMS 与 AMS Lite 打造的随身耗材写卡工具。遵循直观的 **「一拍 → 确认 → 贴卡」** 流程：将镜头对准第三方耗材或无标料盘，通过标签文字与耗材实色自动匹配拓竹官方色卡，确认材质与颜色后，轻触空白或可复写的 MIFARE Classic 1K 标签即可完成写入。

从中英文离线 OCR 文字识别、`CIELAB ΔE2000` 感知色差计算到 `HKDF-SHA256` 扇区密钥派生，所有核心能力均在手机端 **100% 纯离线运行**，无任何云端请求、无遥测上报，且完全不依赖 Google Play 服务（GMS）。

---

## 界面预览与核心流程

以一卷第三方 **PLA Matte · 海蓝（Marine Blue）** 耗材为例，从拍照识别标签与料丝色彩，到确认官方色卡并写入正反双标仅需数秒：

<table>
  <tr>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/01-snap-camera.png" alt="一拍识别 — 离线 OCR 标签词条与准星实时取色" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/02-match-candidates.png" alt="匹配确认 — 融合排序的拓竹官方色卡候选" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/03-tap-write.png" alt="贴卡写入 — 原厂同卷双 UID 配对分步写卡" width="215" />
    </td>
    <td align="center" width="25%">
      <img src="assets/screenshots/zh/04-write-complete.png" alt="写入完成 — 校验通过与正反贴标指引" width="215" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>1. 一拍识别标签与颜色</strong><br/>
      离线 OCR 提取贴纸词条，中心准星锁定料丝 <code>ΔE2000</code> 实色并实时预览 Top-1。
    </td>
    <td align="center" valign="top">
      <strong>2. 确认匹配色卡</strong><br/>
      对比置信度、色差值、喷嘴温度与双标余量，支持材质一键筛选。
    </td>
    <td align="center" valign="top">
      <strong>3. 贴卡安全写入（1/2 → 2/2）</strong><br/>
      自动分配原厂同卷双 UID 配对，按防锁死顺序写入并执行 64 块全盘回读校验。
    </td>
    <td align="center" valign="top">
      <strong>4. 贴标装盘与同色续打</strong><br/>
      按示意图贴在料盘内芯正反两侧，点击「再写一卷同色」即可无缝支持 AMS 自动续料。
    </td>
  </tr>
</table>

---

## 使用指南

### 第一步 · 开启 NFC 与准备标签

1. 在 Android 手机下拉快捷面板中开启 **NFC**（若未开启，应用顶部会显示醒目提示条，点击即可直达系统 NFC 设置）。
2. 准备空白 13.56 MHz MIFARE Classic 1K **FUID** *（默认推荐）* 或 **Gen2 CUID** 贴纸标签。
3. 可选：点击右上角设置图标（`⚙️`），确认默认标签类型（**FUID** / **CUID**）、默认每卷写入片数（**双标 2 片** / **单标 1 片**）以及相机补光偏好。

### 第二步 · 识别标签文字与耗材颜色（`一拍`）

将镜头对准待写卡的耗材盘，尽量让 **料盘侧面规格贴纸** 与 **缠绕的耗材丝** 同时入镜：

- **离线标签 OCR 识别**：只要贴纸上的材质、表面工艺、色名（如 `PLA Matte`、`哑光`、`海蓝`、`PETG HF`）或 5 位拓竹官方编码进入画面，顶部会自动锁定为绿色词条胶囊（`PLA ×`、`哑光 ×`、`海蓝 ×`）。若误识别了无关词条，轻点对应胶囊的 `×` 即可单独剔除；点击左下角 **「重扫」** 可一键清空全部词条。
- **中心准星 `ΔE2000` 实色采样**：将屏幕正中的圆形准星对准料丝区域，采样器会自动滤除反光高光与丝缝阴影；当外环亮起绿色并显示 **「已稳色 #0879C4」** 时即表示色彩已稳定锁定。
- **取景器实用快捷开关**：
  - **补光稳色** — 室内色温偏黄或光线较暗时开启闪光灯补光，大幅提升取色准确度。
  - **+ 第二色** — 识别双色/渐变丝绸耗材时，先对准主色再点击采样第二色。
  - **仅用文字** — 对准外包装纸盒或带字贴纸时，忽略准星取色，纯靠文字匹配官方色卡。
- **底部实时 Top-1 预览条**：取景器下方会实时显示当前最匹配的官方耗材、置信度及匹配依据（如 `96% · OCR材质+色名 ΔE 1.4`）。确认无误可直接点击右侧绿色 **「直写」** 秒进写卡，或按下中间绿色 **「一拍」** 快门冻结画面对比更多候选。

### 第三步 · 确认匹配色卡或全库检索（`匹配确认`）

点击 **「一拍」** 后弹出 **「选择匹配的拓竹色卡」** 底部面板：

- 顶部直观展示刚才采样的实色块与已锁定的 OCR 词条，下方按匹配得分列出 Top 候选官方色卡，包含官方 5 位编号（`#11600`）、推荐喷嘴温度（`190-230°C`）以及当前可用的双标料卷余量（`可写 60 卷(双标)`）。
- 需要切换耗材基材时（例如在 `PLA Basic`、`PLA Matte`、`PETG HF` 间切换），轻点顶部材质胶囊即可在 `< 1 ms` 内即时重排结果。
- 若候选列表未涵盖目标颜色，点击底部 **「没找到？去色卡库搜索全部 (348 色)」** 即可携带已识别的材质与色名直接跳转离线全库。
- 若遇到标注 **「官方已收录 · 暂缺固件」** 的官方新色，可一键点击 **「用同材质相近色写卡」** 替代写入，或用 **「读卡」** 页扫描手头的原厂耗材盘，一键导入本机即可解锁原色复刻。

### 第四步 · 贴卡写入与正反贴标（`贴卡写入`）

点选任意可写色卡后弹出 **「贴卡写入」** 面板：

1. **核对模式与片数**：在写入第 1 片标签前，可随时切换 **一卷双标 (2 片 · 推荐)** 或 **单标 (1 片)**，也可点击 **「切换模式」** 在 **FUID** 与 **CUID** 模式之间快速调整。库中存在同卷双标数据时，应用会自动优先分配共享 Block 9 `tray_uid` 的 **原厂同卷双 UID 配对**。
2. **写入正面标签（1/2）**：将第 1 片空白标签贴稳手机背面 NFC 感应区约 `0.8–1.5 秒`，待震动与提示音确认 64 块全盘回读校验通过（显示 `✓ 1/2 已写入`）后移开。
3. **写入背面标签（2/2）**：直接贴上第 2 片空白标签完成背面写入；若临时只需要单标，也可点击底部 **「只贴 1 片，提前完成并释放第 2 片 UID」**，未用 UID 会立刻归还可用池。
4. **贴标装盘与续打**：写入完成后，参照界面内的料盘示意图将两片标签分别贴在 **料盘内芯正反相对的两侧**，装入 AMS / AMS Lite 时正反任意方向均可秒识别。如有多卷同色耗材需要开启 **AMS 自动续料（Auto-Refill）**，直接点击 **「再写一卷同色」**，应用会自动分配全新的不冲突 UID 配对。

> [!TIP]
> **写卡防变砖与防漏写保护：** 写入过程中若不小心手抖移开标签，**切勿直接丢弃**！把同一片标签重新贴回手机即可自动触发断点续写（自动跳过已锁 Block 0），零损完成剩余扇区锁定。使用 **CUID** 标签时，每次写完还会自动执行一次无损 **Block-0 防改写自检**——一旦检出无视权限位的“漏写 CUID”批次，系统会立刻暂停第 2 片写入、弹出红色高危拦截提示并提供一键擦除还原，防止标签装入 AMS 被覆写损坏。

---

## 色卡库、标签查验与料卷台账

除核心的 **「一拍 → 确认 → 贴卡」** 流程外，另外三个主页面提供完整的色卡浏览、标签诊断擦除与多卷 UID 管理能力：

<table>
  <tr>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/zh/05-catalog.png" alt="离线色卡库 — 348 色拓竹官方耗材目录" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/zh/06-inspector.png" alt="标签查验与擦除 — 元数据解码与 16 扇区健康矩阵" width="235" />
    </td>
    <td align="center" width="33.3%">
      <img src="assets/screenshots/zh/07-ledger.png" alt="料卷与 UID 台账 — 在用料卷、备注与 UID 回收管理" width="235" />
    </td>
  </tr>
  <tr>
    <td align="center" valign="top">
      <strong>离线色卡库（348 色）</strong><br/>
      支持中英文色名、材质与 5 位编号检索，直观展示哑光、丝绸、双色渐变与半透色块。
    </td>
    <td align="center" valign="top">
      <strong>标签查验与安全擦除</strong><br/>
      贴卡即解 UID、温度、<code>tray_uid</code> 与 <code>S00–S15</code> 权限矩阵；支持原厂盘导入、复刻与零误伤 CUID 擦除。
    </td>
    <td align="center" valign="top">
      <strong>料卷与 UID 台账</strong><br/>
      记录每卷在用耗材的正反 UID 与 AMS 槽位备注，空卷一键回收 UID，保障自动续料不冲突。
    </td>
  </tr>
</table>

- **离线色卡库（`色卡`）** — 一键切换 **「全部官方 (348)」** 与 **「当前可写 (281)」**，支持按 `PLA`、`PETG`、`ABS`、`ASA`、`TPU`、`PA`、`PC`、`支撑材料` 及细分工艺快速筛选，每张色卡均实时显示可写双标余量与缺固件相近色替代入口。
- **标签查验与安全擦除（`读卡`）** — 贴近任意拓竹原厂盘、FUID、CUID 或空白卡即可解析全部参数与 16 扇区（`S00–S15`）健康矩阵：
  - **原厂盘本地导入**：扫描手头尚未被社区收录的原厂耗材盘，点击 **「导入为本地可用固件」** 即可在本机解锁该官方色卡的克隆写卡。
  - **一键复刻与零误伤擦除**：支持 **「复刻此耗材到新标签（分配新 UID）」**，也支持将可复写 CUID（`8F 07 87` / `87 87 87`）一键擦除还原为空白卡；擦除前会在 0 扇区执行无损可写性探测，误触原厂标签或已锁 FUID 将自动回滚权限位，确保原卡零受损。
- **料卷与 UID 台账（`台账`）** — 自动记录每卷耗材绑定的正反 UID 与写入模式，严格避免不同料卷复用相同 UID，让 **AMS 自动续料** 稳定触发。支持给料卷添加自定义品牌与槽位备注（如 `eSUN 哑光海蓝 / AMS 槽位 1`）、为单标料卷随时补写第 2 片标签，并在耗材用完后一键 **「标记用完」** 回收 UID 供新卷复用。

---

## 核心特性

- **100% 纯离线端侧视觉与 OCR** — 内置中英文离线文字识别模型与中心准星 `CIELAB ΔE2000` 实时取色，结合高光滤除、双色取样、纸盒/贴纸表面识别与基材打印温度安全门控，无需联网即可精准匹配。
- **完整 348 色官方色卡库与原厂盘本地导入** — 融合 Bambu Studio 官方 48 大耗材系列色卡与社区签名 RFID 固件库，并支持扫描原厂盘一键导入解锁本机克隆。
- **防锁死 FUID / CUID 安全写卡引擎** — 基于 RFC 5869 `HKDF-SHA256` 实时派生全部 16 个扇区密钥，写前严格校验 Block 0（`BCC` / `SAK` / `ATQA`）与权限位互补半字节，按“最后锁定 0 扇区扇区尾”的防断联时序写入，支持移卡续写与全盘 64 块回读核验。
- **原厂双标配对与 AMS 自动续料管理** — 优先分配共享 Block 9 `tray_uid` 的原厂双标配对（`1/2 → 2/2`），配合本地 Room 台账隔离跨卷 UID 并支持空卷回收。
- **原生中英双语自适应** — 完整支持简体中文与英文界面，自动跟随系统语言切换，并适配 Android 13+ 应用内独立语言设置。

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
- **硬件与系统要求**：需 **Android 8.0+**（API 26+）。NFC 读写功能要求手机 NFC 芯片具备 **MIFARE Classic 1K** 硬件协议支持（绝大多数搭载 NXP NFC 控制器的主流手机均支持）；不支持该协议的设备仍可正常浏览离线色卡库与使用相机识别。

---

## 支持的 NFC 标签与权限模式

拓竹 AMS 采用 **13.56 MHz MIFARE Classic 1K** 标签（容量 `1024 B`，4 字节 UID，`SAK 0x08`，`ATQA 04 00`）。Android 标准 NFC 接口支持 **FUID** 与 **Gen2 CUID**（免后门直写 Block 0）标签；不支持依赖私有唤醒指令（`0x40`/`0x43`）的 Gen1a UID 后门卡。

| 标签类型 | 扇区权限位（`GPB = 0x69`） | 行为特性 | 推荐场景 |
| :--- | :---: | :--- | :--- |
| **FUID** *（默认推荐）* | `87 87 87` | 硬件一次性锁定（OTP）Block 0 UID，配合拓竹原厂扇区权限位 | 日常装入 AMS / AMS Lite 最稳妥的首选方案 |
| **CUID Gen2** *（实验性）* | `8F 07 87` *（CUID 默认）* | 保留 Key A 改写扇区尾权限，同时按规范禁用 Key B 鉴权 | 需要反复擦除、换色重写的测试或复用场景 |
| **CUID Gen2** *（实验性）* | `07 87 8F` | 软件层面将全部数据块与扇区尾设为只读 | 在合规 CUID 芯片上实现不可逆永久锁定 |
| **CUID Gen2** *（实验性）* | `87 87 87` | 与拓竹原厂权限位完全一致，完整保留 Key B 鉴权 | 针对 AMS 固件行为的对照测试 |

> [!IMPORTANT]
> **写后 Block-0 防改写自检：** 市面部分非标 CUID 批次会无视 0 扇区只读权限位，导致装入 AMS 时被打印机覆写而失效。每次写入 CUID 后，Bambu SnapTap 都会自动执行一次无损 Block-0 锁定自检；若检出漏写批次，将立刻拦截第 2 片写入并以红色高危卡片提醒，防止标签接触 AMS 受损。

---

## 工作原理

```mermaid
flowchart LR
  A["1. 拍照识别或搜库<br/>离线 OCR + CIELAB ΔE2000"] --> B["2. 确认目标色卡<br/>348 色官方色卡目录"]
  B --> C["3. 分配专属 UID<br/>HKDF-SHA256 + 原厂签名载荷"]
  C --> D["4. 贴卡安全写入<br/>防锁死时序 + 写后自检"]
  D --> E["5. 装入 AMS 使用<br/>自动识别与同色续料"]
```

**构建期离线资产打包：** 本仓库不向 Git 提交任何第三方原始 RFID 固件或上游目录缓存（`third_party/` 与 `app/src/main/assets/rfid/` 均已加入 `.gitignore`）。构建时，`scripts/sync_rfid_library.py` 会自动拉取 Bambu Studio 官方色卡定义与社区签名的 RFID 数据，经完整性校验与去重后压缩为紧凑的 `Data48`（`768 B`/份，剥离冗余扇区尾）二进制资产包，并在手机写卡时通过 `HKDF-SHA256` 动态还原全部扇区密钥。

---

## 从源码构建

### 环境依赖

- **JDK 17**
- **Python 3.10+**（仅使用 Python 标准库，无需安装任何 `pip` 第三方包）
- **Android SDK**（需安装 `platforms;android-35` 与 `build-tools;35.0.0`，通过环境变量 `ANDROID_HOME` 或项目根目录 `local.properties` 中的 `sdk.dir=...` 指定）

### 快速构建步骤

```bash
# 1. 拉取并打包官方色卡目录与 RFID 离线资产（产物由 .gitignore 忽略）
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
  sync_rfid_library.py          # 构建期官方色卡目录与 RFID Data48 二进制打包工具
  i18n_zh_aliases.json          # 双语耗材名称映射与常见第三方耗材标签别名表
  test_sync_rfid_library.py     # 目录同步与 Data48 打包脚本单元测试
app/src/main/
  java/com/bambusnaptap/
    AppContainer.kt             # 应用级依赖注入容器
    BambuSnapTapApplication.kt  # 应用入口与启动期未完成预占清理
    MainActivity.kt             # 全屏沉浸式 Compose 宿主与前台 NFC 调度
    data/                       # 离线色卡仓库、Data48 存储、Room 本地台账与 DataStore 设置
    domain/                     # CIEDE2000 色差计算、OCR 归一化、耗材匹配引擎与 UID 分配器
    nfc/                        # HKDF-SHA256 密钥派生、权限位编解码、标签探测、安全写入与 CUID 擦除
    vision/                     # CameraX YUV 准星取色、离线 OCR 分析器与拍摄识别管线
    ui/                         # Material 3 Compose 界面（一拍、色卡、写卡、读卡、台账、设置）
  res/
    values/strings.xml          # 英文界面文案（默认基准）
    values-zh/strings.xml       # 简体中文界面文案
    xml/locales_config.xml      # Android 13+ 应用内语言声明配置
```

</details>

---

## 免责声明、开源许可与致谢

### 免责声明

**Bambu SnapTap** 是由社区独立开发的开源工具，与拓竹科技（Bambu Lab）**不存在**任何隶属、官方认可或赞助关系。文中提及的 *Bambu Lab*、*Bambu Studio* 与 *AMS* 等名称均为其各自权利人的商标。请合理合规使用第三方 NFC 标签，因硬件兼容性或操作不当产生的风险由使用者自行承担。

### 开源许可

- **应用源代码与构建脚本（`app/`、`scripts/`）**：基于 [Apache License 2.0](LICENSE) 开源许可发布。
- **构建期打包的离线数据集（`app/src/main/assets/rfid/`，Git 忽略）**：在二进制安装包中依据 GPLv3 / AGPLv3 第 5 条作为独立的静态数据集合（Aggregate）随附分发，包内附带完整的 `LICENSE-RFID-LIBRARY-GPLv3.txt` 与 `UPSTREAM_NOTICE.txt`（亦可在应用内 **「设置 → 离线色卡库、NFC 诊断与许可」** 中直接查看）。

### 致谢与上游引用

- [`queengooborg/Bambu-Lab-RFID-Library`](https://github.com/queengooborg/Bambu-Lab-RFID-Library) *(GPL-3.0)* — 社区整理维护的拓竹耗材签名 RFID 标签数据集。
- [`bambulab/BambuStudio`](https://github.com/bambulab/BambuStudio) *(AGPL-3.0)* — 拓竹官方耗材色彩编码与 RGBA 元数据（`filaments_color_codes.json`）。
- [`queengooborg/Bambu-Lab-RFID-Tag-Guide`](https://github.com/queengooborg/Bambu-Lab-RFID-Tag-Guide) 与 [`Bambu-Research-Group/RFID-Tag-Guide`](https://github.com/Bambu-Research-Group/RFID-Tag-Guide) — 关于拓竹 MIFARE Classic 1K 标签数据结构、`HKDF-SHA256` 密钥派生算法与 CUID 权限位机制的社区研究成果。
