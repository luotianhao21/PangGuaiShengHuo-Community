package io.github.luotianhao21.pangguai.community.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.luotianhao21.pangguai.community.ui.model.Device
import io.github.luotianhao21.pangguai.community.ui.model.DeviceFolder
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 卡片内容（设备 / 文件夹）在这里统一，主页网格、历史网格、订单详情都用同一套排版，
 * 避免“同一个设备在三个页面长得不一样”。
 *
 * 名称规则固定：设备显示备注优先的名字，备注存在时补一行原名小字。
 */
@Composable
fun DeviceCellBody(
    device: Device,
    modifier: Modifier = Modifier,
    glyphSize: Dp = 40.dp,
    glyphInner: Dp = 25.dp,
) {
    Column(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        DeviceGlyphTile(kind = device.kind, size = glyphSize, glyphSize = glyphInner)
        Text(
            text = device.displayName,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        StatusBadge(status = device.status, compact = true)
    }
}

/** 文件夹卡片内容：图形 + 名称 + 设备数量。 */
@Composable
fun FolderCellBody(
    folder: DeviceFolder,
    modifier: Modifier = Modifier,
    glyphSize: Dp = 40.dp,
    glyphInner: Dp = 26.dp,
) {
    Column(
        modifier = modifier.padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FolderGlyphTile(glyph = folder.glyph, size = glyphSize, glyphSize = glyphInner)
        Text(
            text = folder.name,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            text = "${folder.deviceCount} 台设备",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 设备备注存在时用于副标题的原名提示。 */
@Composable
fun OriginalNameCaption(device: Device, modifier: Modifier = Modifier) {
    if (!device.hasCustomName) return
    Text(
        text = "原名 ${device.originalName}",
        modifier = modifier,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 卡片内部的“内容铺满”小工具，保证网格卡片高度固定时不塌陷。 */
internal val CellBodyFill: Modifier
    get() = Modifier.fillMaxSize().size(width = 0.dp, height = 0.dp)

/** 兼容占位：某些场景只需要一个空内容。 */
@Composable
internal fun EmptyCellBody() = Unit
