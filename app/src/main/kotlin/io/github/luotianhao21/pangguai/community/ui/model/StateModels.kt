package io.github.luotianhao21.pangguai.community.ui.model

import androidx.compose.runtime.Immutable

/** 通用错误载荷。UI 只呈现 [message]，[detail] 折叠在“详情”里，绝不伪造成功。 */
@Immutable
data class UiMessage(
    val message: String,
    val detail: String? = null,
    val retryLabel: String? = null,
)

// ---------------------------------------------------------------------------------------------
// 主页 / 历史
// ---------------------------------------------------------------------------------------------

/**
 * @param cells 根列表，顺序即用户排序结果。
 * @param openFolderId 当前打开的文件夹（单层），null 表示根视图。
 * @param syncing 顶部是否显示同步中转圈（静默同步，不阻塞交互）。
 */
@Immutable
data class HomeState(
    val cells: List<HomeCell> = emptyList(),
    val openFolderId: String? = null,
    val accountLabel: String? = null,
    val loading: Boolean = false,
    val syncing: Boolean = false,
    val error: UiMessage? = null,
    val dragHint: String? = null,
) {
    /** 打开中的文件夹；找不到（已被删除）时返回 null，界面自动回根视图。 */
    val openFolder: DeviceFolder?
        get() = openFolderId?.let { id -> cells.filterIsInstance<HomeCell.Folder>().firstOrNull { it.folder.id == id }?.folder }

    /** 根列表里的所有文件夹，供“添加到首页”的树形选择使用。 */
    val folders: List<DeviceFolder>
        get() = cells.filterIsInstance<HomeCell.Folder>().map { it.folder }

    /** 根列表里的所有设备 id，用于判断历史条目是否已在首页。 */
    val rootDeviceIds: Set<String>
        get() = cells.filterIsInstance<HomeCell.DeviceCell>().map { it.device.id }.toSet()

    /**
     * 设备是否已在首页：根网格与文件夹内都算。
     * 历史条目的 `onHome`、调用页的“已添加”、添加弹窗的确认按钮都以此为准，
     * 避免上游/缓存里的 onHome 标记过期导致重复添加（审计 P0-1/P1-4）。
     */
    fun containsDevice(deviceId: String): Boolean = cells.any { cell ->
        when (cell) {
            is HomeCell.DeviceCell -> cell.device.id == deviceId
            is HomeCell.Folder -> cell.folder.devices.any { it.id == deviceId }
        }
    }

    val isEmpty: Boolean get() = cells.isEmpty()
}

/** 历史记录的一条：进入调用页即记账，[onHome] 表示该设备当前是否已在首页。 */
@Immutable
data class HistoryEntry(
    val device: Device,
    val lastUsedLabel: String,
    val usedCount: Int = 1,
    val onHome: Boolean = false,
)

@Immutable
data class HistoryState(
    val entries: List<HistoryEntry> = emptyList(),
    val loading: Boolean = false,
    val error: UiMessage? = null,
) {
    val isEmpty: Boolean get() = entries.isEmpty()
}

// ---------------------------------------------------------------------------------------------
// 订单 / 支付交接
// ---------------------------------------------------------------------------------------------

/**
 * 订单与支付交接状态。五个值全部来自真实回执，UI 不允许把 [Unknown] 显示成成功。
 */
enum class OrderStatus(val label: String) {
    Pending(label = "待确认"),
    Processing(label = "处理中"),
    Success(label = "成功"),
    Failed(label = "失败"),
    Unknown(label = "未知"),
}

@Immutable
data class OrderItem(
    val id: String,
    val deviceName: String,
    val kind: DeviceKind,
    val startedLabel: String,
    val durationLabel: String,
    val amountYuan: String,
    val status: OrderStatus,
    val paymentLabel: String? = null,
    val failureReason: String? = null,
    val orderNo: String? = null,
)

@Immutable
data class MonthlySummary(
    val monthLabel: String,
    val orderCount: Int,
    val totalAmountYuan: String,
    val successCount: Int = 0,
)

