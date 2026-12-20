# 审计证据索引 · Round 1（稳定面）

> 本文件让审计结论**可复算**：任何人按 §4 依次执行，应得到 §3 的相同输出。
> 所有结论绑定 §2 的 SHA-256 快照。快照为**临时基线**（Android 侧仍在整改，`audit/ui/**` 审计期间新增）。

---

## §1 扫描规则表（凭据/PII）

实现：`audit/code/tools/scan_secrets.py`。三路判定：**形态正则 + 香农熵 + 敏感变量名**；
命中值一律**脱敏输出**（首 3 字符 + 末 2 字符 + 长度），报告中不复述任何真实秘密。

| 规则 | 目标 | 级别 |
|---|---|---|
| `PRIV_PEM` / `PRIV_PKCS8` | `-----BEGIN * PRIVATE KEY-----` | P0 |
| `ALIPAY_PRIVKEY_ASSIGN` / `ALIPAY_PUBKEY_ASSIGN` | `app_private_key` / `alipay_public_key` 长字面量 | P0 / P1 |
| `SECRET_ASSIGN` | `app_secret`、`aes_key`、`hmac_key`、`api_key`、`iv` … 带引号字面量 | P1 |
| `TOKEN_ASSIGN` | `auth_token`、`refresh_token`、`update_token`、`jwt_secret` … | P1 |
| `SSH_PASSWORD_ASSIGN` | `root_pass*`、`ssh_pass*`、`sudo_pass*`、`server_pass*`、`deploy_pass*` | P0 |
| `PASSWORD_IN_URL` | `scheme://user:pass@` | P0 |
| `SSH_PRIVATE` | `sshpass -p` / `echo … \| ssh` | P0 |
| `KEYSTORE_PASS` | `storePassword` / `keyPassword` | P0 |
| `ALIPAY_2088` / `ALIPAY_PID` | 支付宝 2088 商户号 / `alipay_pid` | P1 |
| `AWS_KEY` / `GH_TOKEN` / `SLACK_TOKEN` / `JWT` | 云厂商与平台令牌形态 | P0 / P1 |
| `HEX32` / `B64_BLOB` | ≥32 hex / ≥40 base64，**熵阈值 3.4 过滤** | P2 |
| `CN_MOBILE` / `CN_IDCARD` / `EMAIL` / `PRIVATE_IP` | 个人信息与内网地址 | P1 / P0 / P2 / P2 |

**降级规则**：命中值含 `change_me|example|sample|dummy|fake|synthetic|your-|xxx|redacted|todo|test|fixture|demo` 等占位标记时，非 P0 规则降为 `P3-placeholder`，不计入泄漏。P0 规则永不降级（宁可误报）。

---

## §2 快照（SHA-256 + 字节数）

采集命令见 §4.1，采集时刻 `2026-12-20T21:31:42+08:00`。

### §2.1 仓库状态

| 项 | 值 |
|---|---|
| `git rev-parse HEAD` | **unborn**（无任何提交） |
| `git ls-files`（已跟踪） | **0** |
| `git ls-files --others --exclude-standard` | **232**（审计起始 229；`audit/ui/**` 审计期间新增 3） |
| 文本文件实扫 | **204**（跳过 25 个非文本/超限：12 PNG、1 JAR、其余二进制） |

### §2.2 后端（`server/`）

