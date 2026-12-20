package io.github.luotianhao21.pangguai.community.data.repository

import androidx.room.withTransaction
import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp
import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.id.IdGenerator
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.data.local.db.FieldHlcEntity
import io.github.luotianhao21.pangguai.community.data.local.db.FolderEntity
import io.github.luotianhao21.pangguai.community.data.local.db.HistoryEntity
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.local.db.PlacementEntity
import io.github.luotianhao21.pangguai.community.data.sync.SyncEntityType
import io.github.luotianhao21.pangguai.community.data.sync.outboxEntry
import io.github.luotianhao21.pangguai.community.domain.home.Folder
import io.github.luotianhao21.pangguai.community.domain.home.HistoryEntry
import io.github.luotianhao21.pangguai.community.domain.home.Placement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Writes one local change and its outbox row in a single transaction.
 *
 * Callers pass **only the fields that changed** because the server merges field-by-field
 * (`docs/contracts/sync.md` §4). The HLC is generated once and reused for the row write and the
 * outbox entry, so a retry keeps byte-identical content.
 */
class ChangeWriter(
    private val database: PangGuaiDatabase,
    private val json: Json,
    private val ids: IdGenerator,
    private val time: TimeProvider,
) {

    suspend fun enqueue(
        accountKey: String,
        clock: HybridLogicalClock,
        entityType: SyncEntityType,
        entityId: String,
        deleted: Boolean = false,
        fields: Map<String, String?> = emptyMap(),
        localWrite: suspend () -> Unit,
    ): HlcTimestamp {
        val hlc = clock.tick()
        val now = time.nowMillis()
        database.withTransaction {
            localWrite()
            database.outboxDao().enqueue(
                outboxEntry(
                    accountKey = accountKey,
                    changeId = ids.newId(),
                    entityType = entityType,
                    entityId = entityId,
                    hlc = hlc,
                    deleted = deleted,
                    fields = fields,
                    json = json,
                    nowMillis = now,
                ),
            )
            if (!deleted && fields.isNotEmpty()) {
                database.fieldHlcDao().upsertAll(
                    fields.keys.map { field ->
                        FieldHlcEntity(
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
        }
        return hlc
    }

    /** Convenience for callers that need a JSON object string (e.g. fixtures/tests). */
    fun fieldsToJson(fields: Map<String, String?>): String = JsonObject(
        fields.mapValues { (_, value) -> if (value == null) JsonNull else JsonPrimitive(value) },
    ).toString()
}

/**
 * Lazily seeded HLC per account.
 *
 * On first use the clock starts at `max(now, highest field HLC already stored)`, so a process
 * restart can never emit a timestamp smaller than one already written by this install.
 */
class HlcProvider(
    private val deviceIdProvider: suspend () -> String,
    private val time: TimeProvider,
    private val database: PangGuaiDatabase,
) {
    private val clocks = mutableMapOf<String, HybridLogicalClock>()

    suspend fun clockFor(accountKey: String): HybridLogicalClock {
        clocks[accountKey]?.let { return it }
        val storedMax = database.fieldHlcDao().maxWall(accountKey)
        val deviceId = deviceIdProvider()
        val seed = HlcTimestamp(maxOf(time.nowMillis(), storedMax ?: 0L), 0, deviceId)
        val clock = HybridLogicalClock(deviceId, time, seed)
        clocks[accountKey] = clock
        return clock
    }
}

// ---------------------------------------------------------------------------------------------
// entity → domain
// ---------------------------------------------------------------------------------------------

fun FolderEntity.toDomain(): Folder = Folder(
    accountKey = accountKey,
    uuid = uuid,
    name = name,
    iconKey = icon,
    sortRank = sortRank,
    deleted = deleted,
    revision = revision,
)

fun PlacementEntity.toDomain(): Placement = Placement(
    accountKey = accountKey,
    uuid = uuid,
    folderUuid = folderUuid,
    deviceKey = deviceKey,
    rawName = rawName,
    note = note,
    deviceTypeToken = deviceType,
    sortRank = sortRank,
    lastSeenAt = lastSeenAt,
    deleted = deleted,
    revision = revision,
)

fun HistoryEntity.toDomain(): HistoryEntry = HistoryEntry(
    accountKey = accountKey,
    uuid = uuid,
    deviceKey = deviceKey,
    rawName = rawName,
    deviceTypeToken = deviceType,
    lastSeenAt = lastSeenAt,
    deleted = deleted,
    revision = revision,
)
