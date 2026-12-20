"""Schema readiness facts used by ``/healthz`` and the migration tests.

``EXPECTED_HEAD`` is intentionally a constant instead of a per-request read of
the Alembic script directory: the health endpoint must be cheap and must not
depend on the migrations folder being present in an installed wheel. The test
suite asserts this constant equals the actual Alembic head, so a new migration
cannot silently leave the readiness check behind.
"""

from __future__ import annotations

from sqlalchemy import inspect, text
from sqlalchemy.engine import Engine

EXPECTED_HEAD = "0001_initial"

REQUIRED_TABLES: tuple[str, ...] = (
    "users",
    "devices",
    "auth_tokens",
    "sync_state",
    "folders",
    "placements",
    "history_entries",
    "releases",
)

# Column probes catch a migration that stopped halfway: table names alone do
# not prove the expected columns exist.
REQUIRED_COLUMN_PROBES: tuple[str, ...] = (
    "SELECT id, version_code, sha256 FROM releases LIMIT 0",
    "SELECT id, public_id, upstream_uid FROM users LIMIT 0",
    "SELECT user_id, revision FROM sync_state LIMIT 0",
)


def check_schema(engine: Engine | None) -> bool:
    """Return ``True`` only for a fully migrated, usable schema.

    Any failure (missing table, wrong revision, unreadable column, database
    error) is folded into ``False`` so the health response never leaks
    internal details.
    """
    if engine is None:  # pragma: no cover - defensive
        return False
    try:
        inspector = inspect(engine)
        if not inspector.has_table("alembic_version"):
            return False
        tables = set(inspector.get_table_names())
        if not set(REQUIRED_TABLES).issubset(tables):
            return False
        with engine.connect() as connection:
            versions = connection.execute(
                text("SELECT version_num FROM alembic_version")
            ).scalars().all()
            if list(versions) != [EXPECTED_HEAD]:
                return False
            for statement in REQUIRED_COLUMN_PROBES:
                connection.execute(text(statement))
        return True
    except Exception:  # noqa: BLE001 - health must never raise or leak
        return False