```
9c53931c33fd50eaf196903f2cdbcbdf742bb35e884efc3a905df7237287b3e8   10623  server/pangguai_server/security.py
cfdacd312e790d2212286fc6c5129c268f58e23edaf7acad74fc4f70121d6c67   26371  server/pangguai_server/sync.py
79ec6c9fa7503e71fe5a85d7f7edfd68dec3b6e137f71faa7b47cb84ed673324    3318  server/pangguai_server/hlc.py
5a22d87545ac6b9041e41ca5ecfff3d5009331fef203cebfd15a8ac86738f675   18322  server/pangguai_server/config.py
37febb56b027462d1cb24d320593e50dc4f7502415efa18988166a15d13b9395    5226  server/pangguai_server/app.py
5af024dbc35c7e434ece6fe313feb4b5c2c7f303969560d74817c6d75eafbb98    3957  server/pangguai_server/db.py
67450edbcdc915207c461f9063fac650e12be8e58dafcbcd82773026c058de99   13652  server/pangguai_server/upstream.py
a55c4fb93fe764b3c8b9408d4f472c2299ab1434cfddef0e712d183eecffc4fa   16172  server/pangguai_server/releases.py
6ebec738e5cfba45f8462df616a4ffd9b045981bdd6569047e22a4c51badc094    4218  server/pangguai_server/apk.py
6c895b3d87f45bb443c6c795bbb1edbe97ef51ec86f72faacc4f82b447c858ef    9879  server/pangguai_server/models.py
31695c64a670e46ce2ace2f9ccb79f8d06736f93113bbc93ad6f13248d1a0f81    2434  server/pangguai_server/errors.py
21043f1d031f718a0971f7b337f216731b84f33882fd54ff0e32c1f74e010698    7843  server/pangguai_server/api/auth.py
36933ad923086ff9583778985ca13115862e832e612e62db90a32f6d5e925e9f    4576  server/pangguai_server/api/admin.py
060b960b5a749873612c291c4bce1b493395bb61353805efb646408928af4128    1227  server/pangguai_server/api/health.py
fb2857636cc00085ee393e442a52ea226c962e980d03a4e908d68eb5fe26cc55    1082  server/pangguai_server/api/downloads.py
643753d9f48d20bc0f9ad7c7b5e02d6faf206c223de0754b708a6af26c18af0a    1371  server/pangguai_server/api/update_api.py
89cbc81c2602433907d3ea0c6c60be0f2d0251e5a8160850c9bab9bdc068758f    1184  server/pangguai_server/api/sync_api.py
1fd149bd879ee11e20633a9f5a33326d8ea0d29ee97aefb324a6bcebbc2df972    1324  server/pangguai_server/api/me.py
0b2af5a4fbeba6e7d30515213c9ba194abbe772fcc39e546f82801936e7b17c3    2729  server/pangguai_server/api/helpers.py
82b3491d4caaae828165716df5eb3bef1d3357276e359e2d29a2272b0ad122e9    4605  server/tests/test_contract.py
85a80c25b501aa3b49b702abaf4e4c39a66a2ebf9600f8bc33617e79cdd0f05d   16387  server/README.md
2f6b590be29b19cae821b0182e218591dcec98b388bbac51be64ab5eee75d8be     179  server/requirements.txt
```

### §2.3 契约与文档

```
983da020ba6a98432f44c758fd56635fc6c44b1a29f89079fa52e96abb6f3402   37213  docs/contracts/openapi.yaml
42c085b2e40751f780507a0e9ffae8b8b5ab41a3c7cc6fd85bff050aac254aa0   12767  docs/contracts/sync.md
```

### §2.4 部署

```
88f83035612c0fad20a5beab01dbb3ff8ffa2e812af963ec90c2d0a8d075b37c    7454  deploy/scripts/deploy_release.sh
e73c6a57cb2f31b824137bd5f4d76898d22ea3ec946ce4792172d2937df05374    2103  deploy/scripts/rollback_release.sh
896ceb70929eb82c6205b530813aa88b4cd6e5801cfd3f95eb1215af217b832d    3278  deploy/scripts/nginx_install_prefix.sh
b1d34d47dd14cc87d919d51a3ed7f18b448c310af44d56f73ace833c562ffdfc    2005  deploy/scripts/nginx_remove_prefix.sh
61f95e5589551458634ad96b4d929bf1e9d1ad14386a759842738aba60f1f365    3242  deploy/scripts/verify_deployment.sh
7461346258c85276cdf9a1b5c019b6af3f6c0f68535045ed294fb055b43e5dfe    1737  deploy/systemd/pangguai-community.service
efa8b9c36d35cbdcac89c67491f1decc27adcfe3a8fc06ec7fda0c3e8387230d    2440  deploy/nginx/pangguai-community.location.conf
3a034b93de41cd1404399dc9773c3ec5dc55ecd54628c96ef50e0c87464545a6    2835  deploy/env/pangguai.env.example
c0663487925a8179f877e29159b4eabb1086478551eb41f762ca5bf62597ed72   10588  deploy/deploy-plan.md
```

