package io.github.luotianhao21.pangguai.community.ui.demo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.AccountInfo
import io.github.luotianhao21.pangguai.community.ui.model.AddDestination
import io.github.luotianhao21.pangguai.community.ui.model.AddDeviceDraft
import io.github.luotianhao21.pangguai.community.ui.model.AppearanceState
import io.github.luotianhao21.pangguai.community.ui.model.CallAction
import io.github.luotianhao21.pangguai.community.ui.model.CallPhase
import io.github.luotianhao21.pangguai.community.ui.model.CallSession
import io.github.luotianhao21.pangguai.community.ui.model.ConfirmAction
import io.github.luotianhao21.pangguai.community.ui.model.ConfirmDraft
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.DeviceFolder
import io.github.luotianhao21.pangguai.community.ui.model.DeviceKind
import io.github.luotianhao21.pangguai.community.ui.model.DeviceNoteDraft
import io.github.luotianhao21.pangguai.community.ui.model.DeviceRunState
import io.github.luotianhao21.pangguai.community.ui.model.DeviceStatus
import io.github.luotianhao21.pangguai.community.ui.model.DialogState
import io.github.luotianhao21.pangguai.community.ui.model.FolderChoice
import io.github.luotianhao21.pangguai.community.ui.model.FolderDraft
import io.github.luotianhao21.pangguai.community.ui.model.FolderDraftMode
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.model.HistoryEntry
import io.github.luotianhao21.pangguai.community.ui.model.HistoryState
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.HomeState
import io.github.luotianhao21.pangguai.community.ui.model.LoginState
import io.github.luotianhao21.pangguai.community.ui.model.MonthlySummary
import io.github.luotianhao21.pangguai.community.ui.model.OrderItem
import io.github.luotianhao21.pangguai.community.ui.model.OrderStatus
import io.github.luotianhao21.pangguai.community.ui.model.OrdersState
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.model.PaymentHandoff
import io.github.luotianhao21.pangguai.community.ui.model.PaymentStage
import io.github.luotianhao21.pangguai.community.ui.model.ProfileState
import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import io.github.luotianhao21.pangguai.community.ui.model.ScanRecognition
import io.github.luotianhao21.pangguai.community.ui.model.ScanState
import io.github.luotianhao21.pangguai.community.ui.model.SnackbarKind
import io.github.luotianhao21.pangguai.community.ui.model.SnackbarMessage
import io.github.luotianhao21.pangguai.community.ui.model.SyncState
import io.github.luotianhao21.pangguai.community.ui.model.SyncStatus
import io.github.luotianhao21.pangguai.community.ui.model.ThemeMode
import io.github.luotianhao21.pangguai.community.ui.model.UiMessage
import io.github.luotianhao21.pangguai.community.ui.model.UpstreamConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 本地演示状态 + 本地 reducer。
 *
 * 存在的意义：UI 先于核心层完成，必须能在没有上游密钥、没有 ViewModel 的情况下
 * 真实走查所有页面、弹窗、拖拽与状态机。为此这里实现了 [PangGuaiActions] 的全部意图，
 * 并保持一条底线：**演示数据可以假，状态语义不能假**——
 * 未登录就显示未登录，支付宝没被服务端确认就停在“待服务端确认”。
 */
