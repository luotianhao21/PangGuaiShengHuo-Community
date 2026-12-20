# 最终验收报告 · 胖乖生活社区版 v0.1.1

> **历史文档**：本报告对应 `v0.1.1 (2)`，已被 **`v0.1.2 (3)` superseded**（新版内嵌上游签名配置）。增量与差异见 [`ACCEPTANCE-v0.1.2.md`](ACCEPTANCE-v0.1.2.md)；下文保留原样作为该版本的验收记录。

| 项 | 值 |
|---|---|
| 版本 | **0.1.1**（versionCode **2**） |
| 验收日期 | 2026-12-20（Asia/Shanghai） |
| 结论 | **通过，已发布**：GitHub 公开 Release + 服务端 `124.221.150.117` 上线，公网实测全部符合预期 |
| 制品 | `PangGuaiShengHuo-Community-v0.1.1.apk`，3,255,068 B，`sha256 efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07` |

---

## 一、结论与交付地址

| 交付物 | 地址 / 位置 |
|---|---|
| 源码仓库（公开） | https://github.com/luotianhao21/PangGuaiShengHuo-Community |
| 发布 tag | `v0.1.1` → commit `7d3627a`（历史 tag `v0.1.0` → `3217432` 保留未改写） |
| GitHub Release | https://github.com/luotianhao21/PangGuaiShengHuo-Community/releases/tag/v0.1.1 |
| Release 资产 | `PangGuaiShengHuo-Community-v0.1.1.apk`（GitHub 自算 digest `sha256:efd976dd…32b07`，与本地一致） |
| 服务端代码 | `/home/Service/Python/PangGuai`（`current → shared/releases/0.1.1`，`venv/`，`shared/pangguai.env` 0600） |
| systemd 单元 | `pangguai-community.service`（**enabled + active**），Gunicorn `127.0.0.1:8790`，`wsgi:app` |
| 对外入口 | `http://124.221.150.117/pangguai-community/`（nginx 现有 IP:80 站点内加一条独立前缀 location） |
| 部署与验收记录 | `deploy/verification/server-deploy-2026-12-20.md` |

---

## 二、制品身份

| 项 | 值 |
|---|---|
| applicationId | `io.github.luotianhao21.pangguai.community`（release 无后缀） |
| versionName / versionCode | `0.1.1` / `2` |
| 字节数 | **3,255,068** |
| APK SHA-256 | `efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07` |
| 签名证书 SHA-256 | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA` |
| 证书主体 | `CN=PangGuai Community, OU=Release Engineering, O=PangGuaiShengHuo-Community, L=Beijing, ST=Beijing, C=CN`（RSA 4096，自签，10000 天） |
| 签名方案 | **v2 + v3 均验证通过**（`apksigner verify --print-certs`），签名者非 `CN=Android Debug` |
| 机器可读记录 | `deploy/signing/release-v0.1.1.json`、`deploy/signing/release-certificate.json` |
| 出包约束 | release 变体缺任一 `PANGGUAI_KEYSTORE_*` 配置即构建失败；`debug`/`debugfallback` 变体分别带 `.debug`/`.debugfallback` 后缀，结构上杜绝误分发 |

---

## 三、实测矩阵

### 3.1 客户端

| 项目 | 结果 |
|---|---|
| 两 APK 哈希逆向核对 | release `efd976dd…32b07`（3,255,068 B）；debug `440b7fc5658e25ef23b7d65c77a2ffef80b9b68c202872e02165aeab6fe59727`（23,684,911 B） |
| Android JVM 单测 | **97 条全绿** |
| 仪器测试 | 连续 **3×3/3 通过**（含真实 AndroidKeyStore：Vault 重建后可解密、清除与篡改被拒绝） |
| QA 实机（物理设备） | 首页渲染、四 Tab 切换、建立文件夹、**轻点文件夹进入详情**、系统返回回主页、长按编辑、无相机设备降级路径、Keystore 恢复 |
| 模拟器（本仓库工具链） | Android 15 / x86_64 / WHPX 硬件加速，冷启动 43.8–68.5 s，安装启动到前台、截图、无 FATAL |

### 3.2 后端

| 项目 | 结果 |
|---|---|
| 测试 | **Flask 158 条**（含真实 APK 解析选项）与契约/安全探测通过 |
| 部署 | alembic `upgraded to head`；`healthz` 报告 `database=ok`、`schema=ok` |
| 发布登记 | release CLI：`id=1 android/stable 0.1.1(2) size=3255068 sha256=efd976dd…` |

### 3.3 公网实测（真实公网入口，非仅回环）

| 检查 | 结果 |
|---|---|
| `GET /pangguai-community/api/v1/healthz` | **200**，`{"database":"ok","schema":"ok","status":"ok"}` |
| `POST /api/v1/auth/exchange`（未配上游密钥） | **503** `upstream_unconfigured`（fail closed，不伪造成功） |
| `GET /api/v1/app/update?...&version_code=0` | 200，`updateAvailable=true`，`latest.versionCode=2`，`downloadUrl=http://124.221.150.117/pangguai-community/api/v1/releases/1/download` |
| `GET /api/v1/app/update?...&version_code=2` | 200，`updateAvailable=false`，`latest=null` |
| 下载 `GET` | 200，`Content-Length: 3255068`，sha256 `efd976dd…32b07` |
| 下载 `HEAD` | 200，`ETag="efd976dd…32b07"` |
| 下载 `Range: bytes=0-1023` | **206**，`Content-Length: 1024`，`Content-Range: bytes 0-1023/3255068` |
| GitHub 匿名下载 | 200，3,255,068 B，sha256 与本地完全一致 |
| `systemctl restart` 后 | active + enabled，healthz 复测 200 |
| 旧站点回归 | `Host: 124.221.150.117` 下 `/health` 200、`/` 200；`127.0.0.1:8089` 200（未破坏既有 jmcomic/lsky/docsync 服务） |

