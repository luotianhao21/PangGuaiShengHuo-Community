"""HLC last-writer-wins sync for folders, home placements and history.

Semantics (frozen in ``docs/contracts/sync.md``):

* every entity is identified by a client-generated UUID and partitioned by
  account; UUIDs never leak across accounts;
* every mutated field, including the tombstone flag, carries its own HLC;
  a field is only overwritten by a strictly greater ``(wall, counter,
  deviceId)`` stamp, so concurrent edits of *different* fields merge;
* a change that advances nothing is reported as ``duplicate``/``stale`` and
  does not consume a server revision (retry-safe);
* the server owns a per-account monotonic ``revision`` used as the pull cursor;
* tombstones are synced, and history tombstones can be revived by a greater HLC;
* placements that point at a missing or deleted folder are normalised to the
  home root with a server-issued stamp that beats every stored stamp.
"""

from __future__ import annotations

import json
import math
import re
import uuid as uuid_module
from dataclasses import dataclass
from typing import Any, Iterable, Mapping

from sqlalchemy import and_, or_, select, update
from sqlalchemy.orm import Session

from . import clock, hlc
from .config import Settings
from .errors import PayloadTooLarge, UnprocessableEntity
from .models import Folder, HistoryEntry, Placement, SyncState, User

FOLDER = "folder"
PLACEMENT = "placement"
HISTORY = "history"
ENTITIES: tuple[str, ...] = (FOLDER, PLACEMENT, HISTORY)

ENTITY_MODELS: dict[str, type[Folder] | type[Placement] | type[HistoryEntry]] = {
    FOLDER: Folder,
    PLACEMENT: Placement,
    HISTORY: HistoryEntry,
}

DEVICE_KEY_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$")
TOKEN_RE = re.compile(r"^[a-z][a-z0-9_]{0,31}$")
ICON_RE = re.compile(r"^[a-z0-9][a-z0-9_.-]{0,31}$")
DEVICE_TYPE_RE = re.compile(r"^[a-z][a-z0-9_]{0,31}$")
CONTROL_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")

TOMBSTONE_FIELD = "__deleted"


# ---------------------------------------------------------------------------
# Field specifications
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class FieldSpec:
    name: str
    attr: str
    kind: str
    max_chars: int = 0
    required_on_create: bool = False
    default: Any = None


FOLDER_FIELDS: dict[str, FieldSpec] = {
    "name": FieldSpec("name", "name", "text", max_chars=80, required_on_create=True, default=""),
    "icon": FieldSpec("icon", "icon", "icon", max_chars=32, default=None),
    "sortRank": FieldSpec("sortRank", "sort_rank", "number", default=0.0),
}
PLACEMENT_FIELDS: dict[str, FieldSpec] = {
    "folderUuid": FieldSpec("folderUuid", "folder_uuid", "uuid", default=None),
    "deviceKey": FieldSpec(
        "deviceKey", "device_key", "device_key", max_chars=128, required_on_create=True, default=""
    ),
    "rawName": FieldSpec(
        "rawName", "raw_name", "text", max_chars=120, required_on_create=True, default=""
    ),
    "note": FieldSpec("note", "note", "note", max_chars=200, default=None),
    "deviceType": FieldSpec("deviceType", "device_type", "device_type", max_chars=32, default="unknown"),
    "sortRank": FieldSpec("sortRank", "sort_rank", "number", default=0.0),
    "lastSeenAt": FieldSpec("lastSeenAt", "last_seen_at", "timestamp", default=None),
}
HISTORY_FIELDS: dict[str, FieldSpec] = {
    "deviceKey": FieldSpec(
        "deviceKey", "device_key", "device_key", max_chars=128, required_on_create=True, default=""
    ),
    "rawName": FieldSpec(
        "rawName", "raw_name", "text", max_chars=120, required_on_create=True, default=""
    ),
    "deviceType": FieldSpec("deviceType", "device_type", "device_type", max_chars=32, default="unknown"),
    "lastSeenAt": FieldSpec("lastSeenAt", "last_seen_at", "timestamp", default=None),
}
FIELD_SPECS: dict[str, dict[str, FieldSpec]] = {
    FOLDER: FOLDER_FIELDS,
    PLACEMENT: PLACEMENT_FIELDS,
    HISTORY: HISTORY_FIELDS,
}


