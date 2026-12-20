package io.github.luotianhao21.pangguai.community.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import io.github.luotianhao21.pangguai.community.ui.model.DeviceKind
import io.github.luotianhao21.pangguai.community.ui.model.DeviceRunState
import io.github.luotianhao21.pangguai.community.ui.model.DeviceStatus
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import io.github.luotianhao21.pangguai.community.ui.theme.LocalReduceMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.IconButtonDefaults
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// ---------------------------------------------------------------------------------------------
// 设备类型色 / 状态色映射：颜色决策只允许写在这一处
// ---------------------------------------------------------------------------------------------

/** 设备类型主色。 */
@Composable
fun deviceColor(kind: DeviceKind): Color {
    val extra = PangGuaiTheme.extra
    return when (kind) {
        DeviceKind.WasherDryer -> extra.washerDryer
        DeviceKind.Water -> extra.water
        DeviceKind.Shower -> extra.shower
        DeviceKind.HairDryer -> extra.hairDryer
    }
}

/** 设备类型柔色底。 */
@Composable
fun deviceSoftColor(kind: DeviceKind): Color {
    val extra = PangGuaiTheme.extra
    return when (kind) {
        DeviceKind.WasherDryer -> extra.washerDryerSoft
        DeviceKind.Water -> extra.waterSoft
        DeviceKind.Shower -> extra.showerSoft
        DeviceKind.HairDryer -> extra.hairDryerSoft
    }
}

/** 运行状态主色。 */
@Composable
fun statusColor(state: DeviceRunState): Color {
    val extra = PangGuaiTheme.extra
    return when (state) {
        DeviceRunState.Idle -> extra.statusIdle
        DeviceRunState.InUse -> extra.statusBusy
        DeviceRunState.Reserved -> extra.statusReserved
        DeviceRunState.Offline -> extra.statusOffline
        DeviceRunState.Fault -> extra.statusFault
        DeviceRunState.Unknown -> extra.statusOffline
    }
}

/** 运行状态柔色底。 */
@Composable
fun statusSoftColor(state: DeviceRunState): Color {
    val extra = PangGuaiTheme.extra
    return when (state) {
        DeviceRunState.Idle -> extra.statusIdleSoft
        DeviceRunState.InUse -> extra.statusBusySoft
        DeviceRunState.Reserved -> extra.statusReservedSoft
        DeviceRunState.Offline -> extra.statusOfflineSoft
        DeviceRunState.Fault -> extra.statusFaultSoft
        DeviceRunState.Unknown -> extra.statusOfflineSoft
    }
}

/** 剩余时间格式化：只格式化传入的秒数，绝不凭空推算。 */
fun formatRemaining(seconds: Int?): String? {
    if (seconds == null || seconds <= 0) return null
    val minutes = seconds / 60
    val rest = seconds % 60
    return if (minutes >= 60) {
        val hours = minutes / 60
        val mins = minutes % 60
        if (mins == 0) "${hours}小时" else "${hours}小时${mins}分"
    } else if (minutes == 0) {
        "${rest}秒"
    } else {
        "${minutes}分"
    }
}

// ---------------------------------------------------------------------------------------------
// 图形底托
// ---------------------------------------------------------------------------------------------

/**
 * 设备类型图形：柔色圆角底 + 单色原创描边图标。
 * 纯装饰，无障碍由外层卡片的描述承担。
 */
@Composable
fun DeviceGlyphTile(
    kind: DeviceKind,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    glyphSize: Dp = PangGuaiSizes.deviceGlyph,
) {
    val tint = deviceColor(kind)
    val soft = deviceSoftColor(kind)
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(soft),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = PgIcons.device(kind),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(glyphSize),
        )
    }
}

