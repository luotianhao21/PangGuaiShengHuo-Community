"""SQLAlchemy 2.0 models.

Time is stored as integer epoch seconds (UTC) except ``last_seen_at`` which
keeps the client's millisecond precision. HLC timestamps are stored as JSON
maps ``field -> [wall, counter, deviceId]`` so field-level last-writer-wins is
recoverable after a restart.
"""

from __future__ import annotations

from typing import Any

from sqlalchemy import (
    BigInteger,
    Boolean,
    Float,
    ForeignKey,
    Index,
    Integer,
    JSON,
    MetaData,
    String,
    Text,
    UniqueConstraint,
)
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, relationship

from . import clock

NAMING_CONVENTION = {
    "ix": "ix_%(column_0_label)s",
    "uq": "uq_%(table_name)s_%(column_0_name)s",
    "ck": "ck_%(table_name)s_%(constraint_name)s",
    "fk": "fk_%(table_name)s_%(column_0_name)s_%(referred_table_name)s",
    "pk": "pk_%(table_name)s",
}


class Base(DeclarativeBase):
    metadata = MetaData(naming_convention=NAMING_CONVENTION)


def _now() -> int:
    return clock.now_ts()


class User(Base):
    __tablename__ = "users"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    public_id: Mapped[str] = mapped_column(String(40), nullable=False, unique=True)
    provider: Mapped[str] = mapped_column(String(32), nullable=False, default="pangguai")
    upstream_uid: Mapped[str] = mapped_column(String(128), nullable=False)
    display_name: Mapped[str] = mapped_column(String(120), nullable=False)
    created_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    updated_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    last_login_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)

    devices: Mapped[list["Device"]] = relationship(back_populates="user")
    sync_state: Mapped["SyncState | None"] = relationship(back_populates="user", uselist=False)

    __table_args__ = (
        UniqueConstraint("provider", "upstream_uid", name="uq_users_provider_uid"),
    )


class Device(Base):
    __tablename__ = "devices"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    device_key: Mapped[str] = mapped_column(String(128), nullable=False)
    name: Mapped[str | None] = mapped_column(String(120), nullable=True)
    platform: Mapped[str] = mapped_column(String(32), nullable=False, default="android")
    created_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    last_seen_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    revoked_at: Mapped[int | None] = mapped_column(Integer, nullable=True)

    user: Mapped[User] = relationship(back_populates="devices")

    __table_args__ = (
        UniqueConstraint("user_id", "device_key", name="uq_devices_user_key"),
        Index("ix_devices_user_id", "user_id"),
    )


class AuthToken(Base):
    __tablename__ = "auth_tokens"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    device_id: Mapped[int] = mapped_column(
        ForeignKey("devices.id", ondelete="CASCADE"), nullable=False
    )
    kind: Mapped[str] = mapped_column(String(16), nullable=False)
    token_hash: Mapped[str] = mapped_column(String(64), nullable=False, unique=True)
    family_id: Mapped[str] = mapped_column(String(40), nullable=False)
    issued_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    expires_at: Mapped[int] = mapped_column(Integer, nullable=False)
    rotated_at: Mapped[int | None] = mapped_column(Integer, nullable=True)
    revoked_at: Mapped[int | None] = mapped_column(Integer, nullable=True)
    replaced_by_id: Mapped[int | None] = mapped_column(
        ForeignKey("auth_tokens.id", ondelete="SET NULL"), nullable=True
    )

    __table_args__ = (
        Index("ix_auth_tokens_user_kind", "user_id", "kind"),
        Index("ix_auth_tokens_family_id", "family_id"),
        Index("ix_auth_tokens_expires_at", "expires_at"),
    )


class SyncState(Base):
    __tablename__ = "sync_state"

    user_id: Mapped[int] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), primary_key=True
    )
    revision: Mapped[int] = mapped_column(BigInteger, nullable=False, default=0)
    updated_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)

    user: Mapped[User] = relationship(back_populates="sync_state")


