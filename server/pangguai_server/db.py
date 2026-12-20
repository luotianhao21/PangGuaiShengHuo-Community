"""Database engine and request-scoped sessions.

SQLite is configured for concurrent readers + a single writer:

* ``journal_mode=WAL`` (persistent per database file)
* ``busy_timeout`` from configuration
* ``foreign_keys=ON`` (off by default in SQLite)
* ``synchronous=NORMAL`` (safe with WAL, much faster)

A connection per request is bound to ``flask.g`` and closed on teardown.
"""

from __future__ import annotations

import logging
from contextlib import contextmanager
from typing import Iterator

from flask import Flask, current_app, g
from sqlalchemy import create_engine, event
from sqlalchemy.engine import Engine
from sqlalchemy.orm import Session, sessionmaker

from .config import Settings

logger = logging.getLogger(__name__)


def _configure_sqlite(engine: Engine, settings: Settings) -> None:
    @event.listens_for(engine, "connect")
    def _set_sqlite_pragma(dbapi_connection, connection_record):  # noqa: ANN001
        cursor = dbapi_connection.cursor()
        try:
            cursor.execute("PRAGMA journal_mode=WAL")
            cursor.execute(f"PRAGMA busy_timeout={int(settings.sqlite_busy_timeout_ms)}")
            cursor.execute("PRAGMA foreign_keys=ON")
            cursor.execute("PRAGMA synchronous=NORMAL")
        finally:
            cursor.close()


class Database:
    """Small wrapper so the app factory stays testable without Flask-SQLAlchemy."""

    def __init__(self) -> None:
        self.engine: Engine | None = None
        self.session_factory: sessionmaker[Session] | None = None

    # -- application integration -----------------------------------------
    def init_app(self, app: Flask, settings: Settings) -> None:
        connect_args: dict[str, object] = {}
        if settings.database_url.startswith("sqlite:"):
            connect_args = {"timeout": max(5.0, settings.sqlite_busy_timeout_ms / 1000.0)}
            connect_args["check_same_thread"] = False

        engine = create_engine(
            settings.database_url,
            future=True,
            pool_pre_ping=True,
            connect_args=connect_args,
        )
        if settings.database_url.startswith("sqlite:"):
            _configure_sqlite(engine, settings)

        self.engine = engine
        self.session_factory = sessionmaker(
            bind=engine,
            expire_on_commit=False,
            autoflush=True,
            future=True,
        )
        app.extensions["pangguai_db"] = self
        app.teardown_appcontext(self._teardown_request)

    @property
    def session(self) -> Session:
        """Session bound to the current request/app context."""
        if "pangguai_session" not in g:
            factory = current_app.extensions["pangguai_db"].session_factory
            if factory is None:  # pragma: no cover - defensive
                raise RuntimeError("database is not initialised")
            g.pangguai_session = factory()
        return g.pangguai_session

    def _teardown_request(self, exc: BaseException | None) -> None:
        session = g.pop("pangguai_session", None)
        if session is not None:
            try:
                if exc is not None:
                    session.rollback()
            finally:
                session.close()

    # -- non-request contexts (CLI, tests) -------------------------------
    @contextmanager
    def session_scope(self) -> Iterator[Session]:
        if self.session_factory is None:  # pragma: no cover - defensive
            raise RuntimeError("database is not initialised")
        session = self.session_factory()
        try:
            yield session
            session.commit()
        except BaseException:
            session.rollback()
            raise
        finally:
            session.close()

    def dispose(self) -> None:
        if self.engine is not None:
            self.engine.dispose()
            self.engine = None


def get_database() -> Database:
    return current_app.extensions["pangguai_db"]
