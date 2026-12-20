package io.github.luotianhao21.pangguai.community.feature.home.drag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 拖拽控制器单元测试（纯 JVM，不依赖 Compose）。
 *
 * 覆盖需求里最容易回归的四件事：
 * 1. 长按不移动 = 编辑；长按移动超过阈值 = 拖拽；
 * 2. 拖到文件夹上 = 归入文件夹；文件夹不能被拖进文件夹（单层约束）；
 * 3. 三列网格的坐标 → 索引换算，以及插到末尾的夹取；
 * 4. 贴边自动滚动的方向与最大速度。
 */
class DragReorderControllerTest {

    private val controller = DragReorderController(columns = 3, moveThresholdPx = 12f)

    @Test
    fun `long press without movement releases as edit`() {
        val session = controller.begin(itemId = "device:a", fromIndex = 2, pointerX = 30f, pointerY = 40f)
        val armed = controller.arm(session, pointerX = 30f, pointerY = 40f, targetIndex = 2)
        val moved = controller.move(armed, pointerX = 33f, pointerY = 42f, deltaX = 3f, deltaY = 2f, targetIndex = 2)

        assertTrue("轻微抖动仍应停留在 Armed", moved.phase == DragReorderController.Phase.Armed)
        assertEquals(DragReorderController.Release.Edit("device:a"), controller.release(moved))
    }

    @Test
    fun `movement beyond threshold becomes drag and drops at target`() {
        val session = controller.begin("device:a", 0, 10f, 10f)
        val armed = controller.arm(session, 10f, 10f, 0)
        val dragging = controller.move(armed, 120f, 10f, deltaX = 110f, deltaY = 0f, targetIndex = 4)

        assertEquals(DragReorderController.Phase.Dragging, dragging.phase)
        assertEquals(
            DragReorderController.Release.Drop("device:a", 0, 4, null),
            controller.release(dragging),
        )
    }

    @Test
    fun `device dropped on folder enters that folder`() {
        val session = controller.begin("device:a", 1, 10f, 10f, draggingIsDevice = true)
        val armed = controller.arm(session, 10f, 10f, 1)
        val dragging = controller.move(
            armed,
            pointerX = 90f,
            pointerY = 10f,
            deltaX = 80f,
            deltaY = 0f,
            targetIndex = 3,
            hoverFolderId = "folder:kitchen",
        )

        assertEquals(
            DragReorderController.Release.Drop("device:a", 1, 3, "folder:kitchen"),
            controller.release(dragging),
        )
    }

    @Test
    fun `folder dragged onto folder stays a reorder because nesting is single level`() {
        val session = controller.begin("folder:x", 0, 0f, 0f, draggingIsDevice = false)
        val armed = controller.arm(session, 0f, 0f, 0)
        val dragging = controller.move(
            armed,
            60f,
            0f,
            deltaX = 60f,
            deltaY = 0f,
            targetIndex = 1,
            hoverFolderId = "folder:y",
        )

        assertEquals(
            DragReorderController.Release.Drop("folder:x", 0, 1, null),
            controller.release(dragging),
        )
    }

    @Test
    fun `cancel produces no drop`() {
        assertEquals(DragReorderController.Release.Cancel, controller.cancel())
    }

    @Test
    fun `three column geometry maps pointer to index`() {
        // 100px 格子 + 10px 间距，三列，共 7 项 → 3 行
        val cell = 100f
        val gutter = 10f
        val count = 7

        assertEquals(0, controller.indexAt(5f, 5f, cell, cell, gutter, gutter, count))
        assertEquals(2, controller.indexAt(230f, 5f, cell, cell, gutter, gutter, count))
        assertEquals(3, controller.indexAt(5f, 115f, cell, cell, gutter, gutter, count))
        assertEquals(6, controller.indexAt(5f, 225f, cell, cell, gutter, gutter, count))
        // 第四列不存在
        assertEquals(-1, controller.indexAt(340f, 5f, cell, cell, gutter, gutter, count))
        // 负坐标
        assertEquals(-1, controller.indexAt(-4f, 5f, cell, cell, gutter, gutter, count))
    }

    @Test
    fun `index at accounts for leading padding`() {
        val index = controller.indexAt(
            pointerX = 116f,
            pointerY = 16f,
            cellWidthPx = 100f,
            cellHeightPx = 100f,
            gutterXPx = 10f,
            gutterYPx = 10f,
            itemCount = 6,
            leadingPx = 16f,
            topPx = 16f,
        )
        // (116-16)=100 → 第 1 列（100/110 = 0 列？不，100/110 整数除法为 0）
        assertEquals(0, index)
        val secondColumn = controller.indexAt(226f, 16f, 100f, 100f, 10f, 10f, 6, leadingPx = 16f, topPx = 16f)
        assertEquals(1, secondColumn)
    }

    @Test
    fun `insert index clamps to end of list without dragged item`() {
        assertEquals(0, controller.insertIndexFor(-1, 0))
        assertEquals(5, controller.insertIndexFor(-1, 5))
        assertEquals(5, controller.insertIndexFor(9, 5))
        assertEquals(3, controller.insertIndexFor(3, 5))
    }

    @Test
    fun `auto scroll accelerates towards the nearest edge only`() {
        val edge = 72f
        val max = 16f
        val height = 800f

        assertEquals(0f, controller.autoScrollDelta(400f, height, edge, max), 0.001f)
        // 顶部：负向，越靠上越快
        assertEquals(-max, controller.autoScrollDelta(0f, height, edge, max), 0.001f)
        assertTrue(controller.autoScrollDelta(36f, height, edge, max) in -max..-0f)
        // 底部：正向
        assertEquals(max, controller.autoScrollDelta(height, height, edge, max), 0.001f)
        assertTrue(controller.autoScrollDelta(height - 36f, height, edge, max) in 0f..max)
    }

    @Test
    fun `moveItem reorders immutably`() {
        val source = listOf("a", "b", "c", "d")
        val moved = controller.moveItem(source, from = 0, to = 2)

        assertEquals(listOf("b", "c", "a", "d"), moved)
        assertEquals(listOf("a", "b", "c", "d"), source)
        assertEquals(source, controller.moveItem(source, from = 1, to = 1))
    }
}
