package io.github.luotianhao21.pangguai.community.data.repository

import androidx.room.withTransaction
import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.id.IdGenerator
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.local.db.FolderEntity
import io.github.luotianhao21.pangguai.community.data.local.db.HistoryEntity
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.local.db.PlacementEntity
import io.github.luotianhao21.pangguai.community.data.sync.SyncEntityType
import io.github.luotianhao21.pangguai.community.domain.home.Folder
import io.github.luotianhao21.pangguai.community.domain.home.HistoryEntry
import io.github.luotianhao21.pangguai.community.domain.home.HomeLayout
import io.github.luotianhao21.pangguai.community.domain.home.Placement
import io.github.luotianhao21.pangguai.community.domain.remark.DeviceNaming
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/**
 * Home screen (folders + placements) and history.
 *
 * Every mutation writes the local row **and** an outbox change inside one transaction, carrying
 * only the fields that changed. That is what makes offline editing survive a process death and
 * lets the server merge concurrent edits field by field.
 */
class LibraryRepository(
    private val database: PangGuaiDatabase,
    private val writer: ChangeWriter,
    private val hlcProvider: HlcProvider,
    private val ids: IdGenerator,
    private val time: TimeProvider,
    private val json: Json,
) {
    private val folderDao = database.folderDao()
    private val placementDao = database.placementDao()
    private val historyDao = database.historyDao()

    fun observeFolders(accountKey: String): Flow<List<Folder>> =
        folderDao.observeFolders(accountKey).map { list -> list.map { it.toDomain() } }

    fun observePlacements(accountKey: String): Flow<List<Placement>> =
        placementDao.observePlacements(accountKey).map { list -> list.map { it.toDomain() } }

    fun observeHistory(accountKey: String): Flow<List<HistoryEntry>> =
        historyDao.observeHistory(accountKey).map { list -> list.map { it.toDomain() } }

    // ---- folders ---------------------------------------------------------------------------

    suspend fun createFolder(accountKey: String, name: String, iconKey: String?): Outcome<Folder> {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return Outcome.failure(AppError.InvalidInput("文件夹名称不能为空"))
        if (trimmed.length > MAX_FOLDER_NAME) return Outcome.failure(AppError.InvalidInput("文件夹名称过长"))
        val clock = hlcProvider.clockFor(accountKey)
        val uuid = ids.newId()
        val siblings = folderDao.all(accountKey).filterNot { it.deleted }.map { it.sortRank }
        val rank = HomeLayout.nextSortRank(siblings)
        val now = time.nowMillis()
        val entity = FolderEntity(
            accountKey = accountKey,
            uuid = uuid,
            name = trimmed,
            icon = iconKey,
            sortRank = rank,
            deleted = false,
            revision = 0,
            updatedAtMillis = now,
        )
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.FOLDER,
            entityId = uuid,
            fields = mapOf("name" to trimmed, "icon" to iconKey, "sortRank" to rank.toString()),
        ) { folderDao.upsert(entity) }
        return Outcome.success(entity.toDomain())
    }

    suspend fun renameFolder(accountKey: String, folderUuid: String, name: String): Outcome<Unit> {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_FOLDER_NAME) {
            return Outcome.failure(AppError.InvalidInput("文件夹名称不合法"))
        }
        val existing = folderDao.find(accountKey, folderUuid)
            ?: return Outcome.failure(AppError.NotFound("文件夹不存在"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.FOLDER,
            entityId = folderUuid,
            fields = mapOf("name" to trimmed),
        ) {
            folderDao.upsert(existing.copy(name = trimmed, updatedAtMillis = time.nowMillis()))
        }
        return Outcome.success(Unit)
    }

    suspend fun setFolderIcon(accountKey: String, folderUuid: String, iconKey: String?): Outcome<Unit> {
        val existing = folderDao.find(accountKey, folderUuid)
            ?: return Outcome.failure(AppError.NotFound("文件夹不存在"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.FOLDER,
            entityId = folderUuid,
            fields = mapOf("icon" to iconKey),
        ) {
            folderDao.upsert(existing.copy(icon = iconKey, updatedAtMillis = time.nowMillis()))
        }
        return Outcome.success(Unit)
    }

    /** Drag-and-drop ordering of a folder on the home grid: only `sortRank` changes. */
    suspend fun setFolderRank(accountKey: String, folderUuid: String, sortRank: Double): Outcome<Unit> {
        if (!HomeLayout.isValidSortRank(sortRank)) return Outcome.failure(AppError.InvalidInput("排序值不合法"))
        val existing = folderDao.find(accountKey, folderUuid)
            ?: return Outcome.failure(AppError.NotFound("文件夹不存在"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.FOLDER,
            entityId = folderUuid,
            fields = mapOf("sortRank" to sortRank.toString()),
        ) { folderDao.upsert(existing.copy(sortRank = sortRank, updatedAtMillis = time.nowMillis())) }
        return Outcome.success(Unit)
    }

    /**
     * Deleting a folder only tombstones the folder. Placements that pointed at it are
     * re-homed by the server (`sync.md` §7) and rendered at the root locally in the meantime.
     */
    suspend fun deleteFolder(accountKey: String, folderUuid: String): Outcome<Unit> {
        folderDao.find(accountKey, folderUuid) ?: return Outcome.failure(AppError.NotFound("文件夹不存在"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.FOLDER,
            entityId = folderUuid,
            deleted = true,
        ) { folderDao.markDeleted(accountKey, folderUuid, time.nowMillis()) }
        return Outcome.success(Unit)
    }

    // ---- placements ------------------------------------------------------------------------

    /**
     * Adds (or moves) a device card. [remark] is normalised before it is stored so the local
     * value and the synced value are identical.
     */
    suspend fun addOrMoveDevice(
        accountKey: String,
        deviceKey: String,
        rawName: String,
        deviceTypeToken: String,
        folderUuid: String?,
        remark: String? = null,
    ): Outcome<Placement> {
        if (deviceKey.isBlank()) return Outcome.failure(AppError.InvalidInput("设备标识为空"))
        val clock = hlcProvider.clockFor(accountKey)
        val now = time.nowMillis()
        val existing = placementDao.findByDeviceKey(accountKey, deviceKey)
        val note = DeviceNaming.normalizeRemark(remark).ifBlank { null }
        if (existing != null) {
            val ranks = placementDao.all(accountKey)
                .filter { !it.deleted && it.folderUuid == folderUuid }
                .map { it.sortRank }
            val fields = mapOf(
                "folderUuid" to folderUuid,
                "sortRank" to HomeLayout.nextSortRank(ranks).toString(),
            ) + (if (note != null) mapOf("note" to note) else emptyMap())
            // Re-adding a device that was removed earlier must revive the same row (idempotent
            // upsert by deviceKey), never create a second placement.
            writer.enqueue(
                accountKey = accountKey,
                clock = clock,
                entityType = SyncEntityType.PLACEMENT,
                entityId = existing.uuid,
                fields = fields + (if (existing.deleted) mapOf("deviceKey" to deviceKey) else emptyMap()),
            ) {
                placementDao.upsert(
                    existing.copy(
                        folderUuid = folderUuid,
                        note = note ?: existing.note,
                        sortRank = HomeLayout.nextSortRank(ranks),
                        deleted = false,
                        updatedAtMillis = now,
                    ),
                )
            }
            return Outcome.success(placementDao.find(accountKey, existing.uuid)!!.toDomain())
        }

        val uuid = ids.newId()
        val ranks = placementDao.all(accountKey)
            .filter { !it.deleted && it.folderUuid == folderUuid }
            .map { it.sortRank }
        val rank = HomeLayout.nextSortRank(ranks)
        val entity = PlacementEntity(
            accountKey = accountKey,
            uuid = uuid,
            folderUuid = folderUuid,
            deviceKey = deviceKey,
            rawName = rawName.ifBlank { "未命名设备" },
            note = note,
            deviceType = deviceTypeToken.ifBlank { "unknown" },
            sortRank = rank,
            lastSeenAt = null,
            deleted = false,
            revision = 0,
            updatedAtMillis = now,
        )
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.PLACEMENT,
            entityId = uuid,
            fields = mapOf(
                "folderUuid" to folderUuid,
                "deviceKey" to entity.deviceKey,
                "rawName" to entity.rawName,
                "note" to note,
                "deviceType" to entity.deviceType,
                "sortRank" to rank.toString(),
                "lastSeenAt" to null,
            ),
        ) { placementDao.upsert(entity) }
        return Outcome.success(entity.toDomain())
    }

    suspend fun setRemark(accountKey: String, placementUuid: String, remark: String?): Outcome<Unit> {
        val existing = placementDao.find(accountKey, placementUuid)
            ?: return Outcome.failure(AppError.NotFound("设备不在首页"))
        val note = DeviceNaming.normalizeRemark(remark).ifBlank { null }
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.PLACEMENT,
            entityId = placementUuid,
            fields = mapOf("note" to note),
        ) { placementDao.upsert(existing.copy(note = note, updatedAtMillis = time.nowMillis())) }
        return Outcome.success(Unit)
    }

    suspend fun movePlacement(accountKey: String, placementUuid: String, folderUuid: String?): Outcome<Unit> {
        val existing = placementDao.find(accountKey, placementUuid)
            ?: return Outcome.failure(AppError.NotFound("设备不在首页"))
        val ranks = placementDao.all(accountKey)
            .filter { !it.deleted && it.folderUuid == folderUuid && it.uuid != placementUuid }
            .map { it.sortRank }
        val rank = HomeLayout.nextSortRank(ranks)
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.PLACEMENT,
            entityId = placementUuid,
            fields = mapOf("folderUuid" to folderUuid, "sortRank" to rank.toString()),
        ) {
            placementDao.upsert(existing.copy(folderUuid = folderUuid, sortRank = rank, updatedAtMillis = time.nowMillis()))
        }
        return Outcome.success(Unit)
    }

    /** Drag-and-drop ordering: only `sortRank` changes, everything else stays untouched. */
    suspend fun reorderPlacement(accountKey: String, placementUuid: String, sortRank: Double): Outcome<Unit> {
        if (!HomeLayout.isValidSortRank(sortRank)) return Outcome.failure(AppError.InvalidInput("排序值不合法"))
        val existing = placementDao.find(accountKey, placementUuid)
            ?: return Outcome.failure(AppError.NotFound("设备不在首页"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.PLACEMENT,
            entityId = placementUuid,
            fields = mapOf("sortRank" to sortRank.toString()),
        ) { placementDao.upsert(existing.copy(sortRank = sortRank, updatedAtMillis = time.nowMillis())) }
        return Outcome.success(Unit)
    }

    suspend fun removePlacement(accountKey: String, placementUuid: String): Outcome<Unit> {
        placementDao.find(accountKey, placementUuid) ?: return Outcome.failure(AppError.NotFound("设备不在首页"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.PLACEMENT,
            entityId = placementUuid,
            deleted = true,
        ) { placementDao.markDeleted(accountKey, placementUuid, time.nowMillis()) }
        return Outcome.success(Unit)
    }

    suspend fun touchLastSeen(accountKey: String, placementUuid: String): Outcome<Unit> {
        val existing = placementDao.find(accountKey, placementUuid) ?: return Outcome.success(Unit)
        val now = time.nowMillis()
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.PLACEMENT,
            entityId = placementUuid,
            fields = mapOf("lastSeenAt" to now.toString()),
        ) { placementDao.upsert(existing.copy(lastSeenAt = now, updatedAtMillis = now)) }
        return Outcome.success(Unit)
    }

    // ---- history ---------------------------------------------------------------------------

    /**
     * Records that the user opened the invocation page for a device.
     *
     * Idempotent per device: the existing row keeps its uuid and only `lastSeenAt` (plus the
     * name/type, which can change upstream) is refreshed and pushed.
     */
    suspend fun recordVisit(
        accountKey: String,
        deviceKey: String,
        rawName: String,
        deviceTypeToken: String,
    ): Outcome<HistoryEntry> {
        if (deviceKey.isBlank()) return Outcome.failure(AppError.InvalidInput("设备标识为空"))
        val now = time.nowMillis()
        val clock = hlcProvider.clockFor(accountKey)
        val existing = historyDao.findByDeviceKey(accountKey, deviceKey)
        if (existing != null) {
            writer.enqueue(
                accountKey = accountKey,
                clock = clock,
                entityType = SyncEntityType.HISTORY,
                entityId = existing.uuid,
                fields = mapOf(
                    "deviceKey" to deviceKey,
                    "rawName" to rawName,
                    "deviceType" to deviceTypeToken,
                    "lastSeenAt" to now.toString(),
                ),
            ) {
                historyDao.upsert(
                    existing.copy(
                        rawName = rawName,
                        deviceType = deviceTypeToken,
                        lastSeenAt = now,
                        updatedAtMillis = now,
                        deleted = false,
                    ),
                )
            }
            return Outcome.success(historyDao.find(accountKey, existing.uuid)!!.toDomain())
        }

        val uuid = ids.newId()
        val entity = HistoryEntity(
            accountKey = accountKey,
            uuid = uuid,
            deviceKey = deviceKey,
            rawName = rawName.ifBlank { "未命名设备" },
            deviceType = deviceTypeToken.ifBlank { "unknown" },
            lastSeenAt = now,
            deleted = false,
            revision = 0,
            updatedAtMillis = now,
        )
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.HISTORY,
            entityId = uuid,
            fields = mapOf(
                "deviceKey" to entity.deviceKey,
                "rawName" to entity.rawName,
                "deviceType" to entity.deviceType,
                "lastSeenAt" to now.toString(),
            ),
        ) { historyDao.upsert(entity) }
        return Outcome.success(entity.toDomain())
    }

    suspend fun removeHistory(accountKey: String, historyUuid: String): Outcome<Unit> {
        historyDao.find(accountKey, historyUuid) ?: return Outcome.failure(AppError.NotFound("历史记录不存在"))
        val clock = hlcProvider.clockFor(accountKey)
        writer.enqueue(
            accountKey = accountKey,
            clock = clock,
            entityType = SyncEntityType.HISTORY,
            entityId = historyUuid,
            deleted = true,
        ) { historyDao.markDeleted(accountKey, historyUuid, time.nowMillis()) }
        return Outcome.success(Unit)
    }

    /** Root tree used by the home screen (folders first, then root-level devices). */
    suspend fun homeEntries(accountKey: String): List<io.github.luotianhao21.pangguai.community.domain.home.HomeEntry> {
        val folders = folderDao.all(accountKey).filterNot { it.deleted }.map { it.toDomain() }
        val placements = placementDao.all(accountKey).filterNot { it.deleted }.map { it.toDomain() }
        return HomeLayout.rootEntries(folders, placements)
    }

    /**
     * Moves locally created rows (guest key) onto the bound account in one transaction, keeping
     * their outbox changes so they are pushed on the next sync.
     */
    suspend fun migrateAccount(from: String, to: String): Int = database.withTransaction {
        val folders = folderDao.reassignAccount(from, to)
        val placements = placementDao.reassignAccount(from, to)
        val history = historyDao.reassignAccount(from, to)
        database.outboxDao().reassignAccount(from, to)
        database.fieldHlcDao().reassignAccount(from, to)
        // A guest never has a cursor; if the target already has sync state, keep it.
        runCatching { database.syncStateDao().reassignAccount(from, to) }
        folders + placements + history
    }

    companion object {
        const val MAX_FOLDER_NAME = 80
    }
}
