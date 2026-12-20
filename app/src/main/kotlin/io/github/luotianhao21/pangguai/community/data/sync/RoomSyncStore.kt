package io.github.luotianhao21.pangguai.community.data.sync

import androidx.room.withTransaction
import io.github.luotianhao21.pangguai.community.data.local.db.FolderEntity
import io.github.luotianhao21.pangguai.community.data.local.db.HistoryEntity
import io.github.luotianhao21.pangguai.community.data.local.db.OutboxEntity
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.local.db.PlacementEntity
import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Room-backed [SyncStore].
 *
 * Apply policy (see [ConflictResolver]): a row is overwritten only when the local revision is
 * not newer and the row has no unsynced outbox change; a pushed batch (`afterPush = true`) is
 * always authoritative because the server has already merged it field-by-field.
 */
class RoomSyncStore(
    private val database: PangGuaiDatabase,
    private val accountKey: String,
    private val json: Json,
) : SyncStore {

    private val outboxDao = database.outboxDao()
    private val fieldHlcDao = database.fieldHlcDao()
    private val syncStateDao = database.syncStateDao()
    private val folderDao = database.folderDao()
    private val placementDao = database.placementDao()
    private val historyDao = database.historyDao()

    override suspend fun loadPending(limit: Int): List<PendingChange> =
        outboxDao.pending(accountKey, limit).map { it.toPendingChange() }

    override suspend fun acknowledge(changeIds: List<String>) {
        if (changeIds.isEmpty()) return
        outboxDao.ack(accountKey, changeIds)
    }

    override suspend fun recordFailure(changeId: String, errorKind: String) {
        outboxDao.recordFailure(accountKey, changeId, errorKind)
    }

    override suspend fun rebaseFutureHlc(limitMillis: Long, nowMillis: Long): Int =
        database.withTransaction {
            val outbox = outboxDao.rebaseFutureHlc(accountKey, limitMillis, nowMillis)
            val fields = fieldHlcDao.rebaseFutureHlc(accountKey, limitMillis, nowMillis)
            outbox + fields
        }

    override suspend fun pendingCount(): Int = outboxDao.pendingCount(accountKey)

    override suspend fun pendingFieldNames(entityType: SyncEntityType, entityId: String): Set<String> =
        outboxDao.forEntity(accountKey, entityType.wireName, entityId)
            .mapNotNull { entry -> entry.fieldsJson }
            .flatMap { fields ->
                runCatching {
                    (json.parseToJsonElement(fields) as JsonObject).keys
                }.getOrDefault(emptySet())
            }
            .toSet()

    override suspend fun localRevision(entityType: SyncEntityType, entityId: String): Long? =
        when (entityType) {
            SyncEntityType.FOLDER -> folderDao.find(accountKey, entityId)?.revision
            SyncEntityType.PLACEMENT -> placementDao.find(accountKey, entityId)?.revision
            SyncEntityType.HISTORY -> historyDao.find(accountKey, entityId)?.revision
        }

    override suspend fun applyRemoteRows(rows: RemoteRows, afterPush: Boolean): ApplyCounters =
        database.withTransaction {
            var applied = 0
            var keptLocal = 0
            var ignored = 0

            suspend fun shouldApply(entityType: SyncEntityType, entityId: String, revision: Long): ApplyDecision =
                if (afterPush) {
                    ApplyDecision.APPLY
                } else {
                    ConflictResolver.decide(
                        remoteRevision = revision,
                        localRevision = localRevision(entityType, entityId),
                        localPendingFields = pendingFieldNames(entityType, entityId),
                    )
                }

            for (row in rows.folders) {
                when (shouldApply(SyncEntityType.FOLDER, row.uuid, row.revision)) {
                    ApplyDecision.APPLY -> {
                        folderDao.upsert(row.toEntity())
                        applied += 1
                    }
                    ApplyDecision.KEEP_LOCAL_PENDING -> keptLocal += 1
                    ApplyDecision.IGNORE -> ignored += 1
                }
            }
            for (row in rows.placements) {
                when (shouldApply(SyncEntityType.PLACEMENT, row.uuid, row.revision)) {
                    ApplyDecision.APPLY -> {
                        placementDao.upsert(row.toEntity())
                        applied += 1
                    }
                    ApplyDecision.KEEP_LOCAL_PENDING -> keptLocal += 1
                    ApplyDecision.IGNORE -> ignored += 1
                }
            }
            for (row in rows.history) {
                when (shouldApply(SyncEntityType.HISTORY, row.uuid, row.revision)) {
                    ApplyDecision.APPLY -> {
                        historyDao.upsert(row.toEntity())
                        applied += 1
                    }
                    ApplyDecision.KEEP_LOCAL_PENDING -> keptLocal += 1
                    ApplyDecision.IGNORE -> ignored += 1
                }
            }

            ApplyCounters(applied = applied, keptLocal = keptLocal, ignored = ignored)
        }

    override suspend fun readCursor(): Long = syncStateDao.find(accountKey)?.cursor ?: 0L

    override suspend fun writeCursor(cursor: Long) {
        val existing = syncStateDao.find(accountKey)
        if (existing == null) {
            syncStateDao.upsert(
                io.github.luotianhao21.pangguai.community.data.local.db.SyncStateEntity(
                    accountKey = accountKey,
                    cursor = cursor,
                    serverRevision = cursor,
                    lastPullAtMillis = System.currentTimeMillis(),
                ),
            )
        } else {
            syncStateDao.updateCursor(accountKey, cursor, maxOf(cursor, existing.serverRevision))
            syncStateDao.markPulled(accountKey, System.currentTimeMillis())
        }
    }

    /** Records the per-field HLC of a local edit (contract §11.1). */
    suspend fun recordFieldHlc(
        entityType: SyncEntityType,
        entityId: String,
        fields: Collection<String>,
        hlc: HlcTimestamp,
    ) {
        if (fields.isEmpty()) return
        fieldHlcDao.upsertAll(
            fields.map { field ->
                io.github.luotianhao21.pangguai.community.data.local.db.FieldHlcEntity(
                    accountKey = accountKey,
                    entityType = entityType.wireName,
                    entityId = entityId,
                    field = field,
                    hlcWall = hlc.physicalMillis,
                    hlcCounter = hlc.logical,
                    hlcDevice = hlc.deviceId,
                )
            },
        )
    }

    private fun OutboxEntity.toPendingChange(): PendingChange = PendingChange(
        changeId = changeId,
        entityType = SyncEntityType.fromWire(entityType) ?: SyncEntityType.FOLDER,
        entityId = entityId,
        hlc = HlcTimestamp(hlcWall, hlcCounter, hlcDevice),
        deleted = deleted,
        fieldsJson = fieldsJson,
        createdAtMillis = createdAtMillis,
        attemptCount = attemptCount,
        lastError = lastError,
    )

    private fun RemoteFolderRow.toEntity(): FolderEntity = FolderEntity(
        accountKey = accountKey,
        uuid = uuid,
        name = name,
        icon = icon,
        sortRank = sortRank,
        deleted = deleted,
        revision = revision,
        updatedAtMillis = System.currentTimeMillis(),
    )

    private fun RemotePlacementRow.toEntity(): PlacementEntity = PlacementEntity(
        accountKey = accountKey,
        uuid = uuid,
        folderUuid = folderUuid,
        deviceKey = deviceKey,
        rawName = rawName,
        note = note,
        deviceType = deviceType,
        sortRank = sortRank,
        lastSeenAt = lastSeenAt,
        deleted = deleted,
        revision = revision,
        updatedAtMillis = System.currentTimeMillis(),
    )

    private fun RemoteHistoryRow.toEntity(): HistoryEntity = HistoryEntity(
        accountKey = accountKey,
        uuid = uuid,
        deviceKey = deviceKey,
        rawName = rawName,
        deviceType = deviceType,
        lastSeenAt = lastSeenAt,
        deleted = deleted,
        revision = revision,
        updatedAtMillis = System.currentTimeMillis(),
    )
}