class PangGuaiDemo(
    private val scope: CoroutineScope,
    initial: PangGuaiUiState = demoInitialState(),
) {
    var state by mutableStateOf(initial)
        private set

    private var snackbarSeq = 0L

    val actions: PangGuaiActions = object : PangGuaiActions {

        // ---- 导航 ----
        override fun selectTab(tab: PangGuaiTab) {
            update {
                it.copy(tab = tab, route = PangGuaiRoute.Root)
            }
        }

        override fun openFolder(folderId: String) {
            update { it.copy(route = PangGuaiRoute.Folder(folderId)) }
        }

        override fun closeFolder() {
            update { it.copy(route = PangGuaiRoute.Root) }
        }

        override fun openScan() {
            update {
                it.copy(
                    route = PangGuaiRoute.Scan,
                    scan = it.scan.copy(phase = ScanPhase.Scanning, recognition = null, error = null),
                )
            }
        }

        override fun closeScan() {
            update {
                it.copy(
                    route = PangGuaiRoute.Root,
                    scan = it.scan.copy(phase = ScanPhase.Idle, recognition = null),
                )
            }
        }

        override fun openCall(deviceId: String) {
            val device = findDevice(state, deviceId) ?: return
            update {
                it.copy(
                    route = PangGuaiRoute.Call(deviceId),
                    call = buildCallSession(device),
                    history = recordHistory(it.history, device),
                )
            }
        }

        override fun closeCall() {
            update { it.copy(route = PangGuaiRoute.Root, call = null) }
        }

        override fun openSettings() {
            update { it.copy(route = PangGuaiRoute.Settings) }
        }

        override fun closeSettings() {
            update { it.copy(route = PangGuaiRoute.Root) }
        }

        override fun openLogin() {
            update { it.copy(route = PangGuaiRoute.Login) }
        }

        override fun closeLogin() {
            update { it.copy(route = PangGuaiRoute.Root) }
        }

        // ---- 排序与归类 ----
        override fun moveHomeCell(cellId: String, toIndex: Int) {
            update { current ->
                val cells = current.home.cells.toMutableList()
                val from = cells.indexOfFirst { it.id == cellId }
                if (from < 0) return@update current
                val moved = cells.removeAt(from)
                cells.add(toIndex.coerceIn(0, cells.size), moved)
                current.copy(home = current.home.copy(cells = cells))
            }
        }

        override fun moveDeviceIntoFolder(deviceId: String, folderId: String) {
            update { current ->
                val device = current.home.cells.filterIsInstance<HomeCell.DeviceCell>()
                    .firstOrNull { it.device.id == deviceId }?.device ?: return@update current
                val cells = current.home.cells.filterNot { it.id == "device:${deviceId}" }
                val updated = cells.map { cell ->
                    if (cell is HomeCell.Folder && cell.folder.id == folderId) {
                        HomeCell.Folder(cell.folder.copy(devices = cell.folder.devices + device))
                    } else {
                        cell
                    }
                }
                current.copy(home = current.home.copy(cells = updated))
                    .withSnackbar(nextSnackbar("已把「${device.displayName}」放进文件夹", SnackbarKind.Success))
            }
        }

        override fun moveDeviceToRoot(deviceId: String, toIndex: Int?) {
            update { current ->
                val folder = current.home.cells.filterIsInstance<HomeCell.Folder>()
                    .firstOrNull { cell -> cell.folder.devices.any { it.id == deviceId } }
                val device = folder?.folder?.devices?.firstOrNull { it.id == deviceId }
                    ?: current.home.cells.filterIsInstance<HomeCell.DeviceCell>()
                        .firstOrNull { it.device.id == deviceId }?.device
                    ?: return@update current
                val cells = current.home.cells.mapNotNull { cell ->
                    when (cell) {
                        is HomeCell.Folder -> HomeCell.Folder(
                            cell.folder.copy(devices = cell.folder.devices.filterNot { it.id == deviceId }),
                        )

                        is HomeCell.DeviceCell -> if (cell.device.id == deviceId) null else cell
                    }
                }.toMutableList()
                val index = toIndex?.coerceIn(0, cells.size) ?: cells.size
                cells.add(index, HomeCell.DeviceCell(device))
                current.copy(home = current.home.copy(cells = cells))
                    .withSnackbar(nextSnackbar("已移出到首页", SnackbarKind.Neutral))
            }
        }

        override fun moveFolderDevice(folderId: String, deviceId: String, toIndex: Int) {
            update { current ->
                val cells = current.home.cells.map { cell ->
                    if (cell is HomeCell.Folder && cell.folder.id == folderId) {
                        val devices = cell.folder.devices.toMutableList()
                        val from = devices.indexOfFirst { it.id == deviceId }
                        if (from >= 0) {
                            val moved = devices.removeAt(from)
                            devices.add(toIndex.coerceIn(0, devices.size), moved)
                        }
                        HomeCell.Folder(cell.folder.copy(devices = devices))
                    } else {
                        cell
                    }
                }
                current.copy(home = current.home.copy(cells = cells))
            }
        }

        // ---- 文件夹编辑 ----
        override fun requestCreateFolder() {
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        folder = FolderDraft(mode = FolderDraftMode.Create, name = "", glyph = FolderGlyph.Heart),
                    ),
                )
            }
        }

        override fun requestEditFolder(folderId: String) {
            val folder = findFolder(state, folderId) ?: return
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        folder = FolderDraft(
                            mode = FolderDraftMode.Edit,
                            folderId = folder.id,
                            name = folder.name,
                            glyph = folder.glyph,
                        ),
                    ),
                )
            }
        }

        override fun updateFolderDraftName(name: String) {
            update { current ->
                val draft = current.dialogs.folder ?: return@update current
                current.copy(dialogs = current.dialogs.copy(folder = draft.copy(name = name, error = null)))
            }
        }

        override fun updateFolderDraftGlyph(glyph: FolderGlyph) {
            update { current ->
                val draft = current.dialogs.folder ?: return@update current
                current.copy(dialogs = current.dialogs.copy(folder = draft.copy(glyph = glyph)))
            }
        }

        override fun confirmFolderDraft() {
            val draft = state.dialogs.folder ?: return
            val name = draft.name.trim()
            if (name.isEmpty()) {
                update {
                    it.copy(
                        dialogs = it.dialogs.copy(folder = draft.copy(error = "文件夹名称不能为空")),
                    )
                }
                return
            }
            update { current ->
                val cells = current.home.cells
                val duplicate = cells.filterIsInstance<HomeCell.Folder>()
                    .any { it.folder.name == name && it.folder.id != draft.folderId }
                if (duplicate) {
                    current.copy(
                        dialogs = current.dialogs.copy(folder = draft.copy(error = "已有同名文件夹")),
                    )
                } else {
                    val newCells = when (draft.mode) {
                        FolderDraftMode.Create -> cells + HomeCell.Folder(
                            DeviceFolder(
                                id = "folder-${System.currentTimeMillis()}",
                                name = name,
                                glyph = draft.glyph,
                            ),
                        )

                        FolderDraftMode.Edit -> cells.map { cell ->
                            if (cell is HomeCell.Folder && cell.folder.id == draft.folderId) {
                                HomeCell.Folder(cell.folder.copy(name = name, glyph = draft.glyph))
                            } else {
                                cell
                            }
                        }
                    }
                    current.copy(
                        home = current.home.copy(cells = newCells),
                        dialogs = current.dialogs.copy(folder = null),
                    ).withSnackbar(
                        nextSnackbar(
                            if (draft.mode == FolderDraftMode.Create) "文件夹已创建" else "文件夹已更新",
                            SnackbarKind.Success,
                        ),
                    )
                }
            }
        }

        override fun dismissFolderDraft() {
            update { it.copy(dialogs = it.dialogs.copy(folder = null)) }
        }

        // ---- 设备备注 ----
        override fun requestEditDeviceNote(deviceId: String) {
            val device = findDevice(state, deviceId) ?: return
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        deviceNote = DeviceNoteDraft(
                            deviceId = device.id,
                            originalName = device.originalName,
                            note = device.note.orEmpty(),
                            kind = device.kind,
                        ),
                    ),
                )
            }
        }

        override fun updateDeviceNoteDraft(note: String) {
            update { current ->
                val draft = current.dialogs.deviceNote ?: return@update current
                current.copy(dialogs = current.dialogs.copy(deviceNote = draft.copy(note = note, error = null)))
            }
        }

        override fun confirmDeviceNote() {
            val draft = state.dialogs.deviceNote ?: return
            update { current ->
                val trimmed = draft.note.trim().takeIf { it.isNotEmpty() }
                current.copy(
                    home = current.home.copy(cells = updateDevice(current.home.cells, draft.deviceId) { device ->
                        device.copy(note = trimmed)
                    }),
                    dialogs = current.dialogs.copy(deviceNote = null),
                ).withSnackbar(nextSnackbar("备注已保存", SnackbarKind.Success))
            }
        }

        override fun dismissDeviceNote() {
            update { it.copy(dialogs = it.dialogs.copy(deviceNote = null)) }
        }

        override fun requestRemoveDeviceFromHome(deviceId: String) {
            val device = findDevice(state, deviceId) ?: return
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        confirm = ConfirmDraft(
                            title = "移出首页",
                            message = "「${device.displayName}」会从首页移除，历史记录保留。",
                            confirmLabel = "移出",
                            action = ConfirmAction.RemoveDeviceFromHome(deviceId),
                        ),
                    ),
                )
            }
        }

        override fun requestDeleteFolder(folderId: String) {
            val folder = findFolder(state, folderId) ?: return
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        confirm = ConfirmDraft(
                            title = "删除文件夹",
                            message = "「${folder.name}」会被删除，里面的 ${folder.deviceCount} 台设备回到首页。",
                            confirmLabel = "删除",
                            action = ConfirmAction.DeleteFolder(folderId),
                        ),
                    ),
                )
            }
        }

        override fun confirmDialog() {
            val draft = state.dialogs.confirm ?: return
            update { current ->
                val next = when (val action = draft.action) {
                    is ConfirmAction.DeleteFolder -> {
                        val folder = findFolder(current, action.folderId)
                        val cells = current.home.cells.flatMap { cell ->
                            when {
                                cell is HomeCell.Folder && cell.folder.id == action.folderId ->
                                    cell.folder.devices.map { HomeCell.DeviceCell(it) }

                                else -> listOf(cell)
                            }
                        }
                        current.copy(
                            home = current.home.copy(cells = cells),
                            route = if (current.route is PangGuaiRoute.Folder) PangGuaiRoute.Root else current.route,
                        ).withSnackbar(
                            nextSnackbar("文件夹「${folder?.name ?: ""}」已删除，设备已回到首页", SnackbarKind.Neutral),
                        )
                    }

                    is ConfirmAction.RemoveDeviceFromHome -> current.copy(
                        home = current.home.copy(
                            cells = current.home.cells.filterNot { it.id == "device:${action.deviceId}" },
                        ),
                    ).withSnackbar(nextSnackbar("已移出首页", SnackbarKind.Neutral))

                    is ConfirmAction.DeleteHistoryEntry -> current.copy(
                        history = current.history.copy(
                            entries = current.history.entries.filterNot { it.device.id == action.deviceId },
                        ),
                    ).withSnackbar(nextSnackbar("已从历史删除", SnackbarKind.Neutral))

                    is ConfirmAction.UnbindAccount -> current.copy(
                        profile = current.profile.copy(
                            account = current.profile.account.copy(
                                nickname = "未登录",
                                maskedPhone = "",
                                binding = AccountBinding.Unbound,
                            ),
                            sync = SyncStatus(state = SyncState.Idle, message = "已退出登录"),
                        ),
                    ).withSnackbar(nextSnackbar("已退出登录", SnackbarKind.Neutral))
                }
                next.copy(dialogs = next.dialogs.copy(confirm = null))
            }
        }

        override fun dismissConfirm() {
            update { it.copy(dialogs = it.dialogs.copy(confirm = null)) }
        }

        // ---- 历史 ----
        override fun refreshHistory() {
            update { it.copy(history = it.history.copy(loading = true, error = null)) }
            scope.launch {
                delay(450)
                update {
                    it.copy(
                        history = it.history.copy(loading = false),
                    ).withSnackbar(nextSnackbar("历史已刷新", SnackbarKind.Neutral))
                }
            }
        }

        override fun requestAddHistoryToHome(deviceId: String) {
            if (state.home.containsDevice(deviceId)) {
                update { it.withSnackbar(nextSnackbar("该设备已在首页", SnackbarKind.Neutral)) }
                return
            }
            val entry = state.history.entries.firstOrNull { it.device.id == deviceId } ?: return
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        addDevice = AddDeviceDraft(
                            device = entry.device,
                            note = entry.device.note.orEmpty(),
                            folders = it.home.folders.map { folder ->
                                FolderChoice(folder.id, folder.name, folder.glyph, folder.deviceCount)
                            },
                        ),
                    ),
                )
            }
        }

        override fun requestDeleteHistoryEntry(deviceId: String) {
            val entry = state.history.entries.firstOrNull { it.device.id == deviceId } ?: return
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        confirm = ConfirmDraft(
                            title = "删除历史记录",
                            message = "只会移除「${entry.device.displayName}」的历史条目，不影响首页设备。",
                            confirmLabel = "删除",
                            action = ConfirmAction.DeleteHistoryEntry(deviceId),
                        ),
                    ),
                )
            }
        }

        // ---- 添加到首页 ----
        override fun updateAddDeviceNote(note: String) {
            update { current ->
                val draft = current.dialogs.addDevice ?: return@update current
                current.copy(dialogs = current.dialogs.copy(addDevice = draft.copy(note = note, error = null)))
            }
        }

        override fun selectAddDestination(destination: AddDestination) {
            update { current ->
                val draft = current.dialogs.addDevice ?: return@update current
                current.copy(dialogs = current.dialogs.copy(addDevice = draft.copy(destination = destination)))
            }
        }

        override fun confirmAddDevice() {
            val draft = state.dialogs.addDevice ?: return
            // 幂等：同一设备已在首页（根或文件夹）时不再添加，只关闭弹窗并给出提示。
            if (state.home.containsDevice(draft.device.id)) {
                update { current ->
                    current.copy(dialogs = current.dialogs.copy(addDevice = null))
                        .withSnackbar(nextSnackbar("该设备已在首页", SnackbarKind.Neutral))
                }
                return
            }
            update { current ->
                val note = draft.note.trim().takeIf { it.isNotEmpty() }
                val device = draft.device.copy(note = note)
                val cells = current.home.cells.toMutableList()
                when (val destination = draft.destination) {
                    AddDestination.HomeRoot -> cells.add(HomeCell.DeviceCell(device))
                    is AddDestination.Folder -> {
                        val index = cells.indexOfFirst {
                            it is HomeCell.Folder && it.folder.id == destination.folderId
                        }
                        if (index >= 0) {
                            val folderCell = cells[index] as HomeCell.Folder
                            cells[index] = HomeCell.Folder(
                                folderCell.folder.copy(devices = folderCell.folder.devices + device),
                            )
                        } else {
                            cells.add(HomeCell.DeviceCell(device))
                        }
                    }
                }
                val history = current.history.copy(
                    entries = current.history.entries.map {
                        if (it.device.id == device.id) it.copy(device = device, onHome = true) else it
                    },
                )
                current.copy(
                    home = current.home.copy(cells = cells),
                    history = history,
                    dialogs = current.dialogs.copy(addDevice = null),
                    // 回写调用页的“已添加”，避免右上角按钮仍显示“添加”。
                    call = current.call?.let { call ->
                        if (call.device.id == device.id) call.copy(addedToHome = true) else call
                    },
                ).withSnackbar(nextSnackbar("已添加到首页", SnackbarKind.Success))
            }
        }

        override fun dismissAddDevice() {
            update { it.copy(dialogs = it.dialogs.copy(addDevice = null)) }
        }

        // ---- 扫码 ----
        override fun requestScanPermission() {
            update {
                it.copy(
                    scan = it.scan.copy(
                        phase = ScanPhase.Scanning,
                        hint = "已获得相机权限，对准设备二维码",
                        error = null,
                    ),
                )
            }
        }

        override fun startScan() {
            update { it.copy(scan = it.scan.copy(phase = ScanPhase.Scanning, recognition = null, error = null)) }
        }

        override fun toggleTorch() {
            update {
                it.copy(
                    scan = it.scan.copy(
                        torchOn = !it.scan.torchOn,
                        torchAvailable = if (!it.scan.torchAvailable) false else true,
                    ),
                )
            }
        }

        override fun pickScanImage(sourceLabel: String) {
            update { it.copy(scan = it.scan.copy(phase = ScanPhase.Analyzing, albumBusy = true)) }
            scope.launch {
                delay(700)
                val recognition = ScanRecognition(
                    deviceId = "dev-0502",
                    kind = DeviceKind.Water,
                    originalName = "饮水机 2F-A",
                    code = "PG-WATER-2FA-0502",
                    locationLabel = "2 号楼 2F 走廊",
                )
                update {
                    it.copy(
                        scan = it.scan.copy(
                            phase = ScanPhase.Found,
                            albumBusy = false,
                            recognition = recognition,
                            hint = "识别到「${recognition.originalName}」",
                        ),
                    )
                }
            }
        }

        override fun retryScan() {
            update {
                it.copy(
                    scan = it.scan.copy(
                        phase = ScanPhase.Scanning,
                        recognition = null,
                        error = null,
                        albumBusy = false,
                        hint = null,
                    ),
                )
            }
        }

        override fun reportCameraUnavailable(reason: String) {
            update {
                it.copy(
                    scan = it.scan.copy(
                        phase = ScanPhase.Error,
                        cameraUnavailableReason = reason,
                        error = UiMessage("相机不可用，可先用相册选图"),
                    ),
                )
            }
        }

        override fun confirmScanResult() {
            val recognition = state.scan.recognition ?: return
            val existing = findDevice(state, recognition.deviceId)
            if (existing != null) {
                actions.openCall(existing.id)
                return
            }
            val device = Device(
                id = recognition.deviceId,
                kind = recognition.kind,
                originalName = recognition.originalName,
                locationLabel = recognition.locationLabel,
                status = DeviceStatus(DeviceRunState.Idle),
            )
            update {
                it.copy(
                    home = it.home.copy(cells = it.home.cells + HomeCell.DeviceCell(device)),
                    route = PangGuaiRoute.Call(device.id),
                    call = buildCallSession(device),
                    history = recordHistory(it.history, device),
                )
            }
        }

        // ---- 调用页 ----
        override fun refreshCall() {
            val deviceId = (state.route as? PangGuaiRoute.Call)?.deviceId ?: return
            val device = findDevice(state, deviceId) ?: return
            update { it.copy(call = buildCallSession(device).copy(refreshing = true)) }
            scope.launch {
                delay(500)
                update { it.copy(call = it.call?.copy(refreshing = false, phase = CallPhase.Ready)) }
            }
        }

        override fun selectCallAction(actionId: String) {
            update { current ->
                val call = current.call ?: return@update current
                current.copy(call = call.copy(selectedActionId = actionId))
            }
        }

        override fun startCall() {
            val call = state.call ?: return
            if (state.profile.account.binding != AccountBinding.Bound) {
                update {
                    it.withSnackbar(nextSnackbar("请先登录胖乖账号", SnackbarKind.Warning))
                }
                return
            }
            if (!state.profile.upstream.configured) {
                update {
                    it.withSnackbar(nextSnackbar("当前构建未配置上游访问", SnackbarKind.Warning))
                }
                return
            }
            update { current ->
                val payment = PaymentHandoff(
                    stage = PaymentStage.AwaitingConfirmation,
                    detail = "演示模式：未真正调用上游，等待服务端确认",
                )
                current.copy(
                    call = call.copy(
                        phase = CallPhase.Running,
                        payment = payment,
                        remainingSeconds = 30 * 60,
                        progress = 0.02f,
                        device = call.device.copy(
                            status = DeviceStatus(DeviceRunState.InUse, remainingSeconds = 30 * 60, progress = 0.02f),
                        ),
                    ),
                ).withSnackbar(nextSnackbar("已提交（等待服务端确认）", SnackbarKind.Neutral))
            }
        }

        override fun retryPayment() {
            update { current ->
                val call = current.call ?: return@update current
                current.copy(
                    call = call.copy(payment = call.payment?.copy(stage = PaymentStage.AwaitingConfirmation)),
                )
            }
        }

        override fun requestAddDeviceToHome() {
            val call = state.call ?: return
            if (state.home.containsDevice(call.device.id)) {
                update { it.withSnackbar(nextSnackbar("该设备已在首页", SnackbarKind.Neutral)) }
                return
            }
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        addDevice = AddDeviceDraft(
                            device = call.device,
                            note = call.device.note.orEmpty(),
                            destination = AddDestination.HomeRoot,
                            folders = it.home.folders.map { folder ->
                                FolderChoice(folder.id, folder.name, folder.glyph, folder.deviceCount)
                            },
                        ),
                    ),
                )
            }
        }

        override fun acknowledgePayment() {
            update { current ->
                val call = current.call ?: return@update current
                val payment = call.payment ?: return@update current
                if (payment.stage == PaymentStage.AwaitingConfirmation) {
                    current.copy(
                        call = call.copy(
                            payment = payment.copy(
                                stage = PaymentStage.Unknown,
                                detail = "演示模式：刷新后仍未拿到服务端确认，请到订单页核对",
                                canRetry = true,
                            ),
                        ),
                    ).withSnackbar(nextSnackbar("暂时无法确认支付结果", SnackbarKind.Warning))
                } else {
                    current
                }
            }
        }

        // ---- 订单 ----
        override fun refreshOrders() {
            update { it.copy(orders = it.orders.copy(refreshing = true, error = null)) }
            scope.launch {
                delay(600)
                update {
                    it.copy(
                        orders = it.orders.copy(refreshing = false, offline = false, loading = false),
                    ).withSnackbar(nextSnackbar("订单已刷新", SnackbarKind.Neutral))
                }
            }
        }

        override fun loadMoreOrders() {
            update { it.copy(orders = it.orders.copy(refreshing = true)) }
            scope.launch {
                delay(500)
                update { current ->
                    val extra = demoOrdersPage2()
                    current.copy(
                        orders = current.orders.copy(
                            refreshing = false,
                            items = current.orders.items + extra,
                            canLoadMore = false,
                        ),
                    )
                }
            }
        }

        // ---- 我的 / 设置 ----
        override fun setThemeMode(mode: ThemeMode) {
            update { current ->
                current.copy(
                    themeMode = mode,
                    dark = when (mode) {
                        ThemeMode.Dark -> true
                        ThemeMode.Light -> false
                        ThemeMode.System -> current.dark
                    },
                    profile = current.profile.copy(
                        appearance = current.profile.appearance.copy(themeMode = mode),
                    ),
                )
            }
        }

        override fun setReduceMotion(enabled: Boolean) {
            update { current ->
                current.copy(
                    reduceMotion = enabled,
                    profile = current.profile.copy(
                        appearance = current.profile.appearance.copy(reduceMotion = enabled),
                    ),
                )
            }
        }

        override fun syncNow() {
            if (state.profile.account.binding != AccountBinding.Bound) {
                update {
                    it.copy(
                        profile = it.profile.copy(
                            sync = it.profile.sync.copy(
                                state = SyncState.Error,
                                message = "请先登录胖乖账号，登录后社区同步自动进行",
                            ),
                        ),
                        snackbar = nextSnackbar("请先登录胖乖账号", SnackbarKind.Warning),
                    )
                }
                return
            }
            update {
                it.copy(
                    home = it.home.copy(syncing = true),
                    profile = it.profile.copy(sync = it.profile.sync.copy(state = SyncState.Syncing)),
                )
            }
            scope.launch {
                delay(900)
                update {
                    it.copy(
                        home = it.home.copy(syncing = false),
                        profile = it.profile.copy(
                            sync = SyncStatus(
                                state = SyncState.Synced,
                                lastSyncedLabel = "刚刚",
                                pendingCount = 0,
                            ),
                        ),
                    ).withSnackbar(nextSnackbar("同步完成", SnackbarKind.Success))
                }
            }
        }

        override fun requestUnbindAccount() {
            update {
                it.copy(
                    dialogs = it.dialogs.copy(
                        confirm = ConfirmDraft(
                            title = "退出登录",
                            message = "退出后会清除本地会话并停止同步；首页、历史与订单仍保留在本地。",
                            confirmLabel = "退出",
                            action = ConfirmAction.UnbindAccount(it.profile.account.nickname),
                        ),
                    ),
                )
            }
        }

        override fun checkForUpdate() {
            update { it.withSnackbar(nextSnackbar("已是最新版本（演示）", SnackbarKind.Neutral)) }
        }

        override fun signOut() {
            actions.requestUnbindAccount()
        }

        // ---- 登录：手机号 + 短信验证码（user/smsCode → user/reg） ----
        override fun updateLoginPhone(phone: String) {
            update {
                it.copy(
                    login = it.login.copy(
                        phone = phone.filter { ch -> ch.isDigit() }.take(11),
                        error = null,
                    ),
                )
            }
        }

        override fun updateLoginCode(code: String) {
            update {
                it.copy(
                    login = it.login.copy(
                        code = code.filter { ch -> ch.isDigit() }.take(LoginState.CODE_MAX_LENGTH),
                        error = null,
                    ),
                )
            }
        }

        override fun requestLoginCode() {
            val login = state.login
            val blockedReason = login.blockedReason
            if (blockedReason != null) {
                update { it.copy(login = it.login.copy(error = blockedReason, hint = null)) }
                return
            }
            if (!login.phoneValid) {
                update { it.copy(login = it.login.copy(error = "请输入正确的 11 位手机号", hint = null)) }
                return
            }
            if (login.sendingCode || login.resendCooldownSeconds > 0) return

            update { it.copy(login = it.login.copy(sendingCode = true, error = null, hint = null)) }
            scope.launch {
                delay(600)
                update {
                    it.copy(
                        login = it.login.copy(
                            sendingCode = false,
                            resendCooldownSeconds = 60,
                            hint = "验证码已发送（演示环境：输入任意 6 位数字即可）",
                            requiresCaptcha = false,
                        ),
                    )
                }
            }
        }

        override fun submitLogin() {
            val login = state.login
            val blockedReason = login.blockedReason
            if (blockedReason != null) {
                update { it.copy(login = it.login.copy(error = blockedReason)) }
                return
            }
            if (!login.phoneValid) {
                update { it.copy(login = it.login.copy(error = "请输入正确的 11 位手机号")) }
                return
            }
            if (!login.codeValid) {
                update { it.copy(login = it.login.copy(error = "请输入收到的短信验证码")) }
                return
            }
            update { it.copy(login = it.login.copy(submitting = true, error = null)) }
            scope.launch {
                delay(700)
                update {
                    it.copy(
                        route = PangGuaiRoute.Root,
                        // 提交成功后清空验证码草稿，验证码不在状态里多留一帧。
                        login = LoginState(),
                        profile = it.profile.copy(
                            account = AccountInfo(
                                nickname = "演示账号",
                                maskedPhone = maskPhone(login.phone),
                                avatarInitial = "演",
                                binding = AccountBinding.Bound,
                            ),
                            sync = SyncStatus(state = SyncState.Synced, lastSyncedLabel = "刚刚"),
                        ),
                    ).withSnackbar(nextSnackbar("已登录胖乖账号", SnackbarKind.Success))
                }
            }
        }

        // ---- 全局 ----
        override fun dismissSnackbar() {
            update { it.copy(snackbar = null) }
        }

        override fun onSnackbarAction() {
            update { it.copy(snackbar = null) }
        }
    }

    private fun update(transform: (PangGuaiUiState) -> PangGuaiUiState) {
        state = transform(state)
    }

    private fun nextSnackbar(text: String, kind: SnackbarKind): SnackbarMessage {
        snackbarSeq += 1
        return SnackbarMessage(id = snackbarSeq, text = text, kind = kind)
    }

    private fun PangGuaiUiState.withSnackbar(message: SnackbarMessage): PangGuaiUiState = copy(snackbar = message)
}

