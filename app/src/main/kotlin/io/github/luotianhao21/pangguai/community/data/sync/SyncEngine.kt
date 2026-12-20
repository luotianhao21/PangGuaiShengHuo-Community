package io.github.luotianhao21.pangguai.community.data.sync

import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome

/** Transport boundary for the community server; implemented by the OkHttp client and fakes. */
interface SyncTransport {
    suspend fun push(deviceId: String, changes: List<PushChange>): Outcome<PushResponse>
    suspend fun pull(since: Long, limit: Int, entities: Set<SyncEntityType> = SyncEntityType.entries.toSet()): Outcome<PullResponse>
}

/** Storage boundary for the outbox, cursor and authoritative row application. */
interface SyncStore {
    suspend fun loadPending(limit: Int): List<PendingChange>
    suspend fun acknowledge(changeIds: List<String>)
    suspend fun recordFailure(changeId: String, errorKind: String)
    suspend fun pendingCount(): Int

    /** Field names with unsynced outbox changes for one row (used to protect local edits). */
    suspend fun pendingFieldNames(entityType: SyncEntityType, entityId: String): Set<String>

    /** Applies server-authoritative rows; tombstones delete the local row from the UI. */
    suspend fun applyRemoteRows(rows: RemoteRows, afterPush: Boolean): ApplyCounters

    suspend fun localRevision(entityType: SyncEntityType, entityId: String): Long?
    suspend fun readCursor(): Long
    suspend fun writeCursor(cursor: Long)

    /**
     * Re-stamps queued changes whose HLC is beyond [limitMillis] with [nowMillis], used after a
     * `422 clock_skew` correction. Only the timestamp moves; the change itself is kept.
     * Returns how many rows were rewritten.
     */
    suspend fun rebaseFutureHlc(limitMillis: Long, nowMillis: Long): Int = 0
}

/** How many rows were applied / protected / ignored during one apply pass. */
data class ApplyCounters(
    val applied: Int = 0,
    val keptLocal: Int = 0,
    val ignored: Int = 0,
)

data class SyncConfig(
    /** Hard server limit is 200 changes per push (`sync.md` §9). */
    val maxChangesPerPush: Int = 200,
    val pullPageSize: Int = 500,
    val maxPullPagesPerRun: Int = 20,
    /** Stop pulling when the server water mark is already covered. */
    val stopWhenCaughtUp: Boolean = true,
) {
    init {
        require(maxChangesPerPush in 1..200) { "maxChangesPerPush must be 1..200" }
        require(pullPageSize in 1..1000) { "pullPageSize must be 1..1000" }
        require(maxPullPagesPerRun >= 1) { "maxPullPagesPerRun must be positive" }
    }
}

data class PushSummary(
    val sent: Int = 0,
    val applied: Int = 0,
    val stale: Int = 0,
    val duplicates: Int = 0,
    val normalized: Int = 0,
    val batches: Int = 0,
    val failedBatches: Int = 0,
    /** Set when the server rejected an HLC for being too far in the future. */
    val clockSkewDetected: Boolean = false,
    /** Entries isolated at the queue head because a correction did not help. */
    val quarantined: Int = 0,
) {
    val rejected: Int get() = stale + duplicates
}

data class PullSummary(
    val appliedRows: Int = 0,
    val keptLocalRows: Int = 0,
    val ignoredRows: Int = 0,
    val pages: Int = 0,
    val cursor: Long = 0L,
)

data class SyncReport(
    val push: PushSummary,
    val pull: PullSummary,
    val finishedAtMillis: Long,
) {
    val didWork: Boolean get() = push.sent > 0 || pull.appliedRows > 0
}

/**
 * Offline-first sync loop against `/api/v1/sync/push` and `/api/v1/sync/pull`.
 *
 * Guarantees (each one is covered by a unit test):
 *  1. The outbox is drained in insertion order; a change leaves the outbox only after the
 *     server answered for the batch. A transport failure keeps every change queued with the
 *     same `changeId`, which is what makes the retry idempotent.
 *  2. A push response is authoritative: `entities` is applied locally (tombstones included)
 *     and `normalized` corrections are surfaced in the report.
 *  3. The pull cursor advances only after the whole page has been applied, so a crash replays
 *     the page instead of skipping rows.
 *  4. When the server reports a newer `serverRevision` than the cursor, the loop keeps pulling
 *     until caught up or the page cap is reached.
 */
