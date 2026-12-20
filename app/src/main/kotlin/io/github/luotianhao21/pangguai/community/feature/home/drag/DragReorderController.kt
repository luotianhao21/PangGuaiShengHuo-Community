package io.github.luotianhao21.pangguai.community.feature.home.drag

/**
 * 主页/文件夹网格拖拽的纯逻辑控制器。
 *
 * 为什么单独拆出来：Compose 的手势与布局很难在单元测试里稳定复现，而“长按多久算编辑、移动多远算拖拽、
 * 松手落在第几格、靠边滚多快”这些判定完全可以在纯 Kotlin 里测。UI 层只负责把像素坐标喂进来、
 * 把 [Release] 翻译成一次 `PangGuaiActions` 调用。
 *
 * 约定：
 * - 坐标系是“网格内容容器”的局部坐标，原点在网格左上角（含内边距），单位 px；
 * - 格子等宽等高，[columns] 固定为 3（需求：每行固定 3 个）；
 * - 索引基于“去掉被拖拽项之后”的列表，便于直接得到最终落位（见 [insertIndexFor]）；
 * - 不引用任何 Compose 类型，可在 `app/src/test` 里直接单测。
 */
class DragReorderController(
    val columns: Int = 3,
    /** 长按已触发后，移动超过该距离才算拖拽，否则松手按“编辑”处理。 */
    val moveThresholdPx: Float = 12f,
) {

    /** 一次拖拽会话的生命周期。 */
    enum class Phase {
        /** 手指按下但还没到长按时间。 */
        Pending,

        /** 长按已触发、尚未越过移动阈值：此时松手 = 编辑。 */
        Armed,

        /** 已越过阈值，处于拖拽中。 */
        Dragging,
    }

    /**
     * 会话快照。不可变，UI 每次手势回调生成新的快照即可，便于 Compose 精确重组与调试。
     *
     * @param targetIndex 当前指针下的目标插入位（基于去掉拖拽项后的列表长度）。
     * @param hoverFolderId 指针停在某个文件夹格子上时为该文件夹 id；否则 null。
     */
    data class Session(
        val itemId: String,
        val fromIndex: Int,
        val phase: Phase,
        val pointerX: Float,
        val pointerY: Float,
        val movedPx: Float = 0f,
        val targetIndex: Int,
        val hoverFolderId: String? = null,
        val draggingIsDevice: Boolean = true,
    )

    /** 松手结果。UI 只处理这三种情况。 */
    sealed interface Release {
        /** 长按后没有拖动：打开编辑（文件夹改名 / 设备备注）。 */
        data class Edit(val itemId: String) : Release

        /** 拖动后落位。folderId 非空表示拖进了文件夹。 */
        data class Drop(
            val itemId: String,
            val fromIndex: Int,
            val targetIndex: Int,
            val folderId: String?,
        ) : Release

        /** 手势被系统打断。 */
        data object Cancel : Release
    }

    /** 按下：只记录起点，等待长按计时器。 */
    fun begin(
        itemId: String,
        fromIndex: Int,
        pointerX: Float,
        pointerY: Float,
        draggingIsDevice: Boolean = true,
    ): Session = Session(
        itemId = itemId,
        fromIndex = fromIndex,
        phase = Phase.Pending,
        pointerX = pointerX,
        pointerY = pointerY,
        targetIndex = fromIndex,
        draggingIsDevice = draggingIsDevice,
    )

    /**
     * 长按计时器到点：进入 [Phase.Armed]。
     * 此时还没有任何位移，松手就应该走“编辑”，这是需求里“长按未移动松手编辑”的落点。
     */
    fun arm(
        session: Session,
        pointerX: Float,
        pointerY: Float,
        targetIndex: Int,
        hoverFolderId: String? = null,
    ): Session = session.copy(
        phase = Phase.Armed,
        pointerX = pointerX,
        pointerY = pointerY,
        targetIndex = targetIndex,
        hoverFolderId = hoverFolderId,
    )

    /**
     * 手指移动。累计位移超过 [moveThresholdPx] 才升级为 [Phase.Dragging]；
     * 一旦升级就不会退回 Armed，避免手抖导致状态来回跳。
     */
    fun move(
        session: Session,
        pointerX: Float,
        pointerY: Float,
        deltaX: Float,
        deltaY: Float,
        targetIndex: Int,
        hoverFolderId: String? = null,
    ): Session {
        val moved = session.movedPx + kotlin.math.hypot(deltaX, deltaY)
        val nextPhase = when {
            session.phase == Phase.Dragging -> Phase.Dragging
            session.phase == Phase.Armed && moved >= moveThresholdPx -> Phase.Dragging
            else -> session.phase
        }
        return session.copy(
            phase = nextPhase,
            pointerX = pointerX,
            pointerY = pointerY,
            movedPx = moved,
            targetIndex = targetIndex.coerceAtLeast(0),
            hoverFolderId = hoverFolderId ?: if (nextPhase == Phase.Dragging) null else session.hoverFolderId,
        )
    }

    /**
     * 松手。
     *
     * 规则：
     * - 未进入 Dragging：编辑（即使轻微抖动）；
     * - 进入 Dragging 且指针停在文件夹格子上、且拖的是设备：放进该文件夹；
     * - 其余按目标插入位重排。
     */
    fun release(session: Session): Release = when {
        session.phase != Phase.Dragging -> Release.Edit(session.itemId)
        session.hoverFolderId != null && session.draggingIsDevice ->
            Release.Drop(session.itemId, session.fromIndex, session.targetIndex, session.hoverFolderId)
        else -> Release.Drop(session.itemId, session.fromIndex, session.targetIndex, null)
    }

    /** 被系统打断：不落位。 */
    fun cancel(): Release = Release.Cancel

    /**
     * 指针命中第几格。
     *
     * @param leadingPx 网格左侧内边距（页面左右留白）。
     * @param topPx 网格顶部内边距。
     * @param gutterX 列间距；行间距 = 格子高度外的额外间距，由调用方并入 [cellHeightPx] 之外的 [gutterY]。
     * @return 命中索引；指针在所有格子之外（例如底部空白）时返回 -1。
     */
    fun indexAt(
        pointerX: Float,
        pointerY: Float,
        cellWidthPx: Float,
        cellHeightPx: Float,
        gutterXPx: Float,
        gutterYPx: Float,
        itemCount: Int,
        leadingPx: Float = 0f,
        topPx: Float = 0f,
    ): Int {
        if (itemCount <= 0 || cellWidthPx <= 0f || cellHeightPx <= 0f) return -1
        val localX = pointerX - leadingPx
        val localY = pointerY - topPx
        if (localX < 0f || localY < 0f) return -1
        val col = (localX / (cellWidthPx + gutterXPx)).toInt()
        val row = (localY / (cellHeightPx + gutterYPx)).toInt()
        if (col !in 0 until columns) return -1
        val index = row * columns + col
        return if (index in 0 until itemCount) index else -1
    }

    /**
     * 指针在“去掉拖拽项”的列表里的插入位。
     *
     * 直接使用命中索引（视觉上格子占位即插入位），并夹到 0..itemCount 之间，
     * 这样拖到末尾空白处会落到最后一位而不是被丢弃。
     */
    fun insertIndexFor(hitIndex: Int, itemCountWithoutDragged: Int): Int = when {
        itemCountWithoutDragged <= 0 -> 0
        hitIndex < 0 -> itemCountWithoutDragged
        else -> hitIndex.coerceIn(0, itemCountWithoutDragged)
    }

    /**
     * 靠近视口上下边缘时的自动滚动速度（px/帧，正数向下）。
     *
     * @param edgePx 触发带宽度，建议 72dp 换算成 px；
     * @param maxDeltaPx 最大每帧位移，建议 16dp 换算成 px。
     */
    fun autoScrollDelta(
        pointerY: Float,
        viewportHeightPx: Float,
        edgePx: Float,
        maxDeltaPx: Float,
    ): Float {
        if (edgePx <= 0f || viewportHeightPx <= 0f) return 0f
        val topDistance = pointerY
        val bottomDistance = viewportHeightPx - pointerY
        return when {
            topDistance < edgePx -> -maxDeltaPx * ((edgePx - topDistance) / edgePx).coerceIn(0f, 1f)
            bottomDistance < edgePx -> maxDeltaPx * ((edgePx - bottomDistance) / edgePx).coerceIn(0f, 1f)
            else -> 0f
        }
    }

    /** 把 [from] 移到 [to]（to 基于移动后的位置），返回新列表，不修改入参。 */
    fun <T> moveItem(list: List<T>, from: Int, to: Int): List<T> {
        if (list.isEmpty()) return list
        val source = from.coerceIn(0, list.lastIndex)
        val target = to.coerceIn(0, list.lastIndex)
        if (source == target) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(source)
        mutable.add(target, item)
        return mutable
    }
}
