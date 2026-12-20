package io.github.luotianhao21.pangguai.community.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 间距标尺。全部 UI 间距只从这里取值，避免各屏自成一套。
 * 4dp 基准，8 的倍数为主，16 为页面内边距，20 为模块间距。
 */
object PangGuaiSpacing {
    val xxs: Dp = 4.dp
    val xs: Dp = 8.dp
    val sm: Dp = 12.dp
    val md: Dp = 16.dp
    val lg: Dp = 20.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp

    /** 页面左右安全内边距。 */
    val pageHorizontal: Dp = 16.dp

    /** 三列卡片网格的水平间距。 */
    val gridGutter: Dp = 10.dp

    /** 三列卡片网格的垂直间距。 */
    val gridRowGutter: Dp = 12.dp
}

/**
 * 圆角令牌。Miuix 默认卡角 16dp，这里整体抬一档做成“圆润但不软塌”的家族：
 * 大卡片 20dp、弹窗 26dp、底部面板 28dp、胶囊 1000dp。
 */
object PangGuaiRadius {
    val card: Dp = 20.dp
    val cardCompact: Dp = 18.dp
    val sheet: Dp = 28.dp
    val dialog: Dp = 26.dp
    val button: Dp = 16.dp
    val fab: Dp = 20.dp
    val chip: Dp = 1000.dp
    val badge: Dp = 8.dp
}

/** 尺寸与触控令牌。所有可点区域不得小于 [touchTarget]。 */
object PangGuaiSizes {
    val touchTarget: Dp = 48.dp
    val iconSmall: Dp = 16.dp
    val iconMedium: Dp = 22.dp
    val iconLarge: Dp = 28.dp
    val deviceGlyph: Dp = 34.dp
    val folderGlyph: Dp = 34.dp
    val fab: Dp = 56.dp
    val gridCardMinHeight: Dp = 118.dp
    val badgeDot: Dp = 7.dp
    val hairline: Dp = 1.dp
}

/**
 * 动效令牌。
 *
 * 数值取自本项目设计稿（Lucian #255 拖动 / #358 长按预览 / #076 锚定气泡）的时序，
 * 但全部改写成 Compose 规格：进入用 [enterEasing]，回弹用 [springEasing]，拖动落位 280ms。
 * 所有时长都要经过 [duration] 处理，减少动效开关打开时统一压到 0。
 */
object PangGuaiMotion {
    const val instantMs: Int = 0
    const val pressMs: Int = 90
    const val fastMs: Int = 160
    const val baseMs: Int = 220
    const val slowMs: Int = 320
    const val pageMs: Int = 280
    const val listStaggerMs: Int = 40
    const val snackbarMs: Long = 2_600L

    /** 标准进出曲线：cubic-bezier(.2,.8,.2,1)。 */
    val enterEasing: Easing = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)

    /** 回弹曲线：cubic-bezier(.34,1.45,.64,1)，只用于落位／弹出这类“有物理感”的动作。 */
    val springEasing: Easing = CubicBezierEasing(0.34f, 1.45f, 0.64f, 1f)

    /** 卡片拿起时的缩放。 */
    const val liftedScale: Float = 1.04f
    const val liftedRotation: Float = 2.2f
    const val pressedScale: Float = 0.96f

    /** 把“设计时长”换算成实际时长：减少动效时一律归零。 */
    fun duration(millis: Int, reduceMotion: Boolean): Int = if (reduceMotion) 0 else millis

    /** 通用补间规格。减少动效时退化为瞬间切换，状态切换依然是完整的。 */
    fun <T> tweenSpec(millis: Int, reduceMotion: Boolean, easing: Easing = enterEasing): FiniteAnimationSpec<T> =
        tween(durationMillis = duration(millis, reduceMotion), easing = easing)

    /** 回弹规格。减少动效时用无过冲的极短补间，避免“卡一下”。 */
    fun <T> springSpec(reduceMotion: Boolean, damping: Float = 0.72f, stiffness: Float = 520f): FiniteAnimationSpec<T> =
        if (reduceMotion) {
            tween(durationMillis = 0)
        } else {
            spring(dampingRatio = damping, stiffness = stiffness, visibilityThreshold = null)
        }

    /** 无回弹的平滑弹簧，用于页面／列表进入。 */
    fun <T> gentleSpringSpec(reduceMotion: Boolean): FiniteAnimationSpec<T> =
        if (reduceMotion) {
            tween(durationMillis = 0)
        } else {
            spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
        }
}

/**
 * 全局“减少动效”开关。由设置页或系统无障碍设置决定；组件内部只读它，不自己判断系统。
 */
val LocalReduceMotion = staticCompositionLocalOf { false }
