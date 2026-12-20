"""Secret / privacy scanner for the PangGuai audit.

Scans the would-be-committed file set (git ls-files -o --exclude-standard) plus
any extra roots given on the command line. Never prints a full secret value: it
prints file:line, the rule id, and a redacted preview (first 4 chars + length).

Usage:
    python scan_secrets.py --repo <repo-root> [--out <json>] [--extra <dir>]...
"""
from __future__ import annotations

import argparse
import json
import math
import os
import re
import subprocess
import sys
from collections import Counter, defaultdict

TEXT_EXT = {
    ".md", ".py", ".kt", ".kts", ".yaml", ".yml", ".json", ".toml", ".txt",
    ".sh", ".ps1", ".conf", ".service", ".ini", ".xml", ".properties", ".example",
    ".cfg", ".env", ".mako", ".gitignore", ".pro", ".gradle", ".sq", ".sql",
}

SKIP_DIRS = {
    ".git", ".gradle", ".kotlin", ".venv", "build", "__pycache__", "node_modules",
    ".tools", ".work", "var", "site-packages", "migrations",
}

PLACEHOLDER_TOKENS = (
    "change_me", "changeme", "changethis", "replace_me", "replaceme", "placeholder",
    "example", "sample", "dummy", "fake", "synthetic", "your-", "your_", "xxx",
    "redacted", "****", "todo", "fixme", "test", "fixture", "demo", "secret-here",
    "not-a-real", "n/a", "none", "null", "unset",
)

