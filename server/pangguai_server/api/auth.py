"""Account proof exchange, token rotation, logout and device revocation.

No public registration exists: an account only appears after the upstream
PangGuai proof has been verified. Passwords are refused by schema.
"""

from __future__ import annotations

import re
import uuid as uuid_module
from typing import Any, Mapping

from flask import Blueprint, current_app, jsonify, request
from sqlalchemy import select
from sqlalchemy.exc import IntegrityError

from .. import clock, security
from ..db import get_database
from ..errors import BadRequest, NotFound, UnprocessableEntity
from ..models import Device, User
from ..sync import DEVICE_KEY_RE
from ..upstream import SUPPORTED_PROOF_TYPES
from .helpers import json_body, reject_unknown, required_str

bp = Blueprint("auth", __name__)

CREDENTIAL_KEYS = {"password", "passwd", "pwd", "secret", "credentials", "credential"}
CONTROL_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")


def _reject_credentials(payload: Mapping[str, Any]) -> None:
    for key in payload:
        if str(key).strip().lower() in CREDENTIAL_KEYS:
            raise BadRequest(
                "passwords must never be sent to this service",
                code="password_not_accepted",
                details={"field": key},
            )
    device = payload.get("device")
    if isinstance(device, Mapping):
        for key in device:
            if str(key).strip().lower() in CREDENTIAL_KEYS:
                raise BadRequest(
                    "passwords must never be sent to this service",
                    code="password_not_accepted",
                    details={"field": f"device.{key}"},
                )


def _parse_device(raw: Any, settings) -> tuple[str, str | None, str]:
    if not isinstance(raw, Mapping):
        raise UnprocessableEntity(
            "device must be an object", code="validation_failed", details={"field": "device"}
        )
    reject_unknown(dict(raw), {"deviceKey", "name", "platform"}, context="device")
    device_key = raw.get("deviceKey")
    if not isinstance(device_key, str) or not DEVICE_KEY_RE.match(device_key):
        raise UnprocessableEntity(
            "device.deviceKey must match ^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$",
            code="validation_failed",
            details={"field": "device.deviceKey"},
        )
    name = raw.get("name")
    if name is not None:
        if not isinstance(name, str) or len(name) > 120 or CONTROL_RE.search(name):
            raise UnprocessableEntity(
                "device.name must be a string of at most 120 characters",
                code="validation_failed",
                details={"field": "device.name"},
            )
        name = name.strip() or None
    platform = raw.get("platform", "android")
    if not isinstance(platform, str) or platform.strip().lower() not in settings.allowed_platforms:
        raise UnprocessableEntity(
            "device.platform is not supported",
            code="validation_failed",
            details={"field": "device.platform", "allowed": list(settings.allowed_platforms)},
        )
    return device_key, name, platform.strip().lower()


def _token_response(
    settings,
    pair: security.TokenPair,
    user: User,
    device: Device,
    *,
    phone_masked: str | None = None,
) -> dict[str, Any]:
    now = clock.now_ts()
    return {
        "accessToken": pair.access_token,
        "tokenType": "Bearer",
        "expiresIn": max(0, pair.access_expires_at - now),
        "refreshToken": pair.refresh_token,
        "refreshExpiresIn": max(0, pair.refresh_expires_at - now),
        "user": security.user_payload(user, phone_masked=phone_masked),
        "device": security.device_payload(device),
    }


@bp.post("/auth/exchange")
def exchange():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    payload = json_body(request, settings)
    _reject_credentials(payload)
    reject_unknown(payload, {"proof", "proofType", "device"}, context="body")
    proof = required_str(payload, "proof", min_len=8, max_len=4096)
    proof_type = payload.get("proofType", "access_token")
    if not isinstance(proof_type, str) or proof_type not in SUPPORTED_PROOF_TYPES:
        raise UnprocessableEntity(
            "unsupported proofType",
            code="unsupported_proof_type",
            details={"field": "proofType", "allowed": list(SUPPORTED_PROOF_TYPES)},
        )
    device_key, device_name, platform = _parse_device(payload.get("device"), settings)

    identity = runtime.verifier.verify(proof, proof_type=proof_type)

    database = get_database()
    session = database.session
    now = clock.now_ts()
    user = session.scalar(
        select(User).where(
            User.provider == identity.provider, User.upstream_uid == identity.uid
        )
    )
    if user is None:
        user = User(
            public_id="usr_" + uuid_module.uuid4().hex,
            provider=identity.provider,
            upstream_uid=identity.uid,
            display_name=identity.display_name[:120],
            created_at=now,
            updated_at=now,
            last_login_at=now,
        )
        session.add(user)
        try:
            session.flush()
        except IntegrityError:  # concurrent first login
            session.rollback()
            user = session.scalar(
                select(User).where(
                    User.provider == identity.provider, User.upstream_uid == identity.uid
                )
            )
            if user is None:  # pragma: no cover - defensive
                raise
    else:
        user.display_name = identity.display_name[:120]
        user.last_login_at = now
        user.updated_at = now

    device = session.scalar(
        select(Device).where(Device.user_id == user.id, Device.device_key == device_key)
    )
    if device is None:
        device = Device(
            user_id=user.id,
            device_key=device_key,
            name=device_name,
            platform=platform,
            created_at=now,
            last_seen_at=now,
        )
        session.add(device)
        session.flush()
    else:
        device.name = device_name
        device.platform = platform
        device.last_seen_at = now
        device.revoked_at = None

    security.ensure_sync_state(session, user)
    pair = security.issue_token_pair(session, settings, user=user, device=device)
    session.commit()
    phone_masked = identity.masked_phone if settings.upstream_expose_phone else None
    return jsonify(_token_response(settings, pair, user, device, phone_masked=phone_masked)), 200


@bp.post("/auth/refresh")
def refresh():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    payload = json_body(request, settings)
    reject_unknown(payload, {"refreshToken"}, context="body")
    refresh_token = required_str(payload, "refreshToken", min_len=16, max_len=256)
    session = get_database().session
    context, pair = security.rotate_refresh_token(session, settings, refresh_token)
    return jsonify(_token_response(settings, pair, context.user, context.device)), 200


@bp.post("/auth/logout")
def logout():
    runtime = current_app.extensions["pangguai_runtime"]
    payload = json_body(request, runtime.settings)
    reject_unknown(payload, {"refreshToken"}, context="body")
    refresh_token = required_str(payload, "refreshToken", min_len=1, max_len=256)
    security.logout_refresh_token(get_database().session, refresh_token)
    return "", 204


@bp.delete("/auth/devices/<device_key>")
def revoke_device(device_key: str):
    session = get_database().session
    context = security.require_user(request, session)
    if not security.revoke_device(session, context.user, device_key):
        raise NotFound("device not found", code="device_not_found")
    return "", 204
