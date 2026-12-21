package io.github.luotianhao21.pangguai.community.ui.screens.call

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.DeviceGlyphTile
import io.github.luotianhao21.pangguai.community.ui.components.NoticeTone
import io.github.luotianhao21.pangguai.community.ui.components.PgErrorState
import io.github.luotianhao21.pangguai.community.ui.components.PgInfoRow
import io.github.luotianhao21.pangguai.community.ui.components.PgNotice
import io.github.luotianhao21.pangguai.community.ui.components.PgSkeleton
import io.github.luotianhao21.pangguai.community.ui.components.PgTopBar
import io.github.luotianhao21.pangguai.community.ui.components.StatusBadge
import io.github.luotianhao21.pangguai.community.ui.components.deviceColor
import io.github.luotianhao21.pangguai.community.ui.components.formatRemaining
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.CallAction
import io.github.luotianhao21.pangguai.community.ui.model.CallPhase
import io.github.luotianhao21.pangguai.community.ui.model.CallSession
import io.github.luotianhao21.pangguai.community.ui.model.DeviceRunState
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.model.PaymentHandoff
import io.github.luotianhao21.pangguai.community.ui.model.PaymentStage
import io.github.luotianhao21.pangguai.community.ui.theme.LocalReduceMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 设备调用页。
 *
 * 信息优先级：设备是谁 → 现在什么状态 → 能做什么、多少钱 → 订单/支付宝交接到哪一步。
 * 状态诚实：
 * - 未登录账号或上游未配置时，开始按钮禁用并给出原因，不伪造“已在线”；
 * - 支付宝只显示“待服务端确认 / 已确认 / 失败 / 未知”，本地不宣布成功；
 * - 价格、时长、项目名全部来自上游字段，UI 不做任何推算。
 */
@Composable
fun CallScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val session = state.call
    if (session == null) {
        Column(modifier = modifier.fillMaxSize()) {
            PgTopBar(title = "设备调用", onBack = actions::closeCall)
            CallSkeleton()
        }
        return
    }

    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = session.device.originalName,
            subtitle = buildString {
                append(session.device.kind.label)
                session.device.locationLabel?.let { append(" · ").append(it) }
            },
            onBack = actions::closeCall,
            actions = {
                // 已添加的判断不只看会话标记，也看真实首页成员关系，避免重复添加。
                val alreadyOnHome = session.addedToHome || state.home.containsDevice(session.device.id)
                TextButton(
                    text = if (alreadyOnHome) "已添加" else "添加",
                    onClick = actions::requestAddDeviceToHome,
                    enabled = !alreadyOnHome,
                    minHeight = PangGuaiSizes.touchTarget,
                )
            },
        )
        when (session.phase) {
            CallPhase.Loading -> CallSkeleton()
            CallPhase.Error -> PgErrorState(
                message = session.error?.message ?: "设备详情加载失败",
                detail = session.error?.detail,
                retryLabel = session.error?.retryLabel ?: "重试",
                onRetry = actions::refreshCall,
                modifier = Modifier.weight(1f),
            )

            else -> CallBody(state = state, session = session, actions = actions)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.CallBody(
    state: PangGuaiUiState,
    session: CallSession,
    actions: PangGuaiActions,
) {
    val profile = state.profile
    val unbound = profile.account.binding != AccountBinding.Bound
    val upstreamBlocked = !profile.upstream.configured

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = PangGuaiSpacing.pageHorizontal)
            .padding(top = PangGuaiSpacing.xs, bottom = PangGuaiSpacing.xxl),
        verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
    ) {
        DeviceStatusCard(session = session)

        if (unbound) {
            PgNotice(
                text = "请先登录胖乖账号后才能开始调用：设备状态与计费都以账号为凭据。",
                tone = NoticeTone.Warning,
                actionLabel = "去登录",
                onAction = actions::openLogin,
            )
        }
        if (upstreamBlocked) {
            PgNotice(
                text = "当前构建未配置上游访问，价格与剩余时间可能不是实时值；不会在本地伪造成功。",
                tone = NoticeTone.Warning,
            )
        }

        if (session.capabilities.isNotEmpty()) {
            SectionCard(title = "设备能力") {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    session.capabilities.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { capability ->
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(PangGuaiRadius.chip))
                                        .background(PangGuaiTheme.extra.brandSoft)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = capability,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = PangGuaiTheme.extra.brand,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        SectionCard(title = "项目与价格") {
            Column {
                // 摘要必须与选中项一致：切换项目后项目名/价格/时长同步变化（审计 P1-3）。
                val price = session.effectivePriceLabel
                PgInfoRow(label = "项目", value = session.effectiveProjectLabel ?: "上游未返回")
                PgInfoRow(
                    label = "价格",
                    value = price ?: "上游未返回",
                    valueColor = if (price != null) {
                        PangGuaiTheme.extra.money
                    } else {
                        MiuixTheme.colorScheme.onSurfaceContainerVariant
                    },
                    emphasis = price != null,
                )
                PgInfoRow(label = "时长", value = session.effectiveDurationLabel ?: "上游未返回")
                // 内部主键不直接展示：只露末 4 位，便于用户核对又能脱敏（审计 P2-5）。
                PgInfoRow(label = "设备编号", value = session.device.id.maskDeviceId())
                session.device.note?.takeIf { it.isNotBlank() }?.let {
                    PgInfoRow(label = "备注", value = it)
                    PgInfoRow(label = "原名", value = session.device.originalName)
                }
            }
        }

        SectionCard(title = "可用动作") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                session.actions.forEach { action ->
                    ActionRow(
                        action = action,
                        selected = action.id == session.selectedActionId,
                        onSelect = { actions.selectCallAction(action.id) },
                    )
                }
                val selected = session.actions.firstOrNull { it.id == session.selectedActionId }
                val blockedReason = when {
                    unbound -> "请先登录胖乖账号"
                    upstreamBlocked -> "上游访问未配置"
                    selected == null -> "请选择动作"
                    !selected.enabled -> selected.disabledReason ?: "该动作当前不可用"
                    session.phase == CallPhase.Starting -> "正在启动…"
                    session.phase == CallPhase.Running -> "进行中"
                    !session.device.status.canStart -> "设备当前${session.device.status.state.label}"
                    else -> null
                }
                Button(
                    onClick = actions::startCall,
                    enabled = blockedReason == null,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    minHeight = PangGuaiSizes.touchTarget,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = when {
                            session.phase == CallPhase.Starting -> "启动中…"
                            session.phase == CallPhase.Running -> "进行中"
                            selected == null -> "开始使用"
                            else -> "开始「${selected.label}」"
                        },
                        style = MiuixTheme.textStyles.button,
                    )
                }
                if (blockedReason != null) {
                    Text(
                        text = blockedReason,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    )
                }
            }
        }

        session.payment?.let { payment ->
            PaymentCard(payment = payment, onRetry = actions::retryPayment, onAcknowledge = actions::acknowledgePayment)
        }

        if (session.error != null) {
            PgNotice(
                text = session.error.message,
                tone = NoticeTone.Error,
                actionLabel = session.error.retryLabel ?: "重试",
                onAction = actions::refreshCall,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(
                text = if (session.refreshing) "刷新中…" else "刷新状态",
                onClick = actions::refreshCall,
                enabled = !session.refreshing,
                minHeight = PangGuaiSizes.touchTarget,
            )
        }
    }
}

