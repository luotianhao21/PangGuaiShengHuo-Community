package io.github.luotianhao21.pangguai.community.ui.demo

import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.AddDestination
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.OrderStatus
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.PaymentStage
import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 演示 reducer 的行为测试。
 *
 * 这些测试不渲染界面，只验证"UI 意图 → 状态变化"的契约是否成立：
 * 拖拽落点、文件夹增删、备注回退、加入首页、状态诚实（未绑定不得显示成功）。
 * 真正的像素级验证由 [io.github.luotianhao21.pangguai.community.ui.PangGuaiApp] 的
 * 演示入口在设备上走查。
 */
class PangGuaiDemoStateTest {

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

    private fun cells(): List<HomeCell> = demo.state.home.cells

    private fun rootDevices(): List<Device> = cells()
        .filterIsInstance<HomeCell.DeviceCell>()
        .map { it.device }

    @Test
    fun `default demo starts unbound and without upstream config`() {
        val state = demo.state
        assertEquals(AccountBinding.Unbound, state.profile.account.binding)
        assertTrue(!state.profile.upstream.configured)
        assertTrue(state.profile.upstream.message!!.contains("未配置上游访问"))
        // 默认首页必须有内容，否则无法预览三列网格
        assertTrue(state.home.cells.size >= 6)
    }

    @Test
    fun `tabs and routes stay consistent`() {
        demo.actions.selectTab(io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders)
        assertEquals(io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders, demo.state.tab)
        assertEquals(PangGuaiRoute.Root, demo.state.route)

        demo.actions.openSettings()
        assertEquals(PangGuaiRoute.Settings, demo.state.route)
        demo.actions.closeSettings()
        assertEquals(PangGuaiRoute.Root, demo.state.route)
    }

    @Test
    fun `long press edit opens note draft with readonly original name`() {
        val device = rootDevices().first()
        demo.actions.requestEditDeviceNote(device.id)
        val draft = demo.state.dialogs.deviceNote
        assertNotNull(draft)
        assertEquals(device.originalName, draft!!.originalName)
        assertEquals(device.note.orEmpty(), draft.note)
    }

    @Test
    fun `saving an empty note falls back to the original name`() {
        val device = rootDevices().first { it.note != null }
        demo.actions.requestEditDeviceNote(device.id)
        demo.actions.updateDeviceNoteDraft("   ")
        demo.actions.confirmDeviceNote()

        val updated = rootDevices().first { it.id == device.id }
        assertNull(updated.note)
        assertEquals(device.originalName, updated.displayName)
    }

    @Test
    fun `saving a note makes it the display name but keeps original name`() {
        val device = rootDevices().first()
        demo.actions.requestEditDeviceNote(device.id)
        demo.actions.updateDeviceNoteDraft("  我的老位置  ")
        demo.actions.confirmDeviceNote()

        val updated = rootDevices().first { it.id == device.id }
        assertEquals("我的老位置", updated.displayName)
        assertEquals(device.originalName, updated.originalName)
        assertTrue(updated.hasCustomName)
    }

    @Test
    fun `creating a folder rejects blank and duplicate names`() {
        demo.actions.requestCreateFolder()
        demo.actions.confirmFolderDraft()
        assertNotNull(demo.state.dialogs.folder?.error)

        demo.actions.updateFolderDraftName("水吧")
        demo.actions.updateFolderDraftGlyph(FolderGlyph.Star)
        demo.actions.confirmFolderDraft()
        assertEquals("已有同名文件夹", demo.state.dialogs.folder?.error)

        demo.actions.updateFolderDraftName("淋浴区")
        demo.actions.confirmFolderDraft()
        assertNull(demo.state.dialogs.folder)
        assertTrue(
            demo.state.home.folders.any { it.name == "淋浴区" && it.glyph == FolderGlyph.Star },
        )
    }

    @Test
    fun `dragging a device into a folder removes it from root and increments folder`() {
        val folder = demo.state.home.folders.first()
        val device = rootDevices().first()
        val before = folder.deviceCount

        demo.actions.moveDeviceIntoFolder(device.id, folder.id)

        val updatedFolder = demo.state.home.folders.first { it.id == folder.id }
        assertEquals(before + 1, updatedFolder.deviceCount)
        assertTrue(updatedFolder.devices.any { it.id == device.id })
        assertTrue(cells().none { it.id == "device:${device.id}" })
        assertNotNull(demo.state.snackbar)
    }