/** 在组合里创建演示控制器；状态随交互真实变化。 */
@Composable
fun rememberPangGuaiDemo(initial: PangGuaiUiState = demoInitialState()): PangGuaiDemo {
    val scope = rememberCoroutineScope()
    return remember { PangGuaiDemo(scope = scope, initial = initial) }
}

// ---------------------------------------------------------------------------------------------
// 演示数据
// ---------------------------------------------------------------------------------------------

private fun maskPhone(raw: String): String = when {
    raw.length >= 11 -> raw.take(3) + "****" + raw.takeLast(4)
    raw.length >= 5 -> raw.take(1) + "****" + raw.takeLast(1)
    else -> raw
}

private fun findFolder(state: PangGuaiUiState, folderId: String): DeviceFolder? = state.home.cells
    .filterIsInstance<HomeCell.Folder>()
    .firstOrNull { it.folder.id == folderId }
    ?.folder

private fun findDevice(state: PangGuaiUiState, deviceId: String): Device? {
    state.home.cells.forEach { cell ->
        when (cell) {
            is HomeCell.DeviceCell -> if (cell.device.id == deviceId) return cell.device
            is HomeCell.Folder -> cell.folder.devices.firstOrNull { it.id == deviceId }?.let { return it }
        }
    }
    return state.history.entries.firstOrNull { it.device.id == deviceId }?.device
}

