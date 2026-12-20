package io.github.luotianhao21.pangguai.community.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.components.AddDeviceSheet
import io.github.luotianhao21.pangguai.community.ui.components.ConfirmDialog
import io.github.luotianhao21.pangguai.community.ui.components.DeviceNoteDialog
import io.github.luotianhao21.pangguai.community.ui.components.FolderDraftDialog
import io.github.luotianhao21.pangguai.community.ui.components.PgSnackbarHost
import io.github.luotianhao21.pangguai.community.ui.demo.rememberPangGuaiDemo
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.screens.call.CallScreen
import io.github.luotianhao21.pangguai.community.ui.screens.history.HistoryScreen
import io.github.luotianhao21.pangguai.community.ui.screens.home.FolderScreen
import io.github.luotianhao21.pangguai.community.ui.screens.home.HomeScreen
import io.github.luotianhao21.pangguai.community.ui.screens.orders.OrdersScreen
import io.github.luotianhao21.pangguai.community.ui.screens.profile.LoginScreen
import io.github.luotianhao21.pangguai.community.ui.screens.profile.ProfileScreen
import io.github.luotianhao21.pangguai.community.ui.screens.profile.SettingsScreen
import io.github.luotianhao21.pangguai.community.ui.screens.scan.ScanScreen
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarDisplayMode
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 应用 UI 的唯一入口。
 *
 * 两种用法：
 * 1. 生产：`PangGuaiApp(state, actions)` —— 状态由核心层（ViewModel/Repository）注入，
 *    交互全部通过 [PangGuaiActions] 回传；UI 不持有业务真相，也不自己发网络请求。
 * 2. 预览/Demo：`PangGuaiApp()` —— 使用本地演示状态与本地 reducer，可直接跑通全部交互，
 *    用于 Compose Preview、截图与真机走查，不依赖任何上游密钥。
 *
 * @param cameraPreview 扫一扫的相机取景槽。集成层可以传入 CameraX 的 `AndroidView`；
 *   不传时使用原创取景视觉，绝不伪造“已经打开相机”。
 */
@Composable
fun PangGuaiApp(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
    cameraPreview: (@Composable BoxScope.() -> Unit)? = null,
) {
    PangGuaiTheme(dark = state.dark, reduceMotion = state.reduceMotion) {
        PangGuaiShell(
            state = state,
            actions = actions,
            cameraPreview = cameraPreview,
            modifier = modifier,
        )
    }
}

/** 零配置入口：本地演示状态 + 本地 reducer，覆盖所有页面与弹窗。 */
@Composable
fun PangGuaiApp(modifier: Modifier = Modifier) {
    val demo = rememberPangGuaiDemo()
    PangGuaiApp(
        state = demo.state,
        actions = demo.actions,
        modifier = modifier,
    )
}

