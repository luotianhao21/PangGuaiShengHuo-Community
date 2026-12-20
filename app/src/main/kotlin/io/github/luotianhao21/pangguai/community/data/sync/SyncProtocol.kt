package io.github.luotianhao21.pangguai.community.data.sync

import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp

/**
 * Sync vocabulary. Field names, entity names and semantics mirror
 * `docs/contracts/sync.md` v1 exactly; this file is the single place where the wire model
 * lives so a contract addition only has to be made once.
 */
enum class SyncEntityType(val wireName: String) {
    FOLDER("folder"),
    PLACEMENT("placement"),
    HISTORY("history"),
    ;

    companion object {
        fun fromWire(raw: String?): SyncEntityType? = entries.firstOrNull { it.wireName == raw }
    }
}

/** One queued, field-level change. Ids are stable across retries (idempotency key). */
data class PendingChange(
    val changeId: String,
    val entityType: SyncEntityType,
    val entityId: String,
    val hlc: HlcTimestamp,
    val deleted: Boolean,
    /** JSON object with only the changed fields; null for a tombstone. */
    val fieldsJson: String?,
    val createdAtMillis: Long,
    val attemptCount: Int = 0,
    val lastError: String? = null,
)

/** Wire change sent to `POST /api/v1/sync/push`. */
data class PushChange(
    val entityType: SyncEntityType,
    val uuid: String,
    val hlc: HlcTimestamp,
    val deleted: Boolean? = null,
    val fieldsJson: String? = null,
)

data class ChangeResult(
    val entityType: SyncEntityType,
    val uuid: String,
    val applied: Boolean,
    val revision: Long,
    val reason: String? = null,
)

data class NormalizedCorrection(
    val entityType: SyncEntityType,
    val uuid: String,
    val field: String,
    val from: String?,
    val to: String?,
    val reason: String,
)

/** Authoritative folder row (`sync.md` §2.1). */
data class RemoteFolderRow(
    val uuid: String,
    val name: String,
    val icon: String?,
    val sortRank: Double,
    val deleted: Boolean,
    val revision: Long,
    val updatedAt: String? = null,
)

/** Authoritative placement row (`sync.md` §2.2). */
data class RemotePlacementRow(
    val uuid: String,
    val folderUuid: String?,
    val deviceKey: String,
    val rawName: String,
    val note: String?,
    val deviceType: String,
    val sortRank: Double,
    val lastSeenAt: Long?,
    val deleted: Boolean,
    val revision: Long,
    val updatedAt: String? = null,
)

/** Authoritative history row (`sync.md` §2.3). */
data class RemoteHistoryRow(
    val uuid: String,
    val deviceKey: String,
    val rawName: String,
    val deviceType: String,
    val lastSeenAt: Long?,
    val deleted: Boolean,
    val revision: Long,
    val updatedAt: String? = null,
)

/** The `entities` payload of a push response / the three arrays of a pull page. */
data class RemoteRows(
    val folders: List<RemoteFolderRow> = emptyList(),
    val placements: List<RemotePlacementRow> = emptyList(),
    val history: List<RemoteHistoryRow> = emptyList(),
) {
    val isEmpty: Boolean get() = folders.isEmpty() && placements.isEmpty() && history.isEmpty()
    val size: Int get() = folders.size + placements.size + history.size
}

data class PushResponse(
    val deviceId: String,
    val serverRevision: Long,
    val results: List<ChangeResult>,
    val normalized: List<NormalizedCorrection>,
    val entities: RemoteRows,
)

data class PullResponse(
    val serverRevision: Long,
    val since: Long,
    val nextCursor: Long,
    val hasMore: Boolean,
    val rows: RemoteRows,
)

/**
 * Conflict policy for a client that consumes *already adjudicated* server rows.
 *
 * The server performs field-level LWW; the client only has to avoid clobbering fields it has
 * not pushed yet. [ConflictResolver] therefore answers a narrower question than a general
 * LWW resolver: "may this remote row overwrite the local one?".
 */
enum class ApplyDecision {
    /** Safe to overwrite the local row with the server's authoritative values. */
    APPLY,

    /** Local has unsynced field edits for this row; keep them until the next push. */
    KEEP_LOCAL_PENDING,

    /** Remote row is older or identical; nothing to do. */
    IGNORE,
}

object ConflictResolver {

    /**
     * @param localRevision revision of the locally stored row (0 when absent)
     * @param localPendingFields fields with unsynced outbox changes for this row
     */
    fun decide(
        remoteRevision: Long,
        localRevision: Long?,
        localPendingFields: Set<String>,
    ): ApplyDecision {
        if (localRevision != null && remoteRevision < localRevision) return ApplyDecision.IGNORE
        if (localPendingFields.isNotEmpty()) return ApplyDecision.KEEP_LOCAL_PENDING
        return ApplyDecision.APPLY
    }

    /**
     * After a successful push the server already merged our fields, so its rows are
     * authoritative even for rows that still have outbox entries in flight. Tombstones always
     * win: a deleted row must disappear locally.
     */
    fun decideAfterPush(remoteDeleted: Boolean): ApplyDecision =
        if (remoteDeleted) ApplyDecision.APPLY else ApplyDecision.APPLY
}
