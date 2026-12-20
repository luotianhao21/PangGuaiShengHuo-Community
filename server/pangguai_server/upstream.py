"""Upstream PangGuai account proof verification.

Calibrated against the official client (com.qiekj.user 1.152.0 / 403), see
``docs/reverse/official/01-identity-auth.md``:

* endpoint: ``POST https://userapi.qiekj.com/user/info`` (form body ``token=``)
* headers: ``Authorization: <token>``, ``Version: <versionName>``,
  ``channel: android_app``, ``timestamp: <epoch millis>`` and
  ``sign = SHA256("appSecret=<K>&channel=android_app&timestamp=<ms>&token=<T>"
  "&version=<ver>&" + url.encodedPath)``
* response envelope: ``{"code": 0, "msg": "...", "data": {...}}``; non-zero
  ``code`` is a rejection. The upstream token has no refresh endpoint.

The client logs in to PangGuai itself and hands this service a *short-lived
proof*. Neither the proof nor any upstream token is persisted. Passwords are
never accepted by this service.

The app secret is injected through ``PANGGUAI_UPSTREAM_APP_SECRET``. When it
(or the endpoint/version) is missing, verification fails closed with
``upstream_unconfigured`` (HTTP 503) and no request is sent.
"""

from __future__ import annotations

import hashlib
import json
import logging
import re
import ssl
import urllib.error
import urllib.request
from dataclasses import dataclass
from typing import Any, Mapping, Protocol, runtime_checkable
from urllib.parse import quote, urlencode, urlsplit

from . import clock
from .config import Settings
from .errors import (
    BadRequest,
    UpstreamRejected,
    UpstreamUnavailable,
    UpstreamUnconfigured,
)

logger = logging.getLogger(__name__)

MAX_PROFILE_BYTES = 64 * 1024
SUPPORTED_PROOF_TYPES = ("access_token",)
USER_AGENT = "pangguai-server/1.0 (+official-proof)"
PHONE_DIGITS_RE = re.compile(r"\D+")


@dataclass(frozen=True)
class UpstreamIdentity:
    """Verified upstream account identity (the only data we keep)."""

    provider: str
    uid: str
    display_name: str
    phone: str | None = None

    @property
    def masked_phone(self) -> str | None:
        return mask_phone(self.phone)


def mask_phone(value: str | None) -> str | None:
    """Display-only mask; the raw number is never persisted or logged."""
    if not value:
        return None
    digits = PHONE_DIGITS_RE.sub("", value)
    if not digits:
        return "*" * max(1, min(len(value), 12))
    # Normalise a Chinese country code so "+86 138..." masks like "138...".
    if len(digits) == 15 and digits.startswith("0086"):
        digits = digits[4:]
    elif len(digits) == 13 and digits.startswith("86"):
        digits = digits[2:]
    if len(digits) <= 4:
        return "*" * len(digits)
    if len(digits) < 7:
        return digits[0] + "*" * (len(digits) - 2) + digits[-1]
    return digits[:3] + "*" * (len(digits) - 7) + digits[-4:]


def build_official_signature(
    *,
    app_secret: str,
    channel: str,
    timestamp: int | str,
    token: str,
    version: str,
    encoded_path: str,
) -> str:
    """Exact preimage used by ``HeadInterceptor`` in the official client."""
    payload = (
        f"appSecret={app_secret}"
        f"&channel={channel}"
        f"&timestamp={timestamp}"
        f"&token={token}"
        f"&version={version}"
        f"&{encoded_path}"
    )
    return hashlib.sha256(payload.encode("utf-8")).hexdigest()


def _encoded_path(url: str) -> str:
    """``HttpUrl.encodedPath()`` equivalent for an ASCII request path."""
    path = urlsplit(url).path or "/"
    return quote(path, safe="/%:@!$&'()*+,;=~-._")


@runtime_checkable
class UpstreamVerifier(Protocol):
    def verify(self, proof: str, *, proof_type: str = "access_token") -> UpstreamIdentity:
        """Return the upstream identity or raise an ApiError."""
        ...


class DisabledUpstreamVerifier:
    """Secure default when no upstream endpoint is configured."""

    def verify(self, proof: str, *, proof_type: str = "access_token") -> UpstreamIdentity:
        raise UpstreamUnconfigured(
            "upstream account verification is not configured on this server"
        )


