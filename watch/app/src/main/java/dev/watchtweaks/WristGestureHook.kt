package dev.watchtweaks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Galaxy Watch 7 硬件手腕手势与掌覆表盘映射引擎（`system_server` + `wearable.sysui` 双路协同）。
 *
 * 反编译原厂 `/system/framework/semgestureservice.jar` 实证架构：
 * 1. `SemGestureService` 仅在至少有 1 个 `ISmartGestureCallback` 客户端注册（`registerCallback + start("Control")`）时
 *    才启动 `WChiGestureAlgorithm` + 100Hz `WChiSensor`（LinearAcc 10 + Gyro 4，均为 non-wakeUp）；
 * 2. 息屏后系统 SysUI 会主动注销客户端导致 `wChiGestureAlgorithm == null`，且 AP 睡眠会冻结 non-wakeUp 传感器。
 *    本引擎在 `system_server` 内维护持久 `ISmartGestureCallback` 代理客户端：
 *    - 亮屏时按需注册亮屏绑定掩码，零额外唤醒锁；
 *    - 息屏时仅当用户明确绑定了 `SCREEN_OFF`（或手势亮屏）、佩戴在手腕（`TYPE_LOW_LATENCY_OFFBODY_DETECT`）且未处于
 *      睡眠/剧院/省电模式时，才保持 `SemGestureService` 客户端 + 短时 `PARTIAL_WAKE_LOCK`，摘表或亮屏立即释放！
 * 3. 系统冲突按「具体冲突场景」精确判定并逐项遵循用户决定（`SCREEN_OFF` 息屏专属页与亮屏系统手势零冲突）。
 */
object WristGestureHook {

    private const val TAG = "WatchTweaks/WristGesture"
    private const val DEBOUNCE_MS = 480L
    // 严格收紧息屏手势唤醒锁上限至 5 分钟，防止误留常驻耗电
    private const val SCREEN_OFF_WL_TIMEOUT_MS = 5 * 60_000L

    private val hookedServiceClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val lastFireMs = ConcurrentHashMap<String, Long>()
    private val pwmPalmHooked = AtomicBoolean(false)
    private val screenReceiverRegistered = AtomicBoolean(false)
    private val replayingNativeGesture = AtomicBoolean(false)
    private val engineLock = Any()

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var systemCtxRef: WeakReference<Context>? = null
    @Volatile private var pwmRef: WeakReference<Any>? = null
    @Volatile private var sysUiCtxRef: WeakReference<Context>? = null
    @Volatile private var semSvcRef: WeakReference<Any>? = null

    // 持久持有本地 Binder 与动态代理回调，避免 WeakHashMap 提前回收
    private val selfBinder = Binder()
    @Volatile private var selfCallbackProxy: Any? = null
    @Volatile private var registeredMask: Int = 0
    @Volatile private var registeredMode: String = "Control"
    @Volatile private var liveWindowOpenedByPinch: Boolean = false
    @Volatile private var lastFacePinchOpenedLiveAt: Long = 0L
    private const val ACCESS_BEANPOD_MASK = 248 // OCO1(8) | OCO2(16) | PINCH1(32) | PINCH2(64) | INOUT(128)

