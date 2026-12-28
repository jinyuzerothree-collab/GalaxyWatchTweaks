package dev.watchtweaks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.max

/**
 * Galaxy WatchTweaks 内嵌「流光启幕」亮屏 / 灭屏流光动画模块 v3.1（纯透光零阻塞 · 随按键起点 · 60fps GPU）。
 *
 * v3.1 核心修复：
 * 1. **彻底根治难亮屏 / 滑一下熄屏 / 假死黑屏**：
 *    - 完全移除 `PhoneWindowManager.screenTurningOn` 与 `screenTurningOff` 的 `ScreenOnListener` / `ScreenOffListener` 代理阻塞；
 *    - 完全移除黑幕屏障（`ARM_BLACK` / `BLACK_READY` / `REVEAL`）及一切 `Color.BLACK` 遮罩；
 *    - 改为纯粹的非阻塞 `startedWakingUp`（亮屏流光涟漪）与 `startedGoingToSleep`（灭屏收敛涟漪）；
 * 2. **精确跟随物理按键起点**：上键（`KEYCODE_POWER`/`KEYCODE_HOME`）`0.28f`，下键（`KEYCODE_BACK`）`0.72f`，1800ms 有效窗口；
 * 3. **绝对安全自动销毁**：`ACTION_SCREEN_OFF` 立即移除浮层，且每次播放均挂载 `durationMs + 160L` 硬兜底超时销毁。
 */
object StreamingLightAnimHook {

    private const val TAG = "WatchTweaks/StreamLight"
    const val ACTION_STREAM_LIGHT_ON = "dev.watchtweaks.ACTION_STREAM_LIGHT_ON"
    const val ACTION_STREAM_LIGHT_OFF = "dev.watchtweaks.ACTION_STREAM_LIGHT_OFF"
    const val ACTION_STREAM_LIGHT_PREVIEW = "dev.watchtweaks.ACTION_STREAM_LIGHT_PREVIEW"
    const val EXTRA_PREVIEW_MODE = "preview_mode" // "on" | "off" | "both"
    const val EXTRA_POS_Y = "pos_y"
    const val EXTRA_DURATION_MS = "duration_ms"

    private val sysUiRegistered = AtomicBoolean(false)
    private val sysServerHooked = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var sysUiCtxRef: WeakReference<Context>? = null
    @Volatile private var systemCtxRef: WeakReference<Context>? = null
    @Volatile private var activeOverlay: StreamLightOverlayView? = null
    @Volatile private var activeFailsafe: Runnable? = null
    @Volatile private var lastOffAnimAtMs = 0L
    @Volatile private var lastOnAnimAtMs = 0L
    @Volatile private var pendingWakePosY: Float? = null
    @Volatile private var pendingWakeDurMs: Long = 0L
    @Volatile private var pendingWakeAtMs: Long = 0L
    private var pendingWakeFallback: Runnable? = null

    private val wakeEpoch = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var pendingScreenOffRelease: Runnable? = null

    // 物理唤醒按键位置记忆（上键 0.28f / 下键 0.72f）
    @Volatile private var lastWakeKeyPosY: Float? = null
    @Volatile private var lastWakeKeyTsMs: Long = 0L

    @Volatile private var liveEnabled: Boolean? = null
    @Volatile private var livePosY: Float? = null
    @Volatile private var liveFollowKey: Boolean? = null
    @Volatile private var liveAutoSpeed: Boolean? = null
    @Volatile private var liveDurationMs: Int? = null

    fun applyLiveConfig(
        enabled: Boolean?,
        posY: Float?,
        followKey: Boolean? = null,
        autoSpeed: Boolean? = null,
        durationMs: Int? = null
    ) {
        if (enabled != null) liveEnabled = enabled
        if (posY != null) livePosY = posY.coerceIn(0.15f, 0.85f)
        if (followKey != null) liveFollowKey = followKey
        if (autoSpeed != null) liveAutoSpeed = false
        if (durationMs != null) liveDurationMs = durationMs.coerceIn(450, 2200)
    }

    /** 记录按下实体键点亮/熄灭屏幕时的按键位置，供流光起点跟随 */
    fun notePhysicalKeyEvent(keyCode: Int) {
        val pos = when (keyCode) {
            KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME -> 0.28f
            KeyEvent.KEYCODE_BACK -> 0.72f
            else -> return
        }
        lastWakeKeyPosY = pos
        lastWakeKeyTsMs = SystemClock.uptimeMillis()
    }

