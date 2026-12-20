"""Public update check."""

from __future__ import annotations

from flask import Blueprint, current_app, jsonify, request

from .. import releases
from ..db import get_database
from ..errors import UnprocessableEntity

bp = Blueprint("update", __name__)


def _int_arg(name: str, default: int | None = None) -> int:
    raw = request.args.get(name)
    if raw is None:
        if default is not None:
            return default
        raise UnprocessableEntity(
            f"{name} is required", code="validation_failed", details={"field": name}
        )
    try:
        return int(raw)
    except ValueError as exc:
        raise UnprocessableEntity(
            f"{name} must be an integer", code="validation_failed", details={"field": name}
        ) from exc


@bp.get("/app/update")
def update_check():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    platform = request.args.get("platform", "android")
    channel = request.args.get("channel", "stable")
    version_code = _int_arg("version_code")
    session = get_database().session
    payload = releases.check_update(
        session,
        settings,
        platform=platform,
        channel=channel,
        current_version_code=version_code,
    )
    response = jsonify(payload)
    response.headers["Cache-Control"] = "no-cache"
    return response, 200
