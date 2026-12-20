# 独立代码与安全审计 · 终审报告（Android 候选 + 后端/部署修复复核）

| 项 | 值 |
|---|---|
| 审计角色 | 独立代码/安全审计师（非实现者；产品面只读，写域仅 `audit/code/**`） |
| 轮次 | **Round 2 / 终审**（承接 `round1-report.md`；Round 1 结论对本轮 Android 部分不适用） |
| 审计时刻 | 2026-12-20 21:42–22:05 (+08:00) |
| 被审仓 | `E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community` |
| 版本基线 | Git 仍无提交（`git ls-files`=0，`ls-files -o`=251）→ 以 §1 哈希为唯一基线 |

## 0. 结论

**仍需阻断（NO-GO）。** 但阻断原因**不是**普遍性的质量问题——稳定面质量确实高，后端与部署的 5 项 P1 我逐条独立复验**全部真闭合**，Android 的支付状态机、更新校验链、Keystore 抽象、账号隔离、生产入口都经得起追问。

阻断来自 3 个具体、可消除的闸门（§4）：

| 闸门 | 性质 | 判定 |
|---|---|---|
| **G1 候选包用的是 Android Debug 证书** | 制品身份 | 实测 `CN=Android Debug`；且会**双向锁死升级路径**（见 P0-1） |
| **G2 Keystore 取键方式疑为不可用** | 核心可用性（静态推断，未真机反证） | `getEncoded()` 对 AndroidKeyStore 键返回 null（P0-2） |
| **G3 生产明文 HTTP 承载账号令牌** | 传输机密性 | 制品内实测命中 `124.221.150.117` + NSC 放行（P1-4，沿用 Round 1） |

外加 2 项出包前应修（P1）：客户端对新增 `422 clock_skew` **零处理**（会造成 outbox 永久卡死），以及上游签名密钥被设计成必须编进 APK。

**签"可发布"需要**：G1 出正式签名包并复验证书指纹 → G2 真机实测登录/冷启动/更新安装 → G3 由 lead 裁决（§5 给最小残余风险与接受条件）→ P1-a 修客户端 clock_skew 处理 → 重取包哈希由我复验。

---

## 1. 快照（我亲自回读，非采信转述）

### 1.1 制品

| 制品 | 字节 | SHA-256（我独立计算，与 lead 转述逐位一致） |
|---|---|---|
| debug APK | 23,667,536 | `fbb30046aa45b532b33e84208d8dce1320d57aa0c612d36525eff833daf9d390` |
| release 候选 | 3,215,446 | `1db0ee2c35030c76deb666c4deffe65271a98906cdd1de9948a7ca5e12385ec9` |

### 1.2 `apksigner verify --print-certs`（build-tools 37.0.0）

```
release : Verifies; v2=true (v1/v3/v3.1=false); signers=1
          DN: C=US, O=Android, CN=Android Debug
          cert SHA-256: 302bff4c6660930a025a1864c6616d6f9f0edd45ad8bc7f6f0d02442499a6fcd
debug   : 同一证书（同一签名者）
```

### 1.3 `aapt2 dump badging/xmltree`（release 成品）

- `package=io.github.luotianhao21.pangguai.community` `versionCode=1` `versionName=0.1.0`（**无 `.debug` 后缀**）·`minSdk=26` `targetSdk=37`
- `allowBackup=false` · `usesCleartextTraffic=false` · `networkSecurityConfig=@0x7f0f0003 → xml/network_security_config`（**资源存在且被引用**）
- 权限：`INTERNET`、`ACCESS_NETWORK_STATE`、`CAMERA`、`REQUEST_INSTALL_PACKAGES` + SDK 带入 `ACCESS_WIFI_STATE`、`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
- exported 组件清点：`MainActivity`(launcher/deeplink) + Alipay SDK 的 `PayResultActivity`/`AlipayResultActivity`；`FileProvider`、`BackgroundSyncService`、`Room MultiInstanceInvalidationService`、camera `MetadataHolderService` 均 **exported=false**

### 1.4 dex 探针（我自写，`audit/code/tools` 同期版本见 `.work/code-auditor/dex_probe*.py`）

| 探针 | release | debug |
|---|---|---|
| 32 字节 base64 密钥字面量（`[A-Za-z0-9+/]{43}=`） | **0 条** | — |
| 主机字面量 `124.221.150.117` | **命中** | 命中 |
| `SIGNING_MODE` 取值 | `debug-fallback` | — |
| `appSecret=` / `orderRiskSign` 前像代码 | 命中（网关存在） | 命中 |
| `UPSTREAM_APP_SECRET` 字段名 | 未命中（R8 已裁剪/重命名） | 命中 |

→ **当前制品未内嵌真实上游密钥**（0 条 32B base64），但**明文主机地址已编进 release**。

### 1.5 测试与 lint（我独立执行）

```
server: pytest（默认）            157 passed, 1 skipped in 16.26s
server: pytest（PANGGUAI_REAL_APK）158 passed in 16.41s
server: ruff check .              All checks passed!
server: ruff format --check       32 files would be reformatted（未通过）
android: 我从 test-results XML 汇总（21:40:53–21:40:58）：
        8 个测试类 tests=85 failures=0 errors=0 skipped=0
        （我自己的 gradle 重跑在审计窗口内未结束，未取到终端输出 → 见 §6 未实测）
