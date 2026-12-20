# PangGuai 服务端部署 · 只读预检报告

- 目标主机：`124.221.150.117`（root，SSH 22）
- 预检时间：2026-12-20 20:43–20:56 CST
- 方式：`deploy/scripts/server_precheck.py`（paramiko，临时 venv `.work/build/venv-ssh`），仅执行只读命令
- 约束：未安装任何软件、未改任何配置、未启停任何服务、未写任何远程文件；SSH 口令只从进程环境变量读取，未落盘
- 原始证据：`.work/build/server-precheck.json`、`server-precheck-2.json`、`-3.json`、`-4.json`

---

## 1. 主机与运行时

| 项 | 观测值 |
| --- | --- |
| OS | Debian GNU/Linux 13 (trixie) 13.2 |
| 内核 | 6.12.115+deb13.1-amd64 x86_64 |
| CPU | 4 vCPU |
| 内存 | 3729 MiB 总量，可用约 2543 MiB，**无 swap** |
| 磁盘 | `/` 69G，已用 11G，可用 58G（16%）；inode 6% |
| 时区 / NTP | Asia/Shanghai，chrony 同步正常 |
| uptime | 24 天 |
| SSH | OpenSSH 10.0p2 Debian-7+deb13u2 |
| Python | 3.13.5（`/usr/bin/python3`），`venv`/`sqlite3`/`ssl` 均可用，pip 25.1.1 |
| pip 源 | 已配置腾讯云内网镜像 `http://mirrors.tencentyun.com/pypi/simple` |
| 出站 | pypi 200（单连接约 118 KB/s）；**github.com 10s 超时**，`objects.githubusercontent.com` 亦不可用 |
| 安全模块 | AppArmor 已加载，8 个 profile 处于 enforce（未涉及本服务） |

结论：资源足够承载 Flask + Gunicorn + SQLite（2×4 线程、数百 MB 内存级）；**服务器侧不要依赖 GitHub 出站**，APK 必须落在本机磁盘由 Flask 分发。

## 2. 现有监听端口（`ss -lntp`）

| 绑定 | 端口 | 进程 |
| --- | --- | --- |
| 0.0.0.0 | 22 | sshd |
| 0.0.0.0 | 80 | nginx |
| 0.0.0.0 | 443 | nginx |
| 0.0.0.0 | 8089 | docker-proxy（lsky-pro） |
| 0.0.0.0 | 8787 | docker-proxy（docsync-server） |
| 127.0.0.1 | 8090 | gunicorn（jmcomic-account，www-data，2 worker × 4 thread） |
| 127.0.0.1 | 8786 | python3 OCS.py（root） |

**8790 / 8091 / 8000 空闲**，本方案选用 `127.0.0.1:8790`。

## 3. 现有反向代理与服务管理

nginx 1.26.3（含 `http_v2`、`realip`、`sub`、`stream_realip`）：

| 站点 | server_name | 监听 | 上游 |
| --- | --- | --- | --- |
| default | `_` | 80（default_server） | `/var/www/html` |
| jmcomic-account | `124.221.150.117` | 80 | `127.0.0.1:8090` |
| lsky | `lsky.baqian.online` | 80 | `127.0.0.1:8089` |
| ocs.baqian.online | `ocs.baqian.online` | 80 → 301 HTTPS；443 ssl | `127.0.0.1:8786` |

现成可复用模板：

- `jmcomic-account.service`：`User=www-data`，gunicorn `--workers 2 --threads 4 --bind 127.0.0.1:8090 --timeout 300`，`ProtectSystem=full`、`ProtectHome=true`、`NoNewPrivileges=true`、`PrivateTmp=true`
- `ocs.python.service`：`User=root`、`Type=simple`、包一层 `start-OCS.sh`

Docker：`lsky-pro`、`docsync-server` 两个容器在跑，docker/containerd 已 enable。

证书：`/etc/letsencrypt/live/{ocs,lsky}.baqian.online`，ECDSA，**2027-02-26 到期**；`certbot 5.10.0` 由 pipx 安装于 `/root/.local/bin/certbot`，`dns-tencent` 验证器（DNSPod），cron `30 2 * * *` 续期并 `systemctl reload nginx`。**若新增域名，签发通道已具备（DNS-01，无需 80/443 验证）。**

## 4. 目标目录现状

- `/home/Service/Python/PangGuai` **已存在且为空**（root:root 755，2026-12-20 19:41 创建）
- `/home/Service/Python/OCS`：现有 Flask 样例（`.venv`、`start-OCS.sh`、`requirements.txt`）
- `/srv/jmaccount`：现有 gunicorn 样例（`venv`、`data/jmcomic.db`、`data/releases`）
- `/home` 下另有 `lighthouse` 普通用户（uid 1000）