/** Maps domain rows to the wire DTO; kept here so repositories do not depend on kotlinx.json. */
fun PendingChange.toPushChange(json: Json): PushChange = PushChange(
    entityType = entityType,
    uuid = entityId,
    hlc = hlc,
    deleted = if (deleted) true else null,
    fieldsJson = fieldsJson,
)

/** Builds the outbox row for one field-level local change. */
fun outboxEntry(
    accountKey: String,
    changeId: String,
    entityType: SyncEntityType,
    entityId: String,
    hlc: HlcTimestamp,
    deleted: Boolean,
    fields: Map<String, String?>,
    json: Json,
    nowMillis: Long,
): OutboxEntity {
    val fieldsJson = if (deleted || fields.isEmpty()) {
        null
    } else {
        val builder = JsonObject(emptyMap())
        val content = buildMap<String, kotlinx.serialization.json.JsonElement> {
            fields.forEach { (key, value) ->
                put(
                    key,
                    if (value == null) kotlinx.serialization.json.JsonNull else kotlinx.serialization.json.JsonPrimitive(value),
                )
            }
        }
        JsonObject(content).toString().ifBlank { builder.toString() }
    }
    return OutboxEntity(
        accountKey = accountKey,
        changeId = changeId,
        entityType = entityType.wireName,
        entityId = entityId,
        hlcWall = hlc.physicalMillis,
        hlcCounter = hlc.logical,
        hlcDevice = hlc.deviceId,
        deleted = deleted,
        fieldsJson = fieldsJson,
        createdAtMillis = nowMillis,
    )
}