@Composable
private fun PangGuaiShell(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    cameraPreview: (@Composable BoxScope.() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = state.reduceMotion
    val showBottomBar = state.route is PangGuaiRoute.Root
    val key = ScreenKey(tab = state.tab, route = state.route)

    // 系统返回键：二级页面逐级关闭回根视图，而不是直接退出 App（审计 P1-1）。
    // 根视图不拦截，交给系统默认行为（退出/回桌面）。
    BackHandler(enabled = state.route !is PangGuaiRoute.Root) {
        when (state.route) {
            is PangGuaiRoute.Folder -> actions.closeFolder()
            PangGuaiRoute.Scan -> actions.closeScan()
            is PangGuaiRoute.Call -> actions.closeCall()
            PangGuaiRoute.Settings -> actions.closeSettings()
            PangGuaiRoute.Login -> actions.closeLogin()
            PangGuaiRoute.Root -> Unit
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MiuixTheme.colorScheme.background,
        bottomBar = {
            if (showBottomBar) {
                BottomNav(selected = state.tab, onSelect = actions::selectTab)
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            AnimatedContent(
                targetState = key,
                label = "screen-transition",
                transitionSpec = {
                    val fadeSpec = PangGuaiMotion.tweenSpec<Float>(
                        millis = PangGuaiMotion.baseMs,
                        reduceMotion = reduceMotion,
                        easing = PangGuaiMotion.enterEasing,
                    )
                    val slideSpec = PangGuaiMotion.tweenSpec<androidx.compose.ui.unit.IntOffset>(
                        millis = PangGuaiMotion.baseMs,
                        reduceMotion = reduceMotion,
                        easing = PangGuaiMotion.enterEasing,
                    )
                    // 方向跟随 Tab 顺序：向右切 Tab 从右侧滑入，向左切则反向（审计 P2-11）。
                    val forward = PangGuaiTab.entries.indexOf(targetState.tab) >=
                        PangGuaiTab.entries.indexOf(initialState.tab)
                    val dir = if (forward) 1 else -1
                    (fadeIn(fadeSpec) + slideInHorizontally(slideSpec) { it / 18 * dir }) togetherWith
                        (fadeOut(fadeSpec) + slideOutHorizontally(slideSpec) { -it / 18 * dir })
                },
            ) { screenKey ->
                ScreenContent(
                    key = screenKey,
                    state = state,
                    actions = actions,
                    cameraPreview = cameraPreview,
                )
            }

            PgSnackbarHost(
                message = state.snackbar,
                onDismiss = actions::dismissSnackbar,
                onAction = actions::onSnackbarAction,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (showBottomBar) 12.dp else 24.dp),
            )

            // 弹窗挂在 Scaffold 的 popupHost 之下，保证有稳定的宿主与不透明底板。
            FolderDraftDialog(draft = state.dialogs.folder, actions = actions)
            DeviceNoteDialog(draft = state.dialogs.deviceNote, actions = actions)
            AddDeviceSheet(
                draft = state.dialogs.addDevice,
                actions = actions,
                alreadyOnHome = state.dialogs.addDevice
                    ?.let { state.home.containsDevice(it.device.id) } == true,
            )
            ConfirmDialog(draft = state.dialogs.confirm, actions = actions)
        }
    }
}

private data class ScreenKey(
    val tab: PangGuaiTab,
    val route: PangGuaiRoute,
)

@Composable
private fun ScreenContent(
    key: ScreenKey,
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    cameraPreview: (@Composable BoxScope.() -> Unit)?,
) {
    when (val route = key.route) {
        PangGuaiRoute.Root -> when (key.tab) {
            PangGuaiTab.Home -> HomeScreen(state = state, actions = actions)
            PangGuaiTab.History -> HistoryScreen(state = state, actions = actions)
            PangGuaiTab.Orders -> OrdersScreen(state = state, actions = actions)
            PangGuaiTab.Profile -> ProfileScreen(state = state, actions = actions)
        }

        is PangGuaiRoute.Folder -> {
            val folder = state.home.cells
                .filterIsInstance<HomeCell.Folder>()
                .firstOrNull { it.folder.id == route.folderId }
                ?.folder
            if (folder != null) {
                FolderScreen(folder = folder, state = state, actions = actions)
            } else {
                // 文件夹已被删除：直接回根视图，不显示空白页。
                HomeScreen(state = state, actions = actions)
            }
        }

        PangGuaiRoute.Scan -> ScanScreen(
            state = state,
            actions = actions,
            cameraPreview = cameraPreview,
        )

        is PangGuaiRoute.Call -> CallScreen(state = state, actions = actions)
        PangGuaiRoute.Settings -> SettingsScreen(state = state, actions = actions)
        PangGuaiRoute.Login -> LoginScreen(state = state, actions = actions)
    }
}

/** 底部导航：Miuix NavigationBar，四项固定，选中态由 Miuix 自带指示与字重表现。 */
@Composable
private fun BottomNav(
    selected: PangGuaiTab,
    onSelect: (PangGuaiTab) -> Unit,
) {
    NavigationBar(
        color = MiuixTheme.colorScheme.surface,
        showDivider = true,
        mode = NavigationBarDisplayMode.IconAndText,
    ) {
        BottomNavItem(
            tab = PangGuaiTab.Home,
            icon = PgIcons.tabHome,
            selected = selected,
            onSelect = onSelect,
        )
        BottomNavItem(
            tab = PangGuaiTab.History,
            icon = PgIcons.tabHistory,
            selected = selected,
            onSelect = onSelect,
        )
        BottomNavItem(
            tab = PangGuaiTab.Orders,
            icon = PgIcons.tabOrders,
            selected = selected,
            onSelect = onSelect,
        )
        BottomNavItem(
            tab = PangGuaiTab.Profile,
            icon = PgIcons.tabProfile,
            selected = selected,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BottomNavItem(
    tab: PangGuaiTab,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: PangGuaiTab,
    onSelect: (PangGuaiTab) -> Unit,
) {
    NavigationBarItem(
        selected = selected == tab,
        onClick = { onSelect(tab) },
        icon = icon,
        label = tab.label,
    )
}
