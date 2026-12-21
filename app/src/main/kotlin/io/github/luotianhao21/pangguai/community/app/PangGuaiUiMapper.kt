package io.github.luotianhao21.pangguai.community.app

import io.github.luotianhao21.pangguai.community.core.money.Money
import io.github.luotianhao21.pangguai.community.data.repository.UpstreamIdentity
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.home.Folder
import io.github.luotianhao21.pangguai.community.domain.home.HistoryEntry as DomainHistory
import io.github.luotianhao21.pangguai.community.domain.home.Placement
import io.github.luotianhao21.pangguai.community.domain.order.Order
import io.github.luotianhao21.pangguai.community.domain.order.OrderStatus as DomainOrderStatus
import io.github.luotianhao21.pangguai.community.domain.stats.MonthlyOrderStats
import io.github.luotianhao21.pangguai.community.domain.stats.ShanghaiCalendar
import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.AccountInfo
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.DeviceFolder
import io.github.luotianhao21.pangguai.community.ui.model.DeviceKind
import io.github.luotianhao21.pangguai.community.ui.model.DeviceRunState
import io.github.luotianhao21.pangguai.community.ui.model.DeviceStatus
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.model.HistoryEntry
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.MonthlySummary
import io.github.luotianhao21.pangguai.community.ui.model.OrderItem
import io.github.luotianhao21.pangguai.community.ui.model.OrderStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Domain → UI mapping.
 *
 * The UI models (`ui/model`) are the presentation contract owned by the UI author; this file is
 * the only place that translates repository/domain values into them, so a UI model change is a
 * one-file change here.
 */
object PangGuaiUiMapper {

    private val dateTime = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val zone = ShanghaiCalendar.zone

    fun kindOf(type: DeviceType): DeviceKind = when (type) {
        DeviceType.WASH_DRY -> DeviceKind.WasherDryer
        DeviceType.WATER -> DeviceKind.Water
        DeviceType.SHOWER -> DeviceKind.Shower
        DeviceType.DRYER -> DeviceKind.HairDryer
        DeviceType.UNKNOWN -> DeviceKind.WasherDryer
    }

    fun kindOfToken(token: String): DeviceKind = kindOf(DeviceType.fromToken(token))

    fun stateOf(state: DeviceState): DeviceRunState = when (state) {
        DeviceState.IDLE -> DeviceRunState.Idle
        DeviceState.BUSY -> DeviceRunState.InUse
        DeviceState.RESERVED -> DeviceRunState.Reserved
        DeviceState.OFFLINE -> DeviceRunState.Offline
        DeviceState.MAINTENANCE -> DeviceRunState.Fault
        DeviceState.UNKNOWN -> DeviceRunState.Unknown
    }

    fun glyphOf(iconKey: String?): FolderGlyph = when (iconKey?.lowercase()) {
        "star" -> FolderGlyph.Star
        "water" -> FolderGlyph.Water
        "bolt" -> FolderGlyph.Bolt
        "leaf" -> FolderGlyph.Leaf
        "home" -> FolderGlyph.Home
        else -> FolderGlyph.Heart
    }

    fun iconKeyOf(glyph: FolderGlyph): String = when (glyph) {
        FolderGlyph.Heart -> "heart"
        FolderGlyph.Star -> "star"
        FolderGlyph.Water -> "water"
        FolderGlyph.Bolt -> "bolt"
        FolderGlyph.Leaf -> "leaf"
        FolderGlyph.Home -> "home"
    }

    /** A placement plus its (possibly cached) availability snapshot. */
    fun deviceOf(placement: Placement, state: DeviceState = DeviceState.UNKNOWN, remainingSeconds: Int? = null): Device =
        Device(
            id = placement.uuid,
            kind = kindOfToken(placement.deviceTypeToken),
            originalName = placement.rawName,
            note = placement.note,
            status = DeviceStatus(
                state = stateOf(state),
                remainingSeconds = remainingSeconds,
            ),
            online = state != DeviceState.OFFLINE,
        )

    fun folderOf(folder: Folder, devices: List<Device>): DeviceFolder =
        DeviceFolder(
            id = folder.uuid,
            name = folder.displayName,
            glyph = glyphOf(folder.iconKey),
            devices = devices,
        )

