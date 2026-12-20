"""Release publishing, yank/restore, update checks and download resolution.

Invariants
----------
* release blobs are immutable: a new publish never overwrites an existing file;
* ``version_code`` strictly increases per ``(platform, channel)`` even across
  yanked releases;
* the APK's own manifest is authoritative for package/version metadata;
* blobs live in ``PANGGUAI_RELEASES_DIR`` (outside the SQLite data dir) and are
  addressed only by database id, never by a user supplied path.
"""

from __future__ import annotations

import hashlib
import os
import re
import tempfile
from pathlib import Path
from typing import BinaryIO

from sqlalchemy import func, select
from sqlalchemy.exc import IntegrityError
from sqlalchemy.orm import Session

from . import clock
from .apk import ApkError, ApkInfo, inspect_apk
from .config import SEMVER_RE, Settings
from .errors import ApiError, Conflict, NotFound, PayloadTooLarge, UnprocessableEntity
from .models import Release

CHUNK = 1024 * 1024
MAX_VERSION_CODE = 2_100_000_000
SAFE_NAME_RE = re.compile(r"[^A-Za-z0-9._-]+")


class ArtifactMissing(ApiError):
    status = 410
    code = "artifact_missing"


def _invalid(message: str, *, code: str = "validation_failed", **details: object) -> ApiError:
    return UnprocessableEntity(message, code=code, details=details or None)


def _require_allowed(settings: Settings, platform: str, channel: str) -> tuple[str, str]:
    platform = (platform or "").strip().lower()
    channel = (channel or "").strip().lower()
    if platform not in settings.allowed_platforms:
        raise _invalid(
            "unsupported platform",
            code="invalid_parameter",
            field="platform",
            allowed=list(settings.allowed_platforms),
        )
    if channel not in settings.allowed_channels:
        raise _invalid(
            "unsupported channel",
            code="invalid_parameter",
            field="channel",
            allowed=list(settings.allowed_channels),
        )
    return platform, channel


def _validate_version_code(value: object) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        raise _invalid("versionCode must be an integer", code="invalid_version", field="versionCode")
    if not 1 <= value <= MAX_VERSION_CODE:
        raise _invalid(
            f"versionCode must be between 1 and {MAX_VERSION_CODE}",
            code="invalid_version",
            field="versionCode",
        )
    return value


def _validate_version_name(value: str) -> str:
    if not isinstance(value, str):
        raise _invalid("versionName must be a string", code="invalid_version", field="versionName")
    value = value.strip()
    if not value or not SEMVER_RE.match(value):
        raise _invalid(
            "versionName must be a semantic version such as 1.4.0 or 1.4.0-beta.2",
            code="invalid_version",
            field="versionName",
        )
    return value


def _validate_notes(notes: str | None, settings: Settings) -> str | None:
    if notes is None:
        return None
    if not isinstance(notes, str):
        raise _invalid("notes must be a string", field="notes")
    if len(notes) > settings.max_release_notes_chars:
        raise _invalid(
            f"notes exceeds {settings.max_release_notes_chars} characters",
            field="notes",
            maxChars=settings.max_release_notes_chars,
        )
    if "\x00" in notes:
        raise _invalid("notes contains a NUL character", field="notes")
    return notes.strip() or None


def _stream_to_temp(
    stream: BinaryIO, settings: Settings
) -> tuple[Path, int, str]:
    settings.releases_dir.mkdir(parents=True, exist_ok=True)
    fd, raw_path = tempfile.mkstemp(
        dir=settings.releases_dir, prefix=".upload-", suffix=".part"
    )
    path = Path(raw_path)
    digest = hashlib.sha256()
    size = 0
    try:
        with os.fdopen(fd, "wb") as handle:
            while True:
                chunk = stream.read(CHUNK)
                if not chunk:
                    break
                if not isinstance(chunk, (bytes, bytearray)):
                    raise _invalid("upload stream returned non-bytes data", code="invalid_upload")
                size += len(chunk)
                if size > settings.max_upload_bytes:
                    raise PayloadTooLarge(
                        f"upload exceeds {settings.max_upload_bytes} bytes",
                        details={"maxBytes": settings.max_upload_bytes},
                    )
                digest.update(chunk)
                handle.write(chunk)
            handle.flush()
            os.fsync(handle.fileno())
    except BaseException:
        path.unlink(missing_ok=True)
        raise
    if size == 0:
        path.unlink(missing_ok=True)
        raise _invalid("uploaded file is empty", code="invalid_apk")
    return path, size, digest.hexdigest()


def _final_name(platform: str, channel: str, code: int, version_name: str, sha: str) -> str:
    slug = SAFE_NAME_RE.sub("-", version_name).strip("-._") or "release"
    name = f"{platform}-{channel}-{code}-{slug[:40]}-{sha[:8]}.apk"
    return name[:255]


