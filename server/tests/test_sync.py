"""HLC sync semantics: idempotency, LWW, tombstones, normalisation, limits."""

from __future__ import annotations

import json
import uuid
from dataclasses import replace

from pangguai_server.app import create_app
from pangguai_server.upstream import StaticUpstreamVerifier
from support import (
    FOLDER_A,
    FOLDER_B,
    HISTORY_A,
    PLACEMENT_A,
    PROOF_BOB,
    PROOFS,
    bearer,
    change,
    exchange,
    pull,
    push,
)


def _alice(client):
    return exchange(client)


def test_push_creates_entities_and_pull_returns_them(client):
    tokens = _alice(client)
    response = push(
        client,
        tokens["accessToken"],
        [
            change("folder", FOLDER_A, fields={"name": "洗烘", "icon": "heart", "sortRank": 1}),
            change(
                "placement",
                PLACEMENT_A,
                fields={
                    "folderUuid": FOLDER_A,
                    "deviceKey": "dev-a",
                    "rawName": "1号机",
                    "note": "楼下",
                    "deviceType": "washer",
                    "sortRank": 1,
                    "lastSeenAt": 1_700_000_000_000,
                },
            ),
            change(
                "history",
                HISTORY_A,
                fields={
                    "deviceKey": "dev-a",
                    "rawName": "1号机",
                    "deviceType": "washer",
                    "lastSeenAt": 1_700_000_000_000,
                },
            ),
        ],
    )
    assert response.status_code == 200
    body = response.get_json()
    assert [item["applied"] for item in body["results"]] == [True, True, True]
    assert body["serverRevision"] == 3
    assert body["normalized"] == []

    pulled = pull(client, tokens["accessToken"]).get_json()
    assert pulled["serverRevision"] == 3
    assert pulled["folders"][0]["name"] == "洗烘"
    assert pulled["placements"][0]["folderUuid"] == FOLDER_A
    assert pulled["placements"][0]["lastSeenAt"] == 1_700_000_000_000
    assert pulled["history"][0]["deviceType"] == "washer"
    assert pulled["hasMore"] is False
    assert pulled["nextCursor"] == 3


def test_push_replay_is_idempotent(client):
    tokens = _alice(client)
    changes = [change("folder", FOLDER_A, fields={"name": "A"})]
    first = push(client, tokens["accessToken"], changes).get_json()
    second = push(client, tokens["accessToken"], changes).get_json()
    assert first["results"][0]["applied"] is True
    assert second["results"][0]["applied"] is False
    assert second["results"][0]["reason"] == "duplicate"
    assert second["serverRevision"] == first["serverRevision"]
    assert len(pull(client, tokens["accessToken"]).get_json()["folders"]) == 1


def test_empty_push_is_a_noop(client):
    tokens = _alice(client)
    response = push(client, tokens["accessToken"], [])
    assert response.status_code == 200
    body = response.get_json()
    assert body["results"] == []
    assert body["serverRevision"] == 0


def test_stale_same_field_update_is_ignored(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=2000, fields={"name": "new"})])
    response = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, wall=1000, fields={"name": "old"})]
    )
    result = response.get_json()["results"][0]
    assert result["applied"] is False
    assert result["reason"] == "stale"
    assert pull(client, tokens["accessToken"]).get_json()["folders"][0]["name"] == "new"


def test_different_fields_merge_across_hlcs(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=2000, fields={"name": "A"})])
    response = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, wall=1000, fields={"icon": "star"})]
    )
    assert response.get_json()["results"][0]["applied"] is True
    folder = pull(client, tokens["accessToken"]).get_json()["folders"][0]
    assert folder["name"] == "A"
    assert folder["icon"] == "star"


def test_newer_hlc_overwrites_same_field(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=2000, fields={"name": "A"})])
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=3000, fields={"name": "B"})])
    assert pull(client, tokens["accessToken"]).get_json()["folders"][0]["name"] == "B"


def test_hlc_tie_same_device_converges_deterministically(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=5000, fields={"name": "b"})])
    lower = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, wall=5000, fields={"name": "a"})]
    ).get_json()["results"][0]
    assert lower["applied"] is False
    assert pull(client, tokens["accessToken"]).get_json()["folders"][0]["name"] == "b"

    higher = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, wall=5000, fields={"name": "c"})]
    ).get_json()["results"][0]
    assert higher["applied"] is True
    assert pull(client, tokens["accessToken"]).get_json()["folders"][0]["name"] == "c"


