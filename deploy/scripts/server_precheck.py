"""Read-only Debian server precheck for PangGuai deployment planning.

Credential handling: the SSH password is read from the environment variable
named by --password-env (default PANG_SSH_PW). It is never written to disk,
never echoed, and never placed on a command line by this script.

Every remote command in COMMANDS is read-only (inspection only). No package
installation, no file writes, no service control, no config edits.

Output: JSON document on stdout (and optionally --out PATH under .work/build).
"""

from __future__ import annotations

import argparse
import json
import os
import sys
import time

import paramiko

HOST = "124.221.150.117"
PORT = 22
USER = "root"

COMMANDS: list[tuple[str, str]] = [
    ("os", "cat /etc/os-release 2>/dev/null; echo ---; uname -srm; echo ---; date -Is; echo ---; timedatectl 2>/dev/null | head -6"),
    ("python", "python3 -V 2>&1; command -v python3; ls -l /usr/bin/python3* 2>/dev/null | head; echo ---; python3 -c 'import venv,sqlite3,ssl,sys;print(\"venv/sqlite3/ssl ok\", sys.version)' 2>&1; echo ---; command -v pip3 pip; python3 -m pip --version 2>&1 | head -2"),
    ("resources", "nproc; echo ---; free -m; echo ---; df -h / /home /var 2>/dev/null; echo ---; uptime; echo ---; cat /sys/fs/cgroup/memory.max 2>/dev/null"),
    ("listening", "ss -lntp 2>/dev/null || netstat -lntp 2>/dev/null"),
    ("services_running", "systemctl list-units --type=service --state=running --no-pager --no-legend 2>/dev/null | head -40"),
    ("units_of_interest", "systemctl list-unit-files --no-pager --no-legend 2>/dev/null | grep -Ei 'nginx|caddy|apache|httpd|gunicorn|docker|flask|postgres|mysql|redis' | head -30"),
    ("binaries", "for b in nginx caddy apache2 httpd docker docker-compose certbot git curl ufw; do printf '%s: ' \"$b\"; command -v $b || echo MISSING; done"),
    ("nginx_layout", "ls -la /etc/nginx 2>/dev/null; echo ---; ls -la /etc/nginx/sites-available /etc/nginx/sites-enabled /etc/nginx/conf.d 2>/dev/null"),
    ("nginx_directives", "grep -RhEi 'server_name|listen |ssl_certificate|proxy_pass|root ' /etc/nginx/sites-enabled /etc/nginx/conf.d /etc/nginx/nginx.conf 2>/dev/null | sed 's/^[[:space:]]*//' | head -80"),
    ("tls_certs", "ls -la /etc/letsencrypt 2>/dev/null; echo ---; ls -la /etc/letsencrypt/live 2>/dev/null; echo ---; certbot certificates 2>&1 | head -40; echo ---; ls -la /etc/ssl/certs/*.pem 2>/dev/null | head -5"),
    ("service_dir", "ls -la /home 2>/dev/null; echo ---; ls -la /home/Service 2>/dev/null; echo ---; ls -la /home/Service/Python 2>/dev/null; echo ---; ls -la /home/Service/Python/PangGuai 2>/dev/null; echo ---; du -sh /home/Service 2>/dev/null"),
    ("identity", "id; echo ---; getent passwd | awk -F: '$3>=1000 && $3<65534 {print $1\":\"$3\":\"$6\":\"$7}'"),
    ("firewall", "ufw status verbose 2>&1 | head -15; echo ---; iptables -S 2>&1 | head -30; echo ---; nft list ruleset 2>/dev/null | head -30; echo ---; firewall-cmd --state 2>&1 | head -3"),
    ("network", "hostname; hostname -f 2>/dev/null; echo ---; ip -4 addr show 2>/dev/null | grep -E 'inet '"),
    ("local_http", "curl -sS -m 6 -o /dev/null -w 'http80=%{http_code} time=%{time_total}\\n' http://127.0.0.1/ 2>&1; curl -ksS -m 6 -o /dev/null -w 'https443=%{http_code} time=%{time_total}\\n' https://127.0.0.1/ 2>&1"),
    ("www_root", "ls -la /var/www 2>/dev/null | head -20; echo ---; ls /etc/systemd/system 2>/dev/null | head -30"),
    ("packages", "dpkg -l 2>/dev/null | grep -Ei 'nginx|caddy|apache2|python3-venv|python3-pip|gunicorn|libssl' | head -25"),
    ("dns_resolv", "cat /etc/resolv.conf 2>/dev/null | head -6; echo ---; getent hosts 124.221.150.117 2>/dev/null || true"),
]


