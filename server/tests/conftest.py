"""Shared pytest fixtures.

Every test gets an isolated data dir, release dir and a freshly migrated SQLite
database, plus an injected in-memory upstream verifier (no network).
"""

from __future__ import annotations

import hashlib
import sys
from pathlib import Path

import pytest

SERVER_ROOT = Path(__file__).resolve().parents[1]
if str(SERVER_ROOT) not in sys.path:
    sys.path.insert(0, str(SERVER_ROOT))

from pangguai_server import clock, migrate  # noqa: E402
from pangguai_server.app import create_app  # noqa: E402
from pangguai_server.config import Settings  # noqa: E402
from pangguai_server.upstream import StaticUpstreamVerifier  # noqa: E402
from support import ADMIN_TOKEN, PROOFS  # noqa: E402


@pytest.fixture()
def settings(tmp_path: Path) -> Settings:
    env = {
        "PANGGUAI_ENV": "testing",
        "PANGGUAI_DATA_DIR": str(tmp_path / "data"),
        "PANGGUAI_RELEASES_DIR": str(tmp_path / "releases"),
        "PANGGUAI_UPSTREAM_MODE": "disabled",
        "PANGGUAI_ADMIN_TOKEN_SHA256": hashlib.sha256(ADMIN_TOKEN.encode()).hexdigest(),
        "PANGGUAI_ACCESS_TOKEN_TTL_SECONDS": "3600",
        "PANGGUAI_REFRESH_TOKEN_TTL_SECONDS": "2592000",
        "PANGGUAI_SYNC_MAX_CHANGES": "200",
        "PANGGUAI_SYNC_MAX_BYTES": "262144",
        "PANGGUAI_MAX_UPLOAD_MB": "64",
        "PANGGUAI_LOG_LEVEL": "WARNING",
    }
    return Settings.from_env(env, base_dir=tmp_path)


@pytest.fixture()
def migrated(settings: Settings) -> Settings:
    settings.ensure_dirs()
    migrate.upgrade(settings.database_url)
    return settings


@pytest.fixture()
def verifier() -> StaticUpstreamVerifier:
    return StaticUpstreamVerifier(PROOFS)


@pytest.fixture()
def app(migrated: Settings, verifier: StaticUpstreamVerifier):
    application = create_app(migrated, verifier=verifier)
    yield application
    database = application.extensions.get("pangguai_db")
    if database is not None:
        database.dispose()


@pytest.fixture()
def client(app):
    return app.test_client()


@pytest.fixture()
def clock_holder(monkeypatch):
    """Freeze ``clock.now_ts``/``now_ms`` and let a test advance them."""

    state = {"now": 1_700_000_000}

    def now_ts() -> int:
        return int(state["now"])

    def now_ms() -> int:
        return int(state["now"]) * 1000

    monkeypatch.setattr(clock, "now_ts", now_ts)
    monkeypatch.setattr(clock, "now_ms", now_ms)
    return state


@pytest.fixture()
def frozen_clock(clock_holder):
    return clock_holder


@pytest.fixture()
def database(app):
    return app.extensions["pangguai_db"]