### 3.4 审计

| 项目 | 结果 |
|---|---|
| 独立 UI 审计第二轮 | **PASS**（`audit/ui/round2-report.md`） |
| 独立代码审计最终轮（R4 增量） | **PASS，同意发布**（`audit/code/final-report.md`） |
| 边界说明 | 审计为**静态代码 + 动态探测 + 模拟器/测试夹具**层面的结论，不等于真机全链路、真实上游或支付链路的验证 |

### 3.5 回滚演练

- `rollback_release.sh --dry-run` 正确报告 current/target；
- 部署探针版本 `0.1.1-drill` → 成功切换；
- `rollback_release.sh --version 0.1.1` → **rollback ready（healthz 200、/me 401、/sync/pull 401）**；
- 清理探针目录，`current` 指回 `0.1.1`，healthz 复测 200；
- 服务器改动前完整备份：`/root/pangguai-backup-20261220222651`（nginx 配置全量 + snippets + 原 nginx 站点文件 sha256 校验）。
- 撤销路径：`nginx_remove_prefix.sh --purge-snippet`（还原 nginx）+ `systemctl disable --now pangguai-community`（停服）。

---

## 四、版本历史与撤回记录（如实）

1. **v0.1.0（versionCode 1）**：签名包构建完成（`e53cd024…`，3,255,081 B），**在对外发布前**由 QA 真机发现 P1——文件夹轻点无响应（`PangGuaiViewModel.openFolder` 未更新 route）。
2. **处置**：该 Release 被改为草稿、删除资产、随后删除；**从未公开发布，也没有登记到服务端**。`v0.1.0` 仅作为历史 tag 保留（指向旧提交 `3217432`），tag 未改写。记录文件 `deploy/signing/release-v0.1.0.json` 标注 `withdrawn-unpublished`，避免与正式包混淆。
3. **v0.1.1（versionCode 2）**：修复 `openFolder` 路由更新；真机复验轻点进入对应 FolderScreen、系统返回回主页、长按编辑仍可用；JVM 单测由 91 增至 97；重新用**同一把**正式 keystore 签名并全量复验后发布。
4. **部署期发现的真实缺陷**：`deploy_release.sh` 的迁移步骤未在 release 目录下执行 `python -m pangguai_server`，首次部署失败并**自动走完首次部署回滚**（停单元、删 `current`、保留 release，不半启用）。修复（`cd` 到 release 目录）后重新部署成功，修复已入库（`4a69a46`）。

---

## 五、安全与残余风险

**已实施**