PHASE2: list[tuple[str, str]] = [
    ("fw_rules", "iptables -S YJ-FIREWALL-INPUT 2>/dev/null | head -60; echo ---; iptables -t nat -S 2>/dev/null | grep -Ei 'YJ|DNAT|REDIRECT' | head -20; echo ---; nft list chain ip filter YJ-FIREWALL-INPUT 2>/dev/null | head -40"),
    ("certs_renewal", "ls -la /etc/letsencrypt/renewal; echo ---; cat /etc/letsencrypt/renewal/*.conf 2>/dev/null | head -70; echo ---; ls -la /etc/letsencrypt/tencentcloud 2>/dev/null; echo ---; crontab -l 2>&1 | head; echo ---; systemctl list-timers --no-pager 2>/dev/null | head -12"),
    ("nginx_full", "for f in /etc/nginx/sites-enabled/*; do echo \"### $f\"; cat \"$f\"; done 2>/dev/null | head -180"),
    ("units", "echo '### ocs'; cat /etc/systemd/system/ocs.python.service 2>/dev/null; echo '### jmcomic'; cat /etc/systemd/system/jmcomic-account.service 2>/dev/null"),
    ("ocs_dir", "ls -la /home/Service/Python/OCS 2>/dev/null; echo ---; find /home/Service/Python/OCS -maxdepth 2 -name '*.py' 2>/dev/null | head -12; echo ---; ls /home/Service/Python/OCS/.venv/bin 2>/dev/null | head -15"),
    ("docker_ps", "docker ps --format '{{.Names}} | {{.Image}} | {{.Ports}} | {{.Status}}' 2>&1 | head -20"),
    ("outbound", "curl -sS -m 10 -o /dev/null -w 'pypi=%{http_code} ' https://pypi.org/simple/ 2>&1; curl -sS -m 10 -o /dev/null -w 'github=%{http_code}\\n' https://github.com/ 2>&1"),
    ("inodes_aa", "df -i / | tail -1; echo ---; aa-status 2>&1 | head -4; echo ---; python3 -m pip list 2>/dev/null | head -25"),
    ("sni_local", "for h in ocs.baqian.online lsky.baqian.online pangguai.baqian.online example.com; do printf '%s ' \"$h\"; curl -ksS -m 6 --resolve $h:443:127.0.0.1 -o /dev/null -w 'code=%{http_code}\\n' https://$h/ 2>&1 | tail -1; done"),
]

PHASE3: list[tuple[str, str]] = [
    ("self_tls_public", "curl -ksS -m 8 --resolve ocs.baqian.online:443:124.221.150.117 -o /dev/null -w 'self_public_ocs=%{http_code}\\n' https://ocs.baqian.online/ 2>&1; curl -ksS -m 8 --resolve pangguai.baqian.online:443:124.221.150.117 -o /dev/null -w 'self_public_pg=%{http_code}\\n' https://pangguai.baqian.online/ 2>&1"),
    ("upstream_check", "ss -lntp 2>/dev/null | grep -E '8786|8790|8091' || echo 'none of 8786/8790/8091 listening'; echo ---; systemctl status ocs.python.service --no-pager -l 2>&1 | head -12"),
    ("pip_cfg", "cat /etc/pip.conf 2>/dev/null; cat ~/.pip/pip.conf 2>/dev/null; cat ~/.config/pip/pip.conf 2>/dev/null; echo ---; curl -sS -m 20 -o /dev/null -w 'pypi_index=%{http_code} speed=%{speed_download}B/s\\n' https://pypi.org/simple/flask/ 2>&1"),
    ("cert_expiry", "for d in ocs lsky; do printf '%s: ' \"$d\"; openssl x509 -in /etc/letsencrypt/live/$d.baqian.online/cert.pem -noout -enddate 2>/dev/null; done"),
    ("nginx_ver", "nginx -v 2>&1; nginx -V 2>&1 | tr ' ' '\\n' | grep -E 'openssl|http_v2|realip|sub' | head -8"),
]

