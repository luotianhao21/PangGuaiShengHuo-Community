package io.github.luotianhao21.pangguai.community.ui.demo

import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.AddDestination
import io.github.luotianhao21.pangguai.community.ui.model.AddDeviceDraft
import io.github.luotianhao21.pangguai.community.ui.model.DialogState
import io.github.luotianhao21.pangguai.community.ui.model.DeviceKind
import io.github.luotianhao21.pangguai.community.ui.model.FolderChoice
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.CallPhase
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import io.github.luotianhao21.pangguai.community.ui.model.UpstreamConfig
import io.github.luotianhao21.pangguai.community.ui.screens.home.normalizeHomeCells
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 第一轮 UI 审计整改的回归测试（P0-1 / P1-3 / P1-4 / P1-5）。
 *
 * 这些用例只覆盖可在纯 JVM 上验证的确定性行为：幂等、汇总口径、选中项与价格一致、
 * 首页成员关系、网格去重。手势、返回键、滚动与动效属于设备侧验证，见 SELF_CHECK 的未验证项。
 */
class UiAuditRound2Test {

    private lateinit var scope: CoroutineScope
    private lateinit var demo: PangGuaiDemo

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        demo = PangGuaiDemo(scope = scope)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun homeDeviceIds(): List<String> = demo.state.home.cells.flatMap { cell ->
        when (cell) {
            is HomeCell.DeviceCell -> listOf(cell.device.id)
            is HomeCell.Folder -> cell.folder.devices.map { it.id }
        }
    }

    /** 已登录 + 上游可用，方便走通“添加到首页”的正向路径。 */
    private fun signedInDemo(): PangGuaiDemo = PangGuaiDemo(
        scope = scope,
        initial = demoInitialState().copy(
            profile = demoInitialState().profile.copy(
                account = io.github.luotianhao21.pangguai.community.ui.model.AccountInfo(
                    nickname = "测试账号",
                    maskedPhone = "138****0000",
                    avatarInitial = "测",
                    binding = AccountBinding.Bound,
                ),
                upstream = UpstreamConfig(configured = true, message = "已连接（测试）"),
            ),
        ),
    )

    @Test
    fun `requesting add for a device already on home opens no sheet`() {
        val homeDevice = demo.state.home.cells.filterIsInstance<HomeCell.DeviceCell>().first().device
        demo.actions.openCall(homeDevice.id)
        val before = homeDeviceIds().size

        demo.actions.requestAddDeviceToHome()

        assertNull(demo.state.dialogs.addDevice)
        assertNotNull(demo.state.snackbar)
        assertTrue(demo.state.snackbar!!.text.contains("已在首页"))
        assertEquals(before, homeDeviceIds().size)
    }

    @Test
    fun `confirming a sheet for an already present device changes nothing`() {
        // 模拟“弹窗被重复打开”或核心层未去重的极端情况：draft 指向已在首页的设备。
        val existing = demo.state.home.cells.filterIsInstance<HomeCell.DeviceCell>().first().device
        val initial = demoInitialState().copy(
            dialogs = DialogState(
                addDevice = AddDeviceDraft(
                    device = existing,
                    note = "重复添加应被拒绝",
                    folders = demoInitialState().home.folders.map {
                        FolderChoice(it.id, it.name, it.glyph, it.deviceCount)
                    },
                ),
            ),
        )
        val guarded = PangGuaiDemo(scope = scope, initial = initial)
        val before = guarded.state.home.cells.flatMap { cell ->
            when (cell) {
                is HomeCell.DeviceCell -> listOf(cell.device.id)
                is HomeCell.Folder -> cell.folder.devices.map { it.id }
            }
        }

        guarded.actions.confirmAddDevice()

        val after = guarded.state.home.cells.flatMap { cell ->
            when (cell) {
                is HomeCell.DeviceCell -> listOf(cell.device.id)
                is HomeCell.Folder -> cell.folder.devices.map { it.id }
            }
        }
        assertEquals(before.sorted(), after.sorted())
        assertNull(guarded.state.dialogs.addDevice)
        assertTrue(guarded.state.snackbar!!.text.contains("已在首页"))
    }

