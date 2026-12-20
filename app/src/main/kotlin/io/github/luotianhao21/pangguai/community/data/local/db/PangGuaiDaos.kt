package io.github.luotianhao21.pangguai.community.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE active = 1 LIMIT 1")
    suspend fun activeAccount(): AccountEntity?

    @Query("SELECT * FROM accounts WHERE accountKey = :accountKey")
    suspend fun find(accountKey: String): AccountEntity?

    @Query("SELECT * FROM accounts ORDER BY boundAtMillis DESC")
    fun observeAccounts(): Flow<List<AccountEntity>>

    @Upsert
    suspend fun upsert(account: AccountEntity)

    @Query("UPDATE accounts SET active = (accountKey = :accountKey)")
    suspend fun setActive(accountKey: String)

    @Query("UPDATE accounts SET lastSyncedAtMillis = :atMillis WHERE accountKey = :accountKey")
    suspend fun markSynced(accountKey: String, atMillis: Long)

    @Query("DELETE FROM accounts WHERE accountKey = :accountKey")
    suspend fun delete(accountKey: String)
}

@Dao
interface FolderDao {

    /** Moves guest rows onto the real account after sign-in (local-first migration). */
    @Query("UPDATE folders SET accountKey = :to WHERE accountKey = :from")
    suspend fun reassignAccount(from: String, to: String): Int
    @Query("SELECT * FROM folders WHERE accountKey = :accountKey AND deleted = 0 ORDER BY sortRank, uuid")
    fun observeFolders(accountKey: String): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE accountKey = :accountKey")
    suspend fun all(accountKey: String): List<FolderEntity>

    @Query("SELECT * FROM folders WHERE accountKey = :accountKey AND uuid = :uuid")
    suspend fun find(accountKey: String, uuid: String): FolderEntity?

    @Upsert
    suspend fun upsert(folder: FolderEntity)

    @Upsert
    suspend fun upsertAll(folders: List<FolderEntity>)

    @Query("UPDATE folders SET deleted = 1, updatedAtMillis = :atMillis WHERE accountKey = :accountKey AND uuid = :uuid")
    suspend fun markDeleted(accountKey: String, uuid: String, atMillis: Long)
}

@Dao
interface PlacementDao {

    /** Local-first migration: move rows created before sign-in onto the bound account. */
    @Query("UPDATE placements SET accountKey = :to WHERE accountKey = :from")
    suspend fun reassignAccount(from: String, to: String): Int
    @Query("SELECT * FROM placements WHERE accountKey = :accountKey AND deleted = 0 ORDER BY folderUuid, sortRank, uuid")
    fun observePlacements(accountKey: String): Flow<List<PlacementEntity>>

    @Query("SELECT * FROM placements WHERE accountKey = :accountKey")
    suspend fun all(accountKey: String): List<PlacementEntity>

    @Query("SELECT * FROM placements WHERE accountKey = :accountKey AND uuid = :uuid")
    suspend fun find(accountKey: String, uuid: String): PlacementEntity?

    @Query("SELECT * FROM placements WHERE accountKey = :accountKey AND deviceKey = :deviceKey AND deleted = 0 LIMIT 1")
    suspend fun findByDeviceKey(accountKey: String, deviceKey: String): PlacementEntity?

    @Upsert
    suspend fun upsert(placement: PlacementEntity)

    @Upsert
    suspend fun upsertAll(placements: List<PlacementEntity>)

    @Query("UPDATE placements SET deleted = 1, updatedAtMillis = :atMillis WHERE accountKey = :accountKey AND uuid = :uuid")
    suspend fun markDeleted(accountKey: String, uuid: String, atMillis: Long)
}

@Dao
interface HistoryDao {

    /** Local-first migration: move rows created before sign-in onto the bound account. */
    @Query("UPDATE history SET accountKey = :to WHERE accountKey = :from")
    suspend fun reassignAccount(from: String, to: String): Int
    @Query("SELECT * FROM history WHERE accountKey = :accountKey AND deleted = 0 ORDER BY lastSeenAt DESC, uuid")
    fun observeHistory(accountKey: String): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE accountKey = :accountKey")
    suspend fun all(accountKey: String): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE accountKey = :accountKey AND deviceKey = :deviceKey AND deleted = 0 LIMIT 1")
    suspend fun findByDeviceKey(accountKey: String, deviceKey: String): HistoryEntity?

    @Query("SELECT * FROM history WHERE accountKey = :accountKey AND uuid = :uuid")
    suspend fun find(accountKey: String, uuid: String): HistoryEntity?

    @Upsert
    suspend fun upsert(entry: HistoryEntity)

    @Upsert
    suspend fun upsertAll(entries: List<HistoryEntity>)

    @Query("UPDATE history SET deleted = 1, updatedAtMillis = :atMillis WHERE accountKey = :accountKey AND uuid = :uuid")
    suspend fun markDeleted(accountKey: String, uuid: String, atMillis: Long)
}

@Dao
interface OrderDao {
    @Query("SELECT * FROM orders WHERE accountKey = :accountKey ORDER BY effectiveTimeMillis DESC")
    fun observeOrders(accountKey: String): Flow<List<OrderEntity>>

    @Query("SELECT * FROM orders WHERE accountKey = :accountKey ORDER BY effectiveTimeMillis DESC LIMIT :limit")
    suspend fun recent(accountKey: String, limit: Int): List<OrderEntity>

