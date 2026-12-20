package io.github.luotianhao21.pangguai.community.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import kotlinx.coroutines.withTimeoutOrNull

/**
 * “长按后二选一”的手势识别器：长按未移动 → 编辑；长按后越过阈值 → 拖拽。
 *
 * 为什么不用 `detectDragGesturesAfterLongPress`：它无法在松手时区分“长按后没动”和
 * “长按后拖了但取消了”，而这两种情况在本项目里语义完全不同（编辑弹窗 vs 落位重排）。
 * 这里把长按、阈值、拖拽、松手四个阶段都显式写出来，行为可读、可测、可控。
 *
 * 关键约定：
 * - 长按判定使用系统 `longPressTimeoutMillis`，与平台一致；
 * - 长按期间若位移超过 `touchSlop` 视为滚动/滑动，直接放弃本次手势，交给列表滚动；
 * - [onLongPress] 返回 false 表示“这一下没有可拖的目标”，此时立刻退出且**不消费**后续事件，
 *   保证在空白处长按不会卡住列表滚动；
 * - 进入拖拽后才 `consume()`，父级列表不会再跟着滚。
 *
 * @param moveThresholdPx 长按触发后再移动多少像素算拖拽。
 * @param onLongPress 长按触发，参数是按下点；返回是否需要继续跟踪拖拽。
 * @param onDragStart 首次越过阈值时回调（用于抬起阴影/震动反馈）。
 * @param onDrag 每次位移回调：当前指针位置 + 本次增量。
 * @param onRelease 正常松手（已进入拖拽）。
 * @param onCancel 手势被系统打断（指针消失）。
 * @param onTap 未触发长按的轻点。
 */
suspend fun PointerInputScope.detectLongPressThenDrag(
    moveThresholdPx: Float,
    onLongPress: (Offset) -> Boolean,
    onDragStart: (Offset) -> Unit = {},
    onDrag: (Offset, Offset) -> Unit = { _, _ -> },
    onRelease: () -> Unit = {},
    onCancel: () -> Unit = {},
    onTap: (Offset) -> Unit = {},
    onPressChanged: (pressed: Boolean, position: Offset) -> Unit = { _, _ -> },
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        onPressChanged(true, down.position)

        var movedDuringWait = 0f
        var endedWithUp = false

        // 长按计时期间：只观察，不消费；抬手或滑出触摸阈值就判定“不是长按”。
        val stoppedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var running = true
            while (running) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                when {
                    change == null -> running = false
                    change.changedToUpIgnoreConsumed() -> {
                        endedWithUp = true
                        running = false
                    }

                    else -> {
                        movedDuringWait += change.positionChange().getDistance()
                        if (movedDuringWait > viewConfiguration.touchSlop) running = false
                    }
                }
            }
        }

        // withTimeoutOrNull 返回 null 说明计时器走完，即长按成立。
        val longPressed = stoppedEarly == null
        if (!longPressed) {
            onPressChanged(false, down.position)
            if (endedWithUp && movedDuringWait <= viewConfiguration.touchSlop) {
                onTap(down.position)
            }
            return@awaitEachGesture
        }

        if (!onLongPress(down.position)) {
            onPressChanged(false, down.position)
            return@awaitEachGesture
        }

        var dragging = false
        var travelled = 0f
        var lastPointer = down.position
        var cancelled = false

        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
                cancelled = true
                break
            }
            if (change.changedToUpIgnoreConsumed()) {
                lastPointer = change.position
                break
            }
            val delta = change.positionChange()
            lastPointer = change.position
            travelled += delta.getDistance()
            if (!dragging && travelled >= moveThresholdPx) {
                dragging = true
                onDragStart(lastPointer)
            }
            if (dragging) {
                change.consume()
                onDrag(lastPointer, delta)
            }
        }

        onPressChanged(false, lastPointer)
        if (cancelled) onCancel() else onRelease()
    }
}
