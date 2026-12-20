"""Environment-driven configuration.

Rules enforced here:

* no secret, URL or path is hardcoded (placeholders only in ``.env.example``);
* the release blob directory may not live inside the SQLite data directory;
* production refuses a non-HTTPS upstream profile endpoint;
* every unsafe default fails loudly with :class:`ConfigError` at startup.
"""

from __future__ import annotations

import os
import re
from dataclasses import dataclass
from pathlib import Path
from typing import Mapping

from .hlc import DEFAULT_MAX_FUTURE_MS

ENV_PREFIX = "PANGGUAI_"

# Observed from the official APK (com.qiekj.user 1.152.0 / 403):
# docs/reverse/official/01-identity-auth.md §1.2, §2.1, §4.
DEFAULT_UPSTREAM_BASE_URL = "https://userapi.qiekj.com"
DEFAULT_UPSTREAM_PROFILE_PATH = "/user/info"
DEFAULT_UPSTREAM_VERSION = "1.152.0"
DEFAULT_UPSTREAM_CHANNEL = "android_app"
UPSTREAM_MODES = ("official", "profile", "disabled")

SEMVER_RE = re.compile(
    r"^(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)"
    r"(?:-[0-9A-Za-z]+(?:[.-][0-9A-Za-z]+)*)?"
    r"(?:\+[0-9A-Za-z]+(?:[.-][0-9A-Za-z]+)*)?$"
)
SHA256_RE = re.compile(r"^[0-9a-f]{64}$")
TOKEN_FIELD_RE = re.compile(r"^[a-z][a-z0-9_]{0,31}$")
UPSTREAM_VERSION_RE = re.compile(r"^[0-9A-Za-z._+-]{1,32}$")
UPSTREAM_CHANNEL_RE = re.compile(r"^[a-z0-9_]{1,32}$")
UPSTREAM_PATH_RE = re.compile(r"^/[0-9A-Za-z._~!$&'()*+,;=:@%/-]*$")


class ConfigError(RuntimeError):
    """Configuration is missing, malformed or unsafe."""


def _get(environ: Mapping[str, str], name: str, default: str | None = None) -> str | None:
    raw = environ.get(name)
    if raw is None:
        return default
    raw = raw.strip()
    return raw if raw else default


def _get_optional(
    environ: Mapping[str, str], name: str, default: str | None = None
) -> str | None:
    """Like :func:`_get` but an explicitly empty value means ``None``."""
    if name not in environ:
        return default
    raw = environ[name].strip()
    return raw or None


def _get_int(
    environ: Mapping[str, str],
    name: str,
    default: int,
    *,
    minimum: int | None = None,
    maximum: int | None = None,
) -> int:
    raw = _get(environ, name)
    if raw is None:
        return default
    try:
        value = int(raw)
    except ValueError as exc:  # pragma: no cover - message asserted in tests
        raise ConfigError(f"{name} must be an integer, got {raw!r}") from exc
    if minimum is not None and value < minimum:
        raise ConfigError(f"{name} must be >= {minimum}, got {value}")
    if maximum is not None and value > maximum:
        raise ConfigError(f"{name} must be <= {maximum}, got {value}")
    return value


def _get_float(
    environ: Mapping[str, str],
    name: str,
    default: float,
    *,
    minimum: float | None = None,
    maximum: float | None = None,
) -> float:
    raw = _get(environ, name)
    if raw is None:
        return default
    try:
        value = float(raw)
    except ValueError as exc:  # pragma: no cover
        raise ConfigError(f"{name} must be a number, got {raw!r}") from exc
    if minimum is not None and value < minimum:
        raise ConfigError(f"{name} must be >= {minimum}, got {value}")
    if maximum is not None and value > maximum:
        raise ConfigError(f"{name} must be <= {maximum}, got {value}")
    return value


