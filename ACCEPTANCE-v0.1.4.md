# 验收增量 · v0.1.4（versionCode 5）

> 基线：`ACCEPTANCE.md`（v0.1.1 矩阵）、`ACCEPTANCE-v0.1.2.md`（内嵌上游配置）、`ACCEPTANCE-v0.1.3.md`（登录解耦）。
> 本文件记录 v0.1.4 的**发码误拦修复**与最终制品事实。v0.1.3 已 **superseded by v0.1.4**。

## 1. 根因 → 修复

| 现象（v0.1.3 用户实测） | 根因 | v0.1.4 的修复 |
| --- | --- | --- |
| 点“获取验证码”立刻弹「尚未登录胖乖账号」 | 真实 HTTP 网关把**匿名**发码端点 `sendSmsCode` 也走了受保护的 `tokenProvider`，本地检查先行拒绝，**请求根本没有发出** | `OfficialHttpGateway.smsCode` 显式传 `tokenOverride=""`（匿名）；`call` 仅当 token 非空才追加 form `token` 字段 |

配套：新增「真实网关 + OkHttp 终止拦截器」5 条测试，覆盖匿名发码不附加 token、受保护调用必须携带 token 两条路径。

> **未宣称**：真实短信是否到达、上游业务返回是否成功，**必须由用户用真机实际点发码验证**；本轮只证明「请求已按匿名形式发出且签名正确」这一层。

## 2. 制品

| 项 | 值 |
| --- | --- |
| 文件 | `dist/PangGuaiShengHuo-Community-v0.1.4.apk` |
| 字节数 | **3,271,450** |
| SHA-256 | `47c25ab85feef5a704d445ffd5f17aeb950a9ebdde06854aa46899805c3d5a54` |
| applicationId | `io.github.luotianhao21.pangguai.community`（无后缀） |
| 版本 | versionCode **5** / versionName **0.1.4** |
| 签名证书 SHA-256 | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`（与 0.1.1–0.1.3 同一把） |
| 签名方案 | v2 + v3 |
| 上游配置 | 内嵌（`PANGGUAI_EMBEDDED_UPSTREAM=true`；探针只输出布尔） |

## 3. 已验证

- **Android JVM 单测 127/0**：15 个 suite，JUnit XML 回读 `tests=127 failures=0 errors=0 skipped=0`；XML 归档 `qa/evidence/test-results-v0.1.4/`（15 个文件，随仓库提交）。
- 构建开关三态：默认空 / 开开关缺密钥失败 / 开开关注入成功。
- `verify_release_apk.ps1` 11 项 PASS：包名、无 `.debug` 后缀、code 5、0.1.4、v2+v3、签名者=正式证书（非 Android Debug）、DN、无 `debug-fallback`。
- 内嵌探针：两项密钥均存在于 `classes*.dex`，`UPSTREAM_CREDENTIAL_MODE=embedded`（只输出布尔）。
- 构建后删除整个 `app/build`；仓库工作区 **57,630 个文件扫描，真实密钥命中 0**（排除 `dist/*.apk` 公开包与仓库外原始 APK）。

## 4. 模拟器

见第 5 节记录（安装最终包、`dumpsys` 版本确认、冷启动）；**未输入手机号、未点获取验证码、未发短信、未登录、未支付**。

## 5. 证据

| 证据 | 位置 |
| --- | --- |
| 单测 XML（15 个） | `qa/evidence/test-results-v0.1.4/` |
| v0.1.3 模拟器截图/XML | `qa/evidence/emulator-v0.1.3/`（历史，仍有效） |
| v0.1.4 模拟器记录 | 见下方“模拟器实测”小节 |
| 发布记录 | `deploy/signing/release-v0.1.4.json` |

### 模拟器实测（v0.1.4）

- 设备：AVD `pangguai-qa`（Android 15 / x86_64 / WHPX），`emulator-5580`，`sys.boot_completed=1`。
- 安装：`adb install -r dist/PangGuaiShengHuo-Community-v0.1.4.apk` → **Success**；`dumpsys package` 回读 `versionCode=5`、`versionName=0.1.4`、`minSdk=26`、`targetSdk=37`。
- 冷启动：`am force-stop` 后 `am start -W` → `Status: ok`、`LaunchState: COLD`、**TotalTime 814 ms**；`topResumedActivity` = `…/.MainActivity`；`logcat -b crash` 无 FATAL。
- 首屏文案（`uiautomator dump`）：`胖乖生活` / `社区版 · 未登录账号` / `未同步` / `暂无在线设备` / `还没有设备` / `主页 历史 订单 我的` —— **无“绑定”类文案、无“未配置上游访问密钥”告警**。
- 证据：`qa/evidence/emulator-v0.1.4/`（`home.png` 267,230 B，SHA-256 前 16 位 `AC471BDE5D23820C`；`ui-home.xml` 15,643 B）。
- **未做的事**：未输入手机号、未点“获取验证码”、未发短信、未登录、未支付。模拟器已 `adb emu kill` 释放。

## 6. 未验证（诚实边界）

- **真实短信发送与上游业务响应**：需要用户用真机实际点“获取验证码”验证；自动化只证明了请求以匿名形式发出且签名正确。
- 真实设备取号、订单、支付与到账：未触发。
- 实体设备安装：由 QA/用户负责。
- 通道明文 HTTP（TLS 未落地）；依赖 CVE/SBOM 未评估。
- 公开包内嵌上游密钥 → 任何下载者可反编译提取（用户已明确授权并知悉）。