class SyncEngine(
    private val transport: SyncTransport,
    private val store: SyncStore,
    private val clock: HybridLogicalClock,
    private val deviceId: String,
    private val config: SyncConfig = SyncConfig(),
) {

    suspend fun syncOnce(nowMillis: Long): Outcome<SyncReport> {
        val push = when (val outcome = pushOutbox()) {
            is Outcome.Failure -> return outcome
            is Outcome.Success -> outcome.value
        }
        val pull = when (val outcome = pullChanges()) {
            is Outcome.Failure -> return outcome
            is Outcome.Success -> outcome.value
        }
        return Outcome.success(SyncReport(push, pull, nowMillis))
    }

    suspend fun pushOutbox(): Outcome<PushSummary> {
        var summary = PushSummary()
        val quarantined = mutableSetOf<String>()
        var skewCorrections = 0
        while (true) {
            val batch = store.loadPending(config.maxChangesPerPush).filterNot { it.changeId in quarantined }
            if (batch.isEmpty()) {
                return Outcome.success(
                    summary.copy(
                        clockSkewDetected = summary.clockSkewDetected || skewCorrections > 0,
                        quarantined = quarantined.size,
                    ),
                )
            }

            val changes = batch.map { pending ->
                PushChange(
                    entityType = pending.entityType,
                    uuid = pending.entityId,
                    hlc = pending.hlc,
                    deleted = if (pending.deleted) true else null,
                    fieldsJson = pending.fieldsJson,
                )
            }

            when (val response = transport.push(deviceId, changes)) {
                is Outcome.Failure -> {
                    val error = response.error
                    if (error is AppError.ClockSkew && skewCorrections < MAX_SKEW_CORRECTIONS) {
                        // One bounded correction using the server-provided time, then retry the
                        // same batch: nothing is acknowledged or dropped.
                        val serverTime = error.serverTimeMs ?: clock.currentWall()
                        val maxFuture = error.maxFutureOffsetMs ?: DEFAULT_MAX_FUTURE_OFFSET_MS
                        clock.applyServerTime(serverTimeMs = serverTime, maxFutureOffsetMs = maxFuture)
                        // Queued HLCs may themselves be in the future; re-stamp them so the retry
                        // is accepted instead of bouncing forever. The changes are kept intact.
                        store.rebaseFutureHlc(
                            limitMillis = serverTime + maxFuture,
                            nowMillis = clock.currentWall(),
                        )
                        skewCorrections += 1
                        summary = summary.copy(clockSkewDetected = true)
                        continue
                    }
                    if (error is AppError.ClockSkew) {
                        // Correction did not help: isolate the queue head so later entries can
                        // still sync. The entry stays in the outbox (never silently dropped).
                        val head = batch.first()
                        store.recordFailure(head.changeId, error.kind)
                        quarantined += head.changeId
                        summary = summary.copy(clockSkewDetected = true, quarantined = quarantined.size)
                        if (batch.size == 1) {
                            return Outcome.success(summary.copy(failedBatches = summary.failedBatches + 1))
                        }
                        continue
                    }
                    batch.forEach { store.recordFailure(it.changeId, response.error.kind) }
                    return Outcome.success(summary.copy(failedBatches = summary.failedBatches + 1))
                }

                is Outcome.Success -> {
                    val page = response.value
                    // The server merges field-by-field, so its rows win over our outbox state.
                    store.applyRemoteRows(page.entities, afterPush = true)
                    store.acknowledge(batch.map { it.changeId })

                    val results = page.results
                    summary = summary.copy(
                        sent = summary.sent + batch.size,
                        applied = summary.applied + results.count { it.applied },
                        stale = summary.stale + results.count { !it.applied && it.reason == REASON_STALE },
                        duplicates = summary.duplicates + results.count { !it.applied && it.reason == REASON_DUPLICATE },
                        normalized = summary.normalized + page.normalized.size,
                        batches = summary.batches + 1,
                    )
                    // The whole batch is acknowledged; stop when the queue is drained.
                    if (batch.size < config.maxChangesPerPush) return Outcome.success(summary)
                }
            }
        }
    }

    suspend fun pullChanges(): Outcome<PullSummary> {
        var cursor = store.readCursor()
        var summary = PullSummary(cursor = cursor)

        var pullSkewCorrected = false
        repeat(config.maxPullPagesPerRun) {
            when (val response = transport.pull(cursor, config.pullPageSize)) {
                is Outcome.Failure -> {
                    val error = response.error
                    if (error is AppError.ClockSkew && !pullSkewCorrected) {
                        // Pull has no per-item unit: correct once and retry the same page.
                        clock.applyServerTime(
                            serverTimeMs = error.serverTimeMs ?: clock.currentWall(),
                            maxFutureOffsetMs = error.maxFutureOffsetMs ?: DEFAULT_MAX_FUTURE_OFFSET_MS,
                        )
                        pullSkewCorrected = true
                        return@repeat Unit
                    }
                    return response
                }
                is Outcome.Success -> {
                    val page = response.value
                    val counters = store.applyRemoteRows(page.rows, afterPush = false)
                    store.writeCursor(page.nextCursor)
                    cursor = page.nextCursor
                    summary = summary.copy(
                        appliedRows = summary.appliedRows + counters.applied,
                        keptLocalRows = summary.keptLocalRows + counters.keptLocal,
                        ignoredRows = summary.ignoredRows + counters.ignored,
                        pages = summary.pages + 1,
                        cursor = cursor,
                    )

                    val caughtUp = !page.hasMore &&
                        (!config.stopWhenCaughtUp || page.serverRevision <= page.nextCursor)
                    if (caughtUp) return Outcome.success(summary)
                }
            }
        }
        return Outcome.success(summary)
    }

    suspend fun pendingCount(): Int = store.pendingCount()

    companion object {
        const val REASON_DUPLICATE = "duplicate"
        const val REASON_STALE = "stale"
        private const val MAX_SKEW_CORRECTIONS = 2
        private const val DEFAULT_MAX_FUTURE_OFFSET_MS = 24L * 60 * 60 * 1000
    }
}

/**
 * Small helper for tests and diagnostics: the highest HLC seen so far.
 */
fun HybridLogicalClock.lastStamp(): String? = snapshot()?.encode()
