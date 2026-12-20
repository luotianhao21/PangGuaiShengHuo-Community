"""Token issuance, rotation, revocation and bearer authentication.

Design notes
------------
* Both access and refresh tokens are opaque 256-bit random strings.
* Only ``sha256(token)`` is stored; the plaintext exists solely in the response.
* Every token belongs to a *family*; rotation keeps the family, logout and
  reuse detection revoke the whole family.
* Refresh rotation is a compare-and-set on ``rotated_at`` so a concurrent
  second use is detected as replay instead of silently minting two chains.
"""

from __future__ import annotations

import hashlib
import hmac
import secrets
import uuid
from dataclasses import dataclass

from flask import Request, g
from sqlalchemy import select, update
from sqlalchemy.orm import Session

from . import clock
from .config import Settings
from .errors import ServiceUnavailable, Unauthorized
from .models import AuthToken, Device, SyncState, User

ACCESS = "access"
REFRESH = "refresh"


def new_token() -> str:
    """43-char URL-safe token carrying 256 bits of entropy."""
    return secrets.token_urlsafe(32)


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def new_family_id() -> str:
    return uuid.uuid4().hex


@dataclass(frozen=True)
class AuthContext:
    user: User
    device: Device
    token: AuthToken

    @property
    def device_key(self) -> str:
        return self.device.device_key


@dataclass(frozen=True)
class TokenPair:
    access_token: str
    refresh_token: str
    access_expires_at: int
    refresh_expires_at: int


def _create_token(
    session: Session,
    *,
    user: User,
    device: Device,
    kind: str,
    ttl_seconds: int,
    family_id: str,
    now: int,
) -> tuple[str, AuthToken]:
    raw = new_token()
    row = AuthToken(
        user_id=user.id,
        device_id=device.id,
        kind=kind,
        token_hash=hash_token(raw),
        family_id=family_id,
        issued_at=now,
        expires_at=now + ttl_seconds,
    )
    session.add(row)
    session.flush()
    return raw, row


def issue_token_pair(
    session: Session,
    settings: Settings,
    *,
    user: User,
    device: Device,
    family_id: str | None = None,
) -> TokenPair:
    now = clock.now_ts()
    family = family_id or new_family_id()
    access_raw, access_row = _create_token(
        session,
        user=user,
        device=device,
        kind=ACCESS,
        ttl_seconds=settings.access_token_ttl_seconds,
        family_id=family,
        now=now,
    )
    refresh_raw, refresh_row = _create_token(
        session,
        user=user,
        device=device,
        kind=REFRESH,
        ttl_seconds=settings.refresh_token_ttl_seconds,
        family_id=family,
        now=now,
    )
    device.last_seen_at = now
    return TokenPair(
        access_token=access_raw,
        refresh_token=refresh_raw,
        access_expires_at=access_row.expires_at,
        refresh_expires_at=refresh_row.expires_at,
    )


def revoke_family(session: Session, family_id: str, now: int | None = None) -> int:
    now = now if now is not None else clock.now_ts()
    result = session.execute(
        update(AuthToken)
        .where(AuthToken.family_id == family_id, AuthToken.revoked_at.is_(None))
        .values(revoked_at=now)
    )
    return int(result.rowcount or 0)


def revoke_device_tokens(session: Session, user_id: int, device_id: int, now: int | None = None) -> int:
    now = now if now is not None else clock.now_ts()
    result = session.execute(
        update(AuthToken)
        .where(
            AuthToken.user_id == user_id,
            AuthToken.device_id == device_id,
            AuthToken.revoked_at.is_(None),
        )
        .values(revoked_at=now)
    )
    return int(result.rowcount or 0)


def _load_token(session: Session, raw_token: str, kind: str) -> AuthToken:
    if not raw_token or not isinstance(raw_token, str) or len(raw_token) > 256:
        raise Unauthorized("missing bearer token", code="missing_token")
    row = session.scalar(select(AuthToken).where(AuthToken.token_hash == hash_token(raw_token)))
    if row is None or row.kind != kind:
        raise Unauthorized("token is not recognised", code="invalid_token")
    return row


def authenticate_access_token(session: Session, raw_token: str) -> AuthContext:
    row = _load_token(session, raw_token, ACCESS)
    now = clock.now_ts()
    device = session.get(Device, row.device_id)
    if device is None or device.revoked_at is not None:
        raise Unauthorized("device has been revoked", code="device_revoked")
    if row.revoked_at is not None:
        raise Unauthorized("token has been revoked", code="token_revoked")
    if row.expires_at <= now:
        raise Unauthorized("token has expired", code="token_expired")
    user = session.get(User, row.user_id)
    if user is None:  # pragma: no cover - FK prevents this
        raise Unauthorized("account no longer exists", code="invalid_token")
    return AuthContext(user=user, device=device, token=row)


