# PangGuaiShengHuo-Community

“胖乖生活”社区版二次开发：原创 Miuix Compose Android 客户端、Flask 账号同步与安装包更新服务端，以及基于两个公布 APK 的可追溯逆向报告。

> 非官方客户端，与胖乖生活/支付宝官方无隶属关系。本项目不打包原 APK 的反编译源码、第三方素材或内嵌密钥。

## 交付内容

- Android 客户端（`app/`）：Kotlin、Jetpack Compose、Miuix `0.9.5-rc06`，底部“主页 / 历史 / 订单 / 我的”，每行三张卡片、单层文件夹、长按编辑与拖拽排序/归入文件夹、CameraX + ZXing 扫码和相册解码、备注与原名分离、本地优先 Room/outbox 同步、官方支付宝 SDK 支付交接适配、签名校验更新下载。
- Flask 服务端（`server/`）：SQLite WAL + SQLAlchemy/Alembic，胖乖账号会话证明交换、仅存哈希的自有访问/刷新令牌、HLC 字段级 LWW 幂等同步、APK 上传校验/下架回退/Range 下载。
- 逆向取证（`docs/reverse/`）：官方版 `com.qiekj.user 1.152.0` 与社区版 `com.srap.wash 1.2` 的身份、二维码与四类设备分类、设备调用/状态/剩余时间、订单、支付宝普通与免密/代扣链路，逐项标注观察、推断和未知。凭据均打码，报告不包含可直接复用的共享 appSecret。
- 跨端契约（`docs/contracts/`）、部署件（`deploy/`）、独立测试与审计（`qa/`、`audit/`）。

## 重要安全说明（请先读）

**当前自有同步/更新通道是未加密的 HTTP，不是 HTTPS。** 受服务器现有域名备案/云侧 SNI 拦截约束，过渡入口为 `http://124.221.150.117/pangguai-community/`。该链路可能被同网段观察者读取自有 Bearer 令牌、设备标识和同步元数据。已采取的缓解：

1. 只对知情测试用户开放，不把此通道描述为“已加密”或“安全传输”；备案或可用 TLS 入口就绪后应立即切换并收紧 Android 明文配置。
2. 不向自有服务端发送胖乖密码、上游令牌、支付宝凭据或原始手机号；资金交互只走胖乖官方 HTTPS 接口与支付宝 SDK。上游会话由客户端直接取得，服务端仅兑换自有的短期同步会话。
3. 自有 access token 900 秒、refresh token 12 小时且单次使用/轮换，重放会撤销令牌族；部署方应将 `refresh_reused` 作为入侵信号监控。
4. 更新包必须通过包名、版本号、SHA-256、体积和**与已安装应用一致的签名证书**校验，再交系统安装确认；即使更新元数据被篡改，无私钥也无法投递可安装的伪包。
5. 正式签名证书与 APK SHA-256 见下节，请从本仓库/GitHub Release 交叉核对后再安装。

**上游访问配置边界（v0.1.2 起已变化）：** 源码与 Git 文本中的 release 默认**不包含**任何上游密钥——默认构建的 `UPSTREAM_APP_SECRET` / `UPSTREAM_LOCATION_SECRET` 为空，界面明确显示“未配置”，不回退演示数据、不伪造成功。但从 **v0.1.2 起，发布者用仓库外的真实凭据在构建时嵌入**这两项，公开下载的正式 APK 里因此带有可用的上游签名配置；源码仓库本身仍不含值。真实短信登录、设备详情/订单/支付宝下单仍受上游账号与风控约束，未经真实凭据验证；且**公开 APK 可被反编译提取这些值**，详见下一节。长期方案仍应申请社区版独立应用凭据或改由服务端代签。

## 未配置上游密钥：原因与配置

上游（官方胖乖）接口要求每个请求带一对共享密钥的签名，客户端与服务端各持一份：

| 变量 | 用途 | 说明 |
| --- | --- | --- |
| `UPSTREAM_APP_SECRET` | 普通接口 `sign` 签名 | 服务端与客户端都使用 |
| `UPSTREAM_LOCATION_SECRET` | 风控/下单接口 `orderRiskSign` 签名 | **仅 Android 客户端使用**（Flask 服务端不消费该项） |

