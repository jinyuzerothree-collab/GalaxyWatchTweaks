package dev.watchtweaks

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import dev.watchtweaks.ui.AboutDeveloperScreen
import dev.watchtweaks.ui.ActionPickerScreen
import dev.watchtweaks.ui.AppActivitiesPickerScreen
import dev.watchtweaks.ui.AppActivityAppsScreen
import dev.watchtweaks.ui.AppIconManagerScreen
import dev.watchtweaks.ui.GestureConflictPolicyScreen
import dev.watchtweaks.ui.GestureConflictsScreen
import dev.watchtweaks.ui.HooksStatusScreen
import dev.watchtweaks.ui.IconChoicePickerScreen
import dev.watchtweaks.ui.IconPacksScreen
import dev.watchtweaks.ui.KeyMapPagesScreen
import dev.watchtweaks.ui.LauncherHiddenAppsScreen
import dev.watchtweaks.ui.LauncherSettingsScreen
import dev.watchtweaks.ui.LauncherTopAppsScreen
import dev.watchtweaks.ui.PageBindingsScreen
import dev.watchtweaks.ui.PinActivitiesPickerScreen
import dev.watchtweaks.ui.PinActivityAppsScreen
import dev.watchtweaks.ui.PinnedAppsScreen
import dev.watchtweaks.ui.ThirdPartyGestureAppsScreen
import dev.watchtweaks.ui.TweaksHomeScreen
import dev.watchtweaks.ui.WristActionPickerScreen
import dev.watchtweaks.ui.theme.WatchTweaksTheme

/**
 * WatchTweaks 控制中心主入口（Wear OS Compose Material 3）。
 * 支持从自定义桌面顶部「⚙ 桌面设置」或长按菜单「更换图标」直接深链跳转对应页面。
 */
class SettingsActivity : ComponentActivity() {

