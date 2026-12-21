package io.github.luotianhao21.pangguai.community.ui

import io.github.luotianhao21.pangguai.community.ui.model.AddDestination
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab
import io.github.luotianhao21.pangguai.community.ui.model.ThemeMode

/**
 * UI → 核心层的全部意图。
 *
 * 设计原则：
 * - 只有意图，没有 Compose 类型，核心层可以直接实现；
 * - 每个方法都有空实现，接入时可以按页面分批接线，不需要一次写满四十个方法；
 * - 拖拽结果以“最终状态”表达（移动到第 N 位 / 移入文件夹 / 回到根），
 *   而不是“开始拖 / 拖过第 N 格”的过程帧，核心层不必理解手势。
 */
interface PangGuaiActions {

    // ---- 一级 / 二级导航 ----
    fun selectTab(tab: PangGuaiTab) {}
    fun openFolder(folderId: String) {}
    fun closeFolder() {}
    fun openScan() {}
    fun closeScan() {}
    fun openCall(deviceId: String) {}
    fun closeCall() {}
    fun openSettings() {}
    fun closeSettings() {}
    fun openLogin() {}
    fun closeLogin() {}

    // ---- 主页排序与归类（拖拽落点） ----
    fun moveHomeCell(cellId: String, toIndex: Int) {}
    fun moveDeviceIntoFolder(deviceId: String, folderId: String) {}
    fun moveDeviceToRoot(deviceId: String, toIndex: Int?) {}
    fun moveFolderDevice(folderId: String, deviceId: String, toIndex: Int) {}

    // ---- 文件夹编辑 ----
    fun requestCreateFolder() {}
    fun requestEditFolder(folderId: String) {}
    fun updateFolderDraftName(name: String) {}
    fun updateFolderDraftGlyph(glyph: FolderGlyph) {}
    fun confirmFolderDraft() {}
    fun dismissFolderDraft() {}

    // ---- 设备备注与移除 ----
    fun requestEditDeviceNote(deviceId: String) {}
    fun updateDeviceNoteDraft(note: String) {}
    fun confirmDeviceNote() {}
    fun dismissDeviceNote() {}
    fun requestRemoveDeviceFromHome(deviceId: String) {}
    fun requestDeleteFolder(folderId: String) {}

    // ---- 通用确认弹窗 ----
    fun confirmDialog() {}
    fun dismissConfirm() {}

    // ---- 历史 ----
    fun refreshHistory() {}
    fun requestAddHistoryToHome(deviceId: String) {}
    fun requestDeleteHistoryEntry(deviceId: String) {}

    // ---- 添加到首页（树形单选） ----
    fun updateAddDeviceNote(note: String) {}
    fun selectAddDestination(destination: AddDestination) {}
    fun confirmAddDevice() {}
    fun dismissAddDevice() {}

    // ---- 扫码 ----
    fun requestScanPermission() {}
    fun startScan() {}
    fun toggleTorch() {}
    fun pickScanImage(sourceLabel: String) {}
    fun retryScan() {}
    fun reportCameraUnavailable(reason: String) {}
    fun confirmScanResult() {}

    // ---- 设备调用 ----
    fun refreshCall() {}
    fun selectCallAction(actionId: String) {}
    fun startCall() {}
    fun retryPayment() {}
    fun requestAddDeviceToHome() {}
    fun acknowledgePayment() {}

    // ---- 订单 ----
    fun refreshOrders() {}
    fun loadMoreOrders() {}

    // ---- 我的 / 设置 ----
    fun setThemeMode(mode: ThemeMode) {}
    fun setReduceMotion(enabled: Boolean) {}
    fun syncNow() {}
    fun requestUnbindAccount() {}
    fun checkForUpdate() {}
    fun signOut() {}

    // ---- 账号登录：手机号 + 短信验证码（captcha 预检 → 发码 → user/reg） ----
    fun updateLoginPhone(phone: String) {}
    fun updateLoginCode(code: String) {}
    fun requestLoginCode() {}
    fun submitLogin() {}

    // ---- 兼容旧签名的弃用入口（早期 UI 曾按“账号 + 密码”画过） ----
    @Deprecated("登录已改为手机号 + 短信验证码，请改用 updateLoginPhone", ReplaceWith("updateLoginPhone(identifier)"))
    fun updateLoginIdentifier(identifier: String) {
        updateLoginPhone(identifier)
    }

    @Deprecated("官方登录协议没有密码字段，请改用 updateLoginCode")
    fun updateLoginPassword(password: String) = Unit

    @Deprecated("验证码登录没有密码显隐，请改用 requestLoginCode")
    fun togglePasswordVisible() = Unit

    // ---- 全局 ----
    fun dismissSnackbar() {}
    fun onSnackbarAction() {}
}

/** 全部为空实现的基类，便于预览、单测与渐进接线。 */
open class NoOpPangGuaiActions : PangGuaiActions