# ---------------------------------------------------------------------------
# Validation helpers
# ---------------------------------------------------------------------------
def _invalid(message: str, **details: Any) -> UnprocessableEntity:
    return UnprocessableEntity(message, code="validation_failed", details=details or None)


def _reject_unknown(mapping: Mapping[str, Any], allowed: Iterable[str], *, context: str) -> None:
    unknown = sorted(set(mapping) - set(allowed))
    if unknown:
        raise UnprocessableEntity(
            f"unknown field(s) in {context}: {', '.join(unknown)}",
            code="unknown_field",
            details={"context": context, "fields": unknown},
        )


def parse_uuid(value: Any, *, context: str = "uuid") -> str:
    if not isinstance(value, str) or len(value) > 64:
        raise _invalid(f"{context} must be a UUID string", field=context)
    try:
        parsed = uuid_module.UUID(value)
    except (ValueError, AttributeError, TypeError) as exc:
        raise _invalid(f"{context} must be a UUID string", field=context) from exc
    return str(parsed)


def _check_text(value: Any, *, spec: FieldSpec, field_name: str) -> str:
    if not isinstance(value, str):
        raise _invalid(f"{field_name} must be a string", field=field_name)
    if len(value) > spec.max_chars:
        raise _invalid(
            f"{field_name} exceeds {spec.max_chars} characters",
            field=field_name,
            maxChars=spec.max_chars,
        )
    if CONTROL_RE.search(value):
        raise _invalid(f"{field_name} contains control characters", field=field_name)
    if not value.strip():
        raise _invalid(f"{field_name} must not be empty", field=field_name)
    return value


def _normalise_value(entity: str, spec: FieldSpec, value: Any) -> Any:
    """Validate and canonicalise one field value; ``None`` clears nullable fields."""
    name = spec.name
    if value is None:
        if spec.kind == "timestamp" or spec.kind in {"icon", "note", "uuid"}:
            return None
        raise _invalid(f"{name} must not be null", field=name)
    if spec.kind == "text":
        return _check_text(value, spec=spec, field_name=name)
    if spec.kind == "note":
        if not isinstance(value, str):
            raise _invalid("note must be a string or null", field=name)
        if len(value) > spec.max_chars:
            raise _invalid(f"note exceeds {spec.max_chars} characters", field=name)
        if CONTROL_RE.search(value):
            raise _invalid("note contains control characters", field=name)
        return value if value.strip() else None
    if spec.kind == "icon":
        if not isinstance(value, str):
            raise _invalid("icon must be a string or null", field=name)
        if not value:
            return None
        if not ICON_RE.match(value):
            raise _invalid(
                "icon must match ^[a-z0-9][a-z0-9_.-]{0,31}$", field=name
            )
        return value
    if spec.kind == "device_key":
        if not isinstance(value, str) or not DEVICE_KEY_RE.match(value):
            raise _invalid(
                "deviceKey must match ^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$", field=name
            )
        return value
    if spec.kind == "device_type":
        if not isinstance(value, str) or not DEVICE_TYPE_RE.match(value):
            raise _invalid(
                "deviceType must match ^[a-z][a-z0-9_]{0,31}$", field=name
            )
        return value
    if spec.kind == "number":
        if isinstance(value, bool) or not isinstance(value, (int, float)):
            raise _invalid(f"{name} must be a number", field=name)
        if not math.isfinite(float(value)) or abs(float(value)) > 1e9:
            raise _invalid(f"{name} is out of range", field=name)
        return float(value)
    if spec.kind == "timestamp":
        if isinstance(value, bool) or not isinstance(value, int):
            raise _invalid(f"{name} must be an integer (unix milliseconds)", field=name)
        if not 0 <= value <= hlc.MAX_WALL:
            raise _invalid(f"{name} is out of range", field=name)
        return value
    if spec.kind == "uuid":
        return parse_uuid(value, context=name)
    raise AssertionError(f"unhandled field kind: {spec.kind}")  # pragma: no cover


def _canonical(value: Any) -> str:
    return json.dumps(value, sort_keys=True, ensure_ascii=False, separators=(",", ":"), default=str)


