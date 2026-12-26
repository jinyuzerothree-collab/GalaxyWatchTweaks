package dev.watchtweaks

import android.app.Application
import android.content.Context
import android.content.Intent
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.lang.ref.WeakReference

/**
 * 三星 Wear SysUI（com.samsung.android.wearable.sysui）五页面实时感知 Hook。
 *
 * 反编译 SysUi（L300XXS2BZF4）确认：
 * - 表盘、小组件、通知、控制中心、应用列表均宿主在同一个 SysUiActivity 内，
 *   页面切换通过 EventBus.pushSubscriberEvents 分发 UiModeChangeEvent(uiMode) 与 QuickPanelStateEvent。
 * - UiMode 枚举精准覆盖：
 *   MODE_WATCH_FACE -> FACE
 *   MODE_TILES / MODE_CAROUSEL -> TILE
 *   MODE_STREAM / SEC_MODE_NOTI / SEC_MODE_WNOTI_LIST_VIEW / MODE_NOTIFICATION_FULL_VIEW -> NOTIFY
 *   MODE_QUICK_SETTINGS -> CONTROL
 *   MODE_LAUNCHER -> LAUNCHER
 */
object SysUiPageHook {

    private const val TAG = "WatchTweaks/SysUiPage"

    val TARGET_PACKAGES = setOf(
        "com.samsung.android.wearable.sysui",
        "com.google.android.apps.wearable.systemui"
    )

    @Volatile private var appContextRef: WeakReference<Context>? = null
    @Volatile private var lastSentPage: KeyMap.Page? = null
    private val bgExec = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "WatchTweaks-SysUiPageBus").apply { isDaemon = true }
    }

    fun handle(lpparam: LoadPackageParam) {
        if (lpparam.packageName !in TARGET_PACKAGES) return
        captureAppContext(lpparam)
        hookEventBus(lpparam)
    }

    private fun captureAppContext(lpparam: LoadPackageParam) {
        try {
            val appCls = XposedHelpers.findClass("android.app.Application", lpparam.classLoader)
            XposedBridge.hookAllMethods(appCls, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Application ?: return
                    appContextRef = WeakReference(app.applicationContext ?: app)
                }
            })
        } catch (t: Throwable) {
            XposedBridge.log("$TAG captureAppContext failed: $t")
        }
    }

    private fun hookEventBus(lpparam: LoadPackageParam) {
        val busCls = XposedHelpers.findClassIfExists(
            "com.google.android.clockwork.sysui.moduleframework.eventbus.EventBus",
            lpparam.classLoader
        ) ?: return

        try {
            XposedBridge.hookAllMethods(busCls, "pushSubscriberEvents", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val event = param.args.firstOrNull() ?: return
                    val clsName = event.javaClass.name
                    when {
                        clsName.endsWith(".UiModeChangeEvent") -> {
                            val uiMode = try {
                                XposedHelpers.getObjectField(event, "uiMode")?.toString()
                            } catch (_: Throwable) {
                                null
                            } ?: return
                            val mapped = mapUiMode(uiMode) ?: return
                            if (mapped != KeyMap.Page.LAUNCHER) {
                                dev.watchtweaks.launcher.HarmonyLauncherHook.forceCollapseIfOpen("UiMode:$uiMode")
                            }
                            emitPage(mapped, uiMode)
                        }
                        clsName.endsWith(".QuickPanelStateEvent") -> {
                            val opened = try {
                                XposedHelpers.callMethod(event, "isQuickPanelOpened") as? Boolean
                            } catch (_: Throwable) {
                                null
                            } ?: return
                            if (opened) {
                                dev.watchtweaks.launcher.HarmonyLauncherHook.forceCollapseIfOpen("QuickPanel")
                                emitPage(KeyMap.Page.CONTROL, "QuickPanelOpened")
                            } else if (lastSentPage == KeyMap.Page.CONTROL) {
                                emitPage(KeyMap.Page.FACE, "QuickPanelClosed")
                            }
                        }
                    }
                }
            })
            XposedBridge.log("$TAG hooked EventBus.pushSubscriberEvents in ${lpparam.packageName}")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG hookEventBus failed: $t")
        }
    }

    private fun mapUiMode(modeName: String): KeyMap.Page? = when (modeName) {
        "MODE_WATCH_FACE", "MODE_WATCH_FACE_PICKER" -> KeyMap.Page.FACE
        "MODE_TILES", "MODE_CAROUSEL", "SEC_MODE_EDIT_TILES" -> KeyMap.Page.TILE
        "MODE_STREAM", "SEC_MODE_NOTI", "SEC_MODE_WNOTI_LIST_VIEW",
        "MODE_NOTIFICATION_FULL_VIEW", "SEC_NOTI_PANEL_BACK" -> KeyMap.Page.NOTIFY
        "MODE_QUICK_SETTINGS" -> KeyMap.Page.CONTROL
        "MODE_LAUNCHER" -> KeyMap.Page.LAUNCHER
        else -> null
    }

    private fun emitPage(page: KeyMap.Page, rawMode: String) {
        if (lastSentPage == page) return
        lastSentPage = page
        val ctx = appContextRef?.get() ?: return
        bgExec.execute {
            try {
                val intent = Intent(PageDetector.ACTION_SYSUI_PAGE).apply {
                    setPackage("android")
                    putExtra(PageDetector.EXTRA_PAGE, page.name)
                    putExtra(PageDetector.EXTRA_RAW_MODE, rawMode)
                }
                ctx.sendBroadcast(intent)
            } catch (_: Throwable) {
            }
        }
    }
}
