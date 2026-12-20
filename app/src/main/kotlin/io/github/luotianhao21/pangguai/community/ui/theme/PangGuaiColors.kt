package io.github.luotianhao21.pangguai.community.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * 项目自有品牌色板。
 *
 * 与 Miuix 的 [top.yukonga.miuix.kmp.theme.Colors] 并行存在：
 * - Miuix 色板负责组件外观（按钮、开关、对话框、导航栏）；
 * - 本类补充 Miuix 没有语义位的“设备类型色 / 运行状态色 / 资金色”。
 *
 * 取色思路（原创，不复用官方版/社区版 APK 的视觉）：主色是偏冷的“井青”，
 * 用户场景是洗衣房与饮水机的水汽感；四类设备用互相可区分的青、靛、暖橙、紫；
 * 状态色只承担语义，不参与品牌装饰，避免和类型色混淆。
 */
@Immutable
data class PangGuaiExtraColors(
    // 品牌
    val brand: Color,
    val brandSoft: Color,
    val brandOn: Color,
    val accent: Color,
    val accentSoft: Color,
    // 设备类型
    val washerDryer: Color,
    val washerDryerSoft: Color,
    val water: Color,
    val waterSoft: Color,
    val shower: Color,
    val showerSoft: Color,
    val hairDryer: Color,
    val hairDryerSoft: Color,
    // 运行状态
    val statusIdle: Color,
    val statusBusy: Color,
    val statusReserved: Color,
    val statusOffline: Color,
    val statusFault: Color,
    val statusIdleSoft: Color,
    val statusBusySoft: Color,
    val statusReservedSoft: Color,
    val statusOfflineSoft: Color,
    val statusFaultSoft: Color,
    // 资金与订单
    val money: Color,
    val moneySoft: Color,
    // 扫码取景
    val scannerVeil: Color,
    val scannerFrame: Color,
    val scannerBeam: Color,
    // 骨架屏
    val skeleton: Color,
    val skeletonHighlight: Color,
)

/** 亮色主题品牌色板。 */
val LightExtraColors = PangGuaiExtraColors(
    brand = Color(0xFF12735F),
    brandSoft = Color(0xFFE4F4F0),
    brandOn = Color(0xFFFFFFFF),
    accent = Color(0xFFE98A2B),
    accentSoft = Color(0xFFFDF0E0),
    washerDryer = Color(0xFF2F5ECC),
    washerDryerSoft = Color(0xFFE7EEFD),
    water = Color(0xFF0C6E80),
    waterSoft = Color(0xFFE1F3F6),
    shower = Color(0xFFA34F12),
    showerSoft = Color(0xFFFBEDE1),
    hairDryer = Color(0xFF7442B4),
    hairDryerSoft = Color(0xFFF1E9FA),
    statusIdle = Color(0xFF11703F),
    statusBusy = Color(0xFF1F62C9),
    statusReserved = Color(0xFF8A5E00),
    statusOffline = Color(0xFF5C636E),
    statusFault = Color(0xFFC0342B),
    statusIdleSoft = Color(0xFFE3F5EA),
    statusBusySoft = Color(0xFFE6EEFB),
    statusReservedSoft = Color(0xFFFDF2D8),
    statusOfflineSoft = Color(0xFFEFF0F2),
    statusFaultSoft = Color(0xFFFCEAE7),
    money = Color(0xFF9C5B00),
    moneySoft = Color(0xFFFBEFD9),
    scannerVeil = Color(0xF0101318),
    scannerFrame = Color(0xF2FFFFFF),
    scannerBeam = Color(0xFF5BEBD4),
    skeleton = Color(0xFFEDEEF1),
    skeletonHighlight = Color(0xFFF7F8FA),
)

/** 暗色主题品牌色板。品牌色提亮、柔色底改为低透明度同色相，保证暗底上仍然可读。 */
val DarkExtraColors = PangGuaiExtraColors(
    brand = Color(0xFF57C8AF),
    brandSoft = Color(0xFF15322E),
    brandOn = Color(0xFF04120F),
    accent = Color(0xFFF2AE5F),
    accentSoft = Color(0xFF33260F),
    washerDryer = Color(0xFF8FAEF8),
    washerDryerSoft = Color(0xFF1B2438),
    water = Color(0xFF63C9DA),
    waterSoft = Color(0xFF112B31),
    shower = Color(0xFFF0A769),
    showerSoft = Color(0xFF332414),
    hairDryer = Color(0xFFC2A0EE),
    hairDryerSoft = Color(0xFF271C36),
    statusIdle = Color(0xFF6FD79B),
    statusBusy = Color(0xFF8FB8FA),
    statusReserved = Color(0xFFE7C173),
    statusOffline = Color(0xFF9BA3B0),
    statusFault = Color(0xFFFF9C90),
    statusIdleSoft = Color(0xFF13291D),
    statusBusySoft = Color(0xFF16223A),
    statusReservedSoft = Color(0xFF2E2713),
    statusOfflineSoft = Color(0xFF23252B),
    statusFaultSoft = Color(0xFF321A18),
    money = Color(0xFFF0C071),
    moneySoft = Color(0xFF2F2614),
    scannerVeil = Color(0xF0060709),
    scannerFrame = Color(0xF2FFFFFF),
    scannerBeam = Color(0xFF6BF3DC),
    skeleton = Color(0xFF24262C),
    skeletonHighlight = Color(0xFF2E3138),
)