private fun updateDevice(
    cells: List<HomeCell>,
    deviceId: String,
    transform: (Device) -> Device,
): List<HomeCell> = cells.map { cell ->
    when (cell) {
        is HomeCell.DeviceCell ->
            if (cell.device.id == deviceId) HomeCell.DeviceCell(transform(cell.device)) else cell

        is HomeCell.Folder -> HomeCell.Folder(
            cell.folder.copy(
                devices = cell.folder.devices.map { if (it.id == deviceId) transform(it) else it },
            ),
        )
    }
}

private fun recordHistory(history: HistoryState, device: Device): HistoryState {
    val existing = history.entries.firstOrNull { it.device.id == device.id }
    val entry = HistoryEntry(
        device = device,
        lastUsedLabel = "刚刚",
        usedCount = (existing?.usedCount ?: 0) + 1,
        // 只有真的在首页（根或文件夹）里才算“已在首页”，不凭调用就假定。
        onHome = history.entries.firstOrNull { it.device.id == device.id }?.onHome == true,
    )
    val rest = history.entries.filterNot { it.device.id == device.id }
    return history.copy(entries = listOf(entry) + rest)
}

private fun buildCallSession(device: Device): CallSession {
    val actions = when (device.kind) {
        DeviceKind.WasherDryer -> listOf(
            CallAction(
                id = "wash-quick",
                label = "快洗",
                priceLabel = "¥3.00",
                durationLabel = "20 分钟",
                enabled = device.status.canStart,
            ),
            CallAction(
                id = "wash-standard",
                label = "标准洗",
                priceLabel = "¥4.00",
                durationLabel = "35 分钟",
                enabled = device.status.canStart,
                primary = true,
            ),
            CallAction(
                id = "wash-dry",
                label = "洗烘",
                priceLabel = "¥7.00",
                durationLabel = "60 分钟",
                enabled = false,
                disabledReason = "该模式需设备空闲且余额充足",
            ),
        )

        DeviceKind.Water -> listOf(
            CallAction(
                id = "water-cup",
                label = "常温一杯",
                priceLabel = "¥0.30",
                durationLabel = "即时出水",
                enabled = device.status.canStart,
            ),
            CallAction(
                id = "water-boil",
                label = "开水 500ml",
                priceLabel = "¥0.60",
                durationLabel = "即时出水",
                enabled = device.status.canStart,
                primary = true,
            ),
        )

        DeviceKind.Shower -> listOf(
            CallAction(
                id = "shower-10",
                label = "淋浴 10 分钟",
                priceLabel = "¥2.00",
                durationLabel = "10 分钟",
                enabled = device.status.canStart,
                primary = true,
            ),
            CallAction(
                id = "shower-20",
                label = "淋浴 20 分钟",
                priceLabel = "¥3.50",
                durationLabel = "20 分钟",
                enabled = device.status.canStart,
            ),
        )

        DeviceKind.HairDryer -> listOf(
            CallAction(
                id = "dry-5",
                label = "吹风 5 分钟",
                priceLabel = "¥1.00",
                durationLabel = "5 分钟",
                enabled = device.status.canStart,
                primary = true,
            ),
            CallAction(
                id = "dry-10",
                label = "吹风 10 分钟",
                priceLabel = "¥1.80",
                durationLabel = "10 分钟",
                enabled = device.status.canStart,
            ),
        )
    }
    val capabilities = when (device.kind) {
        DeviceKind.WasherDryer -> listOf("冷水洗", "30℃ 温水", "60℃ 烘干", "扫码启动")
        DeviceKind.Water -> listOf("常温", "开水", "500ml 定量", "扫码出水")
        DeviceKind.Shower -> listOf("恒温 40℃", "10/20 分钟", "扫码启动")
        DeviceKind.HairDryer -> listOf("冷风", "热风", "5/10 分钟", "扫码启动")
    }
    return CallSession(
        device = device,
        phase = if (device.status.state == DeviceRunState.Fault) CallPhase.Error else CallPhase.Ready,
        capabilities = capabilities,
        projectLabel = when (device.kind) {
            DeviceKind.WasherDryer -> "标准洗（含脱水）"
            DeviceKind.Water -> "开水 500ml"
            DeviceKind.Shower -> "淋浴 10 分钟"
            DeviceKind.HairDryer -> "吹风 5 分钟"
        },
        priceLabel = when (device.kind) {
            DeviceKind.WasherDryer -> "¥4.00"
            DeviceKind.Water -> "¥0.60"
            DeviceKind.Shower -> "¥2.00"
            DeviceKind.HairDryer -> "¥1.00"
        },
        durationLabel = when (device.kind) {
            DeviceKind.WasherDryer -> "35 分钟"
            DeviceKind.Water -> "即时出水"
            DeviceKind.Shower -> "10 分钟"
            DeviceKind.HairDryer -> "5 分钟"
        },
        remainingSeconds = device.status.remainingSeconds,
        progress = device.status.progress,
        actions = actions,
        selectedActionId = actions.firstOrNull { it.enabled }?.id,
        error = if (device.status.state == DeviceRunState.Fault) {
            UiMessage("上游返回设备故障，暂不可调用", retryLabel = "重试")
        } else {
            null
        },
    )
}

