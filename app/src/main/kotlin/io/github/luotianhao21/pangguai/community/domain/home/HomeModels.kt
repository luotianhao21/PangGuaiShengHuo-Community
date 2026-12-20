package io.github.luotianhao21.pangguai.community.domain.home

import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.remark.DeviceNaming

/**
 * A home-screen folder.
 *
 * Folders are **single level** by contract (`docs/contracts/sync.md` §2.1, §12): a folder
 * cannot contain another folder, only device placements. This mirrors the server model
 * exactly, so what the UI renders is what the server stores.
 */
data class Folder(
    val accountKey: String,
    val uuid: String,
    val name: String,
    val iconKey: String?,
    val sortRank: Double,
    val deleted: Boolean = false,
    val revision: Long = 0L,
) {
    val displayName: String get() = name.ifBlank { "未命名文件夹" }
}

/**
 * A device card on the home screen. `folderUuid == null` means "home root".
 *
 * [note] is the user's remark; [rawName] is the official name printed on the machine and is
 * never overwritten — the remark sheet shows it read-only.
 */
data class Placement(
    val accountKey: String,
    val uuid: String,
    val folderUuid: String?,
    val deviceKey: String,
    val rawName: String,
    val note: String?,
    val deviceTypeToken: String,
    val sortRank: Double,
    val lastSeenAt: Long?,
    val deleted: Boolean = false,
    val revision: Long = 0L,
) {
    val type: DeviceType get() = DeviceType.fromToken(deviceTypeToken)

    /** Card title: the remark when present, otherwise the official name. */
    val displayName: String get() = DeviceNaming.displayName(rawName, note)

    /** Read-only official name shown inside the remark editor (null when no remark). */
    val originalNameLabel: String? get() = DeviceNaming.originalNameLabel(rawName, note)
}

/** A history row. History has no remark: it mirrors the official device name only. */
data class HistoryEntry(
    val accountKey: String,
    val uuid: String,
    val deviceKey: String,
    val rawName: String,
    val deviceTypeToken: String,
    val lastSeenAt: Long?,
    val deleted: Boolean = false,
    val revision: Long = 0L,
) {
    val type: DeviceType get() = DeviceType.fromToken(deviceTypeToken)
    val displayName: String get() = rawName.ifBlank { "未命名设备" }
}

enum class HomeEntryKind { FOLDER, PLACEMENT }

/** One renderable slot in the grid: either a folder card or a device card. */
data class HomeEntry(
    val kind: HomeEntryKind,
    val id: String,
    val sortRank: Double,
    val folder: Folder? = null,
    val placement: Placement? = null,
)

/**
 * Pure layout rules for the home screen.
 *
 * Sorting is by `sortRank` (a finite double, `|x| ≤ 1e9`), with the uuid as a deterministic
 * tie-breaker so two devices that receive the same server rows render the same order.
 */
object HomeLayout {
    const val MAX_SORT_RANK = 1e9
    private const val MIN_GAP = 1e-9

    fun visibleFolders(folders: List<Folder>): List<Folder> =
        folders.filterNot { it.deleted }.sortedWith(compareBy({ it.sortRank }, { it.uuid }))

    fun placementsIn(placements: List<Placement>, folderUuid: String?): List<Placement> =
        placements
            .filterNot { it.deleted }
            .filter { it.folderUuid == folderUuid }
            .sortedWith(compareBy({ it.sortRank }, { it.uuid }))

    /**
     * Client-side preview of the server's folder normalisation (`sync.md` §7): a placement
     * pointing at a missing or tombstoned folder renders at the home root.
     */
    fun normalizePlacementFolders(
        placements: List<Placement>,
        folders: List<Folder>,
    ): List<Placement> {
        val liveFolders = folders.filterNot { it.deleted }.map { it.uuid }.toSet()
        return placements.map { placement ->
            if (placement.folderUuid != null && placement.folderUuid !in liveFolders) {
                placement.copy(folderUuid = null)
            } else {
                placement
            }
        }
    }

    /** Root grid: folders first (by rank), then root-level devices (by rank). */
    fun rootEntries(folders: List<Folder>, placements: List<Placement>): List<HomeEntry> {
        val folderEntries = visibleFolders(folders).map {
            HomeEntry(HomeEntryKind.FOLDER, it.uuid, it.sortRank, folder = it)
        }
        val normalized = normalizePlacementFolders(placements, folders)
        val deviceEntries = placementsIn(normalized, null).map {
            HomeEntry(HomeEntryKind.PLACEMENT, it.uuid, it.sortRank, placement = it)
        }
        return folderEntries + deviceEntries
    }

    /** Contents of one folder, ordered by rank. */
    fun folderEntries(folderUuid: String, placements: List<Placement>): List<HomeEntry> =
        placementsIn(placements, folderUuid).map {
            HomeEntry(HomeEntryKind.PLACEMENT, it.uuid, it.sortRank, placement = it)
        }

    /** Appends after the last sibling. */
    fun nextSortRank(siblings: List<Double>): Double {
        if (siblings.isEmpty()) return 1.0
        val max = siblings.max()
        return if (max + 1.0 <= MAX_SORT_RANK) max + 1.0 else max
    }

    /**
     * Rank for an item dropped between [before] and [after]. Returns null when the gap is too
     * small to subdivide — the caller then renumbers the whole sibling list.
     */
    fun rankBetween(before: Double?, after: Double?): Double? = when {
        before == null && after == null -> 1.0
        before == null -> after!! - 1.0
        after == null -> before + 1.0
        else -> {
            val middle = before + (after - before) / 2.0
            if (middle - before < MIN_GAP || after - middle < MIN_GAP) null else middle
        }
    }

    /** Uniform 1..n ranks, used when fractional insertion runs out of precision. */
    fun rebalancedRanks(count: Int): List<Double> = (1..count).map { it.toDouble() }

    fun isValidSortRank(rank: Double): Boolean = rank.isFinite() && kotlin.math.abs(rank) <= MAX_SORT_RANK

    /**
     * Moves a placement into [targetFolderUuid] and appends it after the last sibling.
     * Returns the updated placement; the caller is responsible for pushing only `folderUuid`
     * and `sortRank` (field-level LWW).
     */
    fun movePlacement(
        placements: List<Placement>,
        placementUuid: String,
        targetFolderUuid: String?,
    ): Placement? {
        val moving = placements.firstOrNull { it.uuid == placementUuid && !it.deleted } ?: return null
        if (moving.folderUuid == targetFolderUuid) return moving
        val siblings = placementsIn(placements, targetFolderUuid).map { it.sortRank }
        return moving.copy(folderUuid = targetFolderUuid, sortRank = nextSortRank(siblings))
    }

    /**
     * Deleting a folder returns the placements that must be re-homed to the root client-side.
     * The server performs the authoritative sweep (`sync.md` §7); this keeps the local screen
     * correct before the next sync round.
     */
    fun placementsOrphanedBy(folderUuid: String, placements: List<Placement>): List<Placement> =
        placements.filterNot { it.deleted }.filter { it.folderUuid == folderUuid }
}
