"""Flask application factory.

Every configuration value comes from :class:`pangguai_server.config.Settings`
(environment). The factory accepts an explicit ``Settings`` and an injected
:class:`~pangguai_server.upstream.UpstreamVerifier` so tests never perform
network I/O.
"""

from __future__ import annotations

import logging
import secrets
import time
import uuid
from dataclasses import dataclass

from flask import Flask, g, jsonify, request
from werkzeug.exceptions import HTTPException
from werkzeug.middleware.proxy_fix import ProxyFix

from . import __version__, clock, migrate
from .api.admin import bp as admin_bp
from .api.auth import bp as auth_bp
from .api.downloads import bp as downloads_bp
from .api.health import bp as health_bp
from .api.me import bp as me_bp
from .api.sync_api import bp as sync_bp
from .api.update_api import bp as update_bp
from .config import Settings
from .db import Database
from .errors import ApiError
from .upstream import UpstreamVerifier, build_verifier

logger = logging.getLogger("pangguai_server")

HTTP_ERROR_CODES = {
    400: "bad_request",
    401: "unauthorized",
    403: "forbidden",
    404: "not_found",
    405: "method_not_allowed",
    409: "conflict",
    413: "payload_too_large",
    415: "unsupported_media_type",
    422: "validation_failed",
    429: "too_many_requests",
    500: "internal_error",
    503: "service_unavailable",
}


@dataclass
class Runtime:
    settings: Settings
    verifier: UpstreamVerifier
    db: Database
    started_at: int


def _request_id() -> str:
    value = getattr(g, "request_id", None)
    if value is None:
        value = uuid.uuid4().hex
        g.request_id = value
    return value


def _register_error_handlers(app: Flask) -> None:
    @app.errorhandler(ApiError)
    def handle_api_error(exc: ApiError):
        body = exc.to_dict()
        body["requestId"] = _request_id()
        response = jsonify(body)
        response.status_code = exc.status
        if exc.headers:
            response.headers.extend(exc.headers)
        return response

    @app.errorhandler(HTTPException)
    def handle_http_error(exc: HTTPException):
        status = exc.code or 500
        body = {
            "error": {
                "code": HTTP_ERROR_CODES.get(status, "http_error"),
                "message": exc.name if status < 500 else "internal server error",
            },
            "requestId": _request_id(),
        }
        return jsonify(body), status

    @app.errorhandler(Exception)
    def handle_unexpected(exc: Exception):  # pragma: no cover - exercised via monkeypatch
        logger.exception("unhandled error request_id=%s path=%s", _request_id(), request.path)
        return (
            jsonify(
                {
                    "error": {"code": "internal_error", "message": "internal server error"},
                    "requestId": _request_id(),
                }
            ),
            500,
        )


def _register_hooks(app: Flask) -> None:
    @app.before_request
    def _before():
        g.request_id = uuid.uuid4().hex
        g.request_started = time.perf_counter()

    @app.after_request
    def _after(response):
        response.headers["X-Request-Id"] = _request_id()
        response.headers.setdefault("X-Content-Type-Options", "nosniff")
        response.headers.setdefault("Referrer-Policy", "no-referrer")
        response.headers.setdefault("X-Frame-Options", "DENY")
        if "Cache-Control" not in response.headers:
            response.headers["Cache-Control"] = "no-store"
        duration_ms = (time.perf_counter() - getattr(g, "request_started", time.perf_counter())) * 1000
        logger.info(
            "%s %s -> %s %.1fms rid=%s",
            request.method,
            request.path,
            response.status_code,
            duration_ms,
            _request_id(),
        )
        return response


def create_app(
    settings: Settings | None = None,
    *,
    verifier: UpstreamVerifier | None = None,
) -> Flask:
    settings = settings or Settings.from_env()
    settings.ensure_dirs()
    logging.getLogger("pangguai_server").setLevel(getattr(logging, settings.log_level, logging.INFO))

    if settings.auto_migrate:
        migrate.upgrade(settings.database_url)

    app = Flask(__name__)
    app.config.update(
        MAX_CONTENT_LENGTH=settings.max_upload_bytes + 4 * 1024 * 1024,
        JSON_SORT_KEYS=False,
        SECRET_KEY=secrets.token_hex(32),  # unused cookie signing; no session features
        APP_VERSION=__version__,
    )
    app.json.ensure_ascii = False

    database = Database()
    database.init_app(app, settings)
    runtime = Runtime(
        settings=settings,
        verifier=verifier or build_verifier(settings),
        db=database,
        started_at=clock.now_ts(),
    )
    app.extensions["pangguai_runtime"] = runtime

    if settings.trust_proxy:
        app.wsgi_app = ProxyFix(app.wsgi_app, x_for=1, x_proto=1, x_host=1)  # type: ignore[method-assign]

    _register_hooks(app)
    _register_error_handlers(app)

    for blueprint in (health_bp, auth_bp, me_bp, sync_bp, update_bp, downloads_bp, admin_bp):
        app.register_blueprint(blueprint, url_prefix="/api/v1")

    return app