/** 首页/历史的演示设备。状态覆盖空闲、使用中、已预约、离线、故障、未知。 */
private fun demoDevices(): List<Device> = listOf(
    Device(
        id = "dev-0101",
        kind = DeviceKind.WasherDryer,
        originalName = "洗烘一体机 3F-01",
        note = "三楼靠窗",
        status = DeviceStatus(DeviceRunState.Idle, updatedLabel = "刚刚更新"),
        locationLabel = "3 号楼 3F 洗衣房",
    ),
    Device(
        id = "dev-0102",
        kind = DeviceKind.WasherDryer,
        originalName = "洗烘一体机 3F-02",
        status = DeviceStatus(DeviceRunState.InUse, remainingSeconds = 12 * 60, progress = 0.42f, updatedLabel = "1 分钟前"),
        locationLabel = "3 号楼 3F 洗衣房",
    ),
    Device(
        id = "dev-0103",
        kind = DeviceKind.WasherDryer,
        originalName = "洗烘一体机 3F-03",
        note = "大件专用",
        status = DeviceStatus(DeviceRunState.Reserved, remainingSeconds = 8 * 60, updatedLabel = "3 分钟前"),
        locationLabel = "3 号楼 3F 洗衣房",
    ),
    Device(
        id = "dev-0201",
        kind = DeviceKind.Water,
        originalName = "直饮水机 2F-A",
        status = DeviceStatus(DeviceRunState.Idle, updatedLabel = "刚刚更新"),
        locationLabel = "2 号楼 2F 走廊",
    ),
    Device(
        id = "dev-0202",
        kind = DeviceKind.Water,
        originalName = "直饮水机 2F-B",
        note = "冰水",
        status = DeviceStatus(DeviceRunState.Offline, updatedLabel = "20 分钟前"),
        locationLabel = "2 号楼 2F 走廊",
        online = false,
    ),
    Device(
        id = "dev-0301",
        kind = DeviceKind.Shower,
        originalName = "淋浴间 1F-西",
        status = DeviceStatus(DeviceRunState.InUse, remainingSeconds = 6 * 60, progress = 0.6f),
        locationLabel = "1 号楼 1F 浴室",
    ),
    Device(
        id = "dev-0302",
        kind = DeviceKind.Shower,
        originalName = "淋浴间 1F-东",
        status = DeviceStatus(DeviceRunState.Fault, updatedLabel = "维护中"),
        locationLabel = "1 号楼 1F 浴室",
    ),
    Device(
        id = "dev-0401",
        kind = DeviceKind.HairDryer,
        originalName = "吹风机 3F-01",
        note = "靠镜子那台",
        status = DeviceStatus(DeviceRunState.Idle),
        locationLabel = "3 号楼 3F 洗漱区",
    ),
    Device(
        id = "dev-0402",
        kind = DeviceKind.HairDryer,
        originalName = "吹风机 3F-02",
        status = DeviceStatus(DeviceRunState.Unknown, updatedLabel = "状态未知"),
        locationLabel = "3 号楼 3F 洗漱区",
    ),
)

