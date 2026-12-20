# PangGuai 社区版服务端（Flask）

账号同步（文件夹 / 首页设备 / 历史）+ 上游胖乖账号证明交换 + APK 更新分发。  
运行形态：Python + Flask 应用工厂 + SQLAlchemy 2 + Alembic + SQLite（WAL）+ Gunicorn。

契约文档在仓库根目录：

- `docs/contracts/openapi.yaml`：全部 HTTP 接口、字段、错误包络与示例
- `docs/contracts/sync.md`：HLC 字段级 LWW、幂等、墓碑、revision 游标、文件夹归一
- 可执行示例：`server/tests/fixtures/api-examples.json`（服务端测试会回放）

> 服务端**不签名** APK，也**不接触**胖乖密码。账号密码只发生在客户端与胖乖官方之间；
> 客户端把短期证明交给本服务，服务端只保留官方稳定 UID 与显示名。

---

## 1. 目录

```text
server/
├── pangguai_server/
│   ├── app.py           # create_app 工厂、错误包络、安全响应头、请求日志
│   ├── config.py        # 全部配置来自环境变量；启动期安全校验
│   ├── db.py            # SQLite WAL / busy_timeout / foreign_keys，请求级 Session
│   ├── models.py        # users/devices/tokens/sync_state/folders/placements/history/releases
│   ├── security.py      # 不透明令牌、SHA-256 存储、轮转、重放检测、设备撤销
│   ├── upstream.py      # UpstreamVerifier 协议 + 真实 HTTP adapter + 注入式 fake
│   ├── sync.py          # HLC 字段级 LWW、幂等、墓碑、归一、增量游标
│   ├── releases.py      # APK 校验/发布/下架/更新检查/下载路径
│   ├── schema.py        # /healthz 的迁移版本与关键表/列 readiness
│   ├── apk.py           # ZIP 结构校验 + 二进制 AndroidManifest 校验
│   ├── axml.py          # 零依赖 AXML 解析器（package/versionCode/versionName）
│   ├── cli.py           # python -m pangguai_server ...
│   ├── migrate.py       # 程序化 Alembic 入口
│   └── api/             # health/auth/me/sync/update/download/admin 路由
├── migrations/          # Alembic 初始迁移 0001_initial
├── tests/               # pytest：157 passed + 1 可选真实 APK 用例
├── alembic.ini
├── requirements.txt     # 运行时锁定
├── requirements-dev.txt # 测试/契约校验锁定
├── pyproject.toml       # 包元数据、Python 版本范围、pytest 配置
├── wsgi.py              # gunicorn 入口：wsgi:app
└── .env.example         # 仅占位
```

## 2. 版本与安装

- 目标运行环境：Debian 常见 **Python 3.11 / 3.12**（`requires-python = ">=3.11,<3.16"`）。
- 本次交付在本机 **CPython 3.15.2** 上完成全部测试；依赖均为纯 Python / 预编译 wheel，无需编译器。
- 固定版本：Flask 3.1.3、SQLAlchemy 2.0.45、Alembic 1.16.5、gunicorn 23.0.0。

```bash
cd server
python3 -m venv .venv
. .venv/bin/activate
pip install -r requirements.txt
cp .env.example .env          # 填入真实值；.env 不入库
set -a; . ./.env; set +a      # 或由 systemd EnvironmentFile 注入
python -m pangguai_server db upgrade
```

本地 Windows 用 `.venv\Scripts\python.exe` 替换 `python3` 即可（gunicorn 仅 Linux 运行）。

## 3. 配置（全部来自环境变量）

