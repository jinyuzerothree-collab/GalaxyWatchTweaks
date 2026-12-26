package dev.watchtweaks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.IBinder
import android.util.Log
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 当前手表 UI 五页面检测器（system_server 侧，真实信号版）。
 *
 * 修复旧版读取不存在的 Settings.Secure("last_top_window") 导致永远返回 FACE 的问题：
 * 1. 优先读取 SysUiPageHook 实时同步过来的三星 Wear SysUI 精确 UiMode（FACE / TILE / NOTIFY / CONTROL / LAUNCHER）
 *    以及原生 QUICK_PANEL_STATE_OPENED / CLOSED 广播；
 * 2. 结合 PhoneWindowManager 内部真实焦点窗口字段（mExt.mSystemKeyPolicy.mFocusedWindow 及
 *    mWindowManagerInternal.getKeyInterceptionInfoFromToken(iBinder).windowTitle）判断当前是否在 SysUI 主宿主；
 * 3. 若焦点在非 SysUI 应用窗口，按窗口类名规则匹配并限频记录未映射窗口，兜底回退 FACE。
 */
object PageDetector {

    private const val TAG = "WatchTweaks/Page"

    const val ACTION_SYSUI_PAGE = "dev.watchtweaks.ACTION_SYSUI_PAGE"
    const val EXTRA_PAGE = "page"
    const val EXTRA_RAW_MODE = "raw_mode"

    private const val ACTION_QUICK_PANEL_OPENED = "com.google.android.apps.wearable.systemui.QUICK_PANEL_STATE_OPENED"
    private const val ACTION_QUICK_PANEL_CLOSED = "com.google.android.apps.wearable.systemui.QUICK_PANEL_STATE_CLOSED"

    private val receiverRegistered = AtomicBoolean(false)

    @Volatile private var lastSysUiPage: KeyMap.Page = KeyMap.Page.FACE
    @Volatile private var lastSysUiRawMode: String = "INIT"
    @Volatile private var quickPanelOpened: Boolean = false
    @Volatile private var lastUnmappedWindow: String = ""
    @Volatile private var lastUnmappedLogAt: Long = 0L

    private val WINDOW_RULES = listOf(
        "quickpanel" to KeyMap.Page.CONTROL,
        "quick_settings" to KeyMap.Page.CONTROL,
        "control" to KeyMap.Page.CONTROL,
        "notification" to KeyMap.Page.NOTIFY,
        "wnoti" to KeyMap.Page.NOTIFY,
        "tile" to KeyMap.Page.TILE,
        "carousel" to KeyMap.Page.TILE,
        "launcher" to KeyMap.Page.LAUNCHER,
        "applist" to KeyMap.Page.LAUNCHER,
        "apps" to KeyMap.Page.LAUNCHER,
        "watchface" to KeyMap.Page.FACE,
        "clock" to KeyMap.Page.FACE
    )

