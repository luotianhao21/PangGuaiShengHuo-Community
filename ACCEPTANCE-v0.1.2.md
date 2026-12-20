# 验收增量 · v0.1.2（versionCode 3）

> 本文件只记录 v0.1.2 相对 [`ACCEPTANCE.md`](ACCEPTANCE.md)（v0.1.1 基线）的**变化**。
> 基线仍有效：v0.1.1 的实测矩阵、审计结论与未验证项继续适用；v0.1.1 已 **superseded by v0.1.2**。

## 1. 本版变化

| 项 | v0.1.1 (2) | v0.1.2 (3) |
|---|---|---|
| 上游签名配置 | 未嵌入（公开包显示“未配置”） | **公开包内嵌**（发布者授权，构建时从仓库外凭据读入） |
| applicationId | 不变 | 不变（无后缀） |
| 签名证书 | `52:F5:…:DA` | **同一把**，升级链不断 |
| 字节 / SHA-256 | 3,255,068 / `efd976dd…` | **3,255,064 / `f56a42618646381b72b2215310a69262211aa29e0ae502418383c54d8ff8fe2d`** |
| 版本 | 0.1.1 (2) | **0.1.2 (3)** |

## 2. 构建开关的行为（已实测）

| 场景 | 命令 | 结果 |
|---|---|---|
| 默认（不开开关） | `gradle :app:assembleRelease` | `UPSTREAM_APP_SECRET=""`、`UPSTREAM_LOCATION_SECRET=""`、`UPSTREAM_CREDENTIAL_MODE="unavailable"`，界面显示“未配置” |
| 开开关但缺密钥 | `-Ppangguai.embeddedUpstream=true` 且无环境变量 | **配置阶段失败**，错误信息点名缺失的键，不回显值或摘要 |
| 开开关且密钥齐全 | 两个脚本同进程加载 | 构建成功，`UPSTREAM_CREDENTIAL_MODE="embedded"` |

## 3. 制品验证

- `verify_release_apk.ps1` → **PASS（11/11）**：包名、无 `.debug` 后缀、versionCode 3、versionName 0.1.2、`apksigner verify` 退出 0、v2+v3、签名者=正式证书（非 Android Debug）、DN 含 `PangGuai Community`、dex 内无 `debug-fallback`。
- **内嵌探针**：从仓库外凭据文件读入到内存，对 `classes*.dex` 做子串匹配，只输出布尔值 —— `app_secret_embedded=true`、`location_secret_embedded=true`、`credential_mode_marker_present=true`。未输出任何密钥或摘要。

## 4. 卫生（密钥不落仓库）

- 构建完成后**删除整个 `app/build`**（dex/intermediates/kotlin/tmp 一并移除），仓库内不再有构建中间物。
- 全仓扫描 57,928 个文件：**已跟踪文件 0 命中**；命中的 8 个文件全部位于 `.work/re/**`（原始官方 APK 的逆向取证产物，`gitignored`，不属于提交内容）。
- `dist/PangGuaiShengHuo-Community-v0.1.2.apk` 是**唯一**允许携带密钥的产物（用户明确授权的公开分发物）。

## 5. 服务端配置

- `shared/pangguai.env` 已加入 `PANGGUAI_UPSTREAM_MODE=official`、`BASE_URL`、`PROFILE_PATH`、`VERSION=1.152.0`、`CHANNEL=android_app`、`APP_SECRET`、`LOCATION_SECRET`；权限仍为 `0600 pangguai:pangguai`，改动前已备份为 `pangguai.env.bak.<时间戳>`。
- 重启后 `systemctl is-active` = active，`GET /api/v1/healthz` = 200。
- `POST /api/v1/auth/exchange` 用明显无效 token 探测：由 **503 upstream_unconfigured** 变为 **401**，即配置生效且未触发短信/订单。**未使用真实账号或真实验证码。**

## 6. 公开暴露（已知并接受）

v0.1.2 的公开 APK 内嵌上游签名配置，**任何下载者都可用 apktool/jadx/strings 提取**。这是仓库所有人明确授权的取舍，不是缺陷；README 的“未配置上游密钥：原因与配置”一节对此有醒目提示。

## 7. 仍未验证

- 真实短信登录、设备取号、订单、支付宝下单与扣款（无授权账号，未触发）。
- 实体设备安装 v0.1.2（由 QA 负责），本 agent 只在构建与静态/探针层面验证。
- TLS/HTTPS 通道未落地；依赖 CVE/SBOM 未评估。
