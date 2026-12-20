"""Configuration safety: no hardcoded secrets, unsafe layouts rejected."""

from __future__ import annotations

import pytest

from pangguai_server.config import ConfigError, Settings


def _env(tmp_path, **overrides):
    env = {
        "PANGGUAI_ENV": "production",
        "PANGGUAI_DATA_DIR": str(tmp_path / "data"),
        "PANGGUAI_RELEASES_DIR": str(tmp_path / "releases"),
        "PANGGUAI_UPSTREAM_MODE": "disabled",
    }
    env.update({key: str(value) for key, value in overrides.items()})
    return env


def test_defaults_are_safe(tmp_path):
    settings = Settings.from_env({}, base_dir=tmp_path)
    assert settings.env == "production"
    assert settings.upstream_mode == "official"
    assert settings.upstream_base_url == "https://userapi.qiekj.com"
    assert settings.upstream_profile_path == "/user/info"
    assert settings.upstream_version == "1.152.0"
    assert settings.upstream_app_secret is None
    assert settings.upstream_configured is False  # fail closed without a secret
    assert settings.admin_token_hashes == ()
    assert settings.access_token_ttl_seconds < settings.refresh_token_ttl_seconds
    assert not settings.releases_dir.resolve().is_relative_to(settings.data_dir.resolve())


def test_releases_dir_inside_data_dir_is_rejected(tmp_path):
    env = _env(tmp_path)
    env["PANGGUAI_RELEASES_DIR"] = str(tmp_path / "data" / "releases")
    with pytest.raises(ConfigError, match="RELEASES_DIR"):
        Settings.from_env(env, base_dir=tmp_path)


def test_production_requires_https_upstream(tmp_path):
    env = _env(
        tmp_path,
        PANGGUAI_UPSTREAM_MODE="http",
        PANGGUAI_UPSTREAM_PROFILE_URL="http://example.invalid/profile",
    )
    with pytest.raises(ConfigError, match="https"):
        Settings.from_env(env, base_dir=tmp_path)
    env["PANGGUAI_ENV"] = "development"
    settings = Settings.from_env(env, base_dir=tmp_path)
    assert settings.upstream_mode == "profile"
    assert settings.upstream_configured is True


def test_production_rejects_http_official_base(tmp_path):
    env = _env(
        tmp_path,
        PANGGUAI_UPSTREAM_MODE="official",
        PANGGUAI_UPSTREAM_BASE_URL="http://example.invalid",
        PANGGUAI_UPSTREAM_APP_SECRET="synthetic",
    )
    with pytest.raises(ConfigError, match="https"):
        Settings.from_env(env, base_dir=tmp_path)


def test_official_without_secret_is_unconfigured_but_boots(tmp_path):
    env = _env(
        tmp_path,
        PANGGUAI_UPSTREAM_MODE="official",
        PANGGUAI_UPSTREAM_BASE_URL="https://userapi.qiekj.com",
        PANGGUAI_UPSTREAM_APP_SECRET="",
    )
    settings = Settings.from_env(env, base_dir=tmp_path)
    assert settings.upstream_app_secret is None
    assert settings.upstream_configured is False


def test_official_version_format_is_validated(tmp_path):
    env = _env(
        tmp_path,
        PANGGUAI_UPSTREAM_MODE="official",
        PANGGUAI_UPSTREAM_APP_SECRET="synthetic",
        PANGGUAI_UPSTREAM_VERSION="bad version&",
    )
    with pytest.raises(ConfigError, match="UPSTREAM_VERSION"):
        Settings.from_env(env, base_dir=tmp_path)


def test_admin_token_hash_format_is_enforced(tmp_path):
    env = _env(tmp_path, PANGGUAI_ADMIN_TOKEN_SHA256="not-a-hash")
    with pytest.raises(ConfigError, match="ADMIN_TOKEN_SHA256"):
        Settings.from_env(env, base_dir=tmp_path)


def test_refresh_ttl_must_exceed_access_ttl(tmp_path):
    env = _env(
        tmp_path,
        PANGGUAI_ACCESS_TOKEN_TTL_SECONDS="3600",
        PANGGUAI_REFRESH_TOKEN_TTL_SECONDS="3600",
    )
    with pytest.raises(ConfigError, match="REFRESH_TOKEN_TTL"):
        Settings.from_env(env, base_dir=tmp_path)


def test_invalid_boolean_is_rejected(tmp_path):
    env = _env(tmp_path, PANGGUAI_TRUST_PROXY="sometimes")
    with pytest.raises(ConfigError, match="TRUST_PROXY"):
        Settings.from_env(env, base_dir=tmp_path)


def test_package_allowlist_is_validated(tmp_path):
    env = _env(tmp_path, PANGGUAI_PACKAGE_ALLOWLIST="not-a-package")
    with pytest.raises(ConfigError, match="package"):
        Settings.from_env(env, base_dir=tmp_path)


def test_public_base_url_is_validated(tmp_path):
    env = _env(tmp_path, PANGGUAI_PUBLIC_BASE_URL="not-a-url")
    with pytest.raises(ConfigError, match="PUBLIC_BASE_URL"):
        Settings.from_env(env, base_dir=tmp_path)


def test_ensure_dirs_creates_layout(tmp_path):
    settings = Settings.from_env(_env(tmp_path), base_dir=tmp_path)
    settings.ensure_dirs()
    assert settings.data_dir.is_dir()
    assert settings.releases_dir.is_dir()


def test_hlc_future_limit_defaults_and_validation(tmp_path):
    settings = Settings.from_env({}, base_dir=tmp_path)
    assert settings.hlc_max_future_ms == 86_400_000
    for value in ("-1", "2592000001"):
        with pytest.raises(ConfigError, match="HLC_MAX_FUTURE_MS"):
            Settings.from_env(
                _env(tmp_path, PANGGUAI_HLC_MAX_FUTURE_MS=value), base_dir=tmp_path
            )