PHASE4: list[tuple[str, str]] = [
    ("sites", "ls -la /etc/nginx/sites-available /etc/nginx/sites-enabled"),
    ("directives_all", "grep -hE 'server_name|listen|ssl_certificate |proxy_pass|return 30' /etc/nginx/sites-enabled/* 2>/dev/null"),
    ("jmaccount", "ls -la /srv/jmaccount 2>/dev/null | head -15; echo ---; ls -la /srv/jmaccount/data 2>/dev/null | head -8"),
    ("certbot_bin", "ls -la /root/.local/bin/certbot 2>/dev/null; /root/.local/bin/certbot --version 2>&1 | head -2; echo ---; ls /etc/letsencrypt/renewal-hooks/deploy 2>/dev/null"),
    ("local_host_hdr", "curl -sS -m 8 -H 'Host: ocs.baqian.online' -o /dev/null -w 'local_host_hdr=%{http_code}\\n' http://127.0.0.1/ 2>&1; curl -sS -m 8 -o /dev/null -w 'local_ip_host=%{http_code}\\n' http://127.0.0.1/ 2>&1"),
]

# Phase 5: facts needed to plan the /pangguai-community/ path-prefix integration.
PHASE5: list[tuple[str, str]] = [
    ("ip_block", "cat -n /etc/nginx/sites-available/jmcomic-account.conf"),
    ("snippets_dir", "ls -la /etc/nginx/snippets 2>/dev/null; echo ---; ls -la /etc/nginx/sites-enabled"),
    ("tools_present", "for b in sqlite3 curl rsync systemctl logger runuser; do printf '%s: ' $b; command -v $b || echo MISSING; done"),
    ("python_range", "python3 -c 'import sys;print(\"python\", sys.version_info[:3])'; python3 -c 'import venv, ensurepip; print(\"venv+ensurepip ok\")'"),
    ("port_8790", "ss -lntp 2>/dev/null | grep -E ':8790\\b' || echo '8790 free'"),
    ("target_user", "getent passwd pangguai || echo 'no pangguai user'; getent group pangguai || echo 'no pangguai group'"),
    ("target_dir", "stat -c '%U:%G %a %n' /home/Service/Python/PangGuai 2>/dev/null; df -h /home | tail -1"),
    ("nginx_test", "nginx -t 2>&1 | tail -3"),
]


def run_all(client: paramiko.SSHClient, commands: list[tuple[str, str]]) -> dict:
    results = {}
    for name, cmd in commands:
        entry = {"command": cmd, "rc": None, "stdout": "", "stderr": "", "seconds": None}
        t0 = time.time()
        try:
            _in, out, err = client.exec_command(cmd, timeout=45)
            entry["stdout"] = out.read().decode("utf-8", "replace")
            entry["stderr"] = err.read().decode("utf-8", "replace")
            entry["rc"] = out.channel.recv_exit_status()
        except Exception as exc:  # noqa: BLE001 - report per-command failure
            entry["stderr"] = f"EXCEPTION: {exc.__class__.__name__}: {exc}"
        entry["seconds"] = round(time.time() - t0, 3)
        results[name] = entry
    return results


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--password-env", default="PANG_SSH_PW")
    ap.add_argument("--phase", default="all", choices=["1", "2", "3", "4", "5", "all"])
    ap.add_argument("--out", default=None)
    ap.add_argument("--timeout", type=float, default=20.0)
    args = ap.parse_args()

    password = os.environ.get(args.password_env)
    if not password:
        print(json.dumps({"error": f"env {args.password_env} empty"}, ensure_ascii=False))
        return 2

    client = paramiko.SSHClient()
    client.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    started = time.time()
    try:
        client.connect(
            HOST,
            port=PORT,
            username=USER,
            password=password,
            timeout=args.timeout,
            banner_timeout=args.timeout,
            auth_timeout=args.timeout,
            allow_agent=False,
            look_for_keys=False,
        )
    except Exception as exc:  # noqa: BLE001
        print(json.dumps({"error": f"connect failed: {exc.__class__.__name__}: {exc}"}, ensure_ascii=False))
        return 3

    if args.phase == "1":
        commands = COMMANDS
    elif args.phase == "2":
        commands = PHASE2
    elif args.phase == "3":
        commands = PHASE3
    elif args.phase == "4":
        commands = PHASE4
    elif args.phase == "5":
        commands = PHASE5
    else:
        commands = COMMANDS + PHASE2 + PHASE3 + PHASE4 + PHASE5

    doc = {
        "host": HOST,
        "port": PORT,
        "user": USER,
        "collected_at_local": time.strftime("%Y-%m-%dT%H:%M:%S%z"),
        "connect_seconds": round(time.time() - started, 3),
        "transport": client.get_transport().remote_version if client.get_transport() else None,
        "commands": run_all(client, commands),
    }
    client.close()

    text = json.dumps(doc, ensure_ascii=False, indent=2)
    if args.out:
        with open(args.out, "w", encoding="utf-8") as fh:
            fh.write(text)
    print(text)
    return 0


if __name__ == "__main__":
    sys.exit(main())
