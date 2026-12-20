"""Error model shared by every API route.

All failures are rendered as::

    {"error": {"code": "...", "message": "...", "details": {...}},
     "requestId": "..."}

``code`` is the stable machine-readable contract; ``message`` is a short
human hint (English, never containing secrets); ``details`` is optional and
endpoint specific.
"""

from __future__ import annotations

from typing import Any, Mapping


class ApiError(Exception):
    """Base class for expected, documented API failures."""

    status = 400
    code = "bad_request"

    def __init__(
        self,
        message: str | None = None,
        *,
        status: int | None = None,
        code: str | None = None,
        details: Mapping[str, Any] | None = None,
        headers: Mapping[str, str] | None = None,
    ) -> None:
        super().__init__(message or self.code)
        if status is not None:
            self.status = status
        if code is not None:
            self.code = code
        self.message = message or self.code.replace("_", " ")
        self.details = dict(details) if details else None
        self.headers = dict(headers) if headers else None

    def to_dict(self) -> dict[str, Any]:
        error: dict[str, Any] = {"code": self.code, "message": self.message}
        if self.details:
            error["details"] = self.details
        return {"error": error}


class BadRequest(ApiError):
    status = 400
    code = "bad_request"


class Unauthorized(ApiError):
    status = 401
    code = "unauthorized"


class Forbidden(ApiError):
    status = 403
    code = "forbidden"


class NotFound(ApiError):
    status = 404
    code = "not_found"


class MethodNotAllowed(ApiError):
    status = 405
    code = "method_not_allowed"


class Conflict(ApiError):
    status = 409
    code = "conflict"


class PayloadTooLarge(ApiError):
    status = 413
    code = "payload_too_large"


class UnsupportedMediaType(ApiError):
    status = 415
    code = "unsupported_media_type"


class UnprocessableEntity(ApiError):
    status = 422
    code = "validation_failed"


class ServiceUnavailable(ApiError):
    status = 503
    code = "service_unavailable"


class UpstreamRejected(ApiError):
    status = 401
    code = "upstream_rejected"


class UpstreamUnavailable(ApiError):
    status = 502
    code = "upstream_unavailable"


class UpstreamUnconfigured(ServiceUnavailable):
    status = 503
    code = "upstream_unconfigured"
