"""Clock helpers.

Every timestamp in the service goes through this module so tests can freeze or
advance time by monkeypatching :func:`now_ts` / :func:`now_ms`.
"""

from __future__ import annotations

import time


def now_ts() -> int:
    """Current UNIX time in whole seconds (UTC)."""
    return int(time.time())


def now_ms() -> int:
    """Current UNIX time in milliseconds (UTC)."""
    return int(time.time() * 1000.0)


def to_iso(ts: int | None) -> str | None:
    """Render an epoch-seconds timestamp as RFC 3339 UTC (``Z`` suffix)."""
    if ts is None:
        return None
    from datetime import datetime, timezone

    return datetime.fromtimestamp(int(ts), tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def to_iso_ms(ms: int | None) -> str | None:
    """Render an epoch-milliseconds timestamp as RFC 3339 UTC."""
    if ms is None:
        return None
    return to_iso(int(ms) // 1000)