    fun historyOf(entry: DomainHistory, onHome: Boolean): HistoryEntry = HistoryEntry(
        device = Device(
            id = entry.uuid,
            kind = kindOfToken(entry.deviceTypeToken),
            originalName = entry.displayName,
            status = DeviceStatus(state = DeviceRunState.Unknown),
            online = true,
        ),
        lastUsedLabel = entry.lastSeenAt?.let(::relativeLabel) ?: "未知时间",
        usedCount = 1,
        onHome = onHome,
    )

    fun orderOf(order: Order): OrderItem = OrderItem(
        id = order.orderId,
        deviceName = order.deviceName.ifBlank { "未知设备" },
        kind = kindOf(order.deviceType),
        startedLabel = timeLabel(order.effectiveTimeMillis),
        durationLabel = if (order.paidAtMillis != null) "已结清" else "进行中",
        amountYuan = order.amount.formatCny(),
        status = when (order.status) {
            DomainOrderStatus.CREATED -> OrderStatus.Pending
            DomainOrderStatus.CLOSED -> OrderStatus.Failed
            DomainOrderStatus.PAID, DomainOrderStatus.REFUNDING -> OrderStatus.Processing
            DomainOrderStatus.COMPLETED -> OrderStatus.Success
            DomainOrderStatus.REFUNDED -> OrderStatus.Failed
            DomainOrderStatus.UNKNOWN -> OrderStatus.Unknown
        },
        paymentLabel = order.channel,
        failureReason = if (order.status == DomainOrderStatus.REFUNDED) "已退款 ${order.refundedAmount.formatCny()}" else null,
        orderNo = order.orderNo,
    )

    fun summaryOf(stats: MonthlyOrderStats): MonthlySummary = MonthlySummary(
        monthLabel = "${stats.month.monthValue}月",
        orderCount = stats.orderCount,
        totalAmountYuan = Money(stats.totalCents).formatCny(),
        successCount = stats.orderCount - stats.refundedCount,
    )

    fun accountOf(nickname: String?, maskedPhone: String?, bound: Boolean): AccountInfo {
        val name = nickname?.takeIf { it.isNotBlank() } ?: if (bound) "胖乖用户" else "未登录"
        return AccountInfo(
            nickname = name,
            maskedPhone = maskedPhone.orEmpty(),
            avatarInitial = name.take(1).ifBlank { "胖" },
            binding = if (bound) AccountBinding.Bound else AccountBinding.Unbound,
        )
    }

    /**
     * Account view derived from the **upstream login**, not from the community session: a user
     * whose community sync is temporarily down is still "已登录".
     */
    fun accountOf(identity: UpstreamIdentity?, binding: AccountBinding): AccountInfo {
        val name = identity?.displayName?.takeIf { it.isNotBlank() }
            ?: if (binding == AccountBinding.Unbound) "未登录" else "胖乖用户"
        return AccountInfo(
            nickname = name,
            maskedPhone = identity?.maskedPhone.orEmpty(),
            avatarInitial = name.take(1).ifBlank { "胖" },
            binding = binding,
        )
    }

    fun cellsOf(folders: List<Folder>, placements: List<Placement>, stateOf: (String) -> DeviceState): List<HomeCell> {
        val byFolder = placements.groupBy { it.folderUuid }
        val folderCells = folders.sortedWith(compareBy({ it.sortRank }, { it.uuid })).map { folder ->
            val devices = byFolder[folder.uuid].orEmpty()
                .sortedWith(compareBy({ it.sortRank }, { it.uuid }))
                .map { deviceOf(it, stateOf(it.uuid)) }
            HomeCell.Folder(folderOf(folder, devices))
        }
        val rootDevices = byFolder[null].orEmpty()
            .sortedWith(compareBy({ it.sortRank }, { it.uuid }))
            .map { HomeCell.DeviceCell(deviceOf(it, stateOf(it.uuid))) }
        return folderCells + rootDevices
    }

    fun timeLabel(epochMillis: Long): String =
        if (epochMillis <= 0L) "—" else dateTime.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

    fun relativeLabel(epochMillis: Long): String {
        val delta = System.currentTimeMillis() - epochMillis
        return when {
            delta < 60_000L -> "刚刚"
            delta < 3_600_000L -> "${delta / 60_000L} 分钟前"
            delta < 86_400_000L -> "${delta / 3_600_000L} 小时前"
            delta < 30L * 86_400_000L -> "${delta / 86_400_000L} 天前"
            else -> timeLabel(epochMillis)
        }
    }

    fun zoneId(): ZoneId = zone
}
