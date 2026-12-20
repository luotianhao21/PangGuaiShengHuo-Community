"""Final-round probes: (1) healthz must be 503 without schema, (2) HLC future skew must be rejected.

Runs the real app in-process on a throwaway DB under .work/code-auditor/.
Labels are ASCII on purpose: this file must survive any console codepage.
"""
from __future__ import annotations

import json
import os
import sys
import tempfile
import time

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
sys.path.insert(0, os.path.join(REPO, "server"))

workroot = os.path.join(REPO, ".work", "code-auditor")
os.makedirs(workroot, exist_ok=True)
workdir = tempfile.mkdtemp(prefix="finalprobe-", dir=workroot)
os.environ.update(
    {
        "PANGGUAI_ENV": "testing",
        "PANGGUAI_DATA_DIR": os.path.join(workdir, "data"),
        "PANGGUAI_RELEASES_DIR": os.path.join(workdir, "releases"),
        "PANGGUAI_UPSTREAM_MODE": "disabled",
    }
)

from pangguai_server.app import create_app  # noqa: E402
from pangguai_server.config import Settings  # noqa: E402
from pangguai_server.upstream import StaticUpstreamVerifier  # noqa: E402

PROOF = "proof-final-check-0001"
verifier = StaticUpstreamVerifier({PROOF: ("uid-final", "final-user")})
app = create_app(Settings.from_env(), verifier=verifier)
client = app.test_client()

out = {}

h = client.get("/api/v1/healthz")
body = h.get_json() or {}
out["healthz_without_schema"] = {
    "status_code": h.status_code,
    "status": body.get("status"),
    "database": body.get("database"),
    "schema": body.get("schema"),
}
u = client.get("/api/v1/app/update?version_code=0")
out["app_update_without_schema"] = {
    "status_code": u.status_code,
    "error": (u.get_json() or {}).get("error", {}).get("code"),
}

from pangguai_server import migrate  # noqa: E402

migrate.upgrade(app.extensions["pangguai_runtime"].settings.database_url)
h2 = client.get("/api/v1/healthz")
b2 = h2.get_json() or {}
out["healthz_after_migrate"] = {
    "status_code": h2.status_code,
    "status": b2.get("status"),
    "database": b2.get("database"),
    "schema": b2.get("schema"),
}

auth = client.post(
    "/api/v1/auth/exchange",
    json={"proof": PROOF, "proofType": "access_token", "device": {"deviceKey": "android-final"}},
)
out["auth_exchange"] = {"status_code": auth.status_code}
token = (auth.get_json() or {}).get("accessToken")
headers = {"Authorization": "Bearer " + str(token)}

now_ms = int(time.time() * 1000)
uid = "3f7a2c14-9b21-4d3e-8a55-0c1d2e3f4a5b"


def push(wall_ms, label):
    payload = {
        "deviceId": "android-final",
        "changes": [
            {
                "entity": "folder",
                "uuid": uid,
                "hlc": {"wall": wall_ms, "counter": 0, "deviceId": "android-final"},
                "fields": {"name": label},
            }
        ],
    }
    r = client.post("/api/v1/sync/push", json=payload, headers=headers)
    body = r.get_json() or {}
    err = body.get("error") or {}
    applied = None
    if isinstance(body.get("results"), list) and body["results"]:
        applied = body["results"][0].get("applied")
    return {
        "status_code": r.status_code,
        "error_code": err.get("code"),
        "details": err.get("details"),
        "applied": applied,
    }


out["push_now"] = push(now_ms, "now")
out["push_plus_23h"] = push(now_ms + 23 * 3600 * 1000, "plus23h")
out["push_plus_25h"] = push(now_ms + 25 * 3600 * 1000, "plus25h")
out["push_year_2100"] = push(4102444800000, "year2100")

print(json.dumps(out, ensure_ascii=False, indent=2))
