"""Range-capable artifact download.

Werkzeug's ``send_file(conditional=True)`` implements ``Range``, ``If-Range``,
``If-None-Match``/``ETag`` and ``HEAD`` for us. We only have to prove that the
path comes from our registry and stays inside the release directory.
"""

from __future__ import annotations

from flask import Blueprint, current_app, send_file

from .. import releases
from ..db import get_database

bp = Blueprint("downloads", __name__)


@bp.get("/releases/<int:release_id>/download")
def download(release_id: int):
    runtime = current_app.extensions["pangguai_runtime"]
    settings = runtime.settings
    session = get_database().session
    release = releases.get_release(session, release_id)
    path = releases.release_file_path(settings, release)
    return send_file(
        path,
        mimetype="application/vnd.android.package-archive",
        as_attachment=True,
        download_name=releases.attachment_name(release),
        conditional=True,
        etag=release.sha256,
        last_modified=release.published_at,
        max_age=31536000,
    )
