"""Programmatic Alembic entry point.

Used by ``python -m pangguai_server db upgrade``, the test fixture and the
optional ``PANGGUAI_AUTO_MIGRATE=1`` startup hook.
"""

from __future__ import annotations

import os
from pathlib import Path

from alembic import command
from alembic.config import Config
from alembic.script import ScriptDirectory

from .config import ConfigError

SERVER_ROOT = Path(__file__).resolve().parent.parent


def alembic_ini_path() -> Path:
    override = os.environ.get("PANGGUAI_ALEMBIC_INI")
    if override:
        path = Path(override)
        if not path.is_file():
            raise ConfigError(f"PANGGUAI_ALEMBIC_INI does not exist: {path}")
        return path
    default = SERVER_ROOT / "alembic.ini"
    if not default.is_file():
        raise ConfigError(
            "alembic.ini not found; set PANGGUAI_ALEMBIC_INI when the package is installed "
            "outside the source tree"
        )
    return default


def _config(database_url: str | None) -> Config:
    cfg = Config(str(alembic_ini_path()))
    cfg.set_main_option("script_location", str(SERVER_ROOT / "migrations"))
    if database_url:
        # Alembic treats '%' specially in ini values.
        cfg.set_main_option("sqlalchemy.url", database_url.replace("%", "%%"))
    return cfg


def head_revision() -> str:
    """Return the single Alembic head revision of the checked-in migrations."""
    script = ScriptDirectory.from_config(_config(None))
    head = script.get_current_head()
    if not head:
        raise ConfigError("no Alembic head revision found")
    return head


def ensure_sqlite_parent(database_url: str | None) -> None:
    """Create the directory that holds a ``sqlite:///`` database file."""
    if not database_url:
        return
    from sqlalchemy.engine import make_url

    url = make_url(database_url)
    if not url.drivername.startswith("sqlite"):
        return
    if not url.database or url.database == ":memory:":
        return
    path = Path(url.database)
    if path.parent and not path.parent.exists():
        path.parent.mkdir(parents=True, exist_ok=True)


def upgrade(database_url: str | None = None, revision: str = "head") -> None:
    ensure_sqlite_parent(database_url)
    command.upgrade(_config(database_url), revision)


def downgrade(database_url: str | None = None, revision: str = "base") -> None:
    ensure_sqlite_parent(database_url)
    command.downgrade(_config(database_url), revision)


def current(database_url: str | None = None) -> None:
    command.current(_config(database_url))
