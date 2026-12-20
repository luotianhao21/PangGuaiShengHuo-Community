package io.github.luotianhao21.pangguai.community.ui.screens.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.DeviceGlyphTile
import io.github.luotianhao21.pangguai.community.ui.components.PgDockAction
import io.github.luotianhao21.pangguai.community.ui.components.PgEmptyState
import io.github.luotianhao21.pangguai.community.ui.components.PgIconAction
import io.github.luotianhao21.pangguai.community.ui.components.PgNotice
import io.github.luotianhao21.pangguai.community.ui.components.NoticeTone
import io.github.luotianhao21.pangguai.community.ui.components.PgTopBar
import io.github.luotianhao21.pangguai.community.ui.components.formatRemaining
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.DeviceFolder
import io.github.luotianhao21.pangguai.community.ui.model.DeviceRunState
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.HomeState
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.theme.LocalReduceMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 主页：账号与同步状态 + 三列卡片网格 + 右下“扫一扫 / 新建文件夹”。
 *
 * 布局取舍：网格用 `weight(1f)` 占满剩余高度，双动作按钮浮在网格之上，
 * 网格底部留出 112dp 的 contentPadding，保证最后一行卡片不会被按钮压住。
 */
@Composable
fun HomeScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val home = state.home
    Column(modifier = modifier.fillMaxSize()) {
        HomeHeader(
            accountLabel = home.accountLabel,
            syncing = home.syncing,
            syncLabel = syncLabel(state),
            syncActionable = state.profile.account.binding == io.github.luotianhao21.pangguai.community.ui.model.AccountBinding.Bound,
            idleCount = countState(home, DeviceRunState.Idle),
            inUseCount = countState(home, DeviceRunState.InUse),
            reservedCount = countState(home, DeviceRunState.Reserved),
            onSync = actions::syncNow,
        )
        if (state.globalOfflineHint != null) {
            PgNotice(
                text = state.globalOfflineHint,
                modifier = Modifier.padding(horizontal = PangGuaiSpacing.pageHorizontal),
                tone = NoticeTone.Warning,
                actionLabel = "同步",
                onAction = actions::syncNow,
            )
        }
        if (home.error != null) {
            PgNotice(
                text = home.error.message,
                modifier = Modifier.padding(
                    horizontal = PangGuaiSpacing.pageHorizontal,
                    vertical = PangGuaiSpacing.xs,
                ),
                tone = NoticeTone.Error,
                actionLabel = home.error.retryLabel ?: "重试",
                onAction = actions::syncNow,
            )
        }
        if (home.dragHint != null) {
            PgNotice(
                text = home.dragHint,
                modifier = Modifier.padding(
                    horizontal = PangGuaiSpacing.pageHorizontal,
                    vertical = PangGuaiSpacing.xs,
                ),
                tone = NoticeTone.Neutral,
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            HomeGrid(
                cells = home.cells,
                onOpen = { cell ->
                    when (cell) {
                        is HomeCell.Folder -> actions.openFolder(cell.folder.id)
                        is HomeCell.DeviceCell -> actions.openCall(cell.device.id)
                    }
                },
                onEdit = { cell ->
                    when (cell) {
                        is HomeCell.Folder -> actions.requestEditFolder(cell.folder.id)
                        is HomeCell.DeviceCell -> actions.requestEditDeviceNote(cell.device.id)
                    }
                },
                onDrop = { drop ->
                    when (drop) {
                        is GridDropResult.Reorder -> actions.moveHomeCell(drop.cellId, drop.toIndex)
                        is GridDropResult.IntoFolder -> actions.moveDeviceIntoFolder(drop.deviceId, drop.folderId)
                        is GridDropResult.OutOfFolder -> actions.moveDeviceToRoot(drop.deviceId, null)
                    }
                },
                emptyContent = {
                    PgEmptyState(
                        title = "还没有设备",
                        message = "扫描设备上的二维码即可添加；也可以用右下角的“新建文件夹”先把位置规划好。",
                        glyph = PgIcons.scan,
                        actionLabel = "去扫一扫",
                        onAction = actions::openScan,
                    )
                },
            )

            HomeDock(
                actions = actions,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = PangGuaiSpacing.pageHorizontal, bottom = PangGuaiSpacing.md),
            )
        }
    }
}