### §2.5 Android 构建配置（本轮仅登记，终审复核）

```
2effb086ceb5ea4a2b2a4e77c0e851e17dc64bfab94dd375b12f1412bfd2f2b6    7383  app/build.gradle.kts
719f0f67ed88f74ea3e8c595cc2413bdd7392ee8800c13091f3ff5d1c7078ab6     736  app/src/main/res/xml/network_security_config.xml
ca0d8b1c88e0d0c7f546b2714e0324c576f94b3357a09ece3d6c4244d04f9306     790  app/src/debug/res/xml/network_security_config.xml
```

### §2.6 根配置

```
4144bd0e9a8573a44fe6327782bab15d97441d1e12729265e1a06f822fa3aca9     392  .gitignore
553ca35f29ab15eb47aeb83d1e5767d289361eb1593d1ab89bdd33e22844af42     853  README.md
```

### §2.7 审计工具自证

```
33800f6efb0e05f4beacc67d13c9edad91204dcdb76b0ff9d35495787de413b3    9779  audit/code/tools/scan_secrets.py
542d8c4ef907a7476568fa9bc12e4714b96690170d4ed3afdbe945ecfe452e56    1797  audit/code/tools/dump_openapi_props.py
97dd8b289b36b9d08f1ee7b8afa3d19e4d4a699e450ae6c61193afd425399a22    2170  audit/code/tools/probe_update_param.py
979bae1717bfb22ebc101502be59a31af524cb13c632f9b8d836fb4911ac5962     926  audit/code/tools/probe_health_schema.py
```

---

## §3 命令与输出（可复算）

工作目录：`<repo>` = `E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community`
Python：`server\.venv\Scripts\python.exe`（CPython **3.15.2**）

### §3.1 凭据扫描（P0 门）

```
> .\server\.venv\Scripts\python.exe audit\code\tools\scan_secrets.py --repo . --out .work\code-auditor\secrets-committed.json
{
  "scanned_text_files": 204,
  "skipped_non_text": 25,
  "committed_files_scanned": 204,
  "hits_total": 149,
  "by_severity": { "P0": 6, "P1": 23, "P2": 113, "P3-placeholder": 7 },
  "by_rule": { "KEYSTORE_PASS": 6, "CN_MOBILE": 19, "TOKEN_ASSIGN": 8,
               "PRIVATE_IP": 6, "B64_BLOB": 73, "HEX32": 36, "SECRET_ASSIGN": 1 }
}
```
**逐条归因结论**：`P0=6` 全部为 `app/build.gradle.kts` 的 Kotlin 类型标注/变量引用（行 17/19/33/35/69/71），**非字面量秘密**；`P1` 为 `ACCESS_TOKEN_OPAQUE` 类占位与合成手机号；`P2` 为哈希/路径/文件名。**真实凭据命中 0**。

### §3.2 后端测试基线（复核“149 passed”声明）

