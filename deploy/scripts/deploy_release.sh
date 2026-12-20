#!/usr/bin/env bash
# Install or upgrade a PangGuai server release on the Debian host.
#
# DRAFT (stage 1): reviewed and locally simulated; NOT executed on the server yet.
#
# Rollback contract (what actually happens on failure):
#   * a database backup is taken before any schema change;
#   * the current release symlink target is recorded before the switch;
#   * if migration, switch, restart or the readiness gate fails, the script
#       - stops the unit,
#       - restores the pre-migration database **file** atomically (copy + mv on the
#         same filesystem, stale -wal/-shm removed),
#       - restores the previous `current` symlink (when there is one),
#       - restarts and re-runs the readiness gate, reporting the outcome;
#   * on a FIRST deployment failure there is no previous release to return to, so the
#     script stops the unit, removes the `current` symlink and leaves the backup in
#     place: the service is left disabled-by-absence rather than half-running.
#   Downgrade of an applied migration is intentionally NOT attempted; the database
#   file is restored instead. See deploy-plan.md §4.
#
# Layout maintained:
#   $APP_ROOT/current -> shared/releases/<version>
#   $APP_ROOT/venv/                         Python venv owned by the service user
#   $APP_ROOT/shared/data/pangguai.sqlite3  SQLite (WAL)
#   $APP_ROOT/shared/data/backup/           pre-migration backups
#   $APP_ROOT/shared/pangguai.env           0600 EnvironmentFile
#
# Every external command can be overridden (SYSTEMCTL, CURL, RUNUSER, USERADD,
# PYTHON3, TAR) and the root can be redirected with PANGGUAI_DEPLOY_ROOT so the
# rollback path can be exercised in an isolated simulation.
#
# Usage:
#   sudo bash deploy/scripts/deploy_release.sh --tarball /root/pangguai-server-1.0.0.tar.gz --version 1.0.0
#   ... [--force] [--skip-pip] [--dry-run]
set -euo pipefail

APP_ROOT="${PANGGUAI_DEPLOY_ROOT:-/home/Service/Python/PangGuai}"
SHARED="${APP_ROOT}/shared"
RELEASES="${SHARED}/releases"
CURRENT="${APP_ROOT}/current"
VENV="${APP_ROOT}/venv"
ENV_FILE="${SHARED}/pangguai.env"
SERVICE="${PANGGUAI_SERVICE:-pangguai-community}"
PORT="${PANGGUAI_PORT:-8790}"
SERVICE_USER="${PANGGUAI_USER:-pangguai}"
SERVICE_GROUP="${PANGGUAI_GROUP:-pangguai}"
SYSTEMCTL="${SYSTEMCTL:-systemctl}"
CURL="${CURL:-curl}"
RUNUSER="${RUNUSER:-runuser}"
USERADD="${USERADD:-useradd}"
PYTHON3="${PYTHON3:-python3}"
TAR="${TAR:-tar}"

TARBALL=""
VERSION=""
FORCE=0
SKIP_PIP=0
DRY_RUN=0

log()  { printf '[deploy] %s\n' "$*"; }
warn() { printf '[deploy] WARN: %s\n' "$*" >&2; }
die()  { printf '[deploy] ERROR: %s\n' "$*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
    case "$1" in
        --tarball)  TARBALL="${2:-}"; shift 2 ;;
        --version)  VERSION="${2:-}"; shift 2 ;;
        --force)    FORCE=1; shift ;;
        --skip-pip) SKIP_PIP=1; shift ;;
        --dry-run)  DRY_RUN=1; shift ;;
        -h|--help)  sed -n '2,40p' "$0"; exit 0 ;;
        *)          die "unknown argument: $1" ;;
    esac
done

if [[ ${EUID} -ne 0 && -z "${PANGGUAI_ALLOW_NONROOT:-}" ]]; then
    die "must run as root (or set PANGGUAI_ALLOW_NONROOT=1 for an isolated simulation)"
fi
[[ -n "$TARBALL" && -n "$VERSION" ]] || die "--tarball and --version are required"
[[ -f "$TARBALL" ]] || die "tarball not found: $TARBALL"
[[ "$VERSION" =~ ^[0-9A-Za-z][0-9A-Za-z._-]{0,63}$ ]] || die "invalid version string: $VERSION"
[[ -f "$ENV_FILE" ]] || die "missing EnvironmentFile $ENV_FILE (copy deploy/env/pangguai.env.example and fill it)"
[[ "$(stat -c '%a' "$ENV_FILE" 2>/dev/null || echo 600)" == "600" ]] || warn "$ENV_FILE is not mode 0600"

RELEASE_DIR="${RELEASES}/${VERSION}"
STAMP="$(date +%Y%m%d%H%M%S)"
DB_FILE="${SHARED}/data/pangguai.sqlite3"
DB_BACKUP=""
MIGRATION_STARTED=0
PREV_TARGET=""

