"""Test helpers: API calls, HLC/UUID constants and a synthetic APK builder.

The APK builder encodes a real Android binary XML manifest (string pool,
resource map, start/end elements) so the production AXML reader is exercised
without shipping any third-party APK in the repository.
"""

from __future__ import annotations

import hashlib
import struct
import zipfile
from pathlib import Path

ADMIN_TOKEN = "admin-token-for-tests-0123456789"
PROOF_ALICE = "proof-alice-0001"
PROOF_BOB = "proof-bob-0001"
PROOF_EXAMPLE = "proof-example-0001"

PROOFS = {
    PROOF_ALICE: ("uid-alice", "小明"),
    PROOF_BOB: ("uid-bob", "小红"),
    PROOF_EXAMPLE: ("uid-example", "示例用户"),
}

COMMUNITY_PACKAGE = "io.github.luotianhao21.pangguai.community"

FOLDER_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
FOLDER_B = "bbbbbbbb-bbbb-4bbb-9bbb-bbbbbbbbbbbb"
PLACEMENT_A = "cccccccc-cccc-4ccc-8ccc-cccccccccccc"
PLACEMENT_B = "dddddddd-dddd-4ddd-8ddd-dddddddddddd"
HISTORY_A = "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee"
HISTORY_B = "ffffffff-ffff-4fff-8fff-ffffffffffff"


# ---------------------------------------------------------------------------
# AXML manifest encoder
# ---------------------------------------------------------------------------
def _u16(value: int) -> bytes:
    return struct.pack("<H", value)


def _u32(value: int) -> bytes:
    return struct.pack("<I", value)


def _string_pool(strings: list[str]) -> bytes:
    offsets: list[int] = []
    data = bytearray()
    for value in strings:
        offsets.append(len(data))
        encoded = value.encode("utf-16-le")
        data += _u16(len(value)) + encoded + b"\x00\x00"
    header_size = 28
    strings_start = header_size + 4 * len(strings)
    size = strings_start + len(data)
    chunk = bytearray()
    chunk += _u16(0x0001) + _u16(header_size) + _u32(size)
    chunk += _u32(len(strings)) + _u32(0) + _u32(0)
    chunk += _u32(strings_start) + _u32(0)
    for offset in offsets:
        chunk += _u32(offset)
    chunk += data
    return bytes(chunk)


def _resource_map(ids: list[int]) -> bytes:
    size = 8 + 4 * len(ids)
    return _u16(0x0180) + _u16(8) + _u32(size) + b"".join(_u32(value) for value in ids)


def _start_element(name_index: int, attributes: list[tuple[int, int, int, int]]) -> bytes:
    count = len(attributes)
    size = 36 + 20 * count
    chunk = bytearray()
    chunk += _u16(0x0102) + _u16(16) + _u32(size)
    chunk += _u32(1) + _u32(0xFFFFFFFF)  # line number, comment
    chunk += _u32(0xFFFFFFFF)  # namespace
    chunk += _u32(name_index)
    chunk += _u16(20) + _u16(20) + _u16(count) + _u16(0) + _u16(0) + _u16(0)
    for namespace, name, data_type, data in attributes:
        chunk += _u32(namespace) + _u32(name) + _u32(0xFFFFFFFF)
        chunk += _u16(8) + bytes([0, data_type]) + _u32(data)
    assert len(chunk) == size
    return bytes(chunk)


def _end_element(name_index: int) -> bytes:
    return (
        _u16(0x0103)
        + _u16(16)
        + _u32(24)
        + _u32(1)
        + _u32(0xFFFFFFFF)
        + _u32(0xFFFFFFFF)
        + _u32(name_index)
    )


def build_manifest(
    package: str = COMMUNITY_PACKAGE,
    version_code: int = 1,
    version_name: str = "1.0.0",
) -> bytes:
    strings = [
        "versionCode",
        "versionName",
        "package",
        "android",
        "manifest",
        package,
        version_name,
    ]
    resource_ids = [0x0101021B, 0x0101021C, 0, 0, 0, 0, 0]
    index = {value: position for position, value in enumerate(strings)}
    attributes = [
        (index["android"], index["versionCode"], 0x10, version_code),
        (index["android"], index["versionName"], 0x03, index[version_name]),
        (0xFFFFFFFF, index["package"], 0x03, index[package]),
    ]
    start = _start_element(index["manifest"], attributes)
    end = _end_element(index["manifest"])
    pool = _string_pool(strings)
    resource_map = _resource_map(resource_ids)
    total = 8 + len(pool) + len(resource_map) + len(start) + len(end)
    return _u16(0x0003) + _u16(8) + _u32(total) + pool + resource_map + start + end