    private val resumeTick = mutableIntStateOf(0)
    private val pendingNavRequest = mutableStateOf<Pair<Int, String>?>(null)
    private var navSeq = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KeyMap.ensureDefaultsSeeded(this)
        requestBtPermissionAndStartLink()
        dispatchDeepLinkIntent(intent)
        setContent {
            WatchTweaksTheme {
                WatchTweaksNavApp(
                    resumeTick = resumeTick.intValue,
                    pendingNav = pendingNavRequest.value,
                    onConsumeNav = { pendingNavRequest.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchDeepLinkIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        KeyMap.notifyHookSync(this)
        KeyMap.notifyLauncherSync(this)
    }

    private fun requestBtPermissionAndStartLink() {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val need = checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (need) {
                runCatching {
                    requestPermissions(arrayOf(android.Manifest.permission.BLUETOOTH_CONNECT), 2001)
                }
            }
        }
        WatchTweaksLinkService.start(this)
    }

    private fun dispatchDeepLinkIntent(intent: Intent?) {
        val route = intent?.getStringExtra("start_route")?.trim().orEmpty()
        if (route.isEmpty()) return
        val pkg = intent?.getStringExtra("target_pkg")?.trim().orEmpty()
        val dest = when (route) {
            "launcher_settings" -> TweaksRoutes.LAUNCHER_SETTINGS
            "icon_manager" -> TweaksRoutes.ICON_MANAGER
            "icon_picker" -> if (pkg.isNotEmpty()) TweaksRoutes.iconPicker(pkg) else TweaksRoutes.ICON_MANAGER
            else -> return
        }
        navSeq++
        pendingNavRequest.value = navSeq to dest
    }
}

private object TweaksRoutes {
    const val HOME = "home"
    const val LAUNCHER_SETTINGS = "launcher_settings"
    const val ICON_PACKS = "icon_packs"
    const val ICON_MANAGER = "icon_manager"
    const val ICON_PICKER = "icon_picker/{pkg}"
    const val LAUNCHER_TOP_APPS = "launcher_top_apps"
    const val LAUNCHER_HIDDEN_APPS = "launcher_hidden_apps"
    const val KEYMAP_PAGES = "keymap_pages"
    const val GESTURE_CONFLICT_POLICY = "gesture_conflict_policy"
    const val GESTURE_CONFLICTS = "gesture_conflicts"
    const val PAGE_BINDINGS = "page_bindings/{page}"
    const val ACTION_PICKER = "action_picker/{page}/{key}/{gesture}"
    const val WRIST_ACTION_PICKER = "wrist_action_picker/{page}/{wrist}"
    const val WRIST_ACTIVITY_APPS = "wrist_activity_apps/{page}/{wrist}"
    const val WRIST_ACTIVITIES = "wrist_activities/{page}/{wrist}/{pkg}"
    const val APP_ACTIVITY_APPS = "app_activity_apps/{page}/{key}/{gesture}"
    const val APP_ACTIVITIES = "app_activities/{page}/{key}/{gesture}/{pkg}"
    const val PINNED_APPS = "pinned_apps"
    const val PIN_ACTIVITY_APPS = "pin_activity_apps"
    const val PIN_ACTIVITY_PICKER = "pin_activity_picker/{pkg}"
    const val HOOKS_STATUS = "hooks_status"
    const val ABOUT_DEVELOPER = "about_developer"
    const val THIRD_PARTY_GESTURE_APPS = "third_party_gesture_apps"

    fun pinActivityPicker(pkg: String) = "pin_activity_picker/${Uri.encode(pkg)}"

    fun iconPicker(pkg: String) = "icon_picker/${Uri.encode(pkg)}"
    fun pageBindings(page: KeyMap.Page) = "page_bindings/${page.name}"
    fun actionPicker(page: KeyMap.Page, key: KeyMap.Key, gesture: KeyMap.Gesture) =
        "action_picker/${page.name}/${key.name}/${gesture.name}"
    fun wristActionPicker(page: KeyMap.Page, wg: KeyMap.WristGesture) =
        "wrist_action_picker/${page.name}/${wg.name}"
    fun wristActivityApps(page: KeyMap.Page, wg: KeyMap.WristGesture) =
        "wrist_activity_apps/${page.name}/${wg.name}"
    fun wristActivities(page: KeyMap.Page, wg: KeyMap.WristGesture, pkg: String) =
        "wrist_activities/${page.name}/${wg.name}/${Uri.encode(pkg)}"
    fun appActivityApps(page: KeyMap.Page, key: KeyMap.Key, gesture: KeyMap.Gesture) =
        "app_activity_apps/${page.name}/${key.name}/${gesture.name}"
    fun appActivities(page: KeyMap.Page, key: KeyMap.Key, gesture: KeyMap.Gesture, pkg: String) =
        "app_activities/${page.name}/${key.name}/${gesture.name}/${Uri.encode(pkg)}"
}

@Composable
private fun WatchTweaksNavApp(
    resumeTick: Int,
    pendingNav: Pair<Int, String>?,
    onConsumeNav: () -> Unit
) {
    val navController = rememberSwipeDismissableNavController()
    var mutationTick by remember { mutableIntStateOf(0) }
    val combinedRefreshKey = resumeTick * 1000 + mutationTick

    LaunchedEffect(pendingNav) {
        if (pendingNav != null) {
            val dest = pendingNav.second
            navController.navigate(dest) {
                launchSingleTop = true
            }
            onConsumeNav()
        }
    }

    AppScaffold {
        SwipeDismissableNavHost(
            navController = navController,
            startDestination = TweaksRoutes.HOME
        ) {
            composable(TweaksRoutes.HOME) {
                TweaksHomeScreen(
                    refreshKey = combinedRefreshKey,
                    onOpenLauncherSettings = { navController.navigate(TweaksRoutes.LAUNCHER_SETTINGS) },
                    onOpenKeyMap = { navController.navigate(TweaksRoutes.KEYMAP_PAGES) },
                    onOpenPinnedApps = { navController.navigate(TweaksRoutes.PINNED_APPS) },
                    onOpenHooks = { navController.navigate(TweaksRoutes.HOOKS_STATUS) },
                    onOpenAbout = { navController.navigate(TweaksRoutes.ABOUT_DEVELOPER) }
                )
            }
            composable(TweaksRoutes.LAUNCHER_SETTINGS) {
                LauncherSettingsScreen(
                    refreshKey = combinedRefreshKey,
                    onOpenIconPacks = { navController.navigate(TweaksRoutes.ICON_PACKS) },
                    onOpenIconManager = { navController.navigate(TweaksRoutes.ICON_MANAGER) },
                    onOpenTopApps = { navController.navigate(TweaksRoutes.LAUNCHER_TOP_APPS) },
                    onOpenHiddenApps = { navController.navigate(TweaksRoutes.LAUNCHER_HIDDEN_APPS) },
                    onMutated = { mutationTick++ }
                )
            }
            composable(TweaksRoutes.ICON_PACKS) {
                IconPacksScreen(
                    refreshKey = combinedRefreshKey,
                    onMutated = { mutationTick++ }
                )
            }
            composable(TweaksRoutes.LAUNCHER_HIDDEN_APPS) {
                LauncherHiddenAppsScreen(
                    onDone = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
            composable(TweaksRoutes.ICON_MANAGER) {
                AppIconManagerScreen(
                    refreshKey = combinedRefreshKey,
                    onSelectApp = { pkg -> navController.navigate(TweaksRoutes.iconPicker(pkg)) }
                )
            }
            composable(TweaksRoutes.ICON_PICKER) { backStack ->
                val rawPkg = backStack.arguments?.getString("pkg").orEmpty()
                val pkg = Uri.decode(rawPkg)
                IconChoicePickerScreen(
                    packageName = pkg,
                    onSaved = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
            composable(TweaksRoutes.LAUNCHER_TOP_APPS) {
                LauncherTopAppsScreen(
                    onDone = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
            composable(TweaksRoutes.KEYMAP_PAGES) {
                KeyMapPagesScreen(
                    refreshKey = combinedRefreshKey,
                    onSelectPage = { page -> navController.navigate(TweaksRoutes.pageBindings(page)) },
                    onOpenConflictPolicy = { navController.navigate(TweaksRoutes.GESTURE_CONFLICT_POLICY) },
                    onOpenConflictManager = { navController.navigate(TweaksRoutes.GESTURE_CONFLICTS) },
                    onOpenThirdPartyApps = { navController.navigate(TweaksRoutes.THIRD_PARTY_GESTURE_APPS) },
                    onMutated = { mutationTick++ }
                )
            }
            composable(TweaksRoutes.GESTURE_CONFLICT_POLICY) {
                GestureConflictPolicyScreen(
                    refreshKey = combinedRefreshKey,
                    onOpenConflictManager = { navController.navigate(TweaksRoutes.GESTURE_CONFLICTS) },
                    onMutated = { mutationTick++ }
                )
            }
            composable(TweaksRoutes.GESTURE_CONFLICTS) {
                GestureConflictsScreen(
                    refreshKey = combinedRefreshKey,
                    onMutated = { mutationTick++ }
                )
            }
            composable(TweaksRoutes.PAGE_BINDINGS) { backStack ->
                val pageName = backStack.arguments?.getString("page")
                val page = KeyMap.Page.values().firstOrNull { it.name == pageName } ?: KeyMap.Page.GLOBAL
                PageBindingsScreen(
                    page = page,
                    refreshKey = combinedRefreshKey,
                    onEditSlot = { key, gesture ->
                        navController.navigate(TweaksRoutes.actionPicker(page, key, gesture))
                    },
                    onEditWristSlot = { wg ->
                        navController.navigate(TweaksRoutes.wristActionPicker(page, wg))
                    }
                )
            }
            composable(TweaksRoutes.WRIST_ACTION_PICKER) { backStack ->
                val page = parsePage(backStack.arguments?.getString("page"))
                val wg = KeyMap.WristGesture.fromName(backStack.arguments?.getString("wrist"))
                    ?: KeyMap.WristGesture.DOUBLE_PINCH
                WristActionPickerScreen(
                    page = page,
                    wristGesture = wg,
                    onOpenActivityBrowser = {
                        navController.navigate(TweaksRoutes.wristActivityApps(page, wg))
                    },
                    onSaved = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
            composable(TweaksRoutes.WRIST_ACTIVITY_APPS) { backStack ->
                val page = parsePage(backStack.arguments?.getString("page"))
                val wg = KeyMap.WristGesture.fromName(backStack.arguments?.getString("wrist"))
                    ?: KeyMap.WristGesture.DOUBLE_PINCH
                AppActivityAppsScreen(
                    onSelectApp = { pkg ->
                        navController.navigate(TweaksRoutes.wristActivities(page, wg, pkg))
                    }
                )
            }
            composable(TweaksRoutes.WRIST_ACTIVITIES) { backStack ->
                val page = parsePage(backStack.arguments?.getString("page"))
                val wg = KeyMap.WristGesture.fromName(backStack.arguments?.getString("wrist"))
                    ?: KeyMap.WristGesture.DOUBLE_PINCH
                val rawPkg = backStack.arguments?.getString("pkg").orEmpty()
                val pkg = Uri.decode(rawPkg)
                AppActivitiesPickerScreen(
                    page = page,
                    key = null,
                    gesture = null,
                    wristGesture = wg,
                    packageName = pkg,
                    onSaved = {
                        mutationTick++
                        navController.popBackStack(TweaksRoutes.PAGE_BINDINGS, inclusive = false)
                    }
                )
            }
            composable(TweaksRoutes.ACTION_PICKER) { backStack ->
                val page = parsePage(backStack.arguments?.getString("page"))
                val key = parseKey(backStack.arguments?.getString("key"))
                val gesture = parseGesture(backStack.arguments?.getString("gesture"))
                ActionPickerScreen(
                    page = page,
                    key = key,
                    gesture = gesture,
                    onOpenActivityBrowser = {
                        navController.navigate(TweaksRoutes.appActivityApps(page, key, gesture))
                    },
                    onSaved = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
            composable(TweaksRoutes.APP_ACTIVITY_APPS) { backStack ->
                val page = parsePage(backStack.arguments?.getString("page"))
                val key = parseKey(backStack.arguments?.getString("key"))
                val gesture = parseGesture(backStack.arguments?.getString("gesture"))
                AppActivityAppsScreen(
                    onSelectApp = { pkg ->
                        navController.navigate(TweaksRoutes.appActivities(page, key, gesture, pkg))
                    }
                )
            }
            composable(TweaksRoutes.APP_ACTIVITIES) { backStack ->
                val page = parsePage(backStack.arguments?.getString("page"))
                val key = parseKey(backStack.arguments?.getString("key"))
                val gesture = parseGesture(backStack.arguments?.getString("gesture"))
                val rawPkg = backStack.arguments?.getString("pkg").orEmpty()
                val pkg = Uri.decode(rawPkg)
                AppActivitiesPickerScreen(
                    page = page,
                    key = key,
                    gesture = gesture,
                    packageName = pkg,
                    onSaved = {
                        mutationTick++
                        navController.popBackStack(TweaksRoutes.PAGE_BINDINGS, inclusive = false)
                    }
                )
            }
            composable(TweaksRoutes.PINNED_APPS) {
                PinnedAppsScreen(
                    refreshKey = combinedRefreshKey,
                    onAddActivity = {
                        navController.navigate(TweaksRoutes.PIN_ACTIVITY_APPS)
                    },
                    onDone = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
            composable(TweaksRoutes.PIN_ACTIVITY_APPS) {
                PinActivityAppsScreen(
                    onSelectApp = { pkg ->
                        navController.navigate(TweaksRoutes.pinActivityPicker(pkg))
                    }
                )
            }
            composable(TweaksRoutes.PIN_ACTIVITY_PICKER) { backStack ->
                val rawPkg = backStack.arguments?.getString("pkg").orEmpty()
                val pkg = Uri.decode(rawPkg)
                PinActivitiesPickerScreen(
                    packageName = pkg,
                    onSaved = {
                        mutationTick++
                        navController.popBackStack(TweaksRoutes.PINNED_APPS, inclusive = false)
                    }
                )
            }
            composable(TweaksRoutes.HOOKS_STATUS) {
                HooksStatusScreen(
                    refreshKey = combinedRefreshKey,
                    onOpenConflictPolicy = { navController.navigate(TweaksRoutes.GESTURE_CONFLICT_POLICY) }
                )
            }
            composable(TweaksRoutes.ABOUT_DEVELOPER) {
                AboutDeveloperScreen()
            }
            composable(TweaksRoutes.THIRD_PARTY_GESTURE_APPS) {
                ThirdPartyGestureAppsScreen(
                    onDone = {
                        mutationTick++
                        navController.popBackStack()
                    }
                )
            }
        }
    }
}

private fun parsePage(name: String?): KeyMap.Page =
    KeyMap.Page.values().firstOrNull { it.name == name } ?: KeyMap.Page.GLOBAL

private fun parseKey(name: String?): KeyMap.Key =
    KeyMap.Key.values().firstOrNull { it.name == name } ?: KeyMap.Key.TOP

private fun parseGesture(name: String?): KeyMap.Gesture =
    KeyMap.Gesture.values().firstOrNull { it.name == name } ?: KeyMap.Gesture.DOUBLE
