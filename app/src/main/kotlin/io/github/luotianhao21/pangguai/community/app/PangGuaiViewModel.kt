package io.github.luotianhao21.pangguai.community.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.luotianhao21.pangguai.community.app.captcha.CaptchaOutcome
import io.github.luotianhao21.pangguai.community.data.repository.CommunityLinkResult
import io.github.luotianhao21.pangguai.community.data.repository.LoginSmsResult
import io.github.luotianhao21.pangguai.community.core.time.TimeProvider
import io.github.luotianhao21.pangguai.community.core.util.AppError
import io.github.luotianhao21.pangguai.community.core.util.Outcome
import io.github.luotianhao21.pangguai.community.data.remote.official.OfficialErrors
import io.github.luotianhao21.pangguai.community.data.remote.official.PayChannel
import io.github.luotianhao21.pangguai.community.data.remote.official.ServiceSku
import io.github.luotianhao21.pangguai.community.data.remote.official.TradeItem
import io.github.luotianhao21.pangguai.community.data.remote.official.TradeRequest
import io.github.luotianhao21.pangguai.community.data.update.UpdateRelease
import io.github.luotianhao21.pangguai.community.domain.device.DeviceState
import io.github.luotianhao21.pangguai.community.domain.device.DeviceType
import io.github.luotianhao21.pangguai.community.domain.home.HomeLayout
import io.github.luotianhao21.pangguai.community.domain.home.Placement
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentRequest
import io.github.luotianhao21.pangguai.community.domain.payment.AlipayFollowUp
import io.github.luotianhao21.pangguai.community.domain.payment.PaymentHandoffPolicy
import io.github.luotianhao21.pangguai.community.domain.payment.VerifiedOrderAction
import io.github.luotianhao21.pangguai.community.domain.device.WaterUnlockDefaults
import io.github.luotianhao21.pangguai.community.domain.home.HistoryEntry as DomainHistoryEntry
import io.github.luotianhao21.pangguai.community.domain.qr.QrPayload
import io.github.luotianhao21.pangguai.community.domain.qr.QrPayloadParser
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.AddDestination
import io.github.luotianhao21.pangguai.community.ui.model.AddDeviceDraft
import io.github.luotianhao21.pangguai.community.ui.model.CallAction
import io.github.luotianhao21.pangguai.community.ui.model.CallPhase
import io.github.luotianhao21.pangguai.community.ui.model.CallSession
import io.github.luotianhao21.pangguai.community.ui.model.ConfirmAction
import io.github.luotianhao21.pangguai.community.ui.model.ConfirmDraft
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.DeviceKind
import io.github.luotianhao21.pangguai.community.ui.model.DeviceNoteDraft
import io.github.luotianhao21.pangguai.community.ui.model.DeviceRunState
import io.github.luotianhao21.pangguai.community.ui.model.DeviceStatus
import io.github.luotianhao21.pangguai.community.ui.model.DialogState
import io.github.luotianhao21.pangguai.community.ui.model.FolderChoice
import io.github.luotianhao21.pangguai.community.ui.model.FolderDraft
import io.github.luotianhao21.pangguai.community.ui.model.FolderDraftMode
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.model.HomeCell
import io.github.luotianhao21.pangguai.community.ui.model.LoginState
import io.github.luotianhao21.pangguai.community.ui.model.OrdersState
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiRoute
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiTab
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.model.PaymentHandoff
import io.github.luotianhao21.pangguai.community.ui.model.ScanResultGate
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Production state owner: the single binding point between `ui.PangGuaiApp(state, actions)` and
 * the repositories.
 *
 * Rules enforced here:
 *  - the UI state is only produced from repositories / gateway responses, never from fixtures;
 *  - every failure is surfaced as [UiMessage] with the real cause (no silent success);
 *  - payment is never reported as successful locally — it stays [PaymentStage.AwaitingConfirmation]
 *    until the server confirms.
 */
