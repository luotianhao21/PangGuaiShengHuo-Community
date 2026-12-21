package io.github.luotianhao21.pangguai.community.ui.screens.scan

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.PangGuaiActions
import io.github.luotianhao21.pangguai.community.ui.components.DeviceGlyphTile
import io.github.luotianhao21.pangguai.community.ui.components.PgIconAction
import io.github.luotianhao21.pangguai.community.ui.components.PgSkeleton
import io.github.luotianhao21.pangguai.community.ui.icons.PgIcons
import kotlinx.coroutines.delay
import io.github.luotianhao21.pangguai.community.ui.model.PangGuaiUiState
import io.github.luotianhao21.pangguai.community.ui.model.ScanPhase
import io.github.luotianhao21.pangguai.community.ui.theme.LocalReduceMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiMotion
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiRadius
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSizes
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiSpacing
import io.github.luotianhao21.pangguai.community.ui.theme.PangGuaiTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 停留多久（毫秒）才提示“仍未识别”。足够长，不会在正常的对焦/解码过程中闪出来。 */
private const val SlowScanHintMillis = 8_000L

/**
 * 扫一扫。
 *
 * 相机取景本身由核心/集成层负责：通过 [cameraPreview] 注入真实的 CameraX/AndroidView，
 * 未注入时渲染原创的取景视觉（暗场 + 四角框 + 扫描线），而不是假装能成像。
 *
 * 五种状态都要有明确出口：权限被拒、识别中、无结果、错误、识别成功。
 * 相册入口始终可用（权限被拒时也不必先给相机权限）。
 */