@Composable
private fun DeviceStatusCard(session: CallSession) {
    val device = session.device
    val extra = PangGuaiTheme.extra
    val reduceMotion = LocalReduceMotion.current
    // 调用会话处于进行中时，以会话为准展示“使用中 + 会话剩余时间”：
    // 设备详情可能还是几秒前的缓存快照，不能让它把“正在使用”显示成“空闲”。
    val effectiveStatus = if (session.phase == CallPhase.Running && device.status.state != DeviceRunState.InUse) {
        device.status.copy(
            state = DeviceRunState.InUse,
            remainingSeconds = session.remainingSeconds ?: device.status.remainingSeconds,
            progress = session.progress ?: device.status.progress,
            updatedLabel = device.status.updatedLabel,
        )
    } else {
        device.status
    }
    val progress = (session.progress ?: device.status.progress ?: 0f).coerceIn(0f, 1f)
    val animatedProgress by animateFloatAsState(
        targetValue = progress,
        animationSpec = PangGuaiMotion.tweenSpec(PangGuaiMotion.slowMs, reduceMotion),
        label = "call-progress",
    )
    val remaining = formatRemaining(effectiveStatus.remainingSeconds)

    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PangGuaiRadius.card,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceGlyphTile(kind = device.kind, size = 56.dp, glyphSize = 32.dp)
                Spacer(Modifier.width(PangGuaiSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.displayName,
                        style = MiuixTheme.textStyles.title3,
                        color = MiuixTheme.colorScheme.onSurfaceContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // 徽标本身已包含剩余时间（“使用中 · 6分”），不再重复展示。
                        StatusBadge(status = effectiveStatus)
                    }
                }
            }
            if (effectiveStatus.isBusy) {
                Spacer(Modifier.height(PangGuaiSpacing.sm))
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    height = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = "使用进度 ${(animatedProgress * 100).toInt()}%"
                        },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = buildString {
                        append(effectiveStatus.state.label)
                        if (remaining != null) append("，预计剩余 ").append(remaining)
                        effectiveStatus.updatedLabel?.let { append("（").append(it).append("）") }
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                )
            }
            if (device.hasCustomName) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "原名 ${device.originalName}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                )
            }
            if (!device.online) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "设备当前离线，状态可能不是最新",
                    style = MiuixTheme.textStyles.footnote2,
                    color = extra.statusOffline,
                )
            }
        }
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PangGuaiRadius.card,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
            )
            Spacer(Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
private fun ActionRow(
    action: CallAction,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val accent = if (selected) PangGuaiTheme.extra.brand else MiuixTheme.colorScheme.outline
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PangGuaiRadius.button))
            .background(
                if (selected) PangGuaiTheme.extra.brandSoft else MiuixTheme.colorScheme.surfaceContainerHigh,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = buildString {
                    append(action.label)
                    if (!action.enabled) {
                        append("，不可用")
                        action.disabledReason?.let { append("：").append(it) }
                    }
                    if (selected) append("，已选中")
                }
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(if (selected) accent else MiuixTheme.colorScheme.surfaceContainer)
                .then(
                    if (selected) Modifier else Modifier.background(MiuixTheme.colorScheme.surfaceContainerHigh),
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MiuixTheme.colorScheme.surfaceContainer),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = action.label,
                style = MiuixTheme.textStyles.body1,
                color = if (action.enabled) {
                    MiuixTheme.colorScheme.onSurfaceContainer
                } else {
                    MiuixTheme.colorScheme.disabledOnSurface
                },
                maxLines = 1,
            )
            val meta = listOfNotNull(action.priceLabel, action.durationLabel).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MiuixTheme.textStyles.footnote2,
                    color = PangGuaiTheme.extra.money,
                    maxLines = 1,
                )
            }
            if (!action.enabled && action.disabledReason != null) {
                Text(
                    text = action.disabledReason,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    maxLines = 2,
                )
            }
        }
        when {
            selected -> Icon(
                imageVector = PgIcons.ok,
                contentDescription = "已选中",
                tint = PangGuaiTheme.extra.brand,
                modifier = Modifier.size(PangGuaiSizes.iconMedium),
            )

            action.enabled -> TextButton(
                text = "选择",
                onClick = onSelect,
                minHeight = PangGuaiSizes.touchTarget,
            )
        }
    }
}

