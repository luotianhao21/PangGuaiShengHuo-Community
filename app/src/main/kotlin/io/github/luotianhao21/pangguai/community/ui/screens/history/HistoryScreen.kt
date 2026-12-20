package io.github.luotianhao21.pangguai.community.ui.screens.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.DeviceCellBody
import io.github.luotianhao21.pangguai.community.ui.components.PgEmptyState
import io.github.luotianhao21.pangguai.community.ui.components.PgErrorState
import io.github.luotianhao21.pangguai.community.ui.components.PgSkeleton
import io.github.luotianhao21.pangguai.community.ui.components.PgTopBar
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.HistoryEntry
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.RichTooltip
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TooltipAnchorPosition
import top.yukonga.miuix.kmp.basic.TooltipBox
import top.yukonga.miuix.kmp.basic.TooltipDefaults
import top.yukonga.miuix.kmp.basic.rememberTooltipState
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 历史：与主页同一套三列卡片。
 *
 * 长按卡片弹出“锚定在该卡片上”的 Popconfirm（Miuix RichTooltip，持久显示直到选择或点外部），
 * 里面提供“添加至首页 / 从历史删除”。已在首页的设备，添加按钮会被禁用并给出原因，
 * 而不是点了没反应。
 */
@Composable
fun HistoryScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
) {
    val history = state.history
    Column(modifier = modifier.fillMaxSize()) {
        PgTopBar(
            title = "历史",
            subtitle = "进入设备调用页即自动记录",
        )
        when {
            history.error != null -> PgErrorState(
                message = history.error.message,
                detail = history.error.detail,
                retryLabel = history.error.retryLabel ?: "重试",
                onRetry = actions::refreshHistory,
            )

            history.loading && history.entries.isEmpty() -> HistorySkeleton()
            history.isEmpty -> PgEmptyState(
                title = "还没有历史记录",
                message = "扫一扫设备并进入调用页后，这里会自动出现这台设备。",
                glyph = PgIcons.tabHistory,
                actionLabel = "去扫一扫",
                onAction = actions::openScan,
            )

            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = PangGuaiSpacing.pageHorizontal,
                    end = PangGuaiSpacing.pageHorizontal,
                    top = PangGuaiSpacing.xs,
                    bottom = PangGuaiSpacing.xl,
                ),
                horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.gridGutter),
                verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.gridRowGutter),
            ) {
                items(items = history.entries, key = { it.device.id }) { entry ->
                    HistoryCard(
                        entry = entry,
                        // 是否已在首页由真实成员关系决定，不再信任可能过期的 onHome 标记。
                        onHome = state.home.containsDevice(entry.device.id),
                        onOpen = { actions.openCall(entry.device.id) },
                        onAddToHome = { actions.requestAddHistoryToHome(entry.device.id) },
                        onDelete = { actions.requestDeleteHistoryEntry(entry.device.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryCard(
    entry: HistoryEntry,
    onHome: Boolean,
    onOpen: () -> Unit,
    onAddToHome: () -> Unit,
    onDelete: () -> Unit,
) {
    val tooltipState = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    val extra = PangGuaiTheme.extra

    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        state = tooltipState,
        focusable = true,
        enableUserInput = false,
        tooltip = {
            RichTooltip(
                title = {
                    Text(
                        text = entry.device.displayName,
                        style = MiuixTheme.textStyles.title4,
                        color = MiuixTheme.colorScheme.onSurfaceContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = buildString {
                                append("最近 ")
                                append(entry.lastUsedLabel)
                                append(" · 共 ")
                                append(entry.usedCount)
                                append(" 次")
                            },
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                        )
                        Text(
                            text = if (onHome) "已在首页，可直接返回主页查看" else "添加到首页后可在网格里拖动归类",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End),
                        ) {
                            TextButton(
                                text = "删除",
                                onClick = {
                                    tooltipState.dismiss()
                                    onDelete()
                                },
                                minHeight = PangGuaiSizes.touchTarget,
                                colors = ButtonDefaults.textButtonColors(
                                    color = extra.statusFaultSoft,
                                    textColor = extra.statusFault,
                                ),
                            )
                            TextButton(
                                text = if (onHome) "已在首页" else "添加至首页",
                                onClick = {
                                    tooltipState.dismiss()
                                    onAddToHome()
                                },
                                enabled = !onHome,
                                minHeight = PangGuaiSizes.touchTarget,
                            )
                        }
                    }
                },
            )
        },
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(PangGuaiSizes.gridCardMinHeight),
            cornerRadius = PangGuaiRadius.card,
            insideMargin = PaddingValues(0.dp),
            colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
            onClick = onOpen,
            onLongPress = { scope.launch { tooltipState.show() } },
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                DeviceCellBody(device = entry.device, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun HistorySkeleton() {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = PangGuaiSpacing.pageHorizontal,
            end = PangGuaiSpacing.pageHorizontal,
            top = PangGuaiSpacing.xs,
        ),
        horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.gridGutter),
        verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.gridRowGutter),
    ) {
        items(count = 9) {
            PgSkeleton(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(PangGuaiSizes.gridCardMinHeight),
            )
        }
    }
}
