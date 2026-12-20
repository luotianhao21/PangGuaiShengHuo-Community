"""Account proof exchange, token lifecycle and device revocation."""

from __future__ import annotations

import hashlib
import json

from sqlalchemy import select

from pangguai_server.app import create_app
from pangguai_server.errors import UpstreamUnavailable
from pangguai_server.models import AuthToken
from pangguai_server.upstream import StaticUpstreamVerifier
from support import (
    PROOF_ALICE,
    PROOF_BOB,
    bearer,
    exchange,
)


def test_exchange_creates_account_and_returns_tokens(client):
    payload = exchange(client)
    assert payload["tokenType"] == "Bearer"
    assert payload["expiresIn"] == 3600
    assert payload["refreshExpiresIn"] == 2592000
    assert payload["user"]["displayName"] == "小明"
    assert payload["user"]["upstream"] == {"provider": "pangguai", "uid": "uid-alice"}
    assert payload["user"]["id"].startswith("usr_")
    assert payload["device"]["deviceKey"] == "dev-alice"
    assert len(payload["accessToken"]) >= 40
    assert "phoneMasked" not in payload["user"]


def test_only_hashes_are_stored(app, client, database):
    payload = exchange(client)
    with database.session_scope() as session:
        rows = session.scalars(select(AuthToken)).all()
        hashes = {row.token_hash for row in rows}
    assert hashlib.sha256(payload["accessToken"].encode()).hexdigest() in hashes
    assert hashlib.sha256(payload["refreshToken"].encode()).hexdigest() in hashes
    assert payload["accessToken"] not in hashes
    # No schema column can hold a password or an upstream token.
    from pangguai_server.models import Base

    column_names = {
        column.name
        for table in Base.metadata.tables.values()
        for column in table.columns
    }
    assert "password" not in column_names
    assert "upstream_token" not in column_names


def test_upstream_proof_is_not_persisted(app, client, database):
    exchange(client)
    from pangguai_server.models import Base

    with database.session_scope() as session:
        dump = []
        for table in Base.metadata.sorted_tables:
            for row in session.execute(table.select()):
                dump.append(repr(tuple(row)))
    assert PROOF_ALICE not in "".join(dump)


def test_phone_is_masked_only_when_enabled_and_never_stored(migrated, database):
    from dataclasses import replace

    from pangguai_server.models import Base

    settings = replace(migrated, upstream_expose_phone=True)
    verifier = StaticUpstreamVerifier(
        {"proof-phone-0001": ("uid-phone", "小刚", "13800001234")}
    )
    application = create_app(settings, verifier=verifier)
    try:
        client = application.test_client()
        response = client.post(
            "/api/v1/auth/exchange",
            json={"proof": "proof-phone-0001", "device": {"deviceKey": "dev-phone"}},
        )
        assert response.status_code == 200, response.get_json()
        user = response.get_json()["user"]
        assert user["phoneMasked"] == "138****1234"
        assert "13800001234" not in json.dumps(response.get_json())
        with database.session_scope() as session:
            dump = []
            for table in Base.metadata.sorted_tables:
                for row in session.execute(table.select()):
                    dump.append(repr(tuple(row)))
        assert "13800001234" not in "".join(dump)
    finally:
        application.extensions["pangguai_db"].dispose()


def test_exchange_reuses_account_for_same_uid(client):
    first = exchange(client, device_key="dev-1")
    second = exchange(client, device_key="dev-2")
    assert first["user"]["id"] == second["user"]["id"]
    me = client.get("/api/v1/me", headers=bearer(second["accessToken"])).get_json()
    keys = {device["deviceKey"] for device in me["devices"]}
    assert keys == {"dev-1", "dev-2"}


def test_exchange_rejects_password_field(client):
    response = client.post(
        "/api/v1/auth/exchange",
        json={
            "proof": PROOF_ALICE,
            "password": "hunter2",
            "device": {"deviceKey": "dev-x"},
        },
    )
    assert response.status_code == 400
    assert response.get_json()["error"]["code"] == "password_not_accepted"


def test_exchange_rejects_password_inside_device(client):
    response = client.post(
        "/api/v1/auth/exchange",
        json={"proof": PROOF_ALICE, "device": {"deviceKey": "dev-x", "password": "x"}},
    )
    assert response.status_code == 400
    assert response.get_json()["error"]["code"] == "password_not_accepted"


def test_exchange_rejects_unknown_fields(client):
    response = client.post(
        "/api/v1/auth/exchange",
        json={"proof": PROOF_ALICE, "device": {"deviceKey": "d", "bogus": 1}},
    )
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "unknown_field"


def test_exchange_rejects_short_or_missing_proof(client):
    response = client.post(
        "/api/v1/auth/exchange",
        json={"proof": "short", "device": {"deviceKey": "dev-x"}},
    )
    assert response.status_code == 422
    response = client.post("/api/v1/auth/exchange", json={"device": {"deviceKey": "dev-x"}})
    assert response.status_code == 422


def test_exchange_rejects_invalid_proof(client):
    response = client.post(
        "/api/v1/auth/exchange",
        json={"proof": "proof-not-known", "device": {"deviceKey": "dev-x"}},
    )
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "upstream_rejected"


def test_exchange_reports_upstream_unavailable(app, client):
    class Unavailable:
        def verify(self, proof, *, proof_type="access_token"):
            raise UpstreamUnavailable("upstream down")

    app.extensions["pangguai_runtime"].verifier = Unavailable()
    response = client.post(
        "/api/v1/auth/exchange",
        json={"proof": PROOF_ALICE, "device": {"deviceKey": "dev-x"}},
    )
    assert response.status_code == 502
    assert response.get_json()["error"]["code"] == "upstream_unavailable"