    @Query("SELECT * FROM orders WHERE accountKey = :accountKey")
    suspend fun all(accountKey: String): List<OrderEntity>

    @Query("SELECT * FROM orders WHERE accountKey = :accountKey AND orderId = :orderId")
    suspend fun find(accountKey: String, orderId: String): OrderEntity?

    @Upsert
    suspend fun upsertAll(orders: List<OrderEntity>)

    @Upsert
    suspend fun upsert(order: OrderEntity)

    @Query("SELECT MAX(effectiveTimeMillis) FROM orders WHERE accountKey = :accountKey")
    suspend fun latestOrderTime(accountKey: String): Long?
}

@Dao
interface DeviceSnapshotDao {
    @Query("SELECT * FROM device_snapshots WHERE accountKey = :accountKey AND deviceKey = :deviceKey")
    suspend fun find(accountKey: String, deviceKey: String): DeviceSnapshotEntity?

    @Upsert
    suspend fun upsert(snapshot: DeviceSnapshotEntity)

    @Query("DELETE FROM device_snapshots WHERE accountKey = :accountKey")
    suspend fun clear(accountKey: String)
}

@Dao
interface OutboxDao {

    /** Local-first migration: move rows created before sign-in onto the bound account. */
    @Query("UPDATE sync_outbox SET accountKey = :to WHERE accountKey = :from")
    suspend fun reassignAccount(from: String, to: String): Int
    @Query("SELECT * FROM sync_outbox WHERE accountKey = :accountKey ORDER BY createdAtMillis, changeId LIMIT :limit")
    suspend fun pending(accountKey: String, limit: Int): List<OutboxEntity>

    @Query("SELECT * FROM sync_outbox WHERE accountKey = :accountKey AND entityType = :entityType AND entityId = :entityId")
    suspend fun forEntity(accountKey: String, entityType: String, entityId: String): List<OutboxEntity>

    @Upsert
    suspend fun enqueue(entry: OutboxEntity)

    @Query("DELETE FROM sync_outbox WHERE accountKey = :accountKey AND changeId IN (:changeIds)")
    suspend fun ack(accountKey: String, changeIds: List<String>)

    @Query(
        "UPDATE sync_outbox SET attemptCount = attemptCount + 1, lastError = :errorKind " +
            "WHERE accountKey = :accountKey AND changeId = :changeId",
    )
    suspend fun recordFailure(accountKey: String, changeId: String, errorKind: String)

    @Query("SELECT COUNT(*) FROM sync_outbox WHERE accountKey = :accountKey")
    suspend fun pendingCount(accountKey: String): Int

    /** Re-stamps entries whose HLC is beyond the server-accepted window (clock-skew recovery). */
    @Query(
        "UPDATE sync_outbox SET hlcWall = :nowMillis, hlcCounter = hlcCounter + 1 " +
            "WHERE accountKey = :accountKey AND hlcWall > :limitMillis",
    )
    suspend fun rebaseFutureHlc(accountKey: String, limitMillis: Long, nowMillis: Long): Int
}

@Dao
interface FieldHlcDao {

    /** Local-first migration: move rows created before sign-in onto the bound account. */
    @Query("UPDATE field_hlc SET accountKey = :to WHERE accountKey = :from")
    suspend fun reassignAccount(from: String, to: String): Int
    @Query("SELECT * FROM field_hlc WHERE accountKey = :accountKey AND entityType = :entityType AND entityId = :entityId")
    suspend fun forEntity(accountKey: String, entityType: String, entityId: String): List<FieldHlcEntity>

    @Upsert
    suspend fun upsertAll(entries: List<FieldHlcEntity>)

    @Query("SELECT MAX(hlcWall) FROM field_hlc WHERE accountKey = :accountKey")
    suspend fun maxWall(accountKey: String): Long?

    @Query(
        "UPDATE field_hlc SET hlcWall = :nowMillis, hlcCounter = hlcCounter + 1 " +
            "WHERE accountKey = :accountKey AND hlcWall > :limitMillis",
    )
    suspend fun rebaseFutureHlc(accountKey: String, limitMillis: Long, nowMillis: Long): Int

    @Query("DELETE FROM field_hlc WHERE accountKey = :accountKey AND entityType = :entityType AND entityId = :entityId")
    suspend fun clear(accountKey: String, entityType: String, entityId: String)
}

@Dao
interface SyncStateDao {

    /** Local-first migration: move rows created before sign-in onto the bound account. */
    @Query("UPDATE sync_state SET accountKey = :to WHERE accountKey = :from")
    suspend fun reassignAccount(from: String, to: String): Int
    @Query("SELECT * FROM sync_state WHERE accountKey = :accountKey")
    suspend fun find(accountKey: String): SyncStateEntity?

    @Upsert
    suspend fun upsert(state: SyncStateEntity)

    @Query("UPDATE sync_state SET cursor = :cursor, serverRevision = :serverRevision WHERE accountKey = :accountKey")
    suspend fun updateCursor(accountKey: String, cursor: Long, serverRevision: Long)

    @Query("UPDATE sync_state SET lastPullAtMillis = :atMillis WHERE accountKey = :accountKey")
    suspend fun markPulled(accountKey: String, atMillis: Long)

    @Query("UPDATE sync_state SET lastPushAtMillis = :atMillis WHERE accountKey = :accountKey")
    suspend fun markPushed(accountKey: String, atMillis: Long)
}