def publish_release(
    session: Session,
    settings: Settings,
    stream: BinaryIO,
    *,
    platform: str,
    channel: str,
    version_name: str | None = None,
    version_code: int | None = None,
    notes: str | None = None,
    expected_sha256: str | None = None,
    published_by: str = "cli",
) -> Release:
    platform, channel = _require_allowed(settings, platform, channel)
    if version_code is not None:
        _validate_version_code(version_code)
    if version_name is not None:
        version_name = _validate_version_name(version_name)
    notes = _validate_notes(notes, settings)
    if expected_sha256 is not None:
        expected_sha256 = expected_sha256.strip().lower()
        if not re.match(r"^[0-9a-f]{64}$", expected_sha256):
            raise _invalid(
                "sha256 must be 64 lowercase hex characters",
                code="checksum_mismatch",
                field="sha256",
            )

    temp_path: Path | None = None
    final_path: Path | None = None
    committed = False
    try:
        temp_path, size, digest = _stream_to_temp(stream, settings)
        try:
            info: ApkInfo = inspect_apk(temp_path, size_bytes=size)
        except ApkError as exc:
            raise _invalid(str(exc), code="invalid_apk") from exc

        if version_code is not None and version_code != info.version_code:
            raise _invalid(
                "versionCode does not match AndroidManifest.xml",
                code="invalid_apk",
                declared=version_code,
                manifest=info.version_code,
            )
        if version_name is not None and info.version_name is not None and version_name != info.version_name:
            raise _invalid(
                "versionName does not match AndroidManifest.xml",
                code="invalid_apk",
                declared=version_name,
                manifest=info.version_name,
            )
        resolved_code = _validate_version_code(info.version_code)
        resolved_name = _validate_version_name(version_name or info.version_name or "")

        if info.package not in settings.package_allowlist:
            raise _invalid(
                "APK package is not in PANGGUAI_PACKAGE_ALLOWLIST",
                code="invalid_package",
                package=info.package,
                allowed=list(settings.package_allowlist),
            )
        if expected_sha256 is not None and expected_sha256 != digest:
            raise _invalid(
                "uploaded bytes do not match the declared sha256",
                code="checksum_mismatch",
                expected=expected_sha256,
                actual=digest,
            )

        duplicate = session.scalar(select(Release).where(Release.sha256 == digest))
        if duplicate is not None:
            raise Conflict(
                "this artifact has already been published",
                code="duplicate_artifact",
                details={"releaseId": duplicate.id},
            )

        max_code = session.scalar(
            select(func.max(Release.version_code)).where(
                Release.platform == platform, Release.channel == channel
            )
        )
        if max_code is not None and resolved_code <= int(max_code):
            raise Conflict(
                "versionCode must strictly increase for this platform/channel",
                code="version_code_not_increasing",
                details={"maxVersionCode": int(max_code), "versionCode": resolved_code},
            )

        file_name = _final_name(platform, channel, resolved_code, resolved_name, digest)
        final_path = (settings.releases_dir / file_name).resolve()
        root = settings.releases_dir.resolve()
        if final_path.parent != root:  # pragma: no cover - defensive
            raise _invalid("resolved artifact path escapes the release directory", code="invalid_upload")
        if final_path.exists():
            raise Conflict(
                "an artifact with this name already exists",
                code="duplicate_artifact",
                details={"fileName": file_name},
            )

        if os.name != "nt":
            os.chmod(temp_path, 0o444)
        os.replace(temp_path, final_path)
        temp_path = None

        release = Release(
            platform=platform,
            channel=channel,
            version_name=resolved_name,
            version_code=resolved_code,
            package_name=info.package,
            file_name=file_name,
            size_bytes=size,
            sha256=digest,
            notes=notes,
            published_at=clock.now_ts(),
            published_by=(published_by or "cli")[:120],
            created_at=clock.now_ts(),
        )
        session.add(release)
        try:
            session.commit()
            committed = True
        except IntegrityError as exc:
            session.rollback()
            raise Conflict(
                "release metadata conflicts with an existing release",
                code="duplicate_artifact",
            ) from exc
        return release
    finally:
        if not committed and final_path is not None:
            try:
                final_path.unlink(missing_ok=True)
            except OSError:  # pragma: no cover - best effort
                pass
        if temp_path is not None:
            try:
                temp_path.unlink(missing_ok=True)
            except OSError:  # pragma: no cover
                pass


