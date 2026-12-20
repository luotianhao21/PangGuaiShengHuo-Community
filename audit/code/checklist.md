# 审计检查表 · Round 1（稳定面）

> 与 `round1-report.md` 同一快照（见 `evidence-index.md` §2）。状态口径：
> **PASS** = 独立实测/读码后确认成立；**DEFECT** = 发现问题（括号内为编号）；
> **PARTIAL** = 部分覆盖或有保留；**N/A-终审** = 本轮不审，留给 Android 终态复核。

---

## A. 凭据与隐私（P0 门）

| # | 检查项 | 状态 | 证据 / 判定依据 |
|---|---|---|---|
| A1 | 真实 `appSecret` 明文零命中（仓库/候选/报告/脚本/测试/示例/日志） | **PASS** | 三路扫描；逆向报告统一 `<REDACTED_APP_SECRET>` / `<SECRET>`（`findings.yaml:44,53,61,255`、`fixtures/signing.md:20,30`） |
| A2 | AES / 支付宝私钥、`app_private_key` 明文零命中 | **PASS** | `PRIV_PEM`/`PRIV_PKCS8`/`ALIPAY_PRIVKEY_ASSIGN` 规则命中 0；`.pem/.key/.p12` 文件 0 |
| A3 | 服务器 root / ssh / sudo 口令零命中 | **PASS** | `SSH_PASSWORD_ASSIGN`、`PASSWORD_IN_URL`、`sshpass` 规则命中 0 |
| A4 | 签名私钥与 keystore 口令不入库 | **PASS** | `app/build.gradle.kts:28-36` 全部走 `gradleProperty`/`environmentVariable`；`KEYSTORE_PASS` 6 条命中经逐条核对为 Kotlin 类型标注/变量引用，非字面量 |
| A5 | token / JWT / 云厂商密钥零命中 | **PASS** | `AWS_KEY`/`GH_TOKEN`/`SLACK_TOKEN`/`JWT` 命中 0；`TOKEN_ASSIGN` 2 条为 `ACCESS_TOKEN_OPAQUE`/`REFRESH_TOKEN_OPAQUE` 占位（`openapi.yaml:118,121`、`api-examples.json:19,22`） |
| A6 | 敏感变量名 + 高熵交叉复核 | **PASS** | 149 命中逐条归因：`B64_BLOB` 73 条全为 URL/路径/文件名/哈希；`HEX32` 36 条为 APK/工具链 sha256；`CN_MOBILE` 19 条为 `13800138000`/`13800008021` 合成值 |
| A7 | 测试/示例假密钥不误判为泄漏 | **PASS** | `TEST_ONLY_SECRET_NOT_REAL_…`（`fixtures/signing.md:68,75`）显式合成；`Proof` 常量 `proof-example-0001` |
| A8 | 逆向报告对敏感值打码 | **PASS**（含 P2-6 保留项） | 六类凭据 + `_appid` + `ALI_APP_ID` + 云验证 SDK 凭据全部占位；仅残留 8 字符前缀（见 P2-6） |
| A9 | fixtures 为合成数据 | **PASS** | `qr-samples.txt`/`scan-v2.sample.json`/`request-headers.txt` 均以 `<…>` 占位与示意值构成 |
| A10 | Git 历史泄漏面 | **PASS** | `HEAD` unborn，`git ls-files`=0，无提交历史 |
| A11 | `.work/`、`.tools/`、`server/.venv/` 被忽略 | **PASS** | `git check-ignore -v` 逐项验证 → `.gitignore:2,3`、`server/.gitignore:2` |
| A12 | `.gitignore` 覆盖构建/运行产物 | **PARTIAL（P2-11）** | `**/build/`、`server/var/`、`captures/`、`local.properties` 已覆盖；`.kotlin/` 未覆盖（实测 `.kotlin/sessions/x.bin` → NOT IGNORED），`audit/**` 正确未忽略 |
| A13 | 报告/日志中不回显真实秘密 | **PASS** | 服务端 `errors.py` + `app.py:91-102` 不输出内部值；上游 `msg` 不回显（`upstream.py:321-326`） |
| A14 | 第三方基础设施细节 | **PARTIAL（P2-5）** | 报告保留 `192.168.10.25:8888` 与 `yapi.qiekj.com`（非凭据，建议打码） |