def test_hlc_tie_uses_device_id_as_tiebreaker(client):
    tokens = _alice(client)
    push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, wall=5000, device="dev-a", fields={"name": "a"})],
    )
    winning = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, wall=5000, device="dev-z", fields={"name": "z"})],
    ).get_json()["results"][0]
    assert winning["applied"] is True
    lost = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, wall=5000, device="dev-b", fields={"name": "b"})],
    ).get_json()["results"][0]
    assert lost["applied"] is False
    assert pull(client, tokens["accessToken"]).get_json()["folders"][0]["name"] == "z"


def test_folder_tombstone_is_synced_to_clients(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=1000, fields={"name": "A"})])
    body = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, wall=2000, deleted=True)]
    ).get_json()
    assert body["results"][0]["applied"] is True
    folder = pull(client, tokens["accessToken"]).get_json()["folders"][0]
    assert folder["deleted"] is True
    assert folder["name"] == "A"


def test_update_after_delete_keeps_tombstone(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=1000, fields={"name": "A"})])
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=2000, deleted=True)])
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, wall=1500, fields={"name": "B"})])
    folder = pull(client, tokens["accessToken"]).get_json()["folders"][0]
    assert folder["deleted"] is True
    assert folder["name"] == "B"


def test_placement_with_unknown_folder_is_normalised(client):
    tokens = _alice(client)
    body = push(
        client,
        tokens["accessToken"],
        [
            change(
                "placement",
                PLACEMENT_A,
                fields={
                    "folderUuid": FOLDER_B,
                    "deviceKey": "dev-a",
                    "rawName": "1号机",
                    "deviceType": "washer",
                },
            )
        ],
    ).get_json()
    assert body["results"][0]["applied"] is True
    assert body["normalized"] == [
        {
            "entity": "placement",
            "uuid": PLACEMENT_A,
            "field": "folderUuid",
            "from": FOLDER_B,
            "to": None,
            "reason": "folder_missing",
        }
    ]
    assert body["entities"]["placements"][0]["folderUuid"] is None
    assert pull(client, tokens["accessToken"]).get_json()["placements"][0]["folderUuid"] is None


def test_deleting_folder_moves_placements_to_root(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, fields={"name": "A"})])
    push(
        client,
        tokens["accessToken"],
        [
            change(
                "placement",
                PLACEMENT_A,
                fields={
                    "folderUuid": FOLDER_A,
                    "deviceKey": "dev-a",
                    "rawName": "1号机",
                    "deviceType": "dryer",
                },
            )
        ],
    )
    body = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, wall=3000, deleted=True)]
    ).get_json()
    assert body["normalized"][0]["reason"] == "folder_deleted"
    placement = body["entities"]["placements"][0]
    assert placement["folderUuid"] is None
    # The correction is delivered by incremental pull as well.
    pulled = pull(client, tokens["accessToken"], since=2).get_json()
    assert pulled["placements"][0]["folderUuid"] is None


def test_history_tombstone_can_be_reactivated(client):
    tokens = _alice(client)
    push(
        client,
        tokens["accessToken"],
        [
            change(
                "history",
                HISTORY_A,
                wall=1000,
                fields={"deviceKey": "dev-a", "rawName": "1号机", "deviceType": "shower"},
            )
        ],
    )
    push(client, tokens["accessToken"], [change("history", HISTORY_A, wall=2000, deleted=True)])
    response = push(
        client,
        tokens["accessToken"],
        [
            change(
                "history",
                HISTORY_A,
                wall=3000,
                deleted=False,
                fields={"lastSeenAt": 1_700_000_123_000},
            )
        ],
    )
    assert response.get_json()["results"][0]["applied"] is True
    entry = pull(client, tokens["accessToken"]).get_json()["history"][0]
    assert entry["deleted"] is False
    assert entry["lastSeenAt"] == 1_700_000_123_000


def test_history_reactivation_with_older_hlc_is_ignored(client):
    tokens = _alice(client)
    push(
        client,
        tokens["accessToken"],
        [
            change(
                "history",
                HISTORY_A,
                wall=1000,
                fields={"deviceKey": "dev-a", "rawName": "1号机", "deviceType": "water"},
            )
        ],
    )
    push(client, tokens["accessToken"], [change("history", HISTORY_A, wall=2000, deleted=True)])
    response = push(
        client,
        tokens["accessToken"],
        [change("history", HISTORY_A, wall=900, deleted=False, fields={"rawName": "other"})],
    )
    assert response.get_json()["results"][0]["applied"] is False
    assert pull(client, tokens["accessToken"]).get_json()["history"][0]["deleted"] is True


def test_note_can_be_cleared_with_null(client):
    tokens = _alice(client)
    push(
        client,
        tokens["accessToken"],
        [
            change(
                "placement",
                PLACEMENT_A,
                wall=1000,
                fields={"deviceKey": "dev-a", "rawName": "1号机", "note": "楼下"},
            )
        ],
    )
    response = push(
        client, tokens["accessToken"], [change("placement", PLACEMENT_A, wall=2000, fields={"note": None})]
    )
    assert response.get_json()["results"][0]["applied"] is True
    assert pull(client, tokens["accessToken"]).get_json()["placements"][0]["note"] is None