完整清单与占位见 `.env.example`。关键项：

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `PANGGUAI_ENV` | `production` | `production/development/testing`；production 强制上游 HTTPS |
| `PANGGUAI_DATA_DIR` | `./var` | 仅放 SQLite |
| `PANGGUAI_DATABASE_URL` | `sqlite:///<DATA_DIR>/pangguai.sqlite3` | 支持绝对路径 SQLite |
| `PANGGUAI_RELEASES_DIR` | `<DATA_DIR>/../releases` | **必须**在 DATA_DIR 之外，启动时校验 |
| `PANGGUAI_UPSTREAM_MODE` | `official` | `official`（已校准）/`profile`（旧 GET 适配）/`disabled`；未配置签名时 exchange 返回 503 |
| `PANGGUAI_UPSTREAM_BASE_URL` | `https://userapi.qiekj.com` | 官方资料接口 base；可空/覆盖 |
| `PANGGUAI_UPSTREAM_PROFILE_PATH` | `/user/info` | 官方资料接口路径；参与签名 |
| `PANGGUAI_UPSTREAM_PROFILE_URL` | 空 | 可选完整 URL 覆盖（profile 模式必填） |
| `PANGGUAI_UPSTREAM_VERSION` | `1.152.0` | `Version` 头且参与签名；空则 fail closed |
| `PANGGUAI_UPSTREAM_CHANNEL` | `android_app` | `channel` 头且参与签名 |
| `PANGGUAI_UPSTREAM_APP_SECRET` | 空 | 官方客户端 `appSecret`；**禁止提交真实值**；空则 fail closed |
| `PANGGUAI_UPSTREAM_UID_PATHS` | `data.id,data.autoId,data.userId,...` | 点号路径，按顺序取第一个非空 |
| `PANGGUAI_UPSTREAM_NAME_PATHS` | `data.userName,data.nickName,...` | 同上 |
| `PANGGUAI_UPSTREAM_PHONE_PATHS` | `data.phone,data.mobile,...` | 手机号解析路径 |
| `PANGGUAI_UPSTREAM_EXPOSE_PHONE` | `0` | 仅 exchange 响应按需返回 `phoneMasked`，不落库 |
| `PANGGUAI_ACCESS_TOKEN_TTL_SECONDS` | `3600` | 访问令牌 |
| `PANGGUAI_REFRESH_TOKEN_TTL_SECONDS` | `2592000` | 刷新令牌；必须大于访问令牌 |
| `PANGGUAI_ADMIN_TOKEN_SHA256` | 空 | 管理员令牌的 SHA-256；空则 admin API 返回 503 |
| `PANGGUAI_ADMIN_TOKEN_SHA256_OLD` | 空 | 轮换期兼容旧哈希 |
| `PANGGUAI_PACKAGE_ALLOWLIST` | `io.github.luotianhao21.pangguai.community` | 逗号分隔包名白名单 |
| `PANGGUAI_ALLOWED_PLATFORMS` | `android` | 平台白名单 |
| `PANGGUAI_ALLOWED_CHANNELS` | `stable,beta` | 渠道白名单 |
| `PANGGUAI_MAX_UPLOAD_MB` | `300` | 单次 APK 上限 |
| `PANGGUAI_SYNC_MAX_CHANGES` | `200` | 单次 push 变更数 |
| `PANGGUAI_SYNC_MAX_BYTES` | `262144` | 单次 push 字节数 |
| `PANGGUAI_HLC_MAX_FUTURE_MS` | `86400000` | HLC `wall` 最大未来偏移（24h），超出 422 `clock_skew` |
| `PANGGUAI_PUBLIC_BASE_URL` | 空 | 设置后更新响应返回绝对下载 URL |
| `PANGGUAI_SQLITE_BUSY_TIMEOUT_MS` | `5000` | SQLite 写锁等待 |
| `PANGGUAI_AUTO_MIGRATE` | `0` | 生产建议保持 0，显式执行迁移 |
| `PANGGUAI_TRUST_PROXY` | `0` | 置于可信反代后设为 1（仅信任 1 跳） |

安全默认值：没有硬编码密钥；数据库、releases、admin 哈希都必须显式配置；
`PANGGUAI_RELEASES_DIR` 落在 `PANGGUAI_DATA_DIR` 内会直接拒绝启动；production 下上游 URL 非 HTTPS 会拒绝启动。

## 4. 数据库与迁移

```bash
python -m pangguai_server db upgrade      # alembic upgrade head
python -m pangguai_server db current
```

- 连接建立时执行：`journal_mode=WAL`、`busy_timeout`、`foreign_keys=ON`、`synchronous=NORMAL`。
- 初始迁移 `0001_initial` 与模型完全一致（测试用 `alembic.autogenerate.compare_metadata` 校验差异为 0）。
- 建议备份方式（在线、不中断写入）：

