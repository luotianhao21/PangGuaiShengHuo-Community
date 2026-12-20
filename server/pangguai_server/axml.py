"""Minimal, defensive reader for Android binary XML (AXML).

Only what the update service needs: the ``<manifest>`` element's ``package``,
``android:versionCode`` and ``android:versionName``. No APK is executed and no
third-party library is required.

Wire format reference: ``ResXMLTree`` / ``ResStringPool`` in AOSP
(``frameworks/base/libs/androidfw``). Every offset is bounds checked; anything
inconsistent raises :class:`AxmlError` instead of returning partial data.
"""

from __future__ import annotations

import struct
from dataclasses import dataclass

RES_XML_TYPE = 0x0003
RES_STRING_POOL_TYPE = 0x0001
RES_XML_RESOURCE_MAP_TYPE = 0x0180
RES_XML_START_ELEMENT_TYPE = 0x0102

TYPE_STRING = 0x03
TYPE_INT_DEC = 0x10
TYPE_INT_HEX = 0x11

ANDROID_VERSION_CODE = 0x0101021B
ANDROID_VERSION_NAME = 0x0101021C

MAX_STRING_COUNT = 100_000
MAX_ATTRIBUTE_COUNT = 1_000


class AxmlError(ValueError):
    """The binary XML is malformed or not an Android manifest."""


@dataclass(frozen=True)
class ManifestInfo:
    package: str
    version_code: int
    version_name: str | None


def _u16(data: bytes | memoryview, offset: int) -> int:
    if offset + 2 > len(data):
        raise AxmlError("truncated uint16")
    return struct.unpack_from("<H", data, offset)[0]


def _u32(data: bytes | memoryview, offset: int) -> int:
    if offset + 4 > len(data):
        raise AxmlError("truncated uint32")
    return struct.unpack_from("<I", data, offset)[0]


def _read_len8(data: bytes | memoryview, offset: int) -> tuple[int, int]:
    if offset >= len(data):
        raise AxmlError("truncated string length")
    first = data[offset]
    offset += 1
    if first & 0x80:
        if offset >= len(data):
            raise AxmlError("truncated string length")
        return ((first & 0x7F) << 8) | data[offset], offset + 1
    return first, offset


def _read_len16(data: bytes | memoryview, offset: int) -> tuple[int, int]:
    if offset + 2 > len(data):
        raise AxmlError("truncated string length")
    first = struct.unpack_from("<H", data, offset)[0]
    offset += 2
    if first & 0x8000:
        if offset + 2 > len(data):
            raise AxmlError("truncated string length")
        second = struct.unpack_from("<H", data, offset)[0]
        return ((first & 0x7FFF) << 16) | second, offset + 2
    return first, offset


def _parse_string_pool(chunk: memoryview) -> list[str]:
    header_size = _u16(chunk, 2)
    size = _u32(chunk, 4)
    if header_size < 28 or size > len(chunk):
        raise AxmlError("invalid string pool header")
    string_count = _u32(chunk, 8)
    style_count = _u32(chunk, 12)
    flags = _u32(chunk, 16)
    strings_start = _u32(chunk, 20)
    if string_count > MAX_STRING_COUNT or style_count > MAX_STRING_COUNT:
        raise AxmlError("string pool is too large")
    offsets_start = header_size
    if offsets_start + 4 * string_count > len(chunk):
        raise AxmlError("string offset table is truncated")
    if string_count and strings_start >= len(chunk):
        raise AxmlError("string data is outside the chunk")
    utf8 = bool(flags & 0x100)
    strings: list[str] = []
    for index in range(string_count):
        offset = _u32(chunk, offsets_start + 4 * index)
        position = strings_start + offset
        if position >= len(chunk):
            raise AxmlError("string offset is outside the chunk")
        if utf8:
            length16, position = _read_len8(chunk, position)
            length8, position = _read_len8(chunk, position)
            if position + length8 > len(chunk):
                raise AxmlError("string payload is truncated")
            raw = bytes(chunk[position : position + length8])
            strings.append(raw.decode("utf-8", "replace"))
            _ = length16
        else:
            length16, position = _read_len16(chunk, position)
            byte_length = length16 * 2
            if position + byte_length > len(chunk):
                raise AxmlError("string payload is truncated")
            raw = bytes(chunk[position : position + byte_length])
            strings.append(raw.decode("utf-16-le", "replace"))
    return strings


