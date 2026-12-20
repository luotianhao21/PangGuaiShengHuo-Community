package io.github.luotianhao21.pangguai.community.ui.screens.orders

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.DeviceGlyphTile
import io.github.luotianhao21.pangguai.community.ui.components.NoticeTone
import io.github.luotianhao21.pangguai.community.ui.components.PgEmptyState
import io.github.luotianhao21.pangguai.community.ui.components.PgErrorState
import io.github.luotianhao21.pangguai.community.ui.components.PgNotice
import io.github.luotianhao21.pangguai.community.ui.components.PgSkeleton
import io.github.luotianhao21.pangguai.community.ui.components.PgTopBar
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.MonthlySummary
import io.github.luotianhao21.pangguai.community.ui.model.OrderItem
import io.github.luotianhao21.pangguai.community.ui.model.OrderStatus
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.theme.LocalReduceMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 订单状态 → 文字色。五态语义固定，未知绝不显示成成功。 */
@Composable
fun orderStatusColor(status: OrderStatus): Color {
    val extra = PangGuaiTheme.extra
    return when (status) {
        OrderStatus.Pending -> extra.statusReserved
        OrderStatus.Processing -> extra.statusBusy
        OrderStatus.Success -> extra.statusIdle
        OrderStatus.Failed -> extra.statusFault
        OrderStatus.Unknown -> extra.statusOffline
    }
}

/** 订单状态 → 柔色底。 */
@Composable
fun orderStatusSoft(status: OrderStatus): Color {
    val extra = PangGuaiTheme.extra
    return when (status) {
        OrderStatus.Pending -> extra.statusReservedSoft
        OrderStatus.Processing -> extra.statusBusySoft
        OrderStatus.Success -> extra.statusIdleSoft
        OrderStatus.Failed -> extra.statusFaultSoft
        OrderStatus.Unknown -> extra.statusOfflineSoft
    }
}

/**
 * 订单页：顶部本月统计（订单数 / 总金额）+ 历史订单列表。
 * 四种状态全部实现：加载骨架、空、错误重试、离线提示。
 */
