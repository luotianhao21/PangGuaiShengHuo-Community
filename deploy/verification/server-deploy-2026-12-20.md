# 服务器部署与验收记录 · PangGuai v0.1.1

| 项 | 值 |
|---|---|
| 执行时刻 | 2026-12-20 22:26–22:30 (+08:00) |
| 目标 | `root@124.221.150.117`（Debian 13.2 / Python 3.13.5 / nginx 1.26.3 / 4 vCPU） |
| 执行者 | release-deploy（子代理） |
| 产物 | 服务端 `pangguai-server-0.1.1.tar.gz` sha256 `a756220418749a463b1b49e918fcee981ffa628522940059c1aacd9bd10c9403`；APK `efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07`（3,255,068 B） |
| 结论 | **部署成功、全部验收项通过、回滚演练可逆并已恢复** |

## 1. 备份（改动前）

- 目录：`/root/pangguai-backup-20261220222651`
- 内容：`etc-nginx/jmcomic-account.conf`、`etc-nginx/snippets/`、`nginx-full.conf`（`nginx -T` 全量）、`nginx-status.txt`、`app-root/`
- 原站点文件 sha256：`dc8a34f2f480b66dab25f5feb10dc01a5cb7b1f21f3de5871661108ab9764d6b`（备份内一致）

## 2. 服务端落位

```
/home/Service/Python/PangGuai/
  current -> shared/releases/0.1.1
  venv/                          Python 3.13 venv（pangguai 所有）
  shared/pangguai.env            0600 pangguai:pangguai
  shared/data/pangguai.sqlite3
  shared/releases/0.1.1/
  shared/releases/android-stable-2-0.1.1-efd976dd.apk
```

- 系统用户：`pangguai`（system, nologin）由部署脚本创建
- unit：`/etc/systemd/system/pangguai-community.service`
  - `ActiveState=active`、`UnitFileState=enabled`
  - `gunicorn --workers 2 --threads 4 --bind 127.0.0.1:8790 wsgi:app`
- 首次迁移：`alembic` → `database upgraded to head`

## 3. nginx 前缀（只加一条 include）

- 定位：`server_name 124.221.150.117; listen 80` 的块，行 12–56（块级解析，非"最后一个 `}`"）
- 插入：include 行落在该块内、原第 56 行之前；备份 `jmcomic-account.conf.bak.20261220222802`
- 片段：`/etc/nginx/snippets/pangguai-community.location.conf`
- `nginx -t`：syntax ok（既有 `conflicting server name` 警告仍在，属历史配置，非本次引入）
- 语义探针：`/pangguai-community/api/v1/healthz` → **200**
- 既有站点回归：`Host: 124.221.150.117` 下 `/health` → 200、`/` → 200；`127.0.0.1:8089` 文档站 → 200

## 4. 发布登记（release CLI）

```
id=1 android/stable version=0.1.1(2) size=3255068 sha256=efd976dd01c564c7... active
```

## 5. 公网实测（经 nginx 前缀）

| 检查 | 结果 |
|---|---|
| `GET /api/v1/healthz`（回环 & 前缀） | 200 `{"database":"ok","schema":"ok","status":"ok",...}` |
| `GET /api/v1/app/update?...&version_code=0` | 200 `updateAvailable=true`，`latest.downloadUrl=http://124.221.150.117/pangguai-community/api/v1/releases/1/download`，`versionCode=2`，`sha256=efd976dd…` |
| `GET /api/v1/app/update?...&version_code=2` | 200 `updateAvailable=false`，`latest=null` |
| `POST /api/v1/auth/exchange`（未配置上游密钥） | **503** `{"code":"upstream_unconfigured","message":"PANGGUAI_UPSTREAM_APP_SECRET is not configured; refusing to send unsigned requests"}` |
| `GET /api/v1/releases/1/download` | 200，`Content-Length: 3255068`，`Content-Disposition: attachment; filename=pangguai-android-0.1.1-2.apk` |
| `HEAD` 同上 | 200 |
| `Range: bytes=0-1023` | **206**，`Content-Length: 1024` |
| 下载内容 | sha256 `efd976dd01c564c743f21a32a52beb72975ba3d46a759f492d2bba66a4532b07`，3,255,068 B —— 与 `dist/` 一致 |
| `systemctl restart` 后 | active、enabled，healthz 复测 200 |

## 6. 回滚演练（可逆，已恢复）

1. `rollback_release.sh --dry-run` → 正确报告 current/target
2. 部署探针版本 `0.1.1-drill`（同 tar，`--skip-pip`）→ 成功切换并 ready
3. `rollback_release.sh --version 0.1.1` → **rollback ready: 0.1.1（healthz 200、/me 401、/sync/pull 401）**
4. 清理 `shared/releases/0.1.1-drill`，`current` 指向 `0.1.1`，healthz 复测 200

## 7. 过程中发现并修复的真实缺陷（部署域）

**`deploy_release.sh` 迁移步骤的工作目录缺失**：`run_as_service` 只在 `/root/pangguai-stage` 下执行
`python -m pangguai_server db upgrade`，模块不在 sys.path → `No module named pangguai_server`。

- 首次部署因此失败，**脚本自动走了首次部署回滚路径**（停单元、删除 `current`、保留 release 供排查），
  服务未处于半运行状态 —— 回滚语义被真实事故验证了一次。
- 修复：`run_as_service` 在加载 env 后 `cd` 到 release 目录（与 systemd `WorkingDirectory=current` 对齐）。
- 修复后重新部署成功；该修复随本次提交入库。

## 8. 安全与配置要点

- `shared/pangguai.env` 权限 0600、属主 pangguai；仅含 `PANGGUAI_ADMIN_TOKEN_SHA256`（哈希），**无上游 secret**，因此 exchange 恒 503（fail closed，符合预期）
- `PANGGUAI_PUBLIC_BASE_URL=http://124.221.150.117/pangguai-community`；`TRUST_PROXY=1`；`ACCESS=900s`、`REFRESH=43200s`
- 明文 HTTP 为备案前的过渡态，风险与缓解见 `deploy/deploy-plan.md` §6 与 README「重要安全说明」
- 服务器口令仅在进程内存中使用，未落盘、未写入脚本/日志/仓库

## 9. 证据原始输出

- `.work/build/server-deploy-evidence.json`（本机，gitignored）：preflight/backup/upload/prepare/deploy/nginx/publish/verify/exchange/enable/restart/drill 各阶段原始 stdout
- 服务器侧备份：`/root/pangguai-backup-20261220222651`
