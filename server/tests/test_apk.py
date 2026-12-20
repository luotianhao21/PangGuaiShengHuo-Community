"""Binary manifest reader and APK container validation."""

from __future__ import annotations

import os
import warnings
import zipfile
from pathlib import Path

import pytest

from pangguai_server.apk import ApkError, inspect_apk
from pangguai_server.axml import AxmlError, parse_manifest
from support import COMMUNITY_PACKAGE, build_apk, build_manifest


def test_manifest_roundtrip():
    data = build_manifest(package=COMMUNITY_PACKAGE, version_code=42, version_name="2.3.4")
    parsed = parse_manifest(data)
    assert parsed.package == COMMUNITY_PACKAGE
    assert parsed.version_code == 42
    assert parsed.version_name == "2.3.4"


def test_manifest_rejects_garbage():
    with pytest.raises(AxmlError):
        parse_manifest(b"not xml at all")
    with pytest.raises(AxmlError):
        parse_manifest(build_manifest()[:40])


def test_inspect_apk_reads_real_container(tmp_path: Path):
    path = build_apk(tmp_path / "app.apk", version_code=7, version_name="1.2.3")
    info = inspect_apk(path)
    assert info.package == COMMUNITY_PACKAGE
    assert info.version_code == 7
    assert info.version_name == "1.2.3"
    assert info.entry_count == 3
    assert info.size_bytes == path.stat().st_size


def test_inspect_apk_rejects_non_zip(tmp_path: Path):
    path = tmp_path / "not.apk"
    path.write_bytes(b"this is not a zip")
    with pytest.raises(ApkError):
        inspect_apk(path)


def test_inspect_apk_requires_manifest(tmp_path: Path):
    path = tmp_path / "empty.apk"
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("classes.dex", b"dex")
    with pytest.raises(ApkError):
        inspect_apk(path)


def test_inspect_apk_rejects_corrupt_manifest(tmp_path: Path):
    path = build_apk(tmp_path / "bad.apk", manifest=b"<xml/>")
    with pytest.raises(ApkError):
        inspect_apk(path)


def test_inspect_apk_rejects_traversal_entry(tmp_path: Path):
    path = build_apk(tmp_path / "trav.apk")
    with zipfile.ZipFile(path, "a") as archive:
        archive.writestr("../escape.txt", b"x")
    with pytest.raises(ApkError):
        inspect_apk(path)


def test_inspect_apk_rejects_duplicate_entries(tmp_path: Path):
    path = build_apk(tmp_path / "dup.apk")
    with warnings.catch_warnings():
        warnings.simplefilter("ignore", UserWarning)
        with zipfile.ZipFile(path, "a") as archive:
            archive.writestr("classes.dex", b"dex-again")
    with pytest.raises(ApkError):
        inspect_apk(path)


@pytest.mark.skipif(
    not os.environ.get("PANGGUAI_REAL_APK"),
    reason="set PANGGUAI_REAL_APK to validate the reader against a real APK",
)
def test_inspect_real_apk():
    path = Path(os.environ["PANGGUAI_REAL_APK"])
    assert path.is_file()
    info = inspect_apk(path)
    assert info.package
    assert info.version_code > 0