def build_apk(
    path: Path,
    *,
    package: str = COMMUNITY_PACKAGE,
    version_code: int = 1,
    version_name: str = "1.0.0",
    manifest: bytes | None = None,
    extra_entries: dict[str, bytes] | None = None,
    compression: int = zipfile.ZIP_DEFLATED,
) -> Path:
    manifest_bytes = manifest if manifest is not None else build_manifest(
        package=package, version_code=version_code, version_name=version_name
    )
    with zipfile.ZipFile(path, "w", compression) as archive:
        archive.writestr("AndroidManifest.xml", manifest_bytes)
        archive.writestr("classes.dex", b"dex\n035\x00" + b"\x00" * 120)
        archive.writestr("resources.arsc", b"\x02\x00\x0c\x00" + b"\x00" * 100)
        for name, data in (extra_entries or {}).items():
            archive.writestr(name, data)
    return path


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


# ---------------------------------------------------------------------------
# API helpers
# ---------------------------------------------------------------------------
def bearer(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def exchange(
    client,
    proof: str = PROOF_ALICE,
    device_key: str = "dev-alice",
    name: str = "Pixel 7",
    platform: str = "android",
):
    response = client.post(
        "/api/v1/auth/exchange",
        json={
            "proof": proof,
            "proofType": "access_token",
            "device": {"deviceKey": device_key, "name": name, "platform": platform},
        },
    )
    assert response.status_code == 200, response.get_json()
    return response.get_json()


def hlc(wall: int, counter: int = 0, device: str = "dev-alice") -> dict[str, object]:
    return {"wall": wall, "counter": counter, "deviceId": device}


def change(
    entity: str,
    entity_uuid: str,
    *,
    wall: int = 1000,
    counter: int = 0,
    device: str = "dev-alice",
    deleted: bool | None = None,
    fields: dict[str, object] | None = None,
) -> dict[str, object]:
    payload: dict[str, object] = {
        "entity": entity,
        "uuid": entity_uuid,
        "hlc": hlc(wall, counter, device),
    }
    if deleted is not None:
        payload["deleted"] = deleted
    if fields is not None:
        payload["fields"] = fields
    return payload


def push(client, token: str, changes: list[dict[str, object]], *, device_id: str = "dev-alice"):
    return client.post(
        "/api/v1/sync/push",
        json={"deviceId": device_id, "changes": changes},
        headers=bearer(token),
    )


def pull(client, token: str, *, since: int = 0, limit: int | None = None, entity: str | None = None):
    query = f"?since={since}"
    if limit is not None:
        query += f"&limit={limit}"
    if entity is not None:
        query += f"&entity={entity}"
    return client.get("/api/v1/sync/pull" + query, headers=bearer(token))


def admin_headers(token: str = ADMIN_TOKEN) -> dict[str, str]:
    return bearer(token)


def upload_release(
    client,
    apk_path: Path,
    *,
    platform: str = "android",
    channel: str = "stable",
    version_name: str | None = None,
    version_code: int | None = None,
    sha256: str | None = None,
    notes: str | None = None,
    token: str = ADMIN_TOKEN,
    upload_name: str | None = None,
):
    data: dict[str, object] = {
        "file": (apk_path.open("rb"), upload_name or apk_path.name),
        "platform": platform,
        "channel": channel,
    }
    if version_name is not None:
        data["version_name"] = version_name
    if version_code is not None:
        data["version_code"] = str(version_code)
    if sha256 is not None:
        data["sha256"] = sha256
    if notes is not None:
        data["notes"] = notes
    try:
        return client.post(
            "/api/v1/admin/releases",
            data=data,
            headers=admin_headers(token),
            content_type="multipart/form-data",
        )
    finally:
        data["file"][0].close()  # type: ignore[index]
