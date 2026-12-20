"""Release publishing, update checks, range downloads and admin auth."""

from __future__ import annotations

import os
from dataclasses import replace
from pathlib import Path

from sqlalchemy import select

from pangguai_server.app import create_app
from pangguai_server.models import Release
from support import (
    COMMUNITY_PACKAGE,
    admin_headers,
    build_apk,
    sha256_file,
    upload_release,
)


def _apk(tmp_path: Path, *, code: int = 1, version: str = "1.0.0", extra: bytes = b"", name: str = "app.apk") -> Path:
    path = build_apk(tmp_path / name, version_code=code, version_name=version)
    if extra:
        with path.open("ab") as handle:
            handle.write(extra)
    return path


def _publish(client, tmp_path, *, code=1, version="1.0.0", channel="stable", extra=b""):
    apk = _apk(tmp_path, code=code, version=version, extra=extra, name=f"app-{code}-{channel}.apk")
    return upload_release(client, apk, channel=channel)


def test_publish_release(client, settings, tmp_path):
    response = _publish(client, tmp_path)
    assert response.status_code == 201, response.get_json()
    release = response.get_json()["release"]
    assert release["platform"] == "android"
    assert release["channel"] == "stable"
    assert release["versionName"] == "1.0.0"
    assert release["versionCode"] == 1
    assert release["packageName"] == COMMUNITY_PACKAGE
    assert release["size"] > 0
    assert release["yanked"] is False
    assert release["downloadUrl"] == f"/api/v1/releases/{release['id']}/download"
    assert "/" not in release["fileName"] and "\\" not in release["fileName"]
    assert release["fileName"].endswith(".apk")
    stored = settings.releases_dir / release["fileName"]
    assert stored.is_file()
    assert sha256_file(stored) == release["sha256"]
    if os.name != "nt":
        assert stored.stat().st_mode & 0o777 == 0o444


def test_publish_cross_checks_manifest_metadata(client, tmp_path):
    apk = _apk(tmp_path, code=5, version="2.0.0")
    response = upload_release(client, apk, version_code=6)
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "invalid_apk"
    response = upload_release(client, apk, version_name="3.0.0")
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "invalid_apk"


def test_publish_requires_increasing_version_code(client, tmp_path):
    assert _publish(client, tmp_path, code=2).status_code == 201
    duplicate = _publish(client, tmp_path, code=2, extra=b"different-bytes")
    assert duplicate.status_code == 409
    assert duplicate.get_json()["error"]["code"] == "version_code_not_increasing"
    lower = _publish(client, tmp_path, code=1, extra=b"more-bytes")
    assert lower.status_code == 409


def test_publish_rejects_bad_zip(client, tmp_path):
    path = tmp_path / "broken.apk"
    path.write_bytes(b"PK\x03\x04 definitely not a zip")
    response = upload_release(client, path)
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "invalid_apk"


def test_publish_rejects_package_outside_allowlist(client, tmp_path):
    path = build_apk(tmp_path / "evil.apk", package="com.example.evil", version_code=3)
    response = upload_release(client, path)
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "invalid_package"
    assert response.get_json()["error"]["details"]["package"] == "com.example.evil"


def test_publish_rejects_non_semver(client, tmp_path):
    path = build_apk(tmp_path / "bad-version.apk", version_name="v1", version_code=4)
    response = upload_release(client, path)
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "invalid_version"


def test_publish_rejects_checksum_mismatch(client, tmp_path):
    path = _apk(tmp_path, code=7)
    response = upload_release(client, path, sha256="0" * 64)
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "checksum_mismatch"


def test_upload_size_limit_is_enforced(migrated, tmp_path):
    small = replace(migrated, max_upload_bytes=256)
    application = create_app(small)
    try:
        client = application.test_client()
        apk = _apk(tmp_path, code=1)
        response = upload_release(client, apk)
        assert response.status_code == 413
        assert response.get_json()["error"]["code"] == "payload_too_large"
    finally:
        application.extensions["pangguai_db"].dispose()


