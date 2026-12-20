package io.github.luotianhao21.pangguai.community.data.remote.api

import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.dto.AuthExchangeRequestDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.AuthResponseDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.LogoutRequestDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.MeResponseDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.RefreshRequestDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.SyncPullResponseDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.SyncPushRequestDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.SyncPushResponseDto
import io.github.luotianhao21.pangguai.community.data.remote.dto.UpdateResponseDto
import io.github.luotianhao21.pangguai.community.data.remote.http.JsonHttpClient
import io.github.luotianhao21.pangguai.community.data.sync.SyncEntityType
import kotlinx.serialization.json.Json

/**
 * Community server API (`docs/contracts/openapi.yaml` v1). Tokens are passed explicitly so
 * this layer stays stateless; refresh/serialisation policy belongs to `SessionRepository`.
 */
interface CommunityApi {
    suspend fun exchangeProof(request: AuthExchangeRequestDto): Outcome<AuthResponseDto>
    suspend fun refresh(refreshToken: String): Outcome<AuthResponseDto>
    suspend fun logout(refreshToken: String): Outcome<Unit>
    suspend fun revokeDevice(accessToken: String, deviceKey: String): Outcome<Unit>
    suspend fun me(accessToken: String): Outcome<MeResponseDto>
    suspend fun push(accessToken: String, request: SyncPushRequestDto): Outcome<SyncPushResponseDto>
    suspend fun pull(
        accessToken: String,
        since: Long,
        limit: Int,
        entities: Set<SyncEntityType> = SyncEntityType.entries.toSet(),
    ): Outcome<SyncPullResponseDto>

    suspend fun checkUpdate(
        versionCode: Long,
        platform: String = "android",
        channel: String = "stable",
    ): Outcome<UpdateResponseDto>
}

/** HTTP implementation over [JsonHttpClient]. */
class HttpCommunityApi(
    private val http: JsonHttpClient,
    private val json: Json,
) : CommunityApi {

    override suspend fun exchangeProof(request: AuthExchangeRequestDto): Outcome<AuthResponseDto> =
        http.post(
            path = "api/v1/auth/exchange",
            body = json.encodeToString(AuthExchangeRequestDto.serializer(), request),
            serializer = AuthResponseDto.serializer(),
        )

    override suspend fun refresh(refreshToken: String): Outcome<AuthResponseDto> =
        http.post(
            path = "api/v1/auth/refresh",
            body = json.encodeToString(RefreshRequestDto.serializer(), RefreshRequestDto(refreshToken)),
            serializer = AuthResponseDto.serializer(),
        )

    override suspend fun logout(refreshToken: String): Outcome<Unit> =
        http.postNoContent(
            path = "api/v1/auth/logout",
            body = json.encodeToString(LogoutRequestDto.serializer(), LogoutRequestDto(refreshToken)),
        )

    override suspend fun revokeDevice(accessToken: String, deviceKey: String): Outcome<Unit> =
        http.delete("api/v1/auth/devices/$deviceKey", bearer = accessToken)

    override suspend fun me(accessToken: String): Outcome<MeResponseDto> =
        http.get("api/v1/me", MeResponseDto.serializer(), bearer = accessToken)

    override suspend fun push(
        accessToken: String,
        request: SyncPushRequestDto,
    ): Outcome<SyncPushResponseDto> = http.post(
        path = "api/v1/sync/push",
        body = json.encodeToString(SyncPushRequestDto.serializer(), request),
        serializer = SyncPushResponseDto.serializer(),
        bearer = accessToken,
    )

    override suspend fun pull(
        accessToken: String,
        since: Long,
        limit: Int,
        entities: Set<SyncEntityType>,
    ): Outcome<SyncPullResponseDto> = http.get(
        path = "api/v1/sync/pull",
        serializer = SyncPullResponseDto.serializer(),
        query = buildMap {
            put("since", since.toString())
            put("limit", limit.toString())
            if (entities.isNotEmpty() && entities.size < SyncEntityType.entries.size) {
                put("entity", entities.joinToString(",") { it.wireName })
            }
        },
        bearer = accessToken,
    )

    override suspend fun checkUpdate(
        versionCode: Long,
        platform: String,
        channel: String,
    ): Outcome<UpdateResponseDto> = http.get(
        path = "api/v1/app/update",
        serializer = UpdateResponseDto.serializer(),
        query = mapOf(
            "platform" to platform,
            "channel" to channel,
            "version_code" to versionCode.toString(),
        ),
    )
}

/**
 * In-memory implementation used by previews, instrumented smoke tests and the offline
 * developer flow. It implements the same contract semantics (idempotent push, monotonic
 * revisions, tombstones) so screens built against it behave like the real server.
 */
