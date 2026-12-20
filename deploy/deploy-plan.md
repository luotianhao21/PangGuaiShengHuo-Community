# PangGuai 服务端部署方案（阶段二草稿 · 未执行）

> 状态：**只更新了 `deploy/` 下的脚本、unit、nginx 片段与预检**。
> 未登录服务器做任何写操作，未创建用户、未装依赖、未写 systemd、未改 nginx、未发 GitHub。
> 等 lead 审计门禁放行后再按 §7 的顺序执行。
> 预检证据：`deploy/server-precheck-2026-12-20.md` 与 `.work/build/server-precheck*.json`。

## 0. lead 已定决策（本方案据此编写）

1. **外网入口**：不等备案、不申请高端口。复用 `124.221.150.117:80` 现有 server block，新增独立路径前缀 **`/pangguai-community/`**，`proxy_pass http://127.0.0.1:8790/`（尾斜杠去前缀）；不改 jmcomic 等既有 location 与证书；改前完整备份 + `nginx -t`，失败即回滚。明文 HTTP 作为云侧备案约束下的过渡，最终报告明示。
2. **APK 分发**：由服务器本地托管（Flask 直接下发），GitHub Release 仅作备份/公开来源；服务器到 GitHub 出站超时，不作为运行期依赖。
3. **后端入口**：`wsgi:app`（`server/wsgi.py` → `create_app()`）；健康检查 `GET /api/v1/healthz`；需配置反向代理前缀与公网基址 env。

## 1. 拓扑

```
客户端 ──HTTP :80──> nginx (server_name 124.221.150.117, 既有站点)
                        │  location ^~ /pangguai-community/  (include 片段)
                        │  proxy_pass http://127.0.0.1:8790/   ← 去前缀
                        ▼
              gunicorn 2w×4t  wsgi:app
                        │
   /home/Service/Python/PangGuai/
      ├── current -> shared/releases/<version>
      ├── venv/                                     Python 3.13 venv（pangguai 所有）
      ├── shared/pangguai.env                       0600 EnvironmentFile
      ├── shared/data/pangguai.sqlite3              SQLite WAL
      ├── shared/data/backup/                       迁移前 .backup
      └── shared/releases/<version>/                wsgi.py + pangguai_server/
```

- 运行用户：`pangguai`（系统用户，`/usr/sbin/nologin`，home=`/home/Service/Python/PangGuai`）——当前服务器上尚不存在，由部署脚本创建
- 端口：`127.0.0.1:8790`（预检确认空闲；8089/8787/8090/8786 已占用）
- 公网：`http://124.221.150.117/pangguai-community/`（80，安全组已放行）
- 反代信任：`PANGGUAI_TRUST_PROXY=1`（仅信任 1 跳）
- 公网基址：`PANGGUAI_PUBLIC_BASE_URL=http://124.221.150.117/pangguai-community`（更新接口据此生成绝对下载 URL，前缀必须包含）

## 2. nginx 最小集成（未执行）

**改动面只有两处**：

| 文件 | 动作 |
| --- | --- |
| `/etc/nginx/snippets/pangguai-community.location.conf` | 新增，内容 = `deploy/nginx/pangguai-community.location.conf` |
| `/etc/nginx/sites-available/jmcomic-account.conf` | 在 `server{}` 内插入**一行** `include /etc/nginx/snippets/pangguai-community.location.conf;` |

- 现有 `location = /health`、`/api/update/download/`、`/` 与 `client_max_body_size 128m` **一行不改**
- 片段自带 `client_max_body_size 320m`（对应 `PANGGUAI_MAX_UPLOAD_MB=300`）、`proxy_request_buffering off`、`proxy_buffering off`、Range 透传
- `location = /pangguai-community` 返回 301 到带斜杠形式
- 操作脚本：`deploy/scripts/nginx_install_prefix.sh`（备份 → 写片段 → **由 `nginx_insert_include.py` 按 server 块精确定位后插入** → `nginx -t` → `reload` → **语义探针** `/pangguai-community/api/v1/healthz` 必须 200，否则自动还原备份并 reload 旧配置）
- 插入位置不再依赖"文件最后一个 `}`"：helper 会解析全部 `server {}` 块，只在**同时满足** `server_name 124.221.150.117;` 与 `listen … 80;` 的那一个块里插入；匹配到 0 个或 ≥2 个一律拒绝改动（多站点/多监听器配置不会被误改）。已用多 server 块夹具本地验证（见 §9）。
- 撤销脚本：`deploy/scripts/nginx_remove_prefix.sh`（按同一 helper 删除 include → `nginx -t` → `reload`；`--purge-snippet` 一并删片段）

