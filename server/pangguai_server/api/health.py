"""Health and readiness endpoint.

``/healthz`` is a *deployment gate*: it reports healthy only when SQLite is
reachable **and** the schema is at the expected Alembic revision with all key
tables/columns present. It never returns exception text, table names or the
migration revision number.
"""

from __future__ import annotations

from flask import Blueprint, current_app, jsonify, request
from sqlalchemy import text

from .. import clock, __version__
from ..db import get_database
from ..schema import check_schema

bp = Blueprint("health", __name__)


@bp.get("/healthz")
def healthz():
    runtime = current_app.extensions["pangguai_runtime"]
    database = get_database()
    database_status = "ok"
    schema_status = "unknown"

    try:
        with database.engine.connect() as connection:  # type: ignore[union-attr]
            value = connection.execute(text("SELECT 1")).scalar_one()
        if int(value) != 1:  # pragma: no cover - defensive
            database_status = "unexpected"
    except Exception:  # noqa: BLE001 - health must never raise
        database_status = "unavailable"

    if database_status == "ok":
        schema_status = "ok" if check_schema(database.engine) else "not_ready"

    healthy = database_status == "ok" and schema_status == "ok"
    body = {
        "status": "ok" if healthy else "degraded",
        "version": __version__,
        "time": clock.to_iso(clock.now_ts()),
        "database": database_status,
        "schema": schema_status,
        "uptimeSeconds": int(max(0.0, clock.now_ts() - runtime.started_at)),
    }
    if request.args.get("verbose") in {"1", "true", "yes"}:
        body["config"] = runtime.settings.public_dict()
    return jsonify(body), (200 if healthy else 503)
