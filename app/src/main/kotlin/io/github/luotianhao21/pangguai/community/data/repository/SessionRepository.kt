package io.github.luotianhao21.pangguai.community.data.repository

import io.github.luotianhao21.pangguai.community.core.id.AccountKeys
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.local.db.AccountEntity
import io.github.luotianhao21.pangguai.community.data.local.db.PangGuaiDatabase
import io.github.luotianhao21.pangguai.community.data.local.prefs.SettingsStore
import io.github.luotianhao21.pangguai.community.data.local.secure.SessionMaterial
import io.github.luotianhao21.pangguai.community.data.local.secure.SessionStore
import io.github.luotianhao21.pangguai.community.data.local.secure.maskPhone
import io.github.luotianhao21.pangguai.community.data.remote.api.CommunityApi
import io.github.luotianhao21.pangguai.community.data.remote.dto.AuthExchangeRequestDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.AuthResponseDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.DeviceDescriptorDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the community-server session.
 *
 * Refresh is **serialised** with a [Mutex]: refresh tokens are single-use and a concurrent
 * refresh is treated as replay by the server, which revokes the whole token family
 * (`openapi.yaml`, `/auth/refresh`).
 */
class SessionRepository(
    private val api: CommunityApi,
    private val sessionStore: SessionStore,
    private val settingsStore: SettingsStore,
    private val database: PangGuaiDatabase,
    private val time: TimeProvider,
    private val accessTokenTtlMillis: Long = 3_600_000L,
) {
    private val _session = MutableStateFlow<SessionMaterial?>(null)
    val session: StateFlow<SessionMaterial?> = _session.asStateFlow()

    private val refreshMutex = Mutex()

    suspend fun restore(): Outcome<SessionMaterial?> {
        val stored = sessionStore.load()
        _session.value = stored
        if (stored != null) {
            database.accountDao().upsert(
                AccountEntity(
                    accountKey = stored.accountKey,
                    userId = null,
                    displayName = stored.displayName,
                    maskedPhone = stored.maskedPhone,
                    boundAtMillis = time.nowMillis(),
                    lastSyncedAtMillis = null,
                    active = true,
                ),
            )
            database.accountDao().setActive(stored.accountKey)
        }
        return Outcome.success(stored)
    }

    /**
     * Binds an account by trading the short-lived upstream proof for our own tokens
     * (`POST /auth/exchange`). The proof itself is never persisted.
     */
    suspend fun bind(proof: String, fallbackDisplayName: String? = null): Outcome<SessionMaterial> {
        if (proof.isBlank()) return Outcome.failure(AppError.InvalidInput("上游证明为空"))
        val installId = settingsStore.installId()
        val request = AuthExchangeRequestDto(
            proof = proof,
            device = DeviceDescriptorDto(deviceKey = installId),
        )
        return when (val response = api.exchangeProof(request)) {
            is Outcome.Failure -> response
            is Outcome.Success -> persist(response.value, fallbackDisplayName)
        }
    }

    /** Guarantees a usable access token, refreshing once when it is about to expire. */
    suspend fun accessToken(forceRefresh: Boolean = false): Outcome<String> {
        val current = _session.value ?: return Outcome.failure(AppError.Unauthorized("尚未登录胖乖账号"))
        val stillValid = current.accessExpiresAtMillis - time.nowMillis() > ACCESS_SAFETY_MARGIN_MILLIS
        if (!forceRefresh && stillValid) return Outcome.success(current.accessToken)
        return refreshMutex.withLock {
            val latest = _session.value ?: return@withLock Outcome.failure(AppError.Unauthorized("尚未登录胖乖账号"))
            val nowValid = latest.accessExpiresAtMillis - time.nowMillis() > ACCESS_SAFETY_MARGIN_MILLIS
            if (nowValid && !forceRefresh) return@withLock Outcome.success(latest.accessToken)

            when (val refreshed = api.refresh(latest.refreshToken)) {
                is Outcome.Failure -> {
                    if (refreshed.error is AppError.Unauthorized) signOutLocally()
                    Outcome.failure(refreshed.error)
                }
                is Outcome.Success -> {
                    val merged = persist(refreshed.value, latest.displayName)
                    if (merged is Outcome.Success) Outcome.success(merged.value.accessToken) else Outcome.failure((merged as Outcome.Failure).error)
                }
            }
        }
    }

    suspend fun logout(): Outcome<Unit> {
        val current = _session.value
        if (current != null) {
            // Best effort: a failed logout must still clear local state.
            api.logout(current.refreshToken)
        }
        signOutLocally()
        return Outcome.success(Unit)
    }

    suspend fun currentAccountKey(): String? = _session.value?.accountKey

    fun deviceKey(): String? = _session.value?.deviceKey

    private suspend fun persist(response: AuthResponseDto, fallbackDisplayName: String?): Outcome<SessionMaterial> {
        if (response.accessToken.isBlank() || response.refreshToken.isBlank()) {
            return Outcome.failure(AppError.Serialization("登录响应缺少令牌"))
        }
        val upstreamUid = response.user.upstream?.uid.orEmpty().ifBlank { response.user.id }
        val accountKey = AccountKeys.of(upstreamUid)
        val now = time.nowMillis()
        val displayName = response.user.displayName.ifBlank { fallbackDisplayName ?: "胖乖用户" }
        val material = SessionMaterial(
            accountKey = accountKey,
            accessToken = response.accessToken,
            refreshToken = response.refreshToken,
            accessExpiresAtMillis = now + (response.expiresIn.takeIf { it > 0 } ?: accessTokenTtlMillis / 1000).let { it * 1000 },
            refreshExpiresAtMillis = now + (response.refreshExpiresIn.takeIf { it > 0 } ?: 0L) * 1000,
            deviceKey = response.device.deviceKey.ifBlank { response.device.deviceKey },
            displayName = displayName,
            maskedPhone = null,
            upstreamUid = response.user.upstream?.uid?.takeIf { it.isNotBlank() },
        )
        sessionStore.save(material)
        _session.value = material
        database.accountDao().upsert(
            AccountEntity(
                accountKey = accountKey,
                userId = response.user.id,
                displayName = displayName,
                maskedPhone = material.maskedPhone,
                boundAtMillis = now,
                lastSyncedAtMillis = database.accountDao().find(accountKey)?.lastSyncedAtMillis,
                active = true,
            ),
        )
        database.accountDao().setActive(accountKey)
        return Outcome.success(material)
    }

    private suspend fun signOutLocally() {
        sessionStore.clear()
        _session.value = null
    }

    companion object {
        private const val ACCESS_SAFETY_MARGIN_MILLIS = 60_000L
    }
}