class Folder(Base):
    __tablename__ = "folders"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    uuid: Mapped[str] = mapped_column(String(36), nullable=False)
    name: Mapped[str] = mapped_column(String(80), nullable=False, default="")
    icon: Mapped[str | None] = mapped_column(String(32), nullable=True)
    sort_rank: Mapped[float] = mapped_column(Float, nullable=False, default=0.0)
    deleted: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    revision: Mapped[int] = mapped_column(BigInteger, nullable=False, default=0)
    field_hlc: Mapped[dict[str, Any]] = mapped_column(JSON, nullable=False, default=dict)
    created_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    updated_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)

    __table_args__ = (
        UniqueConstraint("user_id", "uuid", name="uq_folders_user_uuid"),
        Index("ix_folders_user_revision", "user_id", "revision"),
    )


class Placement(Base):
    __tablename__ = "placements"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    uuid: Mapped[str] = mapped_column(String(36), nullable=False)
    folder_uuid: Mapped[str | None] = mapped_column(String(36), nullable=True)
    device_key: Mapped[str] = mapped_column(String(128), nullable=False, default="")
    raw_name: Mapped[str] = mapped_column(String(120), nullable=False, default="")
    note: Mapped[str | None] = mapped_column(String(200), nullable=True)
    device_type: Mapped[str] = mapped_column(String(32), nullable=False, default="unknown")
    sort_rank: Mapped[float] = mapped_column(Float, nullable=False, default=0.0)
    last_seen_at: Mapped[int | None] = mapped_column(BigInteger, nullable=True)
    deleted: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    revision: Mapped[int] = mapped_column(BigInteger, nullable=False, default=0)
    field_hlc: Mapped[dict[str, Any]] = mapped_column(JSON, nullable=False, default=dict)
    created_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    updated_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)

    __table_args__ = (
        UniqueConstraint("user_id", "uuid", name="uq_placements_user_uuid"),
        Index("ix_placements_user_revision", "user_id", "revision"),
        Index("ix_placements_user_folder", "user_id", "folder_uuid"),
    )


class HistoryEntry(Base):
    __tablename__ = "history_entries"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    user_id: Mapped[int] = mapped_column(
        ForeignKey("users.id", ondelete="CASCADE"), nullable=False
    )
    uuid: Mapped[str] = mapped_column(String(36), nullable=False)
    device_key: Mapped[str] = mapped_column(String(128), nullable=False, default="")
    raw_name: Mapped[str] = mapped_column(String(120), nullable=False, default="")
    device_type: Mapped[str] = mapped_column(String(32), nullable=False, default="unknown")
    last_seen_at: Mapped[int | None] = mapped_column(BigInteger, nullable=True)
    deleted: Mapped[bool] = mapped_column(Boolean, nullable=False, default=False)
    revision: Mapped[int] = mapped_column(BigInteger, nullable=False, default=0)
    field_hlc: Mapped[dict[str, Any]] = mapped_column(JSON, nullable=False, default=dict)
    created_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    updated_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)

    __table_args__ = (
        UniqueConstraint("user_id", "uuid", name="uq_history_entries_user_uuid"),
        Index("ix_history_entries_user_revision", "user_id", "revision"),
    )


class Release(Base):
    __tablename__ = "releases"

    id: Mapped[int] = mapped_column(Integer, primary_key=True)
    platform: Mapped[str] = mapped_column(String(16), nullable=False)
    channel: Mapped[str] = mapped_column(String(16), nullable=False)
    version_name: Mapped[str] = mapped_column(String(64), nullable=False)
    version_code: Mapped[int] = mapped_column(Integer, nullable=False)
    package_name: Mapped[str] = mapped_column(String(128), nullable=False)
    file_name: Mapped[str] = mapped_column(String(255), nullable=False, unique=True)
    size_bytes: Mapped[int] = mapped_column(BigInteger, nullable=False)
    sha256: Mapped[str] = mapped_column(String(64), nullable=False, unique=True)
    notes: Mapped[str | None] = mapped_column(Text, nullable=True)
    published_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)
    published_by: Mapped[str] = mapped_column(String(120), nullable=False, default="cli")
    yanked_at: Mapped[int | None] = mapped_column(Integer, nullable=True)
    yank_reason: Mapped[str | None] = mapped_column(String(200), nullable=True)
    created_at: Mapped[int] = mapped_column(Integer, nullable=False, default=_now)

    __table_args__ = (
        UniqueConstraint("platform", "channel", "version_code", name="uq_releases_channel_version"),
        Index("ix_releases_lookup", "platform", "channel", "version_code"),
    )
