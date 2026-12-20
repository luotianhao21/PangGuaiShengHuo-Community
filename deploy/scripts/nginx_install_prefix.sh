#!/usr/bin/env bash
# Install the /pangguai-community/ path prefix into the confirmed IP:80 nginx site.
#
# DRAFT (stage 1): reviewed, locally simulated; NOT executed against the server yet.
#
# Placement is decided by deploy/scripts/nginx_insert_include.py, which parses real
# server{} blocks and requires exactly one block with `server_name <IP>;` AND
# `listen ... 80;`. It never falls back to "the last brace in the file".
#
# Safety net (all automatic):
#   1. timestamped backup of the site file
#   2. helper refuses 0 or >1 candidate blocks (ambiguous config is never patched)
#   3. `nginx -t` before reload
#   4. semantic probe after reload: GET /pangguai-community/api/v1/healthz with the
#      site's own Host header must answer 200; otherwise restore + reload + fail
#
# Usage: sudo bash deploy/scripts/nginx_install_prefix.sh [--dry-run] [--skip-health]
set -euo pipefail

TARGET="${PANGGUAI_NGINX_SITE:-/etc/nginx/sites-available/jmcomic-account.conf}"
SNIPPET_DST="${PANGGUAI_NGINX_SNIPPET:-/etc/nginx/snippets/pangguai-community.location.conf}"
SERVER_NAME="${PANGGUAI_SERVER_NAME:-124.221.150.117}"
PREFIX="${PANGGUAI_PREFIX:-/pangguai-community}"
INCLUDE_LINE="    include ${SNIPPET_DST};"
NGINX="${NGINX_BIN:-nginx}"
SYSTEMCTL="${SYSTEMCTL:-systemctl}"
CURL="${CURL:-curl}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SNIPPET_SRC="${SCRIPT_DIR}/../nginx/pangguai-community.location.conf"
HELPER="${SCRIPT_DIR}/nginx_insert_include.py"
STAMP="$(date +%Y%m%d%H%M%S)"
DRY_RUN=0
SKIP_HEALTH=0
for arg in "$@"; do
    case "$arg" in
        --dry-run) DRY_RUN=1 ;;
        --skip-health) SKIP_HEALTH=1 ;;
    esac
done

log() { printf '[nginx-prefix] %s\n' "$*"; }
die() { printf '[nginx-prefix] ERROR: %s\n' "$*" >&2; exit 1; }

if [[ ${EUID} -ne 0 && -z "${PANGGUAI_ALLOW_NONROOT:-}" ]]; then
    die "must run as root (or set PANGGUAI_ALLOW_NONROOT=1 for an isolated simulation)"
fi
[[ -f "$TARGET" ]] || die "missing $TARGET"
[[ -f "$SNIPPET_SRC" ]] || die "missing $SNIPPET_SRC"
[[ -f "$HELPER" ]] || die "missing $HELPER"

# --- 1. placement check (no writes yet) -------------------------------------
log "locate server block for ${SERVER_NAME} listen 80 in $TARGET"
python3 "$HELPER" check --file "$TARGET" --server-name "$SERVER_NAME" --include-line "$INCLUDE_LINE" \
    || die "could not identify exactly one target server block — refusing to edit"

BACKUP="${TARGET}.bak.${STAMP}"
if [[ $DRY_RUN -eq 1 ]]; then
    log "dry run: would backup to $BACKUP, install $SNIPPET_DST and insert the include line"
    python3 "$HELPER" check --file "$TARGET" --server-name "$SERVER_NAME" --include-line "$INCLUDE_LINE"
    exit 0
fi

# --- 2. edit -----------------------------------------------------------------
log "backup -> $BACKUP"
cp -a "$TARGET" "$BACKUP"
log "install snippet -> $SNIPPET_DST"
install -m 0644 -D "$SNIPPET_SRC" "$SNIPPET_DST"

if ! python3 "$HELPER" insert --file "$TARGET" --server-name "$SERVER_NAME" --include-line "$INCLUDE_LINE"; then
    log "insert failed — restoring $BACKUP"
    cp -a "$BACKUP" "$TARGET"
    rm -f "$SNIPPET_DST"
    die "no change applied"
fi

restore_all() {
    log "restoring $BACKUP and removing $SNIPPET_DST"
    cp -a "$BACKUP" "$TARGET"
    rm -f "$SNIPPET_DST"
    $NGINX -t && $SYSTEMCTL reload nginx || true
}

# --- 3. syntax gate ----------------------------------------------------------
if ! $NGINX -t; then
    restore_all
    die "nginx -t failed; previous configuration restored"
fi

$SYSTEMCTL reload nginx

# --- 4. semantic gate --------------------------------------------------------
if [[ $SKIP_HEALTH -eq 0 ]]; then
    code=""
    for _ in $(seq 1 10); do
        code="$($CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 \
            -H "Host: ${SERVER_NAME}" "http://127.0.0.1${PREFIX}/api/v1/healthz" 2>/dev/null || true)"
        [[ "$code" == "200" ]] && break
        sleep 1
    done
    if [[ "$code" != "200" ]]; then
        restore_all
        die "semantic probe failed (${PREFIX}/api/v1/healthz -> ${code:-no-response}); configuration restored"
    fi
    log "semantic probe ok (${PREFIX}/api/v1/healthz -> 200)"
else
    log "semantic probe skipped (--skip-health)"
fi

log "applied; backup kept at $BACKUP"
log "revert with: bash deploy/scripts/nginx_remove_prefix.sh --purge-snippet"
