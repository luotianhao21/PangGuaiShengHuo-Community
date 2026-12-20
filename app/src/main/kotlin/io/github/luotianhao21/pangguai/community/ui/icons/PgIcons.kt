package io.github.luotianhao21.pangguai.community.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.model.DeviceKind
import io.github.luotianhao21.pangguai.community.ui.model.FolderGlyph
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AccountsSync
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.icon.symbol.AddFolder
import top.yukonga.miuix.kmp.icon.symbol.Album1
import top.yukonga.miuix.kmp.icon.symbol.ArrowDown
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.CloudFill
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Error1
import top.yukonga.miuix.kmp.icon.symbol.Flashlight
import top.yukonga.miuix.kmp.icon.symbol.FolderFill
import top.yukonga.miuix.kmp.icon.symbol.HomeScreen
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Power
import top.yukonga.miuix.kmp.icon.symbol.Profile
import top.yukonga.miuix.kmp.icon.symbol.Recent
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Scan
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Starred
import top.yukonga.miuix.kmp.icon.symbol.SystemUpdate
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.icon.symbol.Timer
import top.yukonga.miuix.kmp.icon.symbol.Wallet
import top.yukonga.miuix.kmp.symbol.toImageVector

/**
 * 图标总表。
 *
 * 两个来源，职责分开：
 * - 设备与文件夹图形：本项目 `design/svg` 原创母版，经生成脚本落成 [GeneratedIconPaths]，
 *   这里用 [composeSvgIcon] 在 Compose 里重新描边（单色描边，交给 `Icon` 的 tint 上色）；
 * - 通用操作图标（返回、添加、删除、扫码…）：直接使用 Miuix 自带的可变字重符号，
 *   与组件库的字形语言保持一致。
 *
 * 所有 ImageVector 都惰性构造并全局复用，避免每帧重建路径。
 */
object PgIcons {

    // ---- 设备类型（原创） ----
    val washerDryer: ImageVector by lazy { composeSvgIcon("washer-dryer", GeneratedIconPaths.DeviceWasherDryer) }
    val water: ImageVector by lazy { composeSvgIcon("water", GeneratedIconPaths.DeviceWater) }
    val shower: ImageVector by lazy { composeSvgIcon("shower", GeneratedIconPaths.DeviceShower) }
    val hairDryer: ImageVector by lazy { composeSvgIcon("hair-dryer", GeneratedIconPaths.DeviceHairDryer) }

    // ---- 文件夹图形（原创） ----
    val folderHeart: ImageVector by lazy { composeSvgIcon("folder-heart", GeneratedIconPaths.FolderHeart) }
    val folderStar: ImageVector by lazy { composeSvgIcon("folder-star", GeneratedIconPaths.FolderStar) }
    val folderWater: ImageVector by lazy { composeSvgIcon("folder-water", GeneratedIconPaths.FolderWater) }
    val folderBolt: ImageVector by lazy { composeSvgIcon("folder-bolt", GeneratedIconPaths.FolderBolt) }
    val folderLeaf: ImageVector by lazy { composeSvgIcon("folder-leaf", GeneratedIconPaths.FolderLeaf) }
    val folderHome: ImageVector by lazy { composeSvgIcon("folder-home", GeneratedIconPaths.FolderHome) }

    /** 应用标识（原创，仅应用内展示）。 */
    val appMark: ImageVector by lazy {
        composeSvgIcon("app-mark", GeneratedIconPaths.AppMark, viewport = 48f, strokeWidth = 2.6f)
    }

    // ---- 一级导航 ----
    val tabHome: ImageVector by lazy { MiuixIcons.Symbol.HomeScreen.toImageVector() }
    val tabHistory: ImageVector by lazy { MiuixIcons.Symbol.Recent.toImageVector() }
    val tabOrders: ImageVector by lazy { MiuixIcons.Symbol.Wallet.toImageVector() }
    val tabProfile: ImageVector by lazy { MiuixIcons.Symbol.Profile.toImageVector() }