```bash
sqlite3 /var/lib/pangguai/data/pangguai.sqlite3 ".backup '/backup/pangguai-$(date +%F).sqlite3'"
rsync -a --delete /var/lib/pangguai/releases/ /backup/releases/
```

恢复：停服务 → 用备份替换数据库与 releases → `python -m pangguai_server db upgrade` → 启动。
SQLite 的 `-wal`/`-shm` 不要单独拷贝；`.backup` 已处理一致性。

## 5. 运行

```bash
# Linux / gunicorn（SQLite WAL 适合少量 worker + 多线程）
gunicorn --workers 2 --threads 4 --timeout 60 \
         --bind 127.0.0.1:8000 \
         --access-logfile - --error-logfile - \
         wsgi:app
```

- 只监听回环，由 nginx/Caddy 终止 TLS、限制请求体大小并做限流（应用内不做速率限制）。
- 需要给反代传递 `X-Forwarded-For/Proto` 时设 `PANGGUAI_TRUST_PROXY=1`。
- 健康检查：`GET /api/v1/healthz` 同时校验数据库连通性、`alembic_version` 是否等于迁移 head、
  关键表与列是否可用；未迁移/迁移失败返回 503 `status=degraded`/`schema=not_ready`，
  不回显表名、迁移号或异常文本。部署/回滚门禁必须以 HTTP 200 为通过；`?verbose=1` 才返回非敏感配置摘要。
- systemd 单元与服务器安装由发布代理负责，本目录不提供。

## 6. 管理员令牌与 APK 发布

生成哈希（令牌原文不落盘、不回显）：

```bash
python -m pangguai_server admin-hash '<ADMIN_TOKEN>'
# 输出：PANGGUAI_ADMIN_TOKEN_SHA256=<64 hex>
```

发布（HTTP，适合 CI/远程）：

```bash
curl -fsS -X POST https://<host>/api/v1/admin/releases \
  -H "Authorization: Bearer $ADMIN_TOKEN" \
  -F "file=@app-release.apk" \
  -F "platform=android" -F "channel=stable" \
  -F "notes=社区版 1.4.0" 
```

发布（服务器本机 CLI，直连 SQLite，不需要令牌）：

```bash
python -m pangguai_server releases publish \
  --file dist/app-release.apk --platform android --channel stable \
  --notes "社区版 1.4.0" --published-by release-bot
python -m pangguai_server releases list [--json] [--no-yanked]
python -m pangguai_server releases yank --id 3 --reason "启动崩溃"
python -m pangguai_server releases restore --id 3
python -m pangguai_server releases verify --id 3     # 重新计算 SHA-256
```

校验与不变量：

- 必须是 ZIP/APK，含唯一根 `AndroidManifest.xml`；解析二进制 manifest 得到 `package` / `versionCode` / `versionName`。
- 包名必须在 `PANGGUAI_PACKAGE_ALLOWLIST`；`versionName` 必须是语义版本（`1.4.0`、`1.4.0-beta.2`）。
- `versionCode` 在每个 `(platform, channel)` 上严格递增（含已下架版本）；同字节重复上传返回 409。
- 文件先写 releases 目录临时文件、fsync、`os.replace` 原子落盘，POSIX 下置 `0444`；DB 失败会删除新文件。
- 下载按数据库 id 定位，`HEAD/GET/Range/ETag/If-None-Match` 由 Werkzeug 处理；`ETag` = SHA-256；
  路径永远从登记表解析，用户输入不参与文件路径拼接。
- 更新检查：取该 platform/channel 下未下架、`versionCode > 客户端` 的最高版本；下架后自动回退到上一可用版本。
- 服务端不校验/不生成 APK 签名；签名与发布包构建由客户端/发布代理负责。

> 实测参考：原版 APK 的 manifest 为 `com.qiekj.user` / versionCode 403 / versionName 1.152.0；
> 旧社区版为 `com.srap.wash` / 3 / **1.2**。新构建必须使用白名单内包名与三段式语义版本（例如 `1.2.0`），
> 否则发布会被 422 拒绝。

## 7. 上游账号证明交换