**为什么默认是“未配置”**：仓库里放明文密钥等于把密钥发给所有 clone 的人；因此源码 release 的默认行为是留空并在界面如实显示“未配置”，而不是伪造数据或降级成功。

**公开 v0.1.2 二进制为什么带配置**：本次发布由发布者（用户本人授权）在**构建时**从仓库外的凭据文件读入并嵌入 `BuildConfig`，源码、`gradle.properties`、CI 配置和提交历史里都没有值。构建开关是显式的：

```bash
# 二者等价；未开启时 release 的 UPSTREAM_* 一律为空
-Ppangguai.embeddedUpstream=true
PANGGUAI_EMBEDDED_UPSTREAM=true
```

开启开关但缺少任一密钥时，**Gradle 配置阶段直接失败**（错误信息不回显值或摘要）。

**自建（你有权使用的凭据）**

```powershell
# 1) 仓库外的凭据文件，仅当前用户可读（示例用占位符，替换成你自己的值）
#    %USERPROFILE%\.config\pangguai\upstream\credentials.env
#    PANGGUAI_UPSTREAM_APP_SECRET=<your-app-secret>
#    PANGGUAI_UPSTREAM_LOCATION_SECRET=<your-location-secret>
icacls "$env:USERPROFILE\.config\pangguai\upstream\credentials.env" /inheritance:r /grant:r "$env:USERNAME:F"

# 2) 加载到当前进程（只读文件，不回显值）并构建签名包
. .\deploy\scripts\upstream-operator-env.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\deploy\scripts\build-release-embedded.ps1
```

**服务端**（`/home/Service/Python/PangGuai/shared/pangguai.env`，0600，属主 `pangguai`）——服务端只做上游会话验证与普通接口签名，**不需要也不消费** `LOCATION_SECRET`（该项只嵌入 Android 包）：

```ini
PANGGUAI_UPSTREAM_MODE=official
PANGGUAI_UPSTREAM_BASE_URL=https://userapi.qiekj.com
PANGGUAI_UPSTREAM_PROFILE_PATH=/user/info
PANGGUAI_UPSTREAM_VERSION=1.152.0
PANGGUAI_UPSTREAM_CHANNEL=android_app
PANGGUAI_UPSTREAM_APP_SECRET=<your-app-secret>
```

改完 `systemctl restart pangguai-community`，再确认 `GET /api/v1/healthz` 为 200；用明显无效的 token 调 `POST /api/v1/auth/exchange`：若返回 `503 upstream_unconfigured` 说明仍未配置，返回 401/4xx 说明配置已生效（不会因此触发短信或订单）。

**绝对不要写进**：源码、`gradle.properties`、CI 工作流、Issue/PR、日志、截图、提交信息、聊天记录。**一旦写入即视为泄露，必须向上游申请轮换**。

> ⚠️ **公开包的真实暴露面**：APK 可以被 `apktool`/`jadx` 解包，也能用 `strings` 直接从 dex 里读出字符串常量——v0.1.2 的公开包既然内嵌了这两项，**任何下载者都能提取它们**。这是本次发布的**已知且被明确接受**的取舍，不是疏漏；不接受该暴露时应改为服务端代签或申请独立应用凭据。

**支付验收边界：** 已实现普通支付宝支付与已有免密/代扣签约入口的协议适配、官方 SDK 调用桥和“服务端确认才算成功”的状态机，但本次按用户决定**没有发起真实扣款**，也没有真实账号/真机验证支付宝到账、签约或退款。未知状态会保留为待确认/未知，不会写成成功。

## 版本与可验证身份

- 版本：`0.1.6 (7)`（发码 hotfix：上游 `code 0 / data: null` 不再被误判为“响应字段缺失”）
- release applicationId：`io.github.luotianhao21.pangguai.community`
- 测试变体包名：debug 为 `…community.debug`，staging 为 `…community.debugfallback`（两者都使用调试证书，不会冒充正式升级链）
- Release APK 字节数：`3,271,470`
- Release APK SHA-256：`26a406dc7ff73ef7af4b7a24f8d3a6353f560c3b82e390233fea28648fe66f70`
- 签名：APK Signature Scheme v2 + v3，RSA 4096；证书 SHA-256：`52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`
- 公钥证书与机器可读发布记录见 `deploy/signing/release-certificate.json`、`deploy/signing/release-v0.1.6.json`；签名私钥和凭据永不进入仓库，备份位于仓库外仅当前用户可读目录。
- 历史：`v0.1.5 (6)` 已被 `v0.1.6 (7)` 取代（`superseded by v0.1.6`：v0.1.5 的验证码链路与滑块均已真实跑通，但发码接口返回 `code 0 / data: null` 时旧 parser 判为“字段缺失”而失败）；`v0.1.4 (5)` 调了登录态接口 `user/smsCode`；`v0.1.3` 及更早亦已取代。历史记录见 `deploy/signing/release-v0.1.5.json` 等，请勿安装旧包。

