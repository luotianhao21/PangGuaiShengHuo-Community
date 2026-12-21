package io.github.luotianhao21.pangguai.community.data.sync

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import io.github.luotianhao21.pangguai.community.app.PangGuaiApplication
import io.github.luotianhao21.pangguai.community.core.hlc.HybridLogicalClock
import io.github.luotianhao21.pangguai.community.core.log.PgLogger
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.repository.HlcProvider
import io.github.luotianhao21.pangguai.community.data.repository.SessionRepository
import io.github.luotianhao21.pangguai.community.data.remote.api.CommunityApi
import io.github.luotianhao21.pangguai.community.data.remote.dto.HlcDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.SyncChangeDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.SyncPushRequestDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.toDomain
import io.github.luotianhao21.pangguai.community.data.remote.dto.toTimestamp
import io.github.luotianhao21.pangguai.community.data.remote.dto.toDto
import io.github.luotianhao21.pangguai.community.data.local.prefs.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Single entry point for syncing: serialises runs (one push/pull at a time), resolves the
 * current account, and reports a compact result for the UI.
 */
class SyncCoordinator(
    private val api: CommunityApi,
    private val sessionRepository: SessionRepository,
    private val database: PangGuaiDatabase,
    private val settingsStore: SettingsStore,
    private val hlcProvider: HlcProvider,
    private val json: Json,
    private val time: TimeProvider,
) {
    private val mutex = Mutex()

    suspend fun pendingCount(): Int {
        val accountKey = sessionRepository.currentAccountKey() ?: return 0
        return database.outboxDao().pendingCount(accountKey)
    }

    suspend fun syncNow(): Outcome<SyncReport> = mutex.withLock {
        val accountKey = sessionRepository.currentAccountKey()
            ?: return@withLock Outcome.failure(AppError.Unauthorized("尚未登录胖乖账号"))
        val settings = settingsStore.current()
        if (!settings.syncEnabled) {
            return@withLock Outcome.failure(AppError.InvalidInput("同步已在设置中关闭"))
        }

        val store = RoomSyncStore(database, accountKey, json)
        val clock = hlcProvider.clockFor(accountKey)
        val transport = CommunitySyncTransport(api, sessionRepository, json)
        val engine = SyncEngine(
            transport = transport,
            store = store,
            clock = clock,
            deviceId = settings.installId.ifBlank { "android-unknown" },
        )
        val result = engine.syncOnce(time.nowMillis())
        if (result is Outcome.Success) {
            val now = time.nowMillis()
            database.accountDao().markSynced(accountKey, now)
            database.syncStateDao().markPushed(accountKey, now)
            settingsStore.setLastSyncAt(now)
        } else if (result is Outcome.Failure) {
            PgLogger.w("sync", "sync failed: ${result.error.kind}")
        }
        result
    }
}

/** `SyncTransport` backed by the community HTTP API and the current session token. */
class CommunitySyncTransport(
    private val api: CommunityApi,
    private val sessionRepository: SessionRepository,
    private val json: Json,
) : SyncTransport {

    override suspend fun push(deviceId: String, changes: List<PushChange>): Outcome<PushResponse> {
        val token = when (val access = sessionRepository.accessToken()) {
            is Outcome.Failure -> return access
            is Outcome.Success -> access.value
        }
        val request = SyncPushRequestDto(
            deviceId = deviceId,
            changes = changes.map { change ->
                SyncChangeDto(
                    entity = change.entityType.wireName,
                    uuid = change.uuid,
                    hlc = change.hlc.toDto(),
                    deleted = change.deleted,
                    fields = change.fieldsJson?.let { parseObject(it) },
                )
            },
        )
        return when (val response = api.push(token, request)) {
            is Outcome.Failure -> response
            is Outcome.Success -> Outcome.success(response.value.toDomain())
        }
    }

    override suspend fun pull(
        since: Long,
        limit: Int,
        entities: Set<SyncEntityType>,
    ): Outcome<PullResponse> {
        val token = when (val access = sessionRepository.accessToken()) {
            is Outcome.Failure -> return access
            is Outcome.Success -> access.value
        }
        return when (val response = api.pull(token, since, limit, entities)) {
            is Outcome.Failure -> response
            is Outcome.Success -> Outcome.success(response.value.toDomain())
        }
    }

    private fun parseObject(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
}

/**
 * Best-effort background sync. Started by the UI (or an alarm) and stops itself when done; it is
 * deliberately not a foreground service because a sync round is short and user initiated.
 */
class BackgroundSyncService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as? PangGuaiApplication)?.container
        if (container == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        scope.launch {
            runCatching { container.syncCoordinator.syncNow() }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            runCatching { context.startService(Intent(context, BackgroundSyncService::class.java)) }
        }
    }
}

/** Helper used by the UI to express "sync when possible" without awaiting the result. */
fun SyncCoordinator.requestSync(scope: CoroutineScope) {
    scope.launch { syncNow() }
}

/** HLC stamps used in diagnostics screens. */
fun HybridLogicalClock.stampLabel(): String = snapshot()?.encode() ?: "none"

/** DTO helper kept here to avoid importing kotlinx.json in the engine. */
fun HlcDto.asTimestamp() = toTimestamp()
