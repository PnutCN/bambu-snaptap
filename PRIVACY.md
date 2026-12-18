# 隐私政策与离线保证 / Privacy Policy & Offline Guarantee

**应用名称 / App Name：** 耗材拍碰（Spool SnapTap）  
**生效日期 / Effective Date：** 2026-12-18  
**适用平台 / Platforms：** HarmonyOS NEXT (`com.spoolsnaptap.harmony`) & Android  
**开源仓库与联系途径 / Source & Contact：** <https://github.com/PnutCN/bambu-snaptap>（可通过 GitHub Issues 联系开发者 / Contact the maintainer via GitHub Issues）

---

## 中文版（适用于中国大陆及华为应用市场审核）

### 1. 完全离线、零数据上传承诺
**耗材拍碰（Spool SnapTap）** 是一款 **100% 纯离线单机工具应用**：
- **不申请互联网权限**：应用清单（`module.json5` / `AndroidManifest.xml`）中**不包含** `INTERNET` 权限，应用内不含任何网络请求接口。
- **不收集或上传任何个人信息**：不使用账号注册/登录系统，不接入任何第三方广告、统计、崩溃上报、推送或用户画像 SDK（`dependencies: {}`）。
- **全部计算在设备本地完成**：相机取景画面、HarmonyOS 原生 `CoreVisionKit` 文字识别（OCR）、`CIELAB ΔE2000` 颜色匹配与 NFC 标签解析均在你的设备端离线完成，不会离开你的设备。

### 2. 权限声明与最小化使用原则
本应用仅申请实现核心功能所必需的本地硬件权限：

| 权限名称 | 申请时机 | 具体用途 | 拒绝后影响 |
| :--- | :--- | :--- | :--- |
| **相机权限**（`ohos.permission.CAMERA`） | 仅在用户主动点击「开启相机」时申请，冷启动不弹窗 | 用于拍摄或实时取景采集 3D 打印耗材颜色，并通过本地 OCR 识别耗材包装/料盘标签文字。画面仅用于当次内存识别，**不保存到相册，不上传云端**。 | 拒绝后仍可正常使用「色卡浏览」「标签检查」和「本地耗材台账」。 |
| **NFC 权限**（`ohos.permission.NFC_TAG`） | 系统级非敏感硬件能力，仅在用户主动进入读/写流程时启用 | 用于读取和查验 3D 打印料盘 NFC 标签信息，以及在用户主动确认后将配置备份至本机或迁移/同步至兼容的可复用料盘标签。 | 无 NFC 或关闭 NFC 时，仍可正常使用拍照识色、色卡与本地台账。 |
| **震动权限**（`ohos.permission.VIBRATE`） | 系统基础交互能力 | 用于 NFC 贴卡识别、读写完成时的触觉反馈。 | 不影响任何核心功能。 |

### 3. 本地数据留存与删除方式
- **临时内存数据**：相机预览帧与实时识别文字仅在当次匹配时短暂驻留内存，切出页面或关闭应用即自动释放，不会写入磁盘或系统相册。
- **本机持久化数据**：你在应用内保存的偏好设置、本地耗材台账记录、料盘备注以及你主动点击「备份至本机」保存的标签摘要，均仅存储在设备本地应用沙盒中。
- **如何删除数据或撤回权限**：
  - 你可随时在应用内删除/清空记录，或前往「系统设置 → 应用和服务 → 应用管理 → 耗材拍碰 → 存储 → 清除数据」或直接卸载应用，即可彻底清除所有本机数据。
  - 你可随时在系统设置中撤回相机权限或关闭设备 NFC，应用基础离线色卡和台账功能不受影响。

### 4. 未成年人保护与政策更新
本应用不收集任何年龄段用户的个人数据。若未来版本因功能变更需要调整权限或隐私说明，我们会在应用内「设置 → 隐私政策与离线保证」及本页面同步更新并标明生效日期。

---

## English Version

### 1. 100% Offline, Zero Data Collection
**Spool SnapTap (耗材拍碰)** is a **100% offline standalone utility**:
- **No Internet Permission**: The app manifest declares **no `INTERNET` permission** and contains zero networking APIs.
- **No Personal Data Collection**: No user accounts, no cloud sync, no ads, no analytics, no telemetry, and no third-party tracking SDKs (`dependencies: {}`).
- **On-Device Processing Only**: Live camera color sampling, on-device OCR (`CoreVisionKit` on HarmonyOS), `CIELAB ΔE2000` color matching, and NFC tag inspection/sync run entirely on your device.

### 2. Permissions & Purpose
- **Camera (`ohos.permission.CAMERA`)**: Requested only after you explicitly tap **Enable Camera** (never on cold start). Used strictly in memory to sample filament color and run local text recognition. Frames are never saved to the gallery or transmitted anywhere. If denied, the offline color catalog, NFC inspector, and local spool ledger remain fully usable.
- **NFC (`ohos.permission.NFC_TAG`)**: Used on demand when you inspect a filament spool tag or explicitly confirm a local backup/migration to a reusable spool tag.
- **Vibration (`ohos.permission.VIBRATE`)**: Used for tactile feedback during NFC operations.

### 3. Local Storage & Deletion
- Camera frames and live OCR text are ephemeral in memory and released immediately when leaving the screen or closing the app.
- App preferences, local spool ledger records, notes, and user-initiated local tag backups are stored solely inside the app's private on-device sandbox.
- You can erase all local data at any time via **System Settings → Apps → Spool SnapTap → Storage → Clear Data** or by uninstalling the app, and revoke camera permission in System Settings at any time.

### 4. Contact & Updates
Questions or privacy inquiries can be submitted via the public repository issue tracker: <https://github.com/PnutCN/bambu-snaptap/issues>. Any future changes to permissions or offline behavior will be reflected both here and in-app under **Settings → Privacy Policy & Offline Guarantee**.