/** 支付宝交接卡：只呈现服务端确认后的阶段，不在本地宣布成功。 */
@Composable
private fun PaymentCard(
    payment: PaymentHandoff,
    onRetry: () -> Unit,
    onAcknowledge: () -> Unit,
) {
    val extra = PangGuaiTheme.extra
    val accent = when (payment.stage) {
        PaymentStage.AwaitingConfirmation -> extra.statusReserved
        PaymentStage.Confirmed -> extra.statusIdle
        PaymentStage.Failed -> extra.statusFault
        PaymentStage.Unknown -> extra.statusOffline
    }
    val background = when (payment.stage) {
        PaymentStage.AwaitingConfirmation -> extra.statusReservedSoft
        PaymentStage.Confirmed -> extra.statusIdleSoft
        PaymentStage.Failed -> extra.statusFaultSoft
        PaymentStage.Unknown -> extra.statusOfflineSoft
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PangGuaiRadius.card,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${payment.channelLabel}交接",
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(PangGuaiRadius.badge))
                        .background(background)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .semantics { contentDescription = "支付宝状态：${payment.stage.label}" },
                ) {
                    Text(
                        text = payment.stage.label,
                        style = MiuixTheme.textStyles.footnote2,
                        color = accent,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = when (payment.stage) {
                    PaymentStage.AwaitingConfirmation -> "已拉起支付宝或已返回，等待服务端与上游核验后确认。"
                    PaymentStage.Confirmed -> "服务端与上游均已确认该笔订单。"
                    PaymentStage.Failed -> "本次未完成交接，设备没有启动；请先核对订单，再决定是否重试。"
                    PaymentStage.Unknown -> "本地没有拿到可靠结果，请稍后刷新或到订单页核对。"
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
            )
            payment.orderNo?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "订单号 $it",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                )
            }
            payment.detail?.let {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = it,
                    style = MiuixTheme.textStyles.footnote2,
                    color = accent,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (payment.canRetry) {
                    TextButton(
                        text = "重试支付",
                        onClick = onRetry,
                        minHeight = PangGuaiSizes.touchTarget,
                        colors = ButtonDefaults.textButtonColors(
                            color = background,
                            textColor = accent,
                        ),
                    )
                }
                if (payment.stage == PaymentStage.AwaitingConfirmation) {
                    TextButton(
                        text = "我已返回，刷新结果",
                        onClick = onAcknowledge,
                        minHeight = PangGuaiSizes.touchTarget,
                    )
                }
            }
        }
    }
}

@Composable
private fun CallSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PangGuaiSpacing.pageHorizontal)
            .padding(top = PangGuaiSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PgSkeleton(modifier = Modifier.fillMaxWidth().height(120.dp))
        PgSkeleton(modifier = Modifier.fillMaxWidth().height(88.dp))
        PgSkeleton(modifier = Modifier.fillMaxWidth().height(140.dp))
    }
}

/** 设备编号脱敏：内部 id 只露末 4 位。 */
private fun String.maskDeviceId(): String = if (length <= 4) "****" else "****" + takeLast(4)