    /** 在 system_server 中注册一次页面状态接收器 */
    fun registerSystemReceivers(systemCtx: Context) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(ACTION_SYSUI_PAGE)
            addAction(ACTION_QUICK_PANEL_OPENED)
            addAction(ACTION_QUICK_PANEL_CLOSED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_QUICK_PANEL_OPENED -> {
                        quickPanelOpened = true
                        lastSysUiPage = KeyMap.Page.CONTROL
                        lastSysUiRawMode = "QUICK_PANEL_OPENED"
                    }
                    ACTION_QUICK_PANEL_CLOSED -> {
                        quickPanelOpened = false
                        if (lastSysUiPage == KeyMap.Page.CONTROL) {
                            lastSysUiPage = KeyMap.Page.FACE
                            lastSysUiRawMode = "QUICK_PANEL_CLOSED"
                        }
                    }
                    ACTION_SYSUI_PAGE -> {
                        val pageName = intent.getStringExtra(EXTRA_PAGE) ?: return
                        val parsed = KeyMap.Page.values().firstOrNull { it.name == pageName } ?: return
                        lastSysUiPage = parsed
                        lastSysUiRawMode = intent.getStringExtra(EXTRA_RAW_MODE) ?: pageName
                        quickPanelOpened = (parsed == KeyMap.Page.CONTROL)
                    }
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                systemCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                systemCtx.registerReceiver(receiver, filter)
            }
        } catch (t: Throwable) {
            receiverRegistered.set(false)
            Log.w(TAG, "registerSystemReceivers failed: $t")
        }
    }

    /** 主入口：优先判定息屏 / AOD 待机态（返回 SCREEN_OFF），亮屏时结合 PWM 焦点窗口与 SysUI UiMode 返回对应页面 */
    fun currentPage(pwm: Any?, focusedToken: IBinder?, systemCtx: Context): KeyMap.Page {
        val pm = runCatching { systemCtx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager }.getOrNull()
        if (pm != null && !pm.isInteractive) {
            return KeyMap.Page.SCREEN_OFF
        }
        if (quickPanelOpened) return KeyMap.Page.CONTROL

        val top = topWindowDescriptor(pwm, focusedToken)
        if (top.isNullOrBlank()) {
            return lastSysUiPage
        }
        val lower = top.lowercase()

        // 焦点位于三星 Wear SysUI 主宿主窗口时，直接使用 SysUiPageHook 实时上报的精确页面
        if (lower.contains("com.samsung.android.wearable.sysui") ||
            lower.contains("clockwork.sysui") ||
            lower.contains("sysuiactivity")
        ) {
            return lastSysUiPage
        }

        for ((keyword, page) in WINDOW_RULES) {
            if (lower.contains(keyword)) return page
        }

        val now = System.currentTimeMillis()
        if (top != lastUnmappedWindow || now - lastUnmappedLogAt > 5000L) {
            lastUnmappedWindow = top
            lastUnmappedLogAt = now
            Log.d(TAG, "unmapped top window: $top (lastSysUi=$lastSysUiPage/$lastSysUiRawMode)")
        }
        return KeyMap.Page.FACE
    }

    /** 兼容旧签名调用 */
    fun currentPage(systemCtx: Context): KeyMap.Page = currentPage(null, null, systemCtx)

    /** 公开当前焦点窗口/顶层任务描述符，供手势系统冲突守卫判断来电/通话/闹钟/计时器/相机前台场景 */
    fun currentTopWindowDescriptor(pwm: Any?, systemCtx: Context): String {
        val fromPwm = topWindowDescriptor(pwm, null)
        if (!fromPwm.isNullOrBlank()) return fromPwm
        return runCatching {
            val am = systemCtx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            @Suppress("DEPRECATION")
            val top = am?.getRunningTasks(1)?.firstOrNull()?.topActivity
            if (top != null) "${top.packageName}/${top.className}" else ""
        }.getOrDefault("")
    }

    /**
     * 直接从 PhoneWindowManager 内部状态读取当前焦点窗口描述符（L300XXS2BZF4 反编译实锤）：
     * 1) pwm.mExt.mSystemKeyPolicy.mFocusedWindow（String）
     * 2) pwm.mWindowManagerInternal.getKeyInterceptionInfoFromToken(focusedToken).windowTitle
     */
    private fun topWindowDescriptor(pwm: Any?, focusedToken: IBinder?): String? {
        if (pwm == null) return null
        // 途径 1：PhoneWindowManagerExt.mSystemKeyPolicy.mFocusedWindow
        try {
            val ext = XposedHelpers.getObjectField(pwm, "mExt")
            val keyPolicy = if (ext != null) XposedHelpers.getObjectField(ext, "mSystemKeyPolicy") else null
            val focused = if (keyPolicy != null) {
                XposedHelpers.getObjectField(keyPolicy, "mFocusedWindow") as? String
            } else null
            if (!focused.isNullOrBlank()) return focused
        } catch (_: Throwable) {
        }

        // 途径 2：WindowManagerInternal.getKeyInterceptionInfoFromToken(iBinder).windowTitle
        if (focusedToken != null) {
            try {
                val wmi = XposedHelpers.getObjectField(pwm, "mWindowManagerInternal")
                val info = if (wmi != null) {
                    XposedHelpers.callMethod(wmi, "getKeyInterceptionInfoFromToken", focusedToken)
                } else null
                val title = if (info != null) {
                    XposedHelpers.getObjectField(info, "windowTitle")?.toString()
                } else null
                if (!title.isNullOrBlank()) return title
            } catch (_: Throwable) {
            }
        }
        return null
    }
}
