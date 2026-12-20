#!/usr/bin/env bash
# Post-deploy acceptance probe for the PangGuai backend.
#
# DRAFT (stage 1): safe to run at any time — only GET requests and systemd reads.
#
# The update API check uses the contract's parameter name (`version_code`) and asserts
# the real response shape instead of treating error codes as success:
#   * 200 + updateAvailable=false + latest=null      -> ok (no release published yet)
#   * 200 + updateAvailable=true  + latest complete  -> ok (release published)
#   * anything else (422/500/no body/partial fields) -> FAIL
#
# The readiness gate additionally requires the auth-protected routes to answer 401,
# because /healthz alone stays green on a database whose schema was never migrated.
#
# Usage: bash deploy/scripts/verify_deployment.sh [--prefix /pangguai-community] [--host 124.221.150.117]
set -uo pipefail

SERVICE="${PANGGUAI_SERVICE:-pangguai-community}"
PORT="${PANGGUAI_PORT:-8790}"
PREFIX="${PANGGUAI_PREFIX:-/pangguai-community}"
PUBLIC_HOST="${PANGGUAI_SERVER_NAME:-124.221.150.117}"
CURL="${CURL:-curl}"
SYSTEMCTL="${SYSTEMCTL:-systemctl}"
PYTHON3="${PYTHON3:-python3}"
FAILURES=0

while [[ $# -gt 0 ]]; do
    case "$1" in
        --prefix) PREFIX="${2:-}"; shift 2 ;;
        --host)   PUBLIC_HOST="${2:-}"; shift 2 ;;
        -h|--help) sed -n '2,18p' "$0"; exit 0 ;;
        *) printf 'unknown argument: %s\n' "$1" >&2; exit 2 ;;
    esac
done

ok()   { printf '  [ OK ] %s\n' "$*"; }
bad()  { printf '  [FAIL] %s\n' "$*"; FAILURES=$((FAILURES + 1)); }
info() { printf '\n== %s ==\n' "$*"; }

code_of() { $CURL -sS -o /dev/null -w '%{http_code}' --max-time 5 "$@" 2>/dev/null || true; }

info "systemd unit"
if $SYSTEMCTL is-active --quiet "$SERVICE"; then
    ok "unit $SERVICE is active"
else
    bad "unit $SERVICE is not active"
    $SYSTEMCTL --no-pager --lines=20 status "$SERVICE" 2>/dev/null || true
fi

info "loopback health (gunicorn direct)"
BODY_FILE="$(mktemp)"
HTTP="$(code_of -o "$BODY_FILE" "http://127.0.0.1:${PORT}/api/v1/healthz")"
if [[ "$HTTP" == "200" ]]; then
    if $PYTHON3 - "$BODY_FILE" <<'PY'
import json, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
assert d.get("status") == "ok", d
assert d.get("database") == "ok", d
PY
    then ok "healthz 200 with status=ok database=ok"
    else bad "healthz returned 200 but body is not healthy"
    fi
else
    bad "healthz -> ${HTTP:-no-response}"
fi
rm -f "$BODY_FILE"

info "readiness: protected routes must answer 401"
ME="$(code_of "http://127.0.0.1:${PORT}/api/v1/me")"
SP="$(code_of "http://127.0.0.1:${PORT}/api/v1/sync/pull")"
[[ "$ME" == "401" ]] && ok "GET /api/v1/me -> 401 (routing + ORM loaded)" || bad "GET /api/v1/me -> ${ME:-no-response} (expected 401; 500 means schema/ORM failure)"
[[ "$SP" == "401" ]] && ok "GET /api/v1/sync/pull -> 401" || bad "GET /api/v1/sync/pull -> ${SP:-no-response} (expected 401)"

info "update API semantics (contract param: version_code)"
UPD_BODY="$(mktemp)"
UPD_CODE="$(code_of -o "$UPD_BODY" "http://127.0.0.1:${PORT}/api/v1/app/update?platform=android&channel=stable&version_code=0")"
if [[ "$UPD_CODE" != "200" ]]; then
    bad "GET /api/v1/app/update?version_code=0 -> ${UPD_CODE:-no-response} (expected 200; 422 means wrong parameter, 500 means schema failure)"
    head -c 300 "$UPD_BODY" 2>/dev/null; echo
else
    if $PYTHON3 - "$UPD_BODY" <<'PY'
import json, re, sys
d = json.load(open(sys.argv[1], encoding="utf-8"))
problems = []
if not isinstance(d.get("updateAvailable"), bool):
    problems.append("updateAvailable missing or not a boolean")
latest = d.get("latest")
if d.get("updateAvailable"):
    if not isinstance(latest, dict):
        problems.append("latest must be an object when updateAvailable=true")
    else:
        for key in ("id", "versionCode", "versionName", "packageName", "sha256", "size", "downloadUrl"):
            if key not in latest:
                problems.append(f"latest.{key} missing")
        if "versionCode" in latest and not isinstance(latest["versionCode"], int):
            problems.append("latest.versionCode is not an integer")
        if isinstance(latest.get("sha256"), str) and not re.fullmatch(r"[0-9a-f]{64}", latest["sha256"]):
            problems.append("latest.sha256 is not 64 lowercase hex chars")
        if isinstance(latest.get("size"), int) and latest["size"] <= 0:
            problems.append("latest.size is not positive")
else:
    if latest is not None:
        problems.append("latest must be null when updateAvailable=false")
print(json.dumps({"updateAvailable": d.get("updateAvailable"),
                  "latestVersionCode": (latest or {}).get("versionCode") if isinstance(latest, dict) else None,
                  "problems": problems}, ensure_ascii=False))
sys.exit(1 if problems else 0)
PY
    then ok "update API contract-shaped (see values above)"
    else bad "update API returned 200 but the body violates the contract"
    fi
fi
rm -f "$UPD_BODY"

info "nginx path prefix (production entry)"
CODE="$(code_of -H "Host: ${PUBLIC_HOST}" "http://127.0.0.1${PREFIX}/api/v1/healthz")"
[[ "$CODE" == "200" ]] && ok "GET ${PREFIX}/api/v1/healthz -> 200" || bad "GET ${PREFIX}/api/v1/healthz -> ${CODE:-no-response}"
CODE="$(code_of -H "Host: ${PUBLIC_HOST}" "http://127.0.0.1${PREFIX}")"
[[ "$CODE" == "301" ]] && ok "GET ${PREFIX} -> 301 (canonical trailing slash)" || bad "GET ${PREFIX} -> ${CODE:-no-response} (expected 301)"

info "gunicorn workers"
if pgrep -f 'gunicorn.*:8790' >/dev/null 2>&1; then
    ok "gunicorn listening on 8790"
else
    bad "no gunicorn process bound to 8790"
fi

info "recent errors in journal (last 10 min)"
ERRORS="$(journalctl -u "$SERVICE" --since '-10 min' --no-pager 2>/dev/null | grep -ciE '\b(error|traceback|critical)\b' || true)"
[[ "${ERRORS:-0}" -eq 0 ]] && ok "no error lines in the last 10 minutes" || bad "${ERRORS} error-like line(s) in journal"

printf '\n'
if [[ $FAILURES -eq 0 ]]; then
    printf 'RESULT: PASS\n'
    exit 0
fi
printf 'RESULT: FAIL (%d check(s))\n' "$FAILURES"
exit 1