log "release=${VERSION} tarball=${TARBALL} root=${APP_ROOT} dry-run=${DRY_RUN}"

# --- helpers ----------------------------------------------------------------
run_as_service() {
    # Same EnvironmentFile the unit uses. cd into the release directory first, because
    # `python -m pangguai_server` resolves the package from the working directory —
    # systemd uses WorkingDirectory=<current>, so the CLI must behave the same way.
    $RUNUSER -u "$SERVICE_USER" -- bash -c 'set -euo pipefail; set -a; . "$1"; set +a; cd "$2"; shift 2; exec "$@"' \
        _ "$ENV_FILE" "${RELEASE_DIR:-$CURRENT}" "$@"
}

healthz_code() {
    $CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:${PORT}/api/v1/healthz" 2>/dev/null || true
}

# healthz alone can report ok on a database that never got its schema, so the gate also
# requires the auth-protected routes to answer 401 (proves routing + ORM are loaded).
readiness_probe() {
    local hz me sp
    hz="$(healthz_code)"
    [[ "$hz" == "200" ]] || return 1
    me="$($CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:${PORT}/api/v1/me" 2>/dev/null || true)"
    sp="$($CURL -sS -o /dev/null -w '%{http_code}' --max-time 3 "http://127.0.0.1:${PORT}/api/v1/sync/pull" 2>/dev/null || true)"
    [[ "$me" == "401" && "$sp" == "401" ]] || return 1
    return 0
}

wait_ready() {
    for _ in $(seq 1 30); do
        readiness_probe && return 0
        sleep 1
    done
    return 1
}

restore_db() {
    local backup="$1" tmp
    [[ -f "$backup" ]] || { warn "database backup $backup is missing"; return 1; }
    tmp="${DB_FILE}.restore.$$"
    cp -a "$backup" "$tmp" || return 1
    chown "$SERVICE_USER:$SERVICE_GROUP" "$tmp" 2>/dev/null || true
    chmod 0640 "$tmp" 2>/dev/null || true
    mv -f "$tmp" "$DB_FILE" || return 1
    # stale WAL/SHM from the failed release must not be replayed onto the restored file
    rm -f "${DB_FILE}-wal" "${DB_FILE}-shm"
    log "database restored from $backup"
    return 0
}

rollback() {
    set +e
    local reason="$1"
    warn "rolling back: $reason"
    $SYSTEMCTL stop "$SERVICE" 2>/dev/null

    if [[ $MIGRATION_STARTED -eq 1 && -n "$DB_BACKUP" ]]; then
        restore_db "$DB_BACKUP" || warn "database restore failed — manual restore required from $DB_BACKUP"
    fi

    if [[ -n "$PREV_TARGET" && -d "$PREV_TARGET" ]]; then
        ln -sfn "$PREV_TARGET" "${CURRENT}.new"
        mv -Tf "${CURRENT}.new" "$CURRENT"
        $SYSTEMCTL restart "$SERVICE" 2>/dev/null
        if wait_ready; then
            warn "rolled back to $(basename "$PREV_TARGET"); readiness gate green again"
            set -e
            return 0
        fi
        warn "rollback target is not ready either — service left running for inspection"
        set -e
        return 1
    fi

    # first deployment: leave nothing half-enabled
    rm -f "$CURRENT"
    $SYSTEMCTL stop "$SERVICE" 2>/dev/null
    warn "first deployment failed: unit stopped, 'current' symlink removed; release left at $RELEASE_DIR for inspection"
    warn "database backup (if any): ${DB_BACKUP:-none}"
    set -e
    return 1
}

# --- 1. service account and directories -------------------------------------
if ! id -u "$SERVICE_USER" >/dev/null 2>&1; then
    log "create system user ${SERVICE_USER}"
    if [[ $DRY_RUN -eq 0 ]]; then
        $USERADD --system --user-group --home-dir "$APP_ROOT" --shell /usr/sbin/nologin "$SERVICE_USER" \
            || warn "could not create ${SERVICE_USER} (simulation?)"
    fi
fi
for d in "$SHARED/data" "$SHARED/data/backup" "$SHARED/releases" "$SHARED/logs"; do
    [[ $DRY_RUN -eq 1 ]] || install -d -o "$SERVICE_USER" -g "$SERVICE_GROUP" -m 0750 "$d" 2>/dev/null || mkdir -p "$d"
done

# --- 2. pre-migration backup ------------------------------------------------
if [[ -f "$DB_FILE" ]]; then
    DB_BACKUP="${SHARED}/data/backup/pangguai-${STAMP}.sqlite3"
    log "backup database -> $DB_BACKUP"
    if [[ $DRY_RUN -eq 0 ]]; then
        # sqlite3 CLI is not installed on the host; use the stdlib backup API.
        $PYTHON3 - "$DB_FILE" "$DB_BACKUP" <<'PY'
