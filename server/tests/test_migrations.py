"""Migration and SQLite configuration tests."""

from __future__ import annotations

from alembic.autogenerate import compare_metadata
from alembic.migration import MigrationContext
import pytest
from sqlalchemy import create_engine, inspect, text
from sqlalchemy.exc import IntegrityError

from pangguai_server import migrate, schema
from pangguai_server.models import Base

EXPECTED_TABLES = {
    "users",
    "devices",
    "auth_tokens",
    "sync_state",
    "folders",
    "placements",
    "history_entries",
    "releases",
}


def test_upgrade_creates_schema(settings):
    migrate.upgrade(settings.database_url)
    engine = create_engine(settings.database_url)
    try:
        tables = set(inspect(engine).get_table_names())
    finally:
        engine.dispose()
    assert EXPECTED_TABLES <= tables
    assert "alembic_version" in tables


def test_migration_matches_models(settings):
    migrate.upgrade(settings.database_url)
    engine = create_engine(settings.database_url)
    try:
        with engine.connect() as connection:
            context = MigrationContext.configure(connection, opts={"compare_type": True})
            differences = compare_metadata(context, Base.metadata)
    finally:
        engine.dispose()
    assert differences == []


def test_downgrade_and_reupgrade(settings):
    migrate.upgrade(settings.database_url)
    migrate.downgrade(settings.database_url, "base")
    engine = create_engine(settings.database_url)
    try:
        tables = set(inspect(engine).get_table_names())
    finally:
        engine.dispose()
    assert not (EXPECTED_TABLES & tables)
    migrate.upgrade(settings.database_url)
    engine = create_engine(settings.database_url)
    try:
        assert EXPECTED_TABLES <= set(inspect(engine).get_table_names())
    finally:
        engine.dispose()


def test_sqlite_wal_and_foreign_keys(app):
    engine = app.extensions["pangguai_db"].engine
    with engine.connect() as connection:
        assert connection.execute(text("PRAGMA journal_mode")).scalar_one().lower() == "wal"
        assert connection.execute(text("PRAGMA foreign_keys")).scalar_one() == 1
        assert connection.execute(text("PRAGMA busy_timeout")).scalar_one() == 5000
        assert connection.execute(text("PRAGMA synchronous")).scalar_one() == 1


def test_foreign_keys_are_enforced(app):
    engine = app.extensions["pangguai_db"].engine
    with engine.begin() as connection:
        with pytest.raises(IntegrityError):
            connection.execute(
                text(
                    "INSERT INTO devices (user_id, device_key, platform, created_at, last_seen_at) "
                    "VALUES (9999, 'orphan', 'android', 1, 1)"
                )
            )


def test_schema_head_matches_migrations():
    assert schema.EXPECTED_HEAD == migrate.head_revision()