@Immutable
data class OrdersState(
    val summary: MonthlySummary = MonthlySummary("本月", 0, "0.00"),
    val items: List<OrderItem> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: UiMessage? = null,
    val offline: Boolean = false,
    val canLoadMore: Boolean = false,
) {
    val isEmpty: Boolean get() = items.isEmpty() && !loading && error == null
}

/**
 * 支付宝交接阶段。
 *
 * 与逆向报告对齐：客户端只负责把支付结果交给服务端核验，界面不得在本地把“拉起支付宝成功”
 * 写成“支付成功”。因此这里的词表是固定的四态：
 * 待服务端确认 → 已确认 / 失败 / 未知。
 */
enum class PaymentStage(val label: String) {
    AwaitingConfirmation(label = "待服务端确认"),
    Confirmed(label = "已确认"),
    Failed(label = "失败"),
    Unknown(label = "未知"),
}

/**
 * 支付宝交接状态。[canRetry] 只在失败/未知时为 true；
 * [detail] 保留原始回执摘要，方便用户判断是账号、网络还是上游的问题。
 */
@Immutable
data class PaymentHandoff(
    val channelLabel: String = "支付宝",
    val stage: PaymentStage = PaymentStage.AwaitingConfirmation,
    val detail: String? = null,
    val orderNo: String? = null,
    val canRetry: Boolean = false,
)

// ---------------------------------------------------------------------------------------------
// 我的 / 外观 / 同步
// ---------------------------------------------------------------------------------------------

/**
 * 账号登录状态（以上游胖乖登录为准，与社区同步连接无关）。
 *
 * “登录”与“社区同步是否可用”是两件事：社区后端暂时连不上时账号仍是已登录，
 * 只由 [SyncStatus.enabled]/[SyncStatus.reason] 表达同步受限。
 */
enum class AccountBinding(val label: String) {
    Unbound(label = "未登录"),
    Bound(label = "已登录"),
    Expired(label = "登录已过期"),
    }

@Immutable
data class AccountInfo(
    val nickname: String,
    val maskedPhone: String,
    val avatarInitial: String,
    val binding: AccountBinding = AccountBinding.Unbound,
)

/**
 * 上游访问配置状态。
 *
 * 当前构建没有配置上游密钥/网关时，界面必须如实说明“未配置上游访问”，
 * 引导用户登录账号或等待配置，而不是让列表看起来“在线但没数据”。
 */
@Immutable
data class UpstreamConfig(
    val configured: Boolean = false,
    val message: String? = null,
)

enum class SyncState(val label: String) {
    Idle(label = "未同步"),
    Syncing(label = "同步中"),
    Synced(label = "已同步"),
    Offline(label = "离线"),
    Error(label = "同步失败"),
}

@Immutable
data class SyncStatus(
    val state: SyncState = SyncState.Idle,
    val lastSyncedLabel: String? = null,
    val pendingCount: Int = 0,
    val message: String? = null,
    /** 社区连接是否可用；false 表示已登录但社区同步暂不可用，而不是登录失败。 */
    val enabled: Boolean = true,
    /** 同步不可用/受限时给用户看的原因（可恢复）。 */
    val reason: String? = null,
    /** 社区交换失败时的完整提示，用于同步卡片的“重试”说明。 */
    val communityLinkMessage: String? = null,
    )

enum class ThemeMode(val label: String) {
    System(label = "跟随系统"),
    Light(label = "浅色"),
    Dark(label = "深色"),
}

@Immutable
data class AppearanceState(
    val themeMode: ThemeMode = ThemeMode.System,
    val reduceMotion: Boolean = false,
    /** 系统无障碍层给出的“减少动效”请求；UI 侧取它与用户开关的“或”。 */
    val systemReduceMotion: Boolean = false,
) {
    /** 实际生效的减少动效值。 */
    val effectiveReduceMotion: Boolean get() = reduceMotion || systemReduceMotion
}

@Immutable
data class ProfileState(
    val account: AccountInfo,
    val sync: SyncStatus = SyncStatus(),
    val appearance: AppearanceState = AppearanceState(),
    val upstream: UpstreamConfig = UpstreamConfig(),
    val appVersion: String = "0.0.0",
    val updateAvailable: Boolean = false,
    val updateLabel: String? = null,
    val unsignedInHint: String? = null,
)