def test_exchange_unconfigured_upstream_returns_503(migrated):
    application = create_app(migrated)  # no verifier injected, upstream disabled
    try:
        response = application.test_client().post(
            "/api/v1/auth/exchange",
            json={"proof": PROOF_ALICE, "device": {"deviceKey": "dev-x"}},
        )
        assert response.status_code == 503
        assert response.get_json()["error"]["code"] == "upstream_unconfigured"
    finally:
        application.extensions["pangguai_db"].dispose()


def test_exchange_requires_json_content_type(client):
    response = client.post("/api/v1/auth/exchange", data="proof=x", content_type="text/plain")
    assert response.status_code == 415
    assert response.get_json()["error"]["code"] == "unsupported_media_type"


def test_me_requires_bearer(client):
    assert client.get("/api/v1/me").status_code == 401
    assert client.get("/api/v1/me", headers={"Authorization": "Basic abc"}).status_code == 401


def test_me_returns_profile(client):
    payload = exchange(client)
    response = client.get("/api/v1/me", headers=bearer(payload["accessToken"]))
    assert response.status_code == 200
    body = response.get_json()
    assert body["user"]["displayName"] == "小明"
    assert body["devices"][0]["current"] is True
    assert body["settings"]["syncMaxChanges"] == 200
    assert body["serverTime"].endswith("Z")


def test_access_token_expires(client, frozen_clock):
    tokens = exchange(client)
    frozen_clock["now"] += 3601
    response = client.get("/api/v1/me", headers=bearer(tokens["accessToken"]))
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "token_expired"


def test_refresh_rotates_and_old_token_becomes_reusable_evidence(client):
    first = exchange(client)
    response = client.post(
        "/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]}
    )
    assert response.status_code == 200
    second = response.get_json()
    assert second["refreshToken"] != first["refreshToken"]
    assert second["accessToken"] != first["accessToken"]
    # The rotated pair works.
    assert client.get("/api/v1/me", headers=bearer(second["accessToken"])).status_code == 200


def test_refresh_reuse_revokes_the_whole_family(client):
    first = exchange(client)
    rotated = client.post(
        "/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]}
    ).get_json()
    replay = client.post(
        "/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]}
    )
    assert replay.status_code == 401
    assert replay.get_json()["error"]["code"] == "refresh_reused"
    # The evidence of theft revokes the rotated access token too.
    response = client.get("/api/v1/me", headers=bearer(rotated["accessToken"]))
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "token_revoked"


def test_refresh_expired(client, frozen_clock):
    first = exchange(client)
    frozen_clock["now"] += 2_592_001
    response = client.post(
        "/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]}
    )
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "refresh_expired"


def test_logout_revokes_family_and_is_idempotent(client):
    tokens = exchange(client)
    response = client.post(
        "/api/v1/auth/logout", json={"refreshToken": tokens["refreshToken"]}
    )
    assert response.status_code == 204
    assert client.get("/api/v1/me", headers=bearer(tokens["accessToken"])).status_code == 401
    again = client.post(
        "/api/v1/auth/logout", json={"refreshToken": tokens["refreshToken"]}
    )
    assert again.status_code == 204


def test_device_revocation(client):
    first = exchange(client, device_key="dev-a")
    second = exchange(client, device_key="dev-b")
    response = client.delete("/api/v1/auth/devices/dev-a", headers=bearer(second["accessToken"]))
    assert response.status_code == 204
    revoked = client.get("/api/v1/me", headers=bearer(first["accessToken"]))
    assert revoked.status_code == 401
    assert revoked.get_json()["error"]["code"] == "device_revoked"
    refresh = client.post(
        "/api/v1/auth/refresh", json={"refreshToken": first["refreshToken"]}
    )
    assert refresh.status_code == 401
    assert refresh.get_json()["error"]["code"] == "device_revoked"
    assert client.get("/api/v1/me", headers=bearer(second["accessToken"])).status_code == 200


def test_device_revocation_unknown_device(client):
    tokens = exchange(client)
    response = client.delete("/api/v1/auth/devices/nope", headers=bearer(tokens["accessToken"]))
    assert response.status_code == 404
    assert response.get_json()["error"]["code"] == "device_not_found"


def test_relogin_reactivates_device(client):
    first = exchange(client, device_key="dev-a")
    second = exchange(client, device_key="dev-b")
    client.delete("/api/v1/auth/devices/dev-a", headers=bearer(second["accessToken"]))
    third = exchange(client, device_key="dev-a")
    assert client.get("/api/v1/me", headers=bearer(third["accessToken"])).status_code == 200
    assert first["accessToken"] != third["accessToken"]


def test_cross_account_tokens_are_isolated(client):
    alice = exchange(client, proof=PROOF_ALICE, device_key="dev-alice")
    bob = exchange(client, proof=PROOF_BOB, device_key="dev-bob")
    alice_me = client.get("/api/v1/me", headers=bearer(alice["accessToken"])).get_json()
    bob_me = client.get("/api/v1/me", headers=bearer(bob["accessToken"])).get_json()
    assert alice_me["user"]["id"] != bob_me["user"]["id"]
    assert alice_me["user"]["displayName"] == "小明"
    assert bob_me["user"]["displayName"] == "小红"


def test_admin_token_is_not_an_access_token(client):
    from support import ADMIN_TOKEN

    response = client.get("/api/v1/me", headers=bearer(ADMIN_TOKEN))
    assert response.status_code == 401
    assert response.get_json()["error"]["code"] == "invalid_token"


def test_unsupported_proof_type(client):
    response = client.post(
        "/api/v1/auth/exchange",
        json={
            "proof": PROOF_ALICE,
            "proofType": "cookie",
            "device": {"deviceKey": "dev-x"},
        },
    )
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "unsupported_proof_type"