```
# 默认（无真实 APK）
> cd server; $env:PYTHONDONTWRITEBYTECODE="1"; $env:PYTHONPATH="."
> .\.venv\Scripts\python.exe -m pytest -q -p no:cacheprovider
148 passed, 1 skipped in 20.66s
SKIPPED [1] tests\test_apk.py:81: set PANGGUAI_REAL_APK to validate the reader against a real APK

# 指向仓库外官方 APK 后
> $env:PANGGUAI_REAL_APK="E:\ProjectData\Deepseek-Harness\PangGuai\胖乖生活 - 官方版.apk"
> .\.venv\Scripts\python.exe -m pytest -q -p no:cacheprovider
149 passed in 29.32s
```
**判定**：`server/README.md:237-248` 的两个数字**均被我独立复现**，表述准确（默认 148+1，设变量后 149）。用时差异（20.66s/29.32s vs 文档 20.44s/16.60s）属机器差异，不影响结论。

### §3.3 P1-1：验收探针参数名错误（决定性证据）

```
> .\server\.venv\Scripts\python.exe audit\code\tools\probe_update_param.py
{"openapi_param_name": "version_code"}
{"case": "verify_deployment.sh spelling (versionCode)",
 "url": "/api/v1/app/update?platform=android&channel=stable&versionCode=0",
 "status": 422, "error_code": "validation_failed", "has_latest_key": false}
{"case": "contract spelling (version_code)",
 "url": "/api/v1/app/update?platform=android&channel=stable&version_code=0",
 "status": 500, "error_code": "internal_error", "has_latest_key": false}
{"healthz_plain_keys": ["database","status","time","uptimeSeconds","version"],
 "healthz_verbose_keys": ["config","database","status","time","uptimeSeconds","version"]}
```
第二条的 500 是**空库（无表）**导致，恰好是 §3.4 的证据；在已迁移库上它返回 200。

### §3.4 P1-2：缺表时 healthz 仍报 ok

```
> .\server\.venv\Scripts\python.exe audit\code\tools\probe_health_schema.py
{"healthz_status": 200, "healthz_body_status": "ok", "healthz_db": "ok",
 "app_update_status": 500, "app_update_error": "internal_error"}
```
服务端 stderr（仅服务端可见，客户端只得到 `internal_error`）：
`sqlite3.OperationalError: no such table: releases` → `releases.py:346 check_update`。
**判定**：`healthz` 的 `database:"ok"` 只证明连接可用，**不证明 schema 存在**；`deploy_release.sh:163-171` / `rollback_release.sh:62-68` / `verify_deployment.sh:42-49` 均以此为唯一健康门。

### §3.5 契约：文档侧响应字段（与实现逐端点比对）

```
> .\server\.venv\Scripts\python.exe audit\code\tools\dump_openapi_props.py docs\contracts\openapi.yaml
GET  /api/v1/healthz                    -> [config, database, status, time, uptimeSeconds, version]
POST /api/v1/auth/exchange              -> [accessToken, device, expiresIn, refreshExpiresIn, refreshToken, tokenType, user]
POST /api/v1/auth/refresh               -> （同上 7 项）
GET  /api/v1/me                         -> [devices, serverTime, settings, user]
POST /api/v1/sync/push                  -> [deviceId, entities, normalized, results, serverRevision]
GET  /api/v1/sync/pull                  -> [folders, hasMore, history, nextCursor, placements, serverRevision, since]
GET  /api/v1/app/update                 -> [channel, currentVersionCode, latest, platform, serverTime, updateAvailable]
POST /api/v1/admin/releases             -> [release]
GET  /api/v1/admin/releases             -> [releases, serverTime]
POST /api/v1/admin/releases/{id}/yank   -> [release]
POST /api/v1/admin/releases/{id}/restore-> [release]
HEAD /api/v1/releases/{id}/download     -> headers-only（无 JSON schema）
GET  /api/v1/releases/{id}/download     -> 二进制（无 JSON schema）
```
**比对结果**：与代码 `jsonify` 键**逐一一致**；唯一差异是 `healthz.config` 的条件返回（P2-3）。路由集合：Flask 13 条规则 ↔ OpenAPI 13 条路径、14 个 operation，**完全一致**。

### §3.6 忽略规则实测

