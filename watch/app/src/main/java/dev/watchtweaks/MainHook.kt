package dev.watchtweaks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.IXposedHookZygoteInit
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import dev.watchtweaks.launcher.HarmonyLauncherHook
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WatchTweaks LSPosed 总入口（v1.1 即时生效 + 真实物理键码 + 完整 PowerKeyRule 修复版）。
 *
 * 关键修复：
 * 1. Hook PhoneWindowManager.init() 在开机初始化阶段即刻注册 ACTION_KEYMAP_SYNC 与 SysUI 页面广播接收器，
 *    不再等到首次按键才注册，彻底解决修改绑定后首次不生效问题；
 * 2. 完整修复三星 KEYCODE_POWER (26) 在 mShouldEarlyShortPressOnPower=true 下的 onKeyUp / onPress 协同：
 *    - 绑定单击时在 onKeyUp 立即拦截并标记去重；
 *    - 绑定双击/三击且开启延迟防误触时在 onKeyUp 抑制抢跑，若最终仅为单击且未绑自定义单击则在 onPress 兜底回放 powerPress；
 * 3. 每次按键查询均经 KeyMap.lookupForHook(..., ctx) 自动比对 updated_at 时间戳，改绑后下次按键立刻生效无需重启。
 */
class MainHook : IXposedHookZygoteInit, IXposedHookLoadPackage {

    @Volatile private var moduleApkPath: String? = null

    override fun initZygote(startupParam: IXposedHookZygoteInit.StartupParam) {
        moduleApkPath = startupParam.modulePath
    }