def test_upload_filename_is_not_trusted(client, settings, tmp_path):
    apk = _apk(tmp_path, code=11)
    response = upload_release(client, apk, upload_name="../../evil.apk")
    assert response.status_code == 201, response.get_json()
    release = response.get_json()["release"]
    assert ".." not in release["fileName"]
    assert "/" not in release["fileName"]
    assert (settings.releases_dir / release["fileName"]).is_file()


def test_duplicate_artifact_is_rejected(client, tmp_path):
    path = _apk(tmp_path, code=8)
    assert upload_release(client, path, channel="stable").status_code == 201
    response = upload_release(client, path, channel="beta")
    assert response.status_code == 409
    assert response.get_json()["error"]["code"] == "duplicate_artifact"


def test_artifacts_are_immutable(client, settings, tmp_path, database):
    first = _publish(client, tmp_path, code=9)
    assert first.status_code == 201
    release = first.get_json()["release"]
    stored = settings.releases_dir / release["fileName"]
    digest_before = sha256_file(stored)
    second = _publish(client, tmp_path, code=9, extra=b"mutated")
    assert second.status_code == 409
    assert sha256_file(stored) == digest_before
    with database.session_scope() as session:
        rows = session.scalars(select(Release)).all()
    assert len(rows) == 1


def test_update_check_reports_no_update(client):
    response = client.get("/api/v1/app/update?platform=android&channel=stable&version_code=0")
    assert response.status_code == 200
    body = response.get_json()
    assert body["updateAvailable"] is False
    assert body["latest"] is None
    assert body["serverTime"].endswith("Z")


def test_update_check_returns_latest(client, tmp_path):
    first = _publish(client, tmp_path, code=1, version="1.0.0").get_json()["release"]
    second = _publish(client, tmp_path, code=2, version="1.1.0", extra=b"two").get_json()["release"]
    response = client.get("/api/v1/app/update?platform=android&channel=stable&version_code=0")
    latest = response.get_json()["latest"]
    assert latest["id"] == second["id"]
    assert latest["id"] != first["id"]
    assert latest["versionCode"] == 2
    assert latest["sha256"] == second["sha256"]
    # A client already on the latest gets no update.
    response = client.get("/api/v1/app/update?platform=android&channel=stable&version_code=2")
    assert response.get_json()["updateAvailable"] is False
    # Delta client on 1 gets 2.
    response = client.get("/api/v1/app/update?platform=android&channel=stable&version_code=1")
    assert response.get_json()["latest"]["id"] == second["id"]


def test_update_check_validation(client):
    assert client.get("/api/v1/app/update?platform=android&channel=stable").status_code == 422
    assert client.get("/api/v1/app/update?platform=ios&version_code=1").status_code == 422
    assert client.get("/api/v1/app/update?platform=android&version_code=x").status_code == 422


def test_yank_falls_back_and_restore_recovers(client, tmp_path):
    first = _publish(client, tmp_path, code=1, version="1.0.0").get_json()["release"]
    second = _publish(client, tmp_path, code=2, version="2.0.0", extra=b"two").get_json()["release"]
    response = client.post(
        f"/api/v1/admin/releases/{second['id']}/yank",
        json={"reason": "broken build"},
        headers=admin_headers(),
    )
    assert response.status_code == 200
    assert response.get_json()["release"]["yanked"] is True
    fallback = client.get("/api/v1/app/update?platform=android&channel=stable&version_code=0").get_json()
    assert fallback["latest"]["id"] == first["id"]
    response = client.post(
        f"/api/v1/admin/releases/{second['id']}/restore", headers=admin_headers()
    )
    assert response.status_code == 200
    restored = client.get("/api/v1/app/update?platform=android&channel=stable&version_code=0").get_json()
    assert restored["latest"]["id"] == second["id"]


def test_yank_unknown_release(client):
    response = client.post("/api/v1/admin/releases/999/yank", headers=admin_headers())
    assert response.status_code == 404
    assert response.get_json()["error"]["code"] == "release_not_found"


