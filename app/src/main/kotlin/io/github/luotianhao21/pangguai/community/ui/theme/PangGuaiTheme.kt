package io.github.luotianhao21.pangguai.community.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.TextStyles
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.theme.lightColorScheme

/** 品牌补充色的 CompositionLocal。 */
val LocalPangGuaiColors = staticCompositionLocalOf { LightExtraColors }

/**
 * 项目主题：在真实 Miuix 主题之上叠加本项目的品牌层。
 *
 * 三层结构：
 * 1. [MiuixTheme]（真实库）——按钮、开关、输入框、对话框、导航栏、卡片的容器与内容色；
 * 2. Miuix [Colors] 的品牌改写——用本项目主色替换默认蓝，保持组件语义位不变；
 * 3. [PangGuaiExtraColors]——Miuix 没有语义位的设备类型色、运行状态色、资金色。
 *
 * 刻意不使用 Material3：不需要第二套设计语言参与排版与配色决策。
 */
@Composable
fun PangGuaiTheme(
    dark: Boolean,
    reduceMotion: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = rememberColors(dark)
    val textStyles = if (dark) DarkTextStyles else LightTextStyles
    val extra = if (dark) DarkExtraColors else LightExtraColors
    CompositionLocalProvider(
        LocalPangGuaiColors provides extra,
        LocalReduceMotion provides reduceMotion,
    ) {
        MiuixTheme(
            colors = colors,
            textStyles = textStyles,
            content = content,
        )
    }
}

@Composable
private fun rememberColors(dark: Boolean): Colors = if (dark) DarkBrandColors else LightBrandColors

/** 访问品牌补充色：`PangGuaiTheme.extra.water` 这类写法在各屏保持一致。 */
object PangGuaiTheme {
    val extra: PangGuaiExtraColors
        @Composable @ReadOnlyComposable
        get() = LocalPangGuaiColors.current
}

// ---------------------------------------------------------------------------------------------
// Miuix Colors：只改品牌相关与中性面板，组件语义位保持 Miuix 原意
// ---------------------------------------------------------------------------------------------

private val LightBrandColors: Colors = lightColorScheme(
    primary = Color(0xFF14806C),
    onPrimary = Color.White,
    primaryVariant = Color(0xFF14806C),
    onPrimaryVariant = Color(0xFFBDE7DE),
    primaryContainer = Color(0xFF1E9C84),
    onPrimaryContainer = Color.White,
    disabledPrimary = Color(0xFFC3E4DC),
    disabledOnPrimary = Color(0xFFF4FBFA),
    disabledPrimaryButton = Color(0xFFE3E8E5),
    disabledOnPrimaryButton = Color(0xFF5C6469),
    disabledPrimarySlider = Color(0xFFB6DAD1),
    tertiaryContainer = Color(0xFFE4F4F0),
    onTertiaryContainer = Color(0xFF14806C),
    tertiaryContainerVariant = Color(0xFFE4F4F0),
    background = Color(0xFFF6F7F6),
    onBackground = Color(0xFF14181B),
    onBackgroundVariant = Color(0xFF5C6469),
    surface = Color(0xFFF6F7F6),
    onSurface = Color(0xFF14181B),
    surfaceVariant = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    onSurfaceContainer = Color(0xFF14181B),
    onSurfaceContainerVariant = Color(0xFF626C72),
    surfaceContainerHigh = Color(0xFFEFF1F0),
    onSurfaceContainerHigh = Color(0xFF5E666C),
    surfaceContainerHighest = Color(0xFFE7EAE8),
    onSurfaceContainerHighest = Color(0xFF14181B),
    secondary = Color(0xFFE7EBE9),
    onSecondary = Color(0xFF14181B),
    secondaryVariant = Color(0xFFEFF2F0),
    onSecondaryVariant = Color(0xFF2A3136),
    secondaryContainer = Color(0xFFEFF2F0),
    onSecondaryContainer = Color(0xFF626C72),
    outline = Color(0xFFDBDFDD),
    dividerLine = Color(0xFFE4E8E6),
    error = Color(0xFFC0342B),
    onError = Color.White,
    errorContainer = Color(0xFFFCEAE7),
    onErrorContainer = Color(0xFF5C1610),
    windowDimming = Color(0x66070B0A),
)

