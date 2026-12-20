package io.github.luotianhao21.pangguai.community.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.AddDestination
import io.github.luotianhao21.pangguai.community.ui.model.AddDeviceDraft
import io.github.luotianhao21.pangguai.community.ui.model.ConfirmDraft
import io.github.luotianhao21.pangguai.community.ui.model.DeviceNoteDraft
import io.github.luotianhao21.pangguai.community.ui.model.FolderChoice
import io.github.luotianhao21.pangguai.community.ui.model.FolderDraft
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.model.SnackbarKind
import io.github.luotianhao21.pangguai.community.ui.model.SnackbarMessage
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 弹窗与轻提示。
 *
 * 全部基于 Miuix 的 OverlayDialog / OverlayBottomSheet：
 * - 背景不透明（surfaceContainer），不会出现“半透明面板叠在列表上”的脏边；
 * - 底部面板带 `imePadding()`，键盘弹出时内容整体上移，输入框不会被遮住；
 * - 关闭动画由 Miuix 负责，这里用“记住上一份草稿”的方式让退场动画期间内容不消失。
 */

// ---------------------------------------------------------------------------------------------
// 文件夹新建 / 编辑
// ---------------------------------------------------------------------------------------------

@Composable
fun FolderDraftDialog(
    draft: FolderDraft?,
    actions: PangGuaiActions,
) {
    KeepLast(draft) { value, shown ->
        val isCreate = value.mode == io.github.luotianhao21.pangguai.community.ui.model.FolderDraftMode.Create
        val textState = remember(value.mode, value.folderId) { TextFieldState(value.name) }
        LaunchedEffect(textState) {
            snapshotFlow { textState.text.toString() }.collect { actions.updateFolderDraftName(it) }
        }
        OverlayDialog(
            show = shown,
            title = if (isCreate) "新建文件夹" else "编辑文件夹",
            onDismissRequest = actions::dismissFolderDraft,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm)) {
                TextField(
                    state = textState,
                    label = "文件夹名称",
                    useLabelAsPlaceholder = true,
                    enabled = !value.submitting,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "选择图形",
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                GlyphPicker(
                    selected = value.glyph,
                    enabled = !value.submitting,
                    onSelect = actions::updateFolderDraftGlyph,
                )
                if (value.error != null) {
                    PgNotice(text = value.error, tone = NoticeTone.Error)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm, Alignment.End),
                ) {
                    TextButton(
                        text = "取消",
                        onClick = actions::dismissFolderDraft,
                        minHeight = PangGuaiSizes.touchTarget,
                    )
                    Button(
                        onClick = actions::confirmFolderDraft,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        enabled = !value.submitting,
                        minHeight = PangGuaiSizes.touchTarget,
                    ) {
                        Text(
                            text = when {
                                value.submitting -> "保存中…"
                                isCreate -> "创建"
                                else -> "保存"
                            },
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }
}

/** 六个预设图形，横向等分；选中项用主色描边 + 柔色底 + 勾选角标。 */
@Composable
private fun GlyphPicker(
    selected: FolderGlyph,
    enabled: Boolean,
    onSelect: (FolderGlyph) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FolderGlyph.entries.forEach { glyph ->
            val isSelected = glyph == selected
            Surface(
                onClick = { onSelect(glyph) },
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .semantics { contentDescription = "图形：${glyph.label}${if (isSelected) "，已选中" else ""}" },
                enabled = enabled,
                shape = RoundedCornerShape(PangGuaiRadius.button),
                color = if (isSelected) PangGuaiTheme.extra.brandSoft else MiuixTheme.colorScheme.surfaceContainerHigh,
                border = if (isSelected) {
                    androidx.compose.foundation.BorderStroke(1.5.dp, PangGuaiTheme.extra.brand)
                } else {
                    null
                },
                shadowElevation = 0.dp,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = PgIcons.folder(glyph),
                        contentDescription = null,
                        tint = if (isSelected) PangGuaiTheme.extra.brand else MiuixTheme.colorScheme.onSurfaceContainerVariant,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 设备备注
// ---------------------------------------------------------------------------------------------

@Composable
fun DeviceNoteDialog(
    draft: DeviceNoteDraft?,
    actions: PangGuaiActions,
) {
    KeepLast(draft) { value, shown ->
        val textState = remember(value.deviceId) { TextFieldState(value.note) }
        LaunchedEffect(textState) {
            snapshotFlow { textState.text.toString() }.collect { actions.updateDeviceNoteDraft(it) }
        }
        OverlayDialog(
            show = shown,
            title = "设备备注",
            onDismissRequest = actions::dismissDeviceNote,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DeviceGlyphTile(kind = value.kind, size = 44.dp)
                    Spacer(Modifier.width(PangGuaiSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = value.note.trim().takeIf { it.isNotEmpty() } ?: value.originalName,
                            style = MiuixTheme.textStyles.headline2,
                            color = MiuixTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "卡片上显示的名称",
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                        )
                    }
                }
                ReadOnlyOriginalName(value.originalName)
                TextField(
                    state = textState,
                    label = "备注（可留空）",
                    useLabelAsPlaceholder = true,
                    enabled = !value.submitting,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "留空时卡片显示设备原名；原名本身不会被修改。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                if (value.error != null) {
                    PgNotice(text = value.error, tone = NoticeTone.Error)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm, Alignment.End),
                ) {
                    TextButton(
                        text = "取消",
                        onClick = actions::dismissDeviceNote,
                        minHeight = PangGuaiSizes.touchTarget,
                    )
                    Button(
                        onClick = actions::confirmDeviceNote,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        enabled = !value.submitting,
                        minHeight = PangGuaiSizes.touchTarget,
                    ) {
                        Text(
                            text = if (value.submitting) "保存中…" else "保存",
                            style = MiuixTheme.textStyles.button,
                        )
                    }
                }
            }
        }
    }
}

/** 只读原名行：锁形提示 + 原名，读屏会明确说“不可编辑”。 */
@Composable
private fun ReadOnlyOriginalName(originalName: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PangGuaiRadius.button))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "设备原名 $originalName，只读不可编辑"
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = PgIcons.info,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.onSurfaceContainerVariant,
            modifier = Modifier.size(PangGuaiSizes.iconSmall),
        )
        Column {
            Text(
                text = "设备原名（只读）",
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
            )
            Text(
                text = originalName,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurfaceContainer,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 添加到首页（树形单选 + 备注）
// ---------------------------------------------------------------------------------------------

@Composable
fun AddDeviceSheet(
    draft: AddDeviceDraft?,
    actions: PangGuaiActions,
    alreadyOnHome: Boolean = false,
) {
    KeepLast(draft) { value, shown ->
        val textState = remember(value.device.id) { TextFieldState(value.note) }
        LaunchedEffect(textState) {
            snapshotFlow { textState.text.toString() }.collect { actions.updateAddDeviceNote(it) }
        }
        OverlayBottomSheet(
            show = shown,
            title = "添加到首页",
            onDismissRequest = actions::dismissAddDevice,
            endAction = {
                TextButton(
                    text = when {
                        value.submitting -> "添加中…"
                        alreadyOnHome -> "已在首页"
                        else -> "添加"
                    },
                    onClick = actions::confirmAddDevice,
                    // 已在首页时不允许再次提交，避免重复添加（审计 P0-1）。
                    enabled = !value.submitting && !alreadyOnHome,
                    minHeight = PangGuaiSizes.touchTarget,
                )
            },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(top = PangGuaiSpacing.xs, bottom = PangGuaiSpacing.xl),
                verticalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DeviceGlyphTile(kind = value.device.kind, size = 48.dp)
                    Spacer(Modifier.width(PangGuaiSpacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = value.device.originalName,
                            style = MiuixTheme.textStyles.headline1,
                            color = MiuixTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                append(value.device.kind.label)
                                value.device.locationLabel?.let { append(" · ").append(it) }
                            },
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onBackgroundVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextField(
                    state = textState,
                    label = "备注（可留空）",
                    useLabelAsPlaceholder = true,
                    enabled = !value.submitting,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (alreadyOnHome) {
                    Text(
                        text = "这台设备已经在首页里了，无需重复添加。",
                        style = MiuixTheme.textStyles.footnote1,
                        color = PangGuaiTheme.extra.statusReserved,
                    )
                }
                Text(
                    text = "放置位置",
                    style = MiuixTheme.textStyles.subtitle,
                    color = MiuixTheme.colorScheme.onBackgroundVariant,
                )
                DestinationTree(
                    folders = value.folders,
                    selected = value.destination,
                    enabled = !value.submitting,
                    onSelect = actions::selectAddDestination,
                )
                if (value.error != null) {
                    PgNotice(text = value.error, tone = NoticeTone.Error)
                }
            }
        }
    }
}

/**
 * 归属位置树：根节点“首页 / 首页根”，子节点是各文件夹。
 * 单层树，子节点用左侧竖线 + 缩进表达层级，右侧用 Miuix RadioButton 显示单选状态。
 */
@Composable
private fun DestinationTree(
    folders: List<FolderChoice>,
    selected: AddDestination,
    enabled: Boolean,
    onSelect: (AddDestination) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TreeRow(
            title = "首页根",
            subtitle = "直接显示在主页网格",
            glyph = null,
            selected = selected is AddDestination.HomeRoot,
            enabled = enabled,
            indented = false,
            onClick = { onSelect(AddDestination.HomeRoot) },
        )
        folders.forEach { folder ->
            TreeRow(
                title = folder.name,
                subtitle = "${folder.deviceCount} 台设备",
                glyph = folder.glyph,
                selected = (selected as? AddDestination.Folder)?.folderId == folder.id,
                enabled = enabled,
                indented = true,
                onClick = { onSelect(AddDestination.Folder(folder.id)) },
            )
        }
    }
}

@Composable
private fun TreeRow(
    title: String,
    subtitle: String,
    glyph: FolderGlyph?,
    selected: Boolean,
    enabled: Boolean,
    indented: Boolean,
    onClick: () -> Unit,
) {
    val background = if (selected) PangGuaiTheme.extra.brandSoft else MiuixTheme.colorScheme.surfaceContainer
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indented) 18.dp else 0.dp)
            .clip(RoundedCornerShape(PangGuaiRadius.button))
            .background(background)
            .semantics(mergeDescendants = true) {
                contentDescription = "$title，$subtitle${if (selected) "，已选中" else ""}"
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier.size(30.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = glyph?.let { PgIcons.folder(it) } ?: PgIcons.folderSolid,
                contentDescription = null,
                tint = if (selected) PangGuaiTheme.extra.brand else MiuixTheme.colorScheme.onSurfaceContainerVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                color = MiuixTheme.colorScheme.onSurfaceContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                maxLines = 1,
            )
        }
        RadioButton(
            selected = selected,
            onClick = if (enabled) onClick else null,
            enabled = enabled,
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 通用确认
// ---------------------------------------------------------------------------------------------

@Composable
fun ConfirmDialog(
    draft: ConfirmDraft?,
    actions: PangGuaiActions,
) {
    KeepLast(draft) { value, shown ->
        val extra = PangGuaiTheme.extra
        OverlayDialog(
            show = shown,
            title = value.title,
            summary = value.message,
            onDismissRequest = actions::dismissConfirm,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm, Alignment.End),
            ) {
                TextButton(
                    text = "取消",
                    onClick = actions::dismissConfirm,
                    minHeight = PangGuaiSizes.touchTarget,
                )
                Button(
                    onClick = actions::confirmDialog,
                    enabled = !value.submitting,
                    minHeight = PangGuaiSizes.touchTarget,
                    colors = if (value.destructive) {
                        ButtonDefaults.buttonColors(
                            color = extra.statusFault,
                            contentColor = MiuixTheme.colorScheme.onError,
                            disabledColor = extra.statusFault.copy(alpha = 0.5f),
                            disabledContentColor = MiuixTheme.colorScheme.onError.copy(alpha = 0.7f),
                        )
                    } else {
                        ButtonDefaults.buttonColorsPrimary()
                    },
                ) {
                    Text(
                        text = if (value.submitting) "处理中…" else value.confirmLabel,
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 轻提示
// ---------------------------------------------------------------------------------------------

/**
 * 底部轻提示。位置固定在底部导航之上，避免与导航栏、键盘互相遮挡；
 * 自动消失由 [PangGuaiMotion.snackbarMs] 控制，减少动效时不播放进出场动画但仍然展示。
 */
@Composable
fun PgSnackbarHost(
    message: SnackbarMessage?,
    onDismiss: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var last by remember { mutableStateOf<SnackbarMessage?>(null) }
    if (message != null) last = message
    val visible = message != null
    LaunchedEffect(message?.id) {
        if (message != null) {
            delay(PangGuaiMotion.snackbarMs)
            onDismiss()
        }
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(animationSpec = PangGuaiMotion.tweenSpec(PangGuaiMotion.fastMs, false)) +
            slideInVertically(
                animationSpec = PangGuaiMotion.tweenSpec(PangGuaiMotion.baseMs, false),
                initialOffsetY = { it / 2 },
            ),
        exit = fadeOut(animationSpec = PangGuaiMotion.tweenSpec(PangGuaiMotion.fastMs, false)) +
            slideOutVertically(
                animationSpec = PangGuaiMotion.tweenSpec(PangGuaiMotion.fastMs, false),
                targetOffsetY = { it / 2 },
            ),
    ) {
        val current = last ?: return@AnimatedVisibility
        val extra = PangGuaiTheme.extra
        val accent = when (current.kind) {
            SnackbarKind.Neutral -> MiuixTheme.colorScheme.onSurfaceContainer
            SnackbarKind.Success -> extra.statusIdle
            SnackbarKind.Warning -> extra.statusReserved
            SnackbarKind.Error -> extra.statusFault
        }
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PangGuaiSpacing.pageHorizontal),
            shape = RoundedCornerShape(PangGuaiRadius.button),
            color = MiuixTheme.colorScheme.surfaceContainerHighest,
            contentColor = MiuixTheme.colorScheme.onSurfaceContainerHighest,
            shadowElevation = 8.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Text(
                    text = current.text,
                    style = MiuixTheme.textStyles.body1,
                    color = MiuixTheme.colorScheme.onSurfaceContainerHighest,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (current.actionLabel != null) {
                    TextButton(
                        text = current.actionLabel,
                        onClick = onAction,
                        minHeight = 36.dp,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 工具
// ---------------------------------------------------------------------------------------------

/**
 * 让弹窗在“关闭动画”期间仍持有内容：
 * 值为 null 时保留上一份快照并把 [OverlayDialog.show] 置 false，Miuix 播完退场再销毁。
 */
@Composable
private fun <T : Any> KeepLast(value: T?, content: @Composable (T, Boolean) -> Unit) {
    var last by remember { mutableStateOf<T?>(null) }
    // 退场动画需要保留上一份数据；写回放到 SideEffect，避免在组合期改状态（审计 P2-9）。
    val current = value ?: last
    SideEffect { if (value != null) last = value }
    if (current == null) return
    content(current, value != null)
}

/** 空占位，便于在预览里对齐高度。 */
@Composable
internal fun OverlaySpacer() {
    Spacer(Modifier.height(0.dp).clearAndSetSemantics { })
}
