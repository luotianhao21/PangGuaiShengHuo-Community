"""Operator CLI: admin hash, publish/list/yank/restore/verify, failure modes."""

from __future__ import annotations

import hashlib
import json

import pytest

from pangguai_server import cli
from support import build_apk


@pytest.fixture()
def cli_env(settings, migrated, monkeypatch):
    env = {
        "PANGGUAI_ENV": settings.env,
        "PANGGUAI_DATA_DIR": str(settings.data_dir),
        "PANGGUAI_RELEASES_DIR": str(settings.releases_dir),
        "PANGGUAI_UPSTREAM_MODE": "disabled",
        "PANGGUAI_ADMIN_TOKEN_SHA256": settings.admin_token_hashes[0],
        "PANGGUAI_LOG_LEVEL": "ERROR",
    }
    for key, value in env.items():
        monkeypatch.setenv(key, value)
    return settings


def test_admin_hash_output(capsys):
    assert cli.main(["admin-hash", "secret-token"]) == 0
    output = capsys.readouterr().out.strip()
    expected = hashlib.sha256(b"secret-token").hexdigest()
    assert output == f"PANGGUAI_ADMIN_TOKEN_SHA256={expected}"


def test_admin_hash_json(capsys):
    assert cli.main(["admin-hash", "secret-token", "--json"]) == 0
    payload = json.loads(capsys.readouterr().out)
    assert payload == {"sha256": hashlib.sha256(b"secret-token").hexdigest()}


def test_cli_publish_list_yank_restore_verify(cli_env, tmp_path, capsys):
    apk = build_apk(tmp_path / "cli-1.apk", version_code=1, version_name="1.0.0")
    assert cli.main(["releases", "publish", "--file", str(apk), "--notes", "first"]) == 0
    published = capsys.readouterr().out
    assert "id=1" in published
    assert "version=1.0.0(1)" in published
    assert "active" in published

    assert cli.main(["releases", "list", "--json"]) == 0
    listing = json.loads(capsys.readouterr().out)
    assert len(listing) == 1
    assert listing[0]["versionName"] == "1.0.0"
    assert listing[0]["notes"] == "first"

    assert cli.main(["releases", "yank", "--id", "1", "--reason", "bad"]) == 0
    assert "yanked" in capsys.readouterr().out
    assert cli.main(["releases", "restore", "--id", "1"]) == 0
    assert "active" in capsys.readouterr().out
    assert cli.main(["releases", "verify", "--id", "1"]) == 0
    assert "verified" in capsys.readouterr().out


def test_cli_publish_missing_file(cli_env, tmp_path, capsys):
    assert cli.main(["releases", "publish", "--file", str(tmp_path / "absent.apk")]) == 2
    assert "file not found" in capsys.readouterr().err


def test_cli_requires_schema(settings, monkeypatch, capsys, tmp_path):
    # A data dir without migrations: the CLI must point at `db upgrade`.
    env = {
        "PANGGUAI_ENV": "testing",
        "PANGGUAI_DATA_DIR": str(tmp_path / "empty-data"),
        "PANGGUAI_RELEASES_DIR": str(tmp_path / "empty-releases"),
        "PANGGUAI_UPSTREAM_MODE": "disabled",
        "PANGGUAI_LOG_LEVEL": "ERROR",
    }
    for key, value in env.items():
        monkeypatch.setenv(key, value)
    assert cli.main(["releases", "list"]) == 2
    assert "db upgrade" in capsys.readouterr().err


def test_cli_publish_rejects_bad_apk(cli_env, tmp_path, capsys):
    bad = tmp_path / "bad.apk"
    bad.write_bytes(b"not an apk")
    assert cli.main(["releases", "publish", "--file", str(bad)]) == 1
    assert "invalid_apk" in capsys.readouterr().err


def test_cli_version_not_increasing(cli_env, tmp_path, capsys):
    first = build_apk(tmp_path / "a.apk", version_code=5, version_name="5.0.0")
    second = build_apk(tmp_path / "b.apk", version_code=5, version_name="5.0.1")
    assert cli.main(["releases", "publish", "--file", str(first)]) == 0
    capsys.readouterr()
    assert cli.main(["releases", "publish", "--file", str(second)]) == 1
    assert "version_code_not_increasing" in capsys.readouterr().err


def test_cli_db_upgrade(cli_env, tmp_path, capsys):
    # Already migrated by the fixture; running it again must be a no-op success.
    assert cli.main(["db", "upgrade"]) == 0
    assert "database upgraded" in capsys.readouterr().out
