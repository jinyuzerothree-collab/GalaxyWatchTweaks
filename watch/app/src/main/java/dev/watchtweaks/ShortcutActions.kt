package dev.watchtweaks

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 系统快捷动作引擎（v1.1 system_server 原生直写 + App 侧免 Root 代理版）。
 *
 * 关键修复（真机实测验证）：
 * 1. system_server (uid=1000) 内直接调用 Binder.clearCallingIdentity() + Settings.Global/System.putInt，
 *    不再在 system_server 中误调被 BakaSU/SELinux 拒绝的 su；
 * 2. 手电筒改为直接启动三星手表真实白屏手电筒 Intent("com.samsung.android.watch.flashlight.MAIN")；
 * 3. App 侧（侧边栏 / 试运行）遇到系统开关或非导出内部 Activity 时，优先发 ACTION_EXEC_ACTION 由 system_server 代为执行，
 *    无需额外在 BakaSU 授权也能生效，同时保留 root shell 兜底。
 */
object ShortcutActions {

    const val ACTION_EXEC_ACTION = "dev.watchtweaks.ACTION_EXEC_ACTION"
    const val EXTRA_ACTION_ID = "action_id"
    const val EXTRA_SETTING_NS = "setting_ns"
    const val EXTRA_SETTING_KEY = "setting_key"
    const val EXTRA_SETTING_VAL = "setting_val"

    private const val FLASHLIGHT_PKG = "com.samsung.android.watch.flashlight"
    private const val FLASHLIGHT_ACTION = "com.samsung.android.watch.flashlight.MAIN"