---

## B. 后端实现（安全 + 正确性）

| # | 检查项 | 状态 | 证据 / 判定依据 |
|---|---|---|---|
| B1 | 独立复跑 pytest 基线 | **PASS** | 默认 **148 passed, 1 skipped**；设 `PANGGUAI_REAL_APK` 后 **149 passed**，与 `server/README.md:237-248` 一致 |
| B2 | 令牌只存哈希 | **PASS** | `security.py:39-40,81`；`test_only_hashes_are_stored` |
| B3 | 访问/刷新分离 + 过期判定 | **PASS** | `security.py:152-174`（kind 校验、`expires_at<=now`、设备吊销优先） |
| B4 | 刷新轮换 CAS 防并发双发 | **PASS** | `security.py:199-212` `rotated_at IS NULL` + rowcount 断言 + 失败回滚 |
| B5 | 重放检测 → 整族吊销 | **PASS** | `security.py:187-190`；`test_refresh_reuse_revokes_the_whole_family` |
| B6 | 登出幂等 + 设备吊销 | **PASS** | `security.py:224-232,235-253`；`test_logout_revokes_family_and_is_idempotent` |
| B7 | admin 鉴权常量时间比较、未配置即 503 | **PASS** | `security.py:280-291`（`hmac.compare_digest`；空列表 → `ServiceUnavailable`） |
| B8 | 账号隔离 / 无 IDOR | **PASS** | 全部数据查询带 `user_id`（`sync.py:331,440,454,624`、`me.py:22`）；跨账号用例存在且通过 |
| B9 | 设备维度隔离（`device_key` 不可跨账号碰撞） | **PASS** | 查条件 `Device.user_id == user.id, Device.device_key == …`（`security.py:237`、`api/auth.py:157`） |
| B10 | SQL 注入面 | **PASS** | 无拼接 SQL；仅 `text("SELECT 1")` 常量与 `int()` 收敛的 PRAGMA |
| B11 | 输入边界（长度/正则/控制字符/未知字段/数值范围） | **PASS** | `sync.py:130-199`、`helpers.py:50-80`、`hlc.py:28-51`；`changed=deleted+fields` 互斥校验 |
| B12 | 整批校验后再 apply（写请求原子） | **PASS** | `sync.py:218-282` 先全量解析，再 `apply_push` 落库；`test_batch_is_atomic_on_validation_failure` |
| B13 | 请求体大小前置拒绝 | **PASS** | `helpers.py:26-38`（先看 `content_length` 再读）；`sync.py:697-702` |
| B14 | HLC 字段级 LWW + 确定性 tie-break | **PASS** | `sync.py:359-410`（canonical JSON 比较）；`hlc.compare` 三字段字典序 |
| B15 | 幂等/重复/stale 语义 | **PASS** | `sync.py:416-420`；`test_push_replay_is_idempotent`、`test_stale_same_field_update_is_ignored` |
| B16 | revision 单调分配（并发安全） | **PASS** | `sync.py:288-304` 单条 `UPDATE … RETURNING` 原子递增 |
| B17 | 墓碑同步 + 历史可复活 | **PASS** | `sync.py:388-409`；`test_history_tombstone_can_be_reactivated` |
| B18 | 悬挂 placement 归一（folder 缺失/已删） | **PASS** | `sync.py:431-485`，服务端戳 `floor_wall=行内最大 wall`，保证必胜 |
| B19 | 拉取游标/分页无死循环 | **PASS** | `sync.py:616-644`；`test_pull_pagination_loop` |
| B20 | HLC 时钟偏移防护 | **DEFECT（P2-1）** | `hlc.MAX_WALL` = 2100-01-01，无 `now+skew` 校验 → 未来戳可使字段永久不可写 |
| B21 | 会话/事务边界与异常回滚 | **PASS** | `db.py:85-92`（异常 rollback + close）；`session_scope` 提交/回滚成对 |
| B22 | APK 上传鉴权顺序 | **PASS** | `admin.py:30` 先 `require_admin` 再读 `request.files` |
| B23 | APK 内容校验（非包名信任） | **PASS** | `apk.py:39-101`：ZIP 结构、条目数/解压比、加密位、重复条目、路径逃逸、清单唯一性与大小 |
| B24 | 上传路径/文件名不可控 | **PASS** | `releases.py:144-147` 服务端生成名；`:240-250` 断言 `parent == releases_root` |
| B25 | 版本单调 + 不可变 + 重复拒绝 | **PASS** | `releases.py:220-238`（sha256 唯一、`version_code` 严格增、含已下架） |
| B26 | 落盘原子性与失败清理 | **PASS** | `releases.py:107-141`（mkstemp→fsync→`os.replace`）、`:282-292`（finally 清理） |
| B27 | 下载路径二次校验 + 大小一致性 | **PASS** | `releases.py:414-430` |
| B28 | Range / ETag / HEAD | **PASS**（应用层） | `downloads.py:25-34` + `test_download_full_head_range_and_etag`、`test_wsgi.py::test_download_range_over_tcp`；**代理层未验证**（P2-10） |
| B29 | 下架/恢复语义 | **PASS** | `releases.py:392-411`、`check_update` 过滤 `yanked_at IS NULL`；`test_yank_falls_back_and_restore_recovers` |
| B30 | 上游签名公式与失败闭锁 | **PASS** | `upstream.py:86-104` 拼接式；`:275-282` 缺 secret/version/channel 即 503 且不发请求 |
| B31 | 上游重定向不跟随（防令牌外带） | **PASS** | `upstream.py:155-159` `_NoRedirect`；有对应用例 |
| B32 | 上游响应大小/JSON/信封校验 | **PASS** | `upstream.py:231-262`（64KB 上限、非 JSON → 502、`code != 0` → 401） |
| B33 | 错误体不泄漏内部信息 | **PASS** | `app.py:91-102`；实测 500 → `internal_error` 无堆栈 |
| B34 | 部署配置默认值安全 | **PASS** | `config.py:257`（默认 production）、`:336-337`（生产强制 https 上游）、`:465-477`（releases 不得在 data 内、平台/通道非空） |
| B35 | 健康检查反映真实就绪度 | **DEFECT（P1-2）** | 只 `SELECT 1`；实测空库（无表）仍 `200 / status=ok` |
| B36 | 速率限制 | **DEFECT（P2-8）** | 全仓无 `limit_req`/计数器 |
| B37 | APK 签名证书校验 | **DEFECT（P2-9）** | 仅包名+清单；无证书指纹白名单 |
| B38 | 后台列表分页 | **DEFECT（P2-12）** | `releases.py:367-382` 全量返回 |