⚠️ 预检发现**既有问题**（非本次引入）：`nginx -t` 报 `conflicting server name "124.221.150.117" on [::]:80`，因为 `sites-enabled/` 里还留着一个 `jmcomic-account.conf.bak.20261203134254`。按文件名排序 `jmcomic-account.conf` 先加载生效，本次 include 必须只插进后者；备份文件是否清理请 lead 决定（属他人配置，我不动）。

## 3. systemd 与配置

- unit：`deploy/systemd/pangguai-community.service` → `/etc/systemd/system/pangguai-community.service`
  - `User=pangguai`、`EnvironmentFile=/home/Service/Python/PangGuai/shared/pangguai.env`
  - `ExecStart=…/venv/bin/gunicorn --workers 2 --threads 4 --bind 127.0.0.1:8790 --timeout 120 … wsgi:app`
  - `ProtectSystem=strict`、`ProtectHome=read-only`、`ReadWritePaths=…/shared`、`NoNewPrivileges=true`、`PrivateTmp=true`
  - `AssertPathExists` 让缺 release/env 时启动即失败，而不是起个空 worker
- 环境文件：`deploy/env/pangguai.env.example` → `shared/pangguai.env`（0600，pangguai:pangguai）
  - 关键项：`PANGGUAI_ENV=production`、`DATA_DIR`、`RELEASES_DIR`（明确不在 DATA_DIR 内）、`PUBLIC_BASE_URL`、`TRUST_PROXY=1`、`UPSTREAM_*`、`ADMIN_TOKEN_SHA256`
  - 令牌策略按 lead 要求：`ACCESS_TOKEN_TTL_SECONDS=3600` + 设备绑定 + 仅元数据（服务端不存胖乖密码）
  - `AUTO_MIGRATE=0`：迁移由部署脚本显式执行，避免多 worker 并发迁移

## 4. 发布 / 回滚（脚本已就绪，未执行）

`deploy/scripts/deploy_release.sh --tarball <tar.gz> --version <x.y.z>`：

1. 校验 root / 版本号 / tarball / env 文件（非 0600 告警）
2. 建 `pangguai` 用户与 `shared/{data,data/backup,releases,logs}`（0750）
3. **迁移前数据库备份**：本机没有 `sqlite3` CLI，改用 Python stdlib `sqlite3.backup()`；记录 `db current` 版本
4. 解包到 `shared/releases/<version>`（校验 `wsgi.py` + `requirements.txt`；单层目录自动展平），`chown pangguai`
5. venv 缺失则创建；`pip install -r requirements.txt`（pip 源已指向腾讯云内网镜像）
6. 设置 `MIGRATION_STARTED=1` 后以 pangguai 身份、加载 env 执行 `python -m pangguai_server db upgrade`
7. 原子切换：`ln -sfn ... current.new && mv -Tf current.new current`
8. `systemctl restart` → readiness 门禁：`healthz` 200 **且** `/api/v1/me` 与 `/api/v1/sync/pull` 均 401（`healthz` 单独绿不足以证明 schema 已迁移）
9. **任一步失败自动回滚**：停单元 → **用迁移前备份原子恢复 DB 文件**（同盘 copy+mv，清掉残留 `-wal/-shm`）→ 切回上一 release symlink → restart → 再跑 readiness；
   - **首次部署失败**没有上一版：停单元、删除 `current` symlink、保留 DB 备份与 release 目录供排查，服务保持"未启用"而非半运行
   - **不尝试 downgrade migration**：只恢复数据库文件本体（脚本头与本节均明示这一点）

`deploy/scripts/rollback_release.sh [--version X] [--db-backup PATH|--latest-db-backup]`：可同时回滚代码与数据库；若回滚目标本身不健康，自动把**原 release** 放回去（一次失败的 rollback 不得让服务比回滚前更差）。
`deploy/scripts/verify_deployment.sh`：只读验收（unit active、healthz 语义、`/me`+`/sync/pull` 401、**更新接口按 `version_code` 断言真实响应形状**、前缀 200/301、8790 gunicorn、近 10 分钟无 error）。

### 回滚能力的证明方式（本机无法造 symlink）

本机 Windows 未开开发者模式，`ln -s` 报 `Operation not permitted`，WSL 未安装，无法本地真实复现 `current -> releases/<v>` 的 symlink 语义。因此用 **静态 + shell 测试**证明（`.work/build/deploy-sim/static_proof.sh`，全绿）：