## 5. 防火墙与云安全组

- 主机：`iptables` INPUT policy **ACCEPT**；存在腾讯云镜自动下发的 `YJ-FIREWALL-INPUT` 链，仅对若干可疑源 IP 拒绝 22 端口；**无 ufw、无 firewalld**
- 云安全组（外部独立探测，本机 → 124.221.150.117）：

| 端口 | 结果 |
| --- | --- |
| 22 | OPEN |
| 80 | OPEN |
| 443 | OPEN（TCP 可连，TLS 见 §6） |
| 5000 / 8000 / 8080 / 8443 / 3000 / 9000 / 10022 / 2222 | 全部 filtered/timeout |

结论：**对外只有 22/80/443**。在未改安全组前，任何高端口方案（8443 等）对公网不可达。

## 6. TLS / 域名：关键阻塞证据（未备案拦截）

域名解析：`baqian.online` 及 `ocs/lsky/pangguai(.api).baqian.online` 均解析到 `124.221.150.117`（通配 A）。

但 **该域名未完成 ICP 备案**，腾讯云在入站方向按 Host / SNI 拦截：

1. **HTTP 明文按 Host 拦截**
   ```
   curl -H "Host: ocs.baqian.online"   http://124.221.150.117/  → HTTP/1.1 302
       Location: https://dnspod.qcloud.com/static/webblock.html?d=ocs.baqian.online
   curl -H "Host: pangguai.baqian.online" http://124.221.150.117/ → 同样 302 拦截页
   curl -H "Host: 124.221.150.117"     http://124.221.150.117/  → 200（放行）
   ```
2. **HTTPS 按 SNI 重置**（本机）
   ```
   SNI=ocs.baqian.online / lsky / pangguai / example.com → ConnectionResetError（~60 ms）
   SNI 缺失                                              → TLSv1.3 握手成功，证书 CN=ocs.baqian.online
   ```
3. **第三方节点复核**（check-host.net，全球节点测 `https://pangguai.baqian.online/`）
   ```
   at1/es2/hu1/ir1/ir3/kz1/ua3/us2 → "Connection reset by peer"
   （首轮 tr1 偶发 200，其余 7/8 全部 RST）
   ```
4. **排除 nginx 自身**：在服务器上访问 `127.0.0.1:443` 与 `124.221.150.117:443`（带 SNI）均返回 200，`Host: ocs.baqian.online` 命中 nginx 的 301→HTTPS 规则。拦截发生在云侧入站边缘，不在主机。

**结论：现成的 443 TLS 通道对公网不可用；80 端口对未备案域名同样 302 拦截；只有"Host/SNI 为 IP"时放行**（现有 jmcomic 服务正是用 `server_name 124.221.150.117` 绕开的）。

## 7. 推荐部署拓扑（待放行后执行）

```
客户端 ──(公网)──> 443/80 [受备案阻塞] 或 80/IP（可用）
                      │
                   nginx
                      │ proxy_pass 127.0.0.1:8790
                 gunicorn (2w×4t, sendfile)
                      │
              /home/Service/Python/PangGuai
                 ├── releases/<version>/        只读代码
                 ├── current -> releases/<v>    原子切换
                 ├── shared/data/app.db         SQLite(WAL) + 备份
                 ├── shared/uploads/apk/        APK 与更新清单
                 └── venv/                      Python 3.13 虚拟环境
```

- **专用低权限用户**：`pangguai`（system 用户，`/usr/sbin/nologin`，home 指向项目目录），不再沿用 OCS 的 root 运行方式
- **venv**：`/home/Service/Python/PangGuai/venv`（`python3 -m venv`，pip 走腾讯云镜像）
- **Gunicorn**：`--bind 127.0.0.1:8790 --workers 2 --threads 4 --timeout 120 --graceful-timeout 30`，`PYTHONUNBUFFERED=1`
- **systemd unit 名**：`pangguai-community.service`
  - `User=pangguai`、`Group=pangguai`、`WorkingDirectory=/home/Service/Python/PangGuai/current`
  - `ProtectSystem=strict`、`ReadWritePaths=/home/Service/Python/PangGuai/shared`、`PrivateTmp=true`、`NoNewPrivileges=true`、`Restart=always`、`RestartSec=3`
- **TLS 反向代理**：备案完成前不可用（§6）。备案后新增 `pangguai.baqian.online` server block，证书用现有 `certbot + dns-tencent` 签发（无需占 80 验证），80 → 301 HTTPS
- **端口对外可达性**：22/80/443 可达；8790 仅回环，8089/8787 等高端口外部不可达
- **回滚**：`releases/` 保留 N-1 与 N-2；`current` 软链指回旧版 → `systemctl restart pangguai-community`；数据库每次迁移前 `sqlite3 .backup` 到 `shared/data/backup/`