def test_uuid_is_normalised_to_lowercase(client):
    tokens = _alice(client)
    upper = "AAAAAAAA-AAAA-4AAA-8AAA-AAAAAAAAAAAA"
    response = push(client, tokens["accessToken"], [change("folder", upper, fields={"name": "A"})])
    assert response.status_code == 200
    pulled = pull(client, tokens["accessToken"]).get_json()["folders"][0]
    assert pulled["uuid"] == FOLDER_A


def test_change_limit_is_enforced(client, settings):
    tokens = _alice(client)
    changes = [
        change("folder", str(uuid.uuid4()), fields={"name": f"F{index}"})
        for index in range(settings.sync_max_changes + 1)
    ]
    response = push(client, tokens["accessToken"], changes)
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "validation_failed"


def test_name_length_is_enforced(client):
    tokens = _alice(client)
    response = push(
        client, tokens["accessToken"], [change("folder", FOLDER_A, fields={"name": "x" * 81})]
    )
    assert response.status_code == 422
    assert response.get_json()["error"]["details"]["field"] == "name"


def test_invalid_uuid_is_rejected(client):
    tokens = _alice(client)
    response = push(
        client, tokens["accessToken"], [change("folder", "not-a-uuid", fields={"name": "A"})]
    )
    assert response.status_code == 422


def test_unknown_field_is_rejected(client):
    tokens = _alice(client)
    response = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, fields={"name": "A", "bogus": 1})],
    )
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "unknown_field"


def test_unknown_entity_is_rejected(client):
    tokens = _alice(client)
    response = push(
        client, tokens["accessToken"], [change("order", FOLDER_A, fields={"name": "A"})]
    )
    assert response.status_code == 422


def test_tombstone_with_fields_is_rejected(client):
    tokens = _alice(client)
    response = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, deleted=True, fields={"name": "A"})],
    )
    assert response.status_code == 422
    assert response.get_json()["error"]["code"] == "deleted_with_fields"


def test_invalid_hlc_is_rejected(client):
    tokens = _alice(client)
    response = push(
        client,
        tokens["accessToken"],
        [
            {
                "entity": "folder",
                "uuid": FOLDER_A,
                "hlc": {"wall": "soon", "counter": 0, "deviceId": "dev-a"},
                "fields": {"name": "A"},
            }
        ],
    )
    assert response.status_code == 422


def test_payload_size_is_enforced(client):
    tokens = _alice(client)
    response = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, fields={"name": "x" * 300_000})],
    )
    assert response.status_code == 413
    assert response.get_json()["error"]["code"] == "payload_too_large"


def test_push_requires_authentication(client):
    response = client.post("/api/v1/sync/push", json={"deviceId": "dev-a", "changes": []})
    assert response.status_code == 401
    response = client.get("/api/v1/sync/pull")
    assert response.status_code == 401


def test_cross_account_uuid_partition(client):
    alice = exchange(client, device_key="dev-alice")
    bob = exchange(client, proof=PROOF_BOB, device_key="dev-bob")
    push(client, alice["accessToken"], [change("folder", FOLDER_A, fields={"name": "Alice"})])
    push(
        client,
        bob["accessToken"],
        [change("folder", FOLDER_A, device="dev-bob", fields={"name": "Bob"})],
    )
    alice_pull = pull(client, alice["accessToken"]).get_json()
    bob_pull = pull(client, bob["accessToken"]).get_json()
    assert [folder["name"] for folder in alice_pull["folders"]] == ["Alice"]
    assert [folder["name"] for folder in bob_pull["folders"]] == ["Bob"]
    assert alice_pull["serverRevision"] == 1
    assert bob_pull["serverRevision"] == 1


def test_pull_pagination_loop(client):
    tokens = _alice(client)
    uuids = [str(uuid.uuid4()) for _ in range(5)]
    push(
        client,
        tokens["accessToken"],
        [change("folder", value, wall=1000 + index, fields={"name": f"F{index}"}) for index, value in enumerate(uuids)],
    )
    seen: list[str] = []
    cursor = 0
    pages = 0
    while True:
        page = pull(client, tokens["accessToken"], since=cursor, limit=2).get_json()
        pages += 1
        seen.extend(folder["uuid"] for folder in page["folders"])
        cursor = page["nextCursor"]
        if not page["hasMore"]:
            break
        assert pages < 10
    assert pages == 3
    assert len(seen) == 5
    assert set(seen) == set(uuids)