/**
 * 右下角双动作按钮簇。
 *
 * 固定常驻、不做入场动画：这两个入口是主页最高频的动作，必须第一帧就可见；
 * 反馈交给 Miuix Surface 的按压态与阴影，减少动效时不额外播放任何过渡。
 */
@Composable
private fun HomeDock(
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
    ) {
        PgDockAction(
            label = "扫一扫",
            icon = PgIcons.scan,
            onClick = actions::openScan,
            primary = true,
        )
        PgDockAction(
            label = "新建文件夹",
            icon = PgIcons.addFolder,
            onClick = actions::requestCreateFolder,
        )
    }
}

@Composable
private fun HomeHeader(
    accountLabel: String?,
    syncing: Boolean,
    syncLabel: String,
    syncActionable: Boolean,
    idleCount: Int,
    inUseCount: Int,
    reservedCount: Int,
    onSync: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = PangGuaiSpacing.pageHorizontal,
                end = PangGuaiSpacing.pageHorizontal,
                top = PangGuaiSpacing.md,
                bottom = PangGuaiSpacing.xs,
            ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "胖乖生活",
                    style = MiuixTheme.textStyles.title1,
                    color = MiuixTheme.colorScheme.onBackground,
                )
                Text(
                    text = accountLabel?.let { "社区版 · $it" } ?: "社区版 · 未绑定账号",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                    maxLines = 1,
                )
            }
            SyncPill(syncing = syncing, label = syncLabel, actionable = syncActionable, onClick = onSync)
        }
        Spacer(Modifier.height(PangGuaiSpacing.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.xs)) {
            if (idleCount > 0) {
                MiniStat(text = "$idleCount 台空闲", tone = PangGuaiTheme.extra.statusIdle, background = PangGuaiTheme.extra.statusIdleSoft)
            }
            if (inUseCount > 0) {
                MiniStat(text = "$inUseCount 台使用中", tone = PangGuaiTheme.extra.statusBusy, background = PangGuaiTheme.extra.statusBusySoft)
            }
            // 预约不是"使用中"：单独一枚琥珀色胶囊，避免把占用率和可预约设备混为一谈。
            if (reservedCount > 0) {
                MiniStat(
                    text = "$reservedCount 台已预约",
                    tone = PangGuaiTheme.extra.statusReserved,
                    background = PangGuaiTheme.extra.statusReservedSoft,
                )
            }
            if (idleCount == 0 && inUseCount == 0 && reservedCount == 0) {
                MiniStat(
                    text = "暂无在线设备",
                    tone = MiuixTheme.colorScheme.onBackgroundVariant,
                    background = MiuixTheme.colorScheme.surfaceContainerHigh,
                )
            }
        }
    }
}

@Composable
private fun MiniStat(text: String, tone: androidx.compose.ui.graphics.Color, background: androidx.compose.ui.graphics.Color) {
    Surface(
        shape = RoundedCornerShape(PangGuaiRadius.chip),
        color = background,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(text = text, style = MiuixTheme.textStyles.footnote2, color = tone)
        }
    }
}

@Composable
private fun SyncPill(
    syncing: Boolean,
    label: String,
    actionable: Boolean,
    onClick: () -> Unit,
) {
    val reduceMotion = LocalReduceMotion.current
    // 同步中要持续转圈：一次性的 0→360 补间停下后视觉上是静止的，这里用无限循环。
    val spinTransition = rememberInfiniteTransition(label = "sync-spin")
    val spinning by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "sync-angle",
    )
    val rotation = if (syncing && !reduceMotion) spinning else 0f
    Surface(
        onClick = onClick,
        enabled = actionable,
        shape = RoundedCornerShape(PangGuaiRadius.chip),
        color = MiuixTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .semantics {
                    contentDescription = when {
                        syncing -> "正在同步账号数据"
                        actionable -> "同步账号数据"
                        else -> "未绑定胖乖账号，无法同步"
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = if (syncing) PgIcons.sync else PgIcons.cloud,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                modifier = Modifier
                    .size(14.dp)
                    .rotate(rotation),
            )
            Text(
                text = label,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
            )
        }
    }
}