### 需要 lead / 用户决策的 3 件事

1. **对外入口**：域名未备案导致 443/80 的域名通道不可用。可选
   (a) 走备案（周期长，需域名主体资质）；
   (b) 短期以 `http://124.221.150.117/` 提供服务，但该 Host 已被 jmcomic 占用，需要经批准在现有 IP server block 内加 `location /pan/`（改他人配置，须 lead 下令）；
   (c) 申请开放一个安全组端口并配自签/ZeroSSL IP 证书，客户端需接受自签（需改 App 网络安全配置）。
2. **APK 分发**：服务器到 GitHub 超时，安装包必须由本机 Flask 直接托管（方案已按此设计）；GitHub Release 只作为备份渠道。
3. **数据库**：单机 SQLite(WAL) 满足当前规模；如需多实例再评估 Postgres。

---

## 8. 附：预检覆盖清单

- [x] OS / 内核 / Python 版本与 venv 能力
- [x] 磁盘 / CPU / 内存 / swap / uptime
- [x] 监听端口与进程归属
- [x] 运行中 systemd 服务与单元文件模板
- [x] nginx 站点、上游、证书路径
- [x] Let's Encrypt 证书有效期与续期机制
- [x] `/home/Service/Python/PangGuai` 存在性与权限
- [x] 主机防火墙 + 云安全组外部端口可达性
- [x] 域名解析、Host/SNI 拦截、第三方节点复核
- [x] 出站（pypi / github）与 pip 镜像
- [ ] 云安全组控制台配置（无法从主机内读取，需控制台确认）
- [ ] 备案状态官方查询（证据已由腾讯拦截页间接证明）

---

## 9. 阶段二补充预检（为 `/pangguai-community/` 前缀集成，2026-12-20 21:05）

| 项 | 观测值 | 对方案的影响 |
| --- | --- | --- |
| IP server block | `/etc/nginx/sites-available/jmcomic-account.conf`，56 行，`server_name 124.221.150.117; listen 80;`，含 `location = /health`、`/api/update/download/`、`/` 三个既有 location 与 `client_max_body_size 128m` | include 行插在末尾 `}` 之前，只加一行，不动既有 location |
| 既有配置警告 | `nginx -t`：`conflicting server name "124.221.150.117" on [::]:80, ignored` — 因 `sites-enabled/` 内还留有 `jmcomic-account.conf.bak.20261203134254` | 既有问题，非本次引入；include 只写进 `jmcomic-account.conf`。备份文件清理需 lead 决定 |
| snippets 目录 | `/etc/nginx/snippets/` 存在（仅有 fastcgi-php.conf、snakeoil.conf） | 可直接放新的 location 片段 |
| `sqlite3` CLI | **MISSING** | 数据库备份改用 Python stdlib `sqlite3.backup()`（已写入部署脚本） |
| `rsync` | **MISSING** | 文件传输改用 `scp`（本机 OpenSSH 已有） |
| `curl` / `systemctl` / `runuser` | 均存在 | 健康门禁与降权执行可用 |
| Python | 3.13.5，`venv`+`ensurepip` 正常；项目要求 `>=3.11,<3.16` | 满足 |
| 端口 8790 | 空闲 | 作为 gunicorn 回环端口 |
| `pangguai` 用户/组 | **不存在** | 部署脚本第 1 步创建系统用户 |
| 目标目录 | `/home/Service/Python/PangGuai` root:root 755，空 | 需改为 pangguai 所有并建 shared 子树 |
| `nginx -t` 当前状态 | syntax ok（仅有上述重名警告） | 集成前基线为"可 reload" |

服务端契约核对（只读读代码，未运行）：

- 入口：`server/wsgi.py` → `app = create_app()`，gunicorn `wsgi:app` ✔
- 健康：`GET /api/v1/healthz`（数据库异常 503，`?verbose=1` 输出非敏感配置）✔
- 更新检查：`GET /api/v1/app/update`；下载：`GET /api/v1/releases/<id>/download`（`send_file(conditional=True)` 支持 Range）
- 配置：全部 `PANGGUAI_*` 环境变量；`PANGGUAI_PUBLIC_BASE_URL` 需带前缀；`PANGGUAI_TRUST_PROXY=1`
- 校验约束：`production` 下上游必须 https；`RELEASES_DIR` 不得位于 `DATA_DIR` 内；`REFRESH_TTL > ACCESS_TTL`

