"""Health endpoint and response hardening."""

from __future__ import annotations

import pytest
from sqlalchemy import text

from pangguai_server import migrate
from pangguai_server.app import create_app


def test_healthz_ok(client):
    response = client.get("/api/v1/healthz")
    assert response.status_code == 200
    body = response.get_json()
    assert body["status"] == "ok"
    assert body["database"] == "ok"
    assert body["schema"] == "ok"
    assert body["version"] == "1.0.0"
    assert body["time"].endswith("Z")
    assert len(response.headers["X-Request-Id"]) == 32
    assert response.headers["X-Content-Type-Options"] == "nosniff"
    assert response.headers["Cache-Control"] == "no-store"


def test_healthz_verbose_exposes_no_secrets(client):
    response = client.get("/api/v1/healthz?verbose=1")
    assert response.status_code == 200
    config = response.get_json()["config"]
    assert config["adminConfigured"] is True
    assert config["upstreamMode"] == "disabled"
    serialised = str(config).lower()
    assert "token" not in serialised
    assert "sha256" not in serialised
    assert "password" not in serialised


def test_healthz_reports_database_failure(client, monkeypatch):
    class BrokenEngine:
        def connect(self):
            raise RuntimeError("database is down")

    class BrokenDatabase:
        engine = BrokenEngine()

    monkeypatch.setattr(
        "pangguai_server.api.health.get_database", lambda: BrokenDatabase()
    )
    response = client.get("/api/v1/healthz")
    assert response.status_code == 503
    body = response.get_json()
    assert body["status"] == "degraded"
    assert body["database"] == "unavailable"
    assert body["schema"] == "unknown"


def test_healthz_blocks_unmigrated_database(settings):
    settings.ensure_dirs()
    application = create_app(settings)
    try:
        client = application.test_client()
        response = client.get("/api/v1/healthz")
        assert response.status_code == 503
        body = response.get_json()
        assert body["status"] == "degraded"
        assert body["database"] == "ok"
        assert body["schema"] == "not_ready"
        serialised = response.get_data(as_text=True).lower()
        for fragment in ("alembic", "no such table", "0001_initial", "releases", "users"):
            assert fragment not in serialised

        application.extensions["pangguai_db"].engine.dispose()
        migrate.upgrade(settings.database_url)
        response = client.get("/api/v1/healthz")
        assert response.status_code == 200
        body = response.get_json()
        assert body["status"] == "ok"
        assert body["database"] == "ok"
        assert body["schema"] == "ok"
    finally:
        application.extensions["pangguai_db"].dispose()


def test_healthz_detects_missing_table(app, database):
    with database.engine.begin() as connection:
        connection.execute(text("DROP TABLE releases"))
    response = app.test_client().get("/api/v1/healthz")
    assert response.status_code == 503
    body = response.get_json()
    assert body["status"] == "degraded"
    assert body["database"] == "ok"
    assert body["schema"] == "not_ready"
    assert "releases" not in response.get_data(as_text=True).lower()


def test_healthz_detects_wrong_migration_head(app, database):
    with database.engine.begin() as connection:
        connection.execute(text("UPDATE alembic_version SET version_num = '9999_fake'"))
    response = app.test_client().get("/api/v1/healthz")
    assert response.status_code == 503
    body = response.get_json()
    assert body["status"] == "degraded"
    assert body["schema"] == "not_ready"
    assert "9999_fake" not in response.get_data(as_text=True)


def test_unknown_route_returns_json_404(client):
    response = client.get("/api/v1/does-not-exist")
    assert response.status_code == 404
    body = response.get_json()
    assert body["error"]["code"] == "not_found"
    assert body["requestId"] == response.headers["X-Request-Id"]


def test_public_registration_is_absent(client):
    response = client.post("/api/v1/auth/register", json={"username": "x", "password": "y"})
    assert response.status_code == 404
    assert response.get_json()["error"]["code"] == "not_found"


@pytest.mark.parametrize("method,path", [("post", "/api/v1/auth/refresh")])
def test_wrong_method_is_json(client, method, path):
    response = getattr(client, method)(path)
    assert response.status_code == 415  # JSON content type missing
    response = client.get(path)
    assert response.status_code == 405
    assert response.get_json()["error"]["code"] == "method_not_allowed"
