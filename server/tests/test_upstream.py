"""Calibrated official upstream verifier, tested against a local stub.

The stub asserts the exact request shape observed in the official client:
signed form POST, raw token in ``Authorization``, official headers and the
``appSecret=...&channel=android_app&timestamp=...&token=...&version=...&path``
preimage. No real app secret is used.
"""

from __future__ import annotations

import hashlib
import json
import threading
from dataclasses import replace
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs

import pytest

from pangguai_server import clock
from pangguai_server.app import create_app
from pangguai_server.config import Settings
from pangguai_server.errors import (
    UpstreamRejected,
    UpstreamUnavailable,
    UpstreamUnconfigured,
)
from pangguai_server.upstream import (
    OfficialUpstreamVerifier,
    ProfileUpstreamVerifier,
    build_official_signature,
    build_verifier,
    mask_phone,
)

SECRET = "synthetic-test-secret"  # not a real appSecret
VERSION = "1.152.0"
TIMESTAMP_MS = 1_766_232_000_000
PROOF = "proof-token-123456"


@pytest.fixture()
def upstream(tmp_path):
    state = {
        "status": 200,
        "body": b"{}",
        "headers": {},
        "body_text": "",
        "method": "",
        "path": "",
        "requests": 0,
    }

    class Handler(BaseHTTPRequestHandler):
        def _record(self):
            state["requests"] += 1
            state["headers"] = {key.lower(): value for key, value in self.headers.items()}
            state["method"] = self.command
            state["path"] = self.path
            length = int(self.headers.get("Content-Length") or 0)
            state["body_text"] = self.rfile.read(length).decode("utf-8")

        def do_POST(self):  # noqa: N802 - http.server API
            self._record()
            self.send_response(state["status"])
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(state["body"])))
            self.end_headers()
            self.wfile.write(state["body"])

        def do_GET(self):  # noqa: N802 - legacy profile mode
            self._record()
            self.send_response(state["status"])
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(state["body"])))
            self.end_headers()
            self.wfile.write(state["body"])

        def log_message(self, *args):
            return

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    base = f"http://127.0.0.1:{server.server_port}"
    try:
        yield base, state
    finally:
        server.shutdown()
        thread.join(timeout=5)


def _settings(tmp_path, base_url: str, **overrides) -> Settings:
    env = {
        "PANGGUAI_ENV": "testing",
        "PANGGUAI_DATA_DIR": str(tmp_path / "data"),
        "PANGGUAI_RELEASES_DIR": str(tmp_path / "releases"),
        "PANGGUAI_UPSTREAM_MODE": "official",
        "PANGGUAI_UPSTREAM_BASE_URL": base_url,
        "PANGGUAI_UPSTREAM_APP_SECRET": SECRET,
        "PANGGUAI_UPSTREAM_VERSION": VERSION,
        "PANGGUAI_UPSTREAM_TIMEOUT_SECONDS": "2",
    }
    env.update({key: str(value) for key, value in overrides.items()})
    return Settings.from_env(env, base_dir=tmp_path)


@pytest.fixture()
def frozen_ms(monkeypatch):
    monkeypatch.setattr(clock, "now_ms", lambda: TIMESTAMP_MS)
    return TIMESTAMP_MS


def test_official_signature_formula():
    signature = build_official_signature(
        app_secret=SECRET,
        channel="android_app",
        timestamp=TIMESTAMP_MS,
        token=PROOF,
        version=VERSION,
        encoded_path="/user/info",
    )
    expected = hashlib.sha256(
        (
            f"appSecret={SECRET}&channel=android_app&timestamp={TIMESTAMP_MS}"
            f"&token={PROOF}&version={VERSION}&/user/info"
        ).encode()
    ).hexdigest()
    assert signature == expected
    assert len(signature) == 64


def test_mask_phone():
    assert mask_phone("13800001234") == "138****1234"
    assert mask_phone("+86 138 0000 1234") == "138****1234"
    assert mask_phone(None) is None
    assert mask_phone("123") == "***"


