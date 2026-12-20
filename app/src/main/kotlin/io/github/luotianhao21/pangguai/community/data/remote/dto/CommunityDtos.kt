package io.github.luotianhao21.pangguai.community.data.remote.dto

import io.github.luotianhao21.pangguai.community.core.hlc.HlcTimestamp
import io.github.luotianhao21.pangguai.community.data.sync.ChangeResult
import io.github.luotianhao21.pangguai.community.data.sync.NormalizedCorrection
import io.github.luotianhao21.pangguai.community.data.sync.PullResponse
import io.github.luotianhao21.pangguai.community.data.sync.PushResponse
import io.github.luotianhao21.pangguai.community.data.sync.RemoteFolderRow
import io.github.luotianhao21.pangguai.community.data.sync.RemoteHistoryRow
import io.github.luotianhao21.pangguai.community.data.sync.RemotePlacementRow
import io.github.luotianhao21.pangguai.community.data.sync.RemoteRows
import io.github.luotianhao21.pangguai.community.data.sync.SyncEntityType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Wire models for `docs/contracts/openapi.yaml` v1.
 *
 * Rules followed throughout:
 *  - every field the server may omit has a default, so an additive server change never breaks
 *    deserialization (`ignoreUnknownKeys` is enabled in the shared [kotlinx.serialization.json.Json]);
 *  - unknown enum values degrade to a nullable/unmapped string instead of throwing;
 *  - nothing here references Android classes, so the DTO layer is unit-testable.
 */
@Serializable
data class DeviceDescriptorDto(
    val deviceKey: String,
    val name: String? = null,
    val platform: String = "android",
)

@Serializable
data class AuthExchangeRequestDto(
    val proof: String,
    val proofType: String = "access_token",
    val device: DeviceDescriptorDto,
)

@Serializable
data class RefreshRequestDto(val refreshToken: String)

@Serializable
data class LogoutRequestDto(val refreshToken: String)

@Serializable
data class UpstreamRefDto(
    val provider: String = "pangguai",
    val uid: String = "",
)

@Serializable
data class UserDto(
    val id: String = "",
    val displayName: String = "",
    val upstream: UpstreamRefDto? = null,
    val createdAt: String? = null,
    val lastLoginAt: String? = null,
)

@Serializable
data class DeviceDto(
    val deviceKey: String = "",
    val name: String? = null,
    val platform: String = "android",
    val lastSeenAt: String? = null,
    val revoked: Boolean = false,
    val current: Boolean? = null,
)

@Serializable
data class AuthResponseDto(
    val accessToken: String = "",
    val tokenType: String = "Bearer",
    val expiresIn: Long = 0,
    val refreshToken: String = "",
    val refreshExpiresIn: Long = 0,
    val user: UserDto = UserDto(),
    val device: DeviceDto = DeviceDto(),
)

@Serializable
data class SyncSettingsDto(
    val accessTokenTtlSeconds: Long? = null,
    val syncMaxChanges: Int? = null,
    val syncMaxBytes: Long? = null,
)

@Serializable
data class MeResponseDto(
    val user: UserDto = UserDto(),
    val devices: List<DeviceDto> = emptyList(),
    val serverTime: String? = null,
    val settings: SyncSettingsDto? = null,
)

@Serializable
data class HlcDto(
    val wall: Long,
    val counter: Int,
    val deviceId: String,
)

@Serializable
data class SyncChangeDto(
    val entity: String,
    val uuid: String,
    val hlc: HlcDto,
    val deleted: Boolean? = null,
    val fields: JsonObject? = null,
)

@Serializable
data class SyncPushRequestDto(
    val deviceId: String,
    val changes: List<SyncChangeDto>,
)

@Serializable
data class SyncChangeResultDto(
    val entity: String = "",
    val uuid: String = "",
    val applied: Boolean = false,
    val revision: Long = 0,
    val reason: String? = null,
)

@Serializable
data class NormalizedCorrectionDto(
    val entity: String = "",
    val uuid: String = "",
    val field: String = "",
    val from: String? = null,
    val to: String? = null,
    val reason: String = "",
)

@Serializable
data class FolderRowDto(
    val entity: String? = "folder",
    val uuid: String = "",
    val name: String = "",
    val icon: String? = null,
    val sortRank: Double = 0.0,
    val deleted: Boolean = false,
    val revision: Long = 0,
    val updatedAt: String? = null,
)

@Serializable
data class PlacementRowDto(
    val entity: String? = "placement",
    val uuid: String = "",
    val folderUuid: String? = null,
    val deviceKey: String = "",
    val rawName: String = "",
    val note: String? = null,
    val deviceType: String = "unknown",
    val sortRank: Double = 0.0,
    val lastSeenAt: Long? = null,
    val deleted: Boolean = false,
    val revision: Long = 0,
    val updatedAt: String? = null,
)

