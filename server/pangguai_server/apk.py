"""APK container validation (ZIP structure + binary manifest).

The service never executes or signs an APK. It proves that the uploaded bytes
really are an Android package whose manifest declares the package name and
version the operator wants to publish.
"""

from __future__ import annotations

import re
import struct
import zipfile
from dataclasses import dataclass
from pathlib import Path

from .axml import AxmlError, parse_manifest

MAX_ENTRIES = 20_000
MAX_TOTAL_UNCOMPRESSED = 4 * 1024 * 1024 * 1024
MAX_ENTRY_UNCOMPRESSED = 512 * 1024 * 1024
MAX_MANIFEST_BYTES = 16 * 1024 * 1024
MAX_COMPRESSION_RATIO = 1000
DRIVE_RE = re.compile(r"^[A-Za-z]:")


class ApkError(ValueError):
    """Raised when the uploaded bytes are not a publishable APK."""


@dataclass(frozen=True)
class ApkInfo:
    package: str
    version_code: int
    version_name: str | None
    entry_count: int
    size_bytes: int


def _validate_entries(infos: list[zipfile.ZipInfo]) -> None:
    if not infos:
        raise ApkError("APK archive is empty")
    if len(infos) > MAX_ENTRIES:
        raise ApkError("APK archive contains too many entries")
    total = 0
    names: set[str] = set()
    for info in infos:
        name = info.filename.replace("\\", "/")
        if name in names:
            raise ApkError(f"duplicate archive entry: {name}")
        names.add(name)
        if name.startswith("/") or DRIVE_RE.match(name) or ".." in name.split("/"):
            raise ApkError("archive entry escapes the package root")
        if info.flag_bits & 0x1:
            raise ApkError("encrypted archive entries are not accepted")
        if info.file_size > MAX_ENTRY_UNCOMPRESSED:
            raise ApkError("archive entry is too large")
        total += info.file_size
        if total > MAX_TOTAL_UNCOMPRESSED:
            raise ApkError("APK archive expands beyond the accepted size")
        if info.compress_size > 0 and info.file_size > 1024 * 1024:
            if info.file_size / info.compress_size > MAX_COMPRESSION_RATIO:
                raise ApkError("archive entry has an implausible compression ratio")
        if info.filename == "AndroidManifest.xml" and info.compress_type not in (
            zipfile.ZIP_STORED,
            zipfile.ZIP_DEFLATED,
        ):
            raise ApkError("AndroidManifest.xml uses an unsupported compression method")


def inspect_apk(path: str | Path, *, size_bytes: int | None = None) -> ApkInfo:
    file_path = Path(path)
    if not file_path.is_file():
        raise ApkError("uploaded file does not exist")
    if not zipfile.is_zipfile(file_path):
        raise ApkError("uploaded file is not a ZIP/APK archive")

    try:
        with zipfile.ZipFile(file_path) as archive:
            infos = archive.infolist()
            _validate_entries(infos)
            manifests = [info for info in infos if info.filename == "AndroidManifest.xml"]
            if len(manifests) != 1:
                raise ApkError("APK must contain exactly one root AndroidManifest.xml")
            manifest = manifests[0]
            if manifest.file_size <= 0 or manifest.file_size > MAX_MANIFEST_BYTES:
                raise ApkError("AndroidManifest.xml has an invalid size")
            with archive.open(manifest) as handle:
                data = handle.read(MAX_MANIFEST_BYTES + 1)
            if len(data) > MAX_MANIFEST_BYTES:
                raise ApkError("AndroidManifest.xml is too large")
    except zipfile.BadZipFile as exc:
        raise ApkError("APK archive is corrupt") from exc
    except (RuntimeError, OSError) as exc:
        raise ApkError("APK archive could not be read") from exc

    try:
        info = parse_manifest(data)
    except AxmlError as exc:
        raise ApkError(f"AndroidManifest.xml is not a valid binary manifest: {exc}") from exc
    except (ValueError, IndexError, struct.error) as exc:  # pragma: no cover - defensive
        raise ApkError("AndroidManifest.xml could not be parsed") from exc

    return ApkInfo(
        package=info.package,
        version_code=info.version_code,
        version_name=info.version_name,
        entry_count=len(infos),
        size_bytes=size_bytes if size_bytes is not None else file_path.stat().st_size,
    )