def test_pull_entity_filter(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, fields={"name": "A"})])
    push(
        client,
        tokens["accessToken"],
        [
            change(
                "placement",
                PLACEMENT_A,
                fields={"deviceKey": "dev-a", "rawName": "1号机", "folderUuid": FOLDER_A},
            )
        ],
    )
    page = pull(client, tokens["accessToken"], entity="folder").get_json()
    assert len(page["folders"]) == 1
    assert page["placements"] == []


def test_pull_rejects_bad_parameters(client):
    tokens = _alice(client)
    response = client.get("/api/v1/sync/pull?since=-1", headers=bearer(tokens["accessToken"]))
    assert response.status_code == 422
    response = client.get("/api/v1/sync/pull?limit=0", headers=bearer(tokens["accessToken"]))
    assert response.status_code == 422
    response = client.get("/api/v1/sync/pull?entity=orders", headers=bearer(tokens["accessToken"]))
    assert response.status_code == 422


def test_pull_since_returns_only_newer_rows(client):
    tokens = _alice(client)
    push(client, tokens["accessToken"], [change("folder", FOLDER_A, fields={"name": "A"})])
    first = pull(client, tokens["accessToken"]).get_json()
    cursor = first["nextCursor"]
    push(client, tokens["accessToken"], [change("folder", FOLDER_B, fields={"name": "B"})])
    page = pull(client, tokens["accessToken"], since=cursor).get_json()
    assert [folder["uuid"] for folder in page["folders"]] == [FOLDER_B]
    assert page["serverRevision"] > cursor


def test_created_tombstone_is_stored(client):
    tokens = _alice(client)
    response = push(
        client, tokens["accessToken"], [change("folder", FOLDER_B, deleted=True)]
    ).get_json()
    assert response["results"][0]["applied"] is True
    folder = pull(client, tokens["accessToken"]).get_json()["folders"][0]
    assert folder["deleted"] is True


def test_push_body_must_be_object(client):
    tokens = _alice(client)
    response = client.post(
        "/api/v1/sync/push",
        data=json.dumps(["nope"]),
        headers={**bearer(tokens["accessToken"]), "Content-Type": "application/json"},
    )
    assert response.status_code == 422


def test_batch_is_atomic_on_validation_failure(client):
    tokens = _alice(client)
    response = push(
        client,
        tokens["accessToken"],
        [
            change("folder", FOLDER_A, fields={"name": "valid"}),
            change("folder", FOLDER_B, fields={"name": "x" * 81}),
        ],
    )
    assert response.status_code == 422
    page = pull(client, tokens["accessToken"]).get_json()
    assert page["folders"] == []
    assert page["serverRevision"] == 0


def test_far_future_hlc_is_rejected(client, settings, frozen_clock):
    tokens = _alice(client)
    now_ms = frozen_clock["now"] * 1000
    wall = now_ms + settings.hlc_max_future_ms + 1
    response = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, wall=wall, fields={"name": "future"})],
    )
    assert response.status_code == 422
    error = response.get_json()["error"]
    assert error["code"] == "clock_skew"
    assert error["details"]["serverTimeMs"] == now_ms
    assert error["details"]["maxFutureOffsetMs"] == settings.hlc_max_future_ms
    page = pull(client, tokens["accessToken"]).get_json()
    assert page["folders"] == []
    assert page["serverRevision"] == 0


def test_hlc_at_future_limit_is_accepted(client, settings, frozen_clock):
    tokens = _alice(client)
    now_ms = frozen_clock["now"] * 1000
    wall = now_ms + settings.hlc_max_future_ms
    response = push(
        client,
        tokens["accessToken"],
        [change("folder", FOLDER_A, wall=wall, fields={"name": "edge"})],
    )
    assert response.status_code == 200
    assert response.get_json()["results"][0]["applied"] is True


def test_hlc_future_limit_is_configurable(migrated, frozen_clock):
    settings = replace(migrated, hlc_max_future_ms=1000)
    application = create_app(settings, verifier=StaticUpstreamVerifier(PROOFS))
    try:
        client = application.test_client()
        tokens = _alice(client)
        now_ms = frozen_clock["now"] * 1000
        rejected = push(
            client,
            tokens["accessToken"],
            [change("folder", FOLDER_A, wall=now_ms + 1001, fields={"name": "too-far"})],
        )
        assert rejected.status_code == 422
        assert rejected.get_json()["error"]["code"] == "clock_skew"
        accepted = push(
            client,
            tokens["accessToken"],
            [change("folder", FOLDER_A, wall=now_ms + 1000, fields={"name": "edge"})],
        )
        assert accepted.status_code == 200
        assert accepted.get_json()["results"][0]["applied"] is True
    finally:
        application.extensions["pangguai_db"].dispose()