@Composable
fun ScanScreen(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
    cameraPreview: (@Composable BoxScope.() -> Unit)? = null,
) {
    val scan = state.scan
    val extra = PangGuaiTheme.extra
    val reduceMotion = LocalReduceMotion.current

    // 非阻断的“等太久”提示：进入 Scanning 后 8 秒仍在同一阶段才出现。
    // phase 一变，LaunchedEffect 就被取消并重置，不会残留到权限/错误/结果页；
    // 全程不改 phase、不禁用相机/相册/手电，也不播放动效（避免闪烁）。
    var showSlowScanHint by remember { mutableStateOf(false) }
    LaunchedEffect(scan.phase) {
        showSlowScanHint = false
        if (scan.phase == ScanPhase.Scanning) {
            delay(SlowScanHintMillis)
            showSlowScanHint = true
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(extra.scannerVeil),
    ) {
        if (cameraPreview != null) {
            cameraPreview()
        } else {
            ScannerBackdrop()
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = PangGuaiSpacing.pageHorizontal),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ScannerTopBar(
                torchOn = scan.torchOn,
                torchAvailable = scan.torchAvailable,
                onClose = actions::closeScan,
                onToggleTorch = actions::toggleTorch,
            )
            // 中间区域可滚动：小屏 / 大字号 / 展开结果卡时不会把底部按钮顶出屏幕。
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
            Spacer(Modifier.height(PangGuaiSpacing.lg))
            ViewFinder(
                active = scan.phase == ScanPhase.Scanning || scan.phase == ScanPhase.Analyzing,
                reduceMotion = reduceMotion,
            )
            Spacer(Modifier.height(PangGuaiSpacing.md))
            Text(
                text = scan.hint ?: when (scan.phase) {
                    ScanPhase.PermissionDenied -> "相机权限被拒绝，可以从相册选图识别"
                    ScanPhase.NoResult -> "没有识别到设备，换个角度或从相册选一张清晰的图"
                    ScanPhase.Error -> "识别失败"
                    ScanPhase.Analyzing -> "正在识别…"
                    ScanPhase.Found -> "识别成功"
                    else -> "对准设备上的二维码"
                },
                style = MiuixTheme.textStyles.body1,
                color = Color.White.copy(alpha = 0.86f),
                textAlign = TextAlign.Center,
            )
            if (showSlowScanHint) {
                Spacer(Modifier.height(PangGuaiSpacing.xs))
                Text(
                    text = "仍未识别？请让二维码充满取景框并保持稳定；屏幕反光时可调高亮度或换角度，也可从相册选图。",
                    style = MiuixTheme.textStyles.footnote1,
                    color = Color.White.copy(alpha = 0.78f),
                    textAlign = TextAlign.Center,
                )
            }
            if (scan.cameraUnavailableReason != null) {
                Spacer(Modifier.height(PangGuaiSpacing.xs))
                Text(
                    text = scan.cameraUnavailableReason,
                    style = MiuixTheme.textStyles.footnote2,
                    color = Color.White.copy(alpha = 0.6f),
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(PangGuaiSpacing.md))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = PangGuaiSpacing.lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "二维码通常在设备门内侧、显示屏下方或机身贴纸上",
                    style = MiuixTheme.textStyles.footnote2,
                    color = Color.White.copy(alpha = 0.42f),
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = "识别成功后，可在调用页右上角把设备添加到首页",
                    style = MiuixTheme.textStyles.footnote2,
                    color = Color.White.copy(alpha = 0.42f),
                    textAlign = TextAlign.Center,
                )
            }

            when (scan.phase) {
                ScanPhase.Analyzing -> {
                    PgSkeleton(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        cornerRadius = PangGuaiRadius.button,
                    )
                    Spacer(Modifier.height(PangGuaiSpacing.sm))
                }

                ScanPhase.PermissionDenied -> {
                    ScannerPanel(
                        title = "需要相机权限",
                        body = "授权后可直接扫码；也可以先用相册里的二维码图片。",
                        primaryLabel = "去授权",
                        onPrimary = actions::requestScanPermission,
                        secondaryLabel = "从相册选择",
                        onSecondary = { actions.pickScanImage("相册") },
                    )
                    Spacer(Modifier.height(PangGuaiSpacing.sm))
                }

                ScanPhase.Error -> {
                    ScannerPanel(
                        title = "识别失败",
                        body = scan.error?.message ?: "请重试，或换一张更清晰的二维码图片。",
                        primaryLabel = "重试",
                        onPrimary = actions::retryScan,
                        secondaryLabel = "从相册选择",
                        onSecondary = { actions.pickScanImage("相册") },
                    )
                    Spacer(Modifier.height(PangGuaiSpacing.sm))
                }

                ScanPhase.NoResult -> {
                    ScannerPanel(
                        title = "没有识别到设备",
                        body = "确认二维码完整入框；仍是失败可尝试相册选图。",
                        primaryLabel = "继续扫描",
                        onPrimary = actions::retryScan,
                        secondaryLabel = "从相册选择",
                        onSecondary = { actions.pickScanImage("相册") },
                    )
                    Spacer(Modifier.height(PangGuaiSpacing.sm))
                }

                ScanPhase.Found -> {
                    val recognition = scan.recognition
                    if (recognition != null) {
                        FoundCard(
                            title = recognition.originalName,
                            subtitle = buildString {
                                append(recognition.kind.label)
                                recognition.locationLabel?.let { append(" · ").append(it) }
                                append(" · ").append(recognition.code)
                            },
                            onConfirm = actions::confirmScanResult,
                            onRescan = actions::retryScan,
                        )
                        Spacer(Modifier.height(PangGuaiSpacing.sm))
                    }
                }

                else -> Unit
            }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = PangGuaiSpacing.xl),
                horizontalArrangement = Arrangement.spacedBy(PangGuaiSpacing.sm, Alignment.CenterHorizontally),
            ) {
                ScannerAction(
                    label = if (scan.albumBusy) "读取中…" else "从相册选择",
                    icon = PgIcons.album,
                    enabled = !scan.albumBusy,
                    onClick = { actions.pickScanImage("相册") },
                )
                ScannerAction(
                    label = "手电筒",
                    icon = PgIcons.flashlight,
                    enabled = scan.torchAvailable,
                    active = scan.torchOn,
                    onClick = actions::toggleTorch,
                )
            }
        }
    }
}

/** 取景暗场：中心略亮的径向渐变，避免纯黑显得像加载失败。 */
@Composable
private fun ScannerBackdrop() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1B2027), Color(0xFF0A0C10)),
                    center = Offset.Unspecified,
                    radius = 900f,
                ),
            ),
    )
}

@Composable
private fun ScannerTopBar(
    torchOn: Boolean,
    torchAvailable: Boolean,
    onClose: () -> Unit,
    onToggleTorch: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = PangGuaiSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PgIconAction(
            icon = PgIcons.close,
            contentDescription = "关闭扫一扫",
            onClick = onClose,
            tint = Color.White,
        )
        Text(
            text = "扫一扫",
            style = MiuixTheme.textStyles.headline1,
            color = Color.White,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
        )
        PgIconAction(
            icon = PgIcons.flashlight,
            contentDescription = if (torchOn) "关闭手电筒" else "打开手电筒",
            onClick = onToggleTorch,
            enabled = torchAvailable,
            tint = if (torchOn) PangGuaiTheme.extra.scannerBeam else Color.White,
        )
    }
}

