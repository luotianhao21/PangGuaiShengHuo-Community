"""Current account profile."""

from __future__ import annotations

from flask import Blueprint, current_app, jsonify, request
from sqlalchemy import select

from .. import clock, security
from ..db import get_database
from ..models import Device

bp = Blueprint("me", __name__)


@bp.get("/me")
def me():
    runtime = current_app.extensions["pangguai_runtime"]
    session = get_database().session
    context = security.require_user(request, session)
    devices = session.scalars(
        select(Device)
        .where(Device.user_id == context.user.id, Device.revoked_at.is_(None))
        .order_by(Device.last_seen_at.desc())
    ).all()
    return (
        jsonify(
            {
                "user": security.user_payload(context.user),
                "devices": [
                    security.device_payload(device, current=device.device_key == context.device_key)
                    for device in devices
                ],
                "serverTime": clock.to_iso(clock.now_ts()),
                "settings": {
                    "accessTokenTtlSeconds": runtime.settings.access_token_ttl_seconds,
                    "syncMaxChanges": runtime.settings.sync_max_changes,
                    "syncMaxBytes": runtime.settings.sync_max_bytes,
                },
            }
        ),
        200,
    )