@dataclass(frozen=True)
class _Attribute:
    name_index: int
    raw_index: int
    data_type: int
    data: int


def _parse_start_element(chunk: memoryview) -> tuple[int, list[_Attribute]]:
    header_size = _u16(chunk, 2)
    if header_size < 16:
        raise AxmlError("invalid start element header")
    name_index = _u32(chunk, header_size + 4)
    attribute_start = _u16(chunk, header_size + 8)
    attribute_size = _u16(chunk, header_size + 10)
    attribute_count = _u16(chunk, header_size + 12)
    if attribute_size < 20 or attribute_count > MAX_ATTRIBUTE_COUNT:
        raise AxmlError("invalid attribute table")
    base = header_size + attribute_start
    if base + attribute_size * attribute_count > len(chunk):
        raise AxmlError("attribute table is truncated")
    attributes: list[_Attribute] = []
    for index in range(attribute_count):
        position = base + attribute_size * index
        name = _u32(chunk, position + 4)
        raw = _u32(chunk, position + 8)
        data_type = chunk[position + 15]
        data = _u32(chunk, position + 16)
        attributes.append(
            _Attribute(name_index=name, raw_index=raw, data_type=data_type, data=data)
        )
    return name_index, attributes


def _string_at(strings: list[str], index: int) -> str | None:
    if index == 0xFFFFFFFF or index >= len(strings):
        return None
    return strings[index]


def parse_manifest(data: bytes) -> ManifestInfo:
    if len(data) < 8:
        raise AxmlError("manifest is too short")
    chunk_type = _u16(data, 0)
    header_size = _u16(data, 2)
    total_size = _u32(data, 4)
    if chunk_type != RES_XML_TYPE:
        raise AxmlError("not a binary XML document")
    if header_size < 8 or total_size > len(data) or total_size < 8:
        raise AxmlError("invalid XML chunk header")

    view = memoryview(data)[:total_size]
    position = header_size
    strings: list[str] | None = None
    resource_ids: list[int] = []
    package: str | None = None
    version_code: int | None = None
    version_name: str | None = None

    while position + 8 <= len(view):
        node_type = _u16(view, position)
        node_size = _u32(view, position + 4)
        if node_size < 8 or position + node_size > len(view):
            raise AxmlError("invalid chunk size in XML document")
        chunk = view[position : position + node_size]

        if node_type == RES_STRING_POOL_TYPE:
            strings = _parse_string_pool(chunk)
        elif node_type == RES_XML_RESOURCE_MAP_TYPE:
            count = (node_size - 8) // 4
            resource_ids = [_u32(chunk, 8 + 4 * index) for index in range(count)]
        elif node_type == RES_XML_START_ELEMENT_TYPE:
            if strings is None:
                raise AxmlError("start element before string pool")
            name_index, attributes = _parse_start_element(chunk)
            element_name = _string_at(strings, name_index)
            if element_name == "manifest":
                for attribute in attributes:
                    resource_id = (
                        resource_ids[attribute.name_index]
                        if attribute.name_index < len(resource_ids)
                        else 0
                    )
                    attribute_name = _string_at(strings, attribute.name_index)
                    if resource_id == ANDROID_VERSION_CODE or attribute_name == "versionCode":
                        if attribute.data_type in (TYPE_INT_DEC, TYPE_INT_HEX):
                            version_code = int(attribute.data)
                        elif attribute.data_type == TYPE_STRING:
                            raw = _string_at(strings, attribute.data)
                            if raw is not None:
                                version_code = int(raw)
                    elif resource_id == ANDROID_VERSION_NAME or attribute_name == "versionName":
                        if attribute.data_type == TYPE_STRING:
                            version_name = _string_at(strings, attribute.data)
                        elif attribute.data_type in (TYPE_INT_DEC, TYPE_INT_HEX):
                            version_name = str(attribute.data)
                    elif attribute_name == "package":
                        if attribute.data_type == TYPE_STRING:
                            package = _string_at(strings, attribute.data)
                        elif attribute.raw_index != 0xFFFFFFFF:
                            package = _string_at(strings, attribute.raw_index)
                if package is not None:
                    break
        position += node_size

    if not package:
        raise AxmlError("manifest has no package name")
    if version_code is None or version_code <= 0:
        raise AxmlError("manifest has no valid versionCode")
    if version_name is not None:
        version_name = version_name.strip() or None
    return ManifestInfo(package=package, version_code=version_code, version_name=version_name)