/** 取景框：四角描边 + 上下往复的扫描线；减少动效时只留静态框与中线。 */
@Composable
private fun ViewFinder(active: Boolean, reduceMotion: Boolean) {
    val frame = PangGuaiTheme.extra.scannerFrame
    val beamColor = PangGuaiTheme.extra.scannerBeam
    val transition = rememberInfiniteTransition(label = "scan-beam")
    val progress by transition.animateFloat(
        initialValue = 0.06f,
        targetValue = 0.94f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "scan-beam-progress",
    )
    Box(
        modifier = Modifier
            .size(264.dp)
            .semantics { contentDescription = "取景区" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val corner = 34.dp.toPx()
            val stroke = 3.dp.toPx()
            val w = size.width
            val h = size.height
            val points = listOf(
                // 左上
                Offset(0f, corner) to Offset(0f, 0f),
                Offset(0f, 0f) to Offset(corner, 0f),
                // 右上
                Offset(w - corner, 0f) to Offset(w, 0f),
                Offset(w, 0f) to Offset(w, corner),
                // 右下
                Offset(w, h - corner) to Offset(w, h),
                Offset(w, h) to Offset(w - corner, h),
                // 左下
                Offset(corner, h) to Offset(0f, h),
                Offset(0f, h) to Offset(0f, h - corner),
            )
            points.forEach { (start, end) ->
                drawLine(
                    color = frame,
                    start = start,
                    end = end,
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
            drawRoundRect(
                color = Color.White.copy(alpha = 0.06f),
                size = Size(w, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        if (active) {
            val beamY = if (reduceMotion) 0.5f else progress
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .offset { androidx.compose.ui.unit.IntOffset(0, (264.dp.toPx() * beamY).toInt()) },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, beamColor, Color.Transparent),
                            ),
                        ),
                )
            }
        }
    }
}

@Composable
private fun ScannerPanel(
    title: String,
    body: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String?,
    onSecondary: (() -> Unit)?,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PangGuaiRadius.sheet),
        color = Color(0xF21A1E24),
        contentColor = Color.White,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text = title, style = MiuixTheme.textStyles.headline1, color = Color.White)
            Text(
                text = body,
                style = MiuixTheme.textStyles.footnote1,
                color = Color.White.copy(alpha = 0.72f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (secondaryLabel != null && onSecondary != null) {
                    TextButton(
                        text = secondaryLabel,
                        onClick = onSecondary,
                        minHeight = PangGuaiSizes.touchTarget,
                        colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(
                            color = Color.White.copy(alpha = 0.10f),
                            textColor = Color.White,
                        ),
                    )
                }
                Button(
                    onClick = onPrimary,
                    minHeight = PangGuaiSizes.touchTarget,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(text = primaryLabel, style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

@Composable
private fun FoundCard(
    title: String,
    subtitle: String,
    onConfirm: () -> Unit,
    onRescan: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(PangGuaiRadius.sheet),
        color = Color(0xF21A1E24),
        contentColor = Color.White,
        shadowElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(Color.White.copy(alpha = 0.10f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = PgIcons.ok,
                        contentDescription = null,
                        tint = PangGuaiTheme.extra.scannerBeam,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(PangGuaiSpacing.sm))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MiuixTheme.textStyles.headline1,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MiuixTheme.textStyles.footnote1,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                TextButton(
                    text = "重新扫描",
                    onClick = onRescan,
                    minHeight = PangGuaiSizes.touchTarget,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(
                        color = Color.White.copy(alpha = 0.10f),
                        textColor = Color.White,
                    ),
                )
                Button(
                    onClick = onConfirm,
                    minHeight = PangGuaiSizes.touchTarget,
                    colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.buttonColorsPrimary(),
                ) {
                    Text(text = "去调用", style = MiuixTheme.textStyles.button)
                }
            }
        }
    }
}

@Composable
private fun ScannerAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    active: Boolean = false,
) {
    val tint = when {
        !enabled -> Color.White.copy(alpha = 0.35f)
        active -> PangGuaiTheme.extra.scannerBeam
        else -> Color.White
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(PangGuaiRadius.chip),
        color = if (active) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.08f),
        contentColor = tint,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(PangGuaiSizes.iconSmall),
            )
            Text(text = label, style = MiuixTheme.textStyles.footnote1, color = tint, maxLines = 1)
        }
    }
}
