package io.github.luotianhao21.pangguai.community

import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp
import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.sync.ApplyCounters
import io.github.luotianhao21.pangguai.community.data.sync.ChangeResult
import io.github.luotianhao21.pangguai.community.data.sync.ApplyDecision
import io.github.luotianhao21.pangguai.community.data.sync.ConflictResolver
import io.github.luotianhao21.pangguai.community.data.sync.PullSummary
import io.github.luotianhao21.pangguai.community.data.sync.PushSummary
import io.github.luotianhao21.pangguai.community.data.sync.PendingChange
import io.github.luotianhao21.pangguai.community.data.sync.PullResponse
import io.github.luotianhao21.pangguai.community.data.sync.PushChange
import io.github.luotianhao21.pangguai.community.data.sync.PushResponse
import io.github.luotianhao21.pangguai.community.data.sync.RemoteFolderRow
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

/** Sync protocol: idempotent retries, cursor discipline, tombstones and conflict policy. */
class SyncEngineTest {

    private val now = 1_766_232_000_000L

    class FakeStore(val pending: MutableList<PendingChange>) : SyncStore {
        val acknowledged = mutableListOf<String>()
        val failures = mutableMapOf<String, String>()
        val appliedRows = mutableListOf<RemoteRows>()
        var cursor = 0L

        override suspend fun loadPending(limit: Int): List<PendingChange> = pending.take(limit)

        override suspend fun acknowledge(changeIds: List<String>) {
            acknowledged += changeIds
            pending.removeAll { it.changeId in changeIds }
        }

        override suspend fun recordFailure(changeId: String, errorKind: String) {
            failures[changeId] = errorKind
            pending.replaceAll { if (it.changeId == changeId) it.copy(attemptCount = it.attemptCount + 1) else it }
        }

        override suspend fun pendingCount(): Int = pending.size

        override suspend fun pendingFieldNames(entityType: SyncEntityType, entityId: String): Set<String> = emptySet()

        override suspend fun applyRemoteRows(rows: RemoteRows, afterPush: Boolean): ApplyCounters {
            appliedRows += rows
            return ApplyCounters(applied = rows.size)
        }

        override suspend fun localRevision(entityType: SyncEntityType, entityId: String): Long? = null

        override suspend fun readCursor(): Long = cursor

        override suspend fun writeCursor(cursor: Long) {
            this.cursor = cursor
        }
    }

    private class FakeTransport : SyncTransport {
        val pushCalls = mutableListOf<List<PushChange>>()
        var pushFailure: AppError? = null
        var pullFailure: AppError? = null
        var pages: MutableList<PullResponse> = mutableListOf()
        var responseFactory: (List<PushChange>) -> PushResponse = { changes ->
            PushResponse(
                deviceId = "android-test",
                serverRevision = 10,
                results = changes.map { ChangeResult(it.entityType, it.uuid, applied = true, revision = 10) },
                normalized = emptyList(),
                entities = RemoteRows(),
            )
        }

        override suspend fun push(deviceId: String, changes: List<PushChange>): Outcome<PushResponse> {
            pushCalls += changes
            pushFailure?.let { return Outcome.failure(it) }
            return Outcome.success(responseFactory(changes))
        }

        override suspend fun pull(
            since: Long,
            limit: Int,
            entities: Set<SyncEntityType>,
        ): Outcome<PullResponse> {
            pullFailure?.let { return Outcome.failure(it) }
            return Outcome.success(pages.removeFirstOrNull() ?: PullResponse(0, since, since, false, RemoteRows()))
        }
    }

    private fun pending(id: String, entityId: String = id) = PendingChange(
        changeId = id,
        entityType = SyncEntityType.FOLDER,
        entityId = entityId,
        hlc = HlcTimestamp(now, 0, "android-test"),
        deleted = false,
        fieldsJson = """{"name":"阳台"}""",
        createdAtMillis = now,
    )

    private fun engine(store: FakeStore, transport: FakeTransport): SyncEngine =
        SyncEngine(
            transport = transport,
            store = store,
            clock = HybridLogicalClock("android-test", TimeProvider { now }),
            deviceId = "android-test",
            config = SyncConfig(maxChangesPerPush = 2, pullPageSize = 2, maxPullPagesPerRun = 5),
        )

    @Test
    fun `push acknowledges the whole batch and reports counts`() = runBlocking {
        val store = FakeStore(mutableListOf(pending("c1"), pending("c2")))
        val transport = FakeTransport()
        val result = engine(store, transport).pushOutbox()

        assertIs<Outcome.Success<*>>(result)
        assertEquals(2, store.acknowledged.size)
        assertTrue(store.pending.isEmpty())
        assertEquals(1, transport.pushCalls.size)
        assertEquals(listOf("c1", "c2"), transport.pushCalls.first().map { it.uuid })
    }

