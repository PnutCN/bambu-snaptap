<div align="center">

# Bambu SnapTap

**面向 Android 与拓竹 AMS 的纯离线耗材识别与 MIFARE Classic 1K NFC 写卡工具**

[![最新版本](https://img.shields.io/github/v/release/PnutCN/bambu-snaptap?label=Release&color=00AE42)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![CI 构建](https://img.shields.io/github/actions/workflow/status/PnutCN/bambu-snaptap/build.yml?branch=main&label=CI)](https://github.com/PnutCN/bambu-snaptap/actions/workflows/build.yml)
[![开源许可](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Android 版本](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/PnutCN/bambu-snaptap/releases/latest)
[![支持语言](https://img.shields.io/badge/%E8%AF%AD%E8%A8%80-%E7%AE%80%E4%BD%93%E4%B8%AD%E6%96%87_%7C_EN-555555)](README.md)

[English](README.md) | **简体中文**

</div>

---

## 项目简介

**Bambu SnapTap** 将支持 NFC 的 Android 手机变成专为拓竹（Bambu Lab）AMS 与 AMS Lite 打造的随身耗材写卡工具。通过直观的 **「一拍 → 确认 → 贴卡」** 流程：将镜头对准第三方耗材或无标料盘，通过标签文字与耗材色彩自动匹配拓竹官方色卡，确认材质与颜色后，轻触空白或可复写的 MIFARE Classic 1K 标签即可完成写入。

从中英文离线 OCR 文字识别、感知色差计算到扇区密钥派生，所有核心能力均在手机端 **100% 纯离线运行**，无任何云端请求、无遥测上报，且完全不依赖 Google Play 服务（GMS）。

---

## 核心特性

- **离线相机智能匹配（`一拍`）** — 内置端侧中英文 OCR 模型与中心准星 CIELAB `ΔE2000` 实时取色，结合高光滤除、双色取样及基材打印温度安全门控，快速筛选最匹配的官方耗材色卡。
- **完整 348 色官方色卡库与原厂盘本地导入（`色卡`）** — 融合 Bambu Studio 官方 48 大耗材系列色卡与社区签名的 RFID 固件库。对于暂缺社区固件的官方新色，只需在 **「读卡」** 页扫描手头的原厂料盘即可一键导入本机解锁克隆，或直接选用同基材相近色替代写入。
- **防锁死 FUID / CUID 安全写卡引擎** — 基于 RFC 5869 `HKDF-SHA256` 实时派生全部 16 个扇区密钥，写入前严格校验 Block 0（`BCC` / `SAK` / `ATQA`）与控制位互补半字节；采用“最后锁定 0 扇区扇区尾”的防断联顺序并支持移卡续写，写入后执行全盘 64 块回读核验。
- **正反双标配对与 AMS 自动续料管理（`台账`）** — 默认优先分配共享 Block 9 `tray_uid` 的原厂同卷双标配对（`1/2 → 2/2`），正反任意方向装入 AMS 均可顺畅识别；严格隔离跨料卷 UID 以保障 **AMS 自动续料（Auto-Refill）** 稳定触发，并支持空盘标记与 UID 回收复用。
- **标签查验与零误伤擦除（`读卡`）** — 贴卡即解析 UID、耗材参数、多色色标与 16 扇区权限矩阵。对 CUID 执行擦除或覆写前，会先在 0 扇区执行无损可写性探测；若误触原厂标签或已锁定的 FUID，将立即回滚权限位，确保原卡数据零受损。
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
> **写后 Block-0 防改写自检：** 市面部分非标 CUID 批次会无视 0 扇区只读权限位，导致装入 AMS 时被打印机覆写而失效。每次写入 CUID 后，Bambu SnapTap 都会自动执行一次无损 Block-0 锁定自检，在标签接触 AMS 前提前拦截存在漏写风险的芯片批次。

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