# ---------------------------------------------------------------------------
# Read side
# ---------------------------------------------------------------------------
def release_payload(release: Release, settings: Settings) -> dict[str, object]:
    path = f"/api/v1/releases/{release.id}/download"
    url = settings.public_base_url.rstrip("/") + path if settings.public_base_url else path
    return {
        "id": release.id,
        "platform": release.platform,
        "channel": release.channel,
        "versionName": release.version_name,
        "versionCode": release.version_code,
        "packageName": release.package_name,
        "fileName": release.file_name,
        "size": release.size_bytes,
        "sha256": release.sha256,
        "publishedAt": clock.to_iso(release.published_at),
        "publishedBy": release.published_by,
        "yanked": release.yanked_at is not None,
        "yankedAt": clock.to_iso(release.yanked_at),
        "yankReason": release.yank_reason,
        "notes": release.notes,
        "downloadUrl": url,
    }


def attachment_name(release: Release) -> str:
    """ASCII-only, header-safe attachment name (RFC 6266 is handled by Werkzeug)."""
    raw = f"pangguai-{release.platform}-{release.version_name}-{release.version_code}.apk"
    safe = SAFE_NAME_RE.sub("-", raw).strip("-._")
    return (safe[:120] or f"pangguai-{release.version_code}.apk")


def check_update(
    session: Session,
    settings: Settings,
    *,
    platform: str,
    channel: str,
    current_version_code: int,
) -> dict[str, object]:
    platform, channel = _require_allowed(settings, platform, channel)
    if isinstance(current_version_code, bool) or not isinstance(current_version_code, int):
        raise _invalid(
            "versionCode must be an integer", code="invalid_parameter", field="version_code"
        )
    if current_version_code < 0 or current_version_code > MAX_VERSION_CODE:
        raise _invalid(
            "versionCode is out of range", code="invalid_parameter", field="version_code"
        )

    latest = session.scalar(
        select(Release)
        .where(
            Release.platform == platform,
            Release.channel == channel,
            Release.yanked_at.is_(None),
            Release.version_code > current_version_code,
        )
        .order_by(Release.version_code.desc())
        .limit(1)
    )
    return {
        "updateAvailable": latest is not None,
        "platform": platform,
        "channel": channel,
        "currentVersionCode": current_version_code,
        "serverTime": clock.to_iso(clock.now_ts()),
        "latest": release_payload(latest, settings) if latest is not None else None,
    }


def list_releases(
    session: Session,
    *,
    platform: str | None = None,
    channel: str | None = None,
    include_yanked: bool = True,
) -> list[Release]:
    stmt = select(Release)
    if platform:
        stmt = stmt.where(Release.platform == platform.strip().lower())
    if channel:
        stmt = stmt.where(Release.channel == channel.strip().lower())
    if not include_yanked:
        stmt = stmt.where(Release.yanked_at.is_(None))
    stmt = stmt.order_by(Release.platform, Release.channel, Release.version_code.desc())
    return list(session.scalars(stmt))


def get_release(session: Session, release_id: int) -> Release:
    release = session.get(Release, release_id)
    if release is None:
        raise NotFound("release not found", code="release_not_found")
    return release


def yank_release(session: Session, release_id: int, reason: str | None = None) -> Release:
    release = get_release(session, release_id)
    if reason is not None:
        reason = reason.strip()
        if len(reason) > 200:
            raise _invalid("reason exceeds 200 characters", field="reason", maxChars=200)
    if release.yanked_at is None:
        release.yanked_at = clock.now_ts()
        release.yank_reason = reason or None
        session.commit()
    return release


def restore_release(session: Session, release_id: int) -> Release:
    release = get_release(session, release_id)
    if release.yanked_at is not None:
        release.yanked_at = None
        release.yank_reason = None
        session.commit()
    return release


def release_file_path(settings: Settings, release: Release) -> Path:
    root = settings.releases_dir.resolve()
    candidate = (root / release.file_name).resolve()
    if candidate.parent != root:
        raise NotFound("release artifact is not addressable", code="artifact_missing")
    if not candidate.is_file():
        raise ArtifactMissing("release artifact is missing on disk", details={"releaseId": release.id})
    try:
        actual_size = candidate.stat().st_size
    except OSError as exc:  # pragma: no cover - race
        raise ArtifactMissing("release artifact is unreadable") from exc
    if actual_size != release.size_bytes:
        raise ArtifactMissing(
            "release artifact size does not match the registry",
            details={"releaseId": release.id, "expected": release.size_bytes, "actual": actual_size},
        )
    return candidate


def verify_release_file(settings: Settings, release: Release) -> tuple[bool, str]:
    path = release_file_path(settings, release)
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        while True:
            chunk = handle.read(CHUNK)
            if not chunk:
                break
            digest.update(chunk)
    actual = digest.hexdigest()
    return actual == release.sha256, actual