/** 顶部同步胶囊文案：必须与真实同步状态一致，未绑定账号时显示“未同步”。 */
private fun syncLabel(state: PangGuaiUiState): String {
    if (state.home.syncing) return "同步中"
    return when (state.profile.sync.state) {
        io.github.luotianhao21.pangguai.community.ui.model.SyncState.Synced -> "已同步"
        io.github.luotianhao21.pangguai.community.ui.model.SyncState.Syncing -> "同步中"
        io.github.luotianhao21.pangguai.community.ui.model.SyncState.Offline -> "离线"
        io.github.luotianhao21.pangguai.community.ui.model.SyncState.Error -> "同步失败"
        io.github.luotianhao21.pangguai.community.ui.model.SyncState.Idle -> "未同步"
    }
}

/** 统计空闲/使用中的设备数量（含文件夹内设备）。 */
private fun countState(home: HomeState, state: DeviceRunState): Int {
    var count = 0
    home.cells.forEach { cell ->
        when (cell) {
            is HomeCell.DeviceCell -> if (cell.device.status.state == state) count++
            is HomeCell.Folder -> cell.folder.devices.forEach { if (it.status.state == state) count++ }
        }
    }
    return count
}

/**
 * 文件夹视图：单层文件夹内的设备网格。
 *
 * - 长按不动 → 备注编辑；长按拖动 → 文件夹内排序；
 * - 拖到列表底部区域 → 移出到首页根；
 * - 右上角可改名/换图（编辑）或删除整个文件夹（设备会回到首页，由核心层落数据）。
 */
@Composable
fun FolderScreen(
    folder: DeviceFolder,
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val cells = remember(folder.devices) { folder.devices.map { HomeCell.DeviceCell(it) } }
    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = folder.name,
            subtitle = "${folder.deviceCount} 台设备 · 长按设备改名 · 拖动排序",
            onBack = actions::closeFolder,
            actions = {
                PgIconAction(
                    icon = PgIcons.edit,
                    contentDescription = "编辑文件夹",
                    onClick = { actions.requestEditFolder(folder.id) },
                )
                PgIconAction(
                    icon = PgIcons.delete,
                    contentDescription = "删除文件夹",
                    tint = PangGuaiTheme.extra.statusFault,
                    onClick = { actions.requestDeleteFolder(folder.id) },
                )
            },
        )
        HomeGrid(
            cells = cells,
            onOpen = { cell -> (cell as? HomeCell.DeviceCell)?.let { actions.openCall(it.device.id) } },
            onEdit = { cell -> (cell as? HomeCell.DeviceCell)?.let { actions.requestEditDeviceNote(it.device.id) } },
            onDrop = { drop ->
                when (drop) {
                    is GridDropResult.Reorder -> {
                        val deviceId = drop.cellId.substringAfter("device:", drop.cellId)
                        actions.moveFolderDevice(folder.id, deviceId, drop.toIndex)
                    }

                    is GridDropResult.IntoFolder -> Unit
                    is GridDropResult.OutOfFolder -> actions.moveDeviceToRoot(drop.deviceId, null)
                }
            },
            outOfFolderEnabled = true,
            onOutOfFolder = { deviceId -> actions.moveDeviceToRoot(deviceId, null) },
            emptyContent = {
                PgEmptyState(
                    title = "文件夹是空的",
                    message = "回到主页长按拖动设备，就能把它放进这个文件夹。",
                    glyph = PgIcons.folderSolid,
                    actionLabel = "返回主页",
                    onAction = actions::closeFolder,
                )
            },
        )
    }
}

/** 供外部复用的设备行内摘要（历史、订单都会用同一套呈现语言）。 */
@Composable
internal fun DeviceSummaryRow(device: Device, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
    ) {
        DeviceGlyphTile(kind = device.kind, size = 40.dp, glyphSize = 24.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.displayName,
                style = MiuixTheme.textStyles.headline2,
                color = MiuixTheme.colorScheme.onSurfaceContainer,
                maxLines = 1,
            )
            val remaining = formatRemaining(device.status.remainingSeconds)
            Text(
                text = buildString {
                    append(device.kind.label)
                    append(" · ")
                    append(device.status.state.label)
                    if (remaining != null) append(" · 剩余 ").append(remaining)
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(0.dp))
    }
}
