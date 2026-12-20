package io.github.luotianhao21.pangguai.community.data.local.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Every synchronised table is partitioned by `accountKey`, a SHA-256 prefix of the upstream
 * PangGuai account id. Binding a second account therefore never mixes two users' folders,
 * devices or history, and the raw account id is never stored in clear text.
 */
@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val accountKey: String,
    /** Server-issued user id (`usr_...`); not a secret. */
    val userId: String?,
    val displayName: String?,
    /** Masked for display only (`138****8000`); the raw value stays in the encrypted vault. */
    val maskedPhone: String?,
    val boundAtMillis: Long,
    val lastSyncedAtMillis: Long?,
    val active: Boolean,
)

/** Mirrors the `folder` entity of `docs/contracts/sync.md` §2.1. */
@Entity(
    tableName = "folders",
    primaryKeys = ["accountKey", "uuid"],
    indices = [Index("accountKey")],
)
data class FolderEntity(
    val accountKey: String,
    val uuid: String,
    val name: String,
    val icon: String?,
    val sortRank: Double,
    val deleted: Boolean = false,
    val revision: Long = 0L,
    val updatedAtMillis: Long,
)

/** Mirrors the `placement` entity of `docs/contracts/sync.md` §2.2 (a home-screen device card). */
@Entity(
    tableName = "placements",
    primaryKeys = ["accountKey", "uuid"],
    indices = [
        Index(value = ["accountKey", "folderUuid"]),
        Index(value = ["accountKey", "deviceKey"]),
    ],
)
data class PlacementEntity(
    val accountKey: String,
    val uuid: String,
    val folderUuid: String?,
    val deviceKey: String,
    val rawName: String,
    val note: String?,
    val deviceType: String,
    val sortRank: Double,
    val lastSeenAt: Long?,
    val deleted: Boolean = false,
    val revision: Long = 0L,
    val updatedAtMillis: Long,
)

/** Mirrors the `history` entity of `docs/contracts/sync.md` §2.3. */
@Entity(
    tableName = "history",
    primaryKeys = ["accountKey", "uuid"],
    indices = [
        Index(value = ["accountKey", "deviceKey"]),
        Index(value = ["accountKey", "lastSeenAt"]),
    ],
)
data class HistoryEntity(
    val accountKey: String,
    val uuid: String,
    val deviceKey: String,
    val rawName: String,
    val deviceType: String,
    val lastSeenAt: Long?,
    val deleted: Boolean = false,
    val revision: Long = 0L,
    val updatedAtMillis: Long,
)

/**
 * Local order cache (orders are **not** part of the sync contract; they are fetched from the
 * upstream gateway and cached for the 订单 tab and the monthly statistics).
 */
@Entity(
    tableName = "orders",
    primaryKeys = ["accountKey", "orderId"],
    indices = [Index(value = ["accountKey", "effectiveTimeMillis"])],
)
data class OrderEntity(
    val accountKey: String,
    val orderId: String,
    val orderNo: String?,
    val deviceKey: String?,
    val deviceName: String,
    val deviceType: String,
    val amountCents: Long,
    val status: String,
    val createdAtMillis: Long,
    val paidAtMillis: Long?,
    val effectiveTimeMillis: Long,
    val channel: String?,
    val tradeNo: String?,
    val updatedAtMillis: Long,
)

/** Short-lived availability cache; never synced, always expiring. */
@Entity(tableName = "device_snapshots", primaryKeys = ["accountKey", "deviceKey"])
data class DeviceSnapshotEntity(
    val accountKey: String,
    val deviceKey: String,
    val state: String,
    val remainingSeconds: Long?,
    val fetchedAtMillis: Long,
    val busyUntilMillis: Long?,
)

/**
 * Offline outbox: one field-level change per row. `changeId` survives retries, which is what
 * keeps `POST /sync/push` idempotent from the client side.
 */
@Entity(
    tableName = "sync_outbox",
    primaryKeys = ["accountKey", "changeId"],
    indices = [
        Index(value = ["accountKey", "createdAtMillis"]),
        Index(value = ["accountKey", "entityType", "entityId"]),
    ],
)
data class OutboxEntity(
    val accountKey: String,
    val changeId: String,
    val entityType: String,
    val entityId: String,
    val hlcWall: Long,
    val hlcCounter: Int,
    val hlcDevice: String,
    val deleted: Boolean,
    /** JSON object with only the changed fields; null for a tombstone change. */
    val fieldsJson: String?,
    val createdAtMillis: Long,
    val attemptCount: Int = 0,
    val lastError: String? = null,
)

/** Per-row, per-field last-write HLC, mirroring the server's field-level LWW bookkeeping. */
@Entity(
    tableName = "field_hlc",
    primaryKeys = ["accountKey", "entityType", "entityId", "field"],
)
data class FieldHlcEntity(
    val accountKey: String,
    val entityType: String,
    val entityId: String,
    val field: String,
    val hlcWall: Long,
    val hlcCounter: Int,
    val hlcDevice: String,
)

@Entity(tableName = "sync_state", primaryKeys = ["accountKey"])
data class SyncStateEntity(
    val accountKey: String,
    /** Last `nextCursor` (server revision) fully applied locally. */
    val cursor: Long = 0L,
    val serverRevision: Long = 0L,
    val lastPullAtMillis: Long? = null,
    val lastPushAtMillis: Long? = null,
)