@Composable
fun OrdersScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val orders = state.orders
    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = "订单",
            subtitle = "本月账单与历史记录",
        )
        SummaryCard(summary = orders.summary)
        if (orders.offline) {
            PgNotice(
                text = "当前离线，显示的是上次同步的数据。",
                modifier = Modifier.padding(horizontal = PangGuaiSpacing.pageHorizontal, vertical = PangGuaiSpacing.xs),
                tone = NoticeTone.Warning,
                actionLabel = "重试",
                onAction = actions::refreshOrders,
            )
        }
        if (orders.error != null) {
            PgErrorState(
                message = orders.error.message,
                detail = orders.error.detail,
                retryLabel = orders.error.retryLabel ?: "重试",
                onRetry = actions::refreshOrders,
                modifier = Modifier.weight(1f),
            )
            return@Column
        }
        when {
            orders.loading && orders.items.isEmpty() -> OrdersSkeleton()
            orders.isEmpty -> Box(modifier = Modifier.weight(1f)) {
                PgEmptyState(
                    title = "本月还没有订单",
                    message = "完成一次设备调用后，订单与金额会出现在这里。",
                    glyph = PgIcons.tabOrders,
                    actionLabel = "刷新",
                    onAction = actions::refreshOrders,
                )
            }

            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = PangGuaiSpacing.pageHorizontal,
                    end = PangGuaiSpacing.pageHorizontal,
                    top = PangGuaiSpacing.xs,
                    bottom = PangGuaiSpacing.xl,
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items = orders.items, key = { it.id }) { item ->
                    OrderRow(item = item)
                }
                if (orders.canLoadMore) {
                    item(key = "load-more") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                        ) {
                            TextButton(
                                text = if (orders.refreshing) "加载中…" else "加载更多",
                                onClick = actions::loadMoreOrders,
                                enabled = !orders.refreshing,
                                minHeight = PangGuaiSizes.touchTarget,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 本月统计卡：两列大数字 + 成功单数说明。数字用 Crossfade 滚动切换，减少动效时直接替换。 */
@Composable
private fun SummaryCard(summary: MonthlySummary) {
    val reduceMotion = LocalReduceMotion.current
    val extra = PangGuaiTheme.extra
    val spec = tween<Float>(durationMillis = if (reduceMotion) 0 else 220)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PangGuaiSpacing.pageHorizontal, vertical = PangGuaiSpacing.xs)
            .clip(RoundedCornerShape(PangGuaiRadius.card))
            .background(extra.brand)
            .semantics(mergeDescendants = true) {
                contentDescription = "${summary.monthLabel}订单 ${summary.orderCount} 笔，总金额 ${summary.totalAmountYuan} 元"
            },
    ) {
        // 右上角的装饰圆，纯视觉，不参与语义。
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .offset(x = 30.dp, y = (-38).dp)
                .size(124.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f)),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${summary.monthLabel}订单",
                    style = MiuixTheme.textStyles.footnote1,
                    color = extra.brandOn.copy(alpha = 0.78f),
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Crossfade(targetState = summary.orderCount, animationSpec = spec, label = "order-count") { count ->
                        Text(
                            text = "$count",
                            style = MiuixTheme.textStyles.title1,
                            color = extra.brandOn,
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "笔",
                        style = MiuixTheme.textStyles.footnote1,
                        color = extra.brandOn.copy(alpha = 0.78f),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
                Text(
                    text = "成功 ${summary.successCount} 笔",
                    style = MiuixTheme.textStyles.footnote2,
                    color = extra.brandOn.copy(alpha = 0.68f),
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "总金额",
                    style = MiuixTheme.textStyles.footnote1,
                    color = extra.brandOn.copy(alpha = 0.78f),
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "¥",
                        style = MiuixTheme.textStyles.subtitle,
                        color = extra.brandOn.copy(alpha = 0.86f),
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                    Crossfade(targetState = summary.totalAmountYuan, animationSpec = spec, label = "order-amount") { amount ->
                        Text(
                            text = amount,
                            style = MiuixTheme.textStyles.title2,
                            color = extra.brandOn,
                        )
                    }
                }
                Text(
                    text = "含未完成订单",
                    style = MiuixTheme.textStyles.footnote2,
                    color = extra.brandOn.copy(alpha = 0.68f),
                )
            }
        }
    }
}

@Composable
private fun OrderRow(item: OrderItem) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = PangGuaiRadius.card,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeviceGlyphTile(kind = item.kind, size = 40.dp, glyphSize = 24.dp)
            Spacer(Modifier.width(PangGuaiSpacing.sm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.deviceName,
                    style = MiuixTheme.textStyles.headline2,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${item.startedLabel} · ${item.durationLabel}",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.failureReason != null) {
                    Text(
                        text = item.failureReason,
                        style = MiuixTheme.textStyles.footnote2,
                        color = PangGuaiTheme.extra.statusFault,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "¥${item.amountYuan}",
                    style = MiuixTheme.textStyles.title4,
                    color = MiuixTheme.colorScheme.onSurfaceContainer,
                    textAlign = TextAlign.End,
                )
                Spacer(Modifier.height(4.dp))
                OrderStatusChip(status = item.status)
                item.paymentLabel?.let {
                    Text(
                        text = it,
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 订单状态胶囊。 */
@Composable
fun OrderStatusChip(status: OrderStatus, modifier: Modifier = Modifier) {
    val color = orderStatusColor(status)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(PangGuaiRadius.badge))
            .background(orderStatusSoft(status))
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .semantics { contentDescription = "状态：${status.label}" },
    ) {
        Text(
            text = status.label,
            style = MiuixTheme.textStyles.footnote2,
            color = color,
            maxLines = 1,
        )
    }
}

@Composable
private fun OrdersSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PangGuaiSpacing.pageHorizontal),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(4) {
            PgSkeleton(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp),
            )
        }
    }
}
