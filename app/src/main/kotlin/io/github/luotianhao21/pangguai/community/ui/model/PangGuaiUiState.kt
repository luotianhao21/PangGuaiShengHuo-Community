package io.github.luotianhao21.pangguai.community.ui.model

import androidx.compose.runtime.Immutable

/** 底部四个一级页面。 */
enum class PangGuaiTab(val label: String) {
    Home(label = "主页"),
    History(label = "历史"),
    Orders(label = "订单"),
    Profile(label = "我的"),
}

/**
 * 二级页面路由。所有二级页都叠在一级 Tab 之上，返回即回到原 Tab。
 */
sealed interface PangGuaiRoute {
    data object Root : PangGuaiRoute
    data class Folder(val folderId: String) : PangGuaiRoute
    data object Scan : PangGuaiRoute
    data class Call(val deviceId: String) : PangGuaiRoute
    data object Settings : PangGuaiRoute
    data object Login : PangGuaiRoute
}

/**
 * 全量 UI 状态。这是 UI 层与核心层之间唯一的数据契约：
 * 核心层（ViewModel / Repository）负责生产它，UI 只读它；一切交互都通过 `PangGuaiActions` 回传。
 */
@Immutable
data class PangGuaiUiState(
    val tab: PangGuaiTab = PangGuaiTab.Home,
    val route: PangGuaiRoute = PangGuaiRoute.Root,
    val themeMode: ThemeMode = ThemeMode.System,
    val dark: Boolean = false,
    val reduceMotion: Boolean = false,
    val home: HomeState = HomeState(),
    val history: HistoryState = HistoryState(),
    val orders: OrdersState = OrdersState(),
    val profile: ProfileState = ProfileState(account = AccountInfo("未登录", "", "胖")),
    val scan: ScanState = ScanState(),
    val call: CallSession? = null,
    val login: LoginState = LoginState(),
    val dialogs: DialogState = DialogState(),
    val snackbar: SnackbarMessage? = null,
    /** 全局离线提示；非 null 时一级页顶部显示离线条。 */
    val globalOfflineHint: String? = null,
)