```
> git check-ignore -v --no-index <path>
.work/probe.txt              -> .gitignore:2:.work/
.tools/probe.txt             -> .gitignore:3:.tools/
server/.venv/probe.txt       -> server/.gitignore:2:.venv/
server/var/probe.txt         -> server/.gitignore:3:var/
app/build/probe.txt          -> .gitignore:11:**/build/
local.properties             -> .gitignore:10:local.properties
.kotlin/sessions/x.bin       -> NOT IGNORED        <-- P2-11
audit/code/round1-report.md  -> NOT IGNORED        <-- 预期：审计产物应入库
audit/ui/round1-report.md    -> NOT IGNORED        <-- 预期
deploy/foo.bak.20260101      -> NOT IGNORED
```

### §3.7 全仓 SQL/注入面核查

```
> Select-String -Path server/pangguai_server/**.py -Pattern 'text\(|execute\(\s*["'']|f"SELECT'
health.py:20   value = connection.execute(text("SELECT 1")).scalar_one()   # 常量，无拼接
db.py:34,36,37 PRAGMA journal_mode / foreign_keys / synchronous            # 常量
db.py:35       PRAGMA busy_timeout={int(settings.sqlite_busy_timeout_ms)}  # int() 收敛
```
**无**字符串拼接 SQL、无 `%s`/`.format(` 注入面。

---

## §4 复算步骤

### §4.1 采集快照

```powershell
cd <repo>
$files = @('server/pangguai_server/security.py', ...)   # 见 §2 列表
$files | ForEach-Object { "{0}  {1}" -f (Get-FileHash -Algorithm SHA256 $_).Hash.ToLower(), $_ }
git rev-parse HEAD                                  # 期望：fatal / unborn
git ls-files | Measure-Object                       # 期望：Count = 0
git ls-files --others --exclude-standard | Measure-Object   # 审计时 232
```

### §4.2 复算全部探针

```powershell
cd <repo>
$env:PYTHONDONTWRITEBYTECODE="1"
.\server\.venv\Scripts\python.exe audit\code\tools\scan_secrets.py --repo . --out .work\code-auditor\secrets-committed.json
.\server\.venv\Scripts\python.exe audit\code\tools\dump_openapi_props.py docs\contracts\openapi.yaml
.\server\.venv\Scripts\python.exe audit\code\tools\probe_update_param.py
.\server\.venv\Scripts\python.exe audit\code\tools\probe_health_schema.py
cd server; $env:PYTHONPATH="."; .\.venv\Scripts\python.exe -m pytest -q -p no:cacheprovider
```

**注意**：`probe_*.py` 会在 `.work/code-auditor/` 下 `mkdtemp` 建临时数据目录（已 gitignore），不触碰产品文件、不使用生产库。

---

## §5 反向证据（“查过但确认不存在”）

列出这些是为了让“零命中”可被质疑与复核，而不是让读者只看到结论。

| 已排查 | 方法 | 结果 |
|---|---|---|
| Git 历史中的秘密 | `git rev-parse HEAD` / `git ls-files` | 无提交，无历史面 |
| 二进制中的明文秘密 | 25 个非文本文件跳过（12 PNG + 1 JAR + 其余）；PNG 为界面截图，JAR 为 Gradle wrapper | 未做二进制 `strings` 级扫描；**属未覆盖项**，见 §6 |
| 真实上游 appSecret 是否被报告复制 | 全目录 grep `appSecret=` + `SECRET_ASSIGN` + 熵 | 仅结构描述与 `<REDACTED_*>` 占位 |
| 服务器口令是否在部署文档 | grep `root_pass`/`ssh_pass`/`sshpass`/`user:pass@` | 0 |
| 签名私钥文件 | grep `*.jks|*.keystore|*.p12|*.pem|*.key` + git check-ignore | 文件 0；规则已忽略 |
| `.work/re/**` 的 APK 字符串库是否被提交 | `git ls-files --others --exclude-standard` 按目录统计 | `.work/` 整体被忽略，**未进入候选集**（含 44MB `dex_strings.txt` 等） |
| 服务端错误是否回显内部 | 读 `errors.py`+`app.py`，并实测 500 响应体 | 仅 `internal_error`，无堆栈/路径 |
| 越权（跨账号读写） | 读所有数据访问点 + 跨账号用例 | 全部带 `user_id` 过滤 |

