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

**上游访问配置边界：** 公开签名 Release 的 `UPSTREAM_APP_SECRET` / `UPSTREAM_LOCATION_SECRET` 恒为空，不会把原 APK 内嵌的生产共享密钥复制进新 dex；真实短信登录、设备详情/订单/支付宝下单因此在未获授权配置的公开包中会明确显示“未配置”，不会回退到演示数据或伪造成功。只有本地、可丢弃的 debug 构建才允许通过未提交的 Gradle 属性注入你有权使用的测试配置；长期方案应申请独立应用凭据或经授权的服务端代签，不应再分发共享密钥。

**支付验收边界：** 已实现普通支付宝支付与已有免密/代扣签约入口的协议适配、官方 SDK 调用桥和“服务端确认才算成功”的状态机，但本次按用户决定**没有发起真实扣款**，也没有真实账号/真机验证支付宝到账、签约或退款。未知状态会保留为待确认/未知，不会写成成功。

## 版本与可验证身份

- 版本：`0.1.1 (2)`
- release applicationId：`io.github.luotianhao21.pangguai.community`
- 测试变体包名：debug 为 `…community.debug`，staging 为 `…community.debugfallback`（两者都使用调试证书，不会冒充正式升级链）
- Release APK 字节数：`3,255,068`
- Release APK SHA-256：`efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07`
- 签名：APK Signature Scheme v2 + v3，RSA 4096；证书 SHA-256：`52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`
- 公钥证书与机器可读发布记录见 `deploy/signing/release-certificate.json`、`deploy/signing/release-v0.1.1.json`；签名私钥和凭据永不进入仓库，备份位于仓库外仅当前用户可读目录。
- `v0.1.0 (1)` 的 APK（`e53cd024…`）为**已撤回、从未公开发布**的草稿：真机 QA 发现文件夹轻点无响应，已修复并以 `v0.1.1 (2)` 取代；其记录保留在 `deploy/signing/release-v0.1.0.json` 仅作历史，请勿安装。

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

- 已验证：两 APK 哈希与静态取证；Flask 158 条测试（含真实 APK 解析选项）与契约/安全探测；Android 97 条 JVM 单测；Android 模拟器仪器测试验证真实 AndroidKeyStore 会话在 Vault 重建后仍可解密、清除与篡改拒绝；无相机 AVD 上启动、本地文件夹等运行烟测；正式签名包 v2/v3 与哈希核对；真机复验 `v0.1.1` 的文件夹轻点进详情、系统返回回主页、长按编辑仍可用（此前 `v0.1.0` 的文件夹点击无响应已修复）。
- 未实测：无真实胖乖账号/授权上游配置，未做真实短信登录、设备扫码取号、调用、订单与扣款；无实体设备/实体打印机，未做真实相机对焦、支付宝 App 跳转、免密签约与系统安装确认的人工走查；自有通道 TLS 尚未落地。详见 `qa/report.md`、`audit/ui/round2-report.md`、`audit/code/final-report.md` 和最终验收报告。

## 目录

- `app/` Android 客户端；`server/` Flask 服务端
- `design/` 原创 SVG 母版、UI 指南与离屏截图
- `docs/reverse/official|community/` 双 APK 取证；`docs/contracts/` 冻结 API/同步契约
- `qa/` 独立 QA 报告与截图；`audit/ui|code/` 独立审计结论
- `deploy/` systemd、nginx 片段、发布/回滚/签名脚本
- `.github/` 公共 CI 工作流（若启用需配置仓库外 Secrets；绝不提交密钥）

原始工作区 APK、`.work/`、`.tools/`、`server/.venv`、数据库、keystore 和构建输出均由 `.gitignore` 排除。
