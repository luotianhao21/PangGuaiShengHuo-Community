# 验收增量 · v0.1.5（versionCode 6）

> 基线：`ACCEPTANCE.md`（v0.1.1）、`ACCEPTANCE-v0.1.2.md`（内嵌上游配置）、`ACCEPTANCE-v0.1.3.md`（登录解耦）、`ACCEPTANCE-v0.1.4.md`（匿名发码修复）。
> 本文件记录 v0.1.5 的**真实发码链路重建**。v0.1.4 已 **superseded by v0.1.5**。

## 1. 根因（v0.1.4 为什么仍然发不出码）

| 观察 | 事实 |
| --- | --- |
| v0.1.4 点“获取验证码”后的上游响应 | `user/smsCode` 返回 **code 2（未登录）** |
| 原因 | `user/smsCode` 是**登录态**接口：未登录时必然被上游拒绝，修好“匿名带 token”也不成立 |
| 官方真实链路（反编译原版确认，并用授权号实测首步） | `captcha/isNeedCaptcha`（预检，返回 `code 0, needCaptcha: true`）→ **阿里云 WebView 验证码**（滑块）→ `checkCaptchaValid` → `common/sms/sendCode/captcha` |

v0.1.4 的修复方向（匿名端点不附加 token）本身没错，但**用错了端点**：真正的匿名链路是 captcha 三步链，而不是 `user/smsCode`。

## 2. v0.1.5 的改动

- 按原版反编译的 HTML/bridge 重建**验证码覆盖层**（WebView），并接入上述三步链。
- UI 文案同步（覆盖层标题/按钮/失败提示），与登录页一致。
- 预检走 `captcha/isNeedCaptcha`，只有返回 `needCaptcha: true` 才拉起覆盖层。

## 3. 已验证 / 未验证（边界清晰）

**已验证（真实网络，授权号，仅首步）**
- `captcha/isNeedCaptcha` 实际调用返回 **`code 0`、`needCaptcha: true`** —— 即“上游要求验证”这一步是真的通了。

**未验证（必须由用户真机完成）**
- 滑块是否真正渲染、能否通过、通过后短信是否真正下发 —— 需要用户在真机上手动完成；自动化不猜、不绕过，也不伪造成功。
- 任何真实短信验证码输入、登录、支付。

## 4. 审计要求登记的风险（accepted P1, bounded）

> **accepted P1 (bounded): WebView 不拦截导航；桥仅 4 个无读取能力回调，伪 param 由 `checkCaptchaValid` 拒绝，无 token/文件外泄面。**

含义：覆盖层 WebView 不拦截页面导航（可离开验证域名），但暴露给页面的桥只有 4 个**不具备读取能力**的回调；伪造的参数会在 `checkCaptchaValid` 处被上游拒绝，因此不存在令牌或本地文件外泄面。该风险由 code-auditor 评估后**有条件接受**，随本次发布登记在案。

## 5. 制品

| 项 | 值 |
| --- | --- |
| 文件 | `dist/PangGuaiShengHuo-Community-v0.1.5.apk` |
| 字节数 | **3,271,464** |
| SHA-256 | `efeeb49c2c11666b096b22bde56f1f12f2927f39fbfe40d6d49d6b59a941c37d` |
| applicationId | `io.github.luotianhao21.pangguai.community`（无后缀） |
| 版本 | versionCode **6** / versionName **0.1.5** |
| 签名证书 SHA-256 | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`（与 0.1.1–0.1.4 同一把） |
| 签名方案 | v2 + v3 |
| 上游配置 | 内嵌（探针只输出布尔） |

## 6. 测试与证据

- **Android JVM 单测 148/0**：17 个 suite，JUnit XML 回读 `tests=148 failures=0 errors=0 skipped=0`；XML 归档 `qa/evidence/test-results-v0.1.5/`。
- `verify_release_apk.ps1` 11 项 PASS；内嵌探针布尔为真；构建后删除 `app/build`；仓库工作区密钥扫描 0 命中（`dist/*.apk` 除外）。
- 模拟器：见第 7 节（结果以实际观察为准）。

## 7. 模拟器观察（v0.1.5）

- 安装：`adb install -r dist/PangGuaiShengHuo-Community-v0.1.5.apk` → **Success**；`dumpsys` 回读 `versionCode=6 / versionName=0.1.5 / minSdk=26 / targetSdk=37`。
- 冷启动：`am force-stop` 后 `am start -W` → `Status: ok`、`LaunchState: COLD`、**TotalTime 719 ms**。
- 我的页（`uiautomator dump`）：`未登录`、`未登录胖乖账号`、`登录胖乖账号`、`同步：未同步`、`设置`、`检查更新`。
- 登录页：`登录胖乖账号`、`手机号 + 短信验证码`、`手机号`、`短信验证码`、`获取验证码`、`登录`、以及“验证码由胖乖官方网关下发，只在本机内存短暂保存；本应用服务端不接收手机号验证码”。
- **本轮未触发预检/覆盖层**：本代理手上没有获授权号码，且按约束不得用任何真实/伪造号码发起真实请求，故**没有点“获取验证码”**，也就无法观察滑块是否拉起。
- 已保存的截图/XML 在 `.work/evidence-v0.1.5/`（不含手机号，未入 git）。
- **未完成项**：`captcha/isNeedCaptcha`（needCaptcha=true）之后的**覆盖层实际渲染 / 滑块通过 / 短信下发**必须由用户真机手动完成；本轮不猜、不绕过、不宣称成功。

## 8. 既有未变限制

- 通道仍为**明文 HTTP**（域名未完成 ICP 备案），TLS 未落地。
- 公开包**内嵌上游共享密钥**（用户明确授权）：任何下载者可用 apktool/jadx/strings 提取。
- 真实设备取号、订单、支付宝到账/签约、实体设备安装、依赖 CVE/SBOM 均未覆盖。