---

## §6 本证据集的已知局限

1. **未在生产主机复算**：所有部署结论来自静态审查 + 本机 nginx 样本（`.work/build/nginx-sim/jmcomic-account.conf`），**未 `ssh`、未 reload、未执行任何 deploy 脚本**。
2. **二进制未做 `strings` 扫描**：`gradle-wrapper.jar` 与 12 张 PNG 只按类型排除，未解包检索。若要求“全资产零命中”，需补 `strings`/OCR 级检查（终审可选项）。
3. **真实上游未打通**：无真实 `appSecret`，故签名公式只与单元测试向量自校，未与真实服务端对拍。
4. **`audit/ui/**` 非本人写域**，其内容与结论不在本证据集效力范围内。
5. **快照会漂移**：`audit/ui/**` 已在审计期间新增 3 个文件；Android 侧仍在整改。**终审必须重取 §2 全部哈希**，本报告不得沿用到 Android 终态结论。
6. **依赖 CVE 未核**：本轮无 CVE 数据源，`requirements.txt` 与 `libs.versions.toml` 的已知漏洞状态为 **unknown**（不是“无漏洞”）。

---

## §7 Round 2（终审）快照补充 · 2026-12-20 22:05 +08:00

### §7.1 制品（我方独立计算）

```
1db0ee2c35030c76deb666c4deffe65271a98906cdd1de9948a7ca5e12385ec9    3215446  app/build/outputs/apk/release/app-release.apk
fbb30046aa45b532b33e84208d8dce1320d57aa0c612d36525eff833daf9d390   23667536  app/build/outputs/apk/debug/app-debug.apk
```
签名：两者同一签名者 `CN=Android Debug`，证书 SHA-256 `302bff4c6660930a025a1864c6616d6f9f0edd45ad8bc7f6f0d02442499a6fcd`（v2=true，v1/v3=false）。

### §7.2 Android 源码（终审基线）

```
b479e6d330903ddea64f931ef4f67889f6cf0624e62760debb236fec4a2c158f        7419  app/build.gradle.kts
ff3c95ce6e79097c858aae11011f8da8c82122baec53d16f76c436a86477ba5e        3385  app/src/main/AndroidManifest.xml
719f0f67ed88f74ea3e8c595cc2413bdd7392ee8800c13091f3ff5d1c7078ab6         736  app/src/main/res/xml/network_security_config.xml
a7724e25a083dc7ff89d9820ffa4f86efb7927f5d64ed7ec8fdc5d26fe6ebf02         189  app/src/main/res/xml/file_paths.xml
5266380b8784ee72cee298f1236079cd746544374561af371ba9ac0f3e61d6bb        2402  app/src/main/kotlin/.../MainActivity.kt
baba883f0b753100bde42ffef33a16a8feded137a801ed330595f81b5cf43d92        8470  app/src/main/kotlin/.../app/AppContainer.kt
ab7c319081bc82b143c6695102a4eb7fb0e7a6a29f56d742cc89df23a2a0535e        2108  app/src/main/kotlin/.../app/PangGuaiApplication.kt
d9643034b323dd7b3da6bf3ce44f1569e39d4191426d3e56c11d87d1eb9612a7        3838  app/src/main/kotlin/.../app/AndroidHost.kt
6c591ed7c76c81bab9321c95b766466379c2b694c9359b5cc98998baee8f2d78        6142  app/src/main/kotlin/.../app/alipay/AlipayBridge.kt
2ff31a1084e325a62720f7e7efdea1c4b78252aebf82e1b567ff63f8dbe2258d        9407  app/src/main/kotlin/.../data/update/UpdateRepository.kt
7c0b716c2f16816df5681dffd356db6885d7e698cadf071c87c1d4c835310983        5688  app/src/main/kotlin/.../data/local/secure/SessionVault.kt
84dafce09ff573c8f45fbf0cc27b425aedf03c66e8f1051bbdf48dae47ca6f0f        3215  app/src/main/kotlin/.../core/crypto/SecretBox.kt
458057c243c8d854496c5fcdc8bef8ea7dce3975caca9c74daeb4470a8a1e401        2626  app/src/main/kotlin/.../core/log/PgLogger.kt
58b80f58868504834d2a3f655a855d09b9ccf43266636f49aab94f4eb653c066        3719  app/src/main/kotlin/.../core/hlc/HybridLogicalClock.kt
38bd21ff19425e2277e940ce7bb011043d6115a0bb0f5a2f25fd336807771e93        8957  app/src/main/kotlin/.../domain/payment/PaymentStateMachine.kt
abc44538752258b5ad5acdb4b521454421121f47e1c2f0c88318b60c2a63ee55        8056  app/src/main/kotlin/.../data/sync/SyncEngine.kt
505ec9e46b0789addaa5fb87f6bbd0313e5aaac125ee5f1eb87ca84b19e8af21        4062  app/src/main/kotlin/.../core/util/Outcome.kt
```