    private fun isAnimEnabled(): Boolean =
        liveEnabled ?: KeyMap.isStreamLightAnimEnabledHook()

    /** 开机前 25 秒或 sys.boot_completed 未就绪期间严格旁路，防止干扰表盘/SysUI 首次挂载导致开机无表盘 */
    private fun isBootCompletedReady(): Boolean {
        if (SystemClock.elapsedRealtime() < 25_000L) return false
        val bootCompleted = runCatching {
            val spCls = Class.forName("android.os.SystemProperties")
            spCls.getMethod("get", String::class.java, String::class.java)
                .invoke(null, "sys.boot_completed", "0") as? String
        }.getOrNull()
        return bootCompleted == null || bootCompleted == "1"
    }

    fun isAnimEnabledPublic(): Boolean = isAnimEnabled()

    private fun currentBasePosY(): Float =
        livePosY ?: KeyMap.getStreamLightPosYHook()

    private fun isFollowKeyEnabled(): Boolean =
        liveFollowKey ?: KeyMap.isStreamLightFollowKeyHook()

    private fun isAutoSpeedEnabled(): Boolean = false

    private fun configuredDurationMs(): Int =
        (liveDurationMs ?: KeyMap.getStreamLightDurationMsHook()).coerceIn(450, 2200)

    private fun hasRecentKeyWake(): Boolean =
        lastWakeKeyPosY != null && (SystemClock.uptimeMillis() - lastWakeKeyTsMs) in 0L..1800L

    private fun resolveActivePosY(): Float {
        if (isFollowKeyEnabled() && hasRecentKeyWake()) {
            return (lastWakeKeyPosY ?: currentBasePosY()).coerceIn(0.15f, 0.85f)
        }
        return currentBasePosY()
    }

    private fun resolveDurationMs(
        @Suppress("UNUSED_PARAMETER") ctx: Context,
        reverseOff: Boolean,
        @Suppress("UNUSED_PARAMETER") fromKeyWake: Boolean = hasRecentKeyWake()
    ): Long {
        val base = configuredDurationMs().toLong().coerceIn(450L, 2200L)
        return if (reverseOff) (base * 0.72f).toLong().coerceIn(420L, 950L) else base
    }

    private fun releasePendingScreenOffNow() {
        val r = pendingScreenOffRelease ?: return
        pendingScreenOffRelease = null
        mainHandler.removeCallbacks(r)
        mainHandler.post(r)
    }

    /** 兼容旧调用方：零阻塞立即执行唤醒，再异步叠加透光流光涟漪 */
    fun preArmAndRunWake(ctx: Context, wakeBlock: () -> Unit) {
        wakeBlock()
        if (isAnimEnabled()) {
            val posY = resolveActivePosY()
            val dur = resolveDurationMs(ctx, reverseOff = false, fromKeyWake = true)
            mainHandler.post {
                val id = Binder.clearCallingIdentity()
                try {
                    notifyStreamLightOn(ctx, posY, dur)
                } finally {
                    Binder.restoreCallingIdentity(id)
                }
            }
        }
    }

    /**
     * system_server 侧（纯非阻塞）：
     * - 不挂 `screenTurningOn` / `screenTurningOff`，绝不代理任何 unblocker/listener；
     * - 仅监听 `startedWakingUp`（after）与 `startedGoingToSleep`（before）广播流光起点与时长。
     */
    fun handleSystemServer(lpparam: LoadPackageParam) {
        if (!sysServerHooked.compareAndSet(false, true)) return
        val cl = lpparam.classLoader
        var hookedWake = 0
        var hookedSleep = 0

        val pwmCls = XposedHelpers.findClassIfExists("com.android.server.policy.PhoneWindowManager", cl)
        if (pwmCls != null) {
            XposedBridge.hookAllMethods(pwmCls, "init", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val ctx = runCatching {
                        XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context
                    }.getOrNull()
                    if (ctx != null) {
                        systemCtxRef = WeakReference(ctx)
                    }
                }
            })