# ---------------------------------------------------------------------------
# Parsed change objects
# ---------------------------------------------------------------------------
@dataclass
class ParsedChange:
    entity: str
    uuid: str
    stamp: hlc.HLC
    deleted: bool | None
    fields: dict[str, Any]


def parse_push_payload(payload: Mapping[str, Any], settings: Settings) -> tuple[str, list[ParsedChange]]:
    if not isinstance(payload, Mapping):
        raise _invalid("request body must be a JSON object")
    _reject_unknown(payload, {"deviceId", "changes"}, context="body")
    if "deviceId" not in payload:
        raise _invalid("deviceId is required", field="deviceId")
    device_id = payload["deviceId"]
    if not isinstance(device_id, str) or not hlc.DEVICE_ID_RE.match(device_id):
        raise _invalid(
            "deviceId must match ^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$", field="deviceId"
        )
    changes = payload.get("changes")
    if not isinstance(changes, list):
        raise _invalid("changes must be an array", field="changes")
    if len(changes) > settings.sync_max_changes:
        raise _invalid(
            f"at most {settings.sync_max_changes} changes are accepted per push",
            field="changes",
            maxChanges=settings.sync_max_changes,
        )
    now_ms = clock.now_ms()
    parsed: list[ParsedChange] = []
    for index, raw in enumerate(changes):
        context = f"changes[{index}]"
        if not isinstance(raw, Mapping):
            raise _invalid("change must be an object", index=index)
        _reject_unknown(raw, {"entity", "uuid", "hlc", "deleted", "fields"}, context=context)
        entity = raw.get("entity")
        if entity not in ENTITIES:
            raise _invalid(f"entity must be one of {', '.join(ENTITIES)}", index=index)
        change_uuid = parse_uuid(raw.get("uuid"), context=f"{context}.uuid")
        try:
            stamp = hlc.parse_hlc(
                raw.get("hlc"),
                now_ms=now_ms,
                max_future_ms=settings.hlc_max_future_ms,
            )
        except hlc.ClockSkewError as exc:
            raise UnprocessableEntity(
                "hlc.wall is too far in the future",
                code="clock_skew",
                details={
                    "index": index,
                    "serverTimeMs": exc.now_ms,
                    "maxFutureOffsetMs": exc.max_future_ms,
                },
            ) from exc
        except hlc.HlcError as exc:
            raise _invalid(str(exc), index=index) from exc

        deleted: bool | None = None
        if "deleted" in raw:
            if not isinstance(raw["deleted"], bool):
                raise _invalid("deleted must be a boolean", index=index)
            deleted = raw["deleted"]

        fields_raw = raw.get("fields", {})
        if not isinstance(fields_raw, Mapping):
            raise _invalid("fields must be an object", index=index)
        specs = FIELD_SPECS[entity]
        _reject_unknown(fields_raw, specs.keys(), context=f"{context}.fields")
        fields: dict[str, Any] = {}
        for name, value in fields_raw.items():
            fields[name] = _normalise_value(entity, specs[name], value)

        if deleted is True and fields:
            raise UnprocessableEntity(
                "a tombstone must not carry field updates",
                code="deleted_with_fields",
                details={"index": index},
            )
        if deleted is None and not fields:
            raise _invalid("change must contain fields or deleted", index=index)
        if deleted is False and not fields:
            raise _invalid("change with deleted=false must also contain fields", index=index)

        parsed.append(
            ParsedChange(entity=entity, uuid=change_uuid, stamp=stamp, deleted=deleted, fields=fields)
        )
    return device_id, parsed


# ---------------------------------------------------------------------------
# Revision allocation
# ---------------------------------------------------------------------------
def _allocate_revisions(session: Session, user_id: int, count: int) -> list[int]:
    if count <= 0:
        return []
    state = session.get(SyncState, user_id)
    if state is None:
        state = SyncState(user_id=user_id, revision=0, updated_at=clock.now_ts())
        session.add(state)
        session.flush()
    stmt = (
        update(SyncState)
        .where(SyncState.user_id == user_id)
        .values(revision=SyncState.revision + count, updated_at=clock.now_ts())
        .returning(SyncState.revision)
        .execution_options(synchronize_session=False)
    )
    total = int(session.execute(stmt).scalar_one())
    return list(range(total - count + 1, total + 1))


