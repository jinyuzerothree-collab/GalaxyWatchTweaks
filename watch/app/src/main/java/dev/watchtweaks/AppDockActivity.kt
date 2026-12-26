package dev.watchtweaks

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import dev.watchtweaks.launcher.HarmonyQuickBarView
import dev.watchtweaks.launcher.OrbitIconPack

/**
 * 华为鸿蒙原版「右下豆荚弧形快捷栏（Pea Pod QuickBar）」纯原生轻量化宿主。
 * - 纯净无遮罩浮层，启动耗时 < 15ms；
 * - 完整协同 system_server：上报侧边栏显隐状态，并响应用户指定的「收回按键」平滑 GPU 退场。
 */
class AppDockActivity : Activity() {

    private var quickBarView: HarmonyQuickBarView? = null
    private var dismissReceiverRegistered = false

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                KeyMap.ACTION_SIDEBAR_DISMISS -> {
                    quickBarView?.dismissWithAnimation() ?: finishNoAnim()
                }
                KeyMap.ACTION_SIDEBAR_GESTURE_CMD -> {
                    val cmd = intent.getStringExtra(KeyMap.EXTRA_GESTURE_CMD).orEmpty()
                    if (cmd.isNotBlank()) {
                        quickBarView?.performUniversalGestureCommand(cmd)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0f)
        }

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val view = HarmonyQuickBarView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            onItemClick = { item -> handleQuickBarItemClick(item) }
            onOpenEditor = {
                startActivity(Intent(this@AppDockActivity, AppPickerActivity::class.java))
            }
            onDismissed = { finishNoAnim() }
        }
        quickBarView = view
        root.addView(view)
        setContentView(root)

        registerDismissReceiver()
        reloadQuickBarItems()
        if (!OrbitIconPack.isReady()) {
            OrbitIconPack.preloadAsync(this, null) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        quickBarView?.refreshIcons()
                    }
                }
            }
        }
        view.playEnterAnimation()
        view.requestFocus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        quickBarView?.dismissWithAnimation()
    }

    override fun onResume() {
        super.onResume()
        notifySidebarState(true)
        reloadQuickBarItems()
        quickBarView?.onHostResumed()
        quickBarView?.requestFocus()
    }

    override fun onPause() {
        notifySidebarState(false)
        quickBarView?.onHostPaused()
        super.onPause()
    }

    override fun onDestroy() {
        notifySidebarState(false)
        if (dismissReceiverRegistered) {
            runCatching { unregisterReceiver(dismissReceiver) }
            dismissReceiverRegistered = false
        }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        quickBarView?.dismissWithAnimation() ?: finishNoAnim()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val dismissKey = KeyMap.getSidebarDismissKeyApp(this)
        val isBottom = keyCode == KeyEvent.KEYCODE_BACK || keyCode == 264
        val isTop = keyCode == KeyEvent.KEYCODE_POWER || keyCode == KeyEvent.KEYCODE_HOME
        val shouldDismiss = when (dismissKey) {
            KeyMap.SidebarDismissKey.BOTTOM -> isBottom
            KeyMap.SidebarDismissKey.TOP -> isTop || isBottom
            KeyMap.SidebarDismissKey.SAME -> isBottom || isTop
        }
        if (shouldDismiss) {
            quickBarView?.dismissWithAnimation() ?: finishNoAnim()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun registerDismissReceiver() {
        if (dismissReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(KeyMap.ACTION_SIDEBAR_DISMISS)
            addAction(KeyMap.ACTION_SIDEBAR_GESTURE_CMD)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(dismissReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(dismissReceiver, filter)
            }
            dismissReceiverRegistered = true
        }
    }

    private fun notifySidebarState(open: Boolean) {
        val intent = Intent(KeyMap.ACTION_SIDEBAR_STATE).apply {
            setPackage("android")
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra("open", open)
        }
        runCatching { sendBroadcast(intent) }
    }

    private fun reloadQuickBarItems() {
        val packId = KeyMap.getActiveIconPackApp(this)
        OrbitIconPack.setActivePackId(packId)
        OrbitIconPack.setCustomIconOverrides(KeyMap.getCustomIconsMapApp(this))
        // 未启用自定义桌面时，豌豆荚始终回退使用应用原版原生图标！
        val customLauncherEnabled = KeyMap.isFeatureEnabledApp(this, KeyMap.KEY_HARMONY_LAUNCHER, true)
        val usePack = customLauncherEnabled && packId != dev.watchtweaks.launcher.WatchThemeIcons.PACK_NATIVE
        quickBarView?.setItems(buildQuickBarItems(), usePack)
    }

    private fun buildQuickBarItems(): List<HarmonyQuickBarView.QuickBarItem> {
        val pinnedItems = Apps.getPinnedItems(this)
        val out = ArrayList<HarmonyQuickBarView.QuickBarItem>()
        val addedKeys = HashSet<String>()

        if (pinnedItems.isNotEmpty()) {
            for (pin in pinnedItems) {
                if (pin.isActivity) {
                    val key = "act:${pin.packageName}/${pin.activityClassName}"
                    if (addedKeys.add(key)) {
                        out.add(
                            HarmonyQuickBarView.QuickBarItem(
                                id = key,
                                label = pin.label,
                                packageName = pin.packageName,
                                activityClassName = pin.activityClassName
                            )
                        )
                    }
                } else if (Apps.isInstalled(this, pin.packageName) && addedKeys.add("app:${pin.packageName}")) {
                    out.add(
                        HarmonyQuickBarView.QuickBarItem(
                            id = "app:${pin.packageName}",
                            label = pin.label,
                            packageName = pin.packageName
                        )
                    )
                }
            }
            if (out.size >= 3) return out
        }

        val curated = listOf(
            "三星健康" to "com.samsung.android.wear.shealth",
            "全身体检" to "com.watchbetter",
            "电话" to "com.samsung.android.dialer",
            "健康监测" to "com.samsung.android.shealthmonitor",
            "计时器" to "com.samsung.android.watch.timer",
            "天气" to "com.samsung.android.watch.weather"
        )
        for ((fallbackLabel, pkg) in curated) {
            if (pinnedItems.isNotEmpty() && out.size >= 5) break
            if (Apps.isInstalled(this, pkg) && addedKeys.add("app:$pkg")) {
                val label = Apps.labelForPackage(this, pkg).takeIf { it != pkg } ?: fallbackLabel
                out.add(
                    HarmonyQuickBarView.QuickBarItem(
                        id = "app:$pkg",
                        label = label,
                        packageName = pkg
                    )
                )
            }
        }

        if (out.size < 6) {
            out.add(
                HarmonyQuickBarView.QuickBarItem(
                    id = HarmonyQuickBarView.ACTION_FLASHLIGHT,
                    label = "手电筒",
                    actionId = HarmonyQuickBarView.ACTION_FLASHLIGHT
                )
            )
        }

        if (out.size < 3) {
            for (entry in Apps.launchableEntries(this)) {
                if (out.size >= 5) break
                if (addedKeys.add("app:${entry.packageName}")) {
                    out.add(
                        HarmonyQuickBarView.QuickBarItem(
                            id = "app:${entry.packageName}",
                            label = entry.label,
                            packageName = entry.packageName
                        )
                    )
                }
            }
        }
        return out
    }

    private fun handleQuickBarItemClick(item: HarmonyQuickBarView.QuickBarItem) {
        when (item.actionId) {
            HarmonyQuickBarView.ACTION_EDIT -> {
                startActivity(Intent(this, AppPickerActivity::class.java))
                return
            }
            HarmonyQuickBarView.ACTION_FLASHLIGHT -> {
                ShortcutActions.toggleFlashlight(this)
                quickBarView?.dismissWithAnimation()
                return
            }
        }
        val pkg = item.packageName
        val actCls = item.activityClassName
        if (!pkg.isNullOrBlank() && !actCls.isNullOrBlank()) {
            ShortcutActions.launchActivity(this, pkg, actCls)
            finishNoAnim()
        } else if (!pkg.isNullOrBlank()) {
            ShortcutActions.launch(this, pkg)
            finishNoAnim()
        } else {
            quickBarView?.dismissWithAnimation()
        }
    }

    private fun finishNoAnim() {
        notifySidebarState(false)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
