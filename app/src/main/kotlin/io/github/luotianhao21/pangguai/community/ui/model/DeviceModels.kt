package io.github.luotianhao21.pangguai.community.ui.model

import androidx.compose.runtime.Immutable

/** 四类可调用设备。[label] 用于常规展示，[shortLabel] 留给空间紧张处。 */
enum class DeviceKind(val label: String, val shortLabel: String) {
    WasherDryer(label = "洗烘", shortLabel = "洗烘"),
    Water(label = "饮水", shortLabel = "饮水"),
    Shower(label = "淋浴", shortLabel = "淋浴"),
    HairDryer(label = "吹风", shortLabel = "吹风"),
}

/** 设备运行状态（来自上游）。界面文案只从 [label] 取，不在页面里散写字符串。 */
enum class DeviceRunState(val label: String) {
    Idle(label = "空闲"),
    InUse(label = "使用中"),
    Reserved(label = "已预约"),
    Offline(label = "离线"),
    Fault(label = "故障"),
    Unknown(label = "状态未知"),
}

/**
 * 设备状态快照。
 *
 * [remainingSeconds] 与 [progress] 都可为空：上游没给就不显示，界面不推算、不伪造进度。
 */
@Immutable
data class DeviceStatus(
    val state: DeviceRunState = DeviceRunState.Unknown,
    val remainingSeconds: Int? = null,
    val progress: Float? = null,
    val updatedLabel: String? = null,
) {
    /** 只有空闲设备才允许发起新调用。 */
    val canStart: Boolean get() = state == DeviceRunState.Idle

    /** 使用中与已预约都算“占用”，但界面上要分开展示（统计口径不同）。 */
    val isBusy: Boolean get() = state == DeviceRunState.InUse || state == DeviceRunState.Reserved
}

/**
 * 一台设备。
 *
 * [originalName] 是上游原名，只读；[note] 是用户备注，可空。
 * 展示名一律走 [displayName]（备注优先、原名回退），保证同一套规则只写一次。
 */
@Immutable
data class Device(
    val id: String,
    val kind: DeviceKind,
    val originalName: String,
    val note: String? = null,
    val status: DeviceStatus = DeviceStatus(),
    val locationLabel: String? = null,
    val online: Boolean = true,
) {
    val displayName: String
        get() = note?.trim()?.takeIf { it.isNotEmpty() } ?: originalName

    val hasCustomName: Boolean
        get() = !note.isNullOrBlank()
}

/** 单层文件夹：设备内嵌，不支持嵌套（审计与需求都要求单层）。 */
@Immutable
data class DeviceFolder(
    val id: String,
    val name: String,
    val glyph: FolderGlyph = FolderGlyph.Heart,
    val devices: List<Device> = emptyList(),
) {
    val deviceCount: Int get() = devices.size
}

/** 文件夹图形预设，与 `design/svg/folder-*.svg` 一一对应。 */
enum class FolderGlyph(val label: String) {
    Heart(label = "爱心"),
    Star(label = "星星"),
    Water(label = "水滴"),
    Bolt(label = "闪电"),
    Leaf(label = "叶子"),
    Home(label = "小屋"),
}

/**
 * 首页格子的两种形态。
 *
 * [id] 直接作为 LazyGrid 的稳定 key，因此必须全局唯一：文件夹用 `folder:` 前缀、设备用 `device:` 前缀。
 */
sealed interface HomeCell {
    val id: String

    @Immutable
    data class Folder(val folder: DeviceFolder) : HomeCell {
        override val id: String get() = "folder:${folder.id}"
    }

    @Immutable
    data class DeviceCell(val device: Device) : HomeCell {
        override val id: String get() = "device:${device.id}"
    }
}

/** 扫码识别结果。 */
@Immutable
data class ScanRecognition(
    val deviceId: String,
    val kind: DeviceKind,
    val originalName: String,
    val code: String,
    val locationLabel: String? = null,
)