def _get_bool(environ: Mapping[str, str], name: str, default: bool = False) -> bool:
    raw = _get(environ, name)
    if raw is None:
        return default
    lowered = raw.lower()
    if lowered in {"1", "true", "yes", "on"}:
        return True
    if lowered in {"0", "false", "no", "off"}:
        return False
    raise ConfigError(f"{name} must be a boolean (0/1/true/false), got {raw!r}")


def _get_csv(environ: Mapping[str, str], name: str, default: tuple[str, ...] = ()) -> tuple[str, ...]:
    raw = _get(environ, name)
    if raw is None:
        return default
    values = tuple(part.strip() for part in raw.split(",") if part.strip())
    return values or default


def _is_within(child: Path, parent: Path) -> bool:
    try:
        child.resolve().relative_to(parent.resolve())
        return True
    except (ValueError, OSError):
        return False


def _resolve(base_dir: Path, raw: str) -> Path:
    path = Path(raw).expanduser()
    if not path.is_absolute():
        path = base_dir / path
    return path


@dataclass(frozen=True)
class Settings:
    """Immutable, fully resolved runtime configuration."""

    env: str
    data_dir: Path
    database_url: str
    releases_dir: Path

    upstream_mode: str
    upstream_base_url: str | None
    upstream_profile_path: str
    upstream_profile_url: str | None
    upstream_app_secret: str | None
    upstream_version: str | None
    upstream_channel: str
    upstream_user_agent: str
    upstream_timeout_seconds: float
    upstream_uid_paths: tuple[str, ...]
    upstream_name_paths: tuple[str, ...]
    upstream_phone_paths: tuple[str, ...]
    upstream_expose_phone: bool

    access_token_ttl_seconds: int
    refresh_token_ttl_seconds: int
    admin_token_hashes: tuple[str, ...]

    package_allowlist: tuple[str, ...]
    allowed_platforms: tuple[str, ...]
    allowed_channels: tuple[str, ...]
    max_upload_bytes: int
    public_base_url: str | None

    sync_max_changes: int
    sync_max_bytes: int
    json_max_bytes: int
    hlc_max_future_ms: int = DEFAULT_MAX_FUTURE_MS

    sqlite_busy_timeout_ms: int = 5000
    server_device_id: str = "server"
    trust_proxy: bool = False
    log_level: str = "INFO"
    auto_migrate: bool = False
    max_release_notes_chars: int = 2000

    # --- derived ---------------------------------------------------------
    @property
    def is_production(self) -> bool:
        return self.env == "production"

    @property
    def upstream_configured(self) -> bool:
        if self.upstream_mode == "official":
            return bool(
                self.upstream_endpoint_url
                and self.upstream_app_secret
                and self.upstream_version
                and self.upstream_channel
            )
        if self.upstream_mode == "profile":
            return bool(self.upstream_profile_url)
        return False

    @property
    def upstream_endpoint_url(self) -> str | None:
        if self.upstream_profile_url:
            return self.upstream_profile_url
        if self.upstream_base_url:
            return (
                self.upstream_base_url.rstrip("/")
                + "/"
                + self.upstream_profile_path.lstrip("/")
            )
        return None

    @property
    def releases_dir_resolved(self) -> Path:
        return self.releases_dir.resolve()

    def ensure_dirs(self) -> None:
        """Create the data/release directories with restrictive permissions."""
        self.data_dir.mkdir(parents=True, exist_ok=True)
        self.releases_dir.mkdir(parents=True, exist_ok=True)
        for path in (self.data_dir, self.releases_dir):
            try:
                os.chmod(path, 0o750)
            except OSError:  # pragma: no cover - best effort on Windows
                pass

    def public_dict(self) -> dict[str, object]:
        """Non-secret facts exposed by ``/healthz?verbose=1``."""
        return {
            "env": self.env,
            "upstreamMode": self.upstream_mode,
            "upstreamConfigured": self.upstream_configured,
            "upstreamPhoneExposed": self.upstream_expose_phone,
            "adminConfigured": bool(self.admin_token_hashes),
            "releasesDirConfigured": bool(self.releases_dir),
            "allowedPlatforms": list(self.allowed_platforms),
            "allowedChannels": list(self.allowed_channels),
            "maxUploadBytes": self.max_upload_bytes,
            "syncMaxChanges": self.sync_max_changes,
            "syncMaxBytes": self.sync_max_bytes,
            "hlcMaxFutureMs": self.hlc_max_future_ms,
        }

    # --- loading ---------------------------------------------------------
    @classmethod
    def from_env(
        cls,
        environ: Mapping[str, str] | None = None,
        *,
        base_dir: str | os.PathLike[str] | None = None,
    ) -> "Settings":
        env_map: Mapping[str, str] = environ if environ is not None else os.environ
        base = Path(base_dir) if base_dir is not None else Path.cwd()

        env = (_get(env_map, ENV_PREFIX + "ENV", "production") or "production").lower()
        if env not in {"production", "development", "testing"}:
            raise ConfigError("PANGGUAI_ENV must be production, development or testing")

        data_dir = _resolve(base, _get(env_map, ENV_PREFIX + "DATA_DIR", "./var") or "./var")
        releases_raw = _get(env_map, ENV_PREFIX + "RELEASES_DIR")
        releases_dir = (
            _resolve(base, releases_raw)
            if releases_raw
            else data_dir.parent / "releases"
        )

        database_url = _get(env_map, ENV_PREFIX + "DATABASE_URL")
        if not database_url:
            db_path = data_dir / "pangguai.sqlite3"
            database_url = "sqlite:///" + db_path.as_posix()
        if not database_url.startswith(("sqlite:", "postgresql:", "postgres:")):
            raise ConfigError("PANGGUAI_DATABASE_URL must be a sqlite:/// or postgresql:// URL")

        upstream_mode = (_get(env_map, ENV_PREFIX + "UPSTREAM_MODE", "") or "").lower()
        profile_url = _get_optional(env_map, ENV_PREFIX + "UPSTREAM_PROFILE_URL")
        if upstream_mode == "http":
            # Backwards compatibility with the pre-calibration generic GET mode.
            upstream_mode = "profile"
        if not upstream_mode:
            upstream_mode = "profile" if profile_url else "official"
        if upstream_mode not in UPSTREAM_MODES:
            raise ConfigError(
                "PANGGUAI_UPSTREAM_MODE must be official, profile or disabled"
            )

        base_url = _get_optional(
            env_map, ENV_PREFIX + "UPSTREAM_BASE_URL", DEFAULT_UPSTREAM_BASE_URL
        )
        profile_path = (
            _get(env_map, ENV_PREFIX + "UPSTREAM_PROFILE_PATH", DEFAULT_UPSTREAM_PROFILE_PATH)
            or DEFAULT_UPSTREAM_PROFILE_PATH
        )
        if not UPSTREAM_PATH_RE.match(profile_path):
            raise ConfigError(
                "PANGGUAI_UPSTREAM_PROFILE_PATH must be an absolute ASCII path such as /user/info"
            )
        app_secret = _get_optional(env_map, ENV_PREFIX + "UPSTREAM_APP_SECRET")
        if app_secret is not None:
            if len(app_secret) > 512 or any(ch in app_secret for ch in "\x00\r\n"):
                raise ConfigError("PANGGUAI_UPSTREAM_APP_SECRET has an invalid format")
        upstream_version = _get_optional(
            env_map, ENV_PREFIX + "UPSTREAM_VERSION", DEFAULT_UPSTREAM_VERSION
        )
        if upstream_version is not None and not UPSTREAM_VERSION_RE.match(upstream_version):
            raise ConfigError(
                "PANGGUAI_UPSTREAM_VERSION must match ^[0-9A-Za-z._+-]{1,32}$"
            )
        upstream_channel = (
            _get(env_map, ENV_PREFIX + "UPSTREAM_CHANNEL", DEFAULT_UPSTREAM_CHANNEL)
            or DEFAULT_UPSTREAM_CHANNEL
        )
        if not UPSTREAM_CHANNEL_RE.match(upstream_channel):
            raise ConfigError("PANGGUAI_UPSTREAM_CHANNEL has an invalid format")
        upstream_user_agent = (
            _get(
                env_map,
                ENV_PREFIX + "UPSTREAM_USER_AGENT",
                "pangguai-server/1.0 (+official-proof)",
            )
            or "pangguai-server/1.0 (+official-proof)"
        )

        for name, value in (
            ("PANGGUAI_UPSTREAM_BASE_URL", base_url),
            ("PANGGUAI_UPSTREAM_PROFILE_URL", profile_url),
        ):
            if value is None:
                continue
            from urllib.parse import urlparse

            parsed = urlparse(value)
            if parsed.scheme not in {"http", "https"} or not parsed.netloc:
                raise ConfigError(f"{name} must be an absolute http(s) URL")
            if env == "production" and parsed.scheme != "https":
                raise ConfigError(f"{name} must use https in production")
        admin_hashes = _get_csv(env_map, ENV_PREFIX + "ADMIN_TOKEN_SHA256") + _get_csv(
            env_map, ENV_PREFIX + "ADMIN_TOKEN_SHA256_OLD"
        )
        normalised_hashes = tuple(sorted({h.lower() for h in admin_hashes}))
        for digest in normalised_hashes:
            if not SHA256_RE.match(digest):
                raise ConfigError(
                    "PANGGUAI_ADMIN_TOKEN_SHA256 must be 64 lowercase hex characters "
                    "(generate with: python -m pangguai_server admin-hash '<token>')"
                )

        package_allowlist = _get_csv(
            env_map,
            ENV_PREFIX + "PACKAGE_ALLOWLIST",
            ("io.github.luotianhao21.pangguai.community",),
        )
        for package in package_allowlist:
            if not re.match(r"^[A-Za-z][0-9A-Za-z_]*(\.[A-Za-z][0-9A-Za-z_]*)+$", package):
                raise ConfigError(f"invalid Android package in PANGGUAI_PACKAGE_ALLOWLIST: {package!r}")

        max_upload_mb = _get_int(
            env_map, ENV_PREFIX + "MAX_UPLOAD_MB", 300, minimum=1, maximum=4096
        )
        access_ttl = _get_int(
            env_map, ENV_PREFIX + "ACCESS_TOKEN_TTL_SECONDS", 3600, minimum=60, maximum=86400 * 7
        )
        refresh_ttl = _get_int(
            env_map,
            ENV_PREFIX + "REFRESH_TOKEN_TTL_SECONDS",
            2_592_000,
            minimum=3600,
            maximum=86400 * 365,
        )
        if refresh_ttl <= access_ttl:
            raise ConfigError("PANGGUAI_REFRESH_TOKEN_TTL_SECONDS must exceed the access token TTL")

        settings = cls(
            env=env,
            data_dir=data_dir,
            database_url=database_url,
            releases_dir=releases_dir,
            upstream_mode=upstream_mode,
            upstream_base_url=base_url,
            upstream_profile_path=profile_path,
            upstream_profile_url=profile_url,
            upstream_app_secret=app_secret,
            upstream_version=upstream_version,
            upstream_channel=upstream_channel,
            upstream_user_agent=upstream_user_agent,
            upstream_timeout_seconds=_get_float(
                env_map, ENV_PREFIX + "UPSTREAM_TIMEOUT_SECONDS", 8.0, minimum=0.5, maximum=60.0
            ),
            upstream_uid_paths=_get_csv(
                env_map,
                ENV_PREFIX + "UPSTREAM_UID_PATHS",
                (
                    "data.id",
                    "data.autoId",
                    "data.userId",
                    "data.encodeUserId",
                    "data.uid",
                    "id",
                    "userId",
                    "uid",
                ),
            ),
            upstream_name_paths=_get_csv(
                env_map,
                ENV_PREFIX + "UPSTREAM_NAME_PATHS",
                (
                    "data.userName",
                    "data.nickName",
                    "data.nickname",
                    "data.realName",
                    "data.name",
                    "userName",
                    "nickName",
                    "nickname",
                    "name",
                ),
            ),
            upstream_phone_paths=_get_csv(
                env_map,
                ENV_PREFIX + "UPSTREAM_PHONE_PATHS",
                (
                    "data.phone",
                    "data.mobile",
                    "data.phoneNumber",
                    "phone",
                    "mobile",
                ),
            ),
            upstream_expose_phone=_get_bool(
                env_map, ENV_PREFIX + "UPSTREAM_EXPOSE_PHONE", False
            ),
            access_token_ttl_seconds=access_ttl,
            refresh_token_ttl_seconds=refresh_ttl,
            admin_token_hashes=normalised_hashes,
            package_allowlist=package_allowlist,
            allowed_platforms=tuple(
                p.lower() for p in _get_csv(env_map, ENV_PREFIX + "ALLOWED_PLATFORMS", ("android",))
            ),
            allowed_channels=tuple(
                c.lower() for c in _get_csv(env_map, ENV_PREFIX + "ALLOWED_CHANNELS", ("stable", "beta"))
            ),
            max_upload_bytes=max_upload_mb * 1024 * 1024,
            public_base_url=(_get(env_map, ENV_PREFIX + "PUBLIC_BASE_URL") or None),
            sync_max_changes=_get_int(
                env_map, ENV_PREFIX + "SYNC_MAX_CHANGES", 200, minimum=1, maximum=1000
            ),
            sync_max_bytes=_get_int(
                env_map, ENV_PREFIX + "SYNC_MAX_BYTES", 262_144, minimum=4096, maximum=8 * 1024 * 1024
            ),
            json_max_bytes=_get_int(
                env_map, ENV_PREFIX + "JSON_MAX_BYTES", 1_048_576, minimum=4096, maximum=16 * 1024 * 1024
            ),
            hlc_max_future_ms=_get_int(
                env_map,
                ENV_PREFIX + "HLC_MAX_FUTURE_MS",
                DEFAULT_MAX_FUTURE_MS,
                minimum=0,
                maximum=30 * 24 * 60 * 60 * 1000,
            ),
            sqlite_busy_timeout_ms=_get_int(
                env_map, ENV_PREFIX + "SQLITE_BUSY_TIMEOUT_MS", 5000, minimum=100, maximum=120_000
            ),
            trust_proxy=_get_bool(env_map, ENV_PREFIX + "TRUST_PROXY", False),
            log_level=(_get(env_map, ENV_PREFIX + "LOG_LEVEL", "INFO") or "INFO").upper(),
            auto_migrate=_get_bool(env_map, ENV_PREFIX + "AUTO_MIGRATE", False),
        )
        settings.validate()
        return settings

    def validate(self) -> None:
        if _is_within(self.releases_dir, self.data_dir):
            raise ConfigError(
                "PANGGUAI_RELEASES_DIR must not be inside PANGGUAI_DATA_DIR "
                f"({self.releases_dir} is inside {self.data_dir})"
            )
        if self.public_base_url:
            from urllib.parse import urlparse

            parsed = urlparse(self.public_base_url)
            if parsed.scheme not in {"http", "https"} or not parsed.netloc:
                raise ConfigError("PANGGUAI_PUBLIC_BASE_URL must be an absolute http(s) URL")
        if not self.allowed_platforms or not self.allowed_channels:
            raise ConfigError("PANGGUAI_ALLOWED_PLATFORMS and PANGGUAI_ALLOWED_CHANNELS must not be empty")
        for channel in self.allowed_channels:
            if not re.match(r"^[a-z][a-z0-9_-]{0,15}$", channel):
                raise ConfigError(f"invalid channel name: {channel!r}")
        for platform in self.allowed_platforms:
            if not re.match(r"^[a-z][a-z0-9_-]{0,15}$", platform):
                raise ConfigError(f"invalid platform name: {platform!r}")
