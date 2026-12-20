"""End-to-end smoke over real TCP (Werkzeug server, not the Flask test client).

This proves the WSGI app (``wsgi.py`` shape) serves JSON, authentication,
sync and Range/ETag downloads over HTTP, not only through test hooks.
"""

from __future__ import annotations

import http.client
import json
import threading
from pathlib import Path

import pytest
from werkzeug.serving import make_server

from support import PROOF_ALICE, build_apk, upload_release


@pytest.fixture()
def live(app):
    server = make_server("127.0.0.1", 0, app, threaded=True)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield server.server_port
    finally:
        server.shutdown()
        thread.join(timeout=5)


def _request(port: int, method: str, path: str, body: bytes | None = None, headers=None):
    connection = http.client.HTTPConnection("127.0.0.1", port, timeout=10)
    try:
        connection.request(method, path, body=body, headers=headers or {})
        response = connection.getresponse()
        payload = response.read()
        return response.status, dict(response.getheaders()), payload
    finally:
        connection.close()


def test_health_over_tcp(live):
    status, headers, payload = _request(live, "GET", "/api/v1/healthz")
    assert status == 200
    body = json.loads(payload)
    assert body["status"] == "ok"
    assert headers["X-Request-Id"]


def test_auth_and_sync_over_tcp(live, client):
    status, _, payload = _request(
        live,
        "POST",
        "/api/v1/auth/exchange",
        body=json.dumps(
            {
                "proof": PROOF_ALICE,
                "device": {"deviceKey": "tcp-device", "name": "TCP", "platform": "android"},
            }
        ).encode(),
        headers={"Content-Type": "application/json"},
    )
    assert status == 200, payload
    tokens = json.loads(payload)

    change = {
        "deviceId": "tcp-device",
        "changes": [
            {
                "entity": "folder",
                "uuid": "11111111-1111-4111-8111-111111111111",
                "hlc": {"wall": 1766232000000, "counter": 0, "deviceId": "tcp-device"},
                "fields": {"name": "TCP folder"},
            }
        ],
    }
    status, _, payload = _request(
        live,
        "POST",
        "/api/v1/sync/push",
        body=json.dumps(change).encode(),
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {tokens['accessToken']}",
        },
    )
    assert status == 200, payload
    assert json.loads(payload)["results"][0]["applied"] is True

    status, _, payload = _request(
        live,
        "GET",
        "/api/v1/sync/pull?since=0",
        headers={"Authorization": f"Bearer {tokens['accessToken']}"},
    )
    assert status == 200
    assert json.loads(payload)["folders"][0]["name"] == "TCP folder"


def test_download_range_over_tcp(live, client, settings, tmp_path: Path):
    apk = build_apk(tmp_path / "tcp.apk", version_code=1, version_name="1.0.0")
    release = upload_release(client, apk).get_json()["release"]
    stored = (settings.releases_dir / release["fileName"]).read_bytes()
    path = release["downloadUrl"]

    status, headers, payload = _request(live, "GET", path)
    assert status == 200
    assert payload == stored
    assert headers["Accept-Ranges"] == "bytes"
    etag = headers["ETag"]
    assert etag.strip('"') == release["sha256"]

    status, headers, payload = _request(live, "HEAD", path)
    assert status == 200
    assert payload == b""
    assert headers["Content-Length"] == str(len(stored))

    status, headers, payload = _request(live, "GET", path, headers={"Range": "bytes=0-9"})
    assert status == 206
    assert payload == stored[:10]
    assert headers["Content-Range"] == f"bytes 0-9/{len(stored)}"

    status, headers, payload = _request(live, "GET", path, headers={"If-None-Match": etag})
    assert status == 304
    assert payload == b""