---

## C. 部署脚本（只读审查，未执行任何远端写入）

| # | 检查项 | 状态 | 证据 / 判定依据 |
|---|---|---|---|
| C1 | 是否破坏既有服务（nginx） | **PARTIAL（P1-5）** | 只新增 `include`，不动既有 `location`/证书/upstream（`nginx_install_prefix.sh:1-13`，样本文件确认 `location /` 未被改）；**但插入点定位方式在多 server 块下会错配** |
| C2 | nginx 改动前后备份 | **PASS** | `cp -a` 带时间戳（`:43-45`、`nginx_remove_prefix.sh:35-36`），失败时 `cp -a` 还原 |
| C3 | `nginx -t` 门禁 + 失败自动回退 | **PASS**（语法层）/ **PARTIAL**（语义层） | `:76-85`、`:55-63`；语法可测，**语义不可测**（P1-5） |
| C4 | systemd 沙箱与实际写路径一致 | **PASS** | `ProtectSystem=strict`+`ProtectHome=read-only`+`ReadWritePaths=…/shared`；env 把 `DATA_DIR`/`RELEASES_DIR` 指向 `shared/**`（`pangguai.env.example:18-19`），`PYTHONDONTWRITEBYTECODE=1` 避免写 `current/` |
| C5 | 秘密文件权限 | **PASS** | `EnvironmentFile` 0600 要求 + 脚本检查并 warn（`deploy_release.sh:63-64`）；`ensure_dirs` chmod 0750 |
| C6 | 不以 root 运行应用 | **PASS** | `User=pangguai`；`runuser -u pangguai` 执行 pip/迁移 |
| C7 | release 原子切换 | **PASS** | `ln -sfn` → `mv -Tf`（`:156-157`、`rollback:58-59`） |
| C8 | 迁移前数据库备份 | **PASS** | `:82-99`，用 stdlib `sqlite3.backup()`（WAL 安全） |
| C9 | **失败回滚完整性（含 DB）** | **DEFECT（P1-3）** | 回滚只切符号链接；备份存在但**从不自动恢复**；脚本头部宣称“每步都有回滚路径”不成立 |
| C10 | 迁移先于健康门 | **DEFECT（P1-3）** | `:143-151` 在 `:153-160` 之前 → 失败留下“旧代码+新 schema” |
| C11 | 回滚目标不健康时的处理 | **DEFECT（P2-7）** | `rollback_release.sh:70-71` 只 `die`，不切回原 release |
| C12 | 配置语义一致（部署期 vs 运行期） | **DEFECT（P2-4）** | `deploy_release.sh:145` 用 `bash . env`（shell 展开）vs systemd `EnvironmentFile`（字面量） |
| C13 | 验收探针真实覆盖核心接口 | **DEFECT（P1-1）** | `verify_deployment.sh:60` 传 `versionCode`（服务端读 `version_code`）→ 恒 422，且 `:61-64` 把 422 判 PASS |
| C14 | 不安全的下载/远程脚本执行 | **PASS** | 无 `curl | sh`；`toolchain.lock.json` 记录 sha1/sha256；`setup-android-toolchain.ps1` 校验哈希 |
| C15 | “未执行”表述诚实 | **PASS** | `deploy-plan.md:1,38,67` + 三脚本头部 DRAFT；nginx 仅本机 `.work/build/nginx-sim/` 模拟 |
| C16 | 幂等/重复安装 | **PASS** | `:33-41` 已有 include 则退出；`releases` 目录已存在需 `--force` |
| C17 | `--dry-run` 不产生副作用 | **PASS** | 全部变更点均受 `DRY_RUN` 保护 |