    @Test
    fun `dragging a device out of a folder returns it to root`() {
        val folder = demo.state.home.folders.first()
        val device = folder.devices.first()

        demo.actions.moveDeviceToRoot(device.id, 0)

        assertTrue(cells().first() is HomeCell.DeviceCell)
        assertEquals(device.id, (cells().first() as HomeCell.DeviceCell).device.id)
        assertTrue(demo.state.home.folders.first { it.id == folder.id }.devices.none { it.id == device.id })
    }

    @Test
    fun `deleting a folder returns its devices to the root grid`() {
        val folder = demo.state.home.folders.first()
        val deviceCount = folder.deviceCount
        val rootBefore = cells().count { it is HomeCell.DeviceCell }

        demo.actions.requestDeleteFolder(folder.id)
        assertNotNull(demo.state.dialogs.confirm)
        demo.actions.confirmDialog()

        assertEquals(rootBefore + deviceCount, cells().count { it is HomeCell.DeviceCell })
        assertTrue(demo.state.home.folders.none { it.id == folder.id })
    }

    @Test
    fun `reordering root cells keeps every cell`() {
        val first = cells().first()
        val total = cells().size
        demo.actions.moveHomeCell(first.id, 3)

        assertEquals(total, cells().size)
        assertEquals(first.id, cells()[3].id)
    }

    @Test
    fun `add device sheet places the device into the chosen folder`() {
        val historyEntry = demo.state.history.entries.first { !it.onHome }
        val folder = demo.state.home.folders.first()

        demo.actions.requestAddHistoryToHome(historyEntry.device.id)
        demo.actions.updateAddDeviceNote("历史加回来")
        demo.actions.selectAddDestination(AddDestination.Folder(folder.id))
        demo.actions.confirmAddDevice()

        assertNull(demo.state.dialogs.addDevice)
        val updated = demo.state.home.folders.first { it.id == folder.id }
            .devices.firstOrNull { it.id == historyEntry.device.id }
        assertNotNull(updated)
        assertEquals("历史加回来", updated!!.displayName)
        assertTrue(demo.state.history.entries.first { it.device.id == historyEntry.device.id }.onHome)
    }