# (rule_id, severity_hint, compiled regex)
RULES: list[tuple[str, str, re.Pattern[str]]] = [
    # --- private keys ---
    ("PRIV_PEM", "P0", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH |PGP |DSA )?PRIVATE KEY-----")),
    ("PRIV_PKCS8", "P0", re.compile(r"-----BEGIN ENCRYPTED PRIVATE KEY-----")),
    ("ALIPAY_PRIVKEY_ASSIGN", "P0",
     re.compile(r"""app_?private_?key["']?\s*[:=]\s*["']?(?!\s*$)(?!change|your|xxx|test)[A-Za-z0-9+/=\-_]{40,}""", re.I)),
    ("ALIPAY_PUBKEY_ASSIGN", "P1",
     re.compile(r"""alipay_?public_?key["']?\s*[:=]\s*["']?(?!change|your|xxx|test)[A-Za-z0-9+/=\-_]{40,}""", re.I)),
    # --- generic secret assignment with a plausible literal ---
    ("SECRET_ASSIGN", "P1",
     re.compile(r"""(?<![\w.])(?:app_?secret|secret_?key|api_?key|apikey|access_?key|client_?secret|master_?key|signing_?key|hmac_?key|encryption_?key|aes_?key|iv)["']?\s*[:=]\s*["']([^"'\s]{8,})["']""", re.I)),
    ("TOKEN_ASSIGN", "P1",
     re.compile(r"""(?<![\w.])(?:auth_?token|access_?token|refresh_?token|bearer|jwt_?secret|session_?secret|admin_?token|update_?token|apk_?token)["']?\s*[:=]\s*["']([^"'\s]{12,})["']""", re.I)),
    # --- server / ssh credentials ---
    ("SSH_PASSWORD_ASSIGN", "P0",
     re.compile(r"""(?<![\w.])(?:root_?pass(?:word|wd)?|ssh_?pass(?:word|wd)?|sudo_?pass(?:word|wd)?|server_?pass(?:word|wd)?|deploy_?pass(?:word|wd)?)["']?\s*[:=]\s*["']([^"'\s]{6,})["']""", re.I)),
    ("PASSWORD_IN_URL", "P0", re.compile(r"[a-z][a-z0-9+.-]*://[^\s:/@\"']+:[^\s@/\"']{3,}@")),
    ("SSH_PRIVATE", "P0", re.compile(r"^\s*(?:sshpass\s+-p\s+\S+|echo\s+\S+\s*\|\s*ssh)", re.I | re.M)),
    # --- android signing ---
    ("KEYSTORE_PASS", "P0",
     re.compile(r"""(?:storePassword|keyPassword|storePass|keyPass)\s*[=:]\s*["']?([^"'\s]{4,})""", re.I)),
    # --- alipay identity / merchant ---
    ("ALIPAY_2088", "P1", re.compile(r"\b2088\d{12}\b")),
    ("ALIPAY_PID", "P1", re.compile(r"""alipay_?pid["']?\s*[:=]\s*["']?(\d{16})""", re.I)),
    # --- generic token shapes ---
    ("AWS_KEY", "P0", re.compile(r"\bAKIA[0-9A-Z]{16}\b")),
    ("GH_TOKEN", "P0", re.compile(r"\bgh[pousr]_[A-Za-z0-9]{36,}")),
    ("SLACK_TOKEN", "P0", re.compile(r"\bxox[abprs]-[A-Za-z0-9-]{10,}")),
    ("JWT", "P1", re.compile(r"\beyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b")),
    ("HEX32", "P2", re.compile(r"\b[0-9a-fA-F]{32,}\b")),
    ("B64_BLOB", "P2", re.compile(r"\b[A-Za-z0-9+/]{40,}={0,2}\b")),
    # --- privacy ---
    ("CN_MOBILE", "P1", re.compile(r"(?<!\d)1[3-9]\d{9}(?!\d)")),
    ("CN_IDCARD", "P0", re.compile(r"(?<!\d)\d{17}[\dXx](?!\d)")),
    ("EMAIL", "P2", re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")),
    ("PRIVATE_IP", "P2", re.compile(r"\b(?:10|192\.168|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b")),
]


def shannon(s: str) -> float:
    if not s:
        return 0.0
    counts = Counter(s)
    n = len(s)
    return -sum((c / n) * math.log2(c / n) for c in counts.values())


def is_placeholder(value: str) -> bool:
    v = value.lower()
    return any(tok in v for tok in PLACEHOLDER_TOKENS)


def redact(value: str) -> str:
    v = value.strip()
    if len(v) <= 6:
        return f"<len={len(v)}>"
    return f"{v[:3]}…{v[-2:]} (len={len(v)})"


def iter_files(repo: str, extras: list[str]):
    out = subprocess.run(
        ["git", "ls-files", "--others", "--exclude-standard"],
        cwd=repo, capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    if out.returncode != 0:
        print(f"git ls-files failed: {out.stderr}", file=sys.stderr)
        return
    seen: set[str] = set()
    for rel in out.stdout.splitlines():
        rel = rel.strip()
        if not rel:
            continue
        p = os.path.join(repo, rel.replace("/", os.sep))
        if os.path.isfile(p):
            seen.add(os.path.normcase(p))
            yield p, True
    for extra in extras:
        base = extra if os.path.isabs(extra) else os.path.join(repo, extra)
        for root, dirs, files in os.walk(base):
            dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
            for f in files:
                p = os.path.join(root, f)
                if os.path.normcase(p) in seen:
                    continue
                seen.add(os.path.normcase(p))
                yield p, False


def looks_textual(path: str) -> bool:
    ext = os.path.splitext(path)[1].lower()
    if ext in TEXT_EXT:
        return True
    if not ext:
        return True
    return False


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", required=True)
    ap.add_argument("--out")
    ap.add_argument("--extra", action="append", default=[])
    ap.add_argument("--max-bytes", type=int, default=4_000_000)
    args = ap.parse_args()

    hits: list[dict] = []
    scanned = 0
    skipped_binary = 0
    files_seen: list[dict] = []

    for path, committed in iter_files(args.repo, args.extra):
        if not looks_textual(path):
            skipped_binary += 1
            continue
        try:
            size = os.path.getsize(path)
            if size > args.max_bytes:
                skipped_binary += 1
                continue
            with open(path, "r", encoding="utf-8", errors="strict") as fh:
                text = fh.read()
        except (UnicodeDecodeError, OSError):
            skipped_binary += 1
            continue
        scanned += 1
        rel = os.path.relpath(path, args.repo).replace(os.sep, "/")
        files_seen.append({"file": rel, "committed": committed, "bytes": len(text)})
        for lineno, line in enumerate(text.splitlines(), 1):
            if len(line) > 4000:
                line = line[:4000]
            for rule_id, sev, rx in RULES:
                for m in rx.finditer(line):
                    value = m.group(0)
                    grp = None
                    try:
                        grp = m.group(1)
                    except IndexError:
                        grp = None
                    candidate = grp if grp else value
                    placeholder = is_placeholder(candidate)
                    ent = shannon(candidate) if len(candidate) >= 8 else 0.0
                    # downgrade pure-placeholder matches; keep for the record
                    eff_sev = sev
                    if placeholder and sev != "P0":
                        eff_sev = "P3-placeholder"
                    if rule_id in {"HEX32", "B64_BLOB"} and ent < 3.4:
                        continue
                    hits.append({
                        "file": rel,
                        "committed": committed,
                        "line": lineno,
                        "rule": rule_id,
                        "severity": eff_sev,
                        "value": redact(candidate),
                        "entropy": round(ent, 3),
                        "placeholder": placeholder,
                        "context": line.strip()[:180],
                    })

    # dedupe identical (file,line,rule)
    dedup: dict[tuple, dict] = {}
    for h in hits:
        dedup.setdefault((h["file"], h["line"], h["rule"]), h)
    hits = sorted(dedup.values(), key=lambda h: (h["severity"], h["file"], h["line"]))

    by_rule = Counter(h["rule"] for h in hits)
    by_sev = Counter(h["severity"] for h in hits)
    report = {
        "repo": os.path.abspath(args.repo),
        "scanned_text_files": scanned,
        "skipped_non_text": skipped_binary,
        "committed_files_scanned": sum(1 for f in files_seen if f["committed"]),
        "hits_total": len(hits),
        "by_severity": dict(by_sev),
        "by_rule": dict(by_rule),
        "hits": hits,
        "files": files_seen,
    }
    payload = json.dumps(report, ensure_ascii=False, indent=2)
    if args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        with open(args.out, "w", encoding="utf-8") as fh:
            fh.write(payload)
    print(json.dumps({k: report[k] for k in (
        "scanned_text_files", "skipped_non_text", "committed_files_scanned",
        "hits_total", "by_severity", "by_rule")}, ensure_ascii=False, indent=2))
    real = [h for h in hits if not h["severity"].startswith("P3")]
    print(f"\n--- non-placeholder hits: {len(real)} ---")
    for h in real[:120]:
        print(f"[{h['severity']:>13}] {h['file']}:{h['line']} {h['rule']} "
              f"ent={h['entropy']} val={h['value']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
