# 验收增量 · v0.1.6（versionCode 7）

> 基线：`ACCEPTANCE.md`（v0.1.1）、`ACCEPTANCE-v0.1.2.md`、`ACCEPTANCE-v0.1.3.md`、`ACCEPTANCE-v0.1.4.md`、`ACCEPTANCE-v0.1.5.md`。
> 本文件记录 v0.1.6 hotfix。v0.1.5 已 **superseded by v0.1.6**。

## 1. v0.1.5 的真实运行结论（保留实证）

在 **v0.1.5 签名包 + 授权号**上，真机链路已经走到以下程度：

1. `captcha/isNeedCaptcha` 预检返回 `code 0`、`needCaptcha: true`；
2. **阿里云验证码 WebView 覆盖层真实渲染**，人工完成滑块并成功通过；
3. 应用收到 `param` 并通过上游 `checkCaptchaValid` 校验；
4. 调用发码接口 —— 上游返回 **`code 0`、`data: null`**。

也就是说：**验证码链路本身是通的**，卡在最后一步的解析。

## 2. v0.1.6 改了什么（最小改动）

| 项 | 内容 |
| --- | --- |
| 文件 | `OfficialHttpGateway.sendLoginSmsCode` |
| 改动 | 成功判据由「解析 `data` 字段」改为 `{ _ -> true }`（在 **`code 0` 前提下**即视为成功） |
| 原因 | 发码接口成功时 `data` 就是 `null`，旧 parser 把“字段缺失”当成错误 |
| 测试 | 新增对应用例；总 **149 / 0**（17 suites） |

> 该改动只放宽“成功响应体形状”，**不放宽错误码判定**：非 0 code 仍按失败处理。

## 3. 制品

| 项 | 值 |
| --- | --- |
| 文件 | `dist/PangGuaiShengHuo-Community-v0.1.6.apk` |
| 字节数 | **3,271,470** |
| SHA-256 | `26a406dc7ff73ef7af4b7a24f8d3a6353f560c3b82e390233fea28648fe66f70` |
| applicationId | `io.github.luotianhao21.pangguai.community`（无后缀） |
| 版本 | versionCode **7** / versionName **0.1.6** |
| 签名证书 SHA-256 | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`（与 0.1.1–0.1.5 同一把） |
| 签名方案 | v2 + v3 |
| 上游配置 | 内嵌（探针只输出布尔） |

## 4. 测试与证据

- **Android JVM 单测 149/0**：17 个 suite，JUnit XML 回读 `tests=149 failures=0 errors=0 skipped=0`；归档 `qa/evidence/test-results-v0.1.6/`。
- `verify_release_apk.ps1` 11 项 PASS；内嵌探针布尔为真；构建后删除 `app/build`；仓库工作区密钥扫描 0 命中（`dist/*.apk` 除外）。

## 5. 边界（不得夸大）

- **真实短信是否到达手机、能否用它完成登录，仍未验证** —— 本轮只把“发码请求被正确判定为成功”这一步修好。
- 滑块交互由人工在真机上完成（不是自动化绕过），未做任何验证码猜测或跳过。
- 通道仍为明文 HTTP（TLS 未落地）；公开包内嵌上游共享密钥（用户明确授权，可被反编译提取）。
- 真实设备取号、订单、支付/退款、实体设备安装、依赖 CVE/SBOM 均未覆盖。

## 6. 既有风险登记（沿用）

> **accepted P1 (bounded)**：WebView 不拦截导航；桥仅 4 个无读取能力回调，伪 param 由 `checkCaptchaValid` 拒绝，无 token/文件外泄面。
