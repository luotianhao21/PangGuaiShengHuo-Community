"""PangGuai community server.

Account-scoped sync (folders / home placements / history), upstream PangGuai
account proof exchange and APK update distribution.

The package is created through :func:`create_app`; nothing in this module
performs I/O at import time.
"""

from __future__ import annotations

__version__ = "1.0.0"

APP_NAME = "pangguai-server"


def __getattr__(name: str):  # pragma: no cover - tiny convenience shim
    if name == "create_app":
        from .app import create_app

        return create_app
    raise AttributeError(name)


__all__ = ["APP_NAME", "__version__", "create_app"]