`POST /api/v1/auth/exchange` 接收客户端直接登录胖乖后拿到的**短期证明**：

```json
{"proof": "<短期证明>", "proofType": "access_token",
 "device": {"deviceKey": "android-...", "name": "Pixel 7", "platform": "android"}}
```

已按官方版 `com.qiekj.user` 1.152.0 / 403 校准（`docs/reverse/official/01-identity-auth.md` §1.2、§2.1、§4）：

- 端点：`POST https://userapi.qiekj.com/user/info`；form body 为 `token=<proof>`（`application/x-www-form-urlencoded`）。
- 请求头：`Authorization: <proof>`（**原始 token，不是 Bearer**）、`Version: <versionName>`、
  `channel: android_app`、`timestamp: <epoch 毫秒>`、`sign: <SHA256 小写 hex>`。
- 签名原文（逐字符一致，`encodedPath` 为 `/user/info`）：

  ```text
  appSecret=<K>&channel=android_app&timestamp=<ms>&token=<T>&version=<ver>&<url.encodedPath>
  ```

  本地桩测试会独立重算该串并断言头部签名（不依赖被测函数自证）。
- `timestamp` 使用服务器时钟并参与签名；部署机需保持 NTP 同步，否则上游可能以时间窗拒绝。
- `PANGGUAI_UPSTREAM_VERSION` 默认取官方 1.152.0；官方客户端升级改变 version 时同步更新（参与签名）。
- 响应包络 `{"code":0,"msg":"...","data":{...}}`：`code=0` 成功；非 0 → `401 upstream_rejected`
  （`details.upstreamCode`）。HTTP 401/403 同样拒绝；网络/5xx/非法 JSON → `502 upstream_unavailable`。
- 官方 token **没有 refresh**：上游 token 失效后，客户端必须重新登录胖乖并再次 exchange；
  本服务自己的刷新令牌机制不受影响。
- 身份解析：稳定 UID 取 `data.id`，回退 `data.autoId`/`data.userId`/`data.encodeUserId`；
  昵称取 `data.userName`，回退 `data.nickName`/`data.realName`；手机号取 `data.phone`。
  手机号仅在 `PANGGUAI_UPSTREAM_EXPOSE_PHONE=1` 时以 `user.phoneMasked` 出现在 exchange 响应，
  **不落库、不写日志**。
- 配置全部来自 env：`PANGGUAI_UPSTREAM_BASE_URL` / `PROFILE_PATH` / `VERSION` / `CHANNEL` /
  `APP_SECRET`（均允许留空或覆盖）。`APP_SECRET`、`VERSION`、endpoint 任一为空时
  `upstream_configured=false`，`/auth/exchange` 直接 `503 upstream_unconfigured`，
  **不会发送未签名请求**（fail closed）。
- 禁止跟随重定向、TLS 校验开启、响应上限 64 KiB；`appSecret` 不写日志、不写入响应。
- 旧的通用 GET profile 适配保留为 `PANGGUAI_UPSTREAM_MODE=profile`
  （`Authorization: Bearer <proof>`），仅用于对比/预演，不是校准默认。
- 测试注入 `StaticUpstreamVerifier`（`create_app(settings, verifier=...)`）不发起网络请求；
  真实 HTTP 适配器用本地桩服务验证。
- 证明不落库、不写日志；只有 `users.provider/upstream_uid/display_name` 被保存。

令牌：

- 访问/刷新令牌都是 256-bit 不透明随机串，库存仅 `sha256(token)`。
- 刷新令牌单次使用；旧令牌再次出现即判定重放，撤销整个令牌族（含访问令牌），返回 `refresh_reused`。
- 设备撤销：`DELETE /api/v1/auth/devices/{deviceKey}`；重新 exchange 会重新激活该设备。
- 无公开注册接口。

## 8. 测试（真实执行记录）

```bash
cd server
# 运行时依赖即可跑全部用例；契约校验需要 requirements-dev.txt
# 默认口径（不设置 PANGGUAI_REAL_APK）：157 passed, 1 skipped
.venv/bin/python -m pytest -q
# 设置仓库外真实 APK 后：158 passed
PANGGUAI_REAL_APK=/path/to/official.apk .venv/bin/python -m pytest -q
```