---

## D. 契约一致性

| # | 检查项 | 状态 | 证据 / 判定依据 |
|---|---|---|---|
| D1 | OpenAPI 结构合法 | **PASS** | `test_openapi_is_valid`（`openapi_spec_validator`）通过 |
| D2 | 路径集合 = 路由集合 | **PASS** | 13 条路径 vs 13 条规则（`test_openapi_paths_match_flask_routes`）；我另行枚举核对一致 |
| D3 | 方法集合覆盖 | **PASS** | 14 个 operation（含 `HEAD download`）均有 `operationId` |
| D4 | 关键响应字段与实现一致 | **PASS** | 逐端点比对：`auth/exchange|refresh`(7)、`me`(4)、`sync/push`(5)、`sync/pull`(7)、`app/update`(6)、`admin/releases`(2)、`release` 包装 —— 全部与代码 `jsonify` 键一致 |
| D5 | 字段级 schema 自动绑定 | **PARTIAL（P2-2）** | `test_contract.py:77-79` 仅子集断言 + 3 个端点；无 `jsonschema` 响应校验 |
| D6 | `healthz` schema 与实现 | **DEFECT（P2-3）** | schema 含 `config`，实现仅 `?verbose=1` 返回（实测两份键集） |
| D7 | 文档不把未实测说成实测 | **PASS** | 部署文档标注“未执行”；测试数字如实区分 148+1 / 149；上游真实连通性未宣称 |
| D8 | 离线/真实上游差别已披露 | **PASS** | `upstream.py:1-21` 写明“未持久化、密码永不接受、缺 secret 即 fail closed”；`test_upstream.py` 用 mock 但 README 未称端到端 |
| D9 | 错误码契约稳定 | **PASS** | `errors.py` 固定 `{error:{code,message,details?},requestId}`；`test_example_error_shapes_match` |
| D10 | Android DTO 对齐 | **N/A-终审** | 本轮只核后端与文档；客户端 DTO 待终审 |

