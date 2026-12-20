"""Contract tests: OpenAPI ↔ Flask routes ↔ shared executable examples."""

from __future__ import annotations

import json
import re
from pathlib import Path

import pytest
import yaml

from support import PROOF_EXAMPLE, bearer

REPO_ROOT = Path(__file__).resolve().parents[2]
CONTRACT_DIR = REPO_ROOT / "docs" / "contracts"
EXAMPLES_PATH = Path(__file__).resolve().parent / "fixtures" / "api-examples.json"


@pytest.fixture(scope="module")
def examples() -> dict:
    return json.loads(EXAMPLES_PATH.read_text(encoding="utf-8"))


@pytest.fixture(scope="module")
def openapi() -> dict:
    return yaml.safe_load((CONTRACT_DIR / "openapi.yaml").read_text(encoding="utf-8"))


def test_contract_files_exist():
    assert (CONTRACT_DIR / "openapi.yaml").is_file()
    assert (CONTRACT_DIR / "sync.md").is_file()
    text = (CONTRACT_DIR / "sync.md").read_text(encoding="utf-8")
    for phrase in ("字段级 LWW", "HLC", "nextCursor", "folder_missing", "clock_skew", "刷新令牌"):
        assert phrase in text


def test_openapi_is_valid(openapi):
    validator = pytest.importorskip("openapi_spec_validator")
    validator.validate(openapi)


def _normalised_path(rule: str) -> str:
    return re.sub(r"<[^>]+>", "{param}", rule)


def test_openapi_paths_match_flask_routes(app, openapi):
    actual_paths = {
        _normalised_path(rule.rule)
        for rule in app.url_map.iter_rules()
        if rule.rule.startswith("/api/v1")
    }
    documented = {re.sub(r"\{[^}]+\}", "{param}", path) for path in openapi["paths"]}
    assert documented == actual_paths


def test_openapi_documents_each_method(app, openapi):
    actual = {
        (_normalised_path(rule.rule), method.lower())
        for rule in app.url_map.iter_rules()
        for method in rule.methods
        if method.lower() in {"get", "post", "put", "patch", "delete", "head"}
    }
    for path, operations in openapi["paths"].items():
        normalised = re.sub(r"\{[^}]+\}", "{param}", path)
        for method, operation in operations.items():
            if method not in {"get", "post", "put", "patch", "delete", "head"}:
                continue
            assert (normalised, method) in actual, f"{method.upper()} {path} is documented but missing"
            assert operation.get("operationId"), f"{method.upper()} {path} lacks operationId"


def test_example_auth_exchange_is_accepted(client, examples):
    payload = examples["authExchange"]
    response = client.post("/api/v1/auth/exchange", json=payload["request"])
    assert response.status_code == 200, response.get_json()
    body = response.get_json()
    assert set(payload["response"]) <= set(body)
    assert set(payload["response"]["user"]) <= set(body["user"])
    assert set(payload["response"]["device"]) <= set(body["device"])
    assert body["user"]["upstream"]["uid"] == "uid-example"


def test_example_sync_push_is_accepted(client, examples):
    auth = client.post(
        "/api/v1/auth/exchange",
        json=examples["authExchange"]["request"],
    ).get_json()
    request = examples["syncPush"]["request"]
    response = client.post(
        "/api/v1/sync/push", json=request, headers=bearer(auth["accessToken"])
    )
    assert response.status_code == 200, response.get_json()
    body = response.get_json()
    assert set(examples["syncPush"]["response"]) <= set(body)
    assert [result["applied"] for result in body["results"]] == [True, True, True]
    assert body["normalized"] == []
    assert set(examples["syncPush"]["response"]["entities"]) <= set(body["entities"])

    pulled = client.get(
        examples["syncPull"]["path"], headers=bearer(auth["accessToken"])
    )
    assert pulled.status_code == 200
    page = pulled.get_json()
    assert set(examples["syncPull"]["response"]) <= set(page)
    assert len(page["folders"]) == 1
    assert len(page["placements"]) == 1
    assert len(page["history"]) == 1


def test_example_error_shapes_match(examples):
    for case in examples["errors"].values():
        assert set(case) == {"error", "requestId"}
        assert {"code", "message"} <= set(case["error"])


def test_example_update_requires_published_release(client, examples):
    # Without a release the contract shape still holds, with latest = null.
    response = client.get(examples["appUpdate"]["path"])
    assert response.status_code == 200
    body = response.get_json()
    assert set(examples["appUpdate"]["response"]) <= set(body)
    assert body["updateAvailable"] is False
    assert body["latest"] is None


def test_proof_constant_used_by_examples_is_registered():
    assert PROOF_EXAMPLE.startswith("proof-")


def test_health_contract_and_verbose_config_condition(client, openapi):
    health = openapi["components"]["schemas"]["HealthResponse"]
    assert "config" not in health["required"]
    assert health["properties"]["config"]["x-presence"] == "only when verbose=1"
    assert "schema" in health["required"]
    assert {"ok", "degraded"} <= set(health["properties"]["status"]["enum"])

    normal = client.get("/api/v1/healthz")
    assert normal.status_code == 200
    assert "config" not in normal.get_json()
    verbose = client.get("/api/v1/healthz?verbose=1")
    assert verbose.status_code == 200
    assert "config" in verbose.get_json()
