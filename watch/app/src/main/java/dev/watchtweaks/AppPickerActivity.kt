package dev.watchtweaks

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.wear.compose.material3.AppScaffold
import dev.watchtweaks.ui.PinnedAppsScreen
import dev.watchtweaks.ui.theme.WatchTweaksTheme

/**
 * 常用应用固定 / 取消固定管理页入口（Wear OS Compose Material 3）。
 */
class AppPickerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            WatchTweaksTheme {
                AppScaffold {
                    PinnedAppsScreen(onDone = { finish() })
                }
            }
        }
    }
}