# ---------------------------------------------------------------------------
# Push
# ---------------------------------------------------------------------------
@dataclass
class _Applied:
    entity: str
    uuid: str
    row: Any
    applied: bool
    reason: str | None
    created: bool
    normalized: bool = False


def _spec_default(spec: FieldSpec) -> Any:
    return spec.default


def _apply_change(
    session: Session, user: User, change: ParsedChange
) -> _Applied:
    model = ENTITY_MODELS[change.entity]
    specs = FIELD_SPECS[change.entity]
    row = session.scalar(
        select(model).where(model.user_id == user.id, model.uuid == change.uuid)
    )

    created = row is None
    if created:
        if change.deleted is not True:
            missing = [
                spec.name
                for spec in specs.values()
                if spec.required_on_create and spec.name not in change.fields
            ]
            if missing:
                raise _invalid(
                    f"missing required field(s) for new {change.entity}: {', '.join(missing)}",
                    uuid=change.uuid,
                    fields=missing,
                )
        row = model(user_id=user.id, uuid=change.uuid, revision=0, field_hlc={})
        for spec in specs.values():
            setattr(row, spec.attr, _spec_default(spec))
        session.add(row)

    stamps: dict[str, Any] = dict(row.field_hlc or {})
    stamps_changed = False
    applied_any = created
    saw_older = False
    saw_lower_tie = False

    for name, value in change.fields.items():
        spec = specs[name]
        stored = hlc.from_stamp(stamps.get(name))
        current = getattr(row, spec.attr)
        if stored is None:
            setattr(row, spec.attr, value)
            stamps[name] = hlc.to_stamp(change.stamp)
            stamps_changed = True
            applied_any = True
            continue
        order = hlc.compare(change.stamp, stored)
        if order > 0:
            setattr(row, spec.attr, value)
            stamps[name] = hlc.to_stamp(change.stamp)
            stamps_changed = True
            applied_any = True
        elif order == 0:
            if _canonical(value) == _canonical(current):
                continue
            if _canonical(value) > _canonical(current):
                # Deterministic convergence for an exact HLC tie with
                # different payloads: the greater canonical JSON wins.
                setattr(row, spec.attr, value)
                applied_any = True
            else:
                saw_lower_tie = True
        else:
            saw_older = True

    if change.deleted is not None:
        stored = hlc.from_stamp(stamps.get(TOMBSTONE_FIELD))
        if stored is None:
            row.deleted = change.deleted
            stamps[TOMBSTONE_FIELD] = hlc.to_stamp(change.stamp)
            stamps_changed = True
            applied_any = True
        else:
            order = hlc.compare(change.stamp, stored)
            if order > 0:
                row.deleted = change.deleted
                stamps[TOMBSTONE_FIELD] = hlc.to_stamp(change.stamp)
                stamps_changed = True
                applied_any = True
            elif order == 0 and bool(row.deleted) != change.deleted:
                if _canonical(change.deleted) > _canonical(bool(row.deleted)):
                    row.deleted = change.deleted
                    applied_any = True
                else:
                    saw_lower_tie = True
            elif order < 0:
                saw_older = True

    if stamps_changed:
        row.field_hlc = stamps
    if applied_any:
        row.updated_at = clock.now_ts()

    reason: str | None = None
    if not applied_any:
        reason = "stale" if (saw_older and not saw_lower_tie) else "duplicate"
        if saw_older:
            reason = "stale"
    return _Applied(
        entity=change.entity,
        uuid=change.uuid,
        row=row,
        applied=applied_any,
        reason=reason,
        created=created,
    )


