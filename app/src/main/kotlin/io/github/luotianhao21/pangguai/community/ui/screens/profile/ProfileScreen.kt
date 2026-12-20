package io.github.luotianhao21.pangguai.community.ui.screens.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.NoticeTone
import io.github.luotianhao21.pangguai.community.ui.components.PgDivider
import io.github.luotianhao21.pangguai.community.ui.components.PgListRow
import io.github.luotianhao21.pangguai.community.ui.components.PgNotice
import io.github.luotianhao21.pangguai.community.ui.components.PgTopBar
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.AccountBinding
import io.github.luotianhao21.pangguai.community.ui.model.AccountInfo
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.model.SyncState
import io.github.luotianhao21.pangguai.community.ui.model.SyncStatus
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 我的：账号绑定状态、上游访问状态、同步状态、设置入口与退出。
 *
 * 状态诚实原则（与逆向报告对齐）：
 * - 未绑定账号时明确写“需绑定胖乖账号”，并提供登录入口；
 * - 当前构建未配置上游访问时，用警告条说明原因，不显示“已同步/在线成功”；
 * - 退出登录走确认弹窗，由核心层清理本地会话与同步队列。
 */
@Composable
fun ProfileScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val profile = state.profile
    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = "我的",
            subtitle = "账号、同步与设置",
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PangGuaiSpacing.pageHorizontal)
                .padding(top = PangGuaiSpacing.xs, bottom = PangGuaiSpacing.xxl),
            verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
        ) {
            AccountCard(
                account = profile.account,
                onBind = actions::openLogin,
                onSwitch = actions::openLogin,
            )
            if (!profile.upstream.configured) {
                PgNotice(
                    text = profile.upstream.message
                        ?: "当前构建未配置上游访问：设备状态、项目价格与订单需绑定胖乖账号后才能获取。",
                    tone = NoticeTone.Warning,
                )
            }
            SyncCard(
                sync = profile.sync,
                actionable = profile.account.binding == AccountBinding.Bound,
                onSync = actions::syncNow,
            )

            Text(
                text = "设置",
                style = MiuixTheme.textStyles.subtitle,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(top = PangGuaiSpacing.xs),
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = PangGuaiRadius.card,
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            ) {
                Column {
                    PgListRow(
                        icon = PgIcons.theme,
                        title = "外观与动效",
                        subtitle = "主题模式、减少动效",
                        trailingText = profile.appearance.themeMode.label,
                        onClick = actions::openSettings,
                    )
                    PgDivider(startPadding = 58.dp)
                    PgListRow(
                        icon = PgIcons.update,
                        title = "检查更新",
                        subtitle = profile.updateLabel ?: "从发布服务端检查新版本",
                        trailingText = profile.appVersion,
                        onClick = actions::checkForUpdate,
                    )
                    PgDivider(startPadding = 58.dp)
                    PgListRow(
                        icon = PgIcons.info,
                        title = "上游访问",
                        subtitle = profile.upstream.message,
                        trailingText = if (profile.upstream.configured) "已配置" else "未配置",
                    )
                }
            }

            if (profile.account.binding != AccountBinding.Unbound) {
                PgListRow(
                    icon = PgIcons.power,
                    title = "退出登录",
                    subtitle = "清除本地会话并停止同步（历史与订单保留在本地）",
                    danger = true,
                    onClick = actions::requestUnbindAccount,
                )
            } else {
                PgNotice(
                    text = "未绑定账号时，设备状态与订单来自本地缓存；扫码仍可使用。",
                    tone = NoticeTone.Neutral,
                )
            }
            Text(
                text = "胖乖生活社区版 ${profile.appVersion} · 非官方客户端",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                modifier = Modifier.padding(top = PangGuaiSpacing.xs),
            )
        }
    }
}

@Composable
private fun AccountCard(
    account: AccountInfo,
    onBind: () -> Unit,
    onSwitch: () -> Unit,
) {
    val extra = PangGuaiTheme.extra
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PangGuaiRadius.card,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(CircleShape)
                    .background(extra.brandSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = account.avatarInitial.take(1),
                    style = MiuixTheme.textStyles.title3,
                    color = extra.brand,
                )
            }
            Spacer(Modifier.width(PangGuaiSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account.nickname,
                    style = MiuixTheme.textStyles.headline1,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (account.maskedPhone.isBlank()) "未绑定胖乖账号" else account.maskedPhone,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    maxLines = 1,
                )
                Spacer(Modifier.size(6.dp))
                BindingChip(binding = account.binding)
            }
            if (account.binding == AccountBinding.Unbound) {
                Button(
                    onClick = onBind,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    minHeight = PangGuaiSizes.touchTarget,
                ) {
                    Text(text = "绑定账号", style = MiuixTheme.textStyles.button)
                }
            } else {
                TextButton(
                    text = "切换",
                    onClick = onSwitch,
                    minHeight = PangGuaiSizes.touchTarget,
                )
            }
        }
    }
}

@Composable
private fun BindingChip(binding: AccountBinding) {
    val extra = PangGuaiTheme.extra
    val color = when (binding) {
        AccountBinding.Bound -> extra.statusIdle
        AccountBinding.Unbound -> extra.statusOffline
        AccountBinding.Expired -> extra.statusReserved
    }
    val background = when (binding) {
        AccountBinding.Bound -> extra.statusIdleSoft
        AccountBinding.Unbound -> extra.statusOfflineSoft
        AccountBinding.Expired -> extra.statusReservedSoft
    }
    Surface(
        shape = RoundedCornerShape(PangGuaiRadius.badge),
        color = background,
        shadowElevation = 0.dp,
    ) {
        Text(
            text = binding.label,
            style = MiuixTheme.textStyles.footnote2,
            color = color,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun SyncCard(
    sync: SyncStatus,
    actionable: Boolean,
    onSync: () -> Unit,
) {
    val extra = PangGuaiTheme.extra
    val accent = when (sync.state) {
        SyncState.Synced -> extra.statusIdle
        SyncState.Syncing -> extra.statusBusy
        SyncState.Offline -> extra.statusOffline
        SyncState.Error -> extra.statusFault
        SyncState.Idle -> MiuixTheme.colorScheme.onSurfaceContainerVariant
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PangGuaiRadius.card,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (sync.state == SyncState.Syncing) PgIcons.sync else PgIcons.cloud,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(PangGuaiSizes.iconMedium),
            )
            Spacer(Modifier.width(PangGuaiSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "同步：${sync.state.label}",
                    style = MiuixTheme.textStyles.headline2,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                    maxLines = 1,
                )
                Text(
                    text = buildString {
                        sync.lastSyncedLabel?.let { append("上次 ").append(it) }
                        if (sync.pendingCount > 0) {
                            if (isNotEmpty()) append(" · ")
                            append(sync.pendingCount).append(" 条待上传")
                        }
                        if (isEmpty()) append("尚未同步过")
                    },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    maxLines = 2,
                )
                if (sync.message != null) {
                    Text(
                        text = sync.message,
                        style = MiuixTheme.textStyles.footnote2,
                        color = accent,
                        maxLines = 2,
                    )
                }
            }
            TextButton(
                text = when {
                    sync.state == SyncState.Syncing -> "同步中…"
                    !actionable -> "需绑定"
                    else -> "立即同步"
                },
                onClick = onSync,
                enabled = actionable && sync.state != SyncState.Syncing,
                minHeight = PangGuaiSizes.touchTarget,
            )
        }
    }
}
