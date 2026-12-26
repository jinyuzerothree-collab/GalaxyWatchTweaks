package dev.watchtweaks.launcher

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import dev.watchtweaks.KeyMap
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 三星 Galaxy Watch 7 原生应用抽屉（SecLauncher）直接 Hook 接管模块。
 *
 * 无需无障碍、无需第三方桌面抢 Home、无需额外过渡黑屏：
 * 直接挂载到 `SecLauncherUiImpl.launcherRootView` 内部（与 `SecLauncherRootLayout` 同级），
 * 无缝继承三星原生 GPU 实时表盘毛玻璃、表盘上滑呼出手势及实体 Home/Back 键交互，
 * 将原生应用列表原位替换为「鸿蒙星屿蜂窝桌面 + 星屿列表双模桌面」。
 */
object HarmonyLauncherHook {

    private const val TAG = "WatchTweaks/HarmonyLauncher"
    private const val RECENT_APP_PKG = "com.samsung.android.apps.wearable.recent"
    private const val VIEW_TAG = "watchtweaks_harmony_launcher"

    private const val CLS_LAUNCHER_UI =
        "com.google.android.clockwork.sysui.common.sec.seclauncher.ui.SecLauncherUiImpl"
    private const val CLS_LAUNCHER_CTRL =
        "com.google.android.clockwork.sysui.common.sec.seclauncher.controller.SecLauncherControllerImpl"
    private const val CLS_MAIN_UI =
        "com.google.android.clockwork.sysui.common.sec.seclauncher.ui.main.AppsMainUiImpl"

    private class UiHolder(
        val uiRef: WeakReference<Any>,
        val rootView: ViewGroup,
        val nativeLayout: View?,
        val harmonyView: HarmonyLauncherView,
        val context: Context,
        @Volatile var isDrawerOpen: Boolean = false
    )

    private val holderLock = Any()
    private val holders = WeakHashMap<Any, UiHolder>()
    @Volatile private var latestHolder: UiHolder? = null
    @Volatile private var moduleApkPathRef: String? = null

    @Volatile private var liveHarmonyEnabled: Boolean? = null
    @Volatile private var liveActivePackId: String? = null
    @Volatile private var liveLayoutMode: KeyMap.LauncherLayout? = null
    @Volatile private var liveShowLabels: Boolean? = null
    @Volatile private var liveBgColor: Int? = null
    @Volatile private var liveAutoAdaptIcons: Boolean? = null
    @Volatile private var liveBlurEnabled: Boolean? = null
    @Volatile private var liveRadialBottomSwipeList: Boolean? = null
    @Volatile private var liveRemoveUninstall: Boolean? = null
    @Volatile private var liveAutoCompact: Boolean? = null
    @Volatile private var liveRotaryHaptic: KeyMap.RotaryHaptic? = null
    @Volatile private var liveCustomIconsJson: String? = null
    @Volatile private var liveTopAppsJson: String? = null
    @Volatile private var liveHiddenAppsJson: String? = null
    @Volatile private var liveLauncherTs: Long = -1L
    @Volatile private var sessionNativeOverride: Boolean = false