- 自有 access token 900 秒、refresh token 12 小时且单次使用/轮换（重放撤销令牌族）；令牌只存哈希、绑定设备。
- 服务端仅存同步元数据；手机号掩码返回、不落库不写日志；健康检查不回显含凭据配置。
- 上游校验缺配置即 **503 fail closed**，不降级、不伪造成功。
- 更新链路：下载后校验 `size` + `sha256`，并校验包名、`archiveVersionCode >= installed`、**签名证书集合与已装签名求交非空**，任一步失败即删除临时文件。
- 发布构建强制显式 keystore；签名私钥与凭据永不进入仓库（仓库外 + owner-only ACL）；本报告及仓库内无任何凭据。

**残余风险（已知，接受前提是"知情内测"）**

1. **通道为明文 HTTP**：域名未完成 ICP 备案，云侧对 Host/SNI 拦截，TLS 尚未落地。链路上的观察者可读取 Bearer 令牌与同步元数据；缓解是把令牌窗口压到分钟级并绑定设备，但**无法消除**。彻底修复只有 TLS。
2. **Release 包不含上游共享密钥**：真实短信登录、设备取号、订单、支付宝下单在公开包中会显示"未配置"，这是设计选择（不复制原 APK 内嵌生产密钥），不是缺陷。
3. **支付**：实现了普通支付宝支付与免密/代扣签约的协议适配与"服务端确认才算成功"状态机，但**未发起真实扣款**，支付宝 App 跳转、签约、退款、到账均未经真机验证。
4. **未做真实上游联调**：无授权账号，未跑通端到端登录→设备→订单。
5. **硬件相关未验证**：实体打印机、真实相机对焦（模拟器无相机）。
6. **依赖 CVE 状态 unknown**：未执行 SBOM/CVE 扫描，依赖版本以锁定文件为准，未做漏洞面评估。

---

## 六、复现命令与证据路径

```powershell
# 1) 构建工具链（仓库内，哈希锁定）
. .\deploy\scripts\android-env.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File .\deploy\scripts\setup-android-toolchain.ps1 -VerifyOnly

# 2) 正式签名构建（凭据在仓库外，经环境变量注入）
. .\deploy\scripts\release-signing-env.ps1
.\gradlew.bat --no-daemon :app:assembleRelease

# 3) 出包验收（包名/版本/证书指纹/v2+v3/无 debug-fallback）
powershell -NoProfile -ExecutionPolicy Bypass -File .\deploy\scripts\verify_release_apk.ps1 `
  -Apk .\app\build\outputs\apk\release\app-release.apk

# 4) 服务端测试
cd server; python -m pytest -q

# 5) 部署（服务端，需已审脚本与 env）
bash deploy/scripts/deploy_release.sh --tarball <tar.gz> --version 0.1.1
bash deploy/scripts/nginx_install_prefix.sh
bash deploy/scripts/verify_deployment.sh
```

**证据索引**

| 证据 | 路径 |
|---|---|
| 服务器部署与验收记录 | `deploy/verification/server-deploy-2026-12-20.md` |
| 发布记录（机器可读） | `deploy/signing/release-v0.1.1.json`、`release-v0.1.0.json`（撤回）、`release-certificate.json` |
| 独立审计 | `audit/ui/round2-report.md`、`audit/code/final-report.md` |
| QA 报告与截图 | `qa/report.md`、`qa/evidence/` |
| 部署/回滚脚本与本地证明 | `deploy/scripts/`（含 `.work/build/deploy-sim/static_proof.sh`、`.work/build/nginx-sim/test_insertion.py`，`.work` 不入库） |
| 模拟器可行性 | `deploy/emulator-feasibility.md` |

---

## 七、明确未验证（不夸大）

- 真机（arm64 物理设备）安装与冷启动由 QA 完成；**本报告的自动化部分未在物理设备上执行**。
- 无真实胖乖账号/授权上游配置 → 短信登录、设备扫码取号、订单、调用链均未端到端验证。
- 支付链路（含免密签约、支付宝 App 往返、到账与退款）未真机验证，**未发生任何真实扣款**。
- 实体设备（打印机、摄像头）相关功能未验证；模拟器无相机，相关路径仅验证降级分支。
- TLS/HTTPS 通道未落地；Android 明文白名单仍包含过渡 IP。
- 依赖 CVE / SBOM 未评估（unknown，非"已安全"）。
- 服务器备份目录与回滚路径已就绪，但**未做第二次生产级故障注入**（仅在部署期由真实失败的首次部署验证过一次自动回滚）。
