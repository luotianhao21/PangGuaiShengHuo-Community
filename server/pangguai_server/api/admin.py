"""Admin-only release management (bearer token, hash stored in config)."""

from __future__ import annotations

import re

from flask import Blueprint, current_app, jsonify, request

from .. import clock, releases, security
from ..db import get_database
from ..errors import PayloadTooLarge, UnprocessableEntity

bp = Blueprint("admin", __name__)

BYTE_RE = re.compile(r"^[0-9a-f]{64}$")


def _form_value(name: str, *aliases: str) -> str | None:
    for key in (name, *aliases):
        value = request.form.get(key)
        if value is not None and value.strip():
            return value.strip()
    return None


@bp.post("/admin/releases")
def upload_release():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    security.require_admin(request, settings)

    content_length = request.content_length or 0
    if content_length > settings.max_upload_bytes + 2 * 1024 * 1024:
        raise PayloadTooLarge(
            "upload exceeds the configured maximum size",
            details={"maxBytes": settings.max_upload_bytes},
        )
    upload = request.files.get("file")
    if upload is None or not upload.filename:
        raise UnprocessableEntity(
            "multipart field 'file' is required", code="missing_file", details={"field": "file"}
        )
    platform = _form_value("platform") or "android"
    channel = _form_value("channel") or "stable"
    version_name = _form_value("version_name", "versionName")
    raw_code = _form_value("version_code", "versionCode")
    version_code = None
    if raw_code is not None:
        try:
            version_code = int(raw_code)
        except ValueError as exc:
            raise UnprocessableEntity(
                "version_code must be an integer",
                code="invalid_version",
                details={"field": "version_code"},
            ) from exc
    expected_sha = _form_value("sha256")
    if expected_sha is not None and not BYTE_RE.match(expected_sha.lower()):
        raise UnprocessableEntity(
            "sha256 must be 64 lowercase hex characters",
            code="checksum_mismatch",
            details={"field": "sha256"},
        )
    notes = _form_value("notes")
    published_by = (_form_value("published_by") or "admin-api")[:120]

    session = get_database().session
    release = releases.publish_release(
        session,
        settings,
        upload.stream,
        platform=platform,
        channel=channel,
        version_name=version_name,
        version_code=version_code,
        notes=notes,
        expected_sha256=expected_sha,
        published_by=published_by,
    )
    return jsonify({"release": releases.release_payload(release, settings)}), 201


@bp.get("/admin/releases")
def list_releases():
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    security.require_admin(request, settings)
    session = get_database().session
    include_yanked = request.args.get("include_yanked", "true").lower() not in {"0", "false", "no"}
    items = releases.list_releases(
        session,
        platform=request.args.get("platform"),
        channel=request.args.get("channel"),
        include_yanked=include_yanked,
    )
    return (
        jsonify(
            {
                "releases": [releases.release_payload(item, settings) for item in items],
                "serverTime": clock.to_iso(clock.now_ts()),
            }
        ),
        200,
    )


@bp.post("/admin/releases/<int:release_id>/yank")
def yank(release_id: int):
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    security.require_admin(request, settings)
    body = request.get_json(silent=True) or {}
    reason = body.get("reason") if isinstance(body, dict) else None
    if reason is not None and not isinstance(reason, str):
        raise UnprocessableEntity(
            "reason must be a string", code="validation_failed", details={"field": "reason"}
        )
    session = get_database().session
    release = releases.yank_release(session, release_id, reason)
    return jsonify({"release": releases.release_payload(release, settings)}), 200


@bp.post("/admin/releases/<int:release_id>/restore")
def restore(release_id: int):
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    security.require_admin(request, settings)
    session = get_database().session
    release = releases.restore_release(session, release_id)
    return jsonify({"release": releases.release_payload(release, settings)}), 200
