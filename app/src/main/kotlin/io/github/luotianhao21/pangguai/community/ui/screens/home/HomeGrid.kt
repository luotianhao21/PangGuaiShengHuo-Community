package io.github.luotianhao21.pangguai.community.ui.screens.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.feature.home.drag.DragReorderController
import io.github.luotianhao21.pangguai.community.ui.components.DeviceGlyphTile
import io.github.luotianhao21.pangguai.community.ui.components.DeviceCellBody
import io.github.luotianhao21.pangguai.community.ui.components.FolderGlyphTile
import io.github.luotianhao21.pangguai.community.ui.components.FolderCellBody
import io.github.luotianhao21.pangguai.community.ui.components.StatusBadge
import io.github.luotianhao21.pangguai.community.ui.components.detectLongPressThenDrag
import io.github.luotianhao21.pangguai.community.ui.components.formatRemaining
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.theme.LocalReduceMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import kotlinx.coroutines.isActive
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 网格落点结果，调用方翻译成 `PangGuaiActions`。 */
sealed interface GridDropResult {
    /** 同级重排：toIndex 是“移除被拖拽项之后的列表”里的插入位。 */
    data class Reorder(val cellId: String, val toIndex: Int) : GridDropResult

    /** 设备拖入文件夹。 */
    data class IntoFolder(val deviceId: String, val folderId: String) : GridDropResult

    /** 文件夹视图里把设备拖到底部区域，移出到首页根。 */
    data class OutOfFolder(val deviceId: String) : GridDropResult
}

private const val PLACEHOLDER_KEY = "pg:drag-placeholder"
private val GridColumns = 3

/**
 * 固定三列的主页/文件夹网格。
 *
 * 交互约定（与 [DragReorderController] 一致）：
 * - 轻点打开；长按不动松手 = 编辑；长按后移动 = 拖拽；
 * - 拖拽时原位置换成虚线占位，跟手的浮起卡片带轻微倾斜与阴影；
 * - 指针停在文件夹格子上，且拖的是设备 → 该文件夹高亮，松手即归类；
 * - 指针贴近上下边缘时自动滚动，松手时按当前落位提交。
 *
 * 无障碍：卡片本身不挂 `clickable`，而是用语义动作暴露“打开/编辑”，
 * 这样读屏用户不会因为自定义手势而失去操作入口。
 */