def test_yank_only_release_hides_update(client, tmp_path):
    release = _publish(client, tmp_path, code=1).get_json()["release"]
    client.post(f"/api/v1/admin/releases/{release['id']}/yank", headers=admin_headers())
    body = client.get(
        "/api/v1/app/update?platform=android&channel=stable&version_code=0"
    ).get_json()
    assert body["updateAvailable"] is False
    assert body["latest"] is None


def test_admin_listing(client, tmp_path):
    _publish(client, tmp_path, code=1)
    second = _publish(client, tmp_path, code=2, extra=b"x").get_json()["release"]
    client.post(f"/api/v1/admin/releases/{second['id']}/yank", headers=admin_headers())
    everything = client.get("/api/v1/admin/releases", headers=admin_headers()).get_json()["releases"]
    assert len(everything) == 2
    active = client.get(
        "/api/v1/admin/releases?include_yanked=false", headers=admin_headers()
    ).get_json()["releases"]
    assert len(active) == 1


def test_admin_auth_is_required(client):
    response = client.get("/api/v1/admin/releases")
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "missing_token"
    response = client.get("/api/v1/admin/releases", headers=admin_headers("wrong-token"))
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "invalid_admin_token"


def test_admin_unconfigured(migrated):
    settings = replace(migrated, admin_token_hashes=())
    application = create_app(settings)
    try:
        response = application.test_client().get("/api/v1/admin/releases")
        assert response.status_code == 503
        assert response.get_json()["error"]["code"] == "admin_not_configured"
    finally:
        application.extensions["pangguai_db"].dispose()


def test_upload_requires_file(client):
    response = client.post(
        "/api/v1/admin/releases",
        data={"platform": "android"},
        headers=admin_headers(),
        content_type="multipart/form-data",
    )
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "missing_file"


def test_download_full_head_range_and_etag(client, settings, tmp_path):
    release = _publish(client, tmp_path, code=3, version="3.0.0").get_json()["release"]
    stored = settings.releases_dir / release["fileName"]
    payload = stored.read_bytes()

    response = client.get(release["downloadUrl"])
    assert response.status_code == 200
    assert response.data == payload
    assert response.headers["Accept-Ranges"] == "bytes"
    assert response.headers["Content-Length"] == str(len(payload))
    assert response.headers["ETag"].strip('"') == release["sha256"]
    assert "attachment" in response.headers["Content-Disposition"]

    head = client.head(release["downloadUrl"])
    assert head.status_code == 200
    assert head.data == b""
    assert head.headers["Content-Length"] == str(len(payload))

    partial = client.get(release["downloadUrl"], headers={"Range": "bytes=0-9"})
    assert partial.status_code == 206
    assert partial.data == payload[:10]
    assert partial.headers["Content-Range"] == f"bytes 0-9/{len(payload)}"

    suffix = client.get(release["downloadUrl"], headers={"Range": "bytes=-10"})
    assert suffix.status_code == 206
    assert suffix.data == payload[-10:]

    unsatisfiable = client.get(
        release["downloadUrl"], headers={"Range": f"bytes={len(payload)}-"}
    )
    assert unsatisfiable.status_code == 416

    not_modified = client.get(
        release["downloadUrl"], headers={"If-None-Match": response.headers["ETag"]}
    )
    assert not_modified.status_code == 304


def test_download_rejects_tampered_path(client, settings, tmp_path, database):
    release = _publish(client, tmp_path, code=4).get_json()["release"]
    with database.session_scope() as session:
        row = session.get(Release, release["id"])
        row.file_name = "../escape.apk"
    response = client.get(release["downloadUrl"])
    assert response.status_code == 404
    assert response.get_json()["error"]["code"] == "artifact_missing"


def test_download_missing_artifact(client, settings, tmp_path):
    release = _publish(client, tmp_path, code=5).get_json()["release"]
    (settings.releases_dir / release["fileName"]).unlink()
    response = client.get(release["downloadUrl"])
    assert response.status_code == 410
    assert response.get_json()["error"]["code"] == "artifact_missing"


def test_download_unknown_release(client):
    response = client.get("/api/v1/releases/12345/download")
    assert response.status_code == 404