            hookedWake = XposedBridge.hookAllMethods(pwmCls, "startedWakingUp", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    wakeEpoch.incrementAndGet()
                    releasePendingScreenOffNow()
                    if (!isBootCompletedReady() || !isAnimEnabled()) return
                    val ctx = systemCtxRef?.get() ?: runCatching {
                        XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context
                    }.getOrNull()?.also {
                        systemCtxRef = WeakReference(it)
                    } ?: return
                    val posY = resolveActivePosY()
                    val dur = resolveDurationMs(ctx, reverseOff = false)
                    val id = Binder.clearCallingIdentity()
                    try {
                        notifyStreamLightOn(ctx, posY, dur)
                    } finally {
                        Binder.restoreCallingIdentity(id)
                    }
                }
            }).size

            hookedSleep = XposedBridge.hookAllMethods(pwmCls, "startedGoingToSleep", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!isBootCompletedReady() || !isAnimEnabled()) return
                    val ctx = systemCtxRef?.get() ?: runCatching {
                        XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context
                    }.getOrNull()?.also {
                        systemCtxRef = WeakReference(it)
                    } ?: return
                    val now = SystemClock.uptimeMillis()
                    if (now - lastOffAnimAtMs < 400L) return
                    lastOffAnimAtMs = now
                    val posY = resolveActivePosY()
                    val dur = resolveDurationMs(ctx, reverseOff = true)
                    val id = Binder.clearCallingIdentity()
                    try {
                        notifyStreamLightOff(ctx, posY, dur)
                    } finally {
                        Binder.restoreCallingIdentity(id)
                    }
                }
            }).size

            // 仅挂 screenTurningOff（绝不碰 screenTurningOn！）：在有界时间内安全延迟 onScreenOff 回调，让灭屏收敛流光完整播完
            val hookedTurnOff = runCatching {
                XposedBridge.hookAllMethods(pwmCls, "screenTurningOff", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isBootCompletedReady() || !isAnimEnabled()) return
                        val args = param.args ?: return
                        if (args.isNotEmpty() && args[0] is Int && (args[0] as Int) != 0) return
                        val ctx = systemCtxRef?.get() ?: runCatching {
                            XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context
                        }.getOrNull()?.also {
                            systemCtxRef = WeakReference(it)
                        } ?: return
                        val listenerIdx = args.indexOfFirst { arg ->
                            arg != null && runCatching {
                                arg.javaClass.getMethod("onScreenOff")
                            }.isSuccess
                        }
                        val posY = resolveActivePosY()
                        val offDur = resolveDurationMs(ctx, reverseOff = true).coerceIn(420L, 950L)
                        val now = SystemClock.uptimeMillis()
                        if (now - lastOffAnimAtMs >= 400L) {
                            lastOffAnimAtMs = now
                            val id = Binder.clearCallingIdentity()
                            try {
                                notifyStreamLightOff(ctx, posY, offDur)
                            } finally {
                                Binder.restoreCallingIdentity(id)
                            }
                        }
                        if (listenerIdx < 0) return
                        val orig = args[listenerIdx] ?: return
                        val onOffMethod = runCatching { orig.javaClass.getMethod("onScreenOff") }.getOrNull() ?: return
                        val ifaces = orig.javaClass.interfaces.filter { iface ->
                            runCatching { iface.getMethod("onScreenOff") }.isSuccess
                        }.toTypedArray()
                        if (ifaces.isEmpty()) {
                            XposedBridge.log("$TAG screenTurningOff listener not interface: ${orig.javaClass.name}")
                            return
                        }
                        val holdMs = offDur.coerceIn(420L, 920L)
                        val startEpoch = wakeEpoch.get()
                        val released = AtomicBoolean(false)
                        val proxy = java.lang.reflect.Proxy.newProxyInstance(
                            orig.javaClass.classLoader,
                            ifaces
                        ) { _, method, mArgs ->
                            if (method.name == "onScreenOff" && (mArgs == null || mArgs.isEmpty())) {
                                val fireOnce = Runnable {
                                    if (released.compareAndSet(false, true)) {
                                        if (pendingScreenOffRelease != null) pendingScreenOffRelease = null
                                        runCatching { onOffMethod.invoke(orig) }
                                    }
                                }
                                if (wakeEpoch.get() != startEpoch) {
                                    fireOnce.run()
                                } else {
                                    releasePendingScreenOffNow()
                                    pendingScreenOffRelease = fireOnce
                                    mainHandler.postDelayed(fireOnce, holdMs)
                                }
                                null
                            } else {
                                method.invoke(orig, *(mArgs ?: emptyArray()))
                            }
                        }
                        args[listenerIdx] = proxy
                    }
                }).size
            }.getOrDefault(0)
            XposedBridge.log("$TAG v3.2 armed screenTurningOff=$hookedTurnOff (screenTurningOn untouched)")
        }

        XposedBridge.log("$TAG v3.2 armed in system_server (startedWakingUp=$hookedWake, startedGoingToSleep=$hookedSleep)")
    }

    fun handleSysUi(lpparam: LoadPackageParam) {
        val appCls = XposedHelpers.findClassIfExists("android.app.Application", lpparam.classLoader) ?: return
        XposedBridge.hookAllMethods(appCls, "onCreate", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val app = param.thisObject as? Context ?: return
                attachToSysUiContext(app)
            }
        })
        val uiCls = XposedHelpers.findClassIfExists(
            "com.google.android.clockwork.sysui.common.sec.seclauncher.ui.SecLauncherUiImpl",
            lpparam.classLoader
        )
        if (uiCls != null) {
            XposedBridge.hookAllConstructors(uiCls, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val ctx = runCatching {
                        XposedHelpers.getObjectField(param.thisObject, "context") as? Context
                    }.getOrNull() ?: return
                    attachToSysUiContext(ctx)
                }
            })
        }
        XposedBridge.log("$TAG v3.1 armed in ${lpparam.packageName}")
    }

    fun attachToSysUiContext(ctx: Context) {
        val appCtx = ctx.applicationContext ?: ctx
        sysUiCtxRef = WeakReference(appCtx)
        if (!sysUiRegistered.compareAndSet(false, true)) return

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(ACTION_STREAM_LIGHT_ON)
            addAction(ACTION_STREAM_LIGHT_OFF)
            addAction(ACTION_STREAM_LIGHT_PREVIEW)
            addAction(KeyMap.ACTION_LAUNCHER_SYNC)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    KeyMap.ACTION_LAUNCHER_SYNC -> {
                        if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_ANIM)) {
                            liveEnabled = intent.getBooleanExtra(KeyMap.EXTRA_STREAM_LIGHT_ANIM, true)
                        }
                        if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_POS_Y)) {
                            livePosY = intent.getFloatExtra(KeyMap.EXTRA_STREAM_LIGHT_POS_Y, 0.28f).coerceIn(0.15f, 0.85f)
                        }
                        if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY)) {
                            liveFollowKey = intent.getBooleanExtra(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY, true)
                        }
                        if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_AUTO_SPEED)) {
                            liveAutoSpeed = false
                        }
                        if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS)) {
                            liveDurationMs = intent.getIntExtra(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS, 1100).coerceIn(450, 2200)
                        }
                        XposedBridge.log("$TAG live sync: enabled=$liveEnabled posY=$livePosY followKey=$liveFollowKey autoSpeed=$liveAutoSpeed dur=$liveDurationMs")
                    }
                    ACTION_STREAM_LIGHT_ON -> {
                        val wmWake = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                        if (wmWake != null && activeOverlay?.isReverseOff == true) {
                            mainHandler.post { dismissActiveOverlay(wmWake) }
                        }
                        if (!isBootCompletedReady() || !isAnimEnabled()) return
                        val nowEarly = SystemClock.uptimeMillis()
                        if ((nowEarly - lastOffAnimAtMs) in 0L..320L) return
                        val posY = intent.getFloatExtra(EXTRA_POS_Y, resolveActivePosY()).coerceIn(0.15f, 0.85f)
                        val dur = intent.getLongExtra(EXTRA_DURATION_MS, resolveDurationMs(appCtx, reverseOff = false))
                        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                        if (pm?.isInteractive == false) {
                            pendingWakePosY = posY
                            pendingWakeDurMs = dur
                            pendingWakeAtMs = SystemClock.uptimeMillis()
                            pendingWakeFallback?.let { mainHandler.removeCallbacks(it) }
                            val fb = Runnable {
                                pendingWakeFallback = null
                                val pY = pendingWakePosY ?: return@Runnable
                                val dMs = pendingWakeDurMs
                                pendingWakePosY = null
                                val now = SystemClock.uptimeMillis()
                                if (now - lastOnAnimAtMs >= 450L) {
                                    lastOnAnimAtMs = now
                                    playOverlay(appCtx, reverseOff = false, durationMs = dMs, posY = pY)
                                }
                            }
                            pendingWakeFallback = fb
                            mainHandler.postDelayed(fb, 90L)
                            return
                        }
                        val now = SystemClock.uptimeMillis()
                        if (now - lastOnAnimAtMs < 450L) return
                        lastOnAnimAtMs = now
                        playOverlay(appCtx, reverseOff = false, durationMs = dur, posY = posY)
                    }
                    Intent.ACTION_SCREEN_ON -> {
                        val wmWake = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                        if (wmWake != null && activeOverlay?.isReverseOff == true) {
                            mainHandler.post { dismissActiveOverlay(wmWake) }
                        }
                        if (!isBootCompletedReady() || !isAnimEnabled()) return
                        pendingWakeFallback?.let { mainHandler.removeCallbacks(it) }
                        pendingWakeFallback = null
                        val now = SystemClock.uptimeMillis()
                        if ((now - lastOffAnimAtMs) in 0L..320L) return
                        val usePending = pendingWakePosY != null && (now - pendingWakeAtMs) in 0L..1200L
                        val posY = if (usePending) pendingWakePosY!! else resolveActivePosY()
                        val dur = if (usePending) pendingWakeDurMs else resolveDurationMs(appCtx, reverseOff = false)
                        pendingWakePosY = null
                        if (now - lastOnAnimAtMs < 450L) return
                        lastOnAnimAtMs = now
                        playOverlay(appCtx, reverseOff = false, durationMs = dur, posY = posY)
                    }
                    ACTION_STREAM_LIGHT_OFF -> {
                        if (!isBootCompletedReady() || !isAnimEnabled()) return
                        val now = SystemClock.uptimeMillis()
                        if (now - lastOffAnimAtMs < 400L) return
                        lastOffAnimAtMs = now
                        val posY = intent.getFloatExtra(EXTRA_POS_Y, resolveActivePosY()).coerceIn(0.15f, 0.85f)
                        val dur = intent.getLongExtra(EXTRA_DURATION_MS, resolveDurationMs(appCtx, reverseOff = true))
                        playOverlay(appCtx, reverseOff = true, durationMs = dur, posY = posY, holdBlackOnEnd = true)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        pendingWakeFallback?.let { mainHandler.removeCallbacks(it) }
                        pendingWakeFallback = null
                        pendingWakePosY = null
                        val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                        if (wm != null) {
                            mainHandler.post {
                                if (activeOverlay?.isReverseOff == true) {
                                    mainHandler.postDelayed({
                                        if (activeOverlay?.isReverseOff == true) {
                                            dismissActiveOverlay(wm)
                                        }
                                    }, 120L)
                                } else {
                                    dismissActiveOverlay(wm)
                                }
                            }
                        }
                    }
                    ACTION_STREAM_LIGHT_PREVIEW -> {
                        val mode = intent.getStringExtra(EXTRA_PREVIEW_MODE) ?: "both"
                        val posY = intent.getFloatExtra(EXTRA_POS_Y, currentBasePosY()).coerceIn(0.15f, 0.85f)
                        val onDur = resolveDurationMs(appCtx, reverseOff = false)
                        val offDur = resolveDurationMs(appCtx, reverseOff = true)
                        when (mode) {
                            "on" -> playOverlay(appCtx, reverseOff = false, durationMs = onDur, posY = posY)
                            "off" -> playOverlay(appCtx, reverseOff = true, durationMs = offDur, posY = posY)
                            else -> {
                                playOverlay(appCtx, reverseOff = true, durationMs = offDur, posY = posY) {
                                    mainHandler.postDelayed({
                                        playOverlay(appCtx, reverseOff = false, durationMs = onDur, posY = posY)
                                    }, 90L)
                                }
                            }
                        }
                    }
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appCtx.registerReceiver(receiver, filter)
            }
            XposedBridge.log("$TAG SysUI receiver registered (v3.1 transparent ripple)")
        }.onFailure {
            sysUiRegistered.set(false)
            XposedBridge.log("$TAG register receiver failed: $it")
        }
    }

    fun notifyStreamLightOn(ctx: Context, posY: Float = currentBasePosY(), durationMs: Long = resolveDurationMs(ctx, false)) {
        runCatching {
            ctx.sendBroadcast(Intent(ACTION_STREAM_LIGHT_ON).apply {
                setPackage("com.samsung.android.wearable.sysui")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(EXTRA_POS_Y, posY)
                putExtra(EXTRA_DURATION_MS, durationMs)
            })
        }
    }

    fun notifyStreamLightOff(ctx: Context, posY: Float = currentBasePosY(), durationMs: Long = resolveDurationMs(ctx, true)) {
        runCatching {
            ctx.sendBroadcast(Intent(ACTION_STREAM_LIGHT_OFF).apply {
                setPackage("com.samsung.android.wearable.sysui")
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                putExtra(EXTRA_POS_Y, posY)
                putExtra(EXTRA_DURATION_MS, durationMs)
            })
        }
    }

    fun requestPreview(ctx: Context, mode: String = "both") {
        val launched = runCatching {
            val actIntent = Intent(ctx, StreamLightPreviewActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                putExtra(EXTRA_PREVIEW_MODE, mode)
            }
            ctx.startActivity(actIntent)
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching {
                val intent = Intent(ACTION_STREAM_LIGHT_PREVIEW).apply {
                    setPackage("com.samsung.android.wearable.sysui")
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(EXTRA_PREVIEW_MODE, mode)
                }
                ctx.sendBroadcast(intent)
            }
        }
    }

    private fun playOverlay(
        ctx: Context,
        reverseOff: Boolean,
        durationMs: Long,
        posY: Float,
        holdBlackOnEnd: Boolean = false,
        onFinished: (() -> Unit)? = null
    ) {
        mainHandler.post {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            dismissActiveOverlay(wm)

            val clampedDur = durationMs.coerceIn(380L, 2200L)
            var viewRef: StreamLightOverlayView? = null
            val view = StreamLightOverlayView(
                context = ctx,
                powerKeyPosY = posY,
                reverseOff = reverseOff,
                durationMs = clampedDur,
                holdBlackOnEnd = holdBlackOnEnd,
                startArmedBlack = false
            ) {
                if (!holdBlackOnEnd) {
                    mainHandler.post {
                        if (viewRef != null && activeOverlay === viewRef) {
                            dismissActiveOverlay(wm)
                        }
                        onFinished?.invoke()
                    }
                } else {
                    mainHandler.post {
                        onFinished?.invoke()
                        mainHandler.postDelayed({
                            if (viewRef != null && activeOverlay === viewRef) {
                                dismissActiveOverlay(wm)
                            }
                        }, 180L)
                    }
                }
            }
            viewRef = view

            val windowTypes = intArrayOf(
                2015, // TYPE_SECURE_SYSTEM_OVERLAY
                2016, // TYPE_DRAG
                2026, // TYPE_DISPLAY_OVERLAY
                2010, // TYPE_SYSTEM_ERROR
                2024, // TYPE_NAVIGATION_BAR_PANEL
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            )
            var addedType = -1
            var lastErr: Throwable? = null
            for (wType in windowTypes) {
                @Suppress("DEPRECATION")
                val lp = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    wType,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                        WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.CENTER
                    windowAnimations = 0
                    if (Build.VERSION.SDK_INT >= 28) {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                    title = "WatchTweaksStreamLight"
                }
                try {
                    wm.addView(view, lp)
                    activeOverlay = view
                    addedType = wType
                    break
                } catch (t: Throwable) {
                    lastErr = t
                }
            }
            if (addedType > 0) {
                val failsafe = Runnable {
                    if (activeOverlay === view) {
                        dismissActiveOverlay(wm)
                    }
                }
                activeFailsafe = failsafe
                mainHandler.postDelayed(failsafe, clampedDur + 260L)
                XposedBridge.log("$TAG playing ${if (reverseOff) "OFF" else "ON"} transparent ripple (type=$addedType, dur=${clampedDur}ms, posY=$posY)")
            } else {
                XposedBridge.log("$TAG failed to add StreamLight overlay window: $lastErr")
            }
        }
    }

    private fun dismissActiveOverlay(wm: WindowManager) {
        activeFailsafe?.let {
            mainHandler.removeCallbacks(it)
            activeFailsafe = null
        }
        val old = activeOverlay ?: return
        activeOverlay = null
        old.cancelAnim()
        runCatching { wm.removeViewImmediate(old) }
    }

    /**
     * GPU 硬件加速 60fps「纯透光流光涟漪」视图：
     * - 内外 100% 透明，绝不绘制任何黑色遮罩，不遮挡屏幕也不阻碍触控与唤醒；
     * - 从实体按键坐标 `(w * 0.98f, h * powerKeyPosY)` 向全屏扩散（亮屏）或向按键收拢（灭屏）。
     */
    class StreamLightOverlayView(
        context: Context,
        private var powerKeyPosY: Float,
        private val reverseOff: Boolean,
        private var durationMs: Long,
        private val holdBlackOnEnd: Boolean = false,
        @Suppress("UNUSED_PARAMETER") startArmedBlack: Boolean = false,
        private val onComplete: () -> Unit
    ) : View(context) {

        val isReverseOff: Boolean get() = reverseOff

        private val ringShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.TRANSPARENT,
                Color.TRANSPARENT,
                Color.argb(115, 118, 206, 255),
                Color.argb(245, 244, 252, 255),
                Color.argb(165, 132, 212, 255),
                Color.argb(245, 0, 0, 0),
                Color.BLACK
            ),
            floatArrayOf(0f, 0.66f, 0.76f, 0.85f, 0.92f, 0.97f, 1f),
            Shader.TileMode.CLAMP
        )
        private val sparkShader = RadialGradient(
            0f, 0f, 1f,
            intArrayOf(
                Color.argb(245, 255, 255, 255),
                Color.argb(145, 130, 210, 255),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        private val ringMatrix = Matrix()
        private val sparkMatrix = Matrix()
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = ringShader
        }
        private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = sparkShader
        }

        private var startMs: Long = -1L
        private var finished = false
        private var callbackFired = false

        init {
            setLayerType(LAYER_TYPE_NONE, null)
            setWillNotDraw(false)
        }

        fun cancelAnim() {
            finished = true
        }

        override fun onDraw(canvas: Canvas) {
            if (finished && holdBlackOnEnd) {
                canvas.drawColor(Color.BLACK)
                return
            }
            if (finished) return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) {
                postInvalidateOnAnimation()
                return
            }

            if (startMs < 0L) {
                startMs = SystemClock.uptimeMillis()
            }
            val elapsed = (SystemClock.uptimeMillis() - startMs).coerceAtLeast(0L)
            val normT = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            val cx = w * 0.98f
            val cy = h * powerKeyPosY
            val maxR = hypot(cx.toDouble(), max(cy, h - cy).toDouble()).toFloat() * 1.16f

            // 舒缓丝滑破光与灭屏收敛曲线，避免前段冲太快
            val progress = if (reverseOff) {
                (1f - Math.pow(normT.toDouble(), 1.35).toFloat()).coerceIn(0f, 1f)
            } else {
                val leadFrac = (60f / durationMs.toFloat()).coerceIn(0.05f, 0.14f)
                if (normT <= leadFrac) {
                    0.02f + 0.06f * (normT / leadFrac)
                } else {
                    val u = ((normT - leadFrac) / (1f - leadFrac)).coerceIn(0f, 1f)
                    val inv = 1f - u
                    0.08f + 1.02f * (1f - Math.pow(inv.toDouble(), 1.42).toFloat())
                }
            }
            val outerR = maxR * progress

            if (outerR < 2f) {
                canvas.drawColor(Color.BLACK)
            } else {
                ringMatrix.setScale(outerR, outerR)
                ringMatrix.postTranslate(cx, cy)
                ringShader.setLocalMatrix(ringMatrix)
                ringPaint.alpha = 255
                canvas.drawRect(0f, 0f, w, h, ringPaint)
            }

            val sparkStrength = if (reverseOff) {
                normT * normT
            } else {
                val inv = 1f - normT
                inv * inv
            }
            if (sparkStrength > 0.05f) {
                val sparkR = (w * 0.22f * (0.45f + 0.55f * sparkStrength)).coerceAtLeast(18f)
                sparkMatrix.setScale(sparkR, sparkR)
                sparkMatrix.postTranslate(cx, cy)
                sparkShader.setLocalMatrix(sparkMatrix)
                sparkPaint.alpha = (255f * sparkStrength).toInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, sparkR, sparkPaint)
            }

            if (elapsed < durationMs) {
                postInvalidateOnAnimation()
            } else {
                finished = true
                if (!callbackFired) {
                    callbackFired = true
                    onComplete()
                }
            }
        }
    }
}