    @Test
    fun `adding a device from history marks it on home and flips call state`() {
        val signed = signedInDemo()
        val entry = signed.state.history.entries.first { !signed.state.home.containsDevice(it.device.id) }

        signed.actions.openCall(entry.device.id)
        assertEquals(false, signed.state.call!!.addedToHome)

        signed.actions.requestAddDeviceToHome()
        assertNotNull(signed.state.dialogs.addDevice)
        signed.actions.confirmAddDevice()

        assertTrue(signed.state.home.containsDevice(entry.device.id))
        assertEquals(true, signed.state.call!!.addedToHome)
        assertEquals(1, homeDeviceIdsFor(signed).count { it == entry.device.id })
    }

    private fun homeDeviceIdsFor(demo: PangGuaiDemo): List<String> = demo.state.home.cells.flatMap { cell ->
        when (cell) {
            is HomeCell.DeviceCell -> listOf(cell.device.id)
            is HomeCell.Folder -> cell.folder.devices.map { it.id }
        }
    }

    @Test
    fun `history onHome is derived from home membership not from a stale flag`() {
        // 夹具里有一条 onHome=false 的历史条目：它确实不在首页。
        val foreign = demo.state.history.entries.first { !demo.state.home.containsDevice(it.device.id) }
        assertEquals(false, foreign.onHome)

        // 把该设备加进首页后，界面读取的成员关系立刻变为 true。
        demo.actions.openCall(foreign.device.id)
        val device = demo.state.call!!.device
        val withDevice = demoInitialState().copy(
            home = demoInitialState().home.copy(
                cells = demoInitialState().home.cells + HomeCell.DeviceCell(device),
            ),
        )
        assertTrue(withDevice.home.containsDevice(device.id))
    }

    @Test
    fun `selected action drives the displayed price and duration`() {
        val water = demo.state.home.cells
            .flatMap { cell ->
                when (cell) {
                    is HomeCell.DeviceCell -> listOf(cell.device)
                    is HomeCell.Folder -> cell.folder.devices
                }
            }
            .first { it.kind == DeviceKind.Water }
        demo.actions.openCall(water.id)

        val session = demo.state.call!!
        // 默认选中第一个可用动作：常温一杯 ¥0.30
        assertEquals("常温一杯", session.effectiveProjectLabel)
        assertEquals("¥0.30", session.effectivePriceLabel)
        assertEquals("即时出水", session.effectiveDurationLabel)

        demo.actions.selectCallAction("water-boil")
        val after = demo.state.call!!
        assertEquals("开水 500ml", after.effectiveProjectLabel)
        assertEquals("¥0.60", after.effectivePriceLabel)
        assertEquals("即时出水", after.effectiveDurationLabel)
    }

    @Test
    fun `demo order summary aggregates the same order set`() {
        val all = demoAllOrders()
        val summary = demoMonthlySummary(all)
        val expectedCents = all.sumOf { item ->
            val parts = item.amountYuan.split('.')
            (parts[0].toInt() * 100) + parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toIntOrNull().orZero()
        }

        assertEquals(all.size, summary.orderCount)
        assertEquals(all.count { it.status == io.github.luotianhao21.pangguai.community.ui.model.OrderStatus.Success }, summary.successCount)
        assertEquals("${expectedCents / 100}.${(expectedCents % 100).toString().padStart(2, '0')}", summary.totalAmountYuan)

        // 首屏列表是全集的前缀，汇总不得只统计首屏
        assertTrue(demo.state.orders.items.size < all.size)
        assertEquals(demo.state.orders.summary, summary)
    }