    @Test
    fun `duplicate and stale results are counted but still acknowledged`() = runBlocking {
        val store = FakeStore(mutableListOf(pending("c1"), pending("c2")))
        val transport = FakeTransport()
        transport.responseFactory = { changes ->
            PushResponse(
                deviceId = "android-test",
                serverRevision = 11,
                results = listOf(
                    ChangeResult(changes[0].entityType, changes[0].uuid, applied = false, revision = 9, reason = "duplicate"),
                    ChangeResult(changes[1].entityType, changes[1].uuid, applied = false, revision = 9, reason = "stale"),
                ),
                normalized = emptyList(),
                entities = RemoteRows(),
            )
        }
        val result = engine(store, transport).pushOutbox()
        assertIs<Outcome.Success<*>>(result)
        val summary = (result as Outcome.Success<*>).value as PushSummary
        assertEquals(1, summary.duplicates)
        assertEquals(1, summary.stale)
        assertTrue(store.pending.isEmpty(), "both change kinds are decided, so the outbox is drained")
    }

    @Test
    fun `transport failure keeps changes queued with the same id for the retry`() = runBlocking {
        val store = FakeStore(mutableListOf(pending("c1")))
        val transport = FakeTransport()
        transport.pushFailure = AppError.Network("offline")
        val engine = engine(store, transport)

        val first = engine.pushOutbox()
        assertIs<Outcome.Success<*>>(first)
        assertEquals(1, store.failures.size)
        assertEquals(1, store.pending.size)

        transport.pushFailure = null
        engine.pushOutbox()
        assertEquals(2, transport.pushCalls.size, "the failed attempt is retried")
        assertTrue(transport.pushCalls.all { call -> call.map { it.uuid } == listOf("c1") })
        assertTrue(store.pending.isEmpty())
    }

    @Test
    fun `push response entities are applied and tombstones win`() = runBlocking {
        val store = FakeStore(mutableListOf(pending("c1", entityId = "f1")))
        val transport = FakeTransport()
        transport.responseFactory = { changes ->
            PushResponse(
                deviceId = "android-test",
                serverRevision = 12,
                results = changes.map { ChangeResult(it.entityType, it.uuid, true, 12) },
                normalized = emptyList(),
                entities = RemoteRows(
                    folders = listOf(
                        RemoteFolderRow(
                            uuid = "f1",
                            name = "阳台",
                            icon = "star",
                            sortRank = 1.0,
                            deleted = true,
                            revision = 12,
                        ),
                    ),
                ),
            )
        }
        engine(store, transport).pushOutbox()
        assertEquals(1, store.appliedRows.size)
        assertTrue(store.appliedRows.first().folders.first().deleted)
    }

    @Test
    fun `pull advances the cursor only after the page is applied`() = runBlocking {
        val store = FakeStore(mutableListOf())
        val transport = FakeTransport()
        transport.pages = mutableListOf(
            PullResponse(
                serverRevision = 20,
                since = 0,
                nextCursor = 5,
                hasMore = true,
                rows = RemoteRows(folders = listOf(RemoteFolderRow("f1", "阳台", null, 1.0, false, 5))),
            ),
            PullResponse(
                serverRevision = 20,
                since = 5,
                nextCursor = 20,
                hasMore = false,
                rows = RemoteRows(folders = listOf(RemoteFolderRow("f2", "阳台2", null, 2.0, false, 20))),
            ),
        )
        val result = engine(store, transport).pullChanges()

        assertIs<Outcome.Success<*>>(result)
        val summary = (result as Outcome.Success<*>).value as PullSummary
        assertEquals(2, summary.pages)
        assertEquals(2, summary.appliedRows)
        assertEquals(20L, store.cursor)
        assertEquals(2, store.appliedRows.size)
    }

    @Test
    fun `pull stops on failure without moving the cursor`() = runBlocking {
        val store = FakeStore(mutableListOf())
        store.cursor = 7L
        val transport = FakeTransport()
        transport.pullFailure = AppError.Network("offline")
        val result = engine(store, transport).pullChanges()
        assertIs<Outcome.Failure>(result)
        assertEquals(7L, store.cursor)
    }

    @Test
    fun `apply policy protects unsynced fields and ignores older revisions`() {
        // No local row yet: apply.
        assertEquals(ApplyDecision.APPLY, ConflictResolver.decide(10L, null, emptySet()))
        // Local revision is newer than the server row: ignore.
        assertEquals(ApplyDecision.IGNORE, ConflictResolver.decide(10L, 12L, emptySet()))
        // Unsynced local edits: keep them until the next push resolves the merge.
        assertEquals(
            ApplyDecision.KEEP_LOCAL_PENDING,
            ConflictResolver.decide(12L, 12L, setOf("name")),
        )
        // Same revision without pending fields is safe to overwrite.
        assertEquals(ApplyDecision.APPLY, ConflictResolver.decide(12L, 12L, emptySet()))
    }
}