    override fun handleLoadPackage(lpparam: LoadPackageParam) {
        val pkg = lpparam.packageName
        if (pkg == KeyMap.MODULE_PKG) {
            hookSelfStatus(lpparam)
            return
        }
        if (pkg == "android") {
            try {
                hookWindowManager(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG hookWindowManager failed: $t")
            }
            try {
                WristGestureHook.handleSystemServer(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG WristGestureHook(system_server) failed: $t")
            }
            try {
                StreamingLightAnimHook.handleSystemServer(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG StreamingLightAnimHook(system_server) failed: $t")
            }
            try {
                DisableSwipeBackHook.handleSystemServer(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG DisableSwipeBackHook(system_server) failed: $t")
            }
        }
        // 云腕音乐表圈音量方向已直接修补进独立 APK（无需 Root/Hook）；第三方系统手势扩展仍保留在 WristGestureHook。
        if (pkg in SysUiPageHook.TARGET_PACKAGES) {
            try {
                SysUiPageHook.handle(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG SysUiPageHook failed: $t")
            }
            try {
                HarmonyLauncherHook.handle(lpparam, moduleApkPath)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG HarmonyLauncherHook failed: $t")
            }
            try {
                WristGestureHook.handleSysUi(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG WristGestureHook(sysui) failed: $t")
            }
            try {
                StreamingLightAnimHook.handleSysUi(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG StreamingLightAnimHook(sysui) failed: $t")
            }
            try {
                DisableSwipeBackHook.handleSysUi(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG DisableSwipeBackHook(sysui) failed: $t")
            }
        } else if (pkg != "android") {
            try {
                DisableSwipeBackHook.handleAppProcess(lpparam)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG DisableSwipeBackHook($pkg) failed: $t")
            }
        }
    }

    private fun hookSelfStatus(lpparam: LoadPackageParam) {
        try {
            val cls = XposedHelpers.findClass("dev.watchtweaks.WatchTweaksStatus", lpparam.classLoader)
            XposedHelpers.findAndHookMethod(cls, "isModuleActive", XC_MethodReplacement.returnConstant(true))
        } catch (t: Throwable) {
            XposedBridge.log("$TAG hookSelfStatus failed: $t")
        }
    }

    // ---------- system_server 状态 ----------

    @Volatile private var pwmRef: WeakReference<Any>? = null
    @Volatile private var systemCtxRef: WeakReference<Context>? = null
    private val syncRegistered = AtomicBoolean(false)
    private val hookedRuleClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val singleKeyRulesActive = AtomicBoolean(false)

    @Volatile private var suppressedEarlyPowerDownTime = -1L
    @Volatile private var handledEarlyPowerDownTime = -1L

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private class KeyState {
        var lastDown = 0L
        var count = 0
        var pending: Runnable? = null
        var swallowNextUp = false
        var longTriggered = false
    }

    private val keyLock = Any()
    private val homeFallbackState = KeyState()
    private val backFallbackState = KeyState()

    private fun hookWindowManager(lpparam: LoadPackageParam) {
        val pwmCls = XposedHelpers.findClass(
            "com.android.server.policy.PhoneWindowManager",
            lpparam.classLoader
        )

        // 0) 开机 init 阶段立刻捕获 PhoneWindowManager 实例并注册广播接收器，避免冷启动漏收同步广播
        XposedBridge.hookAllMethods(pwmCls, "init", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val pwm = param.thisObject ?: return
                pwmRef = WeakReference(pwm)
                val ctx = try {
                    XposedHelpers.getObjectField(pwm, "mContext") as? Context
                } catch (_: Throwable) {
                    null
                }
                if (ctx != null) {
                    systemCtxRef = WeakReference(ctx)
                    ensureSystemReceivers(ctx)
                }
            }
        })

        // 1) 主路径：拦截 SingleKeyGestureDetector.addRule，动态捕获系统注册的所有物理按键规则类
        val detectorCls = XposedHelpers.findClassIfExists(
            "com.android.server.policy.SingleKeyGestureDetector",
            lpparam.classLoader
        )
        if (detectorCls != null) {
            XposedBridge.hookAllMethods(detectorCls, "addRule", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val rule = param.args.firstOrNull() ?: return
                    val keyCode = readRuleKeyCode(rule)
                    if (mapPhysicalKey(keyCode) != null) {
                        hookSingleKeyRuleClass(rule.javaClass)
                    }
                }
            })
            XposedBridge.log("$TAG SingleKeyGestureDetector.addRule hooked")
        }

        // 2) 兼容路径：直接尝试 Hook PhoneWindowManager$BackKeyRule
        val backKeyRuleCls = XposedHelpers.findClassIfExists(
            "com.android.server.policy.PhoneWindowManager\$BackKeyRule",
            lpparam.classLoader
        )
        if (backKeyRuleCls != null) {
            hookSingleKeyRuleClass(backKeyRuleCls)
        }

        // 3) 捕获 PhoneWindowManager 实例、Context、物理唤醒键位置与兜底按键拦截
        XposedBridge.hookAllMethods(pwmCls, "interceptKeyBeforeQueueing", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val event = param.args.firstOrNull() as? KeyEvent ?: return
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val kc = event.keyCode
                    if (kc == KeyEvent.KEYCODE_POWER || kc == KeyEvent.KEYCODE_HOME || kc == KeyEvent.KEYCODE_BACK) {
                        StreamingLightAnimHook.notePhysicalKeyEvent(kc)
                    }
                }
            }
        })
        XposedBridge.hookAllMethods(pwmCls, "interceptKeyBeforeDispatching", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val pwm = param.thisObject ?: return
                pwmRef = WeakReference(pwm)
                val ctx = (XposedHelpers.getObjectField(pwm, "mContext") as? Context)
                if (ctx != null) {
                    systemCtxRef = WeakReference(ctx)
                    ensureSystemReceivers(ctx)
                }
                val event = param.args.firstOrNull() as? KeyEvent ?: return
                val token = param.args.getOrNull(1) as? IBinder
                if (ctx != null) {
                    handleFallbackDispatching(param, pwm, token, ctx, event)
                }
            }
        })
    }

    private fun ensureSystemReceivers(systemCtx: Context) {
        PageDetector.registerSystemReceivers(systemCtx)
        if (!syncRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(KeyMap.ACTION_KEYMAP_SYNC)
            addAction(KeyMap.ACTION_LAUNCHER_SYNC)
            addAction(KeyMap.ACTION_SIDEBAR_STATE)
            addAction(KeyMap.ACTION_CONFLICT_RESULT)
            addAction(ShortcutActions.ACTION_EXEC_ACTION)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    KeyMap.ACTION_KEYMAP_SYNC -> {
                        KeyMap.applySyncBroadcast(intent)
                        WristGestureHook.onConfigSynced(systemCtx)
                    }
                    KeyMap.ACTION_CONFLICT_RESULT -> {
                        val reqId = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_ID).orEmpty()
                        val choice = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_CHOICE).orEmpty()
                        if (reqId.isNotBlank() && choice.isNotBlank()) {
                            WristGestureHook.handleConflictResolution(systemCtx, reqId, choice)
                        }
                    }
                    KeyMap.ACTION_LAUNCHER_SYNC -> {
                        StreamingLightAnimHook.applyLiveConfig(
                            enabled = if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_ANIM))
                                intent.getBooleanExtra(KeyMap.EXTRA_STREAM_LIGHT_ANIM, true) else null,
                            posY = if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_POS_Y))
                                intent.getFloatExtra(KeyMap.EXTRA_STREAM_LIGHT_POS_Y, 0.30f) else null,
                            followKey = if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY))
                                intent.getBooleanExtra(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY, true) else null,
                            autoSpeed = false,
                            durationMs = if (intent.hasExtra(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS))
                                intent.getIntExtra(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS, 1100) else null
                        )
                    }
                    KeyMap.ACTION_SIDEBAR_STATE -> {
                        val open = intent.getBooleanExtra("open", false)
                        sidebarOpen = open
                        sidebarOpenAtMs = if (open) System.currentTimeMillis() else 0L
                        if (!open) sidebarSummonWrist = null
                        handleSidebarUniversalGestures(systemCtx, open)
                        WristGestureHook.onConfigSynced(systemCtx)
                    }
                    ShortcutActions.ACTION_EXEC_ACTION -> {
                        val actionId = intent.getStringExtra(ShortcutActions.EXTRA_ACTION_ID)
                        if (!actionId.isNullOrBlank()) {
                            dispatchAction(systemCtx, actionId)
                            return
                        }
                        val ns = intent.getStringExtra(ShortcutActions.EXTRA_SETTING_NS)
                        val key = intent.getStringExtra(ShortcutActions.EXTRA_SETTING_KEY)
                        if (!ns.isNullOrBlank() && !key.isNullOrBlank() && intent.hasExtra(ShortcutActions.EXTRA_SETTING_VAL)) {
                            val value = intent.getIntExtra(ShortcutActions.EXTRA_SETTING_VAL, 0)
                            ShortcutActions.writeSettingInt(systemCtx, ns, key, value)
                            if (key == "airplane_mode_on") {
                                ShortcutActions.setAirplane(systemCtx, value != 0)
                            } else if (key == "zen_mode") {
                                ShortcutActions.setDnd(systemCtx, value != 0)
                            } else if (key == "low_power") {
                                ShortcutActions.setPowerSave(systemCtx, value != 0)
                            }
                        }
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
            XposedBridge.log("$TAG keymap sync receiver armed in system_server")
        } catch (t: Throwable) {
            syncRegistered.set(false)
            XposedBridge.log("$TAG register keymap sync receiver failed: $t")
        }
    }

    // ---------- 主路径：SingleKeyRule 原生延迟多击/长按拦截 ----------

    private fun hookSingleKeyRuleClass(ruleCls: Class<*>) {
        if (!hookedRuleClasses.add(ruleCls)) return
        singleKeyRulesActive.set(true)

        // 1. 动态扩展最大多击次数（确保双击/三击被系统多击检测器等待识别）
        XposedBridge.hookAllMethods(ruleCls, "getMaxMultiPressCount", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val mappedKey = mapPhysicalKey(readRuleKeyCode(param.thisObject)) ?: return
                val ctx = resolveContext(param.thisObject) ?: return
                val page = PageDetector.currentPage(resolvePwm(param.thisObject), null, ctx)
                val needed = KeyMap.maxMultiTapForHook(page, mappedKey, ctx)
                val orig = param.result as? Int ?: 1
                if (needed > orig) {
                    param.result = needed
                }
            }
        })

        // 2. 开启长按支持
        XposedBridge.hookAllMethods(ruleCls, "supportLongPress", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val mappedKey = mapPhysicalKey(readRuleKeyCode(param.thisObject)) ?: return
                val ctx = resolveContext(param.thisObject) ?: return
                val page = PageDetector.currentPage(resolvePwm(param.thisObject), null, ctx)
                if (KeyMap.lookupForHook(page, mappedKey, KeyMap.Gesture.LONG, ctx) != null) {
                    param.result = true
                }
            }
        })

        // 3. 协同处理上键（KEYCODE_POWER=26）在 mShouldEarlyShortPressOnPower=true 下的抢跑问题
        XposedBridge.hookAllMethods(ruleCls, "onKeyUp", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val keyCode = readRuleKeyCode(param.thisObject)
                if (keyCode != KeyEvent.KEYCODE_POWER) return
                val downTime = param.args.getOrNull(0) as? Long ?: return
                val pressCount = param.args.getOrNull(1) as? Int ?: return
                if (pressCount != 1) return

                val pwm = resolvePwm(param.thisObject)
                val ctx = resolveContext(param.thisObject) ?: return
                if (!KeyMap.isEngineEnabledHook(ctx)) return
                if (tryDismissOpenSidebar(ctx, KeyMap.Key.TOP, pwm)) {
                    handledEarlyPowerDownTime = downTime
                    suppressedEarlyPowerDownTime = -1L
                    param.result = null
                    return
                }
                val page = PageDetector.currentPage(pwm, null, ctx)
                val maxMulti = KeyMap.maxMultiTapForHook(page, KeyMap.Key.TOP, ctx)
                val singleAction = KeyMap.lookupForHook(page, KeyMap.Key.TOP, KeyMap.Gesture.SINGLE, ctx)

                if (maxMulti >= 2 && KeyMap.isDelaySingleEnabledHook(ctx)) {
                    // 绑定了双击/三击：抑制首次抬起提前回桌面，等窗口到期后由 onPress 判定
                    suppressedEarlyPowerDownTime = downTime
                    handledEarlyPowerDownTime = -1L
                    param.result = null
                } else if (singleAction != null && isEarlyPowerShortPress(pwm)) {
                    // 仅绑定了单击且三星处于 early short press 模式：立即执行自定义单击并抑制系统默认
                    handledEarlyPowerDownTime = downTime
                    suppressedEarlyPowerDownTime = -1L
                    XposedBridge.log("$TAG trigger TOP/SINGLE(early) on $page -> $singleAction")
                    dispatchAction(ctx, singleAction)
                    param.result = null
                }
            }
        })

        // 4. 单击（多击计时窗口到期后触发，绝不与双击冲突）
        XposedBridge.hookAllMethods(ruleCls, "onPress", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val keyCode = readRuleKeyCode(param.thisObject)
                val mappedKey = mapPhysicalKey(keyCode) ?: return
                val displayId = param.args.getOrNull(0) as? Int ?: 0
                val downTime = param.args.getOrNull(1) as? Long ?: -1L
                val pwm = resolvePwm(param.thisObject)
                val ctx = resolveContext(param.thisObject) ?: return

                if (keyCode == KeyEvent.KEYCODE_POWER && downTime != -1L && handledEarlyPowerDownTime == downTime) {
                    handledEarlyPowerDownTime = -1L
                    param.result = null
                    return
                }

                if (tryDismissOpenSidebar(ctx, mappedKey, pwm)) {
                    suppressedEarlyPowerDownTime = -1L
                    param.result = null
                    return
                }

                val page = PageDetector.currentPage(pwm, null, ctx)
                val action = KeyMap.lookupForHook(page, mappedKey, KeyMap.Gesture.SINGLE, ctx)
                if (action != null) {
                    if (keyCode == KeyEvent.KEYCODE_POWER) {
                        suppressedEarlyPowerDownTime = -1L
                        cancelRecentsTransitionIfNeeded(pwm)
                    }
                    XposedBridge.log("$TAG trigger $mappedKey/SINGLE on $page -> $action")
                    dispatchAction(ctx, action)
                    param.result = null
                    return
                }

                // 若先前为了等双击而在 onKeyUp 抑制了三星 early short press，现在确认只是单击，需补发系统原生 powerPress
                if (keyCode == KeyEvent.KEYCODE_POWER &&
                    downTime != -1L &&
                    suppressedEarlyPowerDownTime == downTime &&
                    pwm != null &&
                    isEarlyPowerShortPress(pwm)
                ) {
                    suppressedEarlyPowerDownTime = -1L
                    try {
                        XposedHelpers.callMethod(pwm, "powerPress", downTime, 1, displayId)
                        param.result = null
                    } catch (t: Throwable) {
                        XposedBridge.log("$TAG replay powerPress failed: $t")
                    }
                }
            }
        })

        // 5. 双击 / 三击
        XposedBridge.hookAllMethods(ruleCls, "onMultiPress", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val keyCode = readRuleKeyCode(param.thisObject)
                val mappedKey = mapPhysicalKey(keyCode) ?: return
                val count = param.args.getOrNull(1) as? Int ?: return
                val gesture = when (count) {
                    2 -> KeyMap.Gesture.DOUBLE
                    3 -> KeyMap.Gesture.TRIPLE
                    else -> return
                }
                if (keyCode == KeyEvent.KEYCODE_POWER) {
                    suppressedEarlyPowerDownTime = -1L
                    handledEarlyPowerDownTime = -1L
                }
                val pwm = resolvePwm(param.thisObject)
                val ctx = resolveContext(param.thisObject) ?: return
                val page = PageDetector.currentPage(pwm, null, ctx)
                val action = KeyMap.lookupForHook(page, mappedKey, gesture, ctx) ?: return
                if (keyCode == KeyEvent.KEYCODE_POWER) {
                    cancelRecentsTransitionIfNeeded(pwm)
                }
                XposedBridge.log("$TAG trigger $mappedKey/$gesture on $page -> $action")
                dispatchAction(ctx, action)
                param.result = null
            }
        })

        // 6. 长按
        XposedBridge.hookAllMethods(ruleCls, "onLongPress", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val keyCode = readRuleKeyCode(param.thisObject)
                val mappedKey = mapPhysicalKey(keyCode) ?: return
                val pwm = resolvePwm(param.thisObject)
                val ctx = resolveContext(param.thisObject) ?: return
                val page = PageDetector.currentPage(pwm, null, ctx)
                val action = KeyMap.lookupForHook(page, mappedKey, KeyMap.Gesture.LONG, ctx) ?: return
                if (pwm != null) {
                    try {
                        if (keyCode == KeyEvent.KEYCODE_POWER) {
                            suppressedEarlyPowerDownTime = -1L
                            cancelRecentsTransitionIfNeeded(pwm)
                            XposedHelpers.setBooleanField(pwm, "mPowerKeyHandled", true)
                        } else if (keyCode == KeyEvent.KEYCODE_BACK) {
                            XposedHelpers.setBooleanField(pwm, "mBackKeyHandled", true)
                        }
                    } catch (_: Throwable) {
                    }
                }
                XposedBridge.log("$TAG trigger $mappedKey/LONG on $page -> $action")
                dispatchAction(ctx, action)
                param.result = null
            }
        })

        XposedBridge.log("$TAG hooked SingleKeyRule class: ${ruleCls.name}")
    }

    // ---------- 兜底路径：KEYCODE_HOME (3) 及未接管路径 ----------

    private fun handleFallbackDispatching(
        param: XC_MethodHook.MethodHookParam,
        pwm: Any,
        token: IBinder?,
        ctx: Context,
        event: KeyEvent
    ) {
        if (!KeyMap.isEngineEnabledHook(ctx)) return
        val key: KeyMap.Key
        val st: KeyState
        when (event.keyCode) {
            KeyEvent.KEYCODE_HOME -> {
                key = KeyMap.Key.TOP
                st = homeFallbackState
            }
            KeyEvent.KEYCODE_BACK -> {
                if (singleKeyRulesActive.get()) return
                key = KeyMap.Key.BOTTOM
                st = backFallbackState
            }
            else -> return
        }

        val page = PageDetector.currentPage(pwm, token, ctx)
        val hasSingle = KeyMap.lookupForHook(page, key, KeyMap.Gesture.SINGLE, ctx) != null
        val hasDouble = KeyMap.lookupForHook(page, key, KeyMap.Gesture.DOUBLE, ctx) != null
        val hasTriple = KeyMap.lookupForHook(page, key, KeyMap.Gesture.TRIPLE, ctx) != null
        val hasLong = KeyMap.lookupForHook(page, key, KeyMap.Gesture.LONG, ctx) != null
        if (!hasSingle && !hasDouble && !hasTriple && !hasLong) return

        synchronized(keyLock) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (st.swallowNextUp) {
                    st.swallowNextUp = false
                    param.result = CONSUME_KEY
                }
                return
            }
            if (event.action != KeyEvent.ACTION_DOWN) return

            if (event.repeatCount == 1 && hasLong) {
                st.pending?.let { mainHandler.removeCallbacks(it); st.pending = null }
                st.count = 0
                st.longTriggered = true
                st.swallowNextUp = true
                val longAction = KeyMap.lookupForHook(page, key, KeyMap.Gesture.LONG, ctx)
                if (longAction != null) {
                    dispatchAction(ctx, longAction)
                    param.result = CONSUME_KEY
                }
                return
            }
            if (event.repeatCount > 0) {
                if (st.longTriggered) param.result = CONSUME_KEY
                return
            }

            st.longTriggered = false
            val now = System.currentTimeMillis()
            val windowMs = KeyMap.tapWindowMsHook(ctx)
            val sinceLast = now - st.lastDown
            st.lastDown = now
            st.count = if (sinceLast in 1..windowMs) st.count + 1 else 1

            st.pending?.let { mainHandler.removeCallbacks(it); st.pending = null }

            when (st.count) {
                3 -> {
                    val tripleAction = KeyMap.lookupForHook(page, key, KeyMap.Gesture.TRIPLE, ctx)
                    st.count = 0
                    if (tripleAction != null) {
                        st.swallowNextUp = true
                        dispatchAction(ctx, tripleAction)
                        param.result = CONSUME_KEY
                    }
                }
                2 -> {
                    if (hasTriple) {
                        val r = Runnable {
                            synchronized(keyLock) {
                                st.pending = null
                                if (st.count == 2) {
                                    st.count = 0
                                    val doubleAction = KeyMap.lookupForHook(page, key, KeyMap.Gesture.DOUBLE, ctx)
                                    if (doubleAction != null) dispatchAction(ctx, doubleAction)
                                }
                            }
                        }
                        st.pending = r
                        mainHandler.postDelayed(r, windowMs)
                        st.swallowNextUp = true
                        param.result = CONSUME_KEY
                    } else if (hasDouble) {
                        val doubleAction = KeyMap.lookupForHook(page, key, KeyMap.Gesture.DOUBLE, ctx)
                        st.count = 0
                        if (doubleAction != null) {
                            st.swallowNextUp = true
                            dispatchAction(ctx, doubleAction)
                            param.result = CONSUME_KEY
                        }
                    }
                }
                1 -> {
                    if (hasSingle) {
                        if (hasDouble || hasTriple) {
                            val r = Runnable {
                                synchronized(keyLock) {
                                    st.pending = null
                                    if (st.count == 1) {
                                        st.count = 0
                                        val singleAction = KeyMap.lookupForHook(page, key, KeyMap.Gesture.SINGLE, ctx)
                                        if (singleAction != null) dispatchAction(ctx, singleAction)
                                    }
                                }
                            }
                            st.pending = r
                            mainHandler.postDelayed(r, windowMs)
                            st.swallowNextUp = true
                            param.result = CONSUME_KEY
                        } else {
                            val singleAction = KeyMap.lookupForHook(page, key, KeyMap.Gesture.SINGLE, ctx)
                            st.count = 0
                            if (singleAction != null) {
                                st.swallowNextUp = true
                                dispatchAction(ctx, singleAction)
                                param.result = CONSUME_KEY
                            }
                        }
                    }
                }
            }
        }
    }

    // ---------- 动作执行 ----------

    /** 侧边栏处于打开态时，按下用户指定的「收回按键」立即拦截并平滑收回，不触发息屏/回桌面等副作用 */
    private fun tryDismissOpenSidebar(ctx: Context, mappedKey: KeyMap.Key, pwm: Any?): Boolean {
        if (!isSidebarCurrentlyOpen()) return false
        val dismissKey = KeyMap.sidebarDismissKeyHook(ctx)
        val matched = when (dismissKey) {
            KeyMap.SidebarDismissKey.TOP -> mappedKey == KeyMap.Key.TOP
            KeyMap.SidebarDismissKey.BOTTOM -> mappedKey == KeyMap.Key.BOTTOM
            KeyMap.SidebarDismissKey.SAME -> false
        }
        if (!matched) return false
        sidebarOpen = false
        sidebarOpenAtMs = 0L
        sidebarSummonWrist = null
        handleSidebarUniversalGestures(ctx, open = false)
        if (mappedKey == KeyMap.Key.TOP) {
            cancelRecentsTransitionIfNeeded(pwm)
        }
        mainHandler.post {
            runCatching {
                val bc = Intent(KeyMap.ACTION_SIDEBAR_DISMISS).apply {
                    setPackage(KeyMap.MODULE_PKG)
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                }
                ctx.sendBroadcast(bc)
            }
        }
        XposedBridge.log("$TAG sidebar dismissed by configured key=$mappedKey")
        return true
    }

    private fun dispatchAction(ctx: Context, actionId: String) {
        mainHandler.post { runAction(ctx, actionId) }
    }

    private fun runAction(ctx: Context, actionId: String) {
        try {
            if (!KeyMap.executeAction(ctx, actionId)) {
                XposedBridge.log("$TAG action $actionId returned false")
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG action $actionId failed: $t")
        }
    }

    // ---------- 反射辅助 ----------

    private fun isEarlyPowerShortPress(pwm: Any?): Boolean {
        if (pwm == null) return false
        return try {
            XposedHelpers.getBooleanField(pwm, "mShouldEarlyShortPressOnPower")
        } catch (_: Throwable) {
            false
        }
    }

    private fun mapPhysicalKey(keyCode: Int): KeyMap.Key? = when (keyCode) {
        KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME -> KeyMap.Key.TOP
        KEYCODE_STEM_PRIMARY, KeyEvent.KEYCODE_BACK -> KeyMap.Key.BOTTOM
        else -> null
    }

    private fun cancelRecentsTransitionIfNeeded(pwm: Any?) {
        if (pwm == null) return
        try {
            val state = XposedHelpers.getStaticIntField(pwm.javaClass, "mRecentsTransitState")
            if (state != 2) {
                if (state == 1) {
                    val wmFuncs = XposedHelpers.getObjectField(pwm, "mWindowManagerFuncs")
                    if (wmFuncs != null) {
                        XposedHelpers.callMethod(wmFuncs, "notifyRecentsTransitionRequested", 3)
                    }
                }
                XposedHelpers.setStaticIntField(pwm.javaClass, "mRecentsTransitState", 2)
            }
        } catch (_: Throwable) {
        }
    }

    private fun readRuleKeyCode(rule: Any?): Int {
        if (rule == null) return -1
        try {
            val code = XposedHelpers.getIntField(rule, "mKeyCode")
            if (code > 0) return code
        } catch (_: Throwable) {
        }
        try {
            val code = XposedHelpers.callMethod(rule, "getKeyCode") as? Int ?: -1
            if (code > 0) return code
        } catch (_: Throwable) {
        }
        return try {
            when (XposedHelpers.getIntField(rule, "\$r8\$classId")) {
                0 -> KeyEvent.KEYCODE_BACK
                1 -> KEYCODE_STEM_PRIMARY
                2 -> KeyEvent.KEYCODE_POWER
                else -> -1
            }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun resolvePwm(rule: Any?): Any? {
        pwmRef?.get()?.let { return it }
        if (rule == null) return null
        return try {
            val outer = XposedHelpers.getObjectField(rule, "this\$0")
            if (outer != null) {
                pwmRef = WeakReference(outer)
                outer
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveContext(rule: Any?): Context? {
        systemCtxRef?.get()?.let { return it }
        val pwm = resolvePwm(rule) ?: return null
        return try {
            val ctx = XposedHelpers.getObjectField(pwm, "mContext") as? Context
            if (ctx != null) {
                systemCtxRef = WeakReference(ctx)
                ensureSystemReceivers(ctx)
            }
            ctx
        } catch (_: Throwable) {
            null
        }
    }

    companion object {
        private const val TAG = "WatchTweaks"
        private const val KEYCODE_STEM_PRIMARY = 264
        private const val CONSUME_KEY = -1L
        private const val UGS_COMPONENT =
            "com.samsung.accessibility/com.samsung.accessibility.universalgesture.UniversalGestureService"

        @Volatile private var sidebarOpen = false
        @Volatile private var sidebarOpenAtMs = 0L
        @Volatile private var sidebarSummonWrist: KeyMap.WristGesture? = null

        private val ugsLock = Any()
        @Volatile private var ugsAutoManagedActive = false
        @Volatile private var ugsSavedServices: String? = null
        @Volatile private var ugsSavedA11yEnabled: Int = 0
        @Volatile private var ugsSavedActivated: Int = 0
        private var ugsFailsafeRunnable: Runnable? = null
        private val staticMainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

        internal fun isSidebarCurrentlyOpen(): Boolean =
            sidebarOpen && (System.currentTimeMillis() - sidebarOpenAtMs) < 90_000L

        internal fun markSidebarOpenedByGesture(wg: KeyMap.WristGesture?) {
            sidebarSummonWrist = wg
        }

        /** 手势唤出豌豆荚后，判定当前腕部/掌覆手势是否应直接收回豌豆荚 */
        internal fun shouldDismissSidebarOnWristGesture(ctx: Context, wg: KeyMap.WristGesture): Boolean {
            if (!isSidebarCurrentlyOpen()) return false
            val dismissCfg = KeyMap.sidebarDismissWristHook(ctx)
            if (dismissCfg.equals("same", ignoreCase = true)) {
                val summon = sidebarSummonWrist
                if (summon != null && summon == wg) return true
                val page = PageDetector.currentPage(ctx)
                val boundAction = KeyMap.lookupWristForHook(page, wg, ctx)
                return boundAction == "sidebar"
            }
            val configuredWg = KeyMap.WristGesture.fromName(dismissCfg)
            if (configuredWg != null && configuredWg == wg) return true
            return sidebarSummonWrist != null && sidebarSummonWrist == wg
        }

        internal fun dismissSidebarFromGesture(ctx: Context): Boolean {
            if (!isSidebarCurrentlyOpen()) return false
            sidebarOpen = false
            sidebarOpenAtMs = 0L
            sidebarSummonWrist = null
            handleSidebarUniversalGestures(ctx, open = false)
            staticMainHandler.post {
                runCatching {
                    val bc = Intent(KeyMap.ACTION_SIDEBAR_DISMISS).apply {
                        setPackage(KeyMap.MODULE_PKG)
                        addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    }
                    ctx.sendBroadcast(bc)
                }
            }
            XposedBridge.log("$TAG sidebar dismissed by wrist gesture")
            return true
        }

        /**
         * 豌豆荚展开/关闭时仅驱动本模块自己的 `WristGestureHook` 引擎切换至 Access/Control 传感监听，
         * 绝不篡改系统 `ENABLED_ACCESSIBILITY_SERVICES` 或 `is_universal_gesture_activated`，
         * 彻底杜绝打开开关反而唤出三星真正通用手势的问题！
         */
        internal fun handleSidebarUniversalGestures(systemCtx: Context, open: Boolean) {
            synchronized(ugsLock) {
                ugsFailsafeRunnable?.let { staticMainHandler.removeCallbacks(it) }
                ugsFailsafeRunnable = null
                // 若此前旧版本曾在系统设置里残留开启过三星通用手势，顺手恢复原状
                if (ugsAutoManagedActive) {
                    val id = Binder.clearCallingIdentity()
                    try {
                        val cr = systemCtx.contentResolver
                        ugsSavedServices?.let {
                            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, it)
                        }
                        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, ugsSavedA11yEnabled)
                        Settings.System.putInt(cr, "is_universal_gesture_activated", ugsSavedActivated)
                    } catch (_: Throwable) {
                    } finally {
                        ugsAutoManagedActive = false
                        ugsSavedServices = null
                        Binder.restoreCallingIdentity(id)
                    }
                }
            }
            WristGestureHook.onConfigSynced(systemCtx)
            XposedBridge.log("$TAG synced BeanPod internal gesture engine (open=$open)")
        }
    }
}