## 本地构建与测试

Android（Windows PowerShell，工具链全部在忽略目录）：

```powershell
. .\deploy\scripts\android-env.ps1
.\gradlew.bat --no-daemon :app:testDebugUnitTest :app:assembleDebug
```

正式 release 仅有四个 `PANGGUAI_KEYSTORE_*` 配置齐全才可构建；缺任一直接失败，不会回落调试证书。签名接线见 `deploy/signing/README.md`，构建后运行 `deploy/scripts/verify_release_apk.ps1`。

服务端：

```bash
cd server
python3 -m venv .venv && . .venv/bin/activate
pip install -r requirements-dev.txt
pytest -q
ruff check pangguai_server tests
```

部署目标：`/home/Service/Python/PangGuai`，systemd 单元 `pangguai-community.service`，Gunicorn 回环 `127.0.0.1:8790`，由现有 nginx 的 IP:80 独立前缀反代到 `/pangguai-community/`。实际部署/回滚与验收命令见 `deploy/deploy-plan.md`、`deploy/scripts/verify_deployment.sh`。

## 已验证与未验证

- 已验证：两 APK 哈希与静态取证；Flask 158 条测试（含真实 APK 解析选项）与契约/安全探测；**Android 149 条 JVM 单测全绿**（17 个 suite，按 JUnit XML 回读 `tests=149 failures=0 errors=0 skipped=0`，XML 归档于 `qa/evidence/test-results-v0.1.6/`）；Android 模拟器仪器测试验证真实 AndroidKeyStore 会话在 Vault 重建后仍可解密、清除与篡改拒绝；模拟器冷启动、登录页文案断言（`uiautomator dump`）、无相机降级、本地文件夹等运行烟测；正式签名包 v2/v3 与哈希核对；`captcha/isNeedCaptcha` 预检实测 `code 0 / needCaptcha: true`，且 v0.1.5 签名包上**阿里云滑块已真实渲染并被人工成功通过、应用收到 param 并通过 verify**（发码接口随后返回 `code 0 / data: null`，旧 parser 误判，v0.1.6 已修）。
- **v0.1.3 起登录与社区同步解耦**：用户只需登录一次胖乖账号，社区同步在后台自动进行，同步失败只降级为“同步受限”，不再要求先绑定才能使用；冷启动时即使离线也保持已登录态；退出与切号会正确清理会话与在途请求（切号 epoch 递增，旧的在途登录结果不会落到新身份上）。界面文案已移除“登录并绑定/需绑定/绑定胖乖账号”等阻断性表述。
- 未实测：**真实短信登录（无 OTP 无法在自动化环境完成）**、真实设备取号、真实订单与扣款、支付宝到账/签约；实体打印机与真实相机；自有通道 TLS 尚未落地；依赖 CVE/SBOM 未评估。上述结论来自**假上游桩与社区端自动化**对状态机与界面文案的验证，不代表真实上游链路已跑通。详见 `ACCEPTANCE-v0.1.3.md`、`qa/report.md`、`audit/`。

## 目录

- `app/` Android 客户端；`server/` Flask 服务端
- `design/` 原创 SVG 母版、UI 指南与离屏截图
- `docs/reverse/official|community/` 双 APK 取证；`docs/contracts/` 冻结 API/同步契约
- `qa/` 独立 QA 报告与截图；`audit/ui|code/` 独立审计结论
- `deploy/` systemd、nginx 片段、发布/回滚/签名脚本
- `.github/` 公共 CI 工作流（若启用需配置仓库外 Secrets；绝不提交密钥）

原始工作区 APK、`.work/`、`.tools/`、`server/.venv`、数据库、keystore 和构建输出均由 `.gitignore` 排除。
