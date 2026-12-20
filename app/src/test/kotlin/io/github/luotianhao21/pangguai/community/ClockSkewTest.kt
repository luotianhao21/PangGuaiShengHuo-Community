package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp
import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.sync.ApplyCounters
import io.github.luotianhao21.pangguai.community.data.sync.ChangeResult
import io.github.luotianhao21.pangguai.community.data.sync.PendingChange
import io.github.luotianhao21.pangguai.community.data.sync.PullResponse
import io.github.luotianhao21.pangguai.community.data.sync.PushChange
import io.github.luotianhao21.pangguai.community.data.sync.PushResponse
import io.github.luotianhao21.pangguai.community.data.sync.PushSummary
import io.github.luotianhao21.pangguai.community.data.sync.RemoteRows
import io.github.luotianhao21.pangguai.community.data.sync.SyncConfig
import io.github.luotianhao21.pangguai.community.data.sync.SyncEngine
import io.github.luotianhao21.pangguai.community.data.sync.SyncEntityType
import io.github.luotianhao21.pangguai.community.data.sync.SyncStore
import io.github.luotianhao21.pangguai.community.data.sync.SyncTransport
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * `422 clock_skew` recovery: the client corrects once from the server-provided time, re-stamps
 * queued HLCs, and if that still fails isolates the queue head instead of blocking or dropping.
 */
class ClockSkewTest {

    private val serverNow = 1_766_232_000_000L
    private val maxFuture = 24L * 60 * 60 * 1000
    private val future = serverNow + 25L * 60 * 60 * 1000

    private class MutableTime(var now: Long) : TimeProvider {
        override fun nowMillis(): Long = now
    }

    private fun pending(id: String, physical: Long, entityId: String = id) = PendingChange(
        changeId = id,
        entityType = SyncEntityType.FOLDER,
        entityId = entityId,
        hlc = HlcTimestamp(physical, 0, "android-test"),
        deleted = false,
        fieldsJson = """{"name":"x"}""",
        createdAtMillis = physical,
    )

    private class FakeStore(initial: List<PendingChange>) : SyncStore {
        val pending = initial.toMutableList()
        val failures = mutableMapOf<String, String>()
        val acked = mutableListOf<String>()
        var cursor = 0L
        var rebaseEnabled = true

        override suspend fun loadPending(limit: Int): List<PendingChange> = pending.take(limit)

        override suspend fun acknowledge(changeIds: List<String>) {
            acked += changeIds
            pending.removeAll { it.changeId in changeIds }
        }

        override suspend fun recordFailure(changeId: String, errorKind: String) {
            failures[changeId] = errorKind
        }

        override suspend fun pendingCount(): Int = pending.size

        override suspend fun pendingFieldNames(entityType: SyncEntityType, entityId: String): Set<String> = emptySet()

        override suspend fun applyRemoteRows(rows: RemoteRows, afterPush: Boolean): ApplyCounters = ApplyCounters()

        override suspend fun localRevision(entityType: SyncEntityType, entityId: String): Long? = null

        override suspend fun readCursor(): Long = cursor

        override suspend fun writeCursor(cursor: Long) {
            this.cursor = cursor
        }

        override suspend fun rebaseFutureHlc(limitMillis: Long, nowMillis: Long): Int {
            if (!rebaseEnabled) return 0
            var count = 0
            pending.replaceAll { change ->
                if (change.hlc.physicalMillis > limitMillis) {
                    count += 1
                    change.copy(hlc = change.hlc.copy(physicalMillis = nowMillis))
                } else {
                    change
                }
            }
            return count
        }
    }