/** 文件夹图形：品牌柔色底 + 单色原创描边图标。 */
@Composable
fun FolderGlyphTile(
    glyph: FolderGlyph,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    glyphSize: Dp = PangGuaiSizes.folderGlyph,
    tint: Color = PangGuaiTheme.extra.brand,
    background: Color = PangGuaiTheme.extra.brandSoft,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = PgIcons.folder(glyph),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(glyphSize),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// 状态徽标
// ---------------------------------------------------------------------------------------------

/**
 * 状态徽标：圆点 + 文案 +（可选）剩余时间。
 *
 * 语义：整块合并成一个无障碍节点，读屏会念“使用中，剩余 12 分”。
 * 不伪造：剩余时间缺失时只念状态，不补默认值。
 */
@Composable
fun StatusBadge(
    status: DeviceStatus,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val dot = statusColor(status.state)
    val soft = statusSoftColor(status.state)
    val remaining = formatRemaining(status.remainingSeconds)
    val description = buildString {
        append(status.state.label)
        if (remaining != null) {
            append("，剩余 ")
            append(remaining)
        }
        status.updatedLabel?.let { append("，").append(it) }
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(PangGuaiRadius.badge))
            .background(soft)
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 3.dp)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(PangGuaiSizes.badgeDot)
                .clip(CircleShape)
                .background(dot),
        )
        Text(
            text = status.state.label,
            style = MiuixTheme.textStyles.footnote2,
            color = dot,
            maxLines = 1,
        )
        if (remaining != null) {
            Text(
                text = "· $remaining",
                style = MiuixTheme.textStyles.footnote2,
                color = dot.copy(alpha = 0.82f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 通用排版件
// ---------------------------------------------------------------------------------------------

/** 模块小标题：左侧标题 + 右侧可选补充说明。 */
@Composable
fun PgSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PangGuaiSpacing.pageHorizontal, vertical = PangGuaiSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            color = MiuixTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (supporting != null) {
            Text(
                text = supporting,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                maxLines = 1,
            )
        }
    }
}

/** 详情行：左标签右值，值可换行。 */
@Composable
fun PgInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MiuixTheme.colorScheme.onBackground,
    emphasis: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            modifier = Modifier.width(84.dp),
        )
        Text(
            text = value,
            style = if (emphasis) MiuixTheme.textStyles.headline2 else MiuixTheme.textStyles.body1,
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 分隔线，统一走 Miuix 的分隔线组件与主题色。 */
@Composable
fun PgDivider(modifier: Modifier = Modifier, startPadding: Dp = 0.dp) {
    HorizontalDivider(
        modifier = modifier.padding(start = startPadding),
        color = MiuixTheme.colorScheme.dividerLine,
    )
}

// ---------------------------------------------------------------------------------------------
// 顶部栏
// ---------------------------------------------------------------------------------------------

/**
 * 二级页面顶部栏：返回 + 标题 + 右侧动作。
 *
 * 直接用 Miuix [SmallTopAppBar]；状态栏内边距统一由外层 Scaffold 通过 contentPadding 提供，
 * 这里关掉组件自带的窗口内边距，避免同一段安全区叠两次。
 */
@Composable
fun PgTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    onBack: (() -> Unit)? = null,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    SmallTopAppBar(
        title = title,
        modifier = modifier,
        subtitle = subtitle,
        defaultWindowInsetsPadding = false,
        navigationIcon = {
            if (onBack != null) {
                IconButton(
                    onClick = onBack,
                    minWidth = PangGuaiSizes.touchTarget,
                    minHeight = PangGuaiSizes.touchTarget,
                ) {
                    Icon(
                        imageVector = PgIcons.back,
                        contentDescription = "返回",
                        tint = MiuixTheme.colorScheme.onBackground,
                        modifier = Modifier.size(PangGuaiSizes.iconMedium),
                    )
                }
            }
        },
        actions = actions,
    )
}

/** 48dp 的图标动作按钮，统一触控尺寸与描述。 */
@Composable
fun PgIconAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MiuixTheme.colorScheme.onBackground,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = PangGuaiSizes.touchTarget,
        minHeight = PangGuaiSizes.touchTarget,
        cornerRadius = PangGuaiRadius.button,
        content = {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else MiuixTheme.colorScheme.disabledOnSurface,
                modifier = Modifier.size(PangGuaiSizes.iconMedium),
            )
        },
    )
}

// ---------------------------------------------------------------------------------------------
// 悬浮双动作按钮（扫码 / 新建文件夹）
// ---------------------------------------------------------------------------------------------

/**
 * 主页右下角的两个动作按钮。
 *
 * 相比裸图标 FAB，这里带文字标签：扫码与建文件夹是两个高频但语义不同的动作，
 * 文字能显著降低误触成本（需求也要求“清晰的图标/标签按钮”）。
 */
