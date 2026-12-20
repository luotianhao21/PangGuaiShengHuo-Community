"""Independent probe: does verify_deployment.sh actually exercise the update API?

Runs the real Flask app in-process against a throwaway SQLite file under
.work/code-auditor/, then compares the two query-string spellings.
"""
from __future__ import annotations

import json
import os
import sys
import tempfile

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
SERVER = os.path.join(REPO, "server")
sys.path.insert(0, SERVER)

workdir = tempfile.mkdtemp(prefix="pgprobe-", dir=os.path.join(REPO, ".work", "code-auditor"))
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
from pangguai_server.upstream import DisabledUpstreamVerifier  # noqa: E402

app = create_app(Settings.from_env(), verifier=DisabledUpstreamVerifier())
client = app.test_client()

cases = [
    ("verify_deployment.sh spelling (versionCode)", "/api/v1/app/update?platform=android&channel=stable&versionCode=0"),
    ("contract spelling (version_code)", "/api/v1/app/update?platform=android&channel=stable&version_code=0"),
]

print(json.dumps({"openapi_param_name": "version_code"}, ensure_ascii=False))
for label, url in cases:
    r = client.get(url)
    body = r.get_json(silent=True)
    print(
        json.dumps(
            {
                "case": label,
                "url": url,
                "status": r.status_code,
                "error_code": (body or {}).get("error", {}).get("code"),
                "has_latest_key": "latest" in (body or {}),
            },
            ensure_ascii=False,
        )
    )

# Second probe: healthz verbose default vs documented schema
r = client.get("/api/v1/healthz")
plain = sorted((r.get_json() or {}).keys())
r2 = client.get("/api/v1/healthz?verbose=1")
verbose = sorted((r2.get_json() or {}).keys())
print(json.dumps({"healthz_plain_keys": plain, "healthz_verbose_keys": verbose}, ensure_ascii=False))