@Serializable
data class HistoryRowDto(
    val entity: String? = "history",
    val uuid: String = "",
    val deviceKey: String = "",
    val rawName: String = "",
    val deviceType: String = "unknown",
    val lastSeenAt: Long? = null,
    val deleted: Boolean = false,
    val revision: Long = 0,
    val updatedAt: String? = null,
)

@Serializable
data class SyncEntitiesDto(
    val folders: List<FolderRowDto> = emptyList(),
    val placements: List<PlacementRowDto> = emptyList(),
    val history: List<HistoryRowDto> = emptyList(),
)

@Serializable
data class SyncPushResponseDto(
    val deviceId: String? = null,
    val serverRevision: Long = 0,
    val results: List<SyncChangeResultDto> = emptyList(),
    val normalized: List<NormalizedCorrectionDto> = emptyList(),
    val entities: SyncEntitiesDto = SyncEntitiesDto(),
)

@Serializable
data class SyncPullResponseDto(
    val serverRevision: Long = 0,
    val since: Long = 0,
    val nextCursor: Long = 0,
    val hasMore: Boolean = false,
    val folders: List<FolderRowDto> = emptyList(),
    val placements: List<PlacementRowDto> = emptyList(),
    val history: List<HistoryRowDto> = emptyList(),
)

@Serializable
data class ReleaseDto(
    val id: Long = 0,
    val platform: String = "android",
    val channel: String = "stable",
    val versionName: String = "",
    val versionCode: Long = 0,
    val packageName: String = "",
    val fileName: String = "",
    val size: Long = 0,
    val sha256: String = "",
    val publishedAt: String? = null,
    @SerialName("publishedBy") val publishedBy: String? = null,
    val yanked: Boolean = false,
    val yankedAt: String? = null,
    val yankReason: String? = null,
    val notes: String? = null,
    val downloadUrl: String = "",
)

@Serializable
data class UpdateResponseDto(
    val updateAvailable: Boolean = false,
    val platform: String = "android",
    val channel: String = "stable",
    val currentVersionCode: Long = 0,
    val serverTime: String? = null,
    val latest: ReleaseDto? = null,
)

// ---------------------------------------------------------------------------------------------
// DTO → domain sync model
// ---------------------------------------------------------------------------------------------

fun HlcDto.toTimestamp(): HlcTimestamp = HlcTimestamp(wall, counter, deviceId)

fun HlcTimestamp.toDto(): HlcDto = HlcDto(physicalMillis, logical, deviceId)

fun SyncEntitiesDto.toRemoteRows(): RemoteRows = RemoteRows(
    folders = folders.map { it.toRemote() },
    placements = placements.map { it.toRemote() },
    history = history.map { it.toRemote() },
)

fun FolderRowDto.toRemote(): RemoteFolderRow = RemoteFolderRow(
    uuid = uuid,
    name = name,
    icon = icon,
    sortRank = sortRank,
    deleted = deleted,
    revision = revision,
    updatedAt = updatedAt,
)

fun PlacementRowDto.toRemote(): RemotePlacementRow = RemotePlacementRow(
    uuid = uuid,
    folderUuid = folderUuid,
    deviceKey = deviceKey,
    rawName = rawName,
    note = note,
    deviceType = deviceType,
    sortRank = sortRank,
    lastSeenAt = lastSeenAt,
    deleted = deleted,
    revision = revision,
    updatedAt = updatedAt,
)

fun HistoryRowDto.toRemote(): RemoteHistoryRow = RemoteHistoryRow(
    uuid = uuid,
    deviceKey = deviceKey,
    rawName = rawName,
    deviceType = deviceType,
    lastSeenAt = lastSeenAt,
    deleted = deleted,
    revision = revision,
    updatedAt = updatedAt,
)

fun SyncPushResponseDto.toDomain(): PushResponse = PushResponse(
    deviceId = deviceId.orEmpty(),
    serverRevision = serverRevision,
    results = results.mapNotNull { dto ->
        SyncEntityType.fromWire(dto.entity)?.let { type ->
            ChangeResult(
                entityType = type,
                uuid = dto.uuid,
                applied = dto.applied,
                revision = dto.revision,
                reason = dto.reason,
            )
        }
    },
    normalized = normalized.mapNotNull { dto ->
        SyncEntityType.fromWire(dto.entity)?.let { type ->
            NormalizedCorrection(
                entityType = type,
                uuid = dto.uuid,
                field = dto.field,
                from = dto.from,
                to = dto.to,
                reason = dto.reason,
            )
        }
    },
    entities = entities.toRemoteRows(),
)

fun SyncPullResponseDto.toDomain(): PullResponse = PullResponse(
    serverRevision = serverRevision,
    since = since,
    nextCursor = nextCursor,
    hasMore = hasMore,
    rows = RemoteRows(
        folders = folders.map { it.toRemote() },
        placements = placements.map { it.toRemote() },
        history = history.map { it.toRemote() },
    ),
)