@Composable
fun HomeGrid(
    cells: List<HomeCell>,
    onOpen: (HomeCell) -> Unit,
    onEdit: (HomeCell) -> Unit,
    onDrop: (GridDropResult) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(
        start = PangGuaiSpacing.pageHorizontal,
        end = PangGuaiSpacing.pageHorizontal,
        top = PangGuaiSpacing.xs,
        // 132dp 是右下双按钮（两行 + 间距 + 边距）的占位下限，再留 16dp 余量防遮挡。
        bottom = 148.dp,
    ),
    outOfFolderEnabled: Boolean = false,
    onOutOfFolder: ((deviceId: String) -> Unit)? = null,
    emptyContent: @Composable () -> Unit = {},
) {
    // 防御：外部状态若出现重复 id（例如“添加到首页”被触发两次），这里先归一化再去渲染，
    // 避免 LazyGrid 的 key 冲突与同一设备出现两张卡。真实去重仍应由核心层保证。
    val normalizedCells = remember(cells) { normalizeHomeCells(cells) }
    if (normalizedCells.isEmpty()) {
        emptyContent()
        return
    }

    val controller = remember { DragReorderController(columns = GridColumns) }
    val gridState = rememberLazyGridState()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val reduceMotion = LocalReduceMotion.current

    val currentCells by rememberUpdatedState(normalizedCells)
    val currentOnOpen by rememberUpdatedState(onOpen)
    val currentOnEdit by rememberUpdatedState(onEdit)
    val currentOnDrop by rememberUpdatedState(onDrop)
    val currentOnOutOfFolder by rememberUpdatedState(onOutOfFolder)
    var dragSession by remember { mutableStateOf<DragReorderController.Session?>(null) }
    var dragVisual by remember { mutableStateOf<DragVisual?>(null) }
    var pressedCellId by remember { mutableStateOf<String?>(null) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var gridHeightPx by remember { mutableStateOf(0f) }

    val edgePx = with(density) { 72.dp.toPx() }
    val maxScrollPx = with(density) { 14.dp.toPx() }
    val outOfFolderBandPx = with(density) { 64.dp.toPx() }

    // 视觉列表：拖拽时把被拖项从原位移除，并在目标插入位放一个虚线占位。
    val visualEntries: List<VisualEntry> = remember(normalizedCells, dragVisual?.dragging, dragVisual?.insertAt) {
        val dragging = dragVisual?.takeIf { it.dragging }
        if (dragging == null) {
            normalizedCells.map { VisualEntry(it.id, it, false) }
        } else {
            val base = normalizedCells.filterNot { it.id == dragging.cell.id }
            val insertAt = dragging.insertAt.coerceIn(0, base.size)
            buildList {
                base.take(insertAt).forEach { add(VisualEntry(it.id, it, false)) }
                add(VisualEntry(PLACEHOLDER_KEY, null, true))
                base.drop(insertAt).forEach { add(VisualEntry(it.id, it, false)) }
            }
        }
    }
    // pointerInput(Unit) 的闭包只创建一次，必须读最新列表，否则重组后仍按旧索引命中。
    val currentEntries by rememberUpdatedState(visualEntries)

    // 拖到上下边缘时真正滚动列表：LaunchedEffect 绑定 dragging，松手/取消即取消循环。
    val currentDragVisual by rememberUpdatedState(dragVisual)
    val currentGridHeight by rememberUpdatedState(gridHeightPx)
    val isDragging = dragVisual?.dragging == true
    LaunchedEffect(isDragging) {
        if (!isDragging) return@LaunchedEffect
        while (isActive) {
            val visual = currentDragVisual
            val height = currentGridHeight
            if (visual != null && visual.dragging && height > 0f) {
                val delta = controller.autoScrollDelta(
                    pointerY = visual.pointer.y,
                    viewportHeightPx = height,
                    edgePx = edgePx,
                    maxDeltaPx = maxScrollPx,
                )
                if (delta != 0f) gridState.scrollBy(delta)
            }
            withFrameNanos { }
        }
    }

    /** 指针命中的视觉索引与单元格 key。 */
    fun hitTest(x: Float, y: Float): Pair<Int, Any?>? {
        val info = gridState.layoutInfo.visibleItemsInfo
        val exact = info.firstOrNull { item ->
            x >= item.offset.x && x <= item.offset.x + item.size.width &&
                y >= item.offset.y && y <= item.offset.y + item.size.height
        }
        if (exact != null) return exact.index to exact.key
        // 落在格子间隙：退化为“最近中心”，避免手指在两卡之间时落点乱跳。
        val cellW = info.firstOrNull()?.size?.width?.toFloat() ?: return null
        val nearest = info.minByOrNull { item ->
            val cx = item.offset.x + item.size.width / 2f
            val cy = item.offset.y + item.size.height / 2f
            (cx - x) * (cx - x) + (cy - y) * (cy - y)
        }
        if (nearest != null) {
            val cx = nearest.offset.x + nearest.size.width / 2f
            val cy = nearest.offset.y + nearest.size.height / 2f
            val dx = cx - x
            val dy = cy - y
            if (dx * dx + dy * dy <= cellW * cellW * 0.9f) return nearest.index to nearest.key
        }
        // 指针在最后一项下方：视为“插到末尾”。
        val last = info.maxByOrNull { it.index }
        if (last != null && y > last.offset.y + last.size.height) return -1 to null
        return null
    }

    fun resolveTarget(pointer: Offset): Pair<Int, String?> {
        val drag = dragVisual ?: return 0 to null
        val base = currentCells.filterNot { it.id == drag.cell.id }
        val hit = hitTest(pointer.x, pointer.y)
        val insertAt: Int
        var hoverFolderId: String? = null
        if (hit == null) {
            insertAt = base.size
        } else if (hit.first < 0) {
            insertAt = base.size
        } else {
            insertAt = hit.first.coerceIn(0, base.size)
            val key = hit.second
            if (key != null && key != PLACEHOLDER_KEY && drag.cell is HomeCell.DeviceCell) {
                val folder = currentCells.firstOrNull { it.id == key } as? HomeCell.Folder
                if (folder != null) hoverFolderId = folder.folder.id
            }
        }
        return insertAt to hoverFolderId
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { containerSize = it.size }
            .pointerInput(Unit) {
                detectLongPressThenDrag(
                    moveThresholdPx = controller.moveThresholdPx,
                    onPressChanged = { pressed, position ->
                        if (pressed) {
                            val hit = hitTest(position.x, position.y)
                            pressedCellId = hit?.let { currentEntries.getOrNull(it.first) }?.cell?.id
                        } else {
                            pressedCellId = null
                        }
                    },
                    onLongPress = { position ->
                        val hit = hitTest(position.x, position.y)
                        val entry = hit?.let { currentEntries.getOrNull(it.first) }
                        val cell = entry?.cell
                        if (hit == null || cell == null) {
                            false
                        } else {
                            val info = gridState.layoutInfo.visibleItemsInfo
                                .firstOrNull { it.index == hit.first }
                            val size = info?.size ?: IntSize.Zero
                            val fromIndex = currentCells.indexOfFirst { it.id == cell.id }
                            val session = controller.begin(
                                itemId = cell.id,
                                fromIndex = fromIndex,
                                pointerX = position.x,
                                pointerY = position.y,
                                draggingIsDevice = cell is HomeCell.DeviceCell,
                            )
                            dragSession = controller.arm(
                                session,
                                pointerX = position.x,
                                pointerY = position.y,
                                targetIndex = hit.first.coerceAtLeast(0),
                            )
                            dragVisual = DragVisual(
                                cell = cell,
                                pointer = position,
                                size = size,
                                insertAt = hit.first.coerceAtLeast(0),
                                hoverFolderId = null,
                                dragging = false,
                            )
                            pressedCellId = cell.id
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            true
                        }
                    },
                    onDragStart = { pointer ->
                        val current = dragVisual
                        if (current != null) {
                            dragVisual = current.copy(dragging = true, pointer = pointer)
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    },
                    onDrag = { pointer, delta ->
                        val session = dragSession ?: return@detectLongPressThenDrag
                        val (insertAt, hoverFolderId) = resolveTarget(pointer)
                        dragSession = controller.move(
                            session = session,
                            pointerX = pointer.x,
                            pointerY = pointer.y,
                            deltaX = delta.x,
                            deltaY = delta.y,
                            targetIndex = insertAt,
                            hoverFolderId = hoverFolderId,
                        )
                        dragVisual = dragVisual?.copy(
                            pointer = pointer,
                            insertAt = insertAt,
                            hoverFolderId = hoverFolderId,
                            dragging = true,
                        )
                    },
                    onRelease = {
                        val session = dragSession
                        val visual = dragVisual
                        dragSession = null
                        dragVisual = null
                        pressedCellId = null
                        if (session != null && visual != null) {
                            val inOutBand = outOfFolderEnabled &&
                                visual.dragging &&
                                visual.pointer.y > gridHeightPx &&
                                (containerSize.height - visual.pointer.y) < outOfFolderBandPx * 2
                            when {
                                session.phase != DragReorderController.Phase.Dragging -> currentOnEdit(visual.cell)
                                inOutBand && currentOnOutOfFolder != null -> {
                                    val device = visual.cell as? HomeCell.DeviceCell
                                    if (device != null) currentOnOutOfFolder?.invoke(device.device.id)
                                }
                                else -> when (val release = controller.release(session)) {
                                    is DragReorderController.Release.Drop -> {
                                        val device = visual.cell as? HomeCell.DeviceCell
                                        when {
                                            release.folderId != null && device != null ->
                                                currentOnDrop(
                                                    GridDropResult.IntoFolder(device.device.id, release.folderId),
                                                )

                                            else -> currentOnDrop(
                                                GridDropResult.Reorder(release.itemId, release.targetIndex),
                                            )
                                        }
                                    }

                                    is DragReorderController.Release.Edit -> currentOnEdit(visual.cell)
                                    DragReorderController.Release.Cancel -> Unit
                                }
                            }
                        }
                    },
                    onCancel = {
                        dragSession = null
                        dragVisual = null
                        pressedCellId = null
                    },
                    onTap = { position ->
                        val hit = hitTest(position.x, position.y)
                        val cell = hit?.let { currentEntries.getOrNull(it.first) }?.cell
                        if (cell != null) currentOnOpen(cell)
                    },
                )
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(GridColumns),
                state = gridState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { gridHeightPx = it.size.height.toFloat() },
                contentPadding = contentPadding,
                horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.gridGutter),
                verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.gridRowGutter),
            ) {
                items(
                    items = visualEntries,
                    key = { it.key },
                ) { entry ->
                    if (entry.placeholder) {
                        DragPlaceholder(
                            modifier = Modifier.height(PangGuaiSizes.gridCardMinHeight),
                        )
                    } else {
                        val cell = entry.cell ?: return@items
                        val isPressed = pressedCellId == cell.id
                        val isDragged = dragVisual?.dragging == true && dragVisual?.cell?.id == cell.id
                        HomeCellCard(
                            cell = cell,
                            modifier = Modifier
                                .height(PangGuaiSizes.gridCardMinHeight)
                                .padding(vertical = 0.dp),
                            pressed = isPressed && !isDragged,
                            hoveredAsFolder = dragVisual?.hoverFolderId != null &&
                                (cell as? HomeCell.Folder)?.folder?.id == dragVisual?.hoverFolderId,
                            dimmed = isDragged,
                            onOpen = { onOpen(cell) },
                            onEdit = { onEdit(cell) },
                        )
                    }
                }
            }
            if (outOfFolderEnabled) {
                OutOfFolderBand(active = dragVisual?.dragging == true)
            }
        }

        val visual = dragVisual
        if (visual != null && visual.dragging) {
            val width = if (visual.size.width > 0) visual.size.width else with(density) {
                ((containerSize.width - 2 * 32.dp.toPx()) / 3f).toInt()
            }
            DragOverlay(
                cell = visual.cell,
                pointer = visual.pointer,
                widthPx = width,
                heightPx = visual.size.height,
            )
        }
    }
}