### §7.3 后端/部署（终审基线，含本轮修复）

```
ea77ff321585788fb1fa092d23670c2c4d6730606f0a7f8b9430ca7aec19ebbc        2205  server/pangguai_server/schema.py
b570e660265ea6cae58f784a31a0084510f4005fb35b369195f9007b6795604f        1745  server/pangguai_server/api/health.py
d794b48531d0996f0227e287dddd2946f1ce89e55759146d9628514c2e100e5b        4212  server/pangguai_server/hlc.py
883cfb11fa4b9f8e12b2aa231fdb5619c31dc2a1913d4f9a072f22c59a951f2b       26900  server/pangguai_server/sync.py
773dc7a5eff81e6200c8bf0ac30e273efb2076a0a7eb77775e36772bf96058a2       18713  server/pangguai_server/config.py
9ab1542ece5413cff2553967e92e332006142004b07f867c7ba58b7b89aa3b9b       38088  docs/contracts/openapi.yaml
9178968293eeee1ffea71d30dd122eddf9e3bf834e895032add5cc4073d8a46d       11338  deploy/scripts/deploy_release.sh
4f4db14162e82b3076ba1ef2c7312ec0ab359b92e086fb586b2e87a8e04b19d5        5995  deploy/scripts/verify_deployment.sh
3b2bdb68e1f34eb055455c9b058f5bb691c25576adb28550ddda0983ad05f23d        4322  deploy/scripts/nginx_install_prefix.sh
fb67c5c3da06115fbb8cd707dd64333df3d0d8c53a9e64c0a3b7ebc8774396a3        6455  deploy/scripts/nginx_insert_include.py
e170cc68b52c7d4493579f4d1e5d7753617b47fe7aecee97d09395b7ac02c4a8        3501  deploy/env/pangguai.env.example
```

### §7.4 源码↔制品对应关系（重要限定）

`app/build.gradle.kts` mtime **21:36:31**、`AndroidManifest.xml` **21:38:28**，release APK mtime **21:42:13** → **顺序成立**（APK 晚于两处源码改动）。
但：**未做可复现构建比对**（未重跑 `assembleRelease` 后比哈希），故「该 APK 由该源码逐字节产出」只有 mtime 支持，属**未实测**。
另外 Round 1 快照（21:31）早于 architect 21:36–21:38 的改动，故 Round 1 的 `build.gradle.kts`/`AndroidManifest.xml` 哈希**已被取代**，勿再引用。

### §7.5 未完成的独立执行