```

**声明核对**：lead 转述的 `157+1 / 158 / ruff clean / 85-0` **全部成立**；唯一需要注意的是「ruff clean」仅指 `ruff check`，`ruff format --check` 未通过（P2-6）。

---

## 2. 后端与部署修复复验（Round 1 的 P1/P2）

### 2.1 P1-2 health 就绪度 → ✅ **真闭合（运行期反证）**

代码：新增 `server/pangguai_server/schema.py`（`EXPECTED_HEAD`、8 张必需表、3 条列探针、异常全折叠为 False）；`api/health.py` 增加 `schema` 状态，`status=ok|degraded`，不健康返回 **503**。

我跑 `audit/code/tools/probe_final_health_hlc.py`（真实 app + 临时库）：

```
healthz_without_schema : 503  status=degraded  database=ok  schema=not_ready
app_update_without_schema: 500 internal_error（缺表）
healthz_after_migrate  : 200  status=ok        database=ok  schema=ok
```
→ Round 1 我实测的「空库 200/ok」已消失；迁移失败现在**会被门禁抓住**。

部署侧同步加固：`deploy_release.sh:105-123` 的 `readiness_probe` 现要求 `healthz=200` **且** `/me=401` **且** `/sync/pull=401`（证明路由与 ORM 装载），比 healthz 单点更强。**超出我的修复建议，认可。**

### 2.2 P2-1 HLC 时钟偏移 → ✅ **真闭合（运行期反证）**

`hlc.parse_hlc(..., now_ms, max_future_ms)` + `ClockSkewError`；`config.py:458` 新增 `PANGGUAI_HLC_MAX_FUTURE_MS`（默认 86400000）；`sync.py:250-262` 传参并回 `maxFutureOffsetMs`。

实测（同一探针，4 次 push）：

| 输入的 `hlc.wall` | 结果 |
|---|---|
| now | 200，`applied=true` |
| now **+23h** | 200，`applied=true`（窗口内放行） |
| now **+25h** | **422 `clock_skew`**，`maxFutureOffsetMs=86400000` |
| **2100 年** | **422 `clock_skew`** |

→ 「未来戳把字段永久冻结到 2100」已收口为 24h 有界；且是**拒绝而非静默钳制**（诚实，但产生客户端义务，见 P1-a）。

### 2.3 P1-1 验收探针参数 → ✅ **闭合**

`verify_deployment.sh:76` 已用契约名 `version_code=0`；`:77-78` 要求 `200`，并明确「422 表示参数错、500 表示 schema 失败」；`:92-110` 追加契约字段与类型断言（`id/versionCode/versionName/packageName/sha256/size/downloadUrl`，`versionCode` 必须 int），任一项不合 → FAIL。Round 1 的「422 当通过」已删除。

### 2.4 P1-3 数据库回滚 → ✅ **闭合（结构正确）**

`deploy_release.sh` 新增：`MIGRATION_STARTED` 标记、`restore_db()`、统一 `rollback()`。
- `restore_db()`（`:125-137`）：备份→临时文件→`chown/chmod`→`mv -f` 原子替换，**并清除 `-wal`/`-shm`**（这点是关键，我原本准备挑刺；已正确）。
- `rollback()`（`:139-170`）：停服 → **仅在迁移已开始且有备份时**恢复库 → 切回 `PREV_TARGET` → 重启 → 再跑 readiness → 不健康则保留运行待查（不再谎称成功）；首次部署失败则移除 `current` 并停 unit。
- 迁移失败、重启失败、readiness 失败三条路径都调用 `rollback`。
- 遗留：环境文件仍用 `bash -c '. "$1"'`（shell 展开）而运行期 systemd `EnvironmentFile` 是字面量 → 口径不一致（Round 1 P2-4 **未修**，仍为 P2）。

### 2.5 P1-5 nginx 插入位置 → ✅ **闭合（超预期）**

新增 `deploy/scripts/nginx_insert_include.py`（6,455 B）：按**花括号深度**解析顶层 `server{}` 块，要求「`server_name <IP>` 且 `listen ... 80`」**恰好命中 1 个**，否则退出码 1 且不写文件（`nginx_install_prefix.sh:53-54` 直接 die）。彻底废弃“文件里最后一个 `}`”。
并加了**语义门禁**：reload 后 `Host: <IP>` 打 `/pangguai-community/api/v1/healthz`，非 200 则备份还原 + reload + 失败退出（`:92-107`）——正是 Round 1 建议的做法。
遗留：`--skip-health` 可跳过语义门（P2-9）；脚本仍标注「NOT executed against the server」，即**部署侧依然全是静态验证**。

### 2.6 TTL 缩短 → ✅ 已落地

`deploy/env/pangguai.env.example`：`ACCESS_TOKEN_TTL_SECONDS=900`、`REFRESH_TOKEN_TTL_SECONDS=43200`（12h）。`config.py` 仍强制 refresh>access，校验通过。

### 2.7 契约同步 → ✅ 已同步

`openapi.yaml`：`status enum [ok, degraded]`、`schema enum [ok, not_ready, unknown]`、`Hlc.wall` 注明偏移上限、`clock_skew` 进错误码表（`:288,303,809`）；`sync.md:77,250`、`server/README.md:95,136,254,272` 同步更新。**这轮的文档没有落后于实现**，与 Round 1 的 `healthz.config` 漂移形成对比。

---

## 3. Android 终审（按 lead 指定的 12 项）

| # | 检查项 | 判定 | 证据 |
|---|---|---|---|
| A1 | 生产入口非 demo | **通过** | `MainActivity.kt:24-55` 直接用 `PangGuaiViewModel` + 真实 `ScannerCameraPreview`；全仓 `DemoState|DemoPreviews|demoState` 在 `ui/demo/**` 之外引用数 = **0**；`AppContainer.kt:132-141` 注释与实现一致：**始终** `OfficialHttpGateway`，无 fixture 回退 |
| A2 | 真实网关与签名 | **通过（含 P1-b）** | `OfficialHttpGateway` 每次调用缺密钥即 `OfficialErrors.NOT_CONFIGURED`，不伪造成功（`:88,94,115,130,158,189,192,196,212,218,242,262`）；`appSecret=`/`orderRiskSign` 前像在 dex 中确认 |
| A3 | 签名与密钥注入 | **通过（默认空）** | `build.gradle.kts:28-36,45-46` 全部走 gradle property / env；制品内 32B base64 候选 **0**；`SIGNING_MODE=debug-fallback` 与证书一致 |
| A4 | PaymentStateMachine 以服务端为准 | **通过（优秀）** | SDK 报 `9000` 只进 `VERIFYING`（`:110-117`）；只有 `PaymentEvent.Verified` 且 `order.paid` 才 `SUCCEEDED`（`:149-166`）；`Result.Pending/Unknown` 均进 `VERIFYING`；终态忽略迟到事件（`:66-83`）；`AWAITING_USER` 超时进 `VERIFYING` 而非 `FAILED`（`:181-190`）。**没有把客户端成功当支付成功** |
| A5 | 签约与普通支付字段 | **通过（含 P2）** | `pay(orderInfo)` 走 `PayTask.payV2`；签约走 `OpenAuthTask(BizType.Deduct, {"sign_params": …})`；`AlipaySignResult.succeeded = code == OpenAuthTask.OK`。注意 `APP_ID_PLACEHOLDER="__pangguai__"` 并注明「SDK 在 Deduct 流程忽略该值」→ **推断，未实测**（P2-3） |
| A6 | update 哈希/证书/版本 | **通过（含 P2）** | `UpdateVerifier.verifyArtifact` 校验 size+sha256（`:45-58`）；`verifyPackageIdentity` 校验包名、`archiveVersionCode >= installed`、**签名证书集合与已装签名求交非空**（`:64-83`）。下载→`.part`→校验→rename→再验身份→失败删除（`:106-170`） |
| A7 | 文件路径/Intent 安全 | **通过（含 P2）** | `file_paths.xml` 仅暴露 `cache-path updates/`（非根）；`AndroidHost.kt:77-82` 用 `FileProvider.getUriForFile` + `setDataAndType(apk mime)` + `FLAG_GRANT_READ_URI_PERMISSION`；先查 `canRequestPackageInstalls()` 再引导授权；install 前文件已经过 A6 全部校验 |
| A8 | Keystore/令牌/日志 | **不通过（P0-2）** | 见下 |
| A9 | Room / outbox | **通过** | `sync_outbox` 表 + `OutboxDao`（`PangGuaiDaos.kt:138-157`）；字段级一行一变更、`changeId` 跨重试稳定（`PangGuaiEntities.kt:125-129`）；`PangGuaiDatabase.kt:12` 明确禁止 destructive migration（防止清空离线 outbox）；push 失败 `recordFailure(kind)` 保留条目（`SyncEngine.kt:130-134`） |
| A10 | Camera 权限 / 相册 URI | **通过** | `CameraScanner.kt:67-70` `RequestPermission()` 明示拒绝原因；`:74-83` 相册用 `ActivityResultContracts.GetContent()`（一次性读取，无需持久权限）；`:99-140` CameraX provider/绑定失败均 `reportCameraUnavailable`，无静默；`manifest` 里 `camera.any required=false` |
| A11 | 明文 HTTP 范围 | **不通过（P1-4）** | 见 §5 |
| A12 | 依赖许可 | **不通过（P2-7）** | 新增 `com.alipay.sdk:alipaysdk-android:15.8.43`（闭源专有）；仓库根与 `app/` 下 **无任何 LICENSE / THIRD-PARTY-NOTICES**（`-Include LICENSE*` 仅命中 `.venv`），无本项目自身许可声明 |
| A13 | 已修 UI 高优是否代码真闭合 | **通过（代码层，视觉归 ui-auditor）** | P1-1：`PangGuaiApp.kt:100` `BackHandler(enabled = state.route !is Root)`；P1-5：`StateModels.kt:324-327,344-345,363` 确有 `priceLabel/durationLabel/effectiveProjectLabel`；P1-4：85/0 我按 XML 复核。P1-3 对比度为视觉量，我不越界判定 |

---

## 4. P0（发布阻断）

### P0-1 release 候选使用 Android Debug 证书，且会**双向锁死升级路径**

- **位置**：制品签名者（§1.2）+ `app/build.gradle.kts:104-115`（`SIGNING_MODE=debug-fallback`，`signingConfig = debug`）
- **证据**：`CN=Android Debug`，cert SHA-256 `302bff4c…`；dex 内 `debug-fallback` 字面量；包名**无 `.debug` 后缀**（即与正式包同一 applicationId）。
- **影响（两条，均真实）**：
  1. **无法过渡**：该包 installed 后，将来用正式 keystore 签的 APK **签名不同 → 不能覆盖安装**，用户必须先卸载（丢本地 Room/outbox 数据）。
  2. **应用内更新自我拒绝**：`UpdateVerifier.verifyPackageIdentity` 要求「下载包签名 ∩ 已装签名 ≠ ∅」。装了这个 debug 包的用户，收到**正式签名**的更新会被该检查**主动拒绝**（错误文案「安装包签名与当前应用不一致，已拒绝安装」）——即安全机制会在正确的地方挡住自己。
- **判定**：这不是“最终会重建”就能自动消解的；**只要这个包流到任何用户手里，就产生不可逆的升级债务**。
- **修复**：正式 keystore 出包（v1/v2/v3 全开），把证书 SHA-256 写进发布记录与 `docs`；`debug-fallback` 只允许内部 QA，且**不得**使用正式 applicationId（建议 fallback 包加 `applicationIdSuffix`），从结构上杜绝误分发。

### P0-2 Keystore 取键方式疑使会话持久化不可用（静态推断，高置信，**未真机反证**）

- **位置**：`app/src/main/kotlin/.../data/local/secure/SessionVault.kt:53`
  ```kotlin
  private val secretBox: SecretBox = AesGcmSecretBox({ loadOrCreateKey(keyAlias).encoded })
  ```
  配合 `core/crypto/SecretBox.kt:31,49`：`SecretKeySpec(keyProvider(), "AES")`。
- **推断依据**：`KeyGenParameterSpec` 在 `AndroidKeyStore` 中生成的密钥**不可导出**，`SecretKey.getEncoded()` 返回 **null**。因此 `keyProvider()` 返回 null → `SecretKeySpec(null, "AES")` 抛 `IllegalArgumentException("Empty key")`。
- **传播路径**：`SessionRepository.persist()` 的 `sessionStore.save(material)`（`SessionRepository.kt:135`）**无 try/catch** → 异常向上抛到 `bind()`（登录绑定）与 `accessToken()` 刷新路径。
- **影响（若成立）**：`/auth/exchange` 成功后**无法落盘会话**。轻则每次冷启动都要重新绑定上游账号（核心流程不可用）；重则登录协程未捕获异常直接崩。
- **为什么自动化测试抓不到**：85 例全是 JVM 单测，`KeystoreSessionStore` 依赖 AndroidKeyStore，只能用 `InMemorySessionStore` 替身；`InMemorySecretBox` 用的是 `deterministicKey("test")`。**这条路径没有任何自动测试覆盖**。
- **正确做法**：不要取键字节。用 `Cipher.getInstance("AES/GCM/NoPadding")` + `cipher.init(ENCRYPT_MODE, keystoreKey)`，IV 由 Keystore 随机生成（`cipher.iv`），密文里存 `iv||ct`；解密同理。这样密钥永不离开 Keystore。
- **判定**：按我自己的定级规则，这是「核心不可用」→ **需按 P0 处理**；但因为是静态推断，我把它标为 **P0-待反证**：5 分钟真机验证即可定型（装 debug 包 → 完成一次业务登录 → 杀进程冷启动 → 看是否仍为已登录态；或看 logcat 是否出现 `Empty key`）。
- **我不会因为“85 例全绿”而降低这一条**：单测绿与这条路径无关。

---

## 5. P1（重要，出包前应修）

### P1-4 生产明文 HTTP 承载账号令牌（沿用 Round 1，未修）

- **位置**：`app/build.gradle.kts:87,102`（release 兜底 `http://124.221.150.117/pangguai-community/`）；`app/src/main/res/xml/network_security_config.xml:15-17`（生产 NSC 对该 IP 放开 cleartext）；`deploy/env/pangguai.env.example:26`
- **制品证据**：release dex 命中字面量 `124.221.150.117`；`networkSecurityConfig → xml/network_security_config` 资源存在并被引用（不是死配置）。
- **精确影响面（避免夸大）**：
  - 走明文的是**社区后端**流量：`accessToken` / `refreshToken` / `deviceKey` / 设备库（文件夹与摆放名）/ 发布清单。`phoneMasked` 已是掩码，**手机号不裸传**。
  - **不**走明文的是上游胖乖与支付宝：网关是 `https://userapi.qiekj.com`（`OfficialHttpGateway` 常量），支付串与签约参数不经社区后端。**因此资金链路不在明文暴露面内。**
- **最小残余风险（你要求的量化）**：
  1. 同网段被动嗅探者在其生命周期内可**读取**令牌 → 以该用户身份读写其设备库；access 900s 到期后仍持 refresh（≤12h）可续期。
  2. 主动中间人可**篡改**响应。但**更新链路有独立兜底**：`sha256` 与 `downloadUrl` 即便被一起替换，下载到的 APK 仍必须通过与已装签名求交非空的检查（`UpdateVerifier.verifyPackageIdentity`），因此**在没有签名私钥的情况下无法借明文通道投递恶意更新**——这是当前设计里最有价值的一条缓解。
  3. 令牌被第三方使用会触发服务端**refresh 重放检测 → 整族吊销**（`security.py:187-190`），合法端随后 `Unauthorized → signOutLocally`（`SessionRepository.kt:91-93`）。即**盗用是可检测、自限的**，代价是用户被登出。
  4. 明文通道上没有任何 PII 之外的强机密（无密码、无支付凭据、无原始手机号）。
- **我的接受条件（若必须保留 HTTP）**——三条硬条件 + 两条建议：
  - **硬**：① 只对**知情内测用户**分发，交付物内以显著文案披露"本通道未加密"；② 正式签名包 + `sha256` 随包公示（使 §5.2 的签名兜底真正生效）；③ 保持 `access≤900s`、`refresh≤12h` 且 refresh 单次使用（已满足）。
  - **建议**：④ 监控 `refresh_reused` 事件作为入侵信号；⑤ 备案/证书一就绪立即切 TLS，并把 NSC 的 cleartext 域删掉（改为构建期强制 HTTPS：缺 `pangguai.apiBaseUrl` 时**构建失败**而不是回落明文）。
- **判定**：**不作为 P0 计入**（资金链路与更新完整性均未被明文破防，且成因是云侧备案约束）；**作为对外公开发布的阻断项**。对内测放行需 lead 书面接受上述三条硬条件。

### P1-a 客户端对新增 `422 clock_skew` 零处理 → outbox 永久卡死

- **位置**：服务端 `sync.py:250-262`（新行为）+ 客户端 `core/hlc/HybridLogicalClock.kt:61,64-65`（`wall = time.nowMillis()` 无上限）、`SyncEngine.kt:130-134`
- **证据**：全仓 grep `clock_skew|maxFutureOffset|serverTimeMs|skew` → **0 命中**；`Outcome.isRetryable` 对 422 返回 false（`Outcome.kt:99-105`，`Server -> code >= 500`）。
- **影响**：设备时钟快于服务器 24h 以上时，push 恒 422；`SyncEngine` 仍 `recordFailure` 并**保留**条目（不是静默丢数据，这点做对了），但 `loadPending` 按 `createdAtMillis` 排序 → **队头阻塞**，该账号所有后续变更都无法上行，UI 只看到一个笼统同步失败。
- **性质**：这是**服务端修复引入的跨端回归**——Round 1 我建议加偏移上限，实现选择了"拒绝而非钳制"（`README.md:291` 明示"不做静默钳制"），那么客户端就必须配套。
- **修复**：客户端识别 `clock_skew` → (a) 用响应里的 `serverTimeMs` 校正本地 HLC 基准后重试一次；(b) 仍失败则给用户明确提示"请校正系统时间"并从队头让行（把该批移到队尾，避免阻塞其它账号变更）。

### P1-b 上游签名密钥被设计成必须编进 APK

- **位置**：`AppContainer.kt:117-121`（`OfficialConfig(appSecret = BuildConfigCompat.upstreamAppSecret())`）+ `build.gradle.kts:91,110`
- **现状**：当前制品**没有**密钥（§1.4 0 条候选），所以**现在不是泄漏**。但代码结构要求"要能用就得把密钥编进 dex"，而 dex 可被任意提取。
- **与项目自身结论冲突**：`docs/reverse/community/05-alipay-payment.md:169` 明确写「新客户端若要复用该 API，必须把签名下沉到自己的服务端……**不得**把同一密钥再打进入新包」。这条建议是对的，但**被自己的实现绕过了**。
- **修复**：二选一——(a) 客户端不签名，改由社区后端代签（后端已有 `build_official_signature`，正好复用）；(b) 申请社区版独立 appId/appSecret，并把密钥下发与会话绑定、可轮换。任一都比"编进 APK"强。

---

## 6. P2（改进项）

| # | 位置 | 问题 | 建议 |
|---|---|---|---|
| P2-1 | `SessionVault.kt:144-149` `maskPhone` | 7 位数字时 `replaceRange(3, len-4)` 等于**不掩码**，整串原样输出 | `len < 8` 一律全掩码；或统一按"保留前 3 后 4，中间固定 4 星"但断言 `len >= 11` |
| P2-2 | `UpdateRepository.kt:135` | `partial.readBytes()` 把整包读进内存再算摘要；300MB 上限下会 OOM | 流式 `MessageDigest`（边下边算） |
| P2-3 | `AlipayBridge.kt:123` | `APP_ID_PLACEHOLDER="__pangguai__"` 依赖「Deduct 流程忽略该参数」，**推断未实测** | 真机跑一次签约；若 SDK 校验 appId，则必须改为正式 appId（走 P1-b 方案） |
| P2-4 | `AndroidHost.kt:79-82` | 只设 `FLAG_GRANT_READ_URI_PERMISSION`，未设 `ClipData`，个别 ROM 上授权可能不稳 | 补 `.clipData = ClipData.newRawUri("", uri)` |
| P2-5 | `SyncCoordinator.kt` + `BackgroundSyncService` | 后台同步用 `startService`（` :164`），Android 8+ 后台起服务受限，长时任务可能被拒 | 改 WorkManager/前台服务，或明确只在 app 前台同步 |
| P2-6 | `server/` | `ruff format --check` 有 32 个文件待格式化（`ruff check` 干净） | 若要宣称"ruff clean"需区分 check/format，或一次性 format |
| P2-7 | `app/build.gradle.kts:180` | 引入闭源专有 `alipaysdk-android:15.8.43`，仓库无 LICENSE/THIRD-PARTY 通知，也无本项目许可声明 | 加 `THIRD-PARTY-NOTICES`（含支付宝 SDK 条款）与项目 LICENSE |
| P2-8 | `deploy_release.sh:95-99`（Round 1 P2-4 未修） | 迁移期 `bash . env`（shell 展开）vs 运行期 systemd `EnvironmentFile`（字面量）→ 可能连到不同库 | 用 `systemd-run --property=EnvironmentFile=` 同源取配置 |
| P2-9 | `nginx_install_prefix.sh:33,92` | `--skip-health` 可跳过语义门禁 | 生产路径禁用该开关，或要求同时提供 `--i-know` |
| P2-10 | `UpdateRepository.kt:96` | `channel: String = "release"` 是**未使用参数**（实际调用 `api.checkUpdate(current)` 用默认 `stable`），而服务端 allowlist 只有 `stable,beta` | 删掉或真正接线；避免将来有人接上就被 422 |
| P2-11 | `core/payment/PaymentStateMachine.kt:216-219` | `isExpired` 只覆盖 `AWAITING_USER/PREPARING`，卡在 `VERIFYING` 的订单永不超时 | 给 `VERIFYING` 也设上限并落到 `Unknown` 供人工核对 |
| P2-12 | `AlipayBridge.kt:129-131` | `FakeAlipayBridge` 位于 `src/main`，默认返回 `9000` 成功 | 生产已用 `AlipaySdkBridge`（`AppContainer.kt:91`），但建议把 fake 移到 `src/test` 或 `debug` 源集，从结构上杜绝误用 |

---

## 7. 我**没有**实测的（明确列明，勿当已验）

1. **任何真机/模拟器运行期验证**：登录、冷启动恢复、扫码、支付拉起、签约、更新下载与安装，全部未跑。P0-2、P2-3、P2-4 都是**静态推断**。
2. **我自己的 gradle 重跑未完成**（后台任务在审计窗口内未结束）；85/0 来自 `app/build/test-results/testDebugUnitTest` 的 XML（21:40:53–21:40:58），是制品证据而非我的执行结果。已在 §1.5 标注。
3. **真实上游**：无 `appSecret`，`trade/create → prePay → pay_status` 只做了代码路径审查，未与服务端对拍；「SDK 忽略 placeholder appId」未验。
4. **未做 dex 反编译级审计**：只用字面量/结构探针；R8 混淆下的字符串还原未做（未用 REA/JADX 全量反编译）。
5. **未验证 UI 视觉项**（对比度等），属 ui-auditor 职责；我只核对了代码层是否真有改动。
6. **依赖 CVE 未联网核查**：`libs.versions.toml` / `requirements.txt` 的已知漏洞为 **unknown**，不等于"无漏洞"。
7. **部署侧仍未跑过服务器**：所有 deploy 结论为静态审查 + 本机 nginx 样本模拟，`deploy-plan.md` 仍标“未执行”。

---

## 8. 放行清单（我签字的条件）

按顺序，全部满足我才会改签 **PASS**：

1. **G1**：正式 keystore 出 release 包（v1+v2+v3），记录并公示证书 SHA-256；`debug-fallback` 加 `applicationIdSuffix` 或直接禁用于正式包。
2. **G2**：真机/模拟器实测「登录 → 冷启动仍登录 → 扫码 → 下单 → 支付返回 → 杀进程恢复」。若 P0-2 成立，先改 `AesGcmSecretBox` 走 `Cipher` + Keystore 键（不给键字节）。
3. **G3**：P1-4 由 lead 书面裁决；若接受 HTTP，须同时满足 §5 的三条硬条件，并在交付物中披露。
4. **P1-a**：客户端处理 `clock_skew`（校正重试 + 用户提示 + 不阻塞队头）。
5. **重取哈希**：新包出来我复验 4 项——体积/SHA-256、`apksigner` 证书指纹、`aapt2` exported 组件与 NSC、dex 内主机字面量与密钥探针；通过后 Round 1 的 P1/P2 表与本表一并归档。

> 本轮我未修改任何产品文件（Round 2 哨兵文件复哈希比对见 `evidence-index.md` §7），未提交 Git，未部署，未触碰远程主机。

---

# Round 3 · 整改复验与最终签署（2026-12-20 22:05–22:20 +08:00）

> 本轮只读产品面，写域仅 `audit/code/**`。所有结论来自我自己的执行或制品回读，**未采信自述**。

## R3-1 逐项复验结果

| 原缺陷 | 复验方式 | 结果 |
|---|---|---|
| **P0-1** 候选包 debug 证书 | 读码 + 三份制品 `aapt2`/`apksigner` | **源码闭合**（见下）；制品层待正式签名包 |
| **P0-2** Keystore 取键 | 读码 + 真机 instrumentation XML | **闭合（有设备证据）** |
| **P1-a** client `clock_skew` | 读码 + 单测 XML | **闭合** |
| **P1-b** 上游密钥编进 APK | 读码 + dex 探针 | **闭合（release/staging 恒空）** |
| **P1-4** 明文 HTTP | 读码 + 制品 | **lead 已裁决接受**；其条件①未落地（见 R3-3） |
| 无相机扫码 FATAL | 读码 | **闭合** |
| 单测 91/0 | `test-results` XML | **91 tests / 0 fail / 0 err**（10 类） |
| instrumentation 3/3 | `androidTest-results` XML | **3 tests / 0 fail / 0 err / 0 skip** |

### P0-1 详细（源码闭合，制品未到）
- `app/build.gradle.kts:196-215` 新增 `verifyReleaseSigning`：`releaseSigning.isComplete` 为假即 `throw GradleException`，并经 `tasks.matching{ preReleaseBuild }.configureEach{ dependsOn }` 挂到 release 构建；`signingConfigs` 里**只有** complete 时才 create("release")，**不再回退 debug**。
- `staging`：`applicationIdSuffix = ".debugfallback"`、`versionNameSuffix = "-staging"`、debug 签名、`SIGNING_MODE=debug-fallback`。**实测** `app-staging.apk` → `io.github.luotianhao21.pangguai.community.debugfallback`、`0.1.0-staging`、`CN=Android Debug`。
- `debug`：`.debug` 后缀。**实测** 新 debug 包 → `...community.debug`、`0.1.0-debug`、`CN=Android Debug`、SHA-256 `7cc52f89fbb121f44301886141d05d759fe9a2dd160a61f1246c94ff2610e233`（与 lead 转述一致）。
- 正式证书元数据 `deploy/signing/release-certificate.json`：`certificate_sha256 = 52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA` —— **与 lead 给出的指纹逐位一致**；RSA-4096、自签、至 2054、`in_repository:false`，并显式记录 `must_not_be: "CN=Android Debug"` 与期望 applicationId/versionCode。✓
- ⚠ **制品门未过**：`app/build/outputs/apk/release/app-release.apk` 当前仍是上一轮的 `1db0ee2c…`（3,215,446 B，`CN=Android Debug`，SHA-256 `302bff4c…`）。**该文件不可分发**，须被正式签名构建覆盖后由我复验。

### P0-2 详细（闭合）
`SecretBox.kt:28-53` 改为 `AesGcmSecretBox(keyProvider: () -> SecretKey)`：`cipher.init(ENCRYPT_MODE, key)` → `iv = cipher.iv` → `require(iv.size in 12..16)`；解密用 `GCMParameterSpec(128, iv)`。**不再出现 `getEncoded()`**。`SessionVault.kt:53` 改为 `AesGcmSecretBox { loadOrCreateKey(keyAlias) }`。
真机证据：`KeystoreSecretBoxTest` 三个用例在真实 AndroidKeyStore 上通过——`sessionSurvivesVaultRecreation`（新实例仍能解密）、`clearRemovesTheSealedSession`、`tamperedCiphertextIsRejected`（GCM 完整性）。**这正是 Round 2 标记为"无自动测试覆盖"的路径，现已被覆盖。**
顺带：`maskPhone` 的 7 位不掩码缺陷已修（`>=8`→前3后4；`5..7`→前2后2；`<5`→null），并有 `SafetyRegressionTest` 断言。

### P1-a 详细（闭合）
`Outcome.kt:61-66` 新增 `AppError.ClockSkew(serverTimeMs, maxFutureOffsetMs)`；`JsonHttpClient.kt:170-181` 识别 `422 && code=="clock_skew"` 并解析两个字段；`HybridLogicalClock.applyServerTime()` 把校正量 clamp 在 `[MIN,MAX]_CORRECTION_BOUND_MS`；`SyncEngine.kt:154-176` 校正后 `store.rebaseFutureHlc()` 再重试（`MAX_SKEW_CORRECTIONS` 上限），仍失败则 **quarantine 隔离**而非丢弃队列；pull 路径（`:217-221`）同样处理。`ClockSkewTest` 3 例通过。
→ Round 2 的「队头永久卡死」不再成立。

### P1-b 详细（闭合）
release（`:112-113`）与 staging（`:131-132`）把 `UPSTREAM_APP_SECRET`/`UPSTREAM_LOCATION_SECRET` **硬编码为空串**；仅 debug（`:92-93`）读注入值，注释写明 "may only live in a throwaway local debug build"。
dex 探针：新 debug 包、staging 包、上一轮 release 包，32 字节 base64 密钥候选均为 **0**。

### 无相机 FATAL（闭合）
`CameraScanner.kt:161-168` 改为只对**已绑定**相机操作：`runCatching{ camera.cameraInfo.hasFlashUnit() }` + `canToggleTorch(bound, hasTorch)` 双重前置 + `runCatching` 包裹 `enableTorch` 并记录；注释说明无相机设备永不绑定 → 手电请求变 no-op。相册回退走 `albumLauncher.launch("image/*")`。

## R3-2 密钥与制品再扫（全仓）

`scan_secrets.py`：265 文件 / 命中 414，其中 P0 10、P1 27 —— **逐条归因为零真实秘密**：
- 6 条 `KEYSTORE_PASS` = Kotlin 类型标注/属性引用；2 条在 `create-release-keystore.ps1:14` 与 `deploy/signing/README.md:61`，是"不要把口令放命令行"的**说明文字**（`-storepass:env`）；
- 1 条 `PASSWORD_IN_URL`、1 条 `PRIV_PKCS8` = **我自己的审计报告与扫描器正则**（自命中）；
- 其余为 `ACCESS_TOKEN_OPAQUE` 占位、`13800138000`/`13800001234` 合成号码。
- 仓库内 `*.jks/*.keystore/*.p12/*.pem/*.key` 文件数 **0**；`.gitignore` 已覆盖这些后缀与 `*.apk`。
`create-release-keystore.ps1`：keystore/credentials/cert 均写 `%USERPROFILE%\.config\pangguai\signing\`（仓库外），CSPRNG 口令经 `-storepass:env` 传入、不打印，`icacls /inheritance:r` 仅授本人，已存在则拒绝覆盖（除 `-Force` 并警告会断更新链）。

## R3-3 仍未闭合 / 新增（均非源码 P0/P1）

| # | 级别 | 项 | 说明 |
|---|---|---|---|
| R3-A | **制品门** | 正式签名 release APK | 目录中仍是 debug 签名的 `1db0ee2c…`；须覆盖后由我按 4 项复验：体积/SHA-256、`apksigner` = `52:F5:BE…`、`aapt2` 包名 `...community` 且 exported 清点不变、dex 主机/密钥探针。**未完成前我签"源码通过、制品待签"。** |
| R3-B | **P1-4 条件①** | 面向用户的未加密披露 | 我按要求以 UTF-8 全仓检索 `*.md`：`deploy/deploy-plan.md:10,110,117` 有内部风险记录，但**根 `README.md` 尚无显著安全说明**（lead 表述为"将写入"）。条件②（签名包+SHA256 公示）、③（900s/12h/单次 refresh）已满足/待 R3-A。 |
| R3-C | P2 | `docs/architecture-android.md:93` | 声称 `network_security_config` "仅 10.0.2.2/localhost 放行"，与**实际制品**（main NSC 放行 `124.221.150.117`）矛盾；`deploy/emulator-feasibility.md:63-66` 的记录才是对的。安全相关文档出现反向陈述，建议修正或标注"过渡态例外"。 |
| R3-D | P2 | `.gitignore` 未覆盖 `credentials.env` | `.env.*` 不匹配 `credentials.env`；当前文件在仓库外，无实际风险，但若有人复制进 `deploy/signing/` **不会被忽略**。建议加 `credentials.env` 或 `**/signing/*.env`。 |
| R3-E | P2 | 明文口令文件 | `credentials.env` 为磁盘明文（仅 ACL 保护）。可接受；建议文档注明"该机需全盘加密、勿云同步"，或改用 DPAPI。 |
| R3-F | P2 | 陈旧产物同目录 | 旧 debug-signed release 与新正式包同名同行，有取错文件风险；建议归档到 `outputs/apk/release-legacy/` 或构建脚本先清理。 |

> Round 2 的其余 P2（`ruff format`、Alipay SDK 许可与 THIRD-PARTY、`--skip-health`、`startService`、`ClipData`、`channel` 未用参数、`isExpired` 不覆盖 VERIFYING、`FakeAlipayBridge` 在 src/main）本轮未见整改迹象，仍按 P2 挂账，不阻塞发布。

## R3-4 最终签署

- **源码层：PASS**（P0-1/P0-2/P1-a/P1-b 全部闭合，均有读码或设备证据；91/0 与 3/3 由 XML 复核）。
- **制品层：CONDITIONAL / 待签**——尚缺正式签名 release APK 本体；同时 P1-4 条件①（README 显著披露）未落地。
- **总体：CONDITIONAL PASS**。R3-A 与 R3-B 关闭后即可改签 PASS；R3-C/R3-D 建议同批修。

**必须保持的诚实表述**：TLS 未上，明文通道仍是已知未消除风险；不得对外宣称"安全"或"已加密"。lead 裁决的接受条件（知情披露 / 签名包与 SHA256 公示 / 900s+12h 单次 refresh / 监控 `refresh_reused`）需逐条落纸，缺一即回到 P1。

## R3-5 正式签名 release 制品复验（**已通过**）

复验时刻 2026-12-20 22:22 +08:00。该文件在我取快照期间被正式签名构建覆盖（前值 `1db0ee2c…` 已消失）。

| 项 | 实测值 | 判定 |
|---|---|---|
| 路径 | `app/build/outputs/apk/release/app-release.apk`（mtime 22:01:18） | — |
| 体积 / SHA-256 | `3,255,081` B / `e53cd024b5b7e19d41b1dd48cf7e8b601cf04301b3b302632b7bd86d51eb60bf` | 已回读 |
| 签名方案 | v2 **true**、v3 **true**（v1 false） | 通过（minSdk 26，v1 非必需） |
| 签名证书 | `CN=PangGuai Community, OU=Release Engineering, O=PangGuaiShengHuo-Community, L=Beijing, ST=Beijing, C=CN`；**非** `CN=Android Debug` | 通过 |
| 证书 SHA-256 | `52f5be44db09850f643c5ebbff888992c32d8fab0ee71fb1b31aa7f5b9b5eada` | **与 lead 指纹、`release-certificate.json` 三方一致** |
| 密钥 | RSA 4096 | 通过 |
| 包身份 | `io.github.luotianhao21.pangguai.community` / versionCode `1` / versionName `0.1.0` | 与 `required_apk_facts` 一致 |
| 清单安全项 | `allowBackup=false`、`usesCleartextTraffic=false`、`networkSecurityConfig` 资源存在 | 通过 |
| exported 组件 | 仅 4 个：`MainActivity`、`ProfileInstallReceiver`(androidx)、`PayResultActivity`/`AlipayResultActivity`(支付宝 SDK)；**`BackgroundSyncService` 与 `FileProvider` 均 exported=false** | 通过 |
| dex 密钥探针 | 32 字节 base64 候选 **0** | 通过 |
| dex 主机字面量 | 命中 `124.221.150.117`（P1-4 已由 lead 接受） | 已知残留 |

> 该哈希由我从磁盘回读，lead 尚未转述；请以构建侧记录与之比对。

**制品层签署：PASS。**

## R3-6 修订后的最终签署

| 维度 | 签署 |
|---|---|
| 源码（P0-1 / P0-2 / P1-a / P1-b） | **PASS**（读码 + 真机 3/3 + 单测 91/0） |
| 正式签名制品（4 项复验） | **PASS** |
| P1-4 明文通道 | **lead 已书面接受**；条件②③满足，**条件①（面向用户的 README 显著披露）尚未落地** |
| **总体** | **CONDITIONAL PASS —— 发布前补 1 项文档即可改签 PASS** |

发布前必须补：在根 `README.md` 写入显著安全说明（明文通道未加密、仅限知情用户、签名证书 SHA-256 与包哈希公示、保留 `refresh_reused` 监控），并注明 TLS 为已知未消除风险、**不得宣称"安全"或"已加密"**。我按 UTF-8 检索根 `README.md`：`未加密|明文|cleartext|HTTP|安全|披露|风险|SHA-256` **零命中**。

不阻塞发布但建议同批修：R3-C `docs/architecture-android.md:93` 的 NSC 描述与实际制品矛盾；R3-D `.gitignore` 未覆盖 `credentials.env`；R3-E `credentials.env` 为磁盘明文（仅 ACL）；`enableV1Signing=true` 声明与实际 v1=false 不符（minSdk 26 下无影响）。

## R3-7 必补项复验（P1-4 条件① 及文档/忽略项）· 2026-12-20 22:30 +08:00

| 项 | 我的实测 | 判定 |
|---|---|---|
| 根 `README.md` 首屏安全说明 | `README.md:14-26` 独立成节：明确"**当前自有同步/更新通道是未加密的 HTTP，不是 HTTPS**"，点明可被同网段读取 Bearer 令牌/设备标识/同步元数据；"只对知情测试用户开放，**不把此通道描述为'已加密'或'安全传输'**"；备案/TLS 就绪后切换并收紧明文配置 | **条件① 满足** |
| 披露的其余要素 | `:18` 不宣称安全；`:19` 不传胖乖密码/上游令牌/支付宝凭据/原始手机号；`:20` access 900s + refresh 12h 单次使用/轮换/重放撤族 + `refresh_reused` 监控；`:21` 更新需包名/版本/同签名证书，"无私钥无法投递可安装伪包"；`:24` 上游 secrets 恒空、未配置即"未配置"、不回退演示；`:26` **未发起真实扣款**、未知不写成功 | 均落地 |
| 公示身份与我的实测一致性 | `README.md:33-35` 字节 `3,255,081`、SHA-256 `e53cd024…eb60bf`、证书 `52:F5:…:EA:DA`、v2+v3/RSA4096 —— 与我 §R3-5 独立测量**逐字段一致** | 通过 |
| `docs/architecture-android.md` | `:89-93` 已改为与实际制品一致：Keystore AES-256-GCM 封存、DB 仅存 `SHA-256(upstreamUid)` 前缀、上游 token 用**不可导出**密钥封存、`PgLogger.redact` 统一掩码、NSC"全局禁明文，**仅为 `124.221.150.117` 放行**，debug 另放行 10.0.2.2/localhost，属已披露过渡风险，TLS 就绪后移除" | **矛盾已消除** |
| `.gitignore` | 新增 `.kotlin/`、`credentials.env`、`*credentials*.env`；`git check-ignore` 实测：`deploy/signing/credentials.env`→命中 `*credentials*.env`、`foo/mycredentials.env`→命中、`.kotlin/sessions/x.bin`→命中 `.kotlin/` | 通过 |
| 机器可读发布记录 | `deploy/signing/release-v0.1.0.json` 为**合法 UTF-8**（label 精确等于 `胖乖生活社区版`，无替换字符）；`dist_copy_identical:true` **被我独立证实**：`dist/PangGuaiShengHuo-Community-v0.1.0.apk` = 3,255,081 B / `e53cd024…`，与 build 输出**字节相同**；记录了 `v1_note`（minSdk 26 下 v1 非必需，已解释我 Round 3 提的 v1=false 疑问）；`not_done_here` 明示未上传、未发版、**未在物理机安装** | 通过 |
| 制品未漂移 | 复核 `app/build/outputs/apk/release/app-release.apk` 仍为 `e53cd024…` / 3,255,081 B / mtime 22:01:18 | 通过 |

## R3-8 最终签署（FINAL）

**PASS —— 同意发布。**

| 维度 | 结论 | 依据 |
|---|---|---|
| 凭据与隐私 | **PASS** | 265 文件三路扫描，P0/P1 命中逐条归因为零真实秘密；仓库内签名材料 0 文件；keystore/凭据在仓库外且 ACL 收紧 |
| 后端安全/正确性 | **PASS** | 令牌只存哈希、轮换 CAS 防重放、账号隔离、无 SQL 注入、上游 fail closed、health 503 就绪度、HLC 偏移有界（均有我的运行期反证） |
| 部署/回滚 | **PASS（静态）** | DB 备份+原子恢复+WAL 清理、readiness 三探针、nginx 精确 server 块定位+语义门禁；**仍未在服务器执行** |
| 契约一致性 | **PASS** | OpenAPI ↔ 路由 ↔ 实现字段逐端点一致；文档未落后实现 |
| Android 安全 | **PASS** | 支付以服务端为准、更新五重校验、Keystore 改用 `Cipher`+`cipher.iv`（真机 3/3）、出口明文范围已披露并获 lead 书面接受 |
| 制品身份 | **PASS** | `e53cd024…` / 3,255,081 B / v2+v3 / RSA4096 / 证书 `52:F5:BE…EA:DA` / 非 Android Debug / 包名无后缀 / exported 清点正常 / dex 0 秘密 |
| 遗留风险披露 | **满足** | README 首屏不宣称安全、TLS 为未消除风险，并公示哈希与证书 |

### 发布时须随包公示（已具备，勿遗漏）
`SHA-256 e53cd024b5b7e19d41b1dd48cf7e8b601cf04301b3b302632b7bd86d51eb60bf` 与 `证书 SHA-256 52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA` —— 两者同时公开，签名求交校验才具备实际防伪力。

### 仍然未验证的（**不阻塞发布，但不得宣称已验证**）
1. **未在物理机安装/运行**该 release 包（发布记录 `not_done_here` 亦如实声明）；P0-2 的 Keystore 证据来自 **AVD 上的 instrumentation**，非实体手机。
2. **未发起真实支付宝交易**，到账/签约/退款链路未验；`trade/create → prePay → pay_status` 仅代码路径审查。
3. **未与真实上游联调**（release secrets 恒空，属设计）；`OpenAuthTask` 的 `__pangguai__` appId "SDK 会忽略"仍为推断。
4. **部署脚本仍未在服务器执行**；全部为静态审查 + 本机 nginx 模拟。
5. **未做可复现构建比对**：未重跑 `assembleRelease` 后比哈希（我验证的是制品本体而非构建复现）。
6. 依赖 CVE 状态仍为 **unknown**（无数据源），不等于"无漏洞"。

### P2 挂账（不阻塞，建议后续迭代）
`ruff format --check` 32 文件未格式化；闭源 `alipaysdk-android 15.8.43` 缺 THIRD-PARTY-NOTICES 与项目 LICENSE；`nginx_install_prefix.sh --skip-health` 可跳语义门；后台同步用 `startService`（Android 8+ 受限，建议 WorkManager）；安装 Intent 未设 `ClipData`；`UpdateRepository.channel` 未使用参数且默认值与服务端 allowlist 不一致；`PaymentStateMachine.isExpired` 未覆盖 `VERIFYING`；`FakeAlipayBridge` 位于 `src/main` 且默认返回 9000；`credentials.env` 为磁盘明文（仅 ACL，建议注明全盘加密/禁云同步）。

---

**审计员签署：code-auditor · 2026-12-20 22:30 +08:00**
本签署仅对上述哈希的制品与本报告 §R3-5/§R3-7 所列源码快照成立。制品或源码任一变更须重新取哈希复验。

---

# Round 4 · v0.1.1 增量终审（2026-12-20 22:23–22:35 +08:00）

背景：v0.1.0（`e53cd024…`）真机 QA 发现 `openFolder` 未同步 `route` 的功能缺陷，已公开前撤回；GitHub Release 保持草稿且删除资产，服务器未登记。本轮只审增量与制品，写域仅 `audit/code/**`。

## R4-1 正式签名制品 v0.1.1 复验（4/4 通过）

| 项 | 实测值（我从磁盘回读） | 判定 |
|---|---|---|
| 路径 | `dist/PangGuaiShengHuo-Community-v0.1.1.apk`（mtime 22:18:15） | — |
| 体积 / SHA-256 | `3,255,068` B / `efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07` | **与 lead 转述逐位一致** |
| 签名方案 | v2 **true**、v3 **true**（v1 false，minSdk 26 非必需） | 通过 |
| 证书 | `CN=PangGuai Community, OU=Release Engineering, …`；SHA-256 `52f5be44db09850f643c5ebbff888992c32d8fab0ee71fb1b31aa7f5b9b5eada` | **与 v0.1.0 同一 keystore**，非 Android Debug，RSA 4096 |
| 包身份 | `io.github.luotianhao21.pangguai.community` / versionCode **2** / versionName **0.1.1** | 通过；`2 > 1` 且证书同源 → 已装 0.1.0 者可正常升级 |
| 清单安全项 | `allowBackup=false`、`usesCleartextTraffic=false`、`networkSecurityConfig` 资源存在 | 通过 |
| dex 探针 | 32 字节 base64 密钥候选 **0**；主机字面量 `124.221.150.117` 存在（P1-4 已由 lead 接受） | 通过 |

发布记录 `deploy/signing/release-v0.1.1.json`：`status=candidate-draft`、bytes/sha256 与磁盘一致、`dist_copy_identical=true`（我以独立哈希证实 dist 与构建输出同源）、`not_android_debug=true`、`schemes_verified=[v2,v3]`、`not_done_here` 如实列出未上传/未发版/未由该 agent 装真机。

## R4-2 增量源码修复复验（缺陷真实闭合）

**缺陷**：`PangGuaiViewModel.openFolder` 改了 `home.openFolderId` 却没改 `route`，而应用壳按 `route` 渲染 → 轻点文件夹"无响应"。

**修复**（`app/FolderNavigation.kt`，1103 B）：
```kotlin
fun PangGuaiUiState.navigate(route: PangGuaiRoute): PangGuaiUiState {
    val openFolderId = (route as? PangGuaiRoute.Folder)?.folderId
    return if (home.openFolderId == openFolderId) copy(route = route)
           else copy(route = route, home = home.copy(openFolderId = openFolderId))
}
```
- 由 `route` **反推** `openFolderId`：进入 Folder 时同时置位；**其它任何目标一律清空**。两半由构造保持一致，且幂等。
- 这不仅修了"点不动"，也排除了反向不一致（`openFolderId` 残留导致网格仍显示文件夹内容）。

**迁移完整性**：`PangGuaiViewModel.kt` 中 `route` 写入点**全部**改为 `.navigate(...)`（299/302/304/307/311/320/333/335/337/339/341/691/760/1359，共 14 处），grep 未发现任何裸 `route =` 赋值。✓

## R4-3 测试证据

| 项 | 我的复核 | 判定 |
|---|---|---|
| JVM 单测 | `test-results` 汇总 **97 tests / 0 fail / 0 err**，11 个类；新增 `FolderNavigationTest` **6 例** | **与自述一致** |
| FolderNavigationTest 覆盖面 | 6 例名：打开时两半同动 / 关闭回根并清空 / 其它目标离开文件夹模式 / 切换文件夹替换两半 / **route 与 openFolderId 永不背离（不变量）** / 打开后切 Tab 回该 Tab 根 | 设计到位，含不变量断言 |
| 仪器测试（Keystore） | 最近一次 `TEST-pangguai-qa(AVD) - 15.xml`：**tests=3 failures=0 errors=0**（22:22:10） | 通过 |
| 篡改用例改进 | 已从"改末尾 base64 字符"改为**解码后中间字节 `xor 0x01`**，并断言 `tamperedBytes != bytes`、`sealed != tampered`；自带 per-test alias（`store(alias)`）与 `@Before/@After` 的 `deleteEntry(alias)` 清理 | **真实改进**（末尾字符改动可能不改变有效比特而假通过） |
| "连续 3×3/3" | 磁盘上只有**一份**结果 XML（同设备路径每次运行覆盖，mtime 22:22:11） | **无法独立证实**：最近一次 3/3 已验；三次连续属团队自述，若需可证应逐次归档 XML |

## R4-4 撤回与文档一致性

- `deploy/signing/release-v0.1.0.json`：`status = withdrawn-unpublished`，`withdrawal_reason` 指明 `openFolder` 缺陷、**从未公开发布**、GitHub Release 为草稿且已删资产、服务器未登记，并指向 0.1.1。✓
- 根 `README.md` 已同步：`:30` 版本 `0.1.1 (2)`、`:33` 字节 `3,255,068`、`:34` SHA-256 `efd976dd…`、`:35` 证书 `52:F5:BE…:EA:DA`、`:36` 指向 `release-v0.1.1.json`、`:37` **显式标注 0.1.0（`e53cd024…`）已撤回、从未发布、请勿安装**。✓
  → P1-4 条件①（显著披露未加密通道）与"公示最终 APK 哈希+证书"两项在 0.1.1 上**仍然满足且数值正确**。
- 服务端未登记 0.1.0 → 更新 API 不会把已撤回包分发给任何客户端；且 `versionCode 2 > 1`、证书同源，后续升级链完整。

## R4-5 新增 P2（不阻塞）

| # | 项 | 说明 | 建议 |
|---|---|---|---|
| R4-A | `dist/` 仍存 `PangGuaiShengHuo-Community-v0.1.0.apk`（`e53cd024…`） | 已撤回件与正式件同目录，存在取错文件风险（README 已标注勿装，缓解但不消除） | 移到 `dist/withdrawn/` 或删除 |
| R4-B | `dist/pangguai-server-0.1.0.tar.gz`、`-0.1.1.tar.gz` 无哈希登记 | 两份同尺寸不同哈希（`9f99151e…` / `a7562204…`），无记录可对 | 纳入发布记录或移出 dist |
| R4-C | 仪器测试只留最后一次 XML | "连续 3 次"不可复核 | 每次运行归档 `androidTest-results/<run-id>/` |

Round 2/3 挂账 P2（`ruff format`、Alipay SDK 许可/THIRD-PARTY、`--skip-health`、`startService`、`ClipData`、`channel` 未用参数、`isExpired` 不覆盖 VERIFYING、`FakeAlipayBridge` 在 src/main、`credentials.env` 明文）本轮未见变化，继续挂账，均不阻塞。

## R4-6 v0.1.1 最终签署

**PASS —— 同意发布 v0.1.1（versionCode 2）。**

- 制品：`efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07` / 3,255,068 B / v2+v3 / 证书 `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`。
- 增量缺陷（文件夹点击无响应）**已真实闭合**，迁移完整、含不变量测试；97/0 与仪器 3/3 经我复核。
- v0.1.0 撤回记录与 README 标注一致，无私网分发路径（GitHub 草稿、未上传服务器）。
- 发布时须继续**同时公示**上列 APK SHA-256 与证书 SHA-256；不得宣称"已加密/安全"。

**未验证（与 R3-8 相同的诚实边界，不得宣称已验证）**：该 release 包未由我在物理机安装运行（README `:64` 亦声明为模拟器仪器测试）；未发起真实支付宝交易；未与真实上游联调；部署脚本未在服务器执行；未做可复现构建比对；依赖 CVE 仍为 unknown。

**审计员签署：code-auditor · 2026-12-20 22:35 +08:00**（本签署只对上述哈希与 R4-1/R4-2 所列源码快照成立）

## R4-7 仓库状态变化复核（会话期间新增提交）

本轮发现仓库已产生 **HEAD**（前几轮为 unborn），因此 Round 1 "无 Git 历史泄漏面" 的前提已失效，必须重查：

| 检查 | 结果 |
|---|---|
| HEAD | `32174324364f251aaba87edd821f351b1f2a7c5c` — "feat: 胖乖生活社区版 v0.1.0 — 客户端 + 同步/更新后端 + 审计与部署材料" |
| 跟踪文件数 | 325 |
| 索引中的敏感路径（keystore/apk/dist/.venv/.work/.tools/credentials） | **0 条** |
| `git rev-list --objects --all` 中的密钥/证书/APK/dist blob | **0 条** |
| 结论 | **历史与索引均干净**；`.gitignore` 的 `*credentials*.env`、`.kotlin/`、`*.apk`、`*.p12` 等规则已生效 |

顺带确认我 Round 2 挂账的许可项**已整改**：`app/src/main/assets/THIRD_PARTY_NOTICES.md` 如实列明 AndroidX/Kotlin/OkHttp/Miuix/ZXing 为 Apache-2.0，并把 `com.alipay.sdk:alipaysdk-android 15.8.43` 标注为**闭源、随 AAR 按支付宝开放平台开发者协议分发**，未虚构开源授权；同时声明发布包不含上游签名密钥。→ 该项 P2 关闭。

**新增 P2（provenance，不阻塞发布但应在公开发布前处理）**：
- **v0.1.1 的源码尚未提交**：HEAD 仍是 0.1.0 快照；`app/FolderNavigation.kt`、`app/src/test/.../FolderNavigationTest.kt` 为**未跟踪新文件**，`app/build.gradle.kts`（版本号 2/0.1.1）、`README.md`、`.gitignore`、`docs/architecture-android.md`、`release-v0.1.1.json`、`KeystoreSecretBoxTest.kt`、`PangGuaiViewModel.kt` 等 12 个文件为已修改未提交。
  → 后果：已发布的 `efd976dd…` **无法对应到任何提交**，日后无法证明"哪个源产出该二进制"。建议：提交并打 tag（如 `v0.1.1`），把 commit id 写进 `release-v0.1.1.json`，再对外发布。
- 项目自身 `LICENSE` 仍缺失（若为专有交付、有意"保留所有权利"，建议在 README 明示，避免被默认解释）。