@Composable
fun PgDockAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    val reduce = LocalReduceMotion.current
    val extra = PangGuaiTheme.extra
    val container = if (primary) extra.brand else MiuixTheme.colorScheme.surfaceContainer
    val content = if (primary) extra.brandOn else MiuixTheme.colorScheme.onSurfaceContainer
    Surface(
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .semantics { contentDescription = label },
        enabled = enabled,
        shape = RoundedCornerShape(PangGuaiRadius.fab),
        color = if (enabled) container else container.copy(alpha = container.alpha * 0.55f),
        contentColor = content,
        border = if (primary) null else BorderStroke(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.16f)),
        shadowElevation = if (reduce) 0.dp else 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(PangGuaiSizes.iconMedium),
            )
            Text(text = label, style = MiuixTheme.textStyles.button, color = content, maxLines = 1)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// 空 / 错 / 骨架 / 提示
// ---------------------------------------------------------------------------------------------

/** 空状态：图形 + 标题 + 说明 + 可选动作。 */
@Composable
fun PgEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    glyph: androidx.compose.ui.graphics.vector.ImageVector? = PgIcons.folderSolid,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (glyph != null) {
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(PangGuaiTheme.extra.brandSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = glyph,
                    contentDescription = null,
                    tint = PangGuaiTheme.extra.brand,
                    modifier = Modifier.size(32.dp),
                )
            }
            Spacer(Modifier.height(PangGuaiSpacing.md))
        }
        Text(
            text = title,
            style = MiuixTheme.textStyles.headline1,
            color = MiuixTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(PangGuaiSpacing.xs))
        Text(
            text = message,
            style = MiuixTheme.textStyles.body1,
            color = MiuixTheme.colorScheme.onBackgroundVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(PangGuaiSpacing.lg))
            Button(
                onClick = onAction,
                minHeight = PangGuaiSizes.touchTarget,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(text = actionLabel, style = MiuixTheme.textStyles.button)
            }
        }
    }
}

/** 错误状态：错误色图形 + 原因 + 重试。原始细节折叠为说明文字，不丢信息也不吓人。 */
@Composable
fun PgErrorState(
    message: String,
    detail: String?,
    modifier: Modifier = Modifier,
    retryLabel: String? = "重试",
    onRetry: (() -> Unit)? = null,
) {
    val extra = PangGuaiTheme.extra
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(extra.statusFaultSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = PgIcons.error,
                contentDescription = null,
                tint = extra.statusFault,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(PangGuaiSpacing.md))
        Text(
            text = message,
            style = MiuixTheme.textStyles.headline1,
            color = MiuixTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        if (!detail.isNullOrBlank()) {
            Spacer(Modifier.height(PangGuaiSpacing.xs))
            Text(
                text = detail,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onBackgroundVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (retryLabel != null && onRetry != null) {
            Spacer(Modifier.height(PangGuaiSpacing.lg))
            Button(
                onClick = onRetry,
                minHeight = PangGuaiSizes.touchTarget,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
                Text(text = retryLabel, style = MiuixTheme.textStyles.button)
            }
        }
    }
}

/**
 * 骨架块。减少动效时不闪，只给静态底色——避免在“尊重减少动效”时仍然出现高频动画。
 */
@Composable
fun PgSkeleton(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = PangGuaiRadius.card,
) {
    val reduce = LocalReduceMotion.current
    val extra = PangGuaiTheme.extra
    val alpha by if (reduce) {
        androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(1f) }
    } else {
        val transition = rememberInfiniteTransition(label = "skeleton")
        transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(900, easing = PangGuaiMotion.enterEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "skeleton-alpha",
        )
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(extra.skeleton.copy(alpha = alpha)),
    )
}

/** 提示条：信息 / 成功 / 警告 / 错误四种语气，图标 + 文案 + 可选动作。 */
@Composable
fun PgNotice(
    text: String,
    modifier: Modifier = Modifier,
    tone: NoticeTone = NoticeTone.Neutral,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val extra = PangGuaiTheme.extra
    val accent = when (tone) {
        NoticeTone.Neutral -> MiuixTheme.colorScheme.onBackgroundVariant
        NoticeTone.Success -> extra.statusIdle
        NoticeTone.Warning -> extra.statusReserved
        NoticeTone.Error -> extra.statusFault
    }
    val background = when (tone) {
        NoticeTone.Neutral -> MiuixTheme.colorScheme.surfaceContainerHigh
        NoticeTone.Success -> extra.statusIdleSoft
        NoticeTone.Warning -> extra.statusReservedSoft
        NoticeTone.Error -> extra.statusFaultSoft
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PangGuaiRadius.button))
            .background(background)
            .padding(horizontal = 14.dp, vertical = 11.dp)
            .animateContentSize(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = when (tone) {
                NoticeTone.Neutral, NoticeTone.Warning -> PgIcons.info
                NoticeTone.Success -> PgIcons.ok
                NoticeTone.Error -> PgIcons.error
            },
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(PangGuaiSizes.iconSmall),
        )
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1,
            color = accent,
            modifier = Modifier.weight(1f),
        )
        if (actionLabel != null && onAction != null) {
            Button(
                onClick = onAction,
                minHeight = PangGuaiSizes.touchTarget,
                minWidth = 64.dp,
                insideMargin = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                colors = ButtonDefaults.buttonColors(
                    color = accent.copy(alpha = 0.14f).compositeOver(Color.Transparent),
                    contentColor = accent,
                ),
            ) {
                Text(text = actionLabel, style = MiuixTheme.textStyles.footnote1, color = accent)
            }
        }
    }
}

