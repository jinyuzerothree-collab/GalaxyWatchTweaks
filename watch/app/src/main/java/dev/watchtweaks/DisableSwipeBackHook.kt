package dev.watchtweaks

import android.content.Context
import android.view.MotionEvent
import android.view.Window
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam

/**
 * 禁用应用内「左边缘右滑返回」手势（保留实体下键返回与表盘/磁贴/通知左右侧滑）。
 *
 * 三层协同覆盖：
 * 1. system_server：拦截 Android 14~16 BackNavigationController 的左边缘手势触发（不影响物理返回键与表盘）；
 * 2. SysUI：拦截 EdgeBackGestureHandler 左边缘返回识别（严格跳过表盘/通知/磁贴页）；
 * 3. 应用进程：拦截 Wear OS 传统 windowSwipeToDismiss / SwipeDismissLayout / SwipeDismissFrameLayout。
 */
object DisableSwipeBackHook {

    private const val TAG = "[WatchTweaks-NoSwipeBack]"

    private fun isBlockedNow(systemCtx: Context? = null): Boolean {
        if (!KeyMap.isDisableSwipeBackHook(systemCtx)) return false
        if (systemCtx != null) {
            // 表盘、通知页、小组件磁贴页必须保留左右侧滑体验
            val curPage = runCatching { PageDetector.currentPage(systemCtx) }.getOrNull()
            if (curPage == KeyMap.Page.FACE || curPage == KeyMap.Page.TILE || curPage == KeyMap.Page.NOTIFY) {
                return false
            }
        }
        return true
    }

    private fun extractContext(obj: Any?): Context? {
        if (obj == null) return null
        runCatching {
            (XposedHelpers.getObjectField(obj, "mContext") as? Context)?.let { return it }
        }
        runCatching {
            val wms = XposedHelpers.getObjectField(obj, "mWindowManagerService")
            if (wms != null) {
                (XposedHelpers.getObjectField(wms, "mContext") as? Context)?.let { return it }
            }
        }
        return null
    }

    fun handleSystemServer(lpparam: LoadPackageParam) {
        val cl = lpparam.classLoader
        // 1) Android 14~16 预测性手势返回控制器：仅阻断左边缘手势 (EDGE_LEFT=0 / EDGE_RIGHT=1)，放行按键返回
        val backNavCls = XposedHelpers.findClassIfExists(
            "com.android.server.wm.BackNavigationController",
            cl
        )
        if (backNavCls != null) {
            try {
                XposedBridge.hookAllMethods(backNavCls, "startBackNavigation", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val ctx = extractContext(param.thisObject)
                        if (!isBlockedNow(ctx)) return
                        // BackNavigationController.startBackNavigation(RemoteCallback, BackAnimationAdapter) 仅由手势返回触发
                        param.result = null
                    }
                })
                XposedBridge.log("$TAG BackNavigationController.startBackNavigation hooked")
            } catch (t: Throwable) {
                XposedBridge.log("$TAG BackNavigationController hook failed: $t")
            }
        }
    }

    fun handleSysUi(lpparam: LoadPackageParam) {
        val cl = lpparam.classLoader
        // SysUI 侧边缘手势返回处理器（若三星 Wear SysUI 启用了标准 NavigationBar EdgeBackGestureHandler）
        val edgeCandidates = listOf(
            "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler",
            "com.samsung.android.systemui.navigationbar.gestural.EdgeBackGestureHandler"
        )
        for (clsName in edgeCandidates) {
            val cls = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
            try {
                XposedBridge.hookAllMethods(cls, "isWithinInsets", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isBlockedNow(extractContext(param.thisObject))) param.result = false
                    }
                })
                XposedBridge.hookAllMethods(cls, "isWithinTouchRegion", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (isBlockedNow(extractContext(param.thisObject))) param.result = false
                    }
                })
                XposedBridge.log("$TAG hooked SysUI $clsName")
            } catch (t: Throwable) {
                XposedBridge.log("$TAG hook $clsName failed: $t")
            }
        }
        // 同时兼容 SysUI 内嵌子页面（设置弹层/卡片详情等）的 SwipeDismissLayout
        hookSwipeDismissViews(cl, isSysUi = true)
    }

    fun handleAppProcess(lpparam: LoadPackageParam) {
        val cl = lpparam.classLoader
        hookSwipeDismissViews(cl, isSysUi = false)
    }

    private fun hookSwipeDismissViews(cl: ClassLoader, isSysUi: Boolean) {
        // 1) 系统级 com.android.internal.widget.SwipeDismissLayout（Wear OS windowSwipeToDismiss 底层实现）
        val swipeClasses = listOf(
            "com.android.internal.widget.SwipeDismissLayout",
            "androidx.wear.widget.SwipeDismissFrameLayout",
            "android.support.wearable.view.SwipeDismissFrameLayout"
        )
        for (clsName in swipeClasses) {
            val cls = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
            try {
                XposedBridge.hookAllMethods(cls, "onInterceptTouchEvent", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!KeyMap.isDisableSwipeBackHook()) return
                        val viewCtx = (param.thisObject as? android.view.View)?.context
                        if (isSysUi && !isBlockedNow(viewCtx)) return
                        val ev = param.args.firstOrNull() as? MotionEvent ?: return
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE) {
                            param.result = false
                        }
                    }
                })
                XposedBridge.hookAllMethods(cls, "isSwipeable", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!KeyMap.isDisableSwipeBackHook()) return
                        val viewCtx = (param.thisObject as? android.view.View)?.context
                        if (isSysUi && !isBlockedNow(viewCtx)) return
                        param.result = false
                    }
                })
            } catch (_: Throwable) {
            }
        }

        // 2) PhoneWindow.setWindowSwipeToDismiss（部分 Wear App 在 Activity.onCreate 动态开启）
        if (!isSysUi) {
            val phoneWinCls = XposedHelpers.findClassIfExists("com.android.internal.policy.PhoneWindow", cl)
            if (phoneWinCls != null) {
                try {
                    XposedBridge.hookAllMethods(phoneWinCls, "installDecor", object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!KeyMap.isDisableSwipeBackHook()) return
                            val win = param.thisObject as? Window ?: return
                            val decor = win.peekDecorView() ?: return
                            runCatching {
                                val setSwipe = decor.javaClass.getMethod("setSwipeable", Boolean::class.javaPrimitiveType)
                                setSwipe.invoke(decor, false)
                            }
                        }
                    })
                } catch (_: Throwable) {
                }
            }
        }
    }
}