private val DarkBrandColors: Colors = darkColorScheme(
    primary = Color(0xFF57C8AF),
    onPrimary = Color(0xFF03231D),
    primaryVariant = Color(0xFF3FB79D),
    onPrimaryVariant = Color(0xFFA9E6D8),
    primaryContainer = Color(0xFF2A9F88),
    onPrimaryContainer = Color(0xFFEAFBF6),
    disabledPrimary = Color(0xFF20443C),
    disabledOnPrimary = Color(0xFF5E7A73),
    disabledPrimaryButton = Color(0xFF20272A),
    disabledOnPrimaryButton = Color(0xFF9AA1A6),
    disabledPrimarySlider = Color(0xFF2C5A50),
    tertiaryContainer = Color(0xFF15322E),
    onTertiaryContainer = Color(0xFF7FDDC8),
    tertiaryContainerVariant = Color(0xFF15322E),
    background = Color(0xFF0D1012),
    onBackground = Color(0xFFF1F3F2),
    onBackgroundVariant = Color(0xFF9AA1A6),
    surface = Color(0xFF0D1012),
    onSurface = Color(0xFFF1F3F2),
    surfaceVariant = Color(0xFF171B1E),
    surfaceContainer = Color(0xFF171B1E),
    onSurfaceContainer = Color(0xFFF1F3F2),
    onSurfaceContainerVariant = Color(0xFF9AA1A6),
    surfaceContainerHigh = Color(0xFF22272B),
    onSurfaceContainerHigh = Color(0xFFC2C8CC),
    surfaceContainerHighest = Color(0xFF2B3136),
    onSurfaceContainerHighest = Color(0xFFF1F3F2),
    secondary = Color(0xFF2A3034),
    onSecondary = Color(0xFFF1F3F2),
    secondaryVariant = Color(0xFF22272B),
    onSecondaryVariant = Color(0xFFE5E8E9),
    secondaryContainer = Color(0xFF22272B),
    onSecondaryContainer = Color(0xFFB4BABE),
    outline = Color(0xFF3A4146),
    dividerLine = Color(0xFF2C3237),
    error = Color(0xFFF08A80),
    onError = Color(0xFF2C0D09),
    errorContainer = Color(0xFF321A18),
    onErrorContainer = Color(0xFFFFD9D3),
    windowDimming = Color(0x99000000),
)

// ---------------------------------------------------------------------------------------------
// 字体层级：中文以“字号紧凑 + 行高宽松 + 字重清晰”为准，标题带轻微负字距
// ---------------------------------------------------------------------------------------------

private fun scale(
    size: Int,
    lineHeight: Float,
    weight: FontWeight = FontWeight.Normal,
    letterSpacing: Float = 0f,
): TextStyle = TextStyle(
    fontSize = size.sp,
    lineHeight = lineHeight.em,
    fontWeight = weight,
    letterSpacing = letterSpacing.sp,
)

private val BrandTextStyles: TextStyles = defaultTextStyles(
    main = scale(15, 1.45f),
    paragraph = scale(16, 1.55f),
    body1 = scale(14, 1.45f),
    body2 = scale(13, 1.4f),
    button = scale(15, 1.25f, FontWeight.SemiBold),
    footnote1 = scale(12, 1.35f),
    footnote2 = scale(11, 1.3f),
    headline1 = scale(17, 1.35f, FontWeight.SemiBold),
    headline2 = scale(15, 1.35f, FontWeight.Medium),
    subtitle = scale(14, 1.35f, FontWeight.SemiBold),
    title1 = scale(28, 1.2f, FontWeight.Bold, -0.3f),
    title2 = scale(22, 1.25f, FontWeight.SemiBold, -0.2f),
    title3 = scale(19, 1.3f, FontWeight.SemiBold, -0.1f),
    title4 = scale(17, 1.3f, FontWeight.SemiBold),
)

private val LightTextStyles: TextStyles = BrandTextStyles
private val DarkTextStyles: TextStyles = BrandTextStyles

/** 供设计说明与预览引用的一组间距常量名，避免文档与代码脱节。 */
internal object ThemeSpec {
    const val BASE_FONT_SIZE = 15
    const val LARGE_TITLE_SIZE = 28
    const val GRID_COLUMNS = 3
}