private data class VisualEntry(
    val key: String,
    val cell: HomeCell?,
    val placeholder: Boolean,
)

/**
 * 归一化根网格：按格子 id 去重，并保证同一台设备只出现一次（根与文件夹内都算）。
 *
 * 这是 UI 层对"重复添加"的最后一道防线：核心层幂等失效时，界面也不会出现两张同 id 卡片
 * （LazyGrid 的 key 冲突会直接抛异常）或同一设备既在根又在文件夹里。
 * 纯函数，可单测。
 */
internal fun normalizeHomeCells(cells: List<HomeCell>): List<HomeCell> {
    val seenCellIds = HashSet<String>(cells.size)
    val seenDeviceIds = HashSet<String>(cells.size)
    val result = ArrayList<HomeCell>(cells.size)
    cells.forEach { cell ->
        if (!seenCellIds.add(cell.id)) return@forEach
        when (cell) {
            is HomeCell.DeviceCell -> if (seenDeviceIds.add(cell.device.id)) result.add(cell)
            is HomeCell.Folder -> result.add(
                HomeCell.Folder(
                    cell.folder.copy(devices = cell.folder.devices.filter { seenDeviceIds.add(it.id) }),
                ),
            )
        }
    }
    return result
}

private data class DragVisual(
    val cell: HomeCell,
    val pointer: Offset,
    val size: IntSize,
    val insertAt: Int,
    val hoverFolderId: String?,
    val dragging: Boolean,
)

