package dev.watchtweaks.ui.theme

import androidx.compose.runtime.Composable
import androidx.wear.compose.material3.MaterialTheme

/**
 * 严格遵循工作区（GalaxyWatchContact / WechatSpoof / AimaWatch）统一的
 * Google Wear OS Material 3 官方默认主题：
 * 纯黑 OLED 背景、官方默认深色 ColorScheme、系统默认 Roboto Typography 与 Shapes，
 * 不覆盖品牌主色，不自创皮肤或配色体系。
 */
@Composable
fun WatchTweaksTheme(content: @Composable () -> Unit) {
    MaterialTheme(content = content)
}