// ---------------------------------------------------------------------------------------------
    // 账号登录
// ---------------------------------------------------------------------------------------------

/**
 * 登录 / 注册草稿：手机号 + 短信验证码。
 *
 * 与官方登录流程一致：`captcha/isNeedCaptcha` 预检 →（必要时）阿里云滑块 →
 * `captcha/checkCaptchaValid`（`data.result` 必须为 true）→ `common/sms/sendCode/captcha` 下发短信码
 * → `user/reg` 完成登录/注册合一（channel, phone, verify）。旧的 `user/smsCode` 是登录态换手机接口，
 * 登录流程不再使用。
 * 客户端不保存密码；验证码只在本机内存短暂停留，提交后由核心层清空，本项目服务端不接收。
 *
 * [resendCooldownSeconds] 由核心层在发码成功后写入服务端冷却（例如 60），UI 只负责逐秒递减展示。
 * [requiresCaptcha] 表示上游要求先完成阿里云安全验证：此时不静默重试，界面提示用户完成验证，
 * 验证参数只在内存中交给核心层，通过后才发码。
 */
@Immutable
data class LoginState(
    val phone: String = "",
    val code: String = "",
    val sendingCode: Boolean = false,
    val submitting: Boolean = false,
    val resendCooldownSeconds: Int = 0,
    /** 发码成功的提示（例如“验证码已发送”），与 [error] 互斥。 */
    val hint: String? = null,
    val error: String? = null,
    /** 上游网关不可达 / 未配置时的引导文案。 */
    val blockedReason: String? = null,
    val requiresCaptcha: Boolean = false,
) {
    val phoneValid: Boolean get() = PHONE_PATTERN.matches(phone)

    val codeValid: Boolean get() = code.length in CODE_MIN_LENGTH..CODE_MAX_LENGTH

    /** 发码前置条件：手机号合法、不在发送中、冷却已过、上游可用。 */
    val canRequestCode: Boolean
        get() = phoneValid && !sendingCode && resendCooldownSeconds <= 0 && blockedReason == null

    /** 提交前置条件：手机号与验证码都合法、不在提交中、上游可用。 */
    val canSubmit: Boolean
        get() = phoneValid && codeValid && !submitting && blockedReason == null

    companion object {
        /** 中国大陆手机号：1 开头、第二位 3–9、共 11 位。 */
        val PHONE_PATTERN = Regex("^1[3-9]\\d{9}$")
        const val CODE_MIN_LENGTH = 4
        const val CODE_MAX_LENGTH = 8
    }
}

// ---------------------------------------------------------------------------------------------
// 扫码
// ---------------------------------------------------------------------------------------------

enum class ScanPhase {
    Idle,
    RequestingPermission,
    PermissionDenied,
    Scanning,
    Analyzing,
    NoResult,
    Error,
    Found,
}

@Immutable
data class ScanState(
    val phase: ScanPhase = ScanPhase.Idle,
    val torchOn: Boolean = false,
    val torchAvailable: Boolean = true,
    val hint: String? = null,
    val error: UiMessage? = null,
    val albumBusy: Boolean = false,
    val recognition: ScanRecognition? = null,
    /** 相机不可用（例如模拟器无摄像头）时的可读说明，界面降级为相册入口，而不是假取景。 */
    val cameraUnavailableReason: String? = null,
)

// ---------------------------------------------------------------------------------------------
// 设备调用页
// ---------------------------------------------------------------------------------------------

enum class CallPhase(val label: String) {
    Loading(label = "加载中"),
    Ready(label = "可操作"),
    Starting(label = "启动中"),
    Running(label = "进行中"),
    Finished(label = "已结束"),
    Error(label = "加载失败"),
}

@Immutable
data class CallAction(
    val id: String,
    val label: String,
    /** 该项目的价格文案（例如“¥4.00”）。来自上游 sku，缺省时回落到 [CallSession.priceLabel]。 */
    val priceLabel: String? = null,
    /** 该项目的时长文案（例如“35 分钟”）。缺省时回落到 [CallSession.durationLabel]。 */
    val durationLabel: String? = null,
    val enabled: Boolean = true,
    val disabledReason: String? = null,
    val primary: Boolean = false,
    val busy: Boolean = false,
)