private fun demoHomeCells(): List<HomeCell> {
    val devices = demoDevices()
    val washFolder = DeviceFolder(
        id = "folder-wash",
        name = "三楼洗衣房",
        glyph = FolderGlyph.Heart,
        devices = devices.filter { it.id in setOf("dev-0102", "dev-0103") },
    )
    val waterFolder = DeviceFolder(
        id = "folder-water",
        name = "水吧",
        glyph = FolderGlyph.Water,
        devices = devices.filter { it.id == "dev-0201" },
    )
    return listOf(
        HomeCell.Folder(washFolder),
        HomeCell.DeviceCell(devices.first { it.id == "dev-0101" }),
        HomeCell.Folder(waterFolder),
        HomeCell.DeviceCell(devices.first { it.id == "dev-0202" }),
        HomeCell.DeviceCell(devices.first { it.id == "dev-0301" }),
        HomeCell.DeviceCell(devices.first { it.id == "dev-0302" }),
        HomeCell.DeviceCell(devices.first { it.id == "dev-0401" }),
        HomeCell.DeviceCell(devices.first { it.id == "dev-0402" }),
    )
}

private fun demoHistory(): HistoryState {
    val devices = demoDevices()
    return HistoryState(
        entries = listOf(
            HistoryEntry(devices.first { it.id == "dev-0102" }, lastUsedLabel = "今天 09:12", usedCount = 6, onHome = true),
            HistoryEntry(devices.first { it.id == "dev-0301" }, lastUsedLabel = "昨天 20:04", usedCount = 3, onHome = true),
            HistoryEntry(devices.first { it.id == "dev-0201" }, lastUsedLabel = "12 月 17 日", usedCount = 11, onHome = true),
            HistoryEntry(devices.first { it.id == "dev-0401" }, lastUsedLabel = "12 月 15 日", usedCount = 2, onHome = true),
            HistoryEntry(
                Device(
                    id = "dev-0501",
                    kind = DeviceKind.WasherDryer,
                    originalName = "洗烘一体机 5F-07",
                    status = DeviceStatus(DeviceRunState.Idle),
                    locationLabel = "5 号楼 5F 洗衣房",
                ),
                lastUsedLabel = "12 月 12 日",
                usedCount = 1,
                onHome = false,
            ),
        ),
    )
}