`gradlew :app:testDebugUnitTest --offline` 在审计窗口内未结束（后台任务超时未回），**未取得我的终端输出**；85/0 结论来自 `app/build/test-results/testDebugUnitTest/*.xml`（`testsuite` 计数，时间戳 21:40:53–21:40:58）。属制品证据，非我的执行证据。

---

## §8 Round 3（整改复验）快照 · 2026-12-20 22:20 +08:00

```
7e557e87dd41cdd31eddbf18f3599dc2fdea79f92acf60aecc735e4abd6a25ce      9514  app/build.gradle.kts
6bd957ed118765ed858519fa54fcadd003ab91a780b024951b9cc18f6196f43d      3657  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/core/crypto/SecretBox.kt
fe13efeb1da342ac289e121576bf56f26323bed3312d23a96096ffd5ef95fc3f      5952  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/data/local/secure/SessionVault.kt
964c0b5b2531c435505dc48b6f3276ce8ea4e1501a58585ca27704f6bf8c59b2      5071  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/core/hlc/HybridLogicalClock.kt
1016a0b26ece06d0ab3b55668b221ac2ee44c10f774d8729e3212b2cc1e8db77     12047  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/data/sync/SyncEngine.kt
aef764382fdb80debad8d97f97ec732965f860ee7821d429f08838f000d9d5c9      8915  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/data/remote/http/JsonHttpClient.kt
3c83f0ec2dfecad95f70d723f1521bdb06c1854e838081e149e294c28b9c19b7      4526  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/core/util/Outcome.kt
d6c4ea651d0c2394758959de8719a81dc27c114ac65d9f944b9e4cbe98c7df62      9062  app/src/main/kotlin/io/github/luotianhao21/pangguai/community/app/CameraScanner.kt
d798c272a28c9c42f8173d35f8ad61fd8c3159013d5360f952ec18f41363b7dc      3510  app/src/androidTest/kotlin/io/github/luotianhao21/pangguai/community/KeystoreSecretBoxTest.kt
8eab266f58d62183f110f853fcbb553d1c1238f8a705ba8061e734a2ad424cf2      7318  deploy/scripts/create-release-keystore.ps1
3e70a695b20727928123c871abd3928e97f0d7a7b18232e33c2f974abf43403b      2224  deploy/signing/release-certificate.json
033592adadbe7644cfbf1f999033c69071508a79a85b0dcfde38d2a4e06942e1      3755  deploy/signing/README.md
1f12cb1a545a98a6d2dc4eed5f69ca582d7dd45d9f61f428a17c6219d29953c7     17086  docs/architecture-android.md
4144bd0e9a8573a44fe6327782bab15d97441d1e12729265e1a06f822fa3aca9       392  .gitignore
```

制品：

```
7cc52f89fbb121f44301886141d05d759fe9a2dd160a61f1246c94ff2610e233    23875436  app/build/outputs/apk/debug/app-debug.apk
77dd8de8846018884a3485e846484bdc85d30148a9335ca0197b81817ac7a091    17109155  app/build/outputs/apk/staging/app-staging.apk
e53cd024b5b7e19d41b1dd48cf7e8b601cf04301b3b302632b7bd86d51eb60bf     3255081  app/build/outputs/apk/release/app-release.apk
06c90ee142ddb0a53c7302b93aaacd5d8dccf0dce7b1e49c9c06323fcebcf884     1108764  app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

- release 证书指纹（deploy/signing/release-certificate.json 记录值，待用正式包本体比对）：52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA
- instrumentation：pp/build/outputs/androidTest-results/connected/debug/TEST-pangguai-qa(AVD) - 15.xml → tests=3 failures=0 errors=0 skipped=0（21:57:22）
- 单测：pp/build/test-results/testDebugUnitTest → 10 类 91 tests / 0 fail / 0 err
- 说明：pp-release.apk 仍是上一轮 debug 签名产物，**不代表**正式包；正式包到达后须重取本节全部制品哈希。