class StaticUpstreamVerifier:
    """Development/test verifier backed by an explicit proof -> identity map.

    Never enabled from environment configuration; tests and local development
    construct it explicitly through the app factory. Each entry is
    ``(uid, display_name[, phone])``.
    """

    def __init__(self, mapping: Mapping[str, tuple[str, ...]]) -> None:
        self._mapping = dict(mapping)

    def verify(self, proof: str, *, proof_type: str = "access_token") -> UpstreamIdentity:
        if proof_type not in SUPPORTED_PROOF_TYPES:
            raise BadRequest(
                f"unsupported proof type: {proof_type}", code="unsupported_proof_type"
            )
        entry = self._mapping.get(proof)
        if entry is None:
            raise UpstreamRejected("upstream rejected the supplied proof")
        uid, name = entry[0], entry[1]
        phone = entry[2] if len(entry) > 2 else None
        return UpstreamIdentity(
            provider="pangguai", uid=str(uid), display_name=str(name), phone=phone
        )


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    """Redirects could forward the bearer token/proof to another host."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):  # noqa: ANN001
        return None


def _extract_path(payload: Any, path: str) -> Any:
    current = payload
    for part in path.split("."):
        if not part:
            continue
        if isinstance(current, Mapping) and part in current:
            current = current[part]
        else:
            return None
    return current


def _first(payload: Any, paths: tuple[str, ...]) -> Any:
    for path in paths:
        value = _extract_path(payload, path)
        if value not in (None, ""):
            return value
    return None


def _identity_from_payload(payload: Any, settings: Settings) -> UpstreamIdentity:
    uid = _first(payload, settings.upstream_uid_paths)
    if uid is None or not str(uid).strip():
        raise UpstreamUnavailable("upstream response has no account id")
    uid_text = str(uid).strip()
    if len(uid_text) > 128:
        raise UpstreamUnavailable("upstream account id is too long")

    name = _first(payload, settings.upstream_name_paths)
    display_name = str(name).strip() if name is not None else ""
    if not display_name:
        display_name = f"胖乖用户{uid_text[-4:]}"
    display_name = display_name[:120]

    phone_value = _first(payload, settings.upstream_phone_paths)
    phone: str | None = None
    if phone_value is not None:
        candidate = str(phone_value).strip()
        if candidate:
            phone = candidate[:32]
    return UpstreamIdentity(
        provider="pangguai",
        uid=uid_text,
        display_name=display_name,
        phone=phone,
    )


class _BaseHttpVerifier:
    def __init__(self, settings: Settings) -> None:
        self._settings = settings
        self._timeout = settings.upstream_timeout_seconds
        self._user_agent = settings.upstream_user_agent or USER_AGENT
        self._opener = urllib.request.build_opener(
            _NoRedirect(),
            urllib.request.HTTPSHandler(context=ssl.create_default_context()),
        )

    @staticmethod
    def _check_proof(proof: str, proof_type: str) -> None:
        if proof_type not in SUPPORTED_PROOF_TYPES:
            raise BadRequest(
                f"unsupported proof type: {proof_type}", code="unsupported_proof_type"
            )
        if not isinstance(proof, str) or not proof:
            raise BadRequest("proof must be a non-empty string", code="validation_failed")
        if len(proof) > 4096:
            raise BadRequest("proof is too long", code="validation_failed")

    def _open(self, request: urllib.request.Request) -> tuple[int, bytes]:
        try:
            with self._opener.open(request, timeout=self._timeout) as response:
                status = getattr(response, "status", 200)
                body = response.read(MAX_PROFILE_BYTES + 1)
        except urllib.error.HTTPError as exc:
            if exc.code in (401, 403):
                raise UpstreamRejected("upstream rejected the supplied proof") from exc
            logger.warning("upstream identity endpoint returned HTTP %s", exc.code)
            raise UpstreamUnavailable(
                "upstream identity endpoint failed", details={"upstreamStatus": exc.code}
            ) from exc
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            logger.warning(
                "upstream identity endpoint unreachable: %s", exc.__class__.__name__
            )
            raise UpstreamUnavailable("upstream identity endpoint is unreachable") from exc
        if status != 200:
            raise UpstreamUnavailable(
                "upstream identity endpoint failed", details={"upstreamStatus": status}
            )
        if len(body) > MAX_PROFILE_BYTES:
            raise UpstreamUnavailable("upstream identity response is too large")
        return status, body

    @staticmethod
    def _decode(body: bytes) -> Any:
        try:
            return json.loads(body.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise UpstreamUnavailable("upstream response is not valid JSON") from exc


class OfficialUpstreamVerifier(_BaseHttpVerifier):
    """Signed ``POST /user/info`` flow used by the official Android client."""

    def verify(self, proof: str, *, proof_type: str = "access_token") -> UpstreamIdentity:
        self._check_proof(proof, proof_type)
        settings = self._settings
        url = settings.upstream_endpoint_url
        if not url:
            raise UpstreamUnconfigured(
                "PANGGUAI_UPSTREAM_BASE_URL or PANGGUAI_UPSTREAM_PROFILE_URL is not configured"
            )
        if not settings.upstream_app_secret:
            raise UpstreamUnconfigured(
                "PANGGUAI_UPSTREAM_APP_SECRET is not configured; refusing to send unsigned requests"
            )
        if not settings.upstream_version:
            raise UpstreamUnconfigured("PANGGUAI_UPSTREAM_VERSION is not configured")
        if not settings.upstream_channel:
            raise UpstreamUnconfigured("PANGGUAI_UPSTREAM_CHANNEL is not configured")

        timestamp = str(clock.now_ms())
        encoded_path = _encoded_path(url)
        signature = build_official_signature(
            app_secret=settings.upstream_app_secret,
            channel=settings.upstream_channel,
            timestamp=timestamp,
            token=proof,
            version=settings.upstream_version,
            encoded_path=encoded_path,
        )
        body = urlencode({"token": proof}).encode("utf-8")
        request = urllib.request.Request(
            url,
            data=body,
            method="POST",
            headers={
                "Authorization": proof,
                "Version": settings.upstream_version,
                "channel": settings.upstream_channel,
                "timestamp": timestamp,
                "sign": signature,
                "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8",
                "Accept": "application/json",
                "User-Agent": self._user_agent,
            },
        )
        _, response_body = self._open(request)
        payload = self._decode(response_body)
        if not isinstance(payload, Mapping):
            raise UpstreamUnavailable("upstream response envelope is not an object")
        raw_code = payload.get("code")
        try:
            code = int(raw_code)
        except (TypeError, ValueError) as exc:
            raise UpstreamUnavailable(
                "upstream response envelope has no numeric code"
            ) from exc
        if code != 0:
            # Do not echo msg: it may contain account details.
            raise UpstreamRejected(
                "upstream rejected the supplied proof",
                details={"upstreamCode": code},
            )
        data = payload.get("data")
        if not isinstance(data, Mapping):
            raise UpstreamUnavailable("upstream response has no profile data")
        return _identity_from_payload(payload, self._settings)


class ProfileUpstreamVerifier(_BaseHttpVerifier):
    """Legacy/generic profile endpoint: ``GET`` + ``Authorization: Bearer``.

    Kept for calibration against a different upstream surface; the calibrated
    default is :class:`OfficialUpstreamVerifier`.
    """

    def verify(self, proof: str, *, proof_type: str = "access_token") -> UpstreamIdentity:
        self._check_proof(proof, proof_type)
        url = self._settings.upstream_profile_url
        if not url:
            raise UpstreamUnconfigured("PANGGUAI_UPSTREAM_PROFILE_URL is not configured")
        request = urllib.request.Request(
            url,
            method="GET",
            headers={
                "Authorization": f"Bearer {proof}",
                "Accept": "application/json",
                "User-Agent": self._user_agent,
            },
        )
        _, response_body = self._open(request)
        payload = self._decode(response_body)
        return _identity_from_payload(payload, self._settings)


# The calibrated HTTP implementation; kept under the historical name for
# callers that imported it before the official endpoint was confirmed.
HttpUpstreamVerifier = OfficialUpstreamVerifier


def build_verifier(settings: Settings) -> UpstreamVerifier:
    if settings.upstream_mode == "official":
        return OfficialUpstreamVerifier(settings)
    if settings.upstream_mode == "profile":
        return ProfileUpstreamVerifier(settings)
    return DisabledUpstreamVerifier()