    private val rootExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "WatchTweaks-Root").apply { isDaemon = true }
    }

    private val SAFE_COMPONENT_REGEX = Regex("^[a-zA-Z0-9._$]+$")

    private fun isSystemProcess(): Boolean = Process.myUid() == Process.SYSTEM_UID

    // ---------- 音量 ----------

    fun mute(ctx: Context) = setVolume(ctx, 0f)

    fun unmute(ctx: Context) = setVolume(ctx, 0.5f)

    private fun setVolume(ctx: Context, fraction: Float) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val id = Binder.clearCallingIdentity()
        try {
            for (stream in STREAMS) {
                try {
                    val max = am.getStreamMaxVolume(stream)
                    am.setStreamVolume(stream, (max * fraction).toInt(), 0)
                } catch (_: Throwable) {
                }
            }
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    // ---------- 启动应用 / 指定组件 ----------

    fun launch(ctx: Context, pkg: String): Boolean {
        val id = Binder.clearCallingIdentity()
        return try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (intent != null) {
                ctx.startActivity(intent)
                true
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    fun launchComponent(ctx: Context, pkg: String, className: String): Boolean =
        launchActivity(ctx, pkg, className)

    /** 启动任意 Activity（system_server 内带系统身份直起；App 侧遇非导出内部页先交 system_server 代理再走 root 兜底） */
    fun launchActivity(ctx: Context, pkg: String, activity: String): Boolean {
        val fullCls = if (activity.startsWith(".")) "$pkg$activity" else activity
        val id = Binder.clearCallingIdentity()
        val directOk = try {
            val intent = Intent().apply {
                component = ComponentName(pkg, fullCls)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        } finally {
            Binder.restoreCallingIdentity(id)
        }
        if (directOk) return true

        if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
            relayActionToSystem(ctx, "activity:$pkg/$fullCls")
            return true
        }
        if (!SAFE_COMPONENT_REGEX.matches(pkg) || !SAFE_COMPONENT_REGEX.matches(fullCls)) {
            return false
        }
        runRootAsync("am start --user 0 -n '$pkg/$fullCls'")
        return true
    }

    /** 同步执行 root 命令并返回标准输出（带超时和 stderr 合并，防止管道死锁） */
    fun runCommand(cmd: String, timeoutMs: Long = 4000L): String = try {
        val p = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        val out = StringBuilder()
        val readerThread = Thread {
            try {
                p.inputStream.bufferedReader().use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        if (out.length < 8192) {
                            if (out.isNotEmpty()) out.append('\n')
                            out.append(line)
                        }
                        line = br.readLine()
                    }
                }
            } catch (_: Throwable) {
            }
        }.apply {
            isDaemon = true
            start()
        }
        val finished = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!finished) p.destroyForcibly()
        readerThread.join(500L)
        out.toString()
    } catch (_: Throwable) {
        ""
    }

    fun sniffActivities(ctx: Context, pkg: String): List<String> = try {
        val pm = ctx.packageManager
        pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            .activities?.map { it.name } ?: emptyList()
    } catch (_: Throwable) {
        emptyList()
    }

    // ---------- 实时状态读取 ----------

    fun isWaterLockOn(ctx: Context): Boolean = readInt(ctx, "global", "setting_water_lock_on", 0) != 0
    fun isBedtimeOn(ctx: Context): Boolean = readInt(ctx, "global", "setting_bedtime_mode_running_state", 0) != 0
    fun isTheaterOn(ctx: Context): Boolean =
        readInt(ctx, "global", "setting_theater_mode_on", 0) != 0 ||
            readInt(ctx, "global", "theater_mode_on", 0) != 0
    fun isPowerSaveOn(ctx: Context): Boolean = readInt(ctx, "global", "low_power", 0) != 0
    fun isAirplaneOn(ctx: Context): Boolean = readInt(ctx, "global", "airplane_mode_on", 0) != 0
    fun isDndOn(ctx: Context): Boolean = readInt(ctx, "global", "zen_mode", 0) != 0
    fun isTouchLockOn(ctx: Context): Boolean = readInt(ctx, "global", "setting_touch_lock_enabled", 0) != 0
    fun isFlashlightOn(ctx: Context): Boolean = readInt(ctx, "system", "led_flashlight_on", 0) != 0

    // ---------- 模式开关（system_server 直写，App 侧代理） ----------

    fun setWaterLock(ctx: Context, enable: Boolean) =
        writeSettingInt(ctx, "global", "setting_water_lock_on", boolInt(enable))
    fun toggleWaterLock(ctx: Context) = setWaterLock(ctx, !isWaterLockOn(ctx))

    fun setBedtime(ctx: Context, enable: Boolean) =
        writeSettingInt(ctx, "global", "setting_bedtime_mode_running_state", boolInt(enable))
    fun toggleBedtime(ctx: Context) = setBedtime(ctx, !isBedtimeOn(ctx))

    fun setTheater(ctx: Context, enable: Boolean) {
        val v = boolInt(enable)
        writeSettingInt(ctx, "global", "setting_theater_mode_on", v)
        writeSettingInt(ctx, "global", "theater_mode_on", v)
    }
    fun toggleTheater(ctx: Context) = setTheater(ctx, !isTheaterOn(ctx))

    fun setPowerSave(ctx: Context, enable: Boolean) {
        if (isSystemProcess()) {
            val id = Binder.clearCallingIdentity()
            try {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) {
                    val m = pm.javaClass.getMethod("setPowerSaveModeEnabled", Boolean::class.javaPrimitiveType)
                    m.invoke(pm, enable)
                }
            } catch (_: Throwable) {
            } finally {
                Binder.restoreCallingIdentity(id)
            }
        }
        writeSettingInt(ctx, "global", "low_power", boolInt(enable))
    }
    fun togglePowerSave(ctx: Context) = setPowerSave(ctx, !isPowerSaveOn(ctx))

    fun setAirplane(ctx: Context, enable: Boolean) {
        val v = boolInt(enable)
        writeSettingInt(ctx, "global", "airplane_mode_on", v)
        if (isSystemProcess()) {
            val id = Binder.clearCallingIdentity()
            try {
                val intent = Intent(Intent.ACTION_AIRPLANE_MODE_CHANGED).apply {
                    putExtra("state", enable)
                }
                ctx.sendBroadcast(intent)
            } catch (_: Throwable) {
            } finally {
                Binder.restoreCallingIdentity(id)
            }
        } else if (!WatchTweaksStatus.isModuleActive()) {
            val cmdState = if (enable) "enable" else "disable"
            runRootAsync(
                "settings put global airplane_mode_on $v; " +
                    "cmd connectivity airplane-mode $cmdState >/dev/null 2>&1 || " +
                    "am broadcast -a android.intent.action.AIRPLANE_MODE --ez state $enable"
            )
        }
    }
    fun toggleAirplane(ctx: Context) = setAirplane(ctx, !isAirplaneOn(ctx))

    fun setTouchLock(ctx: Context, enable: Boolean) =
        writeSettingInt(ctx, "global", "setting_touch_lock_enabled", boolInt(enable))
    fun toggleTouchLock(ctx: Context) = setTouchLock(ctx, !isTouchLockOn(ctx))

    fun toggleKids(ctx: Context) = toggleGlobal(ctx, "setting_kids_mode_state")
    fun toggleSchoolTime(ctx: Context) = toggleGlobal(ctx, "setting_school_time_lock")
    fun toggleWithoutPhone(ctx: Context) = toggleGlobal(ctx, "setting_without_phone_connection_mode_on")
    fun toggleStamina(ctx: Context) = toggleGlobal(ctx, "exercise_stamina_mode")

    fun dndOn(ctx: Context) = setDnd(ctx, true)
    fun dndOff(ctx: Context) = setDnd(ctx, false)
    fun setDnd(ctx: Context, enable: Boolean) {
        if (isSystemProcess()) {
            val id = Binder.clearCallingIdentity()
            try {
                val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.setInterruptionFilter(
                    if (enable) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    else NotificationManager.INTERRUPTION_FILTER_ALL
                )
            } catch (_: Throwable) {
            } finally {
                Binder.restoreCallingIdentity(id)
            }
        }
        writeSettingInt(ctx, "global", "zen_mode", if (enable) 1 else 0)
    }

    /** Galaxy Watch 7 无硬件 LED：优先启动三星原生白屏手电筒 FlashLightActivity，兜底写 led_flashlight_on */
    fun launchWatchFlashlight(ctx: Context): Boolean {
        val id = Binder.clearCallingIdentity()
        return try {
            val intent = Intent(FLASHLIGHT_ACTION).apply {
                setPackage(FLASHLIGHT_PKG)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            ctx.startActivity(intent)
            true
        } catch (_: Throwable) {
            try {
                val fallback = Intent(FLASHLIGHT_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(fallback)
                true
            } catch (_: Throwable) {
                false
            }
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    fun setFlashlight(ctx: Context, enable: Boolean) {
        if (enable && launchWatchFlashlight(ctx)) return
        writeSettingInt(ctx, "system", "led_flashlight_on", boolInt(enable))
    }

    fun toggleFlashlight(ctx: Context) {
        if (launchWatchFlashlight(ctx)) return
        writeSettingInt(ctx, "system", "led_flashlight_on", if (isFlashlightOn(ctx)) 0 else 1)
    }

    // ---------- 系统直达动作：亮屏 / 灭屏 / 录音 / 多任务 / 截屏 / 通知 / 控制中心 / 媒体 / 亮度音量 ----------

    fun wakeScreen(ctx: Context) {
        if (isSystemProcess()) {
            StreamingLightAnimHook.preArmAndRunWake(ctx) {
                val id = Binder.clearCallingIdentity()
                try {
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@preArmAndRunWake
                    val now = SystemClock.uptimeMillis()
                    // 优先用 WAKE_REASON_GESTURE (4) 走系统原生手势亮屏通道（兼容 AOD 与纯黑息屏）
                    val invoked = runCatching {
                        val m = pm.javaClass.getMethod("wakeUp", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java)
                        m.invoke(pm, now, 4, "WatchTweaks:gesture_wake")
                        true
                    }.getOrDefault(false) || runCatching {
                        val m = pm.javaClass.getMethod("wakeUp", Long::class.javaPrimitiveType, String::class.java)
                        m.invoke(pm, now, "WatchTweaks:gesture_wake")
                        true
                    }.getOrDefault(false) || runCatching {
                        val m = pm.javaClass.getMethod("wakeUp", Long::class.javaPrimitiveType)
                        m.invoke(pm, now)
                        true
                    }.getOrDefault(false)
                    if (!invoked || !pm.isInteractive) {
                        @Suppress("DEPRECATION")
                        val wl = pm.newWakeLock(
                            PowerManager.FULL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                            "WatchTweaks:Wake"
                        )
                        wl.acquire(1500L)
                        wl.release()
                    }
                } catch (_: Throwable) {
                } finally {
                    Binder.restoreCallingIdentity(id)
                }
            }
            return
        }
        if (WatchTweaksStatus.isModuleActive()) {
            relayActionToSystem(ctx, "wake_screen")
            return
        }
        runRootAsync("input keyevent KEYCODE_WAKEUP")
    }

    fun sleepScreen(ctx: Context) {
        if (KeyMap.isStreamLightAnimEnabledHook()) {
            StreamingLightAnimHook.notifyStreamLightOff(ctx)
        }
        if (isSystemProcess()) {
            val delayMs = if (KeyMap.isStreamLightAnimEnabledHook()) 220L else 0L
            Handler(Looper.getMainLooper()).postDelayed({
                val id = Binder.clearCallingIdentity()
                try {
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@postDelayed
                    val now = SystemClock.uptimeMillis()
                    runCatching {
                        val m = pm.javaClass.getMethod("goToSleep", Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                        m.invoke(pm, now, 4, 0)
                    }.onFailure {
                        runCatching {
                            val m = pm.javaClass.getMethod("goToSleep", Long::class.javaPrimitiveType)
                            m.invoke(pm, now)
                        }
                    }
                } catch (_: Throwable) {
                } finally {
                    Binder.restoreCallingIdentity(id)
                }
            }, delayMs)
            return
        }
        if (WatchTweaksStatus.isModuleActive()) {
            relayActionToSystem(ctx, "sleep_screen")
            return
        }
        runRootAsync("input keyevent KEYCODE_SLEEP")
    }

    fun toggleScreen(ctx: Context) {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (pm != null && pm.isInteractive) {
            sleepScreen(ctx)
        } else {
            wakeScreen(ctx)
        }
    }

    /** 一键直达三星录音机并尝试直接拉起录音页（优先匹配 Record 活动，兜底主入口） */
    fun startVoiceRecording(ctx: Context): Boolean {
        val recorderPkg = "com.samsung.android.wear.voicerecorder"
        val id = Binder.clearCallingIdentity()
        try {
            val acts = sniffActivities(ctx, recorderPkg)
            val recordAct = acts.firstOrNull {
                val l = it.lowercase()
                l.contains("record") && !l.contains("list") && !l.contains("setting") && !l.contains("play")
            } ?: acts.firstOrNull()
            if (recordAct != null) {
                val intent = Intent().apply {
                    component = ComponentName(recorderPkg, recordAct)
                    action = "com.samsung.android.wear.voicerecorder.ACTION_START_RECORDING"
                    putExtra("start_recording", true)
                    putExtra("auto_record", true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                if (runCatching { ctx.startActivity(intent); true }.getOrDefault(false)) return true
            }
            val actionIntent = Intent("android.provider.MediaStore.RECORD_SOUND").apply {
                setPackage(recorderPkg)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { ctx.startActivity(actionIntent); true }.getOrDefault(false)) return true
            return launch(ctx, recorderPkg)
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    fun openRecents(ctx: Context) {
        if (launch(ctx, "com.samsung.android.apps.wearable.recent")) return
        if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
            relayActionToSystem(ctx, "recents")
            return
        }
        injectKey(ctx, KeyEvent.KEYCODE_APP_SWITCH)
    }

    fun goHome(ctx: Context) {
        val id = Binder.clearCallingIdentity()
        try {
            val home = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(home)
        } catch (_: Throwable) {
            injectKey(ctx, KeyEvent.KEYCODE_HOME)
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    fun goBack(ctx: Context) {
        if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
            relayActionToSystem(ctx, "back")
            return
        }
        injectKey(ctx, KeyEvent.KEYCODE_BACK)
    }

    fun expandNotifications(ctx: Context) {
        if (!invokeStatusBar(ctx, "expandNotificationsPanel")) {
            if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
                relayActionToSystem(ctx, "notifications")
            } else {
                runRootAsync("cmd statusbar expand-notifications")
            }
        }
    }

    fun expandQuickSettings(ctx: Context) {
        if (!invokeStatusBar(ctx, "expandSettingsPanel")) {
            if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
                relayActionToSystem(ctx, "quick_settings")
            } else {
                runRootAsync("cmd statusbar expand-settings")
            }
        }
    }

    fun takeScreenshot(ctx: Context) {
        if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
            relayActionToSystem(ctx, "screenshot")
            return
        }
        val ok = runCatching {
            val helperCls = Class.forName("com.android.internal.util.ScreenshotHelper")
            val helper = helperCls.getConstructor(Context::class.java).newInstance(ctx)
            val m = helperCls.methods.firstOrNull { it.name == "takeScreenshot" && it.parameterCount >= 3 }
            if (m != null) {
                val args = arrayOfNulls<Any>(m.parameterCount)
                args[0] = 1
                if (args.size > 1 && m.parameterTypes[1] == Int::class.javaPrimitiveType) args[1] = 0
                for (i in args.indices) {
                    if (m.parameterTypes[i] == Handler::class.java) args[i] = Handler(Looper.getMainLooper())
                    else if (m.parameterTypes[i] == Boolean::class.javaPrimitiveType && args[i] == null) args[i] = true
                    else if (m.parameterTypes[i] == Int::class.javaPrimitiveType && args[i] == null) args[i] = 1
                }
                m.invoke(helper, *args)
                true
            } else false
        }.getOrDefault(false)
        if (!ok) {
            injectKey(ctx, KeyEvent.KEYCODE_SYSRQ)
        }
    }

    fun dispatchMediaKey(ctx: Context, keyCode: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val id = Binder.clearCallingIdentity()
        try {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))
        } catch (_: Throwable) {
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    fun adjustVolume(ctx: Context, direction: Int) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val id = Binder.clearCallingIdentity()
        try {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        } catch (_: Throwable) {
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    fun adjustBrightness(ctx: Context, delta: Int) {
        val cur = readInt(ctx, "system", Settings.System.SCREEN_BRIGHTNESS, 128)
        val next = (cur + delta).coerceIn(12, 255)
        writeSettingInt(ctx, "system", Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        writeSettingInt(ctx, "system", Settings.System.SCREEN_BRIGHTNESS, next)
    }

    private fun invokeStatusBar(ctx: Context, methodName: String): Boolean {
        val id = Binder.clearCallingIdentity()
        return try {
            val sb = ctx.getSystemService("statusbar") ?: return false
            val m = sb.javaClass.getMethod(methodName)
            m.invoke(sb)
            true
        } catch (_: Throwable) {
            false
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    private fun injectKey(ctx: Context, keyCode: Int) {
        if (isSystemProcess()) {
            val ok = runCatching {
                val imCls = Class.forName("android.hardware.input.InputManager")
                val im = runCatching {
                    imCls.getMethod("getInstance").invoke(null)
                }.getOrNull() ?: ctx.getSystemService("input")
                val m = im!!.javaClass.getMethod("injectInputEvent", android.view.InputEvent::class.java, Int::class.javaPrimitiveType)
                val now = SystemClock.uptimeMillis()
                m.invoke(im, KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0), 0)
                m.invoke(im, KeyEvent(now, now + 16L, KeyEvent.ACTION_UP, keyCode, 0), 0)
                true
            }.getOrDefault(false)
            if (ok) return
        }
        runRootAsync("input keyevent $keyCode")
    }

    // ---------- 底层写入（system_server 原生直写 / App 侧代理 + root 兜底） ----------

    private fun boolInt(enable: Boolean): Int = if (enable) 1 else 0

    private fun toggleGlobal(ctx: Context, key: String) {
        val cur = readInt(ctx, "global", key, 0)
        writeSettingInt(ctx, "global", key, if (cur == 0) 1 else 0)
    }

    private fun readInt(ctx: Context, ns: String, key: String, def: Int): Int = try {
        if (ns == "global") Settings.Global.getInt(ctx.contentResolver, key, def)
        else Settings.System.getInt(ctx.contentResolver, key, def)
    } catch (_: Throwable) {
        def
    }

    fun writeSettingInt(ctx: Context, ns: String, key: String, value: Int) {
        val directOk = try {
            val id = Binder.clearCallingIdentity()
            try {
                if (ns == "global") {
                    Settings.Global.putInt(ctx.contentResolver, key, value)
                } else {
                    Settings.System.putInt(ctx.contentResolver, key, value)
                }
            } finally {
                Binder.restoreCallingIdentity(id)
            }
        } catch (_: Throwable) {
            false
        }
        if (directOk) return

        if (!isSystemProcess() && WatchTweaksStatus.isModuleActive()) {
            try {
                val intent = Intent(ACTION_EXEC_ACTION).apply {
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(EXTRA_SETTING_NS, ns)
                    putExtra(EXTRA_SETTING_KEY, key)
                    putExtra(EXTRA_SETTING_VAL, value)
                }
                ctx.sendBroadcast(intent)
                return
            } catch (_: Throwable) {
            }
        }
        runRootAsync("settings put $ns $key $value")
    }

    private fun relayActionToSystem(ctx: Context, actionId: String) {
        try {
            val intent = Intent(ACTION_EXEC_ACTION).apply {
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(EXTRA_ACTION_ID, actionId)
            }
            ctx.sendBroadcast(intent)
        } catch (_: Throwable) {
        }
    }

    fun runRootAsync(cmd: String, onDone: (() -> Unit)? = null) {
        rootExecutor.execute {
            runCommand(cmd, timeoutMs = 4000L)
            onDone?.invoke()
        }
    }

    private val STREAMS = intArrayOf(
        AudioManager.STREAM_MUSIC,
        AudioManager.STREAM_ALARM,
        AudioManager.STREAM_NOTIFICATION,
        AudioManager.STREAM_RING
    )
}