private fun demoOrderItems(): List<OrderItem> = listOf(
    OrderItem(
        id = "order-0007",
        deviceName = "洗烘一体机 3F-02",
        kind = DeviceKind.WasherDryer,
        startedLabel = "今天 09:12",
        durationLabel = "35 分钟",
        amountYuan = "4.00",
        status = OrderStatus.Success,
        paymentLabel = "支付宝 · 免密",
        orderNo = "PG202612200912",
    ),
    OrderItem(
        id = "order-0006",
        deviceName = "直饮水机 2F-A",
        kind = DeviceKind.Water,
        startedLabel = "昨天 20:04",
        durationLabel = "500ml",
        amountYuan = "0.60",
        status = OrderStatus.Processing,
        paymentLabel = "支付宝",
        orderNo = "PG202612192004",
    ),
    OrderItem(
        id = "order-0005",
        deviceName = "淋浴间 1F-西",
        kind = DeviceKind.Shower,
        startedLabel = "昨天 19:31",
        durationLabel = "10 分钟",
        amountYuan = "2.00",
        status = OrderStatus.Pending,
        paymentLabel = "待服务端确认",
        orderNo = "PG202612191931",
    ),
    OrderItem(
        id = "order-0004",
        deviceName = "吹风机 3F-01",
        kind = DeviceKind.HairDryer,
        startedLabel = "12 月 17 日 08:20",
        durationLabel = "5 分钟",
        amountYuan = "1.00",
        status = OrderStatus.Failed,
        paymentLabel = "支付宝",
        failureReason = "上游返回余额不足，未扣款",
        orderNo = "PG202612170820",
    ),
    OrderItem(
        id = "order-0003",
        deviceName = "洗烘一体机 5F-07",
        kind = DeviceKind.WasherDryer,
        startedLabel = "12 月 12 日 21:02",
        durationLabel = "35 分钟",
        amountYuan = "4.00",
        status = OrderStatus.Unknown,
        paymentLabel = "结果未确认",
        orderNo = "PG202612122102",
    ),
)

