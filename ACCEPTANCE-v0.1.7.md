# 验收增量 · v0.1.7（versionCode 8）

> 基线：`ACCEPTANCE.md`(v0.1.1)、`-v0.1.2`、`-v0.1.3`、`-v0.1.4`、`-v0.1.5`、`-v0.1.6`。
> 本文件记录 v0.1.7 的**扫码解码修复**。v0.1.6 已 **superseded by v0.1.7**（登录发码修复仍有效，但扫码解码弱）。

## 1. 根因（用户扫设备屏幕二维码无反应）

| 观察 | 事实 |
| --- | --- |
| 用户实拍设备屏幕上的二维码，App 扫码无反应 | 照片里是官方 `https://h5.qiekj.com/skip?SN=…`，**解析器本身支持该形态**，失败发生在**解码层** |
| 解码层问题一 | 未按 `stride / pixelStride` 取像素（`ImageProxy` 的行跨距与像素跨距被当成紧凑布局） |
| 解码层问题二 | 只做一次全帧解码（没有候选区域与多策略重试） |
| 解码层问题三 | 相册路径在**主线程**做解码与位图加载 |

## 2. 修复内容

- `QrDecoder`（纯 Kotlin）：按 `rowStride`/`pixelStride`/`cropRect` 正确取样；`QUICK` 与 `THOROUGH` 两档多策略（含裁剪候选与反相/缩放变体），命中即停。
- `CameraScanner`：实时帧走 `decodeLuma` + `QUICK`（低延迟）。
- 相册路径：两阶段解码——先 `inSampleSize` 把长边压到 ≤2048，再解码；全程 `withContext(IO)`，`finally` 中 `recycle()` 位图。
- `ScanScreen`：8 秒内未识别给出**非阻断**提示（不打断继续扫描/重选）。
- 审计 P1 复检：位图 offset 计算已改为「复制 `remaining` 后 offset=0」，不再出现行内错位。

## 3. 测试与真实照片验收

- **Android JVM 单测 161/0**：19 个 suite，JUnit XML 回读 `tests=161 failures=0 errors=0 skipped=0`，归档 `qa/evidence/test-results-v0.1.7/`。
  - 其中包含 **真实照片 harness**（`RealPhotoQrHarness`，由环境变量开启）。
  - **口径说明**：161 条是「含真实照片 harness」的全量数字；**在未设置环境变量的机器上，harness 按设计跳过，跳过不等于通过**，此时不能用 161/0 作为“真实照片已解”的证据。
- 真实照片验收（由 lead 在带 env 的机器上跑）：
  - 原图：`sha256` 前缀 `d0fcc1…`，`decoded=true`，`field=SN`，`valueLength=15`；
  - 该图的半尺寸变体（768×1365）同样可解 —— 说明缩放路径有效。
  - **真实 SN 值、原始照片本身都不进仓库**；仓库只保留 `sha256` 前缀/尺寸/字段名/值长度这类不可还原的信息。
  - 原图许可仅覆盖本地验收使用，不随仓库分发。

## 4. 制品

| 项 | 值 |
| --- | --- |
| 文件 | `dist/PangGuaiShengHuo-Community-v0.1.7.apk` |
| 字节数 | **3,271,453** |
| SHA-256 | `ae137c3c599382fa0ad1de546be2146a1880d5cf7c007b4c5fd583d1d4985498` |
| applicationId | `io.github.luotianhao21.pangguai.community`（无后缀） |
| 版本 | versionCode **8** / versionName **0.1.7** |
| 签名证书 SHA-256 | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`（与 0.1.1–0.1.6 同一把） |
| 签名方案 | v2 + v3 |
| 上游配置 | 内嵌（探针只输出布尔） |

## 5. 模拟器验收（尽力而为，只报事实）

环境：AVD `pangguai-qa`（Android 15 / x86_64），`adb install -r` **Success**，`dumpsys` 回读 `versionCode=8 / versionName=0.1.7`；冷启动 `Status: ok`、`TotalTime 829 ms`。

步骤与观察：

1. 一次性把 768×1365 的测试图推到 `/sdcard/Pictures/pg017.jpg`（`sha256` 前缀 `a83bb08f`，208,751 B），并发 `MEDIA_SCANNER_SCAN_FILE` 广播；`ls` 确认文件在设备上。
2. 主页 → 「扫一扫」→ 首次弹相机权限，授予 “While using the app”。
3. 扫码页显示「相机不可用，可从相册选择二维码图片 / 相机初始化失败」（模拟器无真实相机，符合预期），可见按钮「从相册选择」「手电筒」。
4. 点「从相册选择」→ 系统 PhotoPicker（`PhotoPickerGetContentActivity`）打开 → 选中该图。
5. 选图后界面出现结果覆盖层：**「识别失败 / 尚未登录胖乖账号」**，并给出「重试」按钮；`topResumedActivity` 回到本应用 `MainActivity`；`logcat -b crash` 无 FATAL。

判读（保守）：流程已推进到**登录门禁**分支（应用需登录才会调上游扫码接口），与“解码后要求登录”的预期一致；界面标题为「识别失败」、副标题为「尚未登录胖乖账号」，我**未**在界面上看到独立的“解码失败/未识别到二维码”文案，因此**不额外宣称**设备端解码的内部细节，只报上述可见事实。

未做的事：未登录、未重发短信、未调用上游业务接口。截图与 XML 保存在 ignored 的 `.work/evidence-v0.1.7/`（截图含设备码画面，**不入 git**）。

## 6. 未验证（明确边界）

- **实体手机的实时相机帧**：本轮未在物理设备上采集真实摄像头帧；实时 `decodeLuma/QUICK` 路径只在单测与代码层验证。
- **上游业务响应**：解码出的真实码没有拿去调用 `goods/scan/v2`，因此“上游是否认可该码、是否返回设备/控制信息”**未验证**。
- 相册路径在模拟器上的行为见第 5 节；若选择器/媒体库不可用会如实标注“未做到”。
- 通道仍为明文 HTTP（TLS 未落地）；公开包内嵌上游共享密钥（已授权、可被反编译提取）；依赖 CVE/SBOM 未评估。

## 7. 既有风险登记（沿用）

> **accepted P1 (bounded)**：WebView 不拦截导航；桥仅 4 个无读取能力回调，伪 param 由 `checkCaptchaValid` 拒绝，无 token/文件外泄面。