def _normalise_folders(session: Session, user: User, settings: Settings) -> list[dict[str, Any]]:
    """Move placements referencing a missing/deleted folder back to the root."""
    stale = session.scalars(
        select(Placement)
        .outerjoin(
            Folder,
            and_(Folder.user_id == Placement.user_id, Folder.uuid == Placement.folder_uuid),
        )
        .where(
            Placement.user_id == user.id,
            Placement.folder_uuid.is_not(None),
            or_(Folder.id.is_(None), Folder.deleted.is_(True)),
        )
        .order_by(Placement.uuid)
    ).all()
    if not stale:
        return []

    folder_uuids = {row.folder_uuid for row in stale}
    known = {
        folder.uuid: folder
        for folder in session.scalars(
            select(Folder).where(
                Folder.user_id == user.id, Folder.uuid.in_(sorted(folder_uuids))
            )
        )
    }
    normalised: list[dict[str, Any]] = []
    per_row_floor: dict[int, int] = {}
    for row in stale:
        stamps = dict(row.field_hlc or {})
        best = hlc.max_stamp(stamps.values())
        per_row_floor[row.id] = best[0] if best else 0

    for row in stale:
        folder = known.get(row.folder_uuid or "")
        reason = "folder_deleted" if folder is not None else "folder_missing"
        stamp = hlc.server_hlc(settings.server_device_id, floor_wall=per_row_floor[row.id])
        stamps = dict(row.field_hlc or {})
        stamps["folderUuid"] = hlc.to_stamp(stamp)
        row.field_hlc = stamps
        previous = row.folder_uuid
        row.folder_uuid = None
        row.updated_at = clock.now_ts()
        normalised.append(
            {
                "entity": PLACEMENT,
                "uuid": row.uuid,
                "field": "folderUuid",
                "from": previous,
                "to": None,
                "reason": reason,
            }
        )
    return normalised


def apply_push(
    session: Session, settings: Settings, user: User, payload: Mapping[str, Any]
) -> dict[str, Any]:
    device_id, changes = parse_push_payload(payload, settings)

    applied_rows: list[_Applied] = []
    for change in changes:
        applied_rows.append(_apply_change(session, user, change))

    normalised_entries = _normalise_folders(session, user, settings)

    # Allocate one revision per distinct row that actually changed.
    ordered_rows: list[Any] = []
    seen_ids: set[int] = set()
    for item in applied_rows:
        if item.applied and id(item.row) not in seen_ids:
            seen_ids.add(id(item.row))
            ordered_rows.append(item.row)
    for entry in normalised_entries:
        row = session.scalar(
            select(Placement).where(
                Placement.user_id == user.id, Placement.uuid == entry["uuid"]
            )
        )
        if row is not None and id(row) not in seen_ids:
            seen_ids.add(id(row))
            ordered_rows.append(row)

    revisions = _allocate_revisions(session, user.id, len(ordered_rows))
    revision_by_id: dict[int, int] = {}
    for row, revision in zip(ordered_rows, revisions):
        row.revision = revision
        revision_by_id[id(row)] = revision

    results = []
    touched: dict[str, dict[str, Any]] = {FOLDER: {}, PLACEMENT: {}, HISTORY: {}}
    for item in applied_rows:
        revision = revision_by_id.get(id(item.row), item.row.revision)
        result: dict[str, Any] = {
            "entity": item.entity,
            "uuid": item.uuid,
            "applied": item.applied,
            "revision": revision,
        }
        if not item.applied:
            result["reason"] = item.reason or "duplicate"
        results.append(result)
        touched[item.entity][item.uuid] = item.row

    for entry in normalised_entries:
        row = session.scalar(
            select(Placement).where(
                Placement.user_id == user.id, Placement.uuid == entry["uuid"]
            )
        )
        if row is not None:
            touched[PLACEMENT][row.uuid] = row

    session.flush()
    server_revision = current_revision(session, user.id)

    return {
        "deviceId": device_id,
        "serverRevision": server_revision,
        "results": results,
        "normalized": normalised_entries,
        "entities": {
            "folders": [entity_payload(FOLDER, row) for row in touched[FOLDER].values()],
            "placements": [entity_payload(PLACEMENT, row) for row in touched[PLACEMENT].values()],
            "history": [entity_payload(HISTORY, row) for row in touched[HISTORY].values()],
        },
    }


# ---------------------------------------------------------------------------
# Pull
# ---------------------------------------------------------------------------
@dataclass(frozen=True)
class PullArgs:
    since: int
    limit: int
    entities: tuple[str, ...]