    /** Rejects anything beyond the server window; can also be told to always reject. */
    private class SkewTransport(
        private val serverNow: Long,
        private val maxFuture: Long,
        private val alwaysReject: Boolean = false,
        private val poisonUuid: String? = null,
    ) : SyncTransport {
        val pushed = mutableListOf<List<PushChange>>()

        override suspend fun push(deviceId: String, changes: List<PushChange>): Outcome<PushResponse> {
            pushed += changes
            val tooFuture = changes.any { it.hlc.physicalMillis > serverNow + maxFuture }
            val poison = poisonUuid != null && changes.any { it.uuid == poisonUuid }
            return if (alwaysReject || tooFuture || poison) {
                Outcome.failure(AppError.ClockSkew(serverNow, maxFuture))
            } else {
                Outcome.success(
                    PushResponse(
                        deviceId = deviceId,
                        serverRevision = 1,
                        results = changes.map { ChangeResult(it.entityType, it.uuid, applied = true, revision = 1) },
                        normalized = emptyList(),
                        entities = RemoteRows(),
                    ),
                )
            }
        }

        override suspend fun pull(
            since: Long,
            limit: Int,
            entities: Set<SyncEntityType>,
        ): Outcome<PullResponse> = Outcome.success(PullResponse(0, since, since, false, RemoteRows()))
    }

    private fun engine(store: SyncStore, transport: SyncTransport, time: MutableTime): SyncEngine =
        SyncEngine(
            transport = transport,
            store = store,
            clock = HybridLogicalClock("android-test", time),
            deviceId = "android-test",
            config = SyncConfig(maxChangesPerPush = 10),
        )

    @Test
    fun `future hlc is corrected once and the change is delivered`() = runBlocking {
        val time = MutableTime(serverNow)
        val store = FakeStore(mutableListOf(pending("c1", future)))
        val transport = SkewTransport(serverNow, maxFuture)

        val result = engine(store, transport, time).pushOutbox()

        assertIs<Outcome.Success<PushSummary>>(result)
        assertEquals(1, result.value.applied)
        assertTrue(result.value.clockSkewDetected)
        assertEquals(listOf("c1"), store.acked)
        assertTrue(store.pending.isEmpty())
        assertEquals(2, transport.pushed.size, "one rejected attempt + one corrected retry")
        val retried = transport.pushed.last().first()
        assertTrue(
            retried.hlc.physicalMillis <= serverNow + maxFuture,
            "retry must carry an HLC the server accepts, got ${retried.hlc.physicalMillis}",
        )
        assertTrue(store.failures.isEmpty(), "a corrected change must not be recorded as a failure")
    }

    @Test
    fun `persistent skew keeps every change in the outbox and loses nothing`() = runBlocking {
        val time = MutableTime(serverNow)
        val store = FakeStore(mutableListOf(pending("c1", serverNow), pending("c2", serverNow)))
        val transport = SkewTransport(serverNow, maxFuture, alwaysReject = true)

        val result = engine(store, transport, time).pushOutbox()

        assertIs<Outcome.Success<PushSummary>>(result)
        assertEquals(0, result.value.applied)
        assertEquals(2, result.value.quarantined)
        assertTrue(result.value.clockSkewDetected)
        assertTrue(store.acked.isEmpty(), "nothing may be acknowledged while the server rejects it")
        assertEquals(2, store.pending.size, "no change may be dropped")
        assertEquals(setOf("c1", "c2"), store.failures.keys)
        assertTrue(store.failures.values.all { it == "clock_skew" })
    }

    @Test
    fun `a stubborn head does not block the entries behind it`() = runBlocking {
        val time = MutableTime(serverNow)
        val store = FakeStore(mutableListOf(pending("c1", serverNow), pending("c2", serverNow)))
        // Only the head is rejected; everything else is acceptable once the head is skipped.
        val transport = SkewTransport(serverNow, maxFuture, poisonUuid = "c1")

        val result = engine(store, transport, time).pushOutbox()

        assertIs<Outcome.Success<PushSummary>>(result)
        assertEquals(1, result.value.applied, "the healthy entry must still sync")
        assertEquals(1, result.value.quarantined)
        assertEquals(listOf("c1"), store.pending.map { it.changeId }, "the rejected head stays queued")
        assertEquals("clock_skew", store.failures["c1"])
    }
}