private fun demoOrdersPage2(): List<OrderItem> = listOf(
    OrderItem(
        id = "order-0002",
        deviceName = "洗烘一体机 3F-01",
        kind = DeviceKind.WasherDryer,
        startedLabel = "12 月 10 日 19:40",
        durationLabel = "35 分钟",
        amountYuan = "4.00",
        status = OrderStatus.Success,
        paymentLabel = "支付宝 · 免密",
        orderNo = "PG202612101940",
    ),
    OrderItem(
        id = "order-0001",
        deviceName = "直饮水机 2F-A",
        kind = DeviceKind.Water,
        startedLabel = "12 月 8 日 07:55",
        durationLabel = "500ml",
        amountYuan = "0.60",
        status = OrderStatus.Success,
        paymentLabel = "支付宝",
        orderNo = "PG202612080755",
    ),
)

/** 本月全部订单（首屏 + 后续页）。汇总、列表与测试都从这一处派生，避免两份数字漂移。 */
fun demoAllOrders(): List<OrderItem> = demoOrderItems() + demoOrdersPage2()

/**
 * 由订单集合聚合本月统计。
 * 金额以“分”为单位累加，避免浮点误差；输出固定两位小数。
 */
fun demoMonthlySummary(items: List<OrderItem>, monthLabel: String = "本月"): MonthlySummary {
    val totalCents = items.sumOf { it.amountYuan.toCents() }
    return MonthlySummary(
        monthLabel = monthLabel,
        orderCount = items.size,
        totalAmountYuan = "${totalCents / 100}.${(totalCents % 100).toString().padStart(2, '0')}",
        successCount = items.count { it.status == OrderStatus.Success },
    )
}

/** "4.00" / "¥4.00" → 400。无法解析时按 0 计，宁可少算也不编造。 */
private fun String.toCents(): Int {
    val normalized = trim().removePrefix("¥")
    val parts = normalized.split('.')
    val yuan = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val fraction = parts.getOrNull(1)?.padEnd(2, '0')?.take(2)?.toIntOrNull() ?: 0
    return yuan * 100 + fraction
}

/**
 * 默认演示状态：**未登录 + 未配置上游**。
 *
 * 这是"诚实默认值"：新装用户第一次打开就是这个样子，界面给出一次登录入口即可，
 * 而不是用假数据营造"一切正常"；也不设置"先绑定才能登录"之类的循环前置。
 */
fun demoInitialState(): PangGuaiUiState = PangGuaiUiState(
    tab = PangGuaiTab.Home,
    dark = false,
    reduceMotion = false,
    themeMode = ThemeMode.System,
    home = HomeState(
        cells = demoHomeCells(),
        accountLabel = null,
        dragHint = "长按卡片可编辑，拖动可排序；把设备拖到文件夹上即可归类",
    ),
    history = demoHistory(),
    orders = OrdersState(
        // 汇总与列表从同一份订单集合派生，避免“卡片数字”和“明细加起来”对不上（审计 P1-5）。
        summary = demoMonthlySummary(demoAllOrders()),
        items = demoOrderItems(),
        canLoadMore = true,
    ),
    profile = ProfileState(
        account = AccountInfo(
            nickname = "未登录",
            maskedPhone = "",
            avatarInitial = "胖",
            binding = AccountBinding.Unbound,
        ),
        sync = SyncStatus(state = SyncState.Idle, message = "登录胖乖账号后社区同步自动进行"),
        appearance = AppearanceState(themeMode = ThemeMode.System, reduceMotion = false),
        upstream = UpstreamConfig(
            configured = false,
            message = "当前构建未配置上游访问：请让维护者导入网关配置，或使用本地缓存数据。",
        ),
        appVersion = "0.1.0-demo",
    ),
    login = LoginState(
        blockedReason = "当前构建未配置上游访问，暂时发不出短信验证码；配置网关后点一次「登录」即可。",
    ),
    scan = ScanState(phase = ScanPhase.Scanning, torchAvailable = true),
)

/**
 * 可直接登录的演示状态：上游已配置、未登录、停在登录页。
 * 用于检查"一次登录即可"的正向路径（按钮可点、无循环前置）。
 */
fun demoLoginReadyState(): PangGuaiUiState = demoInitialState().let { base ->
    base.copy(
        route = PangGuaiRoute.Login,
        profile = base.profile.copy(
            upstream = UpstreamConfig(configured = true, message = "已连接上游网关（演示）"),
            sync = SyncStatus(state = SyncState.Idle, message = "登录后社区同步自动进行"),
        ),
        login = LoginState(),
    )
}

/** 已登录 + 上游已配置的演示状态，用于检查"完整可用"路径的排版与状态。 */
fun demoSignedInState(): PangGuaiUiState = demoInitialState().let { base ->
    val devices = demoDevices()
    val water = devices.first { it.id == "dev-0201" }
    base.copy(
        tab = PangGuaiTab.Home,
        route = PangGuaiRoute.Call(water.id),
        home = base.home.copy(accountLabel = "演示账号"),
        profile = base.profile.copy(
            account = AccountInfo(
                nickname = "演示账号",
                maskedPhone = "138****8021",
                avatarInitial = "演",
                binding = AccountBinding.Bound,
            ),
            sync = SyncStatus(state = SyncState.Synced, lastSyncedLabel = "2 分钟前", pendingCount = 0),
            upstream = UpstreamConfig(configured = true, message = "已连接上游网关（演示）"),
        ),
        login = LoginState(),
        call = buildCallSession(water).copy(
            phase = CallPhase.Running,
            payment = PaymentHandoff(
                stage = PaymentStage.AwaitingConfirmation,
                detail = "演示模式：等待服务端确认",
                orderNo = "PG202612201010",
            ),
            remainingSeconds = 6 * 60,
            progress = 0.35f,
        ),
    )
}