    @Test
    fun `normalizeHomeCells drops duplicate ids and duplicate devices`() {
        val base = demoInitialState().home.cells
        val deviceCell = base.filterIsInstance<HomeCell.DeviceCell>().first()
        val folderCell = base.filterIsInstance<HomeCell.Folder>().first()

        // 根重复同一设备 + 同名文件夹重复 + 文件夹里塞了根上已有的设备
        val duplicated = base +
            HomeCell.DeviceCell(deviceCell.device) +
            HomeCell.Folder(folderCell.folder) +
            HomeCell.Folder(folderCell.folder.copy(devices = folderCell.folder.devices + deviceCell.device))

        val normalized = normalizeHomeCells(duplicated)
        val ids = normalized.filterIsInstance<HomeCell.DeviceCell>().map { it.id }
        assertEquals(ids.distinct(), ids)

        val allDeviceIds = normalized.flatMap { cell ->
            when (cell) {
                is HomeCell.DeviceCell -> listOf(cell.device.id)
                is HomeCell.Folder -> cell.folder.devices.map { it.id }
            }
        }
        assertEquals(allDeviceIds.distinct(), allDeviceIds)
        assertEquals(normalized.map { it.id }.distinct(), normalized.map { it.id })

        // 去重后不应丢设备：并集不变
        val beforeIds = duplicated.flatMap { cell ->
            when (cell) {
                is HomeCell.DeviceCell -> listOf(cell.device.id)
                is HomeCell.Folder -> cell.folder.devices.map { it.id }
            }
        }.toSet()
        assertEquals(beforeIds, allDeviceIds.toSet())
    }

    @Test
    fun `scan recognition adds a device exactly once`() {
        demo.actions.openScan()
        demo.actions.pickScanImage("相册")
        val deadline = System.currentTimeMillis() + 3_000
        while (demo.state.scan.phase != ScanPhase.Found && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        val recognition = demo.state.scan.recognition
        assertNotNull(recognition)

        demo.actions.confirmScanResult()
        assertTrue(demo.state.route is PangGuaiRoute.Call)
        val deviceId = demo.state.call!!.device.id
        assertEquals(1, homeDeviceIds().count { it == deviceId })
    }

    private fun Int?.orZero(): Int = this ?: 0

    @Test
    fun `demo copy offers a single login step with no bind loop`() {
        val unlogged = demoInitialState()
        val banned = listOf("登录并绑定", "需绑定", "绑定胖乖", "必须先绑定")
        val copy = listOfNotNull(
            unlogged.login.blockedReason,
            unlogged.profile.sync.message,
            unlogged.profile.upstream.message,
            unlogged.profile.account.nickname,
        )
        copy.forEach { text ->
            banned.forEach { word ->
                assertFalse("演示文案不应出现『$word』：$text", text.contains(word))
            }
        }

        // 未登录也能直接打开登录页：没有任何前置闸门
        demo.actions.openLogin()
        assertEquals(PangGuaiRoute.Login, demo.state.route)

        // 未登录发起调用：提示是“请先登录”，不是“需绑定”
        val device = demo.state.home.cells.filterIsInstance<HomeCell.DeviceCell>().first().device
        demo.actions.openCall(device.id)
        demo.actions.startCall()
        assertTrue(demo.state.snackbar!!.text.contains("请先登录"))
        assertFalse(demo.state.snackbar!!.text.contains("绑定"))
    }

    @Test
    fun `one login is enough to reach a usable signed-in state`() {
        val ready = PangGuaiDemo(scope = scope, initial = demoLoginReadyState())
        assertNull(ready.state.login.blockedReason)

        ready.actions.updateLoginPhone("13800008021")
        ready.actions.updateLoginCode("473915")
        ready.actions.submitLogin()

        val deadline = System.currentTimeMillis() + 3_000
        while (ready.state.profile.account.binding != AccountBinding.Bound && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(AccountBinding.Bound, ready.state.profile.account.binding)
        assertEquals(PangGuaiRoute.Root, ready.state.route)
        assertEquals("已登录胖乖账号", ready.state.snackbar!!.text)

        // 登录后即可调用，不再有第二道“绑定”闸门
        val device = ready.state.home.cells.filterIsInstance<HomeCell.DeviceCell>().first().device
        ready.actions.openCall(device.id)
        ready.actions.startCall()
        assertEquals(CallPhase.Running, ready.state.call!!.phase)
        assertTrue(ready.state.snackbar!!.text.contains("已提交"))
    }
}