    @Test
    fun `scan flow reaches found state and opens the call page`() {
        demo.actions.openScan()
        assertEquals(PangGuaiRoute.Scan, demo.state.route)
        assertEquals(ScanPhase.Scanning, demo.state.scan.phase)

        demo.actions.pickScanImage("相册")
        assertEquals(ScanPhase.Analyzing, demo.state.scan.phase)

        // 识别结果是异步回填的：等到 Found 再继续（最多 3 秒，避免无限等待）
        val deadline = System.currentTimeMillis() + 3_000
        while (demo.state.scan.phase != ScanPhase.Found && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(ScanPhase.Found, demo.state.scan.phase)
        val recognition = demo.state.scan.recognition
        assertNotNull(recognition)

        demo.actions.confirmScanResult()
        assertTrue(demo.state.route is PangGuaiRoute.Call)
        assertNotNull(demo.state.call)
        assertEquals(recognition!!.deviceId, demo.state.call!!.device.id)
    }

    @Test
    fun `starting a call is blocked while signed out`() {
        val device = rootDevices().first { it.status.canStart }
        demo.actions.openCall(device.id)
        val before = demo.state.call!!.phase
        demo.actions.startCall()

        assertEquals(before, demo.state.call!!.phase)
        assertTrue(demo.state.snackbar!!.text.contains("请先登录"))
        assertTrue(!demo.state.snackbar!!.text.contains("绑定"))
    }

    @Test
    fun `payment stays awaiting confirmation and never fakes success`() {
        val device = rootDevices().first { it.status.canStart }
        demo.actions.openCall(device.id)
        // 演示态默认未绑定 + 未配置，所以 startCall 不会伪造成功
        demo.actions.startCall()
        assertNull(demo.state.call!!.payment)

        // 换成已登录态后，支付阶段必须停在“待服务端确认”
        val signedIn = demoSignedInState()
        assertEquals(PaymentStage.AwaitingConfirmation, signedIn.call!!.payment!!.stage)
        assertEquals("待服务端确认", PaymentStage.AwaitingConfirmation.label)
        assertTrue(OrderStatus.Success.label == "成功")
    }

    @Test
    fun `history delete asks for confirmation and removes the entry`() {
        val entry = demo.state.history.entries.first()
        demo.actions.requestDeleteHistoryEntry(entry.device.id)
        demo.actions.confirmDialog()

        assertTrue(demo.state.history.entries.none { it.device.id == entry.device.id })
    }

    @Test
    fun `theme and reduce motion actions mirror into appearance state`() {
        demo.actions.setThemeMode(io.github.luotianhao21.pangguai.community.ui.model.ThemeMode.Dark)
        assertTrue(demo.state.dark)
        assertEquals(
            io.github.luotianhao21.pangguai.community.ui.model.ThemeMode.Dark,
            demo.state.profile.appearance.themeMode,
        )

        demo.actions.setReduceMotion(true)
        assertTrue(demo.state.reduceMotion)
        assertTrue(demo.state.profile.appearance.effectiveReduceMotion)
    }

    /** 构造一个“上游已配置、但还没登录”的演示实例，用于走通发码/登录正向路径。 */
    private fun configuredDemo(): PangGuaiDemo {
        val base = demoInitialState()
        return PangGuaiDemo(
            scope = scope,
            initial = base.copy(
                profile = base.profile.copy(
                    upstream = io.github.luotianhao21.pangguai.community.ui.model.UpstreamConfig(
                        configured = true,
                        message = "已连接上游网关（测试）",
                    ),
                ),
                login = io.github.luotianhao21.pangguai.community.ui.model.LoginState(),
            ),
        )
    }

    @Test
    fun `requesting a code without upstream config surfaces the blocking reason`() {
        demo.actions.updateLoginPhone("13800008021")
        demo.actions.requestLoginCode()

        assertTrue(demo.state.login.error!!.contains("未配置上游访问"))
        assertEquals(0, demo.state.login.resendCooldownSeconds)
        assertEquals(AccountBinding.Unbound, demo.state.profile.account.binding)
    }

    @Test
    fun `phone validation gates both sending and submitting`() {
        val configured = configuredDemo()
        configured.actions.updateLoginPhone("138")
        assertTrue(!configured.state.login.phoneValid)
        assertTrue(!configured.state.login.canRequestCode)
        assertTrue(!configured.state.login.canSubmit)

        configured.actions.requestLoginCode()
        assertTrue(configured.state.login.error!!.contains("手机号"))

        configured.actions.updateLoginPhone("13800008021")
        assertTrue(configured.state.login.phoneValid)
        assertTrue(configured.state.login.canRequestCode)
        // 只填手机号还不能提交，必须有验证码
        assertTrue(!configured.state.login.canSubmit)
    }

    @Test
    fun `requesting a code sets cooldown and hint on a configured build`() {
        val configured = configuredDemo()
        configured.actions.updateLoginPhone("13800008021")
        configured.actions.requestLoginCode()
        assertTrue(configured.state.login.sendingCode)

        val deadline = System.currentTimeMillis() + 3_000
        while (configured.state.login.sendingCode && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals(60, configured.state.login.resendCooldownSeconds)
        assertTrue(configured.state.login.hint!!.contains("验证码已发送"))
        // 冷却期内不允许再次发码
        assertTrue(!configured.state.login.canRequestCode)
    }

    @Test
    fun `submitting a code shorter than the minimum is rejected`() {
        val configured = configuredDemo()
        configured.actions.updateLoginPhone("13800008021")
        configured.actions.updateLoginCode("12")
        assertTrue(!configured.state.login.codeValid)
        configured.actions.submitLogin()
        assertTrue(configured.state.login.error!!.contains("验证码"))
        assertEquals(AccountBinding.Unbound, configured.state.profile.account.binding)
    }

    @Test
    fun `successful code login binds a masked phone and clears the code`() {
        val configured = configuredDemo()
        configured.actions.updateLoginPhone("13800008021")
        configured.actions.updateLoginCode("473915")
        assertTrue(configured.state.login.canSubmit)
        configured.actions.submitLogin()

        val deadline = System.currentTimeMillis() + 3_000
        while (configured.state.profile.account.binding != AccountBinding.Bound &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(50)
        }
        assertEquals(AccountBinding.Bound, configured.state.profile.account.binding)
        assertEquals("138****8021", configured.state.profile.account.maskedPhone)
        // 验证码不在状态里残留
        assertTrue(configured.state.login.code.isEmpty())
        assertTrue(configured.state.login.phone.isEmpty())
        assertEquals(PangGuaiRoute.Root, configured.state.route)
    }

    @Test
    fun `sign out requires confirmation and clears binding`() {
        demo.actions.requestUnbindAccount()
        assertNotNull(demo.state.dialogs.confirm)
        demo.actions.confirmDialog()
        assertEquals(AccountBinding.Unbound, demo.state.profile.account.binding)
    }
}
