"""Hybrid logical clock primitives.

Wire format (JSON)::

    {"wall": 1766232000000, "counter": 0, "deviceId": "android-abc"}

Ordering is ``(wall, counter, deviceId)`` compared lexicographically; the
device id is the deterministic tie-breaker. Stored form is the compact list
``[wall, counter, deviceId]`` inside the ``field_hlc`` JSON column.
"""

from __future__ import annotations

import re
from typing import Any, Iterable

MAX_WALL = 4_102_444_800_000  # 2100-01-01T00:00:00Z in milliseconds
MAX_COUNTER = 1_000_000
DEFAULT_MAX_FUTURE_MS = 86_400_000  # 24 hours; configurable per deployment
DEVICE_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$")

HLC = tuple[int, int, str]


class HlcError(ValueError):
    """Malformed hybrid logical clock."""


class ClockSkewError(HlcError):
    """``wall`` exceeds the configured future allowance."""

    def __init__(self, *, wall: int, now_ms: int, max_future_ms: int) -> None:
        super().__init__("hlc.wall is too far in the future")
        self.wall = wall
        self.now_ms = now_ms
        self.max_future_ms = max_future_ms


def parse_hlc(
    raw: Any,
    *,
    now_ms: int | None = None,
    max_future_ms: int | None = DEFAULT_MAX_FUTURE_MS,
) -> HLC:
    if not isinstance(raw, dict):
        raise HlcError("hlc must be an object")
    unknown = set(raw) - {"wall", "counter", "deviceId"}
    if unknown:
        raise HlcError(f"hlc has unknown key(s): {', '.join(sorted(unknown))}")
    for key in ("wall", "counter", "deviceId"):
        if key not in raw:
            raise HlcError(f"hlc.{key} is required")

    wall = raw["wall"]
    counter = raw["counter"]
    device_id = raw["deviceId"]
    if isinstance(wall, bool) or not isinstance(wall, int):
        raise HlcError("hlc.wall must be an integer (unix milliseconds)")
    if not 0 <= wall <= MAX_WALL:
        raise HlcError("hlc.wall is out of the supported range")
    if max_future_ms is not None:
        if max_future_ms < 0:
            raise HlcError("max_future_ms must be non-negative")
        if now_ms is None:
            from . import clock

            now_ms = clock.now_ms()
        if wall > now_ms + max_future_ms:
            raise ClockSkewError(
                wall=wall, now_ms=now_ms, max_future_ms=max_future_ms
            )
    if isinstance(counter, bool) or not isinstance(counter, int):
        raise HlcError("hlc.counter must be an integer")
    if not 0 <= counter <= MAX_COUNTER:
        raise HlcError("hlc.counter is out of the supported range")
    if not isinstance(device_id, str) or not DEVICE_ID_RE.match(device_id):
        raise HlcError("hlc.deviceId must match [A-Za-z0-9][A-Za-z0-9._:-]{0,63}")
    return (wall, counter, device_id)


def compare(left: HLC, right: HLC) -> int:
    if left[0] != right[0]:
        return -1 if left[0] < right[0] else 1
    if left[1] != right[1]:
        return -1 if left[1] < right[1] else 1
    if left[2] == right[2]:
        return 0
    return -1 if left[2] < right[2] else 1


def to_json(hlc: HLC) -> dict[str, Any]:
    return {"wall": hlc[0], "counter": hlc[1], "deviceId": hlc[2]}


def to_stamp(hlc: HLC) -> list[Any]:
    return [hlc[0], hlc[1], hlc[2]]


def from_stamp(stamp: Any) -> HLC | None:
    """Decode a stored stamp; ``None`` (or garbage) means "no stamp"."""
    if not isinstance(stamp, (list, tuple)) or len(stamp) != 3:
        return None
    wall, counter, device_id = stamp
    if isinstance(wall, bool) or not isinstance(wall, int):
        return None
    if isinstance(counter, bool) or not isinstance(counter, int):
        return None
    if not isinstance(device_id, str):
        return None
    return (wall, counter, device_id)


def max_stamp(stamps: Iterable[Any]) -> HLC | None:
    best: HLC | None = None
    for raw in stamps:
        hlc = from_stamp(raw)
        if hlc is None:
            continue
        if best is None or compare(hlc, best) > 0:
            best = hlc
    return best


def server_hlc(device_id: str, *, floor_wall: int = 0) -> HLC:
    """Server-issued stamp that is guaranteed to beat every stored stamp."""
    from . import clock

    wall = max(clock.now_ms(), floor_wall + 1)
    return (wall, 0, device_id)