/** 拖拽时跟随手指的浮起卡片：轻微放大 + 倾斜 + 阴影，减少动效时只保留位移。 */
@Composable
private fun DragOverlay(
    cell: HomeCell,
    pointer: Offset,
    widthPx: Int,
    heightPx: Int,
) {
    val reduceMotion = LocalReduceMotion.current
    val widthDp = with(LocalDensity.current) { widthPx.toDp() }
    val heightDp = with(LocalDensity.current) { if (heightPx > 0) heightPx.toDp() else PangGuaiSizes.gridCardMinHeight }
    Surface(
        modifier = Modifier
            .offset {
                IntOffset(
                    x = (pointer.x - widthPx / 2f).toInt(),
                    y = (pointer.y - heightPx / 2f).toInt(),
                )
            }
            .size(widthDp, heightDp)
            .graphicsLayer {
                if (!reduceMotion) {
                    scaleX = PangGuaiMotion.liftedScale
                    scaleY = PangGuaiMotion.liftedScale
                    rotationZ = PangGuaiMotion.liftedRotation
                }
            },
        shape = RoundedCornerShape(PangGuaiRadius.card),
        color = MiuixTheme.colorScheme.surfaceContainer,
        contentColor = MiuixTheme.colorScheme.onSurfaceContainer,
        shadowElevation = if (reduceMotion) 2.dp else 18.dp,
    ) {
        HomeCellContent(cell = cell, modifier = Modifier.fillMaxSize())
    }
}