    // ---- 操作 ----
    val scan: ImageVector by lazy { MiuixIcons.Symbol.Scan.toImageVector() }
    val addFolder: ImageVector by lazy { MiuixIcons.Symbol.AddFolder.toImageVector() }
    val add: ImageVector by lazy { MiuixIcons.Symbol.Add.toImageVector() }
    val album: ImageVector by lazy { MiuixIcons.Symbol.Album1.toImageVector() }
    val flashlight: ImageVector by lazy { MiuixIcons.Symbol.Flashlight.toImageVector() }
    val close: ImageVector by lazy { MiuixIcons.Symbol.Close1.toImageVector() }
    val back: ImageVector by lazy { MiuixIcons.Symbol.ChevronBackward.toImageVector() }
    val forward: ImageVector by lazy { MiuixIcons.Symbol.ChevronForward.toImageVector() }
    val ok: ImageVector by lazy { MiuixIcons.Symbol.Ok.toImageVector() }
    val delete: ImageVector by lazy { MiuixIcons.Symbol.Delete.toImageVector() }
    val edit: ImageVector by lazy { MiuixIcons.Symbol.Edit.toImageVector() }
    val refresh: ImageVector by lazy { MiuixIcons.Symbol.Refresh.toImageVector() }
    val settings: ImageVector by lazy { MiuixIcons.Symbol.Settings.toImageVector() }
    val theme: ImageVector by lazy { MiuixIcons.Symbol.Theme.toImageVector() }
    val info: ImageVector by lazy { MiuixIcons.Symbol.Info.toImageVector() }
    val error: ImageVector by lazy { MiuixIcons.Symbol.Error1.toImageVector() }
    val timer: ImageVector by lazy { MiuixIcons.Symbol.Timer.toImageVector() }
    val starred: ImageVector by lazy { MiuixIcons.Symbol.Starred.toImageVector() }
    val folderSolid: ImageVector by lazy { MiuixIcons.Symbol.FolderFill.toImageVector() }
    val cloud: ImageVector by lazy { MiuixIcons.Symbol.CloudFill.toImageVector() }
    val sync: ImageVector by lazy { MiuixIcons.Symbol.AccountsSync.toImageVector() }
    val update: ImageVector by lazy { MiuixIcons.Symbol.SystemUpdate.toImageVector() }
    val power: ImageVector by lazy { MiuixIcons.Symbol.Power.toImageVector() }
    val arrowDown: ImageVector by lazy { MiuixIcons.Symbol.ArrowDown.toImageVector() }

    /** 设备类型 → 图形。 */
    fun device(kind: DeviceKind): ImageVector = when (kind) {
        DeviceKind.WasherDryer -> washerDryer
        DeviceKind.Water -> water
        DeviceKind.Shower -> shower
        DeviceKind.HairDryer -> hairDryer
    }

    /** 文件夹图形 → 图形。 */
    fun folder(glyph: FolderGlyph): ImageVector = when (glyph) {
        FolderGlyph.Heart -> folderHeart
        FolderGlyph.Star -> folderStar
        FolderGlyph.Water -> folderWater
        FolderGlyph.Bolt -> folderBolt
        FolderGlyph.Leaf -> folderLeaf
        FolderGlyph.Home -> folderHome
    }
}

/**
 * 把 SVG 的 `d` 字符串转成 Compose [ImageVector]。
 *
 * 只支持“单一描边风格”的图形（本项目母版全部如此）：填充为空、描边为实心黑，
 * 这样 `Icon(tint = ...)` 的颜色滤镜可以直接替换颜色，暗色主题不用第二套素材。
 */
private fun composeSvgIcon(
    name: String,
    pathData: String,
    viewport: Float = 24f,
    strokeWidth: Float = 1.8f,
): ImageVector {
    val nodes = PathParser().parsePathString(pathData).toNodes()
    return ImageVector.Builder(
        name = name,
        defaultWidth = viewport.dp,
        defaultHeight = viewport.dp,
        viewportWidth = viewport,
        viewportHeight = viewport,
    ).addPath(
        pathData = nodes,
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = strokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}