def parse_pull_args(args: Mapping[str, str], settings: Settings) -> PullArgs:
    raw_since = args.get("since", "0")
    try:
        since = int(raw_since)
    except (TypeError, ValueError) as exc:
        raise UnprocessableEntity(
            "since must be a non-negative integer", code="validation_failed", details={"field": "since"}
        ) from exc
    if since < 0:
        raise UnprocessableEntity(
            "since must be a non-negative integer", code="validation_failed", details={"field": "since"}
        )

    raw_limit = args.get("limit", "500")
    try:
        limit = int(raw_limit)
    except (TypeError, ValueError) as exc:
        raise UnprocessableEntity(
            "limit must be an integer between 1 and 1000",
            code="validation_failed",
            details={"field": "limit"},
        ) from exc
    if not 1 <= limit <= 1000:
        raise UnprocessableEntity(
            "limit must be an integer between 1 and 1000",
            code="validation_failed",
            details={"field": "limit"},
        )

    raw_entities = args.get("entity")
    if raw_entities:
        entities = tuple(part.strip() for part in raw_entities.split(",") if part.strip())
        unknown = [part for part in entities if part not in ENTITIES]
        if unknown or not entities:
            raise UnprocessableEntity(
                "entity must be a comma separated subset of folder,placement,history",
                code="validation_failed",
                details={"field": "entity", "unknown": unknown},
            )
    else:
        entities = ENTITIES
    return PullArgs(since=since, limit=limit, entities=entities)


def pull_changes(
    session: Session, user: User, args: PullArgs
) -> dict[str, Any]:
    rows: list[tuple[str, Any]] = []
    for entity in args.entities:
        model = ENTITY_MODELS[entity]
        stmt = (
            select(model)
            .where(model.user_id == user.id, model.revision > args.since)
            .order_by(model.revision.asc())
            .limit(args.limit + 1)
        )
        rows.extend((entity, row) for row in session.scalars(stmt))
    rows.sort(key=lambda pair: int(pair[1].revision))

    has_more = len(rows) > args.limit
    page = rows[: args.limit]
    next_cursor = int(page[-1][1].revision) if page else args.since

    payload: dict[str, Any] = {
        "serverRevision": current_revision(session, user.id),
        "since": args.since,
        "nextCursor": next_cursor,
        "hasMore": has_more,
    }
    for entity in ENTITIES:
        key = {FOLDER: "folders", PLACEMENT: "placements", HISTORY: "history"}[entity]
        payload[key] = [entity_payload(entity, row) for kind, row in page if kind == entity]
    return payload


def current_revision(session: Session, user_id: int) -> int:
    value = session.scalar(select(SyncState.revision).where(SyncState.user_id == user_id))
    return int(value) if value is not None else 0


# ---------------------------------------------------------------------------
# Canonical wire representation
# ---------------------------------------------------------------------------
def entity_payload(entity: str, row: Any) -> dict[str, Any]:
    if entity == FOLDER:
        return {
            "entity": FOLDER,
            "uuid": row.uuid,
            "name": row.name,
            "icon": row.icon,
            "sortRank": row.sort_rank,
            "deleted": bool(row.deleted),
            "revision": int(row.revision),
            "updatedAt": clock.to_iso(row.updated_at),
        }
    if entity == PLACEMENT:
        return {
            "entity": PLACEMENT,
            "uuid": row.uuid,
            "folderUuid": row.folder_uuid,
            "deviceKey": row.device_key,
            "rawName": row.raw_name,
            "note": row.note,
            "deviceType": row.device_type,
            "sortRank": row.sort_rank,
            "lastSeenAt": row.last_seen_at,
            "deleted": bool(row.deleted),
            "revision": int(row.revision),
            "updatedAt": clock.to_iso(row.updated_at),
        }
    if entity == HISTORY:
        return {
            "entity": HISTORY,
            "uuid": row.uuid,
            "deviceKey": row.device_key,
            "rawName": row.raw_name,
            "deviceType": row.device_type,
            "lastSeenAt": row.last_seen_at,
            "deleted": bool(row.deleted),
            "revision": int(row.revision),
            "updatedAt": clock.to_iso(row.updated_at),
        }
    raise AssertionError(f"unknown entity: {entity}")  # pragma: no cover


def enforce_body_size(raw: bytes, settings: Settings) -> None:
    if len(raw) > settings.sync_max_bytes:
        raise PayloadTooLarge(
            f"sync payload exceeds {settings.sync_max_bytes} bytes",
            details={"maxBytes": settings.sync_max_bytes, "bytes": len(raw)},
        )
