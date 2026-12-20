"""Shared request helpers for JSON endpoints."""

from __future__ import annotations

import json
from typing import Any

from flask import Request

from ..config import Settings
from ..errors import (
    BadRequest,
    PayloadTooLarge,
    UnprocessableEntity,
    UnsupportedMediaType,
)


def json_body(request: Request, settings: Settings, *, max_bytes: int | None = None) -> dict[str, Any]:
    content_type = (request.mimetype or "").lower()
    if content_type != "application/json" and not content_type.endswith("+json"):
        raise UnsupportedMediaType(
            "Content-Type must be application/json", code="unsupported_media_type"
        )
    limit = max_bytes if max_bytes is not None else settings.json_max_bytes
    declared = request.content_length
    if declared is not None and declared > limit:
        # Refuse before buffering the body into memory.
        raise PayloadTooLarge(
            f"request body exceeds {limit} bytes",
            details={"maxBytes": limit, "bytes": declared},
        )
    raw = request.get_data(cache=True)
    if len(raw) > limit:
        raise PayloadTooLarge(
            f"request body exceeds {limit} bytes",
            details={"maxBytes": limit, "bytes": len(raw)},
        )
    if not raw:
        raise BadRequest("request body must not be empty", code="invalid_json")
    try:
        payload = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise BadRequest("request body is not valid JSON", code="invalid_json") from exc
    if not isinstance(payload, dict):
        raise UnprocessableEntity("request body must be a JSON object", code="validation_failed")
    return payload


def reject_unknown(payload: dict[str, Any], allowed: set[str], *, context: str) -> None:
    unknown = sorted(set(payload) - allowed)
    if unknown:
        raise UnprocessableEntity(
            f"unknown field(s) in {context}: {', '.join(unknown)}",
            code="unknown_field",
            details={"context": context, "fields": unknown},
        )


def required_str(
    payload: dict[str, Any],
    field: str,
    *,
    min_len: int = 1,
    max_len: int = 4096,
) -> str:
    value = payload.get(field)
    if not isinstance(value, str):
        raise UnprocessableEntity(
            f"{field} must be a string",
            code="validation_failed",
            details={"field": field},
        )
    if not min_len <= len(value) <= max_len:
        raise UnprocessableEntity(
            f"{field} must be between {min_len} and {max_len} characters",
            code="validation_failed",
            details={"field": field, "minLength": min_len, "maxLength": max_len},
        )
    return value