    private val syncRegistered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingOpenWatchdog: Runnable? = null
    private val bgExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "WatchTweaks-LauncherSync").apply { isDaemon = true }
    }

    fun handle(lpparam: LoadPackageParam, moduleApkPath: String?) {
        moduleApkPathRef = moduleApkPath
        val uiCls = XposedHelpers.findClassIfExists(CLS_LAUNCHER_UI, lpparam.classLoader) ?: return
        val ctrlCls = XposedHelpers.findClassIfExists(CLS_LAUNCHER_CTRL, lpparam.classLoader)
        val mainUiCls = XposedHelpers.findClassIfExists(CLS_MAIN_UI, lpparam.classLoader)

        hookLauncherUi(uiCls)
        if (ctrlCls != null) hookLauncherController(ctrlCls)
        if (mainUiCls != null) hookMainUi(mainUiCls)

        XposedBridge.log("$TAG armed in ${lpparam.packageName} (apk=${moduleApkPath ?: "resolve-via-pm"})")
    }

    private fun isHarmonyActive(): Boolean {
        if (sessionNativeOverride) return false
        return liveHarmonyEnabled ?: KeyMap.isFeatureEnabledHook(KeyMap.KEY_HARMONY_LAUNCHER, true)
    }

    private fun currentActivePackId(): String {
        return liveActivePackId ?: KeyMap.getActiveIconPackHook()
    }

    private fun currentLayoutMode(): KeyMap.LauncherLayout {
        return liveLayoutMode ?: KeyMap.getLauncherLayoutHook()
    }

    private fun currentShowLabels(): Boolean {
        return liveShowLabels ?: KeyMap.isLauncherShowLabelsHook()
    }

    private fun currentBgColor(): Int {
        return liveBgColor ?: KeyMap.getLauncherBgColorHook()
    }

    private fun currentAutoAdaptIcons(): Boolean {
        return liveAutoAdaptIcons ?: KeyMap.isAutoAdaptIconsHook()
    }

    private fun currentBlurEnabled(): Boolean {
        return liveBlurEnabled ?: KeyMap.isLauncherBlurEnabledHook()
    }

    private fun currentRadialBottomSwipeList(): Boolean {
        return liveRadialBottomSwipeList ?: KeyMap.isRadialBottomSwipeListHook()
    }

    private fun currentRemoveUninstallEnabled(): Boolean {
        return liveRemoveUninstall ?: KeyMap.isLauncherRemoveUninstallHook()
    }

    private fun currentAutoCompact(): Boolean {
        return liveAutoCompact ?: KeyMap.isLauncherAutoCompactHook()
    }

    private fun currentRotaryHaptic(): KeyMap.RotaryHaptic {
        return liveRotaryHaptic ?: KeyMap.getRotaryHapticHook()
    }

    private fun currentCustomIconsMap(): Map<String, String> {
        val raw = liveCustomIconsJson ?: KeyMap.getCustomIconsJsonHook()
        return KeyMap.parseCustomIconsJson(raw)
    }

    private fun currentTopAppsList(): List<String> {
        val raw = liveTopAppsJson ?: KeyMap.getLauncherTopAppsJsonHook()
        return KeyMap.parseTopAppsJson(raw)
    }

    private fun currentHiddenAppsSet(): Set<String> {
        val raw = liveHiddenAppsJson ?: KeyMap.getLauncherHiddenAppsJsonHook()
        return KeyMap.parseTopAppsJson(raw).toSet()
    }

    private fun hookLauncherUi(uiCls: Class<*>) {
        // 1) 构造完成时挂载 HarmonyLauncherView 至 launcherRootView
        XposedBridge.hookAllConstructors(uiCls, object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ui = param.thisObject ?: return
                try {
                    attachToLauncherUi(ui)
                } catch (t: Throwable) {
                    XposedBridge.log("$TAG attachToLauncherUi failed: $t")
                }
            }
        })

        // 2) 三星应用清单刷新时同步到蜂窝/列表视图
        XposedBridge.hookAllMethods(uiCls, "notifyItemsChanged", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ui = param.thisObject ?: return
                val holder = findHolder(ui) ?: return
                syncApps(holder)
            }
        })

        // 3) 实体返回键 / 关闭抽屉时先交给鸿蒙桌面处理快捷菜单与列表返回
        XposedBridge.hookAllMethods(uiCls, "closeLauncher", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val ui = param.thisObject ?: return
                if (!isHarmonyActive()) return
                val holder = findHolder(ui) ?: return
                if (holder.harmonyView.visibility == View.VISIBLE && holder.harmonyView.handleBackPress()) {
                    param.result = false
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.result == false) return
                val ui = param.thisObject ?: return
                val holder = findHolder(ui) ?: return
                cancelOpenWatchdog()
                if (holder.isDrawerOpen || holder.harmonyView.visibility == View.VISIBLE) {
                    holder.isDrawerOpen = false
                    holder.harmonyView.onClosed()
                    applyVisibility(holder)
                }
            }
        })
    }

    private fun cancelOpenWatchdog() {
        pendingOpenWatchdog?.let { mainHandler.removeCallbacks(it) }
        pendingOpenWatchdog = null
    }

    fun forceCollapseIfOpen(reason: String) {
        val collapse = Runnable {
            cancelOpenWatchdog()
            val snapshot = synchronized(holderLock) { holders.values.toList() }
            for (h in snapshot) {
                if (h.isDrawerOpen || h.harmonyView.visibility == View.VISIBLE) {
                    h.isDrawerOpen = false
                    h.harmonyView.onClosed()
                    applyVisibility(h)
                    XposedBridge.log("$TAG forceCollapseIfOpen($reason)")
                }
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) collapse.run() else mainHandler.post(collapse)
    }

    private fun hookLauncherController(ctrlCls: Class<*>) {
        // 1) 抽屉即将打开：热同步开关、切换原生/鸿蒙显隐、重置入场状态
        XposedBridge.hookAllMethods(ctrlCls, "prepareShow\$1", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                val ui = getUiFromController(param.thisObject) ?: return
                val holder = findHolder(ui) ?: return
                holder.isDrawerOpen = true
                refreshAndApplyState(holder, isOpening = true)
                cancelOpenWatchdog()
                val wd = Runnable {
                    pendingOpenWatchdog = null
                    if (holder.isDrawerOpen && holder.harmonyView.currentEntryProgress() < 0.15f) {
                        forceCollapseIfOpen("prepareShow-timeout")
                    }
                }
                pendingOpenWatchdog = wd
                mainHandler.postDelayed(wd, 1500L)
            }
        })

        // 2) 上滑跟手进度 [0..1]：驱动蜂窝星簇绽放动画
        XposedBridge.hookAllMethods(ctrlCls, "onTrayPartiallyOpen", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!isHarmonyActive()) return
                val progress = param.args.firstOrNull() as? Float ?: return
                val ui = getUiFromController(param.thisObject) ?: return
                val holder = findHolder(ui) ?: return
                if (progress <= 0.005f) {
                    cancelOpenWatchdog()
                    if (holder.isDrawerOpen || holder.harmonyView.visibility == View.VISIBLE) {
                        holder.isDrawerOpen = false
                        holder.harmonyView.onClosed()
                        applyVisibility(holder)
                    }
                    return
                }
                if (progress >= 0.15f) {
                    cancelOpenWatchdog()
                }
                if (progress > 0.02f) {
                    holder.isDrawerOpen = true
                    if (holder.harmonyView.visibility != View.VISIBLE) {
                        applyVisibility(holder)
                    }
                }
                holder.harmonyView.setEntryProgress(progress)
            }
        })

        // 3) 完全展开：拉满进度并夺取焦点接收表圈旋转事件
        XposedBridge.hookAllMethods(ctrlCls, "onTrayFullyOpen", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!isHarmonyActive()) return
                cancelOpenWatchdog()
                val ui = getUiFromController(param.thisObject) ?: return
                val holder = findHolder(ui) ?: return
                holder.isDrawerOpen = true
                if (holder.harmonyView.visibility != View.VISIBLE) {
                    applyVisibility(holder)
                }
                holder.harmonyView.onOpened()
            }
        })

        // 4) 完全收起：停止所有惯性/动画并隐藏视图释放焦点与触摸拦截，绝不阻塞表盘/通知左滑
        XposedBridge.hookAllMethods(ctrlCls, "onTrayFullyRetracted", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                cancelOpenWatchdog()
                val ui = getUiFromController(param.thisObject) ?: return
                val holder = findHolder(ui) ?: return
                holder.isDrawerOpen = false
                holder.harmonyView.onClosed()
                applyVisibility(holder)
            }
        })
    }

    private fun hookMainUi(mainUiCls: Class<*>) {
        // AppsMainUiImpl.show() 会把焦点抢给隐藏的 RecyclerView，紧随其后把焦点还给 HarmonyLauncherView
        XposedBridge.hookAllMethods(mainUiCls, "show", object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!isHarmonyActive()) return
                val ui = try {
                    XposedHelpers.getObjectField(param.thisObject, "callback")
                } catch (_: Throwable) {
                    null
                } ?: return
                val holder = findHolder(ui) ?: return
                if (holder.isDrawerOpen && holder.harmonyView.visibility == View.VISIBLE) {
                    holder.harmonyView.post {
                        if (holder.isDrawerOpen && holder.harmonyView.visibility == View.VISIBLE) {
                            holder.harmonyView.requestFocus()
                        }
                    }
                }
            }
        })

        // 兜底拦截表圈旋转事件（即使焦点暂时未落到 HarmonyLauncherView 也保证 100% 响应缩放/滚动）
        XposedBridge.hookAllMethods(mainUiCls, "onGenericMotion", object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!isHarmonyActive()) return
                val event = param.args.getOrNull(1) as? MotionEvent ?: return
                if (event.action != MotionEvent.ACTION_SCROLL ||
                    !event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                ) {
                    return
                }
                val ui = try {
                    XposedHelpers.getObjectField(param.thisObject, "callback")
                } catch (_: Throwable) {
                    null
                } ?: return
                val holder = findHolder(ui) ?: return
                if (holder.harmonyView.visibility == View.VISIBLE) {
                    val delta = event.getAxisValue(MotionEvent.AXIS_SCROLL)
                    if (holder.harmonyView.onRotaryScroll(delta)) {
                        param.result = true
                    }
                }
            }
        })
    }

    private fun attachToLauncherUi(ui: Any) {
        val rootView = XposedHelpers.getObjectField(ui, "launcherRootView") as? ViewGroup ?: return
        val mainUi = try {
            XposedHelpers.getObjectField(ui, "mainUi")
        } catch (_: Throwable) {
            null
        }
        val nativeLayout = try {
            mainUi?.let { XposedHelpers.getObjectField(it, "parent") as? View }
        } catch (_: Throwable) {
            null
        }
        val ctx = (try {
            XposedHelpers.getObjectField(ui, "context") as? Context
        } catch (_: Throwable) {
            null
        }) ?: rootView.context

        ensureSyncReceiver(ctx)

        // 移除旧视图防止重复挂载
        val existing = rootView.findViewWithTag<View>(VIEW_TAG)
        if (existing != null) {
            rootView.removeView(existing)
        }

        OrbitIconPack.setActivePackId(currentActivePackId())
        OrbitIconPack.setAutoAdaptIcons(currentAutoAdaptIcons())
        OrbitIconPack.setCustomIconOverrides(currentCustomIconsMap())

        val harmonyView = HarmonyLauncherView(ctx).apply {
            tag = VIEW_TAG
            elevation = 16f
            setActivePackId(currentActivePackId())
            setLayoutMode(currentLayoutMode())
            setShowLabels(currentShowLabels())
            setCustomBgColor(currentBgColor())
            setBlurEnabled(currentBlurEnabled())
            setRadialBottomSwipeListEnabled(currentRadialBottomSwipeList())
            setAutoCompactEnabled(currentAutoCompact())
            setRotaryHaptic(currentRotaryHaptic())
            setTopAppPackages(currentTopAppsList())
            setHiddenAppPackages(currentHiddenAppsSet())
        }

        val lp = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        rootView.addView(harmonyView, lp)
        applyConstraintParentFill(harmonyView)

        val holder = UiHolder(
            uiRef = WeakReference(ui),
            rootView = rootView,
            nativeLayout = nativeLayout,
            harmonyView = harmonyView,
            context = ctx,
            isDrawerOpen = false
        )

        harmonyView.onLaunchApp = { entry, bounds -> launchApp(holder, entry, bounds) }
        harmonyView.onCloseRequested = { closeNativeTray(holder) }
        harmonyView.onOrderChanged = { pkgs ->
            val arr = org.json.JSONArray()
            for (p in pkgs) arr.put(p)
            val b = android.os.Bundle().apply {
                putString(KeyMap.EXTRA_LAUNCHER_TOP_APPS, arr.toString())
            }
            liveTopAppsJson = arr.toString()
            persistLauncherPrefAsync(holder.context, b)
        }
        harmonyView.onCustomizeIcon = { entry ->
            val pkg = entry.packageName
            if (!pkg.isNullOrBlank()) {
                closeNativeTray(holder)
                openWatchTweaksSettings(holder.context, "icon_picker", pkg)
            }
        }
        harmonyView.onDeleteOrHideApp = { entry ->
            val pkg = entry.packageName
            if (!pkg.isNullOrBlank()) {
                handleDeleteOrHideApp(holder, pkg)
            }
        }
        harmonyView.onRestoreAppToDesktop = { entry ->
            val pkg = entry.packageName
            if (!pkg.isNullOrBlank()) {
                val nextHidden = currentHiddenAppsSet().toMutableSet()
                nextHidden.remove(pkg)
                val arr = org.json.JSONArray()
                nextHidden.forEach { arr.put(it) }
                liveHiddenAppsJson = arr.toString()
                holder.harmonyView.setHiddenAppPackages(nextHidden)
                persistLauncherPrefAsync(holder.context, android.os.Bundle().apply { putString("unhide_app_pkg", pkg) })
                mainHandler.post {
                    android.widget.Toast.makeText(holder.context, "已添加到桌面：${entry.label}", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }

        synchronized(holderLock) {
            holders[ui] = holder
            latestHolder = holder
        }

        OrbitIconPack.preloadAsync(ctx, moduleApkPathRef) {
            harmonyView.post { harmonyView.invalidateIcons() }
        }
        pullLauncherConfigFromProviderAsync(ctx)

        syncApps(holder)
        applyVisibility(holder)
        XposedBridge.log("$TAG attached HarmonyLauncherView (active=${isHarmonyActive()}, layout=${currentLayoutMode().code}, pack=${currentActivePackId()})")
    }

    /** 若父容器为 SysUI 内置 ConstraintLayout，反射补齐四边 PARENT_ID=0 约束确保严丝合缝铺满 480×480 */
    private fun applyConstraintParentFill(view: View) {
        val lp = view.layoutParams ?: return
        val clsName = lp.javaClass.name
        if (!clsName.contains("ConstraintLayout")) return
        try {
            XposedHelpers.setIntField(lp, "topToTop", 0)
            XposedHelpers.setIntField(lp, "bottomToBottom", 0)
            XposedHelpers.setIntField(lp, "startToStart", 0)
            XposedHelpers.setIntField(lp, "endToEnd", 0)
            view.layoutParams = lp
        } catch (_: Throwable) {
        }
    }

    private fun refreshAndApplyState(holder: UiHolder, isOpening: Boolean) {
        if (!sessionNativeOverride) {
            val diskTs = KeyMap.getLauncherUpdatedAtHook()
            if (diskTs > liveLauncherTs || liveLauncherTs < 0L) {
                liveHarmonyEnabled = null
                liveActivePackId = null
                liveLayoutMode = null
                liveShowLabels = null
                liveBgColor = null
                liveAutoAdaptIcons = null
                liveBlurEnabled = null
                liveRadialBottomSwipeList = null
                liveRemoveUninstall = null
                liveAutoCompact = null
                liveRotaryHaptic = null
                liveCustomIconsJson = null
                liveTopAppsJson = null
                liveHiddenAppsJson = null
            }
        }
        val pack = currentActivePackId()
        val packChanged = OrbitIconPack.setActivePackId(pack)
        val adaptChanged = OrbitIconPack.setAutoAdaptIcons(currentAutoAdaptIcons())
        val ovChanged = OrbitIconPack.setCustomIconOverrides(currentCustomIconsMap())
        holder.harmonyView.setActivePackId(pack)
        holder.harmonyView.setLayoutMode(currentLayoutMode())
        holder.harmonyView.setShowLabels(currentShowLabels())
        holder.harmonyView.setCustomBgColor(currentBgColor())
        holder.harmonyView.setBlurEnabled(currentBlurEnabled())
        holder.harmonyView.setRadialBottomSwipeListEnabled(currentRadialBottomSwipeList())
        holder.harmonyView.setAutoCompactEnabled(currentAutoCompact())
        holder.harmonyView.setRotaryHaptic(currentRotaryHaptic())
        holder.harmonyView.setTopAppPackages(currentTopAppsList())
        holder.harmonyView.setHiddenAppPackages(currentHiddenAppsSet())
        if (packChanged || adaptChanged || ovChanged) {
            holder.harmonyView.invalidateIcons()
        }
        applyVisibility(holder)
        if (isHarmonyActive()) {
            val missingBundled = WatchThemeIcons.isBundledRealPack(pack) &&
                !OrbitIconPack.ensurePackAssetsLoaded(holder.context, pack, moduleApkPathRef)
            if (!OrbitIconPack.isReady() || missingBundled || pack.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
                OrbitIconPack.preloadAsync(holder.context, moduleApkPathRef) {
                    OrbitIconPack.ensurePackAssetsLoaded(holder.context, pack, moduleApkPathRef)
                    holder.harmonyView.post { holder.harmonyView.invalidateIcons() }
                }
            }
            // 性能优化：抽屉已载入应用时不再每次上滑同步反射全量重建列表，由 notifyItemsChanged 增量驱动
            if (!holder.harmonyView.hasApps()) {
                syncApps(holder)
            }
            if (isOpening) {
                holder.harmonyView.onPrepareShow()
            }
        }
    }

    private fun applyVisibility(holder: UiHolder) {
        val enabled = isHarmonyActive()
        val showHarmony = enabled && holder.isDrawerOpen
        holder.harmonyView.visibility = if (showHarmony) View.VISIBLE else View.GONE
        holder.harmonyView.isClickable = showHarmony
        holder.harmonyView.isFocusable = showHarmony
        holder.harmonyView.isFocusableInTouchMode = showHarmony
        holder.nativeLayout?.visibility = if (enabled) View.GONE else View.VISIBLE
        if (showHarmony) {
            holder.harmonyView.bringToFront()
            applyBackdropBlur(holder, currentBlurEnabled())
        } else {
            applyBackdropBlur(holder, false)
        }
    }

    /**
     * 保持三星原生 GPU 实时毛玻璃层可见；若宿主 Window 支持 Android 12+ 窗口背景模糊（SDK 31+），
     * 同步开启 `blurBehindRadius` 确保无论表盘层状态如何均呈现通透真模糊。
     */
    private fun applyBackdropBlur(holder: UiHolder, enableBlur: Boolean) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            val root = holder.rootView
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i) ?: continue
                if (child === holder.harmonyView || child === holder.nativeLayout) continue
                val name = child.javaClass.simpleName.lowercase()
                if (name.contains("blur") || name.contains("bg") || name.contains("background") || name.contains("scrim")) {
                    child.visibility = if (enableBlur) View.VISIBLE else View.GONE
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun syncApps(holder: UiHolder) {
        val ui = holder.uiRef.get() ?: return
        val entries = ArrayList<HarmonyLauncherView.AppEntry>()
        try {
            val provider = XposedHelpers.getObjectField(ui, "appsIconDataProvider")
            val rawList = provider?.let {
                XposedHelpers.callMethod(it, "getAllLauncherIconDataList") as? List<*>
            }
            if (rawList != null) {
                for (obj in rawList) {
                    if (obj == null) continue
                    val isFolder = try {
                        XposedHelpers.getBooleanField(obj, "isFolder")
                    } catch (_: Throwable) {
                        false
                    }
                    if (isFolder) continue
                    val comp = try {
                        XposedHelpers.getObjectField(obj, "componentName") as? ComponentName
                    } catch (_: Throwable) {
                        null
                    } ?: continue
                    val id = try {
                        XposedHelpers.getObjectField(obj, "id") as? String
                    } catch (_: Throwable) {
                        null
                    } ?: comp.flattenToShortString()
                    val label = try {
                        (XposedHelpers.getObjectField(obj, "label") as? String).orEmpty()
                    } catch (_: Throwable) {
                        ""
                    }.ifBlank {
                        if (comp.packageName == RECENT_APP_PKG) "最近应用"
                        else comp.packageName.substringAfterLast('.')
                    }
                    val drawable = try {
                        XposedHelpers.getObjectField(obj, "iconDrawable") as? Drawable
                    } catch (_: Throwable) {
                        null
                    }
                    entries.add(HarmonyLauncherView.AppEntry(id, comp, label, drawable))
                }
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG syncApps via provider failed: $t")
        }

        // 若早期构造阶段三星数据管理器尚未异步回填，使用系统 LauncherApps 兜底
        if (entries.isEmpty()) {
            try {
                val la = holder.context.getSystemService(LauncherApps::class.java)
                val infos = la?.getActivityList(null, Process.myUserHandle()).orEmpty()
                for (info in infos) {
                    val comp = info.componentName
                    val label = info.label?.toString().orEmpty().ifBlank {
                        if (comp.packageName == RECENT_APP_PKG) "最近应用"
                        else comp.packageName.substringAfterLast('.')
                    }
                    val icon = try {
                        info.getIcon(holder.context.resources.displayMetrics.densityDpi)
                    } catch (_: Throwable) {
                        null
                    }
                    entries.add(HarmonyLauncherView.AppEntry(comp.flattenToShortString(), comp, label, icon))
                }
            } catch (t: Throwable) {
                XposedBridge.log("$TAG syncApps fallback LauncherApps failed: $t")
            }
        }

        // 确保「最近应用 (com.samsung.android.apps.wearable.recent)」排在应用列表前部，绝不孤零零落单到最后一页
        val existingRecentIdx = entries.indexOfFirst { it.packageName == RECENT_APP_PKG }
        if (existingRecentIdx > 0) {
            val rec = entries.removeAt(existingRecentIdx)
            entries.add(0, rec)
        } else if (existingRecentIdx < 0) {
            try {
                val pm = holder.context.packageManager
                val launch = pm.getLaunchIntentForPackage(RECENT_APP_PKG)
                val comp = launch?.component
                if (comp != null) {
                    val appInfo = pm.getApplicationInfo(RECENT_APP_PKG, 0)
                    val lbl = runCatching { pm.getApplicationLabel(appInfo)?.toString()?.trim() }
                        .getOrNull().orEmpty().ifBlank { "最近应用" }
                    val icon = runCatching { pm.getApplicationIcon(RECENT_APP_PKG) }.getOrNull()
                    entries.add(0, HarmonyLauncherView.AppEntry(comp.flattenToShortString(), comp, lbl, icon))
                }
            } catch (_: Throwable) {
            }
        }

        if (entries.isNotEmpty()) {
            holder.harmonyView.post { holder.harmonyView.setApps(entries) }
        }
    }

    private fun launchApp(holder: UiHolder, entry: HarmonyLauncherView.AppEntry, bounds: Rect) {
        val comp = entry.componentName ?: return
        try {
            val la = holder.context.getSystemService(LauncherApps::class.java)
            if (la != null) {
                val opts = ActivityOptions.makeScaleUpAnimation(
                    holder.harmonyView,
                    bounds.left.coerceAtLeast(0),
                    bounds.top.coerceAtLeast(0),
                    bounds.width().coerceAtLeast(24),
                    bounds.height().coerceAtLeast(24)
                )
                la.startMainActivity(comp, Process.myUserHandle(), bounds, opts.toBundle())
                return
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG LauncherApps.startMainActivity failed for $comp: $t")
        }

        try {
            val intent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                component = comp
            }
            holder.context.startActivity(intent)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG fallback startActivity failed for $comp: $t")
        }
    }

    private fun handleDeleteOrHideApp(holder: UiHolder, pkg: String) {
        val ctx = holder.context
        if (pkg == RECENT_APP_PKG) {
            mainHandler.post {
                android.widget.Toast.makeText(ctx, "最近应用程序不可移除", android.widget.Toast.LENGTH_SHORT).show()
            }
            return
        }
        val isSystemApp = runCatching {
            val ai = ctx.packageManager.getApplicationInfo(pkg, 0)
            (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
        }.getOrDefault(false)

        if (currentRemoveUninstallEnabled() && !isSystemApp && pkg != KeyMap.MODULE_PKG) {
            // 用户开启「移除应用时直接卸载」后拉起系统卸载确认页
            val launched = runCatching {
                val intent = Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:$pkg")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                closeNativeTray(holder)
                ctx.startActivity(intent)
                true
            }.getOrDefault(false)
            if (launched) return
        }

        // 系统应用或不可卸载应用：立即从自定义桌面隐藏并持久化
        val nextHidden = currentHiddenAppsSet().toMutableSet()
        nextHidden.add(pkg)
        val arr = org.json.JSONArray()
        nextHidden.forEach { arr.put(it) }
        liveHiddenAppsJson = arr.toString()
        holder.harmonyView.setHiddenAppPackages(nextHidden)
        val b = android.os.Bundle().apply { putString("hide_app_pkg", pkg) }
        persistLauncherPrefAsync(ctx, b)
    }

    private fun closeNativeTray(holder: UiHolder) {
        val ui = holder.uiRef.get() ?: return
        try {
            XposedHelpers.callMethod(ui, "closeLauncher")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG closeLauncher failed: $t")
        }
    }

    private fun openWatchTweaksSettings(ctx: Context, startRoute: String?, targetPkg: String?) {
        try {
            val intent = Intent().apply {
                component = ComponentName(KeyMap.MODULE_PKG, "dev.watchtweaks.SettingsActivity")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (!startRoute.isNullOrBlank()) putExtra("start_route", startRoute)
                if (!targetPkg.isNullOrBlank()) putExtra("target_pkg", targetPkg)
            }
            ctx.startActivity(intent)
        } catch (t: Throwable) {
            XposedBridge.log("$TAG openWatchTweaksSettings failed: $t")
        }
    }

    private fun persistLauncherPrefAsync(ctx: Context, extras: android.os.Bundle) {
        val appCtx = ctx.applicationContext ?: ctx
        bgExecutor.execute {
            try {
                val res = appCtx.contentResolver.call(
                    dev.watchtweaks.WatchTweaksConfigProvider.CONTENT_URI,
                    dev.watchtweaks.WatchTweaksConfigProvider.METHOD_UPDATE_LAUNCHER_PREF,
                    null,
                    extras
                )
                if (res != null) applyLauncherBundle(res)
            } catch (_: Throwable) {
            }
        }
    }

    private fun pullLauncherConfigFromProviderAsync(ctx: Context) {
        val appCtx = ctx.applicationContext ?: ctx
        bgExecutor.execute {
            try {
                val res = appCtx.contentResolver.call(
                    dev.watchtweaks.WatchTweaksConfigProvider.CONTENT_URI,
                    dev.watchtweaks.WatchTweaksConfigProvider.METHOD_GET_LAUNCHER_CONFIG,
                    null,
                    null
                )
                if (res != null) applyLauncherBundle(res)
            } catch (_: Throwable) {
            }
        }
    }

    private fun applyLauncherBundle(b: android.os.Bundle) {
        val ts = b.getLong(KeyMap.EXTRA_LAUNCHER_UPDATED_AT, System.currentTimeMillis())
        if (ts < liveLauncherTs) return
        liveLauncherTs = ts
        liveHarmonyEnabled = b.getBoolean(KeyMap.EXTRA_HARMONY_LAUNCHER, true)
        val pack = b.getString(KeyMap.EXTRA_ACTIVE_ICON_PACK)?.takeIf { it.isNotBlank() }
            ?: if (b.getBoolean(KeyMap.EXTRA_HARMONY_ICON_PACK, true)) WatchThemeIcons.PACK_ORBIT else WatchThemeIcons.PACK_NATIVE
        liveActivePackId = pack
        liveLayoutMode = KeyMap.LauncherLayout.fromCode(b.getString(KeyMap.EXTRA_LAUNCHER_LAYOUT))
        liveShowLabels = b.getBoolean(KeyMap.EXTRA_LAUNCHER_SHOW_LABELS, false)
        liveBgColor = b.getInt(KeyMap.EXTRA_LAUNCHER_BG_COLOR, 0)
        liveAutoAdaptIcons = b.getBoolean(KeyMap.EXTRA_AUTO_ADAPT_ICONS, true)
        liveBlurEnabled = b.getBoolean(KeyMap.EXTRA_LAUNCHER_BLUR, true)
        liveRadialBottomSwipeList = b.getBoolean(KeyMap.EXTRA_RADIAL_BOTTOM_SWIPE_LIST, false)
        liveRemoveUninstall = b.getBoolean(KeyMap.EXTRA_LAUNCHER_REMOVE_UNINSTALL, false)
        liveAutoCompact = b.getBoolean(KeyMap.EXTRA_LAUNCHER_AUTO_COMPACT, true)
        liveRotaryHaptic = KeyMap.RotaryHaptic.fromCode(b.getString(KeyMap.EXTRA_ROTARY_HAPTIC))
        liveCustomIconsJson = b.getString(KeyMap.EXTRA_CUSTOM_ICONS_JSON) ?: "{}"
        liveTopAppsJson = b.getString(KeyMap.EXTRA_LAUNCHER_TOP_APPS) ?: "[]"
        liveHiddenAppsJson = b.getString(KeyMap.EXTRA_LAUNCHER_HIDDEN_APPS) ?: "[]"
        OrbitIconPack.setActivePackId(pack)
        OrbitIconPack.setAutoAdaptIcons(liveAutoAdaptIcons ?: true)
        OrbitIconPack.setCustomIconOverrides(KeyMap.parseCustomIconsJson(liveCustomIconsJson))
        mainHandler.post {
            latestHolder?.let { h ->
                if (pack.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
                    OrbitIconPack.preloadAsync(h.context, moduleApkPathRef) {
                        h.harmonyView.post { h.harmonyView.invalidateIcons() }
                    }
                }
                h.harmonyView.setActivePackId(pack)
                h.harmonyView.setLayoutMode(currentLayoutMode())
                h.harmonyView.setShowLabels(currentShowLabels())
                h.harmonyView.setCustomBgColor(currentBgColor())
                h.harmonyView.setBlurEnabled(currentBlurEnabled())
                h.harmonyView.setRadialBottomSwipeListEnabled(currentRadialBottomSwipeList())
                h.harmonyView.setAutoCompactEnabled(currentAutoCompact())
                h.harmonyView.setRotaryHaptic(currentRotaryHaptic())
                h.harmonyView.setTopAppPackages(currentTopAppsList())
                h.harmonyView.setHiddenAppPackages(currentHiddenAppsSet())
                h.harmonyView.invalidateIcons()
                applyVisibility(h)
            }
        }
    }

    private fun ensureSyncReceiver(ctx: Context) {
        if (!syncRegistered.compareAndSet(false, true)) return
        val appCtx = ctx.applicationContext ?: ctx
        val filter = IntentFilter(KeyMap.ACTION_LAUNCHER_SYNC).apply {
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_OFF) {
                    forceCollapseIfOpen("SCREEN_OFF")
                    return
                }
                if (intent.action != KeyMap.ACTION_LAUNCHER_SYNC) return
                sessionNativeOverride = false
                val ts = intent.getLongExtra(KeyMap.EXTRA_LAUNCHER_UPDATED_AT, System.currentTimeMillis())
                if (ts >= liveLauncherTs) liveLauncherTs = ts
                if (intent.hasExtra(KeyMap.EXTRA_HARMONY_LAUNCHER)) {
                    liveHarmonyEnabled = intent.getBooleanExtra(KeyMap.EXTRA_HARMONY_LAUNCHER, true)
                }
                if (intent.hasExtra(KeyMap.EXTRA_ACTIVE_ICON_PACK)) {
                    val p = intent.getStringExtra(KeyMap.EXTRA_ACTIVE_ICON_PACK)
                    if (!p.isNullOrBlank()) {
                        liveActivePackId = p
                        if (p.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
                            OrbitIconPack.invalidateCustomPackCache(p.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX))
                        }
                        OrbitIconPack.setActivePackId(p)
                    }
                } else if (intent.hasExtra(KeyMap.EXTRA_HARMONY_ICON_PACK)) {
                    val on = intent.getBooleanExtra(KeyMap.EXTRA_HARMONY_ICON_PACK, true)
                    val p = if (on) WatchThemeIcons.PACK_ORBIT else WatchThemeIcons.PACK_NATIVE
                    liveActivePackId = p
                    OrbitIconPack.setActivePackId(p)
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_LAYOUT)) {
                    liveLayoutMode = KeyMap.LauncherLayout.fromCode(intent.getStringExtra(KeyMap.EXTRA_LAUNCHER_LAYOUT))
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_SHOW_LABELS)) {
                    liveShowLabels = intent.getBooleanExtra(KeyMap.EXTRA_LAUNCHER_SHOW_LABELS, false)
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_BG_COLOR)) {
                    liveBgColor = intent.getIntExtra(KeyMap.EXTRA_LAUNCHER_BG_COLOR, 0)
                }
                if (intent.hasExtra(KeyMap.EXTRA_AUTO_ADAPT_ICONS)) {
                    val v = intent.getBooleanExtra(KeyMap.EXTRA_AUTO_ADAPT_ICONS, true)
                    liveAutoAdaptIcons = v
                    OrbitIconPack.setAutoAdaptIcons(v)
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_BLUR)) {
                    liveBlurEnabled = intent.getBooleanExtra(KeyMap.EXTRA_LAUNCHER_BLUR, true)
                }
                if (intent.hasExtra(KeyMap.EXTRA_RADIAL_BOTTOM_SWIPE_LIST)) {
                    liveRadialBottomSwipeList = intent.getBooleanExtra(KeyMap.EXTRA_RADIAL_BOTTOM_SWIPE_LIST, false)
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_REMOVE_UNINSTALL)) {
                    liveRemoveUninstall = intent.getBooleanExtra(KeyMap.EXTRA_LAUNCHER_REMOVE_UNINSTALL, false)
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_AUTO_COMPACT)) {
                    liveAutoCompact = intent.getBooleanExtra(KeyMap.EXTRA_LAUNCHER_AUTO_COMPACT, true)
                }
                if (intent.hasExtra(KeyMap.EXTRA_ROTARY_HAPTIC)) {
                    liveRotaryHaptic = KeyMap.RotaryHaptic.fromCode(intent.getStringExtra(KeyMap.EXTRA_ROTARY_HAPTIC))
                }
                if (intent.hasExtra(KeyMap.EXTRA_CUSTOM_ICONS_JSON)) {
                    liveCustomIconsJson = intent.getStringExtra(KeyMap.EXTRA_CUSTOM_ICONS_JSON) ?: "{}"
                    OrbitIconPack.setCustomIconOverrides(KeyMap.parseCustomIconsJson(liveCustomIconsJson))
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_TOP_APPS)) {
                    liveTopAppsJson = intent.getStringExtra(KeyMap.EXTRA_LAUNCHER_TOP_APPS) ?: "[]"
                }
                if (intent.hasExtra(KeyMap.EXTRA_LAUNCHER_HIDDEN_APPS)) {
                    liveHiddenAppsJson = intent.getStringExtra(KeyMap.EXTRA_LAUNCHER_HIDDEN_APPS) ?: "[]"
                }
                val packNow = currentActivePackId()
                XposedBridge.log("$TAG live sync: harmony=$liveHarmonyEnabled layout=${liveLayoutMode?.code} labels=${currentShowLabels()} bg=${Integer.toHexString(currentBgColor())} blur=${currentBlurEnabled()} pack=$packNow")
                mainHandler.post {
                    latestHolder?.let { h ->
                        if (WatchThemeIcons.isBundledRealPack(packNow)) {
                            bgExecutor.execute {
                                OrbitIconPack.ensurePackAssetsLoaded(h.context, packNow, moduleApkPathRef)
                                h.harmonyView.post { h.harmonyView.invalidateIcons() }
                            }
                        }
                        if (packNow.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
                            OrbitIconPack.preloadAsync(h.context, moduleApkPathRef) {
                                h.harmonyView.post { h.harmonyView.invalidateIcons() }
                            }
                        }
                        h.harmonyView.setActivePackId(packNow)
                        h.harmonyView.setLayoutMode(currentLayoutMode())
                        h.harmonyView.setShowLabels(currentShowLabels())
                        h.harmonyView.setCustomBgColor(currentBgColor())
                        h.harmonyView.setBlurEnabled(currentBlurEnabled())
                        h.harmonyView.setRadialBottomSwipeListEnabled(currentRadialBottomSwipeList())
                        h.harmonyView.setAutoCompactEnabled(currentAutoCompact())
                        h.harmonyView.setRotaryHaptic(currentRotaryHaptic())
                        h.harmonyView.setTopAppPackages(currentTopAppsList())
                        h.harmonyView.setHiddenAppPackages(currentHiddenAppsSet())
                        h.harmonyView.invalidateIcons()
                        applyVisibility(h)
                    }
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appCtx.registerReceiver(receiver, filter)
            }
        } catch (t: Throwable) {
            syncRegistered.set(false)
            XposedBridge.log("$TAG register sync receiver failed: $t")
        }
    }

    private fun findHolder(ui: Any): UiHolder? = synchronized(holderLock) {
        holders[ui]
    }

    private fun getUiFromController(ctrl: Any?): Any? {
        if (ctrl == null) return null
        return try {
            XposedHelpers.getObjectField(ctrl, "ui")
        } catch (_: Throwable) {
            null
        }
    }
}