import sqlite3, sys
src, dst = sys.argv[1], sys.argv[2]
with sqlite3.connect(src) as s, sqlite3.connect(dst) as d:
    s.backup(d)
PY
        chown "$SERVICE_USER:$SERVICE_GROUP" "$DB_BACKUP" 2>/dev/null || true
        chmod 0640 "$DB_BACKUP" 2>/dev/null || true
    fi
else
    log "no existing database — first deployment (no backup to restore)"
fi

if [[ -L "$CURRENT" ]]; then
    PREV_TARGET="$(readlink -f "$CURRENT")"
    log "current release -> $PREV_TARGET"
fi

# --- 3. unpack the release --------------------------------------------------
if [[ -d "$RELEASE_DIR" && $FORCE -eq 0 ]]; then
    die "$RELEASE_DIR already exists (pass --force to replace)"
fi
if [[ $DRY_RUN -eq 0 ]]; then
    rm -rf "$RELEASE_DIR"
    install -d -o "$SERVICE_USER" -g "$SERVICE_GROUP" -m 0750 "$RELEASE_DIR" 2>/dev/null || mkdir -p "$RELEASE_DIR"
    $TAR -xzf "$TARBALL" -C "$RELEASE_DIR"
    if [[ ! -f "${RELEASE_DIR}/wsgi.py" ]]; then
        entries=("${RELEASE_DIR}"/*)
        if [[ ${#entries[@]} -eq 1 && -d "${entries[0]}" && -f "${entries[0]}/wsgi.py" ]]; then
            log "flattening ${entries[0]}"
            shopt -s dotglob
            mv "${entries[0]}"/* "$RELEASE_DIR"/
            shopt -u dotglob
            rmdir "${entries[0]}"
        fi
    fi
    [[ -f "${RELEASE_DIR}/wsgi.py" ]] || { rollback "release payload has no wsgi.py"; die "payload invalid"; }
    [[ -f "${RELEASE_DIR}/requirements.txt" ]] || { rollback "release payload has no requirements.txt"; die "payload invalid"; }
    chown -R "$SERVICE_USER:$SERVICE_GROUP" "$RELEASE_DIR" 2>/dev/null || true
    chmod -R g-w,o-rwx "$RELEASE_DIR" 2>/dev/null || true
fi

# --- 4. virtualenv + dependencies -------------------------------------------
if [[ ! -x "${VENV}/bin/python" ]]; then
    log "create venv at $VENV"
    [[ $DRY_RUN -eq 1 ]] || { $PYTHON3 -m venv "$VENV" && chown -R "$SERVICE_USER:$SERVICE_GROUP" "$VENV"; }
fi
if [[ $SKIP_PIP -eq 0 && $DRY_RUN -eq 0 ]]; then
    log "install runtime requirements (pip index from /etc/pip.conf: tencentyun mirror)"
    $RUNUSER -u "$SERVICE_USER" -- "${VENV}/bin/pip" install --disable-pip-version-check -q \
        -r "${RELEASE_DIR}/requirements.txt" || { rollback "pip install failed"; die "dependency install failed"; }
fi

# --- 5. record schema state, then migrate -----------------------------------
if [[ $DRY_RUN -eq 0 ]]; then
    log "current schema: $(run_as_service "${VENV}/bin/python" -m pangguai_server db current 2>&1 | tail -n 1 || echo unknown)"
    log "alembic upgrade (python -m pangguai_server db upgrade)"
    MIGRATION_STARTED=1
    if ! run_as_service "${VENV}/bin/python" -m pangguai_server db upgrade; then
        rollback "database migration failed"
        die "deployment of ${VERSION} failed (migration)"
    fi
fi

# --- 6. atomic switch + restart --------------------------------------------
if [[ $DRY_RUN -eq 0 ]]; then
    log "switch current -> $RELEASE_DIR"
    ln -sfn "$RELEASE_DIR" "${CURRENT}.new"
    mv -Tf "${CURRENT}.new" "$CURRENT"
    $SYSTEMCTL daemon-reload || true
    if ! $SYSTEMCTL restart "$SERVICE"; then
        rollback "systemctl restart failed"
        die "deployment of ${VERSION} failed (restart)"
    fi
fi

# --- 7. readiness gate ------------------------------------------------------
if [[ $DRY_RUN -eq 1 ]]; then
    log "dry run complete — nothing was changed"
    exit 0
fi

if wait_ready; then
    log "ready: ${VERSION} (healthz 200, /me 401, /sync/pull 401)"
    $SYSTEMCTL --no-pager --lines=0 status "$SERVICE" | head -n 3 || true
    exit 0
fi

rollback "readiness gate failed (healthz=$(healthz_code))"
die "deployment of ${VERSION} failed (readiness)"
