"""Account-scoped HLC sync endpoints."""

from __future__ import annotations

from flask import Blueprint, current_app, jsonify, request

from .. import security, sync
from ..db import get_database
from .helpers import json_body

bp = Blueprint("sync", __name__)


@bp.post("/sync/push")
def push():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    session = get_database().session
    user = security.require_user(request, session).user
    payload = json_body(request, settings, max_bytes=settings.sync_max_bytes)
    result = sync.apply_push(session, settings, user, payload)
    session.commit()
    response = jsonify(result)
    response.headers["Cache-Control"] = "no-store"
    return response, 200


@bp.get("/sync/pull")
def pull():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    session = get_database().session
    user = security.require_user(request, session).user
    args = sync.parse_pull_args(request.args, settings)
    result = sync.pull_changes(session, user, args)
    response = jsonify(result)
    response.headers["Cache-Control"] = "no-store"
    return response, 200
