package dev.watchtweaks

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * 侧边栏与配置中心启动器（跨进程安全版）。
 *
 * 注意：此方法可能从 system_server（ctx.packageName == "android"）调用，
 * 因此必须使用显式 ComponentName(KeyMap.MODULE_PKG, ...) 而不能用 Intent(ctx, Class)，
 * 否则会拼出 android/dev.watchtweaks.AppDockActivity 导致 ActivityNotFoundException。
 */
object Sidebar {

    private const val TAG = "WatchTweaks/Sidebar"

    fun show(ctx: Context): Boolean = launchInternal(ctx, "dev.watchtweaks.AppDockActivity")

    fun showSettings(ctx: Context): Boolean = launchInternal(ctx, "dev.watchtweaks.SettingsActivity")

    private fun launchInternal(ctx: Context, className: String): Boolean {
        val intent = Intent().apply {
            component = ComponentName(KeyMap.MODULE_PKG, className)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        return try {
            ctx.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "launch $className failed: $t")
            false
        }
    }
}
