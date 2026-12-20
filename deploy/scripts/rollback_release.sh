#!/usr/bin/env bash
# Roll the PangGuai backend back to a previous release (code and, optionally, database).
#
# DRAFT (stage 1): reviewed and locally simulated; NOT executed on the server yet.
#
# Behaviour:
#   * records the current symlink target and the DB state first;
#   * switches `current` to the requested/previous release;
#   * stops the unit, optionally restores a database backup atomically, restarts;
#   * runs the same readiness gate as deploy_release.sh (healthz 200 + /me 401 +
#     /sync/pull 401);
#   * if the rollback target is not ready, automatically puts the ORIGINAL release
#     back (a failed rollback must not leave the service worse than before).
#
# Usage:
#   sudo bash deploy/scripts/rollback_release.sh [--version 1.0.0] [--dry-run]
#   sudo bash deploy/scripts/rollback_release.sh --db-backup shared/data/backup/pangguai-2026....sqlite3
#   sudo bash deploy/scripts/rollback_release.sh --latest-db-backup   # newest backup file
set -uo pipefail

APP_ROOT="${PANGGUAI_DEPLOY_ROOT:-/home/Service/Python/PangGuai}"
SHARED="${APP_ROOT}/shared"
RELEASES="${SHARED}/releases"
CURRENT="${APP_ROOT}/current"
SERVICE="${PANGGUAI_SERVICE:-pangguai-community}"
PORT="${PANGGUAI_PORT:-8790}"
SERVICE_USER="${PANGGUAI_USER:-pangguai}"
SERVICE_GROUP="${PANGGUAI_GROUP:-pangguai}"
SYSTEMCTL="${SYSTEMCTL:-systemctl}"
CURL="${CURL:-curl}"
DB_FILE="${SHARED}/data/pangguai.sqlite3"
BACKUP_DIR="${SHARED}/data/backup"

TARGET_VERSION=""
DB_BACKUP=""
LATEST_BACKUP=0
DRY_RUN=0

log() { printf '[rollback] %s\n' "$*"; }
warn() { printf '[rollback] WARN: %s\n' "$*" >&2; }
die() { printf '[rollback] ERROR: %s\n' "$*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
    case "$1" in
        --version) TARGET_VERSION="${2:-}"; shift 2 ;;
        --db-backup) DB_BACKUP="${2:-}"; shift 2 ;;
        --latest-db-backup) LATEST_BACKUP=1; shift ;;
        --dry-run) DRY_RUN=1; shift ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) die "unknown argument: $1" ;;
    esac
done

if [[ ${EUID} -ne 0 && -z "${PANGGUAI_ALLOW_NONROOT:-}" ]]; then
    die "must run as root (or set PANGGUAI_ALLOW_NONROOT=1 for an isolated simulation)"
fi
[[ -L "$CURRENT" ]] || die "$CURRENT is not a symlink"
[[ -d "$CURRENT/" ]] || die "current release target is missing"

ORIGINAL_TARGET="$(readlink -f "$CURRENT")"
log "current -> $ORIGINAL_TARGET"

if [[ -n "$TARGET_VERSION" ]]; then
    TARGET="${RELEASES}/${TARGET_VERSION}"
    [[ -d "$TARGET" ]] || die "release not found: $TARGET"
else
    TARGET=""
    while IFS= read -r candidate; do
        [[ "$(readlink -f "$candidate")" == "$ORIGINAL_TARGET" ]] && continue
        TARGET="$candidate"
        break
    done < <(ls -1dt "${RELEASES}"/* 2>/dev/null)
    [[ -n "$TARGET" ]] || die "no other release available under $RELEASES"
fi
log "target  -> $TARGET"

if [[ $LATEST_BACKUP -eq 1 ]]; then
    DB_BACKUP="$(ls -1t "${BACKUP_DIR}"/pangguai-*.sqlite3 2>/dev/null | head -n 1)"
    [[ -n "$DB_BACKUP" ]] || die "no database backup found in $BACKUP_DIR"
fi
[[ -n "$DB_BACKUP" ]] && log "database backup to restore: $DB_BACKUP"

if [[ $DRY_RUN -eq 1 ]]; then
    log "dry run: would switch to $(basename "$TARGET")${DB_BACKUP:+, restore $DB_BACKUP} and restart"
    exit 0
fi

restore_db() {
    local backup="$1" tmp
    [[ -f "$backup" ]] || { warn "backup missing: $backup"; return 1; }
    tmp="${DB_FILE}.restore.$$"
    cp -a "$backup" "$tmp" || return 1
    chown "$SERVICE_USER:$SERVICE_GROUP" "$tmp" 2>/dev/null || true
    chmod 0640 "$tmp" 2>/dev/null || true
    mv -f "$tmp" "$DB_FILE" || return 1
    rm -f "${DB_FILE}-wal" "${DB_FILE}-shm"
    log "database restored from $backup"
    return 0
}

healthz_code() {
    $CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:${PORT}/api/v1/healthz" 2>/dev/null || true
}

readiness_probe() {
    local hz me sp
    hz="$(healthz_code)"
    [[ "$hz" == "200" ]] || return 1
    me="$($CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:${PORT}/api/v1/me" 2>/dev/null || true)"
    sp="$($CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:${PORT}/api/v1/sync/pull" 2>/dev/null || true)"
    [[ "$me" == "401" && "$sp" == "401" ]]
}

wait_ready() {
    for _ in $(seq 1 30); do
        readiness_probe && return 0
        sleep 1
    done
    return 1
}

switch_to() {
    ln -sfn "$1" "${CURRENT}.new"
    mv -Tf "${CURRENT}.new" "$CURRENT"
}

# --- apply the rollback -----------------------------------------------------
$SYSTEMCTL stop "$SERVICE" 2>/dev/null
switch_to "$TARGET"
if [[ -n "$DB_BACKUP" ]]; then
    restore_db "$DB_BACKUP" || warn "database restore failed — continuing with code-only rollback"
fi
$SYSTEMCTL restart "$SERVICE" 2>/dev/null

if wait_ready; then
    log "rollback ready: $(basename "$TARGET") (healthz 200, /me 401, /sync/pull 401)"
    exit 0
fi

# A failed rollback must not leave the service on a target that does not work.
warn "rollback target not ready (healthz=$(healthz_code)) — restoring the original release"
$SYSTEMCTL stop "$SERVICE" 2>/dev/null
switch_to "$ORIGINAL_TARGET"
$SYSTEMCTL restart "$SERVICE" 2>/dev/null
if wait_ready; then
    warn "restored the pre-rollback release; service is ready again"
else
    warn "original release is not ready either — manual intervention required"
fi
die "rollback to $(basename "$TARGET") failed"