class PangGuaiViewModel(
    private val container: AppContainer,
    private val time: TimeProvider = TimeProvider.Wall,
) : ViewModel(), PangGuaiActions {

    private val _state = MutableStateFlow(
        PangGuaiUiState(
            dark = container.systemDark(),
            profile = ProfileState(
                account = PangGuaiUiMapper.accountOf(null, null, bound = false),
                upstream = UpstreamConfig(
                    configured = container.officialGateway.isConfigured,
                    message = if (container.officialGateway.isConfigured) null else "未配置上游访问密钥（appSecret），登录与设备操作不可用",
                ),
                appVersion = BuildConfigCompat.versionName(),
            ),
            login = LoginState(
                blockedReason = if (container.officialGateway.isConfigured) null else "未配置上游访问密钥，无法登录胖乖账号",
            ),
        ),
    )
    val state: StateFlow<PangGuaiUiState> = _state.asStateFlow()

    private val snackbarIds = AtomicLong(0)
    private var homeJob: Job? = null
    private var ordersJob: Job? = null
    /** History collector of the active scope; cancelled on scope change so rows cannot leak across. */
    private var historyJob: Job? = null
    private var scanned: io.github.luotianhao21.pangguai.community.data.remote.official.ScannedDevice? = null
    private var pendingGoodsId: String? = null
    private var reduceMotion = false
    private val deviceStates = mutableMapOf<String, DeviceState>()
    private var selectedSku: ServiceSku? = null
    private var scannedCategoryCode: String? = null
    private var pendingRelease: UpdateRelease? = null
    private var downloadedApk: java.io.File? = null
    private var guestKey: String = io.github.luotianhao21.pangguai.community.data.repository.AccountScope.PENDING_GUEST_KEY
    /** Last known account scope; kept across a community outage so local rows stay visible. */
    private var activeAccountKey: String? = null
    /** Upstream uid the cached scope belongs to; a different uid drops it. */
    private var lastUpstreamUid: String? = null
    /** Increments on every send so a stale cooldown timer cannot clear a newer countdown. */
    private var cooldownGeneration: Int = 0
    private val pollDelayMillis = 1_500L
    /** One water-start command per paid order, even if a retry and a poll learn "paid" together. */
    private val waterStartInFlight = mutableSetOf<String>()

    init {
        observeUpstreamAuth()
        observeSession()
        viewModelScope.launch {
            guestKey = io.github.luotianhao21.pangguai.community.data.repository.AccountScope
                .keyFor(sessionAccountKey = null, installId = container.settingsStore.installId())
            container.upstreamAuthRepository.restore()
            refreshProfile()
            refreshHome()
            refreshOrders(initial = true)
            // Cold start: the community exchange happens behind the UI, never inside restore().
            val auth = container.upstreamAuthRepository.snapshot()
            if (auth.loggedIn && !auth.communityLinked) {
                launch {
                    container.upstreamAuthRepository.ensureCommunityLink()
                }
            }
            syncQuietly()
        }
    }

    // ---------------------------------------------------------------------------------------
    // state plumbing
    // ---------------------------------------------------------------------------------------

    private fun observeSession() {
        viewModelScope.launch {
            container.sessionRepository.session.collect { session ->
                if (session == null) {
                    homeJob?.cancel()
                    ordersJob?.cancel()
                    // The community session is gone (expired / replay-revoked): drop only the sync
                    // connection so the next sync retries the exchange instead of assuming it is up.
                    container.upstreamAuthRepository.markCommunityDisconnected()
                    // Unbound is not "empty": locally created folders/devices stay visible.
                    observeHome(scopeKey())
                    _state.update {
                        it.copy(
                            home = it.home.copy(accountLabel = null),
                            orders = OrdersState(),
                            // The account card follows the upstream login, never the community
                            // session: losing the sync connection must not look like a logout.
                            profile = it.profile.copy(sync = it.profile.sync.copy(state = SyncState.Idle)),
                        )
                    }
                } else {
                    activeAccountKey = session.accountKey
                    refreshProfile()
                    migrateGuestRows(session.accountKey)
                    observeHome(session.accountKey)
                    observeOrders(session.accountKey)
                    refreshHome()
                }
            }
        }
    }

    /**
     * Login state comes from the upstream identity; the community link is only the sync
     * connection. When the link becomes available we migrate guest rows and sync once.
     */
    private fun observeUpstreamAuth() {
        viewModelScope.launch {
            var wasLinked = container.upstreamAuthRepository.state.value.communityLinked
            container.upstreamAuthRepository.state.collect { auth ->
                applyAuthToProfile(auth)
                if (!wasLinked && auth.communityLinked) {
                    val session = container.sessionRepository.session.value
                    if (session != null) {
                        activeAccountKey = session.accountKey
                        migrateGuestRows(session.accountKey)
                        observeHome(session.accountKey)
                        observeOrders(session.accountKey)
                        refreshHome()
                        refreshOrders(initial = true)
                        syncQuietly()
                    }
                }
                wasLinked = auth.communityLinked
            }
        }
    }

    private fun applyAuthToProfile(auth: io.github.luotianhao21.pangguai.community.data.repository.UpstreamAuthState) {
        val uid = auth.identity?.uid?.takeIf { auth.loggedIn }
        if (uid != lastUpstreamUid) {
            // Account switched (or signed out): the remembered scope and its collectors belong to
            // the previous account and must not feed the UI any more.
            lastUpstreamUid = uid
            activeAccountKey = null
            homeJob?.cancel()
            ordersJob?.cancel()
            historyJob?.cancel()
            lastHistory = emptyList()
        }
        val binding = if (auth.loggedIn) AccountBinding.Bound else AccountBinding.Unbound
        val account = PangGuaiUiMapper.accountOf(identity = auth.identity, binding = binding)
        _state.update {
            it.copy(
                profile = it.profile.copy(
                    account = account,
                    sync = it.profile.sync.copy(
                        enabled = auth.communityLinked,
                        reason = if (auth.loggedIn && !auth.communityLinked) {
                            auth.communityMessage ?: "社区同步暂不可用"
                        } else if (!auth.loggedIn) {
                            "登录胖乖账号后可同步"
                        } else {
                            null
                        },
                        communityLinkMessage = auth.communityMessage,
                    ),
                ),
                home = it.home.copy(
                    accountLabel = auth.identity?.displayName?.takeIf { auth.loggedIn },
                ),
            )
        }
    }

    /**
     * Local-first hand-off: rows created before sign-in are moved onto the bound account so the
     * first sync pushes them (and the home grid does not appear to lose them).
     */
    private suspend fun migrateGuestRows(accountKey: String) {
        val installId = runCatching { container.settingsStore.installId() }.getOrNull()
        io.github.luotianhao21.pangguai.community.data.repository.AccountScope
            .guestKeysFor(installId)
            .filter { it != accountKey }
            .forEach { guest ->
                runCatching { container.libraryRepository.migrateAccount(guest, accountKey) }
            }
        // `guestKey` deliberately keeps the real guest key: migrating rows must never turn the
        // guest scope into the account scope, otherwise a later logout keeps writing to the old
        // account.
    }

    private fun observeHome(accountKey: String) {
        homeJob?.cancel()
        historyJob?.cancel()
        homeJob = viewModelScope.launch {
            container.libraryRepository.observeFolders(accountKey).collect { folders ->
                val placements = container.libraryRepository.observePlacements(accountKey).first()
                applyHome(folders, placements)
            }
            container.libraryRepository.observePlacements(accountKey).collect { placements ->
                val folders = container.libraryRepository.observeFolders(accountKey).first()
                applyHome(folders, placements)
            }
        }
        historyJob = viewModelScope.launch {
            container.libraryRepository.observeHistory(accountKey).collect { entries ->
                lastHistory = entries
                emitHistory()
            }
        }
    }

    private suspend fun applyHome(
        folders: List<io.github.luotianhao21.pangguai.community.domain.home.Folder>,
        placements: List<Placement>,
    ) {
        lastFolders = folders.associateBy { it.uuid }
        lastPlacements = placements.associateBy { it.uuid }
        refreshStates(placements)
        emitHistory()
        val cells = PangGuaiUiMapper.cellsOf(folders, placements) { deviceId ->
            deviceStates[deviceId] ?: DeviceState.UNKNOWN
        }
        val auth = container.upstreamAuthRepository.snapshot()
        val callKey = scanned?.deviceKey ?: _state.value.call?.device?.let { "pangguai:${it.id}" }
        if (callKey != null) {
            val onHome = isOnHome(callKey)
            _state.update { it.copy(call = it.call?.copy(addedToHome = onHome)) }
        }
        _state.update {
            it.copy(
                home = it.home.copy(
                    cells = cells,
                    accountLabel = auth.identity?.displayName?.takeIf { auth.loggedIn },
                    loading = false,
                ),
            )
        }
    }

    private suspend fun refreshStates(placements: List<Placement>) {
        val gateway = container.officialGateway
        if (!gateway.isConfigured) return
        placements.take(6).forEach { placement ->
            val goodsId = placement.deviceKey.substringAfterLast(':')
            when (val detail = runCatching { gateway.deviceDetail(goodsId, placement.deviceKey) }.getOrNull()) {
                is Outcome.Success -> deviceStates[placement.uuid] = detail.value.snapshot.state
                else -> Unit
            }
        }
    }

    private fun observeOrders(accountKey: String) {
        ordersJob?.cancel()
        ordersJob = viewModelScope.launch {
            container.orderRepository.observeOrders(accountKey).collect { orders ->
                // Same collection as the list above: the monthly figure can never drift from
                // the rows the user is looking at, and stays in integer fen.
                val stats = io.github.luotianhao21.pangguai.community.domain.stats.OrderStatistics
                    .statsForCurrentMonth(orders, time.nowMillis())
                val mapped = orders.map(PangGuaiUiMapper::orderOf)
                val visible = mapped.take(visibleOrderLimit)
                _state.update {
                    it.copy(
                        orders = it.orders.copy(
                            items = visible,
                            summary = PangGuaiUiMapper.summaryOf(stats),
                            loading = false,
                            refreshing = false,
                            canLoadMore = mapped.size > visible.size,
                            error = null,
                        ),
                    )
                }
            }
        }
    }

    private var visibleOrderLimit = 20

    private fun snack(text: String, kind: SnackbarKind = SnackbarKind.Neutral, actionLabel: String? = null) {
        _state.update {
            it.copy(snackbar = SnackbarMessage(snackbarIds.incrementAndGet(), text, kind, actionLabel))
        }
    }

    private fun fail(error: AppError, prefix: String? = null) {
        snack(prefix?.let { p -> "$p：${error.message}" } ?: error.message, SnackbarKind.Error)
    }

    /** Upstream asks for a captcha / risk challenge before it will send a code. */
    private fun requiresCaptcha(error: AppError): Boolean {
        val text = error.message
        return text.contains("验证") || text.contains("风控") ||
            text.contains("captcha", ignoreCase = true)
    }
    /**
     * Local-first: guest rows live under a per-install key until an account is known.
     *
     * Once an account key has been seen it is kept even if the community session drops: a sync
     * outage must not swap the visible rows back to the (empty) guest scope.
     */
    private fun scopeKey(): String =
        container.sessionRepository.session.value?.accountKey ?: activeAccountKey ?: guestKey

    private fun requireAccount(): String? {
        val account = container.sessionRepository.session.value?.accountKey
        if (account == null) snack("请先登录胖乖账号", SnackbarKind.Warning)
        return account
    }

    // ---------------------------------------------------------------------------------------
    // navigation
    // ---------------------------------------------------------------------------------------

    override fun selectTab(tab: PangGuaiTab) =
        _state.update { it.copy(tab = tab).navigate(PangGuaiRoute.Root) }

    /** Opens the folder *and* switches the shell route; updating only one makes the tap look dead. */
    override fun openFolder(folderId: String) =
        _state.update { it.navigate(PangGuaiRoute.Folder(folderId)) }

    override fun closeFolder() = _state.update { it.navigate(PangGuaiRoute.Root) }

    override fun openScan() = _state.update {
        it.navigate(PangGuaiRoute.Scan)
            .copy(scan = ScanState(phase = ScanPhase.Scanning, hint = "将设备二维码放入取景框"))
    }

    override fun closeScan() = _state.update { it.navigate(PangGuaiRoute.Root).copy(scan = ScanState()) }

    override fun openCall(deviceId: String) {
        val placement = findPlacement(deviceId)
        if (placement == null) {
            snack("设备不在首页，请先扫码添加", SnackbarKind.Warning)
            return
        }
        _state.update {
            it.navigate(PangGuaiRoute.Call(deviceId))
                .copy(
                    call = CallSession(
                    device = PangGuaiUiMapper.deviceOf(placement, deviceStates[placement.uuid] ?: DeviceState.UNKNOWN),
                    phase = CallPhase.Loading,
                    addedToHome = isOnHome(placement.deviceKey),
                ),
            )
        }
        viewModelScope.launch { recordVisit(placement) }
        loadCall()
    }

    override fun closeCall() = _state.update { it.navigate(PangGuaiRoute.Root).copy(call = null) }

    override fun openSettings() = _state.update { it.navigate(PangGuaiRoute.Settings) }

    override fun closeSettings() = _state.update { it.navigate(PangGuaiRoute.Root) }

    override fun openLogin() = _state.update { it.navigate(PangGuaiRoute.Login) }

    override fun closeLogin() {
        // Leaving the login page also drops a captcha overlay that was still open.
        container.androidHost.cancelLoginCaptcha()
        _state.update {
            it.navigate(PangGuaiRoute.Root).copy(
                login = it.login.copy(sendingCode = false, requiresCaptcha = false, hint = null),
            )
        }
    }

    // ---------------------------------------------------------------------------------------
    // home ordering / folders / notes
    // ---------------------------------------------------------------------------------------

    override fun moveHomeCell(cellId: String, toIndex: Int) {
        val account = scopeKey()
        val cells = _state.value.home.cells
        val index = cells.indexOfFirst { it.id == cellId }
        if (index < 0) return
        val isFolder = cells[index] is HomeCell.Folder
        val siblings = cells.filter { (it is HomeCell.Folder) == isFolder }
            .map { rankOf(it) }
            .sorted()
        val anchor = siblings.getOrNull(toIndex)
        val rank = HomeLayout.rankBetween(anchor, anchor?.plus(1.0)) ?: 1.0
        viewModelScope.launch {
            val result = when (val cell = cells[index]) {
                is HomeCell.Folder -> container.libraryRepository.setFolderRank(account, cell.folder.id, rank)
                is HomeCell.DeviceCell -> container.libraryRepository.reorderPlacement(account, cell.device.id, rank)
            }
            if (result is Outcome.Failure) fail(result.error)
            refreshHome()
        }
    }

    private fun rankOf(cell: HomeCell): Double = when (cell) {
        is HomeCell.Folder -> lastFolders[cell.folder.id]?.sortRank ?: 0.0
        is HomeCell.DeviceCell -> lastPlacements[cell.device.id]?.sortRank ?: 0.0
    }

    override fun moveDeviceIntoFolder(deviceId: String, folderId: String) {
        val account = scopeKey()
        viewModelScope.launch {
            when (val result = container.libraryRepository.movePlacement(account, deviceId, folderId)) {
                is Outcome.Failure -> fail(result.error)
                is Outcome.Success -> snack("已移入文件夹", SnackbarKind.Success)
            }
            refreshHome()
        }
    }

    override fun moveDeviceToRoot(deviceId: String, toIndex: Int?) {
        val account = scopeKey()
        viewModelScope.launch {
            when (val result = container.libraryRepository.movePlacement(account, deviceId, null)) {
                is Outcome.Failure -> fail(result.error)
                is Outcome.Success -> snack("已移回首页", SnackbarKind.Success)
            }
            refreshHome()
        }
    }

    override fun moveFolderDevice(folderId: String, deviceId: String, toIndex: Int) {
        val account = scopeKey()
        viewModelScope.launch {
            container.libraryRepository.movePlacement(account, deviceId, folderId)
            refreshHome()
        }
    }

    override fun requestCreateFolder() = _state.update {
        it.copy(dialogs = it.dialogs.copy(folder = FolderDraft(mode = FolderDraftMode.Create)))
    }

    override fun requestEditFolder(folderId: String) {
        val folder = findFolder(folderId) ?: return
        _state.update {
            it.copy(
                dialogs = it.dialogs.copy(
                    folder = FolderDraft(
                        mode = FolderDraftMode.Edit,
                        folderId = folderId,
                        name = folder.name,
                        glyph = folder.glyph,
                    ),
                ),
            )
        }
    }

    override fun updateFolderDraftName(name: String) = _state.update {
        it.copy(dialogs = it.dialogs.copy(folder = it.dialogs.folder?.copy(name = name, error = null)))
    }

    override fun updateFolderDraftGlyph(glyph: FolderGlyph) = _state.update {
        it.copy(dialogs = it.dialogs.copy(folder = it.dialogs.folder?.copy(glyph = glyph)))
    }

    override fun confirmFolderDraft() {
        val account = scopeKey()
        val draft = _state.value.dialogs.folder ?: return
        val name = draft.name.trim()
        if (name.isEmpty()) {
            _state.update { it.copy(dialogs = it.dialogs.copy(folder = draft.copy(error = "请输入文件夹名称"))) }
            return
        }
        viewModelScope.launch {
            val iconKey = PangGuaiUiMapper.iconKeyOf(draft.glyph)
            val result = if (draft.mode == FolderDraftMode.Create) {
                container.libraryRepository.createFolder(account, name, iconKey)
            } else {
                draft.folderId?.let { id ->
                    val renamed = container.libraryRepository.renameFolder(account, id, name)
                    if (renamed is Outcome.Success) container.libraryRepository.setFolderIcon(account, id, iconKey) else renamed
                } ?: Outcome.success(Unit)
            }
            when (result) {
                // The dialog is still on screen, so the error must be shown *in* it.
                is Outcome.Failure -> _state.update { current ->
                    current.copy(
                        dialogs = current.dialogs.copy(
                            folder = current.dialogs.folder?.copy(
                                submitting = false,
                                error = result.error.message,
                            ),
                        ),
                    )
                }
                is Outcome.Success -> {
                    _state.update { it.copy(dialogs = it.dialogs.copy(folder = null)) }
                    snack("文件夹已保存", SnackbarKind.Success)
                }
            }
            refreshHome()
        }
    }

    override fun dismissFolderDraft() = _state.update { it.copy(dialogs = it.dialogs.copy(folder = null)) }

    override fun requestEditDeviceNote(deviceId: String) {
        val placement = findPlacement(deviceId) ?: return
        _state.update {
            it.copy(
                dialogs = it.dialogs.copy(
                    deviceNote = DeviceNoteDraft(
                        deviceId = placement.uuid,
                        originalName = placement.rawName,
                        note = placement.note.orEmpty(),
                        kind = PangGuaiUiMapper.kindOfToken(placement.deviceTypeToken),
                    ),
                ),
            )
        }
    }

    override fun updateDeviceNoteDraft(note: String) = _state.update {
        it.copy(dialogs = it.dialogs.copy(deviceNote = it.dialogs.deviceNote?.copy(note = note, error = null)))
    }

    override fun confirmDeviceNote() {
        val account = scopeKey()
        val draft = _state.value.dialogs.deviceNote ?: return
        viewModelScope.launch {
            when (val result = container.libraryRepository.setRemark(account, draft.deviceId, draft.note)) {
                is Outcome.Failure -> _state.update { current ->
                    current.copy(
                        dialogs = current.dialogs.copy(
                            deviceNote = current.dialogs.deviceNote?.copy(error = result.error.message),
                        ),
                    )
                }
                is Outcome.Success -> {
                    _state.update { it.copy(dialogs = it.dialogs.copy(deviceNote = null)) }
                    snack("备注已更新", SnackbarKind.Success)
                }
            }
            refreshHome()
        }
    }

    override fun dismissDeviceNote() = _state.update { it.copy(dialogs = it.dialogs.copy(deviceNote = null)) }

    override fun requestRemoveDeviceFromHome(deviceId: String) = confirm(
        title = "从首页移除",
        message = "设备将从首页列表移除，历史记录会保留。",
        confirmLabel = "移除",
        action = ConfirmAction.RemoveDeviceFromHome(deviceId),
    )

    override fun requestDeleteFolder(folderId: String) = confirm(
        title = "删除文件夹",
        message = "文件夹内的设备会回到首页，不会被删除。",
        confirmLabel = "删除",
        action = ConfirmAction.DeleteFolder(folderId),
    )

    override fun confirmDialog() {
        val confirm = _state.value.dialogs.confirm ?: return
        _state.update { it.copy(dialogs = it.dialogs.copy(confirm = confirm.copy(submitting = true))) }
        // Deletions are local mutations too: guest rows must be removable without an account.
        val account: String? = if (confirm.action is ConfirmAction.UnbindAccount) null else scopeKey()
        viewModelScope.launch {
            val result: Outcome<Unit> = when (val action = confirm.action) {
                is ConfirmAction.DeleteFolder -> account?.let { container.libraryRepository.deleteFolder(it, action.folderId) }
                    ?: Outcome.failure(AppError.Unauthorized())
                is ConfirmAction.RemoveDeviceFromHome -> account?.let { container.libraryRepository.removePlacement(it, action.deviceId) }
                    ?: Outcome.failure(AppError.Unauthorized())
                is ConfirmAction.DeleteHistoryEntry -> account?.let { container.libraryRepository.removeHistory(it, action.deviceId) }
                    ?: Outcome.failure(AppError.Unauthorized())
                // Signing out must run the *same* path as the toolbar action: clearing only the
                // repository would leave the cached scope and the UI pointing at the old account.
                is ConfirmAction.UnbindAccount -> {
                    signOutInternal()
                    Outcome.success(Unit)
                }
            }
            _state.update { it.copy(dialogs = it.dialogs.copy(confirm = null)) }
            when (result) {
                is Outcome.Failure -> fail(result.error)
                is Outcome.Success -> if (confirm.action !is ConfirmAction.UnbindAccount) {
                    snack("已完成", SnackbarKind.Success)
                }
            }
            if (confirm.action !is ConfirmAction.UnbindAccount) refreshHome()
        }
    }

    override fun dismissConfirm() = _state.update { it.copy(dialogs = it.dialogs.copy(confirm = null)) }

    private fun confirm(title: String, message: String, confirmLabel: String, action: ConfirmAction) =
        _state.update { it.copy(dialogs = it.dialogs.copy(confirm = ConfirmDraft(title, message, confirmLabel, action))) }

    // ---------------------------------------------------------------------------------------
    // history
    // ---------------------------------------------------------------------------------------

    override fun refreshHistory() {
        viewModelScope.launch { refreshHome() }
    }

    override fun requestAddHistoryToHome(deviceId: String) {
        val entry = _state.value.history.entries.firstOrNull { it.device.id == deviceId } ?: return
        openAddDevice(entry.device)
    }

    override fun requestDeleteHistoryEntry(deviceId: String) = confirm(
        title = "删除历史记录",
        message = "该记录会从历史列表移除，不影响首页设备。",
        confirmLabel = "删除",
        action = ConfirmAction.DeleteHistoryEntry(deviceId),
    )

    // ---------------------------------------------------------------------------------------
    // add to home
    // ---------------------------------------------------------------------------------------

    private fun openAddDevice(device: Device) = _state.update { current ->
        val folders = current.home.cells.filterIsInstance<HomeCell.Folder>().map {
            FolderChoice(it.folder.id, it.folder.name, it.folder.glyph, it.folder.deviceCount)
        }
        current.copy(
            dialogs = current.dialogs.copy(
                addDevice = AddDeviceDraft(
                    device = device,
                    folders = folders,
                    destination = AddDestination.HomeRoot,
                ),
            ),
        )
    }

    override fun updateAddDeviceNote(note: String) = _state.update {
        it.copy(dialogs = it.dialogs.copy(addDevice = it.dialogs.addDevice?.copy(note = note, error = null)))
    }

    override fun selectAddDestination(destination: AddDestination) = _state.update {
        it.copy(dialogs = it.dialogs.copy(addDevice = it.dialogs.addDevice?.copy(destination = destination)))
    }

    override fun confirmAddDevice() {
        val account = scopeKey()
        val draft = _state.value.dialogs.addDevice ?: return
        val key = "pangguai:${draft.device.id}"
        if (isOnHome(key)) {
            // Idempotent: adding an existing device never duplicates or re-sorts the grid.
            _state.update {
                it.copy(
                    dialogs = it.dialogs.copy(addDevice = null),
                    call = it.call?.copy(addedToHome = true),
                )
            }
            snack("该设备已在首页", SnackbarKind.Neutral)
            return
        }
        val folderId = (draft.destination as? AddDestination.Folder)?.folderId
        viewModelScope.launch {
            val result = container.libraryRepository.addOrMoveDevice(
                accountKey = account,
                deviceKey = key,
                rawName = draft.device.originalName,
                deviceTypeToken = deviceTypeTokenOf(draft.device.kind),
                folderUuid = folderId,
                remark = draft.note,
            )
            when (result) {
                is Outcome.Failure -> fail(result.error)
                is Outcome.Success -> {
                    _state.update { it.copy(dialogs = it.dialogs.copy(addDevice = null), call = it.call?.copy(addedToHome = true)) }
                    snack("已添加到首页", SnackbarKind.Success)
                }
            }
            refreshHome()
        }
    }

    override fun dismissAddDevice() = _state.update { it.copy(dialogs = it.dialogs.copy(addDevice = null)) }

    // ---------------------------------------------------------------------------------------
    // scan
    // ---------------------------------------------------------------------------------------

    override fun requestScanPermission() = _state.update {
        it.copy(scan = it.scan.copy(phase = ScanPhase.RequestingPermission))
    }

    override fun startScan() = _state.update {
        it.copy(scan = it.scan.copy(phase = ScanPhase.Scanning, error = null, hint = "将设备二维码放入取景框"))
    }

    override fun toggleTorch() = _state.update {
        it.copy(scan = it.scan.copy(torchOn = !it.scan.torchOn))
    }

    override fun pickScanImage(sourceLabel: String) = _state.update {
        it.copy(scan = it.scan.copy(albumBusy = true, phase = ScanPhase.Analyzing))
    }

    override fun retryScan() = _state.update {
        it.copy(scan = it.scan.copy(phase = ScanPhase.Scanning, error = null, recognition = null, albumBusy = false))
    }

    override fun reportCameraUnavailable(reason: String) = _state.update {
        val scan = it.scan
        val albumFailed = scan.phase == ScanPhase.Analyzing && scan.albumBusy
        it.copy(
            scan = scan.copy(
                phase = ScanResultGate.phaseAfterUnavailable(scan.phase, scan.albumBusy),
                albumBusy = false,
                error = if (albumFailed) UiMessage(reason) else scan.error,
                cameraUnavailableReason = reason,
                hint = "相机不可用，可从相册选择二维码图片",
            ),
        )
    }

    override fun confirmScanResult() {
        val recognition = _state.value.scan.recognition
        if (recognition == null) {
            snack("还没有识别到设备", SnackbarKind.Warning)
            return
        }
        val device = Device(
            id = recognition.deviceId,
            kind = recognition.kind,
            originalName = recognition.originalName,
            status = DeviceStatus(state = DeviceRunState.Unknown),
            locationLabel = recognition.locationLabel,
        )
        pendingGoodsId = recognition.deviceId
        _state.update { it.navigate(PangGuaiRoute.Root).copy(scan = ScanState()) }
        openCallForScanned(device)
        openAddDevice(device)
    }

    /** Called by the camera / album surface after a successful decode. */
    fun onQrDecoded(raw: String) {
        val scan = _state.value.scan
        // A live camera may submit several frames while one is resolving; the album picker,
        // however, deliberately sets Analyzing and keeps albumBusy=true until its result arrives.
        // Dropping that single result leaves the UI on "读取中…" forever.
        if (!ScanResultGate.accepts(scan.phase, scan.albumBusy)) return
        _state.update { it.copy(scan = it.scan.copy(phase = ScanPhase.Analyzing, albumBusy = false, error = null)) }
        viewModelScope.launch {
            val payload = QrPayloadParser.parse(raw)
            val (field, value) = when (payload) {
                is QrPayload.OfficialScan -> payload.field to payload.value
                is QrPayload.Device -> "SN" to payload.deviceNo
                is QrPayload.CardNumber -> {
                rejectScan("卡号二维码需要在官方客户端激活，本版本未启用")
                    return@launch
                }
                is QrPayload.WebLink -> {
                    rejectScan("这是网页链接，不是设备二维码")
                    return@launch
                }
                is QrPayload.Unsupported -> {
                    rejectScan(payload.reason)
                    return@launch
                }
            }
            when (val result = container.officialGateway.scan(raw, field, value)) {
                is Outcome.Failure -> rejectScan(result.error.message, retryable = result.error.isRetryable)
                is Outcome.Success -> {
                    val scannedDevice = result.value
                    scanned = scannedDevice
                    pendingGoodsId = scannedDevice.goodsId
                    scannedCategoryCode = scannedDevice.categoryCode
                    _state.update {
                        it.copy(
                            scan = it.scan.copy(
                                phase = ScanPhase.Found,
                                albumBusy = false,
                                recognition = ScanRecognition(
                                    deviceId = scannedDevice.goodsId,
                                    kind = PangGuaiUiMapper.kindOf(scannedDevice.type),
                                    originalName = scannedDevice.rawName.ifBlank { scannedDevice.type.displayName },
                                    code = raw.take(64),
                                ),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun rejectScan(message: String, retryable: Boolean = true) = _state.update {
        it.copy(
            scan = it.scan.copy(
                phase = if (retryable) ScanPhase.NoResult else ScanPhase.Error,
                albumBusy = false,
                error = UiMessage(message),
            ),
        )
    }

    // ---------------------------------------------------------------------------------------
    // call page
    // ---------------------------------------------------------------------------------------

    private fun openCallForScanned(device: Device) {
        _state.update {
            it.navigate(PangGuaiRoute.Call(device.id))
                .copy(
                    call = CallSession(
                    device = device,
                    phase = CallPhase.Loading,
                    addedToHome = isOnHome("pangguai:${device.id}"),
                ),
            )
        }
        loadCall()
    }

    override fun refreshCall() {
        _state.update { it.copy(call = it.call?.copy(refreshing = true)) }
        loadCall()
    }

    private fun loadCall() {
        val call = _state.value.call ?: return
        val goodsId = pendingGoodsId ?: call.device.id
        val deviceKey = scanned?.deviceKey ?: "pangguai:$goodsId"
        viewModelScope.launch {
            val sku = when (val skus = container.officialGateway.skus(goodsId)) {
                is Outcome.Success -> skus.value.firstOrNull()
                is Outcome.Failure -> null
            }
            selectedSku = sku
            val skuName = sku?.name
            val skuPrice = sku?.price?.let { "${it.formatCny()} 元" }
            when (val result = container.officialGateway.deviceDetail(goodsId, deviceKey)) {
                is Outcome.Failure -> _state.update {
                    it.copy(
                        call = it.call?.copy(
                            phase = CallPhase.Error,
                            refreshing = false,
                            error = UiMessage(result.error.message, detail = result.error.kind),
                        ),
                    )
                }
                is Outcome.Success -> {
                    val detail = result.value
                    deviceStates[call.device.id] = detail.snapshot.state
                    val state = PangGuaiUiMapper.stateOf(detail.snapshot.state)
                    _state.update {
                        it.copy(
                            call = it.call?.copy(
                                device = it.call.device.copy(
                                    kind = PangGuaiUiMapper.kindOf(detail.type),
                                    originalName = detail.originalName,
                                    status = DeviceStatus(state = state, remainingSeconds = detail.snapshot.remainingSeconds?.toInt()),
                                    locationLabel = detail.locationText,
                                ),
                                phase = when (state) {
                                    DeviceRunState.InUse, DeviceRunState.Reserved -> CallPhase.Running
                                    DeviceRunState.Offline, DeviceRunState.Fault -> CallPhase.Error
                                    else -> CallPhase.Ready
                                },
                                projectLabel = skuName,
                                priceLabel = skuPrice ?: detail.pricePerMinute?.let { price -> "${price.formatCny()} 元" },
                                durationLabel = (sku?.minutes ?: detail.minimumMinutes)?.let { "$it 分钟起" },
                                actions = buildActions(state, skuPrice, sku?.minutes?.let { "$it 分钟" }),
                                selectedActionId = "start",
                                refreshing = false,
                                error = null,
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Actions carry the per-sku price/duration so the confirmation card can never show a price
     * that differs from the selected programme. Nulls fall back to the session summary.
     */
    private fun buildActions(
        state: DeviceRunState,
        priceLabel: String?,
        durationLabel: String?,
    ): List<CallAction> = listOf(
        CallAction(
            id = "start",
            label = "开始使用",
            priceLabel = priceLabel,
            durationLabel = durationLabel,
            enabled = state == DeviceRunState.Idle,
            disabledReason = if (state == DeviceRunState.Idle) null else "设备当前${state.label}",
            primary = true,
        ),
    )

    override fun selectCallAction(actionId: String) = _state.update {
        it.copy(call = it.call?.copy(selectedActionId = actionId))
    }

    override fun startCall() {
        val call = _state.value.call ?: return
        val sku = selectedSku
        val goodsId = pendingGoodsId ?: call.device.id
        if (!container.officialGateway.isConfigured) {
            handoffFailure("未配置上游签名密钥（appSecret），无法发起支付", canRetry = false)
            return
        }
        if (sku == null) {
            handoffFailure("还没拿到可购买项目（skus 为空），无法下单", canRetry = true)
            return
        }
        updateCallPhase(CallPhase.Starting)
        viewModelScope.launch {
            val trade = when (
                val result = container.officialGateway.createTrade(
                    TradeRequest(
                        items = listOf(
                            TradeItem(
                                goodsId = goodsId,
                                skuId = sku.id,
                                amount = sku.amount.toString(),
                                price = sku.rawPrice,
                            ),
                        ),
                        categoryCode = scannedCategoryCode ?: categoryCodeOf(call.device.kind),
                    ),
                )
            ) {
                is Outcome.Failure -> {
                    handoffFailure("创建订单失败：" + result.error.message, canRetry = result.error.isRetryable)
                    return@launch
                }
                is Outcome.Success -> result.value
            }
            updateCallPhase(CallPhase.Ready)
            // payType is the selected server payment-channel method. Having an Alipay withholding
            // agreement does not turn the ordinary channel (13) into the dedicated no-password
            // channel (15); both hand the server's prepayParam to PayTask.
            val payType = PayChannel.ALIPAY
            val request = when (
                val result = container.officialGateway.requestPayment(trade.tradeNo, payType)
            ) {
                is Outcome.Failure -> {
                    handoffFailure("统一下单失败：" + result.error.message, canRetry = result.error.isRetryable)
                    return@launch
                }
                is Outcome.Success -> result.value
            }
            when (request) {
                is PaymentRequest.SignedOrderString ->
                    runAlipay(request.orderNo, payType, request.orderInfo)

                is PaymentRequest.Redirect -> {
                    if (!container.androidHost.openUrl(request.url)) {
                        handoffFailure("无法打开支付宝收银台链接", canRetry = true)
                    } else {
                        setHandoff(request.orderNo, PaymentStage.AwaitingConfirmation, "已在浏览器打开收银台，完成后回到应用确认")
                        pollPayment(request.orderNo, payType)
                    }
                }

                is PaymentRequest.AgreementAuth -> {
                    val signParams = request.params["sign_params"] ?: request.params.values.firstOrNull()
                    val signResult = when (val result = container.alipayBridge.signDeduct(signParams.orEmpty())) {
                        is Outcome.Failure -> {
                            handoffFailure("签约失败：" + result.error.message, canRetry = true)
                            return@launch
                        }
                        is Outcome.Success -> result.value
                    }
                    if (!signResult.succeeded) {
                        handoffFailure("签约未完成（code=" + signResult.code + "）", canRetry = true)
                        return@launch
                    }
                    val orderInfo = request.params["orderInfo"].orEmpty()
                    if (orderInfo.isBlank()) {
                        handoffFailure("签约成功但缺少支付串，请稍后在订单页确认", canRetry = true)
                        return@launch
                    }
                    runAlipay(request.orderNo, payType, orderInfo)
                }

                is PaymentRequest.Unavailable -> {
                    val extra = request.detail?.let { "：" + it }.orEmpty()
                    handoffFailure(request.reason.displayName + extra, canRetry = false)
                }
            }
        }
    }

    private suspend fun runAlipay(orderNo: String, payType: Int, orderInfo: String) {
        setHandoff(orderNo, PaymentStage.AwaitingConfirmation, "已拉起支付宝，等待返回结果")
        when (val result = container.alipayBridge.pay(orderInfo)) {
            is Outcome.Failure -> {
                setHandoff(
                    orderNo,
                    PaymentStage.Unknown,
                    "支付宝交接异常：" + result.error.message + "。请先核对订单，勿重复付款",
                )
                pollPayment(orderNo, payType)
            }
            is Outcome.Success -> {
                val sdk = result.value
                val code = sdk.resultStatus.orEmpty()
                // resultStatus is a client hint only: 9000 does not mean the server saw money.
                when (PaymentHandoffPolicy.afterSdkResult(sdk.resultStatus)) {
                    AlipayFollowUp.VerifyWithServer -> {
                        setHandoff(orderNo, PaymentStage.AwaitingConfirmation, "支付宝已返回处理结果，正在向服务端确认")
                        pollPayment(orderNo, payType)
                    }
                    AlipayFollowUp.Cancelled -> setHandoff(
                        orderNo,
                        PaymentStage.Failed,
                        "已取消支付宝付款（resultStatus=$code），未发起设备启动",
                    )
                    AlipayFollowUp.Rejected -> setHandoff(
                        orderNo,
                        PaymentStage.Failed,
                        "支付宝未完成付款（resultStatus=$code），未发起设备启动",
                    )
                    AlipayFollowUp.Uncertain -> {
                        setHandoff(
                            orderNo,
                            PaymentStage.Unknown,
                            "支付宝回执不确定（resultStatus=${code.ifBlank { "缺失" }}），正在向服务端核对",
                        )
                        pollPayment(orderNo, payType)
                    }
                }
            }
        }
    }

    /** Polls `order/pay_status`; only a server-side "paid" becomes [PaymentStage.Confirmed]. */
    private suspend fun pollPayment(orderNo: String, payType: Int) {
        val attempts = 8
        repeat(attempts) { attempt ->
            when (val result = container.officialGateway.verifyOrder(orderNo, payType)) {
                is Outcome.Failure -> {
                    if (attempt == attempts - 1) {
                        setHandoff(orderNo, PaymentStage.Unknown, "查询支付结果失败：" + result.error.message)
                        return
                    }
                }
                is Outcome.Success -> {
                    if (PaymentHandoffPolicy.afterVerifiedOrder(result.value.paid) == VerifiedOrderAction.ConfirmPaidAndStartDevice) {
                        onAuthoritativePaid(orderNo)
                        return
                    }
                }
            }
            if (attempt < attempts - 1) delay(pollDelayMillis * (attempt + 1))
        }
        setHandoff(orderNo, PaymentStage.Unknown, "服务端暂未确认支付，请稍后在订单页查看")
    }

    /** `paid=true` from `order/pay_status` is the sole entry to order confirmation and water start. */
    private suspend fun onAuthoritativePaid(orderNo: String) {
        setHandoff(orderNo, PaymentStage.Confirmed, "服务端返回已支付，正在确认设备启动")
        refreshOrders()
        startWaterAfterConfirmed(orderNo)
    }

    /**
     * Only called after `order/pay_status` said paid. The SDK result, including 9000, never
     * reaches this method on its own. A receipt acknowledgement means the command was accepted,
     * not that water has started flowing; the UI wording keeps that distinction.
     */
    private suspend fun startWaterAfterConfirmed(orderNo: String) {
        val call = _state.value.call ?: return
        if (call.device.kind != DeviceKind.Water) return
        if (!waterStartInFlight.add(orderNo)) return
        try {
            val sku = selectedSku ?: run {
                waterStartIssue(orderNo, "缺少当前饮水项目")
                return
            }
            updateCallPhase(CallPhase.Starting)
            val unlock = when (
                val result = container.officialGateway.waterUnlock(
                    skuId = sku.id,
                    promotions = WaterUnlockDefaults.promotionsJson,
                    categoryCode = scannedCategoryCode ?: "04",
                )
            ) {
                is Outcome.Failure -> {
                    waterStartIssue(orderNo, result.error.message)
                    return
                }
                is Outcome.Success -> result.value
            }
            var acknowledged = false
            for (attempt in 0 until WATER_ACK_ATTEMPTS) {
                when (val receipt = container.officialGateway.machineReceipt(unlock.msgId)) {
                    is Outcome.Failure -> {
                        waterStartIssue(orderNo, "查询设备回执失败：" + receipt.error.message)
                        return
                    }
                    is Outcome.Success -> if (receipt.value.acknowledged) {
                        acknowledged = true
                        break
                    }
                }
                if (attempt < WATER_ACK_ATTEMPTS - 1) delay(WATER_ACK_INTERVAL_MS)
            }
            if (!acknowledged) {
                waterStartIssue(orderNo, "设备未在 15 秒内确认启动，请到设备旁核对，勿重复付款")
                return
            }
            _state.update { current ->
                val active = current.call ?: return@update current
                current.copy(
                    call = active.copy(
                        phase = CallPhase.Running,
                        device = active.device.copy(status = active.device.status.copy(state = DeviceRunState.InUse)),
                        error = null,
                        refreshing = false,
                        payment = active.payment?.copy(
                            stage = PaymentStage.Confirmed,
                            detail = "服务端已确认支付；饮水机已响应启动，请留意实际出水与用量。",
                            canRetry = false,
                        ),
                    ),
                )
            }
            snack("饮水机已响应启动，请留意实际出水与用量", SnackbarKind.Success)
        } finally {
            waterStartInFlight.remove(orderNo)
        }
    }

    private fun waterStartIssue(orderNo: String, detail: String) {
        _state.update { current ->
            val active = current.call ?: return@update current
            current.copy(
                call = active.copy(
                    phase = CallPhase.Error,
                    error = UiMessage("饮水机启动未确认：$detail"),
                    refreshing = false,
                    payment = active.payment?.copy(
                        orderNo = orderNo,
                        stage = PaymentStage.Confirmed,
                        detail = "支付已确认；饮水机启动未确认：$detail。请核对现场设备与订单，勿重复付款。",
                        canRetry = false,
                    ),
                ),
            )
        }
        snack("饮水机启动未确认：$detail", SnackbarKind.Warning)
    }

    private companion object {
        const val WATER_ACK_ATTEMPTS = 16
        const val WATER_ACK_INTERVAL_MS = 1_000L
    }

    private fun handoffFailure(detail: String, canRetry: Boolean) {
        _state.update {
            it.copy(
                call = it.call?.copy(
                    phase = CallPhase.Ready,
                    payment = PaymentHandoff(stage = PaymentStage.Failed, detail = detail, canRetry = canRetry),
                ),
            )
        }
        snack(detail, SnackbarKind.Error)
    }

    private fun setHandoff(orderNo: String?, stage: PaymentStage, detail: String?) {
        _state.update {
            it.copy(
                call = it.call?.copy(
                    payment = PaymentHandoff(
                        stage = stage,
                        detail = detail,
                        orderNo = orderNo,
                        canRetry = stage == PaymentStage.Failed || stage == PaymentStage.Unknown,
                    ),
                ),
            )
        }
    }

    private fun updateCallPhase(phase: CallPhase) = _state.update {
        it.copy(call = it.call?.copy(phase = phase))
    }

    private fun categoryCodeOf(kind: DeviceKind): String = when (kind) {
        DeviceKind.WasherDryer -> "00"
        DeviceKind.Water -> "04"
        DeviceKind.Shower -> "08"
        DeviceKind.HairDryer -> "03"
    }

    override fun retryPayment() {
        val payment = _state.value.call?.payment ?: return
        val orderNo = payment.orderNo
        if (orderNo == null) {
            startCall()
            return
        }
        viewModelScope.launch {
            when (val result = container.officialGateway.verifyOrder(orderNo, PayChannel.ALIPAY)) {
                is Outcome.Failure -> _state.update {
                    it.copy(
                        call = it.call?.copy(
                            payment = payment.copy(
                                stage = PaymentStage.Unknown,
                                detail = "查询支付结果失败：" + result.error.message + "。请先核对订单，勿重复付款",
                                canRetry = true,
                            ),
                        ),
                    )
                }
                is Outcome.Success -> if (
                    PaymentHandoffPolicy.afterVerifiedOrder(result.value.paid) == VerifiedOrderAction.ConfirmPaidAndStartDevice
                ) {
                    onAuthoritativePaid(orderNo)
                } else {
                    _state.update {
                        it.copy(
                            call = it.call?.copy(
                                payment = payment.copy(
                                    stage = PaymentStage.AwaitingConfirmation,
                                    detail = "服务端暂未确认支付，可稍后重试核对；勿重复付款",
                                    canRetry = true,
                                ),
                            ),
                        )
                    }
                }
            }
        }
    }

    override fun requestAddDeviceToHome() {
        val call = _state.value.call ?: return
        openAddDevice(call.device)
    }

    override fun acknowledgePayment() = _state.update {
        it.copy(call = it.call?.copy(payment = null))
    }

    // ---------------------------------------------------------------------------------------
    // orders
    // ---------------------------------------------------------------------------------------

    override fun refreshOrders() {
        if (container.sessionRepository.session.value == null) {
            // Orders come from the server, so unbound means "nothing to show", not an error.
            _state.update { it.copy(orders = OrdersState()) }
            snack("登录胖乖账号后可查看订单", SnackbarKind.Warning)
            return
        }
        val account = scopeKey()
        _state.update { it.copy(orders = it.orders.copy(refreshing = true, error = null)) }
        viewModelScope.launch { refreshOrdersFor(account) }
    }

    override fun loadMoreOrders() {
        if (!_state.value.orders.canLoadMore) return
        visibleOrderLimit += 20
        val account = scopeKey()
        viewModelScope.launch { refreshOrdersFor(account) }
    }

    private suspend fun refreshOrdersFor(account: String) {
        when (val result = container.orderRepository.refresh(account)) {
            is Outcome.Failure -> _state.update {
                it.copy(
                    orders = it.orders.copy(
                        refreshing = false,
                        loading = false,
                        offline = result.error is AppError.Network || result.error is AppError.Timeout,
                        error = UiMessage(result.error.message, detail = result.error.kind, retryLabel = "重试"),
                    ),
                )
            }
            is Outcome.Success -> _state.update {
                it.copy(orders = it.orders.copy(refreshing = false, loading = false, error = null))
            }
        }
    }

    private suspend fun refreshOrders(initial: Boolean) {
        val account = container.sessionRepository.session.value?.accountKey ?: return
        if (initial) _state.update { it.copy(orders = it.orders.copy(loading = true)) }
        refreshOrdersFor(account)
    }

    // ---------------------------------------------------------------------------------------
    // profile / settings
    // ---------------------------------------------------------------------------------------

    override fun setThemeMode(mode: ThemeMode) {
        _state.update { it.copy(themeMode = mode, dark = resolveDark(mode)) }
        viewModelScope.launch { container.settingsStore.setThemeMode(mode.name.lowercase()) }
    }

    override fun setReduceMotion(enabled: Boolean) {
        reduceMotion = enabled
        _state.update { it.copy(reduceMotion = enabled) }
    }

    override fun syncNow() {
        _state.update {
            it.copy(profile = it.profile.copy(sync = it.profile.sync.copy(state = SyncState.Syncing)))
        }
        viewModelScope.launch { syncQuietly(manual = true) }
    }

    private suspend fun syncQuietly(manual: Boolean = false) {
        val auth = container.upstreamAuthRepository.snapshot()
        if (!auth.loggedIn) {
            // Not logged in is not "sync failed"; the card says how to enable sync.
            _state.update {
                it.copy(
                    profile = it.profile.copy(
                        sync = SyncStatus(state = SyncState.Idle, enabled = false, reason = "登录胖乖账号后可同步"),
                    ),
                )
            }
            if (manual) snack("请先登录胖乖账号", SnackbarKind.Warning)
            return
        }
        // Gate on the real session, not on a cached flag: a revoked session leaves the flag stale.
        if (container.sessionRepository.session.value == null) {
            // Exactly one attempt per user action: no retry loop while the backend is down.
            when (val link = container.upstreamAuthRepository.ensureCommunityLink()) {
                is CommunityLinkResult.Failed -> {
                    _state.update {
                        it.copy(
                            profile = it.profile.copy(
                                sync = it.profile.sync.copy(
                                    state = SyncState.Idle,
                                    enabled = false,
                                    reason = container.upstreamAuthRepository.snapshot().communityMessage
                                        ?: "社区同步暂不可用",
                                    communityLinkMessage = container.upstreamAuthRepository.snapshot().communityMessage,
                                ),
                            ),
                        )
                    }
                    if (manual) {
                        snack("已登录胖乖；社区同步暂不可用：" + link.reason, SnackbarKind.Warning, actionLabel = "重试")
                    }
                    return
                }
                else -> Unit
            }
        }
        if (container.sessionRepository.session.value == null) {
            _state.update {
                it.copy(
                    profile = it.profile.copy(
                        sync = it.profile.sync.copy(
                            state = SyncState.Idle,
                            enabled = false,
                            reason = "社区同步暂不可用：连接尚未建立",
                        ),
                    ),
                )
            }
            return
        }
        val result = container.syncCoordinator.syncNow()
        when (result) {
            is Outcome.Failure -> _state.update {
                it.copy(
                    profile = it.profile.copy(
                        sync = it.profile.sync.copy(state = SyncState.Error, message = result.error.message),
                    ),
                )
            }
            is Outcome.Success -> {
                val pending = container.syncCoordinator.pendingCount()
                _state.update {
                    it.copy(
                        profile = it.profile.copy(
                            sync = SyncStatus(
                                state = if (pending > 0) SyncState.Syncing else SyncState.Synced,
                                lastSyncedLabel = PangGuaiUiMapper.relativeLabel(time.nowMillis()),
                                pendingCount = pending,
                            ),
                        ),
                    )
                }
                if (manual) snack("同步完成", SnackbarKind.Success)
                refreshHome()
            }
        }
    }

    override fun requestUnbindAccount() {
        val account = _state.value.profile.account
        if (account.binding != AccountBinding.Bound) {
            snack("当前未登录胖乖账号", SnackbarKind.Warning)
            return
        }
        confirm(
            title = "退出登录",
            message = "将退出胖乖账号并清除本机保存的登录令牌，本地记录保留。",
            confirmLabel = "退出登录",
            action = ConfirmAction.UnbindAccount(account.nickname),
        )
    }

    override fun checkForUpdate() {
        viewModelScope.launch {
            when (val result = container.updateRepository.check()) {
                is Outcome.Failure -> fail(result.error, "检查更新失败")
                is Outcome.Success -> {
                    val update = result.value
                    pendingRelease = update.release
                    _state.update {
                        it.copy(
                            profile = it.profile.copy(
                                updateAvailable = update.updateAvailable,
                                updateLabel = update.release?.let { release -> "新版本 ${release.versionName}" },
                            ),
                        )
                    }
                    if (update.updateAvailable && update.release != null) {
                        snack(
                            "发现新版本 ${update.release.versionName}（${update.release.sizeBytes / 1024} KB）",
                            SnackbarKind.Warning,
                            actionLabel = "下载更新",
                        )
                    } else {
                        snack("已是最新版本", SnackbarKind.Success)
                    }
                }
            }
        }
    }

    /** Downloads and verifies the pending release; progress is surfaced in `updateLabel`. */
    private fun downloadUpdate(release: UpdateRelease) {
        _state.update { it.copy(profile = it.profile.copy(updateLabel = "正在下载 0%")) }
        viewModelScope.launch {
            val result = container.updateRepository.download(release) { read, total ->
                if (total > 0) {
                    val percent = (read * 100 / total).toInt().coerceIn(0, 100)
                    _state.update { it.copy(profile = it.profile.copy(updateLabel = "正在下载 $percent%")) }
                }
            }
            when (result) {
                is Outcome.Failure -> {
                    downloadedApk = null
                    _state.update {
                        it.copy(profile = it.profile.copy(updateLabel = "下载失败：" + result.error.message))
                    }
                    snack("更新下载失败：" + result.error.message, SnackbarKind.Error)
                }
                is Outcome.Success -> {
                    downloadedApk = result.value
                    _state.update {
                        it.copy(profile = it.profile.copy(updateLabel = "安装包已校验，可安装"))
                    }
                    snack("安装包已通过 SHA-256 与签名校验", SnackbarKind.Success, actionLabel = "安装")
                }
            }
        }
    }

    /** Hands the verified APK to the system installer; the user confirms the install. */
    private fun installDownloaded() {
        val apk = downloadedApk ?: return
        when (val result = container.androidHost.installApk(apk)) {
            is Outcome.Failure -> snack(result.error.message, SnackbarKind.Warning)
            is Outcome.Success -> {
                downloadedApk = null
                snack("已交给系统安装器，请确认安装", SnackbarKind.Neutral)
            }
        }
    }

    /**
     * Explicit Alipay signing (免密/代扣) entry: `alipay/isSign` → `alipay/signUrl` → the URL query
     * becomes `sign_params` for `OpenAuthTask(BizType.Deduct)`. The UI can call this from the
     * settings/profile area; without upstream secrets it fails closed with a readable reason.
     */
    fun requestAgreementSign() {
        if (!container.officialGateway.isConfigured) {
            snack("未配置上游签名密钥（appSecret），无法发起免密签约", SnackbarKind.Warning)
            return
        }
        viewModelScope.launch {
            when (val signed = container.officialGateway.agreementSigned()) {
                is Outcome.Failure -> snack("查询签约状态失败：" + signed.error.message, SnackbarKind.Error)
                is Outcome.Success -> {
                    if (signed.value) {
                        snack("已开通免密支付", SnackbarKind.Success)
                        return@launch
                    }
                    when (val url = container.officialGateway.agreementSignUrl()) {
                        is Outcome.Failure -> snack("获取签约链接失败：" + url.error.message, SnackbarKind.Error)
                        is Outcome.Success -> {
                            val params = url.value.substringAfter('?', "")
                            if (params.isBlank()) {
                                snack("签约链接缺少参数，无法拉起签约", SnackbarKind.Error)
                                return@launch
                            }
                            when (val result = container.alipayBridge.signDeduct(params)) {
                                is Outcome.Failure -> snack("签约失败：" + result.error.message, SnackbarKind.Error)
                                is Outcome.Success -> snack(
                                    if (result.value.succeeded) {
                                        "免密签约完成"
                                    } else {
                                        "签约未完成（code=" + result.value.code + "）"
                                    },
                                    if (result.value.succeeded) SnackbarKind.Success else SnackbarKind.Warning,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun signOut() {
        viewModelScope.launch { signOutInternal() }
    }

    /**
     * Single sign-out path: clear both auth halves, drop the cached scope and every collector, wipe
     * the account-specific UI state, then re-observe the guest scope.
     */
    private suspend fun signOutInternal() {
        container.androidHost.cancelLoginCaptcha()
        container.upstreamAuthRepository.signOut()
        activeAccountKey = null
        lastUpstreamUid = null
        homeJob?.cancel()
        ordersJob?.cancel()
        historyJob?.cancel()
        lastHistory = emptyList()
        lastFolders = emptyMap()
        lastPlacements = emptyMap()
        deviceStates.clear()
        _state.update {
            it.copy(
                profile = it.profile.copy(
                    account = PangGuaiUiMapper.accountOf(identity = null, binding = AccountBinding.Unbound),
                    sync = SyncStatus(state = SyncState.Idle, enabled = false, reason = "登录胖乖账号后可同步"),
                ),
                home = it.home.copy(cells = emptyList(), accountLabel = null, openFolderId = null),
                history = it.history.copy(entries = emptyList()),
                orders = OrdersState(),
                login = LoginState(),
                call = null,
                route = PangGuaiRoute.Root,
                snackbar = null,
                dialogs = it.dialogs.copy(confirm = null),
            )
        }
        // Back to the guest scope so new rows cannot land under the account that just signed out.
        observeHome(scopeKey())
        refreshOrders(initial = true)
        snack("已退出登录", SnackbarKind.Success)
    }

    // ---------------------------------------------------------------------------------------
    // login
    // ---------------------------------------------------------------------------------------

    override fun updateLoginPhone(phone: String) = _state.update {
        it.copy(login = it.login.copy(phone = phone.filter { ch -> ch.isDigit() }.take(11), error = null, hint = null))
    }

    override fun updateLoginCode(code: String) = _state.update {
        it.copy(login = it.login.copy(code = code.filter { ch -> ch.isDigit() }.take(8), error = null))
    }

    override fun updateLoginIdentifier(identifier: String) = updateLoginPhone(identifier)

    override fun updateLoginPassword(password: String) = updateLoginCode(password)

    override fun togglePasswordVisible() = Unit

    /** Extra entry point for the code button (UI contract calls it once available). */
    override fun requestLoginCode() {
        val login = _state.value.login
        if (!login.phoneValid) {
            _state.update { it.copy(login = it.login.copy(error = "请输入正确的手机号")) }
            return
        }
        // Guard: one request at a time; never re-open the overlay while it is open or during the
        // resend cooldown.
        if (login.sendingCode || login.requiresCaptcha || login.resendCooldownSeconds > 0) return
        val phone = login.phone
        _state.update {
            it.copy(login = it.login.copy(sendingCode = true, error = null, hint = null, requiresCaptcha = false))
        }
        viewModelScope.launch {
            when (val result = container.upstreamAuthRepository.startLoginSms(phone)) {
                is LoginSmsResult.Sent -> markLoginCodeSent()
                is LoginSmsResult.CaptchaRequired -> {
                    _state.update {
                        it.copy(
                            login = it.login.copy(
                                sendingCode = false,
                                requiresCaptcha = true,
                                hint = "请完成安全验证，通过后会自动发送验证码",
                            ),
                        )
                    }
                    launchLoginCaptcha(phone)
                }
                is LoginSmsResult.Failed -> _state.update {
                    it.copy(
                        login = it.login.copy(
                            sendingCode = false,
                            requiresCaptcha = false,
                            error = result.error.message,
                        ),
                    )
                }
            }
        }
    }

    /** Opens the Ali Cloud captcha overlay; a missing Activity is reported instead of hanging. */
    private fun launchLoginCaptcha(phone: String) {
        val started = container.androidHost.startLoginCaptcha { outcome ->
            onLoginCaptchaResult(phone, outcome)
        }
        if (!started) {
            _state.update {
                it.copy(
                    login = it.login.copy(
                        sendingCode = false,
                        requiresCaptcha = false,
                        error = "无法启动安全验证，请稍后重试",
                    ),
                )
            }
        }
    }

    /**
     * Result of the captcha overlay: verified parameter, user dismissal, or a retryable failure
     * (SDK error / empty parameter / init timeout). In every non-verified case the button becomes
     * clickable again with an accurate message.
     */
    internal fun onLoginCaptchaResult(phone: String, outcome: CaptchaOutcome) {
        val state = _state.value
        // Stale callback: the user left the login page or changed the phone number meanwhile.
        if (state.route != PangGuaiRoute.Login || state.login.phone != phone) return
        when (outcome) {
            is CaptchaOutcome.UserDismissed -> {
                _state.update {
                    it.copy(
                        login = it.login.copy(
                            sendingCode = false,
                            requiresCaptcha = false,
                            hint = "安全验证已取消，可重新获取",
                        ),
                    )
                }
                return
            }
            is CaptchaOutcome.Failed -> {
                _state.update {
                    it.copy(
                        login = it.login.copy(
                            sendingCode = false,
                            requiresCaptcha = false,
                            error = outcome.message,
                        ),
                    )
                }
                return
            }
            is CaptchaOutcome.Verified -> Unit
        }
        val captchaVerifyParam = (outcome as CaptchaOutcome.Verified).param
        _state.update {
            it.copy(login = it.login.copy(sendingCode = true, requiresCaptcha = true, hint = "正在验证并发送验证码…"))
        }
        viewModelScope.launch {
            when (val result = container.upstreamAuthRepository.completeLoginCaptcha(phone, captchaVerifyParam)) {
                is LoginSmsResult.Sent -> markLoginCodeSent()
                is LoginSmsResult.CaptchaRequired -> _state.update {
                    it.copy(login = it.login.copy(sendingCode = false, requiresCaptcha = false, error = "安全验证未通过，请重试"))
                }
                is LoginSmsResult.Failed -> _state.update {
                    it.copy(
                        login = it.login.copy(
                            sendingCode = false,
                            requiresCaptcha = false,
                            error = if (result.captchaRejected) "安全验证未通过，请重试" else result.error.message,
                        ),
                    )
                }
            }
        }
    }

    /** Marks "code sent" and releases the cooldown after 60 s so a resend is possible again. */
    private fun markLoginCodeSent() {
        cooldownGeneration += 1
        val generation = cooldownGeneration
        _state.update {
            it.copy(
                login = it.login.copy(
                    sendingCode = false,
                    requiresCaptcha = false,
                    hint = "验证码已发送",
                    resendCooldownSeconds = 60,
                ),
            )
        }
        viewModelScope.launch {
            kotlinx.coroutines.delay(60_000)
            _state.update { current ->
                // Only the timer that belongs to the latest send may clear the countdown.
                if (cooldownGeneration == generation) {
                    current.copy(login = current.login.copy(resendCooldownSeconds = 0))
                } else {
                    current
                }
            }
        }
    }

    override fun submitLogin() {
        val login = _state.value.login
        if (!login.canSubmit) {
            _state.update { it.copy(login = it.login.copy(error = "请检查手机号与验证码")) }
            return
        }
        _state.update { it.copy(login = it.login.copy(submitting = true, error = null)) }
        viewModelScope.launch {
            when (val result = container.upstreamAuthRepository.login(login.phone, login.code)) {
                is Outcome.Failure -> _state.update {
                    it.copy(login = it.login.copy(submitting = false, error = result.error.message, requiresCaptcha = requiresCaptcha(result.error)))
                }
                is Outcome.Success -> {
                    _state.update {
                        it.navigate(PangGuaiRoute.Root)
                            .copy(login = LoginState(hint = "登录成功", code = ""))
                    }
                    snack("已登录胖乖账号", SnackbarKind.Success)
                    refreshProfile()
                    refreshHome()
                    refreshOrders(initial = true)
                    // Community exchange runs behind the login; failure only limits sync.
                    launch {
                        when (val link = container.upstreamAuthRepository.ensureCommunityLink()) {
                            is CommunityLinkResult.Failed -> snack(
                                "已登录胖乖；社区同步暂不可用：" + link.reason,
                                SnackbarKind.Warning,
                                actionLabel = "重试",
                            )
                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // global
    // ---------------------------------------------------------------------------------------

    override fun dismissSnackbar() = _state.update { it.copy(snackbar = null) }

    override fun onSnackbarAction() {
        val message = _state.value.snackbar
        _state.update { it.copy(snackbar = null) }
        when {
            downloadedApk != null -> installDownloaded()
            pendingRelease != null && message?.actionLabel == "下载更新" ->
                pendingRelease?.let(::downloadUpdate)
            message != null -> refreshOrders()
        }
    }

    // ---------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------

    private suspend fun refreshProfile() {
        val auth = container.upstreamAuthRepository.snapshot()
        val binding = if (auth.loggedIn) AccountBinding.Bound else AccountBinding.Unbound
        val account = PangGuaiUiMapper.accountOf(identity = auth.identity, binding = binding)
        val pending = runCatching { container.syncCoordinator.pendingCount() }.getOrDefault(0)
        _state.update {
            it.copy(
                profile = it.profile.copy(
                    account = account,
                    upstream = UpstreamConfig(
                        configured = container.officialGateway.isConfigured,
                        message = if (container.officialGateway.isConfigured) null else "未配置上游访问密钥（appSecret），登录与设备操作不可用",
                    ),
                    sync = it.profile.sync.copy(
                        state = if (!auth.loggedIn) SyncState.Idle else it.profile.sync.state,
                        enabled = auth.communityLinked,
                        reason = when {
                            !auth.loggedIn -> "登录胖乖账号后可同步"
                            !auth.communityLinked -> auth.communityMessage ?: "社区同步暂不可用"
                            else -> null
                        },
                        communityLinkMessage = auth.communityMessage,
                        pendingCount = pending,
                    ),
                ),
            )
        }
    }

    private suspend fun refreshHome() {
        val account = scopeKey()
        val folders = container.libraryRepository.observeFolders(account).first()
        val placements = container.libraryRepository.observePlacements(account).first()
        applyHome(folders, placements)
    }

    private suspend fun recordVisit(placement: Placement) {
        val account = scopeKey()
        container.libraryRepository.recordVisit(
            accountKey = account,
            deviceKey = placement.deviceKey,
            rawName = placement.rawName,
            deviceTypeToken = placement.deviceTypeToken,
        )
        container.libraryRepository.touchLastSeen(account, placement.uuid)
    }

    private fun findPlacement(deviceId: String): Placement? {
        for (cell in _state.value.home.cells) {
            when (cell) {
                is HomeCell.Folder -> cell.folder.devices.firstOrNull { it.id == deviceId }?.let { device ->
                    return placementOf(device)
                }
                is HomeCell.DeviceCell -> if (cell.device.id == deviceId) return placementOf(cell.device)
            }
        }
        return null
    }

    private fun placementOf(device: Device): Placement? = lastPlacements[device.id]

    private var lastPlacements: Map<String, Placement> = emptyMap()
    private var lastHistory: List<DomainHistoryEntry> = emptyList()
    private var lastFolders: Map<String, io.github.luotianhao21.pangguai.community.domain.home.Folder> = emptyMap()

    /**
     * `onHome` is derived from the live placement set every time either side changes, so the
     * history badge can never disagree with the home grid.
     */
    private fun emitHistory() {
        val onHomeKeys = lastPlacements.values.map { it.deviceKey }.toSet()
        val mapped = lastHistory.map { entry ->
            PangGuaiUiMapper.historyOf(entry, onHome = onHomeKeys.contains(entry.deviceKey))
        }
        _state.update { it.copy(history = it.history.copy(entries = mapped)) }
    }

    private fun isOnHome(deviceKey: String): Boolean =
        lastPlacements.values.any { it.deviceKey == deviceKey }

    private fun findFolder(folderId: String) = _state.value.home.cells
        .filterIsInstance<HomeCell.Folder>()
        .firstOrNull { it.folder.id == folderId }
        ?.folder

    private fun deviceTypeTokenOf(kind: DeviceKind): String = when (kind) {
        DeviceKind.WasherDryer -> DeviceType.WASH_DRY.token
        DeviceKind.Water -> DeviceType.WATER.token
        DeviceKind.Shower -> DeviceType.SHOWER.token
        DeviceKind.HairDryer -> DeviceType.DRYER.token
    }

    private fun resolveDark(mode: ThemeMode): Boolean = when (mode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> container.systemDark()
    }

}