- 从脚本中**抽取真实的 `restore_db()` 函数体**执行：造 `old_only` 表 → 备份 → 模拟失败迁移写入 `new_only` 与残留 `-wal` → 调用 `restore_db` → 断言 `new_only` 消失、`old_only` 保留、`-wal` 被清、无临时文件残留
- 以行号断言顺序：`stop` → `restore_db` → 切回 symlink → `restart` → `wait_ready`；`DB_BACKUP` 记录早于 `MIGRATION_STARTED=1`，迁移早于 symlink 切换，门禁晚于切换；首次部署分支确实 `rm -f current` 且 `stop`
- 真机端到端路径在放行后先用 `--dry-run` 走一遍，再正式执行

## 5. 验收门槛（放行后执行）

1. `systemctl is-active pangguai-community` = active
2. 环回：`healthz` → 200 且 `status=ok`/`database=ok`；`/api/v1/me`、`/api/v1/sync/pull` → **401**（证明路由与 ORM 已加载，schema 未迁移时不会假绿）
3. 更新接口：`GET /api/v1/app/update?platform=android&channel=stable&version_code=0` → **200**，且响应形状符合契约：无发布时 `updateAvailable=false` + `latest=null`；有发布时 `latest` 含 `id/versionCode/versionName/packageName/sha256/size/downloadUrl`，`sha256` 为 64 位小写 hex。**422/500 一律判 FAIL**（参数名是 `version_code`）
4. 前缀：`GET /pangguai-community/api/v1/healthz` → 200；`GET /pangguai-community` → 301
5. 本机外部：`curl http://124.221.150.117/pangguai-community/api/v1/healthz` → 200
6. 上传/下载：Range 请求返回 206，APK 大小/SHA-256 与清单一致；客户端验签 + 哈希（lead 决策：客户端必须校验）
7. 令牌：`PANGGUAI_ACCESS_TOKEN_TTL_SECONDS=900`、`PANGGUAI_REFRESH_TOKEN_TTL_SECONDS=43200` 生效；换设备重放应 401
8. `journalctl -u pangguai-community` 无 error/traceback
9. 回滚演练一次（切上一版 + `--latest-db-backup` → 健康 → 切回），确认 §4 的脚本路径可用
10. `bash deploy/scripts/verify_deployment.sh` 输出 `RESULT: PASS`

## 6. 已知风险与约束（写进最终报告）

1. **明文 HTTP 是过渡态**：域名 `baqian.online` 未备案，腾讯云对 Host/SNI 拦截（预检 §6 有完整证据）。当前唯一外部可达入口是 `Host=124.221.150.117:80`。备案完成后按 §8 切 HTTPS，nginx 片段换成 server block 即可。
2. **App 侧明文限制（阻塞联调，需架构侧改）**：`app/src/main/res/xml/network_security_config.xml` 的 `base-config cleartextTrafficPermitted="false"`，只放行 `10.0.2.2/127.0.0.1/localhost`；Android 在设置 `networkSecurityConfig` 后会忽略 `android:usesCleartextTraffic`，因此**当前 debug/release 包都无法明文访问 124.221.150.117**。已建议 android-architect 把放行项放进 `app/src/debug/res/xml/network_security_config.xml`（只影响 QA 包，release 保持全 TLS）。
3. **服务器缺工具**：`sqlite3` CLI 与 `rsync` 均未安装 → 备份改用 Python stdlib（已在脚本中），文件传输改用 `scp`（本机 OpenSSH 已具备）。不为此安装系统包。
4. **服务器出站**：github.com 超时、pypi 走腾讯云镜像 → APK 与依赖都走本地/镜像，CI 产物由本机上传。
5. **既有 nginx 重名 server**：见 §2 警告，属既有配置，不在本次改动面内。
6. **端口面**：安全组仅 22/80/443；8790 只绑回环；不新开端口。

7. **P1-4 明文承载令牌的残余风险（lead 决策项）**：过渡期所有请求走明文 HTTP，链路上的任何人（同网段、运营商、代理）都能看到 Bearer 令牌与同步元数据。
   已做的缓解：access 15 分钟、refresh 12 小时（`deploy/env/pangguai.env.example`），令牌只存哈希、绑定设备、刷新走 CAS 防重放；服务端只存官方稳定 UID + 显示名 + 设备/文件夹/历史等元数据，**不存胖乖密码**。
   未消除的风险：15 分钟窗口内仍可被重放（设备绑定能挡跨设备使用，但同设备伪造可行）；APK 下载与更新清单可被中间人替换——因此客户端**必须**校验 APK 签名与 `sha256`（已写入验收项）。
   彻底修复只有上 TLS（等备案，§8）或改走 VPN/内网。**最终是否接受该残余风险由 lead 裁决**，本文件只负责把事实与缓解写清。

## 7. 放行后的执行顺序（每步可回滚）