---

## E. 逆向报告

| # | 检查项 | 状态 | 证据 / 判定依据 |
|---|---|---|---|
| E1 | 敏感值打码（密钥/令牌/手机号/订单号） | **PASS** | 全目录 grep `appSecret=` 仅命中结构描述带占位 |
| E2 | 合成 fixtures | **PASS** | `signing.md` §5 自检向量用 `TEST_ONLY_*`；`qr-samples.txt` 占位化 |
| E3 | 实测与推断分层 | **PASS** | 报告区分【观察】/【推断】，`findings.yaml` 带 `confidence` 语义；`00-summary.md:3` 声明“只读静态分析、未安装运行” |
| E4 | 证据索引可回溯 | **PASS** | `06-evidence-index.md` 给出 `class#method` 与 APK sha256 |
| E5 | 自检声明可验证性 | **PARTIAL（P2-6）** | `06-evidence-index.md:196` 的“grep 命中 0”我复核成立（两前缀仅在该行出现），但保留了真实值前缀 |
| E6 | 第三方内网细节 | **PARTIAL（P2-5）** | 内网 IP + 内部 mock 域名原样保留 |

---

## F. 根配置 / 构建

| # | 检查项 | 状态 | 证据 / 判定依据 |
|---|---|---|---|
| F1 | `settings.gradle.kts` 仓库集中声明 | **PASS** | `FAIL_ON_PROJECT_REPOS` + `pluginManagement` 白名单 |
| F2 | Gradle wrapper 完整 | **PASS** | `gradle-wrapper.jar` + `properties` 存在且随包 |
| F3 | 签名材料不入库 | **PASS** | 见 A4 |
| F4 | release 默认 API 地址可用且安全 | **DEFECT（P1-4）** | `build.gradle.kts:87,102` release 兜底 `http://…`；缺失覆盖参数时**静默降级为明文** |
| F5 | `local.properties` 不入库 | **PASS** | `.gitignore:10` 生效 |
| F6 | README 状态表述 | **PASS** | 根 `README.md` 明确“实施中”“原始 APK 不提交” |
| F7 | 依赖已知风险（CVE） | **N/A-终审** | 本轮无 CVE 数据源，未核；`requirements.txt` 4 项固定版本 |

---

## G. 终审待办（Round 2，Android 冻结后）

| # | 待审项 | 为什么必须终审 |
|---|---|---|
| G1 | 生产入口非 demo、`DemoState` 不参与生产路径 | 需看最终 `PangGuaiApp` 入口与 `AppContainer` 装配 |
| G2 | 扫码真实权限/解码（CameraX + ZXing 实际链路） | 本轮只看到依赖声明 |
| G3 | 本地 DB / Keystore / 日志脱敏 | `SessionVault`、`PgLogger`、Room 实体需终态复核 |
| G4 | outbox / 客户端 HLC | 与服务端 P2-1 是否配套纠偏 |
| G5 | 状态/金额/时间/退款口径 | 只有终态代码能判断是否伪造支付成功 |
| G6 | 支付宝绝不伪造成功 | 同上（`PaymentStateMachine` 终态） |
| G7 | 更新校验（sha256 校验、降级拒绝） | 与服务端 B25/B28 配套 |
| G8 | 网络明文范围 | 复核 P1-4 是否已收口 |
| G9 | 依赖许可与已知风险 | Gradle 依赖树 + 许可证 |
| G10 | 独立运行 Android 单测 / 构建 | 需冻结源码与可用工具链 |
| G11 | UI 高优项是否真实闭合 | 专业视觉由 ui-auditor 负责，我只核“是否真的改了行为” |
