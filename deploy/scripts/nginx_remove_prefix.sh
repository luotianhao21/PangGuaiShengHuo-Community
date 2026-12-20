#!/usr/bin/env bash
# Remove the /pangguai-community/ path prefix from the IP:80 nginx site.
#
# DRAFT (stage 1): NOT executed against the server yet.
# Uses the same block-aware helper as the installer; restores the timestamped backup
# if `nginx -t` fails afterwards.
#
# Usage: sudo bash deploy/scripts/nginx_remove_prefix.sh [--purge-snippet] [--dry-run]
set -uo pipefail

TARGET="${PANGGUAI_NGINX_SITE:-/etc/nginx/sites-available/jmcomic-account.conf}"
SNIPPET_DST="${PANGGUAI_NGINX_SNIPPET:-/etc/nginx/snippets/pangguai-community.location.conf}"
NGINX="${NGINX_BIN:-nginx}"
SYSTEMCTL="${SYSTEMCTL:-systemctl}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
HELPER="${SCRIPT_DIR}/nginx_insert_include.py"
STAMP="$(date +%Y%m%d%H%M%S)"
BACKUP="${TARGET}.bak.${STAMP}"
PURGE=0
DRY_RUN=0
for arg in "$@"; do
    case "$arg" in
        --purge-snippet) PURGE=1 ;;
        --dry-run) DRY_RUN=1 ;;
    esac
done

log() { printf '[nginx-prefix] %s\n' "$*"; }
die() { printf '[nginx-prefix] ERROR: %s\n' "$*" >&2; exit 1; }

if [[ ${EUID} -ne 0 && -z "${PANGGUAI_ALLOW_NONROOT:-}" ]]; then
    die "must run as root (or set PANGGUAI_ALLOW_NONROOT=1 for an isolated simulation)"
fi
[[ -f "$TARGET" ]] || die "missing $TARGET"

if ! grep -q "pangguai-community.location.conf" "$TARGET" 2>/dev/null; then
    log "include line not present — nothing to remove"
    exit 0
fi

if [[ $DRY_RUN -eq 1 ]]; then
    log "dry run: would remove the include line from $TARGET"
    exit 0
fi

log "backup -> $BACKUP"
cp -a "$TARGET" "$BACKUP"
python3 "$HELPER" remove --file "$TARGET" --match "pangguai-community.location.conf" || die "remove failed"

if ! $NGINX -t; then
    log "nginx -t failed — restoring $BACKUP"
    cp -a "$BACKUP" "$TARGET"
    $NGINX -t && $SYSTEMCTL reload nginx || true
    die "reverted"
fi
$SYSTEMCTL reload nginx
log "include removed and nginx reloaded"

if [[ $PURGE -eq 1 ]]; then
    rm -f "$SNIPPET_DST"
    log "snippet removed: $SNIPPET_DST"
else
    log "snippet kept at $SNIPPET_DST (pass --purge-snippet to delete)"
fi
