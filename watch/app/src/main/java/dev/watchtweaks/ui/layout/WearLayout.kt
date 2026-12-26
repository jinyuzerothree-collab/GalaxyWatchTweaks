package dev.watchtweaks.ui.layout

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp

/**
 * 圆屏与方屏自适应百分比边距（与 GalaxyWatchContact / WechatSpoof 完全一致，
 * 避免写死 dp 导致圆屏四角内容被裁切）。
 */
@Composable
fun rememberWearListPadding(hasEdgeButton: Boolean = false): PaddingValues {
    val cfg = LocalConfiguration.current
    val w = cfg.screenWidthDp.coerceAtLeast(160)
    val h = cfg.screenHeightDp.coerceAtLeast(160)
    val isRound = cfg.isScreenRound
    val horizontal = (w * if (isRound) 0.052f else 0.03f).dp
    val top = (h * if (isRound) 0.16f else 0.12f).dp
    val bottom = (h * when {
        hasEdgeButton -> 0.06f
        isRound -> 0.22f
        else -> 0.12f
    }).dp
    return PaddingValues(start = horizontal, end = horizontal, top = top, bottom = bottom)
}