enum class NoticeTone { Neutral, Success, Warning, Error }


// ---------------------------------------------------------------------------------------------
// 分段控件 / 设置行
// ---------------------------------------------------------------------------------------------

/**
 * 分段选择器：用于主题（跟随系统 / 浅色 / 深色）这类少量互斥选项。
 * 选中项用不透明面板 + 主色文字，未选中项保持透明，避免出现 Material3 的描边胶囊观感。
 */
@Composable
fun <T> PgSegmented(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PangGuaiRadius.button))
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            Surface(
                onClick = { onSelect(option) },
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = PangGuaiSizes.touchTarget)
                    .semantics {
                        // 用 this 限定，避免和 PgSegmented 的 selected 参数同名遮蔽
                        this.role = Role.RadioButton
                        this.selected = isSelected
                        contentDescription = label(option)
                    },
                shape = RoundedCornerShape(PangGuaiRadius.button - 1.dp),
                color = if (isSelected) MiuixTheme.colorScheme.surfaceContainer else Color.Transparent,
                contentColor = if (isSelected) {
                    PangGuaiTheme.extra.brand
                } else {
                    MiuixTheme.colorScheme.onSurfaceContainerVariant
                },
                shadowElevation = if (isSelected) 1.dp else 0.dp,
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = PangGuaiSizes.touchTarget),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label(option),
                        style = if (isSelected) MiuixTheme.textStyles.subtitle else MiuixTheme.textStyles.body2,
                        color = if (isSelected) {
                            PangGuaiTheme.extra.brand
                        } else {
                            MiuixTheme.colorScheme.onSurfaceContainerVariant
                        },
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * 设置/入口行：左图标 + 标题副标题 + 右侧值或箭头。
 * 触控高度至少 56dp，整行可点，读屏合并为一个节点。
 */
@Composable
fun PgListRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailingText: String? = null,
    danger: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val accent = if (danger) PangGuaiTheme.extra.statusFault else PangGuaiTheme.extra.brand
    val background = if (danger) PangGuaiTheme.extra.statusFaultSoft else PangGuaiTheme.extra.brandSoft
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PangGuaiRadius.card))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) {
                contentDescription = buildString {
                    append(title)
                    subtitle?.let { append("，").append(it) }
                    trailingText?.let { append("，当前 ").append(it) }
                }
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(background),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(19.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MiuixTheme.textStyles.body1,
                color = if (danger) accent else MiuixTheme.colorScheme.onSurfaceContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                maxLines = 1,
            )
        }
        if (trailing != null) {
            trailing()
        } else if (onClick != null) {
            Icon(
                imageVector = PgIcons.forward,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                modifier = Modifier.size(PangGuaiSizes.iconSmall),
            )
        }
    }
}