本次实测（Windows / CPython 3.15.2）：

```text
157 passed, 1 skipped in 21.63s
158 passed in 21.82s          # 设置 PANGGUAI_REAL_APK 后
```

> 修复前基线为默认 **148 passed + 1 skipped**、真实 APK **149 passed**；本轮新增
> schema readiness、HLC `clock_skew` 与契约条件字段测试 9 条，当前为 **157 + 1 / 158**。

跳过的 1 条是“用仓库外真实 APK 校验 AXML 解析器”的可选用例；设置 `PANGGUAI_REAL_APK` 后单独执行通过
（已用原版 APK 与旧社区版 APK 各验证一次）。覆盖：

- 健康检查：正常 schema 200、空库/缺表/错误迁移号 503 `degraded/not_ready`、不泄露内部细节、
  `config` 仅 `verbose=1`、数据库故障 503、请求 ID/安全头、未知路由/方法
- 迁移建表、模型/迁移零差异、schema head 常量与迁移头一致、回滚重升、
  WAL/busy_timeout/foreign_keys、外键强制
- auth：成功/密码字段拒绝/无效证明/上游 502/未配置 503/过期/刷新轮转/重放撤销全族/logout/设备撤销/
  重新激活/跨账号隔离/仅存哈希/证明与手机号不落库/无注册接口
- upstream：官方 `user/info` 签名原文、`Authorization`/`Version`/`channel`/`timestamp`/`sign` 头、
  form body、UID/昵称回退、手机号掩码、非 0 code、401/500/非法 JSON/不跟随重定向、
  缺 secret/version 时 fail closed（不发请求）、旧 profile GET 模式
- config：默认安全值、releases 落在 data dir 内拒绝启动、production 非 HTTPS 上游拒绝、
  admin 哈希格式、TTL 顺序、布尔值、包名/公网 URL 校验
- sync：创建、幂等重放、乱序、字段级合并、HLC 平局（同设备/跨设备）、墓碑、删除文件夹归一、
  未知道具归一、历史复活与旧 HLC 拒绝、字段校验/批量上限/体积上限/未知字段、整批事务回滚、
  HLC 远未来 `422 clock_skew`/边界值/可配置偏移、跨账号分区、分页游标、实体过滤
- releases：发布成功/清单交叉校验/版本不递增/坏 ZIP/包名白名单/语义版本/SHA 不符/重复工件/
  不可变文件/大小上限/上传文件名不可信、更新检查与下架回退、HEAD/Range/后缀范围/416/ETag 304、
  Content-Disposition、路径穿越篡改、文件缺失 410、admin 鉴权/未配置/列表
- CLI：哈希、发布/列表/下架/恢复/校验、缺文件、版本不递增、缺表提示
- 真实 TCP：health、exchange+push+pull、下载 HEAD/Range/304（Werkzeug 服务器）
- 契约：OpenAPI 可校验、路径/方法与 Flask 路由一致、共享示例可回放

## 9. 已知限制

- 文件夹单层；不做跨账号共享。
- 没有速率限制/风控（交给反代）；没有管理员 UI。
- 更新检查无强制更新字段（可后续加 `minSupportedVersionCode`）。
- 墓碑长期保留，暂不清理。
- 上游通道已按官方 1.152.0 的 `user/info` + 签名校准，但仓库不含真实 `appSecret`：
  生产启用前需由运维注入；真实上游联调（含版本号/UA/风控策略）仍需在持有密钥的环境验证。
- 当前未伪装官方 `phoneBrand`/`deviceId`(OAID)/`User-Agent`；它们不参与签名，
  若真实上游对设备头强校验，需要按逆向报告继续补齐。
- HLC `wall` 未来上限默认 24h（`PANGGUAI_HLC_MAX_FUTURE_MS` 可调）；部署机需 NTP，
  超出整批返回 `422 clock_skew`，不做静默钳制。
- 服务端不验证 APK 签名，也不校验设备真实状态；只保存客户端上报的 `lastSeenAt`。
- `lastSeenAt`/HLC 的时钟来自设备，未来时间受 2100 年上限约束。