/**
 * 调用页数据。所有金额、时长、项目名都来自服务端/核心层；UI 不推算价格。
 */
@Immutable
data class CallSession(
    val device: Device,
    val phase: CallPhase = CallPhase.Loading,
    /** 设备能力清单（例如“冷水洗”“60℃ 烘干”“扫码出水”），来自上游设备详情。 */
    val capabilities: List<String> = emptyList(),
    val projectLabel: String? = null,
    val priceLabel: String? = null,
    val durationLabel: String? = null,
    val remainingSeconds: Int? = null,
    val progress: Float? = null,
    val actions: List<CallAction> = emptyList(),
    val selectedActionId: String? = null,
    val error: UiMessage? = null,
    val payment: PaymentHandoff? = null,
    val addedToHome: Boolean = false,
    val refreshing: Boolean = false,
) {
    /** 当前选中的项目；为空表示尚未选择。 */
    val selectedAction: CallAction?
        get() = actions.firstOrNull { it.id == selectedActionId }

    /**
     * 摘要必须与选中项一致：选中项自带价格/时长时用它的，否则回落会话默认值。
     * 这样切换项目后，“项目与价格”卡片不会还显示上一个项目的价格（审计 P1-3）。
     */
    val effectiveProjectLabel: String?
        get() = selectedAction?.label ?: projectLabel

    val effectivePriceLabel: String?
        get() = selectedAction?.priceLabel ?: priceLabel

    val effectiveDurationLabel: String?
        get() = selectedAction?.durationLabel ?: durationLabel
}

// ---------------------------------------------------------------------------------------------
// 弹窗 / 底部面板 / 轻提示
// ---------------------------------------------------------------------------------------------

enum class FolderDraftMode { Create, Edit }

/** 新建 / 重命名文件夹的草稿。名称与图形都放在契约里，便于恢复输入态。 */
@Immutable
data class FolderDraft(
    val mode: FolderDraftMode,
    val folderId: String? = null,
    val name: String = "",
    val glyph: FolderGlyph = FolderGlyph.Heart,
    val error: String? = null,
    val submitting: Boolean = false,
)

/** 设备备注草稿。[originalName] 只读，界面必须原样显示。 */
@Immutable
data class DeviceNoteDraft(
    val deviceId: String,
    val originalName: String,
    val note: String = "",
    val kind: DeviceKind = DeviceKind.WasherDryer,
    val error: String? = null,
    val submitting: Boolean = false,
)

/** “添加到首页”的树形单选目标。 */
sealed interface AddDestination {
    data object HomeRoot : AddDestination
    data class Folder(val folderId: String) : AddDestination
}

@Immutable
data class FolderChoice(
    val id: String,
    val name: String,
    val glyph: FolderGlyph,
    val deviceCount: Int,
)

@Immutable
data class AddDeviceDraft(
    val device: Device,
    val note: String = "",
    val destination: AddDestination = AddDestination.HomeRoot,
    val folders: List<FolderChoice> = emptyList(),
    val error: String? = null,
    val submitting: Boolean = false,
)

/** 确认弹窗的动作负载，由核心层解释执行。 */
sealed interface ConfirmAction {
    data class DeleteFolder(val folderId: String) : ConfirmAction
    data class RemoveDeviceFromHome(val deviceId: String) : ConfirmAction
    data class DeleteHistoryEntry(val deviceId: String) : ConfirmAction
    data class UnbindAccount(val accountNickname: String) : ConfirmAction
}

@Immutable
data class ConfirmDraft(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val action: ConfirmAction,
    val destructive: Boolean = true,
    val submitting: Boolean = false,
)

@Immutable
data class DialogState(
    val folder: FolderDraft? = null,
    val deviceNote: DeviceNoteDraft? = null,
    val addDevice: AddDeviceDraft? = null,
    val confirm: ConfirmDraft? = null,
)

enum class SnackbarKind { Neutral, Success, Warning, Error }

@Immutable
data class SnackbarMessage(
    val id: Long,
    val text: String,
    val kind: SnackbarKind = SnackbarKind.Neutral,
    val actionLabel: String? = null,
)