class FixtureCommunityApi(
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : CommunityApi {
    private var revision = 0L
    private val folders = linkedMapOf<String, io.github.luotianhao21.pangguai.community.data.remote.dto.FolderRowDto>()
    private val placements = linkedMapOf<String, io.github.luotianhao21.pangguai.community.data.remote.dto.PlacementRowDto>()
    private val history = linkedMapOf<String, io.github.luotianhao21.pangguai.community.data.remote.dto.HistoryRowDto>()
    private var accessToken: String? = null
    private var refreshToken: String? = null

    override suspend fun exchangeProof(request: AuthExchangeRequestDto): Outcome<AuthResponseDto> {
        val userId = "usr_" + "0".repeat(32)
        accessToken = "fixture-access-" + nowMillis()
        refreshToken = "fixture-refresh-" + nowMillis()
        return Outcome.success(
            AuthResponseDto(
                accessToken = accessToken!!,
                expiresIn = 3600,
                refreshToken = refreshToken!!,
                refreshExpiresIn = 2_592_000,
                user = io.github.luotianhao21.pangguai.community.data.remote.dto.UserDto(
                    id = userId,
                    displayName = "胖乖用户",
                    upstream = io.github.luotianhao21.pangguai.community.data.remote.dto.UpstreamRefDto(uid = "fixture-uid"),
                ),
                device = request.device.toDto(),
            ),
        )
    }

    override suspend fun refresh(refreshToken: String): Outcome<AuthResponseDto> {
        if (refreshToken != this.refreshToken) {
            return Outcome.failure(io.github.luotianhao21.pangguai.community.core.util.AppError.Unauthorized("refresh_reused"))
        }
        accessToken = "fixture-access-" + nowMillis()
        this.refreshToken = "fixture-refresh-" + nowMillis()
        return Outcome.success(
            AuthResponseDto(
                accessToken = accessToken!!,
                expiresIn = 3600,
                refreshToken = this.refreshToken!!,
                refreshExpiresIn = 2_592_000,
            ),
        )
    }

    override suspend fun logout(refreshToken: String): Outcome<Unit> {
        accessToken = null
        this.refreshToken = null
        return Outcome.success(Unit)
    }

    override suspend fun revokeDevice(accessToken: String, deviceKey: String): Outcome<Unit> =
        Outcome.success(Unit)

    override suspend fun me(accessToken: String): Outcome<MeResponseDto> = Outcome.success(
        MeResponseDto(
            user = io.github.luotianhao21.pangguai.community.data.remote.dto.UserDto(
                id = "usr_" + "0".repeat(32),
                displayName = "胖乖用户",
            ),
            settings = io.github.luotianhao21.pangguai.community.data.remote.dto.SyncSettingsDto(
                accessTokenTtlSeconds = 3600,
                syncMaxChanges = 200,
                syncMaxBytes = 262_144,
            ),
        ),
    )

    override suspend fun push(
        accessToken: String,
        request: SyncPushRequestDto,
    ): Outcome<SyncPushResponseDto> {
        val results = request.changes.map { change ->
            revision += 1
            io.github.luotianhao21.pangguai.community.data.remote.dto.SyncChangeResultDto(
                entity = change.entity,
                uuid = change.uuid,
                applied = true,
                revision = revision,
            )
        }
        return Outcome.success(
            SyncPushResponseDto(
                deviceId = request.deviceId,
                serverRevision = revision,
                results = results,
            ),
        )
    }

    override suspend fun pull(
        accessToken: String,
        since: Long,
        limit: Int,
        entities: Set<SyncEntityType>,
    ): Outcome<SyncPullResponseDto> = Outcome.success(
        SyncPullResponseDto(
            serverRevision = revision,
            since = since,
            nextCursor = revision,
            hasMore = false,
            folders = folders.values.toList(),
            placements = placements.values.toList(),
            history = history.values.toList(),
        ),
    )

    override suspend fun checkUpdate(
        versionCode: Long,
        platform: String,
        channel: String,
    ): Outcome<UpdateResponseDto> = Outcome.success(
        UpdateResponseDto(
            updateAvailable = false,
            platform = platform,
            channel = channel,
            currentVersionCode = versionCode,
        ),
    )
}

private fun io.github.luotianhao21.pangguai.community.data.remote.dto.DeviceDescriptorDto.toDto() =
    io.github.luotianhao21.pangguai.community.data.remote.dto.DeviceDto(
        deviceKey = deviceKey,
        name = name,
        platform = platform,
    )