    // 息屏手势唤醒锁与离腕自动停传感监听（防放桌上耗电）
    @Volatile private var screenOffWakeLock: PowerManager.WakeLock? = null
    @Volatile private var isOffBody: Boolean = false
    @Volatile private var offBodyListenerRegistered: Boolean = false
    private var pendingOffBodyRunnable: Runnable? = null
    private val offBodyListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent?) {
            val v = event?.values?.firstOrNull() ?: return
            if (v >= 0.5f) {
                pendingOffBodyRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingOffBodyRunnable = null
                if (isOffBody) {
                    isOffBody = false
                    XposedBridge.log("$TAG off-body state changed: offBody=false")
                    systemCtxRef?.get()?.let { scheduleEngineSync(it, 60L) }
                }
            } else if (v == 0.0f && !isOffBody && pendingOffBodyRunnable == null) {
                val r = Runnable {
                    pendingOffBodyRunnable = null
                    if (!isOffBody) {
                        isOffBody = true
                        XposedBridge.log("$TAG off-body state changed: offBody=true (debounced 3000ms)")
                        systemCtxRef?.get()?.let { scheduleEngineSync(it, 60L) }
                    }
                }
                pendingOffBodyRunnable = r
                mainHandler.postDelayed(r, 3000L)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    fun handleSystemServer(lpparam: LoadPackageParam) {
        val cl = lpparam.classLoader

        // 1) 捕获 PhoneWindowManager Context & 拦截掌覆息屏 (KEYCODE_SLEEP = 223)
        val pwmCls = XposedHelpers.findClassIfExists("com.android.server.policy.PhoneWindowManager", cl)
        if (pwmCls != null && pwmPalmHooked.compareAndSet(false, true)) {
            XposedBridge.hookAllMethods(pwmCls, "init", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val pwm = param.thisObject ?: return
                    pwmRef = WeakReference(pwm)
                    val ctx = runCatching { XposedHelpers.getObjectField(pwm, "mContext") as? Context }.getOrNull()
                    if (ctx != null) {
                        systemCtxRef = WeakReference(ctx)
                        ensureScreenStateReceiver(ctx)
                        scheduleEngineSync(ctx, 2500L)
                    }
                }
            })

            XposedBridge.hookAllMethods(pwmCls, "interceptKeyBeforeQueueing", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (replayingNativeGesture.get()) return
                    val event = param.args.firstOrNull() as? KeyEvent ?: return
                    if (event.keyCode != KeyEvent.KEYCODE_SLEEP) return
                    val pwm = param.thisObject ?: return
                    pwmRef = WeakReference(pwm)
                    val ctx = systemCtxRef?.get()
                        ?: runCatching { XposedHelpers.getObjectField(pwm, "mContext") as? Context }.getOrNull()
                            ?.also {
                                systemCtxRef = WeakReference(it)
                                ensureScreenStateReceiver(it)
                            }
                        ?: return

                    val page = PageDetector.currentPage(pwm, null, ctx)
                    val customAction = KeyMap.lookupWristForHook(page, KeyMap.WristGesture.PALM_COVER, ctx)

                    // 豆荚展开时的手势优先控制（仅来电/闹钟让行三星原生，避免被 UGS 冲突挡掉）
                    val activeSpot = detectActiveSystemConflictSpot(ctx, page, KeyMap.WristGesture.PALM_COVER, pwm, hasCustomBinding = (customAction != null))
                    val shouldYieldPalm = shouldYieldToSystemByPolicy(ctx, KeyMap.WristGesture.PALM_COVER, activeSpot)
                    val isUrgentSystem = activeSpot == KeyMap.SystemConflictSpot.INCOMING_CALL ||
                        activeSpot == KeyMap.SystemConflictSpot.ALARM_TIMER
                    if (isUrgentSystem && shouldYieldPalm) {
                        XposedBridge.log("$TAG yielded PALM_COVER to urgent Samsung native (${activeSpot!!.code})")
                        return
                    }

                    if (MainHook.isSidebarCurrentlyOpen()) {
                        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                            if (handleBeanPodUniversalGesture(ctx, KeyMap.WristGesture.PALM_COVER)) {
                                param.result = 0
                                return
                            }
                            if (MainHook.shouldDismissSidebarOnWristGesture(ctx, KeyMap.WristGesture.PALM_COVER)) {
                                if (shouldFire("PALM_COVER_DISMISS")) {
                                    MainHook.dismissSidebarFromGesture(ctx)
                                }
                                param.result = 0
                                return
                            }
                        } else if (KeyMap.isSidebarAutoUniversalGesturesHook(ctx) ||
                            MainHook.shouldDismissSidebarOnWristGesture(ctx, KeyMap.WristGesture.PALM_COVER)
                        ) {
                            param.result = 0
                            return
                        }
                    }

                    if (shouldYieldPalm) {
                        XposedBridge.log("$TAG yielded PALM_COVER to Samsung native (${activeSpot?.code})")
                        return
                    }

                    val action = customAction ?: return

                    // 仅在首次按下时触发并拦截抬起，避免一次掌覆触发两次或仍把屏幕息掉
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        if (shouldFire("PALM_COVER")) {
                            XposedBridge.log("$TAG PALM_COVER triggered on ${page.name} -> $action")
                            if (action == "sidebar") MainHook.markSidebarOpenedByGesture(KeyMap.WristGesture.PALM_COVER)
                            dispatchWristAction(ctx, action)
                        }
                    }
                    param.result = 0
                }
            })
        }

        // 2) 监听 ServiceManager.addService("sem_gesture", binder) 捕获 SemGestureService（加载于独立 jar ClassLoader）
        val smCls = XposedHelpers.findClassIfExists("android.os.ServiceManager", cl)
        if (smCls != null) {
            XposedBridge.hookAllMethods(smCls, "addService", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val name = param.args.firstOrNull() as? String ?: return
                    if (name != "sem_gesture") return
                    val binder = param.args.getOrNull(1) as? IBinder ?: return
                    hookSemGestureServiceInstance(binder)
                }
            })

            runCatching {
                val existing = XposedHelpers.callStaticMethod(smCls, "getService", "sem_gesture") as? IBinder
                if (existing != null) hookSemGestureServiceInstance(existing)
            }
        }

        XposedBridge.log("$TAG armed in system_server")
    }

    /** 配置热同步或侧边栏状态变化后，立即重新计算 SemGestureService 监听掩码与息屏唤醒锁 */
    fun onConfigSynced(ctx: Context) {
        systemCtxRef = WeakReference(ctx)
        ensureScreenStateReceiver(ctx)
        scheduleEngineSync(ctx, 80L)
    }

    /** 兼容旧冲突弹窗回执广播（若旧手机端发送） */
    fun handleConflictResolution(ctx: Context, requestId: String, choice: String) {
        XposedBridge.log("$TAG legacy handleConflictResolution req=$requestId choice=$choice ignored (per-spot rules active)")
    }

    private const val SCREEN_OFF_GESTURE_WINDOW_MS = 15_000L
    @Volatile private var screenOffGraceExpired = false
    @Volatile private var screenOffCutoffRunnable: Runnable? = null

    private fun cancelScreenOffCutoff() {
        screenOffCutoffRunnable?.let { mainHandler.removeCallbacks(it) }
        screenOffCutoffRunnable = null
    }

    private fun scheduleScreenOffCutoff(ctx: Context) {
        cancelScreenOffCutoff()
        val r = Runnable {
            screenOffGraceExpired = true
            scheduleEngineSync(ctx, 10L)
            XposedBridge.log("$TAG screen-off 15s grace expired -> unregistered 100Hz IMU for deep sleep")
        }
        screenOffCutoffRunnable = r
        mainHandler.postDelayed(r, SCREEN_OFF_GESTURE_WINDOW_MS)
    }

    private fun ensureScreenStateReceiver(ctx: Context) {
        if (!screenReceiverRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction("com.watchbetter.ACTION_POWER_SAVE_STATE_CHANGED")
        }
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        // 亮屏立即取消息屏倒计时、释放唤醒锁并切换至亮屏掩码
                        cancelScreenOffCutoff()
                        screenOffGraceExpired = false
                        releaseScreenOffWakeLock()
                        scheduleEngineSync(ctx, 50L)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        // 仅在灭屏后保留 15 秒无唤醒锁短窗口，超时自动彻底注销 100Hz 陀螺仪进入深度休眠，根治 3 小时耗尽电量
                        screenOffGraceExpired = false
                        releaseScreenOffWakeLock()
                        scheduleEngineSync(ctx, 250L)
                        scheduleScreenOffCutoff(ctx)
                    }
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
                    Intent.ACTION_POWER_CONNECTED,
                    Intent.ACTION_POWER_DISCONNECTED,
                    "com.watchbetter.ACTION_POWER_SAVE_STATE_CHANGED" -> {
                        // 进省电或上充电座时立刻重同步：即刻释放 25m PARTIAL_WAKE_LOCK 与 100Hz IMU！
                        scheduleEngineSync(ctx, 40L)
                    }
                }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(rx, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(rx, filter)
            }
            XposedBridge.log("$TAG screen ON/OFF receiver registered")
        }.onFailure {
            screenReceiverRegistered.set(false)
            XposedBridge.log("$TAG screen receiver registration failed: $it")
        }
    }

    private fun scheduleEngineSync(ctx: Context, delayMs: Long) {
        mainHandler.postDelayed({ syncGestureEngine(ctx) }, delayMs)
    }

    private fun ensureSelfCallbackProxy(svcObj: Any): Any? {
        selfCallbackProxy?.let { return it }
        return runCatching {
            val cbCls = svcObj.javaClass.classLoader!!.loadClass(
                "com.samsung.android.hardware.gesturemanager.ISmartGestureCallback"
            )
            val proxy = Proxy.newProxyInstance(svcObj.javaClass.classLoader, arrayOf(cbCls)) { p, method, args ->
                when (method.name) {
                    "asBinder" -> selfBinder
                    "onGestureDetected" -> null
                    "hashCode" -> System.identityHashCode(selfBinder)
                    "equals" -> args?.firstOrNull() === p
                    "toString" -> "WatchTweaksSmartGestureClient"
                    else -> null
                }
            }
            selfCallbackProxy = proxy
            proxy
        }.onFailure {
            XposedBridge.log("$TAG create ISmartGestureCallback proxy failed: $it")
        }.getOrNull()
    }

    private fun updateOffBodyMonitoring(ctx: Context, needMonitor: Boolean) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        if (needMonitor && !offBodyListenerRegistered) {
            val offSensor = sm.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)
            if (offSensor != null) {
                val ok = runCatching {
                    sm.registerListener(offBodyListener, offSensor, SensorManager.SENSOR_DELAY_NORMAL)
                }.getOrDefault(false)
                if (ok) {
                    offBodyListenerRegistered = true
                    XposedBridge.log("$TAG off-body guard registered for screen-off gesture")
                }
            }
        } else if (!needMonitor && offBodyListenerRegistered) {
            pendingOffBodyRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingOffBodyRunnable = null
            runCatching { sm.unregisterListener(offBodyListener) }
            offBodyListenerRegistered = false
            isOffBody = false
        }
    }

    private fun acquireScreenOffWakeLock(ctx: Context) {
        runCatching {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            var wl = screenOffWakeLock
            if (wl == null) {
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WatchTweaks:ScreenOffGesture").apply {
                    setReferenceCounted(false)
                }
                screenOffWakeLock = wl
            }
            if (!wl.isHeld) {
                wl.acquire(SCREEN_OFF_WL_TIMEOUT_MS)
                XposedBridge.log("$TAG acquired screen-off gesture PARTIAL_WAKE_LOCK (${SCREEN_OFF_WL_TIMEOUT_MS / 60000}m cap)")
            }
        }.onFailure {
            XposedBridge.log("$TAG acquireScreenOffWakeLock failed: $it")
        }
    }

    private fun releaseScreenOffWakeLock() {
        runCatching {
            val wl = screenOffWakeLock
            if (wl != null && wl.isHeld) {
                wl.release()
                XposedBridge.log("$TAG released screen-off gesture PARTIAL_WAKE_LOCK")
            }
        }
    }

    private fun isSleepProtectedMode(ctx: Context): Boolean = runCatching {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager
        val charging = bm?.isCharging == true
        val wbUltraSave = android.provider.Settings.Global.getInt(ctx.contentResolver, "wb_ultra_power_save", 0) == 1
        charging || wbUltraSave ||
            ShortcutActions.isBedtimeOn(ctx) || ShortcutActions.isTheaterOn(ctx) || ShortcutActions.isPowerSaveOn(ctx)
    }.getOrDefault(false)

    /**
     * 核心状态机：把 WatchTweaks 当前需要监听的手腕手势掩码主动注册到三星 `SemGestureService`，
     * 仅在「息屏且未充电、未进省电/睡眠/剧院」时才挂载佩戴检测与息屏唤醒锁，杜绝省电模式下后台 100Hz IMU 狂掉电！
     */
    private fun syncGestureEngine(ctx: Context) {
        synchronized(engineLock) {
            val svc = semSvcRef?.get() ?: return
            val cb = ensureSelfCallbackProxy(svc) ?: return

            val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val interactive = pm?.isInteractive ?: true
            val sleepProtected = isSleepProtectedMode(ctx)
            val sidebarOpen = MainHook.isSidebarCurrentlyOpen()
            val beanPodUgsActive = interactive && sidebarOpen && KeyMap.isSidebarAutoUniversalGesturesHook(ctx)
            val screenOnMask = KeyMap.screenOnSemGestureMaskForHook(ctx, sidebarOpen = sidebarOpen)
            val screenOffMask = KeyMap.screenOffSemGestureMaskForHook(ctx)

            // 仅在灭屏 15 秒短窗口内且非省电/非充电时挂载 off-body 传感器；超时即彻底注销零耗电
            updateOffBodyMonitoring(ctx, needMonitor = (!interactive && screenOffMask != 0 && !sleepProtected && !screenOffGraceExpired))

            val canListenScreenOff = screenOffMask != 0 && !isOffBody && !sleepProtected && !screenOffGraceExpired
            val desiredMode = if (beanPodUgsActive) "Access" else "Control"
            val desiredMask = when {
                beanPodUgsActive -> ACCESS_BEANPOD_MASK
                interactive -> screenOnMask
                canListenScreenOff -> screenOffMask
                else -> 0
            }
            // 严禁在息屏态持有 PARTIAL_WAKE_LOCK（原 5 分钟唤醒锁导致 CPU 不休眠 + 100Hz 陀螺仪连跑 3.5h 狂掉电）
            val needWakeLock = false

            val algoAlive = runCatching { XposedHelpers.getObjectField(svc, "wChiGestureAlgorithm") != null }.getOrDefault(false)

            val id = Binder.clearCallingIdentity()
            try {
                if (desiredMask != registeredMask || desiredMode != registeredMode || (desiredMask != 0 && !algoAlive)) {
                    if (registeredMask != 0) {
                        runCatching {
                            XposedHelpers.callMethod(svc, "unregisterCallback", cb, registeredMask, false)
                            XposedHelpers.callMethod(svc, "stop", KeyMap.MODULE_PKG)
                        }
                        registeredMask = 0
                    }
                    if (desiredMask != 0) {
                        runCatching {
                            XposedHelpers.callMethod(svc, "registerCallback", cb, desiredMask, KeyMap.MODULE_PKG)
                            XposedHelpers.callMethod(svc, "start", desiredMode, KeyMap.MODULE_PKG)
                            registeredMask = desiredMask
                            registeredMode = desiredMode
                            XposedBridge.log("$TAG registered SemGesture client mode=$desiredMode mask=$desiredMask interactive=$interactive offBody=$isOffBody")
                        }.onFailure {
                            XposedBridge.log("$TAG register SemGesture client failed: $it")
                        }
                    } else {
                        registeredMode = "Control"
                        XposedBridge.log("$TAG unregistered SemGesture client (interactive=$interactive offBody=$isOffBody)")
                    }
                }

                // 息屏激活手势监听时，确保不被先前亮屏应用的 pauseGestureEvent(true) 卡在 isBlock=true
                if (!interactive && desiredMask != 0) {
                    runCatching {
                        val runAlgoCls = svc.javaClass.classLoader!!.loadClass(
                            "com.samsung.android.hardware.gesturemanager.RunAlgorithm"
                        )
                        val blocked = XposedHelpers.getStaticBooleanField(runAlgoCls, "isBlock")
                        if (blocked) {
                            val runAlgo = XposedHelpers.getObjectField(svc, "runAlgorithm")
                            if (runAlgo != null) {
                                XposedHelpers.callMethod(runAlgo, "initNativeWrapper", 999)
                            }
                            XposedHelpers.setStaticBooleanField(runAlgoCls, "isBlock", false)
                            XposedBridge.log("$TAG cleared stuck RunAlgorithm.isBlock for screen-off wake")
                        }
                    }
                }
            } finally {
                Binder.restoreCallingIdentity(id)
            }

            if (needWakeLock) {
                acquireScreenOffWakeLock(ctx)
            } else {
                releaseScreenOffWakeLock()
            }
        }
    }

    private fun hookSemGestureServiceInstance(svcObj: Any) {
        semSvcRef = WeakReference(svcObj)
        val cls = svcObj.javaClass

        val ctxFromSvc = runCatching {
            XposedHelpers.getObjectField(svcObj, "mContext") as? Context
        }.getOrNull()
        if (ctxFromSvc != null) {
            systemCtxRef = WeakReference(ctxFromSvc)
            ensureScreenStateReceiver(ctxFromSvc)
        }

        if (!hookedServiceClasses.add(cls)) {
            ctxFromSvc?.let { scheduleEngineSync(it, 300L) }
            return
        }

        val hooks = XposedBridge.hookAllMethods(cls, "sendGestureToClient", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (replayingNativeGesture.get()) return
                val gestureType = param.args.firstOrNull() as? Int ?: return
                val controlWg = KeyMap.WristGesture.fromSemGestureType(gestureType)
                val accessWg = KeyMap.WristGesture.fromAccessSemGestureType(gestureType)
                val wg = controlWg ?: accessWg ?: return
                val ctx = systemCtxRef?.get()
                    ?: runCatching { XposedHelpers.getObjectField(param.thisObject, "mContext") as? Context }.getOrNull()
                        ?.also {
                            systemCtxRef = WeakReference(it)
                            ensureScreenStateReceiver(it)
                        }
                    ?: return

                val pm = runCatching { ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
                val interactive = pm?.isInteractive ?: true
                val page = if (!interactive) KeyMap.Page.SCREEN_OFF else PageDetector.currentPage(pwmRef?.get(), null, ctx)

                // 1) 息屏专属路径：仅认 Control 手势，与所有亮屏系统手势零冲突，立刻亮屏/执行
                if (!interactive || page == KeyMap.Page.SCREEN_OFF) {
                    val offWg = controlWg ?: return
                    val offAction = KeyMap.lookupWristForHook(KeyMap.Page.SCREEN_OFF, offWg, ctx)
                        ?: KeyMap.lookupWristForHook(KeyMap.Page.GLOBAL, offWg, ctx)
                            ?.takeIf { it == "wake_screen" || it == "screen_toggle" }
                        ?: return
                    if (shouldFire("OFF_${offWg.name}")) {
                        XposedBridge.log("$TAG Screen-OFF SemGesture(${offWg.name}, type=$gestureType) -> $offAction")
                        dispatchWristAction(ctx, offAction)
                    }
                    param.result = null
                    return
                }

                // 2) 豌豆荚展开时最高优先级接管（仅来电/闹钟让行三星原生；同时完整拦截 Access 248 与 Control 掩码，
                //    彻底禁止三星原厂 UniversalGestureService 抢占，且禁止系统发出无效震动！）
                val boundActionPeek = controlWg?.let { KeyMap.lookupWristForHook(page, it, ctx) }
                val activeSpot = detectActiveSystemConflictSpot(ctx, page, wg, pwmRef?.get(), hasCustomBinding = (boundActionPeek != null))
                val shouldYield = shouldYieldToSystemByPolicy(ctx, wg, activeSpot)
                val isUrgentSystem = activeSpot == KeyMap.SystemConflictSpot.INCOMING_CALL ||
                    activeSpot == KeyMap.SystemConflictSpot.ALARM_TIMER
                if (isUrgentSystem && shouldYield) {
                    XposedBridge.log("$TAG yielded ${wg.name} to urgent Samsung native (${activeSpot!!.code})")
                    return
                }

                if (MainHook.isSidebarCurrentlyOpen()) {
                    if (handleBeanPodUniversalGesture(ctx, wg, rawAccessType = if (accessWg != null) gestureType else 0)) {
                        param.result = null
                        return
                    }
                    if (MainHook.shouldDismissSidebarOnWristGesture(ctx, wg)) {
                        if (shouldFire("DISMISS_${wg.name}")) {
                            MainHook.dismissSidebarFromGesture(ctx)
                        }
                        param.result = null
                        return
                    }
                    // 若刚切回 Access 模式但此手势在豆荚中映射为 NONE，仍拦截不让三星原厂空震动
                    if (accessWg != null && registeredMode == "Access") {
                        param.result = null
                        return
                    }
                }

                // Access 模式手势仅在豆荚打开时由本模块接管，平时直接放行给三星系统
                val realControlWg = controlWg ?: return

                // 2.5) 实时窗（NowBar / Ongoing）双指互捏开关增强：
                //      在表盘双指互捏打开实时窗后，再次双指互捏直接收起/关闭实时窗回到表盘（不误伤来电/闹钟/三方音乐页内播放控制）
                if (realControlWg == KeyMap.WristGesture.DOUBLE_PINCH &&
                    activeSpot != KeyMap.SystemConflictSpot.INCOMING_CALL &&
                    activeSpot != KeyMap.SystemConflictSpot.ALARM_TIMER
                ) {
                    val topDesc = PageDetector.currentTopWindowDescriptor(pwmRef?.get(), ctx).lowercase()
                    val isLiveOverlay = topDesc.contains("nowbar") ||
                        topDesc.contains("now_bar") ||
                        topDesc.contains("ongoing") ||
                        topDesc.contains("liveactivity")
                    val nowUp = android.os.SystemClock.uptimeMillis()
                    val openedRecently = liveWindowOpenedByPinch && (nowUp - lastFacePinchOpenedLiveAt) in 350L..120_000L
                    val in3pApp = KeyMap.getThirdPartyGesturePkgsHook(ctx).any { topDesc.contains(it.lowercase()) }
                    if (isLiveOverlay || (openedRecently && page != KeyMap.Page.FACE && !in3pApp)) {
                        liveWindowOpenedByPinch = false
                        lastFacePinchOpenedLiveAt = 0L
                        if (shouldFire("LIVE_WIN_PINCH_CLOSE")) {
                            injectKeyViaInputManager(ctx, KeyEvent.KEYCODE_BACK)
                            vibratePulse(ctx, 18L, 160)
                            XposedBridge.log("$TAG DOUBLE_PINCH closed live window (isOverlay=$isLiveOverlay, top=$topDesc)")
                        }
                        param.result = null
                        return
                    }
                    if (page == KeyMap.Page.FACE && !isLiveOverlay) {
                        // 本次在表盘首页放行给系统展开实时窗，标记状态以便下一次双指互捏关闭
                        liveWindowOpenedByPinch = true
                        lastFacePinchOpenedLiveAt = nowUp
                    }
                }

                // 3) 第三方应用系统手势控制（例如：云腕音乐播放/暂停/切歌）
                if (activeSpot != KeyMap.SystemConflictSpot.INCOMING_CALL &&
                    activeSpot != KeyMap.SystemConflictSpot.ALARM_TIMER &&
                    tryHandleThirdPartySystemGesture(ctx, realControlWg, page)
                ) {
                    param.result = null
                    return
                }

                // 4) 正常亮屏路径：按策略（SYSTEM_FIRST / PER_SPOT / ALWAYS_CUSTOM）决定交给系统或执行自定义
                val boundAction = boundActionPeek
                if (shouldYield) {
                    XposedBridge.log("$TAG yielded ${realControlWg.name} to Samsung native (${activeSpot?.code})")
                    return
                }

                if (boundAction == null) return

                if (shouldFire(realControlWg.name)) {
                    XposedBridge.log("$TAG SemGesture(${realControlWg.name}, type=$gestureType) on ${page.name} -> $boundAction")
                    if (boundAction == "sidebar") MainHook.markSidebarOpenedByGesture(realControlWg)
                    dispatchWristAction(ctx, boundAction)
                }
                param.result = null
            }
        })

        // 防止其他系统客户端在息屏期间调用 pauseGestureEvent(true) 把我们的息屏手势唤醒也静默屏蔽
        runCatching {
            XposedBridge.hookAllMethods(cls, "pauseGestureEvent", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val pause = param.args.getOrNull(1) as? Boolean ?: return
                    if (!pause) return
                    val ctx = systemCtxRef?.get() ?: return
                    val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    if (pm != null && !pm.isInteractive && registeredMask != 0) {
                        XposedBridge.log("$TAG blocked pauseGestureEvent(true) during screen-off gesture listening")
                        param.result = null
                    }
                }
            })
        }

        // 若某系统客户端调用 stop() 后恰好把算法停掉，而我们仍需要息屏或亮屏监听，自动补齐
        runCatching {
            XposedBridge.hookAllMethods(cls, "stop", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val pkg = param.args.firstOrNull() as? String
                    if (pkg == KeyMap.MODULE_PKG) return
                    val ctx = systemCtxRef?.get() ?: return
                    if (isSleepProtectedMode(ctx)) return
                    if (KeyMap.screenOffSemGestureMaskForHook(ctx) != 0 ||
                        KeyMap.screenOnSemGestureMaskForHook(ctx, MainHook.isSidebarCurrentlyOpen()) != 0
                    ) {
                        scheduleEngineSync(ctx, 180L)
                    }
                }
            })
        }

        XposedBridge.log("$TAG hooked ${cls.name}.sendGestureToClient (${hooks.size} methods)")
        ctxFromSvc?.let { scheduleEngineSync(it, 1500L) }
    }

    /** SysUI 进程辅助 Hook：合并掩码，兼容老路径 */
    fun handleSysUi(lpparam: LoadPackageParam) {
        val cl = lpparam.classLoader
        val candidates = listOf(
            "com.google.android.clockwork.sysui.mainui.module.sec.smartgesture.SmartGestureImpl",
            "com.samsung.android.clockwork.sysui.smartgesture.SmartGestureImpl",
            "com.google.android.clockwork.sysui.common.sec.smartgesture.SmartGestureImpl",
            "com.samsung.android.wearable.sysui.smartgesture.SmartGestureImpl"
        )
        for (clsName in candidates) {
            val cls = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
            XposedBridge.hookAllConstructors(cls, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val obj = param.thisObject ?: return
                    val ctx = runCatching {
                        XposedHelpers.getObjectField(obj, "mContext") as? Context
                            ?: XposedHelpers.getObjectField(obj, "context") as? Context
                    }.getOrNull()
                    if (ctx != null) sysUiCtxRef = WeakReference(ctx)
                }
            })
            XposedBridge.hookAllMethods(cls, "registerGestureListener", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val extraMask = KeyMap.activeSemGestureMaskForHook(sysUiCtxRef?.get())
                    if (extraMask == 0) return
                    for (i in param.args.indices) {
                        val arg = param.args[i]
                        if (arg is Int && arg >= 0) {
                            param.args[i] = arg or extraMask
                            break
                        }
                    }
                }
            })
            XposedBridge.log("$TAG hooked SysUI $clsName")
        }
    }

    private fun handleBeanPodUniversalGesture(
        ctx: Context,
        wg: KeyMap.WristGesture,
        rawAccessType: Int = 0
    ): Boolean {
        if (!KeyMap.isSidebarAutoUniversalGesturesHook(ctx)) return false
        val act = when (rawAccessType) {
            32 -> KeyMap.getBeanPodGestureActionHook(ctx, KeyMap.WristGesture.DOUBLE_PINCH)
                .takeIf { it != KeyMap.BeanPodGestureAction.NONE } ?: KeyMap.BeanPodGestureAction.NEXT
            64 -> KeyMap.getBeanPodGestureActionHook(ctx, KeyMap.WristGesture.SHAKE)
                .takeIf { it != KeyMap.BeanPodGestureAction.NONE } ?: KeyMap.BeanPodGestureAction.PREV
            8 -> KeyMap.getBeanPodGestureActionHook(ctx, KeyMap.WristGesture.KNOCK_KNOCK)
                .takeIf { it != KeyMap.BeanPodGestureAction.NONE } ?: KeyMap.BeanPodGestureAction.CONFIRM
            16, 128 -> KeyMap.BeanPodGestureAction.DISMISS
            else -> KeyMap.getBeanPodGestureActionHook(ctx, wg)
        }
        if (act == KeyMap.BeanPodGestureAction.NONE) return false
        if (!shouldFire("BP_${wg.name}_${rawAccessType}_${act.code}")) return true
        XposedBridge.log("$TAG BeanPod UniversalGesture(${wg.name}, access=$rawAccessType) -> ${act.code}")
        if (act == KeyMap.BeanPodGestureAction.DISMISS) {
            MainHook.dismissSidebarFromGesture(ctx)
            return true
        }
        vibratePulse(ctx, 18L, 165)
        mainHandler.post {
            val token = Binder.clearCallingIdentity()
            try {
                val intent = Intent(KeyMap.ACTION_SIDEBAR_GESTURE_CMD).apply {
                    setPackage(KeyMap.MODULE_PKG)
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(KeyMap.EXTRA_GESTURE_CMD, act.code)
                }
                ctx.sendBroadcast(intent)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG send BeanPod cmd failed: $t")
            } finally {
                Binder.restoreCallingIdentity(token)
            }
        }
        return true
    }

    private fun shouldYieldToSystemByPolicy(
        ctx: Context,
        wg: KeyMap.WristGesture,
        activeSpot: KeyMap.SystemConflictSpot?
    ): Boolean {
        if (activeSpot == null) return false
        return when (KeyMap.getGestureConflictPolicyHook(ctx)) {
            KeyMap.GestureConflictPolicy.SYSTEM_FIRST -> true
            KeyMap.GestureConflictPolicy.PER_SPOT, KeyMap.GestureConflictPolicy.ASK_USER ->
                !KeyMap.isConflictSpotCustomHook(ctx, wg, activeSpot)
            KeyMap.GestureConflictPolicy.ALWAYS_CUSTOM ->
                activeSpot == KeyMap.SystemConflictSpot.INCOMING_CALL ||
                    activeSpot == KeyMap.SystemConflictSpot.ALARM_TIMER
        }
    }

    /**
     * 为用户勾选的第三方应用（默认包含 `com.cloudwrist.music` 云腕音乐）提供三星同款系统手势控制：
     * - 优先通过 `getActiveSessionsForUser` / `getActiveSessions` 命中 MediaSession（支持前台、表盘、磁贴与 NowBar 实时窗）；
     * - 若选中的三方媒体应用暂无活跃会话，回退媒体按键；若为非媒体三方前台应用，双指捏合=确认键、摇腕=返回键。
     */
    private fun tryHandleThirdPartySystemGesture(
        ctx: Context,
        wg: KeyMap.WristGesture,
        page: KeyMap.Page
    ): Boolean {
        if (!KeyMap.isThirdPartyGestureEnabledHook(ctx)) return false
        if (wg != KeyMap.WristGesture.DOUBLE_PINCH && wg != KeyMap.WristGesture.SHAKE) return false
        val selectedPkgs = KeyMap.getThirdPartyGesturePkgsHook(ctx)
        if (selectedPkgs.isEmpty()) return false

        val top = PageDetector.currentTopWindowDescriptor(pwmRef?.get(), ctx).lowercase()
        val inNowBarOrMedia = top.contains("media") || top.contains("nowbar") ||
            top.contains("ongoing") || top.contains("live")
        val id = Binder.clearCallingIdentity()
        return try {
            val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? android.media.session.MediaSessionManager
            val controllers: List<android.media.session.MediaController> = if (msm != null) {
                var list: List<android.media.session.MediaController> = emptyList()
                val userAll = runCatching {
                    XposedHelpers.getStaticObjectField(android.os.UserHandle::class.java, "ALL")
                }.getOrNull()
                val user0 = runCatching {
                    XposedHelpers.callStaticMethod(android.os.UserHandle::class.java, "of", 0)
                }.getOrNull()
                for (uh in listOfNotNull(userAll, user0)) {
                    val fetched = runCatching {
                        @Suppress("UNCHECKED_CAST")
                        XposedHelpers.callMethod(msm, "getActiveSessionsForUser", null, uh)
                            as? List<android.media.session.MediaController>
                    }.onFailure {
                        XposedBridge.log("$TAG getActiveSessionsForUser($uh) failed: $it")
                    }.getOrNull().orEmpty()
                    if (fetched.isNotEmpty()) {
                        list = fetched
                        break
                    }
                }
                if (list.isEmpty()) {
                    list = runCatching { msm.getActiveSessions(null) }.onFailure {
                        XposedBridge.log("$TAG getActiveSessions(null) failed: $it")
                    }.getOrNull().orEmpty()
                }
                list
            } else {
                emptyList()
            }

            val matched = controllers.firstOrNull { c ->
                val pkg = c.packageName ?: return@firstOrNull false
                if (pkg !in selectedPkgs) return@firstOrNull false
                val st = c.playbackState?.state ?: android.media.session.PlaybackState.STATE_NONE
                val activePlayback = st == android.media.session.PlaybackState.STATE_PLAYING ||
                    st == android.media.session.PlaybackState.STATE_PAUSED ||
                    st == android.media.session.PlaybackState.STATE_BUFFERING
                activePlayback || top.contains(pkg.lowercase())
            }

            if (matched != null) {
                val state = matched.playbackState?.state ?: android.media.session.PlaybackState.STATE_NONE
                val inApp = top.contains(matched.packageName.lowercase())
                return when (wg) {
                    KeyMap.WristGesture.DOUBLE_PINCH -> {
                        // 在表盘首页且未打开 NowBar 实时窗/媒体控制页时放行给三星原生手势，确保可正常呼出实时窗而不是直接暂停使其消失
                        if (!inApp && !inNowBarOrMedia && page == KeyMap.Page.FACE) return false
                        if (!inApp && page != KeyMap.Page.TILE && !inNowBarOrMedia) {
                            if (state != android.media.session.PlaybackState.STATE_PLAYING) return false
                        }
                        if (!shouldFire("3P_MEDIA_PP_${matched.packageName}")) return true
                        val tc = matched.transportControls
                        if (state == android.media.session.PlaybackState.STATE_PLAYING) {
                            tc.pause()
                        } else {
                            tc.play()
                        }
                        vibratePulse(ctx, 18L, 160)
                        XposedBridge.log("$TAG 3P Media gesture DOUBLE_PINCH -> ${matched.packageName} (prevState=$state, inNowBar=$inNowBarOrMedia)")
                        true
                    }
                    KeyMap.WristGesture.SHAKE -> {
                        if (!inApp && !inNowBarOrMedia && KeyMap.lookupWristForHook(page, wg, ctx) != null) return false
                        if (state != android.media.session.PlaybackState.STATE_PLAYING) return false
                        if (!shouldFire("3P_MEDIA_NEXT_${matched.packageName}")) return true
                        matched.transportControls.skipToNext()
                        vibratePulse(ctx, 18L, 160)
                        XposedBridge.log("$TAG 3P Media gesture SHAKE -> next on ${matched.packageName}")
                        true
                    }
                    else -> false
                }
            }

            // 前台兜底：用户勾选的三方应用当前处于前台但无活跃 MediaSession（或非媒体应用）
            val fgPkg = selectedPkgs.firstOrNull { top.contains(it.lowercase()) } ?: return false
            val isMediaLike = Regex("music|audio|player|podcast|radio|bili|fm|spotify|netease|kugou|qqmusic")
                .containsMatchIn(fgPkg.lowercase())
            when (wg) {
                KeyMap.WristGesture.DOUBLE_PINCH -> {
                    if (!shouldFire("3P_FG_PINCH_$fgPkg")) return true
                    if (isMediaLike) {
                        ShortcutActions.dispatchMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                        XposedBridge.log("$TAG 3P FG media fallback DOUBLE_PINCH -> PLAY_PAUSE ($fgPkg)")
                    } else {
                        injectKeyViaInputManager(ctx, KeyEvent.KEYCODE_DPAD_CENTER)
                        XposedBridge.log("$TAG 3P FG app DOUBLE_PINCH -> DPAD_CENTER ($fgPkg)")
                    }
                    vibratePulse(ctx, 18L, 160)
                    true
                }
                KeyMap.WristGesture.SHAKE -> {
                    if (KeyMap.lookupWristForHook(page, wg, ctx) != null) return false
                    if (!shouldFire("3P_FG_SHAKE_$fgPkg")) return true
                    if (isMediaLike) {
                        ShortcutActions.dispatchMediaKey(ctx, KeyEvent.KEYCODE_MEDIA_NEXT)
                        XposedBridge.log("$TAG 3P FG media fallback SHAKE -> NEXT ($fgPkg)")
                    } else {
                        injectKeyViaInputManager(ctx, KeyEvent.KEYCODE_BACK)
                        XposedBridge.log("$TAG 3P FG app SHAKE -> BACK ($fgPkg)")
                    }
                    vibratePulse(ctx, 18L, 160)
                    true
                }
                else -> false
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG tryHandleThirdPartySystemGesture failed: $t")
            false
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }

    private fun injectKeyViaInputManager(ctx: Context, keyCode: Int) {
        runCatching {
            val now = android.os.SystemClock.uptimeMillis()
            val im = ctx.getSystemService(Context.INPUT_SERVICE) ?: return
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0)
            val up = KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0)
            XposedHelpers.callMethod(im, "injectInputEvent", down, 0)
            XposedHelpers.callMethod(im, "injectInputEvent", up, 0)
        }.onFailure {
            XposedBridge.log("$TAG injectKeyViaInputManager($keyCode) failed: $it")
        }
    }

    /**
     * 精确识别当前这一刻活跃的三星原生手势冲突点（绝不误判！）：
     * - `SCREEN_OFF` 息屏态永远返回 null（零冲突）；
     * - 仅在系统真正开启对应功能或处于来电/闹钟/相机/媒体/通知页时返回冲突点，消除 PALM_COVER/KNOCK_KNOCK 全局误拦截。
     */
    private fun detectActiveSystemConflictSpot(
        ctx: Context,
        page: KeyMap.Page,
        wg: KeyMap.WristGesture,
        pwm: Any?,
        hasCustomBinding: Boolean = false
    ): KeyMap.SystemConflictSpot? {
        if (page == KeyMap.Page.SCREEN_OFF) return null

        // 1) 来电响铃 / 通话中
        if (wg in KeyMap.SystemConflictSpot.INCOMING_CALL.gestures) {
            val isCall = isCallOrRingingActive(ctx)
            if (isCall) return KeyMap.SystemConflictSpot.INCOMING_CALL
        }

        val top = PageDetector.currentTopWindowDescriptor(pwm, ctx).lowercase()
        if (top.isNotEmpty()) {
            if (wg in KeyMap.SystemConflictSpot.INCOMING_CALL.gestures &&
                (top.contains("incallui") || top.contains("callui") || top.contains("dialer") ||
                    top.contains("telecom") || top.contains("incomingcall") || top.contains("voipcall"))
            ) {
                return KeyMap.SystemConflictSpot.INCOMING_CALL
            }
            if (wg in KeyMap.SystemConflictSpot.ALARM_TIMER.gestures &&
                (top.contains("alarm") || top.contains("timer") || top.contains("alertactivity") ||
                    top.contains("clockpackage") || top.contains("deskclock") || top.contains("stopwatch"))
            ) {
                return KeyMap.SystemConflictSpot.ALARM_TIMER
            }
            if (wg == KeyMap.WristGesture.DOUBLE_PINCH &&
                (top.contains("cameracontroller") || top.contains("wearable.camera"))
            ) {
                return KeyMap.SystemConflictSpot.CAMERA_REMOTE
            }
            if (wg == KeyMap.WristGesture.DOUBLE_PINCH &&
                (top.contains("mediacontroller") || top.contains("wearable.media") ||
                    top.contains("music") || top.contains("spotify"))
            ) {
                return KeyMap.SystemConflictSpot.MEDIA_CONTROL
            }
        }

        // 2) 磁贴媒体卡片且正在播放音乐
        if (wg == KeyMap.WristGesture.DOUBLE_PINCH && page == KeyMap.Page.TILE) {
            val musicPlaying = runCatching {
                (ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager)?.isMusicActive == true
            }.getOrDefault(false)
            if (musicPlaying && top.contains("media")) {
                return KeyMap.SystemConflictSpot.MEDIA_CONTROL
            }
        }

        // 3) 通知列表页
        if (page == KeyMap.Page.NOTIFY && wg in KeyMap.SystemConflictSpot.NOTIFICATION_ACTION.gestures) {
            return KeyMap.SystemConflictSpot.NOTIFICATION_ACTION
        }

        // 4) 系统无障碍通用手势开启时
        if (wg in KeyMap.SystemConflictSpot.UNIVERSAL_GESTURES.gestures &&
            KeyMap.isSystemUniversalGesturesActive(ctx)
        ) {
            return KeyMap.SystemConflictSpot.UNIVERSAL_GESTURES
        }

        // 5) 掌覆息屏 / 握拳敲击快捷启动：仅在系统确实开启对应功能或用户未主动绑定时才视为冲突，避免无冲突屏幕被误挡
        if (wg == KeyMap.WristGesture.PALM_COVER) {
            val policy = KeyMap.getGestureConflictPolicyHook(ctx)
            if (policy == KeyMap.GestureConflictPolicy.PER_SPOT || policy == KeyMap.GestureConflictPolicy.ASK_USER || !hasCustomBinding) {
                return KeyMap.SystemConflictSpot.PALM_SLEEP
            }
        }
        if (wg == KeyMap.WristGesture.KNOCK_KNOCK) {
            val sysKnockOn = runCatching {
                val cr = ctx.contentResolver
                android.provider.Settings.System.getInt(cr, "knock_knock_gesture_enabled", 0) == 1 ||
                    android.provider.Settings.Global.getInt(cr, "knock_knock_gesture_enabled", 0) == 1 ||
                    android.provider.Settings.System.getInt(cr, "gesture_knock_knock", 0) == 1
            }.getOrDefault(false)
            if (sysKnockOn) {
                return KeyMap.SystemConflictSpot.QUICK_LAUNCH_KNOCK
            }
        }

        return null
    }

    private fun isCallOrRingingActive(ctx: Context): Boolean {
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            val mode = am?.mode ?: android.media.AudioManager.MODE_NORMAL
            if (mode == android.media.AudioManager.MODE_RINGTONE ||
                mode == android.media.AudioManager.MODE_IN_CALL ||
                mode == android.media.AudioManager.MODE_IN_COMMUNICATION
            ) {
                return true
            }
        }
        runCatching {
            val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
            @Suppress("DEPRECATION")
            val cs = tm?.callState ?: android.telephony.TelephonyManager.CALL_STATE_IDLE
            if (cs == android.telephony.TelephonyManager.CALL_STATE_RINGING ||
                cs == android.telephony.TelephonyManager.CALL_STATE_OFFHOOK
            ) {
                return true
            }
        }
        runCatching {
            val telecom = ctx.getSystemService(Context.TELECOM_SERVICE)
            if (telecom != null) {
                val ringing = runCatching { XposedHelpers.callMethod(telecom, "isRinging") as? Boolean }.getOrDefault(false)
                if (ringing == true) return true
                val inCall = runCatching { XposedHelpers.callMethod(telecom, "isInCall") as? Boolean }.getOrDefault(false)
                if (inCall == true) return true
            }
        }
        return false
    }

    private fun vibratePulse(ctx: Context, durationMs: Long, amp: Int) {
        try {
            val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(VibrationEffect.createOneShot(durationMs, amp))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(durationMs)
            }
        } catch (_: Throwable) {
        }
    }

    private fun shouldFire(key: String): Boolean {
        val now = System.currentTimeMillis()
        val prev = lastFireMs[key] ?: 0L
        if (now - prev < DEBOUNCE_MS) return false
        lastFireMs[key] = now
        return true
    }

    private fun dispatchWristAction(ctx: Context, actionId: String) {
        val id = Binder.clearCallingIdentity()
        try {
            try {
                val vib = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (vib != null) {
                    if (Build.VERSION.SDK_INT >= 26) {
                        vib.vibrate(VibrationEffect.createOneShot(28L, 210))
                    } else {
                        @Suppress("DEPRECATION")
                        vib.vibrate(28L)
                    }
                }
            } catch (_: Throwable) {
            }
            try {
                KeyMap.executeAction(ctx, actionId)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG dispatchWristAction($actionId) failed: $t")
            }
        } finally {
            Binder.restoreCallingIdentity(id)
        }
    }
}
