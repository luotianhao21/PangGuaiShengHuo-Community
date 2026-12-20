# 独立代码与安全审计 · 第 1 轮（稳定面）

| 项 | 值 |
|---|---|
| 审计角色 | 独立代码/安全审计师（非实现者，只读产品面） |
| 任务 | task-8（独立代码与安全审计，后端先行、Android 终态复验） |
| 轮次 | **Round 1 / 稳定面**（后端 server/**、docs/contracts/**、docs/reverse/**、deploy/**、根 Gradle/README/.gitignore） |
| 审计时刻 | 2026-12-20 21:31 (+08:00) |
| 被审目录 | `E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community` |
| 版本基线 | **Git 无提交**：`git rev-parse HEAD` → unborn；`git ls-files` = 0；`git ls-files -o --exclude-standard` = **232**（审计开始时 229，审计中 `audit/ui/**` 新增 3 个文件） |
| 快照 | 逐文件 SHA-256 见 `audit/code/evidence-index.md` §2；本报告所有结论绑定该快照 |
| 写区 | 仅 `audit/code/**` 与 `.work/code-auditor/**`；未修改任何产品文件，未提交 Git，未部署，未触碰远程主机 |
| 结论 | **CONDITIONAL**（后端主体可放行；5 项 P1 需修复或由 lead 书面裁决；Android 终审未做） |

> **快照为临时基线**：`audit/ui/**` 在审计过程中新增，Android 侧仍在并行整改。本报告结论只对上述 SHA-256 快照成立；终审需重取快照。

---

## 0. 一句话结论

稳定面**没有**发现真实凭据泄漏、可利用越权、SQL 注入或资金错误；后端设计质量明显高于常见交付水准（令牌只存哈希、刷新 CAS 防重放、上游 fail-closed、APK 不可变与路径收敛、错误体不泄漏内部信息，均经独立复跑与代码互证）。
真正的问题集中在 **“门禁不可靠”**：部署验收探针参数名写错却把错误码当通过，健康检查在数据库缺表时仍报 `ok`，部署脚本宣称“每步都有回滚路径”但数据库不在回滚范围。这些不直接造成线上越权，但会让**错误上线被判定为成功**，因此按 P1 处理。

---

## 1. 定级口径

| 级别 | 含义（本轮执行口径） |
|---|---|
| **P0** | 发布阻断：真实秘密泄漏、可利用越权/资金错误、核心功能不可用、不可回滚 |
| **P1** | 重要安全/正确性缺陷，或明确的验收/交付要求未被满足（含“文档宣称与实测不符”） |
| **P2** | 改进项：加固、健壮性、可维护性、诚实性细化 |
| 判定规则 | 只记录**可复现或可静态证明**的缺陷；纯代码风格不计。推断项显式标注「推断」。 |

---

## 2. P0：**0 条**

稳定面 P0 零命中，依据（均为实测，非自述）：

1. **凭据零命中**：对 232 个跟踪候选文件做「正则 + 熵 + 敏感变量名」三路扫描（`scan_secrets.py`，规则见 `evidence-index.md` §1），
   - `-----BEGIN * PRIVATE KEY-----`：**0**
   - 真实 `appSecret` / AES key / 支付宝私钥明文：**0**
   - `storePassword` / `keyPassword` 字面量：6 条命中，**全部为 Kotlin 类型标注或变量引用**（`app/build.gradle.kts:17,19,33,35,69,71`），非秘密
   - 服务器 root 口令 / `sshpass` / `user:pass@` URL：**0**
   - AWS/GitHub/Slack/JWT 形态令牌：**0**
   - 签名私钥文件（`.jks/.keystore/.p12/.pem/.key`）：**0**（且已被 `.gitignore` 覆盖）
2. **无 Git 历史泄漏面**：仓库 `HEAD` 未诞生，无任何提交 → 不存在“曾提交后删除”的历史泄密路径。这是本轮的一个**加分事实**，但也意味着 `audit/code/**` 将被首次提交，需 lead 决定是否随产品一起入库。
3. **越权不可利用**：所有数据面查询均带 `user_id` 过滤（`sync.py:331,440,454,508,539,624`、`me.py:22`、`security.py:236,142`），跨账号 UUID 分区有测试覆盖（`test_sync.py::test_cross_account_uuid_partition`、`test_auth.py::test_cross_account_tokens_are_isolated`），后台接口先鉴权再读表单（`admin.py:30`）。
4. **无 SQL 注入面**：全仓无字符串拼接 SQL；仅 `health.py:20` 的常量 `text("SELECT 1")` 与 `db.py:34-37` 的 `PRAGMA`（`busy_timeout` 经 `int()` 收敛）。
5. **资金语义未伪造**：服务端不存在“支付成功”写入或金额计算路径；上游非零 `code` 一律拒绝且**不回声 `msg`**（`upstream.py:321-326`）。

---

## 3. P1：5 条

### P1-1 部署验收脚本的“更新接口探测”参数名写错，并把 422 当通过 —— 验收门形同虚设

- **位置**：`deploy/scripts/verify_deployment.sh:59-64`
- **证据（独立实测，非推断）**：
  ```
  URL A（脚本实际用的）：/api/v1/app/update?platform=android&channel=stable&versionCode=0
      -> HTTP 422  validation_failed      （has_latest_key=false）
  URL B（契约定义的名字）：/api/v1/app/update?platform=android&channel=stable&version_code=0
      -> 命中 releases.check_update（本机空库时 500 no such table: releases）
  ```
  服务端读取的是 `version_code`（`server/pangguai_server/api/update_api.py:36`，OpenAPI 同名），脚本却传 `versionCode`，于是**永远走不到真正的更新逻辑**；而 `:61-64` 的 `case` 又显式把 `422` 列入“通过”集合，所以脚本会打印 `[ OK ] app/update reachable (HTTP 422)`。
  复现：`python .work/code-auditor/probe_update_param.py`（输出见 `evidence-index.md` §3.1）。
- **影响**：更新分发是核心功能。该脚本号称“Post-deploy acceptance probe”，实际对更新接口零覆盖，且**给出正面的通过信号**；发布方会据此认为更新链路已验证。
- **修复**：参数改为 `version_code`；把可接受码收紧为 `200`（仅当库中无 release 时断言 `updateAvailable=false`），或显式用真实发布的 `version_code` 断言 `latest` 非空。`422` 应判 FAIL。
- **状态**：待修（本轮只读，未改动）

### P1-2 健康检查不校验 schema，缺表时仍返回 `ok` —— 部署/回滚的 health gate 无法发现迁移失败

- **位置**：`server/pangguai_server/api/health.py:17-33`（只做 `SELECT 1`）；被 `deploy/scripts/deploy_release.sh:163-171`、`deploy/scripts/rollback_release.sh:62-68`、`deploy/scripts/verify_deployment.sh:42-49` 依赖
- **证据（独立实测）**：空库（未执行 alembic，无任何表）场景下：
  ```
  {"healthz_status": 200, "healthz_body_status": "ok", "healthz_db": "ok",
   "app_update_status": 500, "app_update_error": "internal_error"}
  ```
  即 `GET /api/v1/healthz` 报健康，而 `GET /api/v1/app/update?version_code=0` 因 `releases` 表不存在直接 500。
- **影响**：`AUTO_MIGRATE` 默认 0，迁移由部署脚本单独执行。一旦迁移步骤失败、被打断或被 `--skip-*` 绕过，`healthz` 依旧 200 → 部署脚本判定“部署成功”，回滚脚本也判定“回滚后已恢复”，而实际所有业务接口 500。这是本项目**最可能真实发生的上线事故形态**，而现有门禁全部漏检。
- **修复**：`healthz` 增加 schema 探针（如 `SELECT version_num FROM alembic_version`，或对 `releases/users` 做 `SELECT 1 FROM ... LIMIT 1` 并把结果计入 `database` 状态）；`readiness`/`liveness` 分离，部署脚本用 readiness。最低限度：部署与回滚脚本在 healthz 通过后再打一次 `GET /api/v1/me`（无 token 期望 401）与 `GET /api/v1/sync/pull`（期望 401），以证明路由与 ORM 装载正常。
- **状态**：待修

### P1-3 部署脚本“每步都有回滚路径”的宣称不成立：数据库不在回滚范围，且迁移先于健康门

- **位置**：`deploy/scripts/deploy_release.sh:5-6`（宣称）、`:82-99`（备份）、`:143-151`（迁移）、`:153-160`（切换）、`:185-199`（失败回滚）
- **证据（静态，可直读）**：
  - 脚本头部注释写 “every mutating step has a recorded rollback path”。
  - 实际顺序为 **备份 → 迁移 → 切换符号链接 → 重启 → 健康门**；健康门失败时的回滚只做 `ln -sfn $PREV_TARGET` + `systemctl restart`（`:187-190`），**从不恢复 `shared/data/backup/*.sqlite3`**。
  - 因此“新版本迁移成功、健康门失败”会留下：**旧代码 + 新 schema**，脚本却打印 “rolled back to … and healthy again”。
  - `rollback_release.sh` 同样只切符号链接（`:58-60`），无数据库步骤。
- **影响**：当前仅 `0001_initial` 一个迁移，故**现在是潜在**而非已发生的问题；但这是“回滚可靠性”这一明确验收项的结构性缺口，第一次 schema 变更就会变成真实事故（旧代码遇到新列 → 运行期报错；或不可逆迁移 → 数据丢失）。备份存在但与回滚流程未连接，属“有备份、无恢复”。
- **修复**：把迁移移到健康门之后（先切流量的新版本以 `--dry-run`/只读方式验活不现实时，至少把 `db upgrade` 与“可回滚性”绑定），或实现显式两段式：迁移前记录 `alembic current`；回滚时若 `current` 已变，则（a）若迁移声明可逆 → `db downgrade <prev>`，（b）否则自动恢复备份并用 `os.replace` 原子替换数据库文件。并在 `deploy-plan.md` 写明“schema 回滚需人工确认”，不得维持“每步都有回滚路径”的表述。
- **状态**：待修（文档表述亦需同步更正）

### P1-4 生产链路以明文 HTTP 承载 bearer/refresh token 与手机号（跨端，建议按发布阻断处理）

- **位置**：
  - `app/build.gradle.kts:87,102`（debug **与 release** 的 `API_BASE_URL` 默认值均为 `http://124.221.150.117/pangguai-community/`）
  - `app/src/main/res/xml/network_security_config.xml:15-17`（**生产**配置显式对 `124.221.150.117` 放开 cleartext）
  - `deploy/env/pangguai.env.example:26`（`PANGGUAI_PUBLIC_BASE_URL=http://…`）
  - `deploy/nginx/pangguai-community.location.conf:12-15`（成因说明：域名未备案、TLS SNI 被重置）
- **证据（静态，可直读）**：release 的 `usesCleartextTraffic=false`，但 Android 7+ 以 `networkSecurityConfig` 为准，该 domian-config 又把明文打开；因此 release **确实**可通过明文访问，且 `ACCESS/REFRESH` 令牌、`phoneMasked` 均在此通道内传输（`security.py:303-314`、`api/auth.py:91-99`）。
- **影响**：任一被动/中间人位置即可取得长效 refresh token（默认 30 天，`config.py:364-370`）→ 账号接管；手机号属个人信息。项目已诚实披露成因（备案未完成），但当公网发布时，这是**唯一能把“零凭据泄漏”结论推翻的通道**。
- **说明**：本项落在 Android/构建配置，属终审范围；因其为跨端安全主因，**提前登记**。本轮不给 P0，理由：无实际外发样本、未验证发布包是否会用 `-Ppangguai.apiBaseUrl` 覆盖为 HTTPS，且尚未对外分发。
- **修复（按优先级）**：(1) 备案/证书就绪前不对外分发，或 (2) 客户端固定走可信 TLS 反代（可用 IP + 自签固定证书的 `network_security_config` 信任锚点，或 Caddy/nginx 的 IP 证书），(3) 最低限度把 refresh TTL 降到小时级并做设备绑定强校验。无论哪种，`build.gradle.kts` 不应把 `http://` 作为 release 的默认兜底值——应让缺失 `pangguai.apiBaseUrl` 时**构建失败**而非静默回落到明文。
- **状态**：预登记，终审复核并定级

### P1-5 nginx 前缀安装脚本用“文件里最后一个 `}`”定位插入点，且在错误插入时 `nginx -t` 仍会通过

- **位置**：`deploy/scripts/nginx_install_prefix.sh:50-69`（`idx = max(i for i, l in enumerate(text) if l.strip() == "}")`）、`:12` 的宣称“`nginx -t` before every reload, automatic restore”
- **证据（静态 + 本地模拟）**：
  - 现有站点样本 `.work/build/nginx-sim/jmcomic-account.conf` 只有**一个** `server{}`，最后一个 `}` 恰为 server 块闭合（第 57 行），当前目标文件下逻辑成立。
  - 但该判定条件与“单 server 块”强耦合：文件若含 `:80` 与 `:443` 两个 server 块，或结尾有被注释/禁用的块，`max()` 会选中**最后一个**块的闭合括号，`include` 被插入**错误的 server 块**。
  - 由于插入的是合法指令行，`nginx -t` 语法检查**必然通过**，脚本继续 `reload` 并打印 “applied”。VPS 实际站点集合（`love.baqian.space`、`ocs.baqian.space` 等，见该文件头部注释）说明主机确实存在多站点/多块。
- **影响**：`/pangguai-community/` 可能被挂到错误监听器 → 生产入口 404/命中他人站点；而**安装脚本自证成功**。属“静默错配”，比语法错误更难发现。
- **修复**：不要靠花括号计数。改为按锚点插入：定位 `server_name <IP>;` 所在 server 块（解析块范围并校验块内含 `listen 80`），或用 nginx 官方的 `sites-enabled` 独立 server 块/`map` 方案；插入后除 `nginx -t` 外，追加**语义**校验：`curl -H 'Host: <IP>' http://127.0.0.1/pangguai-community/api/v1/healthz` 必须 200，否则自动还原并报错。
- **状态**：待修

---

## 4. P2：10 条（改进项）

| # | 位置 | 问题 | 影响 | 建议 |
|---|---|---|---|---|
| P2-1 | `server/pangguai_server/hlc.py:17`、`sync.py:359-410` | HLC 无时钟偏移上限：`MAX_WALL=2100-01-01` 且接受客户端任意 `wall`，服务端不做 `now + skew` 校验 | 一台时钟错误的设备（或被篡改客户端）写入 `wall≈2100` 后，该字段对**所有**正常设备永久“落败”，后续编辑被判定 `stale` 静默丢弃（`sync.py:417-420`），直到 2100 年 | 拒绝 `wall > now + 24h`（返回 `422 clock_skew` 并附带服务器时间），或存储时对 `wall` 做 server 侧 clamp 并在响应中回传纠偏值 |
| P2-2 | `server/tests/test_contract.py:77-79,94-97` | 契约测试只做**子集**断言（`set(documented) <= set(actual)`），且只验证 3 个示例端点，未按 OpenAPI schema 校验响应 | 文档与实现的**字段级漂移**（改字段名、改类型、少字段）不会被测试发现；`me`/`admin`/`update` 的 schema 完全未绑定 | 引入 `jsonschema` 校验（依赖已在 dev 组）对每个 `200` 响应按 `$ref` 校验；至少覆盖 13 条路由 |
| P2-3 | `server/pangguai_server/api/health.py:26-36` vs `docs/contracts/openapi.yaml`（healthz schema） | 文档 schema 含 `config`，实现只在 `?verbose=1` 时返回 | 契约与实际不一致（弱） | 文档标注 `config` 为“仅 verbose 返回”，或恒返回且把敏感度评估写清 |
| P2-4 | `deploy/scripts/deploy_release.sh:144-147` | 迁移时用 `bash -c 'set -a; . "$1"'` **shell 展开** env 文件，而运行期 systemd `EnvironmentFile` 是**字面量**语义 | `$VAR`、反引号、空格引号在两侧解释不同 → 部署期迁移可能连到与运行期不同的数据库/DATA_DIR | 迁移改用与运行期同源方式取配置（`systemd-run --uid=pangguai --property=EnvironmentFile=…`），或显式解析 `KEY=VALUE` 而不用 `source` |
| P2-5 | `docs/reverse/official/00-summary.md:38`、`01-identity-auth.md:42`、`findings.yaml:25`、`00-summary.md:72` | 逆向报告原样保留第三方厂商的**内网地址** `192.168.10.25:8888` 与内部 mock 主机 `yapi.qiekj.com` | 非凭据，但属他人基础设施细节；报告将进入版本库 | 打码为 `192.168.10.x:8888`、`<internal-mock-host>`；这类值对交付无信息增量 |
| P2-6 | `docs/reverse/official/06-evidence-index.md:196` | 自检行保留了真实敏感值的 **8 字符前缀**（`44efec05…`、`20190412…`） | 32 bit 前缀不可利用，但属部分披露；与“全文打码”的自我表述略有张力 | 改为“两段 Base64 密钥各取前 2 字节做 grep 校验”或直接写“不保留任何真实前缀” |
| P2-7 | `deploy/scripts/rollback_release.sh:70-71` | 回滚目标不健康时只 `die`，不切回原 release | 回滚失败会把服务留在**更差**的状态（原 release 至少曾经健康） | 失败时自动 `ln -sfn $CURRENT_TARGET` 并 restart，再报错 |
| P2-8 | 全部鉴权路由（`api/auth.py:102,183`，`api/admin.py:26`） | 无速率限制/失败计数 | `/auth/exchange` 可被用来放大对上游的调用（成本与封禁风险）；admin token 理论上可离线爆破（实际不可行，hash 存储） | 加 nginx `limit_req`（最小改动、无需改代码）即可闭合 |
| P2-9 | `server/pangguai_server/apk.py`（全文）、`releases.py:182-218` | 只校验 ZIP 结构 + 二进制清单（包名/版本），**不校验签名证书指纹** | 发布信任链完全依赖 admin token + 传输层；一旦 admin token 泄漏或 TLS 缺失（见 P1-4），可发布任意同包名 APK。客户端若只信 `sha256`（来自同一响应）则无独立根 | 记录并校验签名证书 SHA-256（`PANGGUAI_PACKAGE_CERT_SHA256` 白名单），或至少把该限制在 README/契约中明示（不得表述为“APK 已校验真实性”） |
| P2-10 | `deploy/nginx/pangguai-community.location.conf:41-51` | `proxy_force_ranges on` 与 `proxy_buffering off` 组合，叠加 Flask 侧 `send_file(conditional=True)`，Range 由谁处理未端到端验证 | 可能出现“声称支持断点续传、实测返回 200 全量”或 206 边界错误 | 部署后实测 `curl -r 0-99 -o /dev/null -D-` 断言 `206` + `Content-Range`；同时校验 `If-None-Match` 返回 `304` |
| P2-11 | `.gitignore:1-33` | 未覆盖 `.kotlin/`（仅其中 `*.log` 偶然被覆盖），也未覆盖 `*.bak*` | `.kotlin/sessions/*` 等二进制会话文件会被提交（实测 `git check-ignore .kotlin/sessions/x.bin` → NOT IGNORED） | 追加 `.kotlin/` 与 `*.bak.*` |
| P2-12 | `server/pangguai_server/releases.py:367-382` | 后台发布列表无分页，一次返回全部 | 发布数增长后响应膨胀 | 加 `limit/offset`（后台接口，优先级低） |

---

## 5. 已独立复核的“正面结论”（不照抄自述）

| 复核项 | 我的实测/读码结论 | 与交付自述是否一致 |
|---|---|---|
| 后端测试基线 | **148 passed, 1 skipped**（默认）；设 `PANGGUAI_REAL_APK` 指向仓库外官方 APK 后 **149 passed**（本机 29.32s） | **一致**。`server/README.md:36,237-248` 已如实区分两个数字，未夸大 |
| 令牌只存哈希 | `hash_token=sha256`，DB 仅存 `token_hash`（`security.py:39-40,81`），并有 `test_only_hashes_are_stored` | 一致 |
| 刷新轮换防重放 | CAS 更新 `rotated_at IS NULL`（`security.py:199-208`），重放即 `revoke_family`（`:187-190`） | 一致 |
| 上游 fail-closed | 缺 secret/version/channel 直接 503 且不发请求（`upstream.py:275-282`）；忽略重定向（`:155-159`）；非零 code 拒绝且不回显 `msg`（`:321-326`） | 一致 |
| 错误体不泄漏 | 500 统一 `internal server error`（`app.py:91-102`），实测客户端收到 `internal_error` 无堆栈 | 一致 |
| APK 路径收敛 | 最终文件名由服务端生成，写入前断言 `parent == releases_root`（`releases.py:240-250`），下载再验一次（`:414-419`） | 一致 |
| APK 不可变 + 版本单调 | `os.replace` 原子落盘、失败清理、`versionCode` 严格递增（含已下架，`releases.py:228-238`） | 一致 |
| Range/ETag | 委托 `send_file(conditional=True, etag=sha256, last_modified=published_at)`（`downloads.py:25-34`），有 `test_download_full_head_range_and_etag` 与 `test_wsgi.py::test_download_range_over_tcp` | 一致（但见 P2-10 的 nginx 组合风险） |
| 部署脚本“未执行” | `deploy-plan.md:1,38,67` 与三个脚本头部均标注 DRAFT/未执行；nginx 集成仅在本机 `.work/build/nginx-sim/` 模拟 | **诚实**，未把未执行说成实测 |
| 逆向报告脱敏 | `appSecret`/`LOCATION_SECRET`/`ALI_APP_ID`/云验证凭据一律 `<REDACTED_*>`/`<SECRET>` 占位；签名向量用 `TEST_ONLY_SECRET_NOT_REAL_…` 合成值；`fixtures/signing.md:3` 显式声明不含真实密钥 | **一致**，且有两处独立自检说明（`06-evidence-index.md:140-148,196`） |
| `.gitignore` 覆盖 | `.work/`、`.tools/`、`.venv/`、`server/var/`、`**/build/`、`local.properties`、`*.apk/*.jks/*.keystore/*.pem` 均实测生效（`git check-ignore` 逐项验证） | 一致（缺口见 P2-11） |
| 配置默认安全 | `PANGGUAI_ENV` 缺省即 `production`；生产强制上游 https（`config.py:336-337`）；`releases` 不得位于 `data` 内（`:465-469`）；admin 未配置时 503（`security.py:281-284`） | 一致 |

---

## 6. 未覆盖 / 明确排除（诚实披露）

1. **Android 生产面未审**：`app/**` 的扫码权限/解码、Keystore、本地库、outbox/HLC 客户端实现、支付状态机、UI 修复闭合度——按 lead 指令留待终审（本轮仅登记 P1-4 这一跨端配置事实）。
2. **未执行任何远程/写入操作**：未 `ssh`、未 `systemctl`、未跑 `deploy_*.sh`、未 `nginx -s reload`。所有部署结论均为静态审查 + 本机 nginx 样本模拟，**未在生产主机验证**。
3. **真实上游未打通**：`PANGGUAI_UPSTREAM_APP_SECRET` 无真实值，`/auth/exchange` 端到端仅以 `StaticUpstreamVerifier` 与"fail-closed 503"两条路径验证；**签名公式正确性**只有单元测试 `test_official_request_matches_observed_client` 支撑（与本机重算一致，但未对上真实服务端）。
4. **未做模糊测试/渗透**：AXML 解析器（`axml.py`，处理不可信二进制）只做了读码与既有用例核对，未做变异测试。属终审可选项。
5. **`audit/ui/**` 不在我审查范围**（由 ui-auditor 负责），但其文件会进入同一次提交。
6. **依赖漏洞库未联网查询**：`requirements.txt` / `libs.versions.toml` 的已知 CVE 状态未核（本轮环境无 CVE 数据源），属终审项。

---

## 7. 放行意见

| 目标 | 意见 |
|---|---|
| 后端可发布？ | **有条件可发布**：先清 P1-1/P1-2/P1-3（均为脚本/探针改动，风险低、收益高）。P1-5 需在真正执行 nginx 安装前修复。 |
| 稳定面可提交入库？ | **可以**：无秘密、无历史泄漏、`.gitignore` 有效。建议提交前补 P2-11（`.kotlin/`）。 |
| 整体产品可发布？ | **暂不放行**：P1-4（明文承载令牌）+ Android 终审未做。 |
| 总体评级 | **CONDITIONAL（有条件通过）** |

**终审前置条件**（lead 需裁决）：
1. P1-1/P1-2/P1-3 修复后**重跑** `verify_deployment.sh` 语义与 `healthz` 探针（我会复验）；
2. P1-4 给出明确处置：不对外分发 / 上 TLS / 缩短 refresh TTL，三选一；
3. P1-5 修复或在执行前以人工核对替代脚本插入；
4. 提供 Android 冻结快照（含 `versionCode`、构建命令、APK sha256）供终审取哈希。

---

## 8. 快照与可复现入口

- 快照哈希：`audit/code/evidence-index.md` §2（36 个产品文件 + 工具自证 + 计数）
- 扫描器与探针（**随审计入库，可复算**）：`audit/code/tools/{scan_secrets.py, dump_openapi_props.py, probe_update_param.py, probe_health_schema.py}`
- 扫描原始输出：`.work/code-auditor/secrets-committed.json`（`.work/` 被忽略，**不随库提交**；需要时按 `evidence-index.md` §4.2 一条命令重算）
- 全部命令与输出摘录：`audit/code/evidence-index.md` §3
- 复算步骤与已知局限：`audit/code/evidence-index.md` §4、§6