def test_official_request_matches_observed_client(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["body"] = json.dumps(
        {
            "code": 0,
            "msg": "success",
            "data": {
                "id": "official-uid-1",
                "autoId": "99",
                "userName": "小明",
                "phone": "13800001234",
            },
        },
        ensure_ascii=False,
    ).encode()
    verifier = OfficialUpstreamVerifier(_settings(tmp_path, base))
    identity = verifier.verify(PROOF)

    expected_sign = hashlib.sha256(
        (
            f"appSecret={SECRET}&channel=android_app&timestamp={frozen_ms}"
            f"&token={PROOF}&version={VERSION}&/user/info"
        ).encode()
    ).hexdigest()
    assert state["method"] == "POST"
    assert state["path"] == "/user/info"
    assert state["headers"]["authorization"] == PROOF
    assert state["headers"]["version"] == VERSION
    assert state["headers"]["channel"] == "android_app"
    assert state["headers"]["timestamp"] == str(frozen_ms)
    assert state["headers"]["sign"] == expected_sign
    assert state["headers"]["content-type"].startswith(
        "application/x-www-form-urlencoded"
    )
    assert parse_qs(state["body_text"]) == {"token": [PROOF]}
    assert identity.uid == "official-uid-1"
    assert identity.display_name == "小明"
    assert identity.phone == "13800001234"
    assert identity.masked_phone == "138****1234"


def test_official_uid_and_name_fallbacks(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["body"] = json.dumps(
        {"code": 0, "data": {"autoId": "auto-7", "userId": "should-not-win"}}
    ).encode()
    identity = OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)
    assert identity.uid == "auto-7"
    assert identity.display_name == "胖乖用户to-7"
    assert identity.phone is None


def test_official_nonzero_code_is_rejected(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["body"] = json.dumps(
        {"code": 1001, "msg": "token invalid", "data": None}
    ).encode()
    with pytest.raises(UpstreamRejected) as excinfo:
        OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)
    assert excinfo.value.details["upstreamCode"] == 1001


def test_official_http_401_is_rejected(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["status"] = 401
    with pytest.raises(UpstreamRejected):
        OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)


def test_official_http_500_is_unavailable(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["status"] = 500
    with pytest.raises(UpstreamUnavailable):
        OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)


def test_official_invalid_json_and_missing_data(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["body"] = b"<html>nope</html>"
    with pytest.raises(UpstreamUnavailable):
        OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)
    state["body"] = json.dumps({"code": 0, "data": None}).encode()
    with pytest.raises(UpstreamUnavailable):
        OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)


def test_official_does_not_follow_redirects(tmp_path, upstream, frozen_ms):
    base, state = upstream
    state["status"] = 302
    state["headers"] = {"Location": "http://127.0.0.1:1/other"}
    with pytest.raises(UpstreamUnavailable):
        OfficialUpstreamVerifier(_settings(tmp_path, base)).verify(PROOF)
    assert state["requests"] == 1


def test_official_fails_closed_without_secret(tmp_path, upstream, frozen_ms):
    base, state = upstream
    settings = _settings(tmp_path, base, PANGGUAI_UPSTREAM_APP_SECRET="")
    verifier = build_verifier(settings)
    assert settings.upstream_configured is False
    with pytest.raises(UpstreamUnconfigured):
        verifier.verify(PROOF)
    assert state["requests"] == 0


def test_official_fails_closed_without_version(tmp_path, upstream, frozen_ms):
    base, state = upstream
    settings = _settings(tmp_path, base, PANGGUAI_UPSTREAM_VERSION="")
    with pytest.raises(UpstreamUnconfigured):
        build_verifier(settings).verify(PROOF)
    assert state["requests"] == 0


def test_api_fails_closed_when_signing_is_not_configured(migrated):
    settings = replace(
        migrated,
        upstream_mode="official",
        upstream_base_url="https://userapi.qiekj.com",
        upstream_profile_url=None,
        upstream_app_secret=None,
        upstream_version="1.152.0",
    )
    application = create_app(settings)
    try:
        response = application.test_client().post(
            "/api/v1/auth/exchange",
            json={"proof": PROOF, "device": {"deviceKey": "official-device"}},
        )
        assert response.status_code == 503
        assert response.get_json()["error"]["code"] == "upstream_unconfigured"
    finally:
        application.extensions["pangguai_db"].dispose()


def test_legacy_profile_mode_still_supported(tmp_path, upstream):
    base, state = upstream
    state["body"] = json.dumps({"data": {"userId": "legacy-1"}}).encode()
    settings = Settings.from_env(
        {
            "PANGGUAI_ENV": "testing",
            "PANGGUAI_DATA_DIR": str(tmp_path / "data"),
            "PANGGUAI_RELEASES_DIR": str(tmp_path / "releases"),
            "PANGGUAI_UPSTREAM_MODE": "profile",
            "PANGGUAI_UPSTREAM_PROFILE_URL": f"{base}/profile",
        },
        base_dir=tmp_path,
    )
    identity = ProfileUpstreamVerifier(settings).verify(PROOF)
    assert identity.uid == "legacy-1"
    assert state["method"] == "GET"
    assert state["headers"]["authorization"] == f"Bearer {PROOF}"