1. 生成 release tarball（`server/` 源码 + requirements，不含 `.venv` `.env` `var/`）
2. `scp` 到 `/root/`，校验 SHA-256
3. 准备 `shared/pangguai.env`（从 example 填值，0600）
4. 安装 unit（不启动）+ `systemctl daemon-reload`
5. `nginx_install_prefix.sh --dry-run` → 正式执行
6. `deploy_release.sh --dry-run` → 正式执行（含建用户/备份/迁移/切换/健康）
7. `verify_deployment.sh` + 外部可达性复测
8. 回滚演练一次（`rollback_release.sh` → 再切回）
9. 归档：备份路径、tarball SHA-256、健康输出、journal 摘要

## 8. 备案完成后的 HTTPS 切换（预留）

新增 `server_name pangguai.baqian.online` 的 80→301 + 443 ssl server block（复用 `certbot 5.10.0 + dns-tencent`，无需占 80 验证），把片段内容平移进该 server block，`PANGGUAI_PUBLIC_BASE_URL` 改为 `https://pangguai.baqian.online`，客户端基址同步。此时可移除明文过渡。

## 9. 交付物清单

### 已产出的正式签名包（v0.1.0）

| 项 | 值 |
| --- | --- |
| 产物 | `dist/PangGuaiShengHuo-Community-v0.1.0.apk`（与 `app/build/outputs/apk/release/app-release.apk` 字节一致） |
| 字节 / SHA-256 | 3,255,081 B / `e53cd024b5b7e19d41b1dd48cf7e8b601cf04301b3b302632b7bd86d51eb60bf` |
| applicationId / 版本 | `io.github.luotianhao21.pangguai.community` / versionCode 1 / versionName 0.1.0 |
| 签名证书 SHA-256 | `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`（RSA 4096 自签，DN 含 `CN=PangGuai Community`） |
| 签名方案 | v2 + v3 均验证通过（minSdk 26，不需要 v1） |
| 验收 | `deploy/scripts/verify_release_apk.ps1` → `RESULT: PASS`（11 项，含「dex 内无 `debug-fallback` 字面量」） |
| 记录 | `deploy/signing/release-v0.1.0.json`（含构建输入、工具链版本、未做事项） |

上传前必须把上面的 **APK sha256 与证书 SHA-256 一并公示**：客户端的 `UpdateVerifier.verifyPackageIdentity` 以签名集合求交为准，公示后才形成"即使更新清单被篡改也装不上恶意包"的闭环。

| 文件 | 用途 |
| --- | --- |
| `deploy/nginx/pangguai-community.location.conf` | 前缀 location 片段（含 301、Range、流式上传下载） |
| `deploy/systemd/pangguai-community.service` | unit 模板（gunicorn 8790，sandbox 加固） |
| `deploy/env/pangguai.env.example` | EnvironmentFile 模板（无真实凭据） |
| `deploy/scripts/nginx_install_prefix.sh` / `nginx_remove_prefix.sh` | 集成与撤销（备份 + `nginx -t` + 语义探针 + 自动还原） |
| `deploy/scripts/nginx_insert_include.py` | server 块级定位（只认 `server_name 124.221.150.117` + `listen 80` 的那一块；0/多匹配拒绝改动） |
| `deploy/scripts/deploy_release.sh` / `rollback_release.sh` | 发布与回滚（DB 备份+恢复、迁移、readiness 门禁、自动回滚、首次失败清理） |
| `deploy/scripts/verify_deployment.sh` | 只读验收（healthz 语义、401 就绪探针、更新接口契约断言、前缀 200/301） |
| `deploy/emulator-feasibility.md` | 本地 AVD 可行性与运行期烟测报告（WHPX 加速、启动耗时、安装/截屏/崩溃证据） |
| `deploy/scripts/create-release-keystore.ps1` / `release-signing-env.ps1` | 生成并把 release keystore 载入构建环境（密码走 `-storepass:env`，不落命令行） |
| `deploy/scripts/verify_release_apk.ps1` | 出包验收：包名/版本/证书指纹/v2+v3/无 `debug-fallback` 字面量 |
| `deploy/signing/README.md` + `release-certificate.json` + `release-v0.1.0.json` | 签名身份（公开事实）与本次发布记录 |
| `.work/build/deploy-sim/static_proof.sh` | P1-1/P1-3 的本地证明（不入库，`.work/` 已忽略） |
| `deploy/scripts/server_precheck.py` | 只读预检（5 个 phase） |
| `deploy/server-precheck-2026-12-20.md` | 预检报告与阻塞证据 |
| `deploy/scripts/setup-android-toolchain.ps1` / `android-env.ps1` / `deploy/toolchain.lock.json` | 本地构建工具链（保持可用） |
| `deploy/ci/android-ci.yml.example` | GitHub Actions 干净构建通道草稿（未启用） |
