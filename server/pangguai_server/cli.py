"""Operator CLI: migration, admin token hashing and release management.

Examples::

    python -m pangguai_server db upgrade
    python -m pangguai_server admin-hash '<token>'
    python -m pangguai_server releases publish --file app-release.apk \\
        --platform android --channel stable --notes "first community build"
    python -m pangguai_server releases list
    python -m pangguai_server releases yank --id 3 --reason "broken build"
    python -m pangguai_server releases verify --id 3

The CLI talks straight to the local SQLite database (no HTTP, no admin token),
which is what an operator needs right after a deployment.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path
from typing import Sequence

from sqlalchemy import inspect as sa_inspect

from . import __version__, migrate
from .app import create_app
from .config import ConfigError, Settings
from .db import Database
from .errors import ApiError
from .releases import list_releases, publish_release, release_payload, verify_release_file, yank_release, restore_release


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="pangguai-server",
        description=f"PangGuai community server operator CLI (version {__version__})",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    db = sub.add_parser("db", help="database migrations")
    db_sub = db.add_subparsers(dest="db_command", required=True)
    upgrade = db_sub.add_parser("upgrade", help="apply migrations")
    upgrade.add_argument("revision", nargs="?", default="head")
    db_sub.add_parser("current", help="show the current revision")

    admin_hash = sub.add_parser(
        "admin-hash", help="print the SHA-256 that PANGGUAI_ADMIN_TOKEN_SHA256 expects"
    )
    admin_hash.add_argument("token", help="admin bearer token (not stored or echoed back)")
    admin_hash.add_argument("--json", action="store_true", help="print JSON instead of env syntax")

    releases = sub.add_parser("releases", help="publish / list / yank / restore APKs")
    rel = releases.add_subparsers(dest="release_command", required=True)

    publish = rel.add_parser("publish", help="validate an APK and publish it")
    publish.add_argument("--file", required=True, help="path to the APK")
    publish.add_argument("--platform", default="android")
    publish.add_argument("--channel", default="stable")
    publish.add_argument("--version-name", default=None, help="optional cross-check of versionName")
    publish.add_argument("--version-code", type=int, default=None, help="optional cross-check")
    publish.add_argument("--notes", default=None)
    publish.add_argument("--sha256", default=None, help="optional expected digest")
    publish.add_argument("--published-by", default="cli")

    listing = rel.add_parser("list", help="list releases")
    listing.add_argument("--platform", default=None)
    listing.add_argument("--channel", default=None)
    listing.add_argument("--no-yanked", action="store_true", help="hide yanked releases")
    listing.add_argument("--json", action="store_true")

    yank = rel.add_parser("yank", help="mark a release as withdrawn")
    yank.add_argument("--id", type=int, required=True, dest="release_id")
    yank.add_argument("--reason", default=None)

    restore = rel.add_parser("restore", help="restore a yanked release")
    restore.add_argument("--id", type=int, required=True, dest="release_id")

    verify = rel.add_parser("verify", help="re-hash the stored artifact")
    verify.add_argument("--id", type=int, required=True, dest="release_id")

    return parser


def _settings() -> Settings:
    return Settings.from_env()


def _database(settings: Settings) -> tuple[object, Database]:
    app = create_app(settings)
    database: Database = app.extensions["pangguai_db"]
    return app, database


def _require_schema(database: Database) -> None:
    assert database.engine is not None
    if not sa_inspect(database.engine).has_table("releases"):
        raise ConfigError(
            "database schema is missing; run 'python -m pangguai_server db upgrade' first"
        )


def _print_release(release, settings: Settings) -> None:
    payload = release_payload(release, settings)
    state = "yanked" if payload["yanked"] else "active"
    print(
        f"id={payload['id']} {payload['platform']}/{payload['channel']} "
        f"version={payload['versionName']}({payload['versionCode']}) "
        f"size={payload['size']} sha256={payload['sha256'][:16]}... {state}"
    )


def main(argv: Sequence[str] | None = None) -> int:
    parser = _build_parser()
    args = parser.parse_args(argv)

    try:
        if args.command == "admin-hash":
            token = args.token
            if not token:
                print("error: token must not be empty", file=sys.stderr)
                return 2
            digest = hashlib.sha256(token.encode("utf-8")).hexdigest()
            if args.json:
                print(json.dumps({"sha256": digest}))
            else:
                print(f"PANGGUAI_ADMIN_TOKEN_SHA256={digest}")
            return 0

        settings = _settings()
        settings.ensure_dirs()

        if args.command == "db":
            if args.db_command == "upgrade":
                migrate.upgrade(settings.database_url, args.revision)
                print(f"database upgraded to {args.revision}")
            else:
                migrate.current(settings.database_url)
            return 0

        app, database = _database(settings)
        try:
            _require_schema(database)
            if args.command == "releases":
                with database.session_scope() as session:
                    if args.release_command == "publish":
                        path = Path(args.file).expanduser()
                        if not path.is_file():
                            print(f"error: file not found: {path}", file=sys.stderr)
                            return 2
                        with path.open("rb") as handle:
                            release = publish_release(
                                session,
                                settings,
                                handle,
                                platform=args.platform,
                                channel=args.channel,
                                version_name=args.version_name,
                                version_code=args.version_code,
                                notes=args.notes,
                                expected_sha256=args.sha256,
                                published_by=args.published_by,
                            )
                        _print_release(release, settings)
                    elif args.release_command == "list":
                        items = list_releases(
                            session,
                            platform=args.platform,
                            channel=args.channel,
                            include_yanked=not args.no_yanked,
                        )
                        if args.json:
                            print(
                                json.dumps(
                                    [release_payload(item, settings) for item in items], indent=2
                                )
                            )
                        elif not items:
                            print("no releases")
                        else:
                            for item in items:
                                _print_release(item, settings)
                    elif args.release_command == "yank":
                        release = yank_release(session, args.release_id, args.reason)
                        _print_release(release, settings)
                    elif args.release_command == "restore":
                        release = restore_release(session, args.release_id)
                        _print_release(release, settings)
                    elif args.release_command == "verify":
                        from .releases import get_release

                        release = get_release(session, args.release_id)
                        ok, actual = verify_release_file(settings, release)
                        if ok:
                            print(f"verified id={release.id} sha256={actual}")
                            return 0
                        print(
                            f"error: digest mismatch id={release.id} "
                            f"expected={release.sha256} actual={actual}",
                            file=sys.stderr,
                        )
                        return 1
            return 0
        finally:
            database.dispose()
    except ApiError as exc:
        print(f"error: {exc.code}: {exc.message}", file=sys.stderr)
        return 1
    except ConfigError as exc:
        print(f"error: configuration: {exc}", file=sys.stderr)
        return 2


if __name__ == "__main__":  # pragma: no cover
    sys.exit(main())
