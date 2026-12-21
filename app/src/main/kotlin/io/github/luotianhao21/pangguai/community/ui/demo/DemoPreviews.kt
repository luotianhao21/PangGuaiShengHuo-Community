package io.github.luotianhao21.pangguai.community.ui.demo

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import io.github.luotianhao21.pangguai.community.ui.NoOpPangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.PangGuaiApp
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.OrderItem
import io.github.luotianhao21.pangguai.community.ui.model.OrderStatus
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.ThemeMode
import io.github.luotianhao21.pangguai.community.ui.model.UiMessage

/**
 * Compose Preview 入口。
 *
 * 每个预览都是"完整 App"（含 Miuix 主题、Scaffold、底部导航），而不是孤立的组件，
 * 这样能真实暴露间距、状态栏内边距与三列网格的排版问题。
 * 状态来自 [demoInitialState] / [demoSignedInState] 这两个可复现的夹具，
 * 交互由 [NoOpPangGuaiActions] 承接（预览里点击不改变状态）。
 */
private val previewActions = NoOpPangGuaiActions()

@Preview(name = "主页·未登录", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewHomeUnbound() {
    PangGuaiApp(state = demoInitialState(), actions = previewActions)
}

@Preview(name = "主页·深色", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewHomeDark() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            dark = true,
            themeMode = ThemeMode.Dark,
            profile = base.profile.copy(
                appearance = base.profile.appearance.copy(themeMode = ThemeMode.Dark),
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "主页·窄屏 320dp", widthDp = 320, heightDp = 720, showBackground = true)
@Composable
private fun PreviewHomeNarrow() {
    PangGuaiApp(state = demoInitialState(), actions = previewActions)
}

@Preview(name = "文件夹视图", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewFolder() {
    val base = demoInitialState()
    val folderId = base.home.cells.filterIsInstance<HomeCell.Folder>().first().folder.id
    PangGuaiApp(state = base.copy(route = PangGuaiRoute.Folder(folderId)), actions = previewActions)
}

@Preview(name = "扫一扫·扫描中", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewScanScanning() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            route = PangGuaiRoute.Scan,
            scan = base.scan.copy(
                phase = io.github.luotianhao21.pangguai.community.ui.model.ScanPhase.Scanning,
                torchOn = true,
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "扫一扫·权限被拒", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewScanDenied() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            route = PangGuaiRoute.Scan,
            scan = base.scan.copy(
                phase = io.github.luotianhao21.pangguai.community.ui.model.ScanPhase.PermissionDenied,
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "调用页·待服务端确认", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewCallRunning() {
    PangGuaiApp(state = demoSignedInState(), actions = previewActions)
}

@Preview(name = "调用页·未登录提示", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewCallBlocked() {
    val base = demoInitialState()
    val device = base.home.cells.filterIsInstance<HomeCell.DeviceCell>().first().device
    PangGuaiApp(
        state = base.copy(route = PangGuaiRoute.Call(device.id), call = null),
        actions = previewActions,
    )
}

@Preview(name = "历史·长按气泡", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewHistory() {
    PangGuaiApp(
        state = demoInitialState().copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.History,
        ),
        actions = previewActions,
    )
}

@Preview(name = "订单·列表", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewOrders() {
    PangGuaiApp(
        state = demoInitialState().copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders,
        ),
        actions = previewActions,
    )
}

@Preview(name = "订单·离线与错误", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewOrdersOfflineError() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders,
            orders = base.orders.copy(
                offline = true,
                error = UiMessage("订单服务暂时不可用", detail = "HTTP 503 · 上游限流", retryLabel = "重试"),
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "订单·空", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewOrdersEmpty() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders,
            orders = base.orders.copy(items = emptyList(), canLoadMore = false),
        ),
        actions = previewActions,
    )
}

@Preview(name = "订单·加载骨架", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewOrdersLoading() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders,
            orders = base.orders.copy(
                items = emptyList<OrderItem>(),
                loading = true,
                summary = base.orders.summary.copy(orderCount = 0, totalAmountYuan = "0.00", successCount = 0),
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "我的", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewProfile() {
    PangGuaiApp(
        state = demoInitialState().copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Profile,
        ),
        actions = previewActions,
    )
}

@Preview(name = "设置", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewSettings() {
    PangGuaiApp(
        state = demoInitialState().copy(route = PangGuaiRoute.Settings),
        actions = previewActions,
    )
}

@Preview(name = "登录·一次登录即可", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewLoginReady() {
    // 上游已配置、未登录：按钮可点，没有任何"先绑定才能登录"的前置。
    PangGuaiApp(state = demoLoginReadyState(), actions = previewActions)
}

@Preview(name = "登录·上游未配置", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewLoginBlocked() {
    PangGuaiApp(state = demoInitialState().copy(route = PangGuaiRoute.Login), actions = previewActions)
}

@Preview(name = "登录·验证码已发送", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewLoginCodeSent() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            route = PangGuaiRoute.Login,
            login = io.github.luotianhao21.pangguai.community.ui.model.LoginState(
                phone = "13800008021",
                code = "4739",
                resendCooldownSeconds = 42,
                hint = "验证码已发送（演示环境：输入任意 6 位数字即可）",
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "登录·需要图形验证", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewLoginCaptcha() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            route = PangGuaiRoute.Login,
            login = io.github.luotianhao21.pangguai.community.ui.model.LoginState(
                phone = "13800008021",
                requiresCaptcha = true,
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "新建文件夹弹窗", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewCreateFolderDialog() {
    val base = demoInitialState()
    PangGuaiApp(
        state = base.copy(
            dialogs = base.dialogs.copy(
                folder = io.github.luotianhao21.pangguai.community.ui.model.FolderDraft(
                    mode = io.github.luotianhao21.pangguai.community.ui.model.FolderDraftMode.Create,
                    name = "四楼洗衣角",
                    glyph = io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph.Star,
                ),
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "添加到首页弹窗", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun PreviewAddDeviceSheet() {
    val base = demoInitialState()
    val device = base.home.cells.filterIsInstance<HomeCell.DeviceCell>().first().device
    PangGuaiApp(
        state = base.copy(
            dialogs = base.dialogs.copy(
                addDevice = io.github.luotianhao21.pangguai.community.ui.model.AddDeviceDraft(
                    device = device,
                    note = "新的备注",
                    folders = base.home.folders.map {
                        io.github.luotianhao21.pangguai.community.ui.model.FolderChoice(
                            id = it.id,
                            name = it.name,
                            glyph = it.glyph,
                            deviceCount = it.deviceCount,
                        )
                    },
                ),
            ),
        ),
        actions = previewActions,
    )
}

@Preview(name = "订单状态色板", widthDp = 390, heightDp = 300, showBackground = true)
@Composable
private fun PreviewOrderStatusPalette() {
    val base = demoInitialState()
    val statuses = OrderStatus.entries
    val items = statuses.mapIndexed { index, status ->
        OrderItem(
            id = "preview-$index",
            deviceName = "状态示例 · ${status.label}",
            kind = io.github.luotianhao21.pangguai.community.ui.model.DeviceKind.WasherDryer,
            startedLabel = "今天 09:1$index",
            durationLabel = "35 分钟",
            amountYuan = "4.00",
            status = status,
        )
    }
    PangGuaiApp(
        state = base.copy(
            tab = io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab.Orders,
            orders = base.orders.copy(items = items, canLoadMore = false),
        ),
        actions = previewActions,
    )
}