def rotate_refresh_token(
    session: Session, settings: Settings, raw_refresh: str
) -> tuple[AuthContext, TokenPair]:
    row = _load_token(session, raw_refresh, REFRESH)
    now = clock.now_ts()

    device = session.get(Device, row.device_id)
    if device is None or device.revoked_at is not None:
        raise Unauthorized("device has been revoked", code="device_revoked")

    if row.revoked_at is not None or row.rotated_at is not None:
        revoke_family(session, row.family_id, now)
        session.commit()
        raise Unauthorized("refresh token has already been used", code="refresh_reused")

    if row.expires_at <= now:
        raise Unauthorized("refresh token has expired", code="refresh_expired")

    user = session.get(User, row.user_id)
    if user is None:  # pragma: no cover
        raise Unauthorized("account no longer exists", code="invalid_token")

    claim = session.execute(
        update(AuthToken)
        .where(
            AuthToken.id == row.id,
            AuthToken.rotated_at.is_(None),
            AuthToken.revoked_at.is_(None),
        )
        .values(rotated_at=now)
    )
    if int(claim.rowcount or 0) != 1:
        session.rollback()
        revoke_family(session, row.family_id, now)
        session.commit()
        raise Unauthorized("refresh token has already been used", code="refresh_reused")

    pair = issue_token_pair(session, settings, user=user, device=device, family_id=row.family_id)
    new_refresh = session.scalar(
        select(AuthToken).where(AuthToken.token_hash == hash_token(pair.refresh_token))
    )
    if new_refresh is not None:
        row.replaced_by_id = new_refresh.id
    session.commit()
    return AuthContext(user=user, device=device, token=row), pair


def logout_refresh_token(session: Session, raw_refresh: str) -> None:
    """Idempotent: unknown/already revoked tokens still return success."""
    if not raw_refresh or not isinstance(raw_refresh, str) or len(raw_refresh) > 256:
        return
    row = session.scalar(select(AuthToken).where(AuthToken.token_hash == hash_token(raw_refresh)))
    if row is None:
        return
    revoke_family(session, row.family_id)
    session.commit()


def revoke_device(session: Session, user: User, device_key: str) -> bool:
    device = session.scalar(
        select(Device).where(Device.user_id == user.id, Device.device_key == device_key)
    )
    if device is None:
        return False
    now = clock.now_ts()
    if device.revoked_at is None:
        device.revoked_at = now
    revoke_device_tokens(session, user.id, device.id, now)
    session.commit()
    return True


def revoke_current_device(session: Session, context: AuthContext) -> None:
    now = clock.now_ts()
    context.device.revoked_at = now
    revoke_device_tokens(session, context.user.id, context.device.id, now)
    session.commit()


# -- request helpers ------------------------------------------------------
def extract_bearer(request: Request, *, required: bool = True) -> str | None:
    header = request.headers.get("Authorization", "")
    if not header:
        if required:
            raise Unauthorized("Authorization header is required", code="missing_token")
        return None
    scheme, _, value = header.partition(" ")
    if scheme.lower() != "bearer" or not value.strip():
        raise Unauthorized("Authorization must use the Bearer scheme", code="invalid_token")
    token = value.strip()
    if len(token) > 256:
        raise Unauthorized("token is too long", code="invalid_token")
    return token


def require_user(request: Request, session: Session) -> AuthContext:
    token = extract_bearer(request)
    assert token is not None
    context = authenticate_access_token(session, token)
    g.pangguai_auth = context
    return context


def require_admin(request: Request, settings: Settings) -> None:
    if not settings.admin_token_hashes:
        raise ServiceUnavailable(
            "admin API is not configured on this server", code="admin_not_configured"
        )
    token = extract_bearer(request)
    assert token is not None
    digest = hash_token(token)
    matched = any(hmac.compare_digest(digest, candidate) for candidate in settings.admin_token_hashes)
    if not matched:
        raise Unauthorized("admin token is not valid", code="invalid_admin_token")
    g.pangguai_admin = True


def ensure_sync_state(session: Session, user: User) -> SyncState:
    state = session.get(SyncState, user.id)
    if state is None:
        state = SyncState(user_id=user.id, revision=0, updated_at=clock.now_ts())
        session.add(state)
        session.flush()
    return state


def user_payload(user: User, *, phone_masked: str | None = None) -> dict[str, object]:
    payload: dict[str, object] = {
        "id": user.public_id,
        "displayName": user.display_name,
        "upstream": {"provider": user.provider, "uid": user.upstream_uid},
        "createdAt": clock.to_iso(user.created_at),
        "lastLoginAt": clock.to_iso(user.last_login_at),
    }
    if phone_masked:
        # Display-only, returned on demand; never stored in the database.
        payload["phoneMasked"] = phone_masked
    return payload


def device_payload(device: Device, *, current: bool | None = None) -> dict[str, object]:
    payload: dict[str, object] = {
        "deviceKey": device.device_key,
        "name": device.name,
        "platform": device.platform,
        "lastSeenAt": clock.to_iso(device.last_seen_at),
        "revoked": device.revoked_at is not None,
    }
    if current is not None:
        payload["current"] = current
    return payload