/** 落位占位：虚线框 + 主色淡底，让人一眼看出“松手会插在这里”。 */
@Composable
private fun DragPlaceholder(modifier: Modifier = Modifier) {
    val accent = PangGuaiTheme.extra.brand
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PangGuaiRadius.card))
            .background(accent.copy(alpha = 0.06f))
            .dashedBorder(color = accent.copy(alpha = 0.55f), radius = PangGuaiRadius.card, width = 1.5.dp),
    )
}

private fun Modifier.dashedBorder(color: Color, radius: androidx.compose.ui.unit.Dp, width: androidx.compose.ui.unit.Dp): Modifier =
    drawBehind {
        drawRoundRect(
            color = color,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = CornerRadius(radius.toPx(), radius.toPx()),
            style = Stroke(
                width = width.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx()), 0f),
            ),
        )
    }

/** 文件夹视图底部的“移出到首页”投放区域。 */
@Composable
private fun OutOfFolderBand(active: Boolean) {
    val accent = PangGuaiTheme.extra.brand
    val surface = MiuixTheme.colorScheme.surfaceContainerHigh
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (active) 72.dp else 0.dp)
            .padding(horizontal = PangGuaiSpacing.pageHorizontal)
            .padding(bottom = if (active) PangGuaiSpacing.md else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clip(RoundedCornerShape(PangGuaiRadius.card))
                    .background(surface.copy(alpha = 0.6f))
                    .dashedBorder(color = accent.copy(alpha = 0.6f), radius = PangGuaiRadius.card, width = 1.5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "松手移出到首页",
                    style = MiuixTheme.textStyles.footnote1,
                    color = accent,
                )
            }
        }
    }
}

/**
 * 单个网格卡片。
 *
 * 名称规则：设备显示 `displayName`（备注优先、原名回退）；有备注时下一行小字补原名，
 * 避免用户以为设备改名了。文件夹显示设备数量。
 */
@Composable
private fun HomeCellCard(
    cell: HomeCell,
    modifier: Modifier = Modifier,
    pressed: Boolean = false,
    hoveredAsFolder: Boolean = false,
    dimmed: Boolean = false,
    onOpen: () -> Unit = {},
    onEdit: () -> Unit = {},
) {
    val reduceMotion = LocalReduceMotion.current
    val pressedScale by animateFloatAsState(
        targetValue = if (pressed && !reduceMotion) PangGuaiMotion.pressedScale else 1f,
        animationSpec = PangGuaiMotion.springSpec(reduceMotion),
        label = "cell-press",
    )
    val shape = RoundedCornerShape(PangGuaiRadius.card)
    val accent = PangGuaiTheme.extra.brand
    val description = cellDescription(cell)

    Box(
        modifier = modifier
            .scale(pressedScale)
            .then(
                if (hoveredAsFolder) Modifier.border(2.dp, accent, shape) else Modifier,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
                role = Role.Button
                onClick(label = "打开") { onOpen(); true }
                onLongClick(label = "编辑") { onEdit(); true }
            },
    ) {
        Card(
            modifier = Modifier.fillMaxSize(),
            cornerRadius = PangGuaiRadius.card,
            colors = CardDefaults.defaultColors(
                color = MiuixTheme.colorScheme.surfaceContainer,
            ),
        ) {
            Box(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (dimmed) 0.35f else 1f }) {
                HomeCellContent(cell = cell, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun HomeCellContent(cell: HomeCell, modifier: Modifier = Modifier) {
    when (cell) {
        is HomeCell.Folder -> FolderCellBody(folder = cell.folder, modifier = modifier)
        is HomeCell.DeviceCell -> DeviceCellBody(device = cell.device, modifier = modifier)
    }
}

/** 读屏描述：设备念“类型 + 名称 + 状态（含剩余时间）”，文件夹念“文件夹 + 名称 + 设备数”。 */
private fun cellDescription(cell: HomeCell): String = when (cell) {
    is HomeCell.Folder -> "文件夹 ${cell.folder.name}，${cell.folder.deviceCount} 台设备"
    is HomeCell.DeviceCell -> buildString {
        append(cell.device.kind.label)
        append(" ")
        append(cell.device.displayName)
        append("，")
        append(cell.device.status.state.label)
        formatRemaining(cell.device.status.remainingSeconds)?.let { append("，剩余 ").append(it) }
    }
}
