package dev.watchtweaks.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.RadioButton
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SuccessConfirmationDialog
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.confirmationDialogCurvedText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.watchtweaks.AppEntry
import dev.watchtweaks.Apps
import dev.watchtweaks.KeyMap
import dev.watchtweaks.launcher.OrbitIconPack
import dev.watchtweaks.launcher.WatchThemeIcons
import dev.watchtweaks.ui.layout.rememberWearListPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 桌面布局与图标总控页：
 * - 5 种布局模式（三列竖滚 / 三列图标文字 / 双列大图标 / 单列图文列表 / 星环蜂窝）；
 * - 4 大内置图标主题（星屿 / 澎湃手表 / 苹果手表 / 华为手表）+ 系统原生 + 手机导入自定义包；
 * - 逐应用混搭换图标、首排置顶、隐藏应用、5 档表圈震动反馈。
 */
@Composable
fun LauncherSettingsScreen(
    refreshKey: Int,
    onOpenIconPacks: () -> Unit,
    onOpenIconManager: () -> Unit,
    onOpenTopApps: () -> Unit,
    onOpenHiddenApps: () -> Unit,
    onMutated: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)
    val curvedStyle = ConfirmationDialogDefaults.curvedTextStyle

    var launcherEnabled by remember(refreshKey) {
        mutableStateOf(KeyMap.isFeatureEnabledApp(ctx, KeyMap.KEY_HARMONY_LAUNCHER, true))
    }
    var blurEnabled by remember(refreshKey) { mutableStateOf(KeyMap.isLauncherBlurEnabledApp(ctx)) }
    var radialBottomSwipeList by remember(refreshKey) { mutableStateOf(KeyMap.isRadialBottomSwipeListApp(ctx)) }
    var removeUninstall by remember(refreshKey) { mutableStateOf(KeyMap.isLauncherRemoveUninstallApp(ctx)) }
    var autoCompact by remember(refreshKey) { mutableStateOf(KeyMap.isLauncherAutoCompactApp(ctx)) }
    var layoutMode by remember(refreshKey) { mutableStateOf(KeyMap.getLauncherLayoutApp(ctx)) }
    var showLabels by remember(refreshKey) { mutableStateOf(KeyMap.isLauncherShowLabelsApp(ctx)) }
    var bgColor by remember(refreshKey) { mutableStateOf(KeyMap.getLauncherBgColorApp(ctx)) }
    var autoAdaptIcons by remember(refreshKey) { mutableStateOf(KeyMap.isAutoAdaptIconsApp(ctx)) }
    var rotaryHaptic by remember(refreshKey) { mutableStateOf(KeyMap.getRotaryHapticApp(ctx)) }
    val activePack = remember(refreshKey) { KeyMap.getActiveIconPackApp(ctx) }
    val customPacks = remember(refreshKey) { KeyMap.getCustomPacksApp(ctx) }
    var customCount by remember(refreshKey) { mutableStateOf(KeyMap.getCustomIconsMapApp(ctx).size) }
    val topCount = remember(refreshKey) { KeyMap.getLauncherTopAppsApp(ctx).size }
    val hiddenCount = remember(refreshKey) { KeyMap.getLauncherHiddenAppsApp(ctx).size }
    var confirmResetIcons by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    val activePackLabel = remember(activePack, customPacks) {
        if (activePack.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
            val cid = activePack.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
            customPacks.firstOrNull { it.id == cid }?.name ?: WatchThemeIcons.packDisplayName(activePack)
        } else {
            WatchThemeIcons.packDisplayName(activePack)
        }
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(
                onClick = {
                    KeyMap.notifyLauncherSync(ctx)
                    toastMsg = "桌面配置已同步"
                },
                buttonSize = EdgeButtonSize.Small
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "立即同步", modifier = Modifier.size(18.dp))
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            contentPadding = contentPadding
        ) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("桌面布局与图标") }
            }

            item {
                SwitchButton(
                    checked = launcherEnabled,
                    onCheckedChange = { enabled ->
                        launcherEnabled = enabled
                        KeyMap.setFeatureEnabled(ctx, KeyMap.KEY_HARMONY_LAUNCHER, enabled)
                        onMutated()
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("自定义手表桌面") },
                    secondaryLabel = { Text(if (launcherEnabled) "已接管上滑抽屉 · 纯净无横栏" else "当前使用三星原生桌面") }
                )
            }

            item {
                SwitchButton(
                    checked = blurEnabled,
                    onCheckedChange = { enabled ->
                        blurEnabled = enabled
                        KeyMap.setLauncherBlurEnabled(ctx, enabled)
                        onMutated()
                    },
                    enabled = launcherEnabled,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("桌面实时背景模糊") },
                    secondaryLabel = { Text(if (blurEnabled) "开启毛玻璃实时模糊透视" else "深色纯底背景") }
                )
            }

            item {
                SwitchButton(
                    checked = radialBottomSwipeList,
                    onCheckedChange = { enabled ->
                        radialBottomSwipeList = enabled
                        KeyMap.setRadialBottomSwipeList(ctx, enabled)
                        onMutated()
                    },
                    enabled = launcherEnabled,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                    label = { Text("底部上滑进应用列表") },
                    secondaryLabel = { Text(if (radialBottomSwipeList) "星环/蜂窝滑到底部再上滑自动展开大弧度应用列表" else "仅点击底部 7 彩点聚合图标打开列表") }
                )
            }

            item {
                SwitchButton(
                    checked = removeUninstall,
                    onCheckedChange = { enabled ->
                        removeUninstall = enabled
                        KeyMap.setLauncherRemoveUninstall(ctx, enabled)
                        onMutated()
                    },
                    enabled = launcherEnabled,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Delete, contentDescription = null) },
                    label = { Text("移除应用时直接卸载") },
                    secondaryLabel = { Text(if (removeUninstall) "开启：卸载第三方应用；关闭：仅隐藏" else "关闭：仅从自定义桌面隐藏（可恢复）") }
                )
            }

            item {
                SwitchButton(
                    checked = autoCompact,
                    onCheckedChange = { enabled ->
                        autoCompact = enabled
                        KeyMap.setLauncherAutoCompact(ctx, enabled)
                        onMutated()
                    },
                    enabled = launcherEnabled,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                    label = { Text("桌面空缺自动补齐") },
                    secondaryLabel = { Text(if (autoCompact) "开启：移除图标后自动重排补齐空位" else "关闭：保留空位，不自动重排") }
                )
            }

            item {
                val curBgPreset = remember(bgColor) {
                    KeyMap.LAUNCHER_BG_PRESETS.firstOrNull { it.colorInt == bgColor }
                        ?: KeyMap.BgColorPreset("自定义 #${Integer.toHexString(bgColor and 0xFFFFFF).uppercase().padStart(6, '0')}", "", bgColor)
                }
                FilledTonalButton(
                    onClick = {
                        val presets = KeyMap.LAUNCHER_BG_PRESETS
                        val idx = presets.indexOfFirst { it.colorInt == bgColor }
                        val next = presets[(idx + 1) % presets.size]
                        bgColor = next.colorInt
                        KeyMap.setLauncherBgColor(ctx, next.colorInt)
                        onMutated()
                        toastMsg = "背景色：${next.name}"
                    },
                    enabled = launcherEnabled,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = {
                        val swatchColor = if (bgColor == 0) Color(0xFF0A0E16) else Color(bgColor or 0xFF000000.toInt())
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(swatchColor)
                                .border(1.5.dp, Color(0xAAFFFFFF), CircleShape)
                        )
                    },
                    label = { Text("桌面背景颜色") },
                    secondaryLabel = { Text("${curBgPreset.name} · 点按切换预设") }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("图标主题与自选") }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenIconPacks,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("切换图标主题包") },
                    secondaryLabel = { Text("当前：$activePackLabel") }
                )
            }

            item {
                SwitchButton(
                    checked = autoAdaptIcons,
                    onCheckedChange = { enabled ->
                        autoAdaptIcons = enabled
                        KeyMap.setAutoAdaptIcons(ctx, enabled)
                        onMutated()
                    },
                    enabled = launcherEnabled && activePack != WatchThemeIcons.PACK_NATIVE,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Check, contentDescription = null) },
                    label = { Text("自动适配未收录图标") },
                    secondaryLabel = {
                        Text(if (autoAdaptIcons) "自动套用同风格图标，无违和方块" else "未收录应用保留原图标（不裁剪）")
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenIconManager,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    label = { Text("逐应用自选图标") },
                    secondaryLabel = {
                        Text(if (customCount == 0) "澎湃 / iOS / 谷歌 / 原生自由混搭" else "已单独修改 $customCount 个图标")
                    }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("桌面排版模式（三种精简布局）") }
            }

            items(KeyMap.LauncherLayout.values().toList()) { mode ->
                RadioButton(
                    selected = layoutMode == mode,
                    onSelect = {
                        layoutMode = mode
                        KeyMap.setLauncherLayout(ctx, mode)
                        onMutated()
                        toastMsg = "已切换：${mode.label}"
                    },
                    enabled = launcherEnabled,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(mode.label) },
                    secondaryLabel = { Text(mode.subtitle) }
                )
            }

            item {
                SwitchButton(
                    checked = showLabels,
                    onCheckedChange = { enabled ->
                        showLabels = enabled
                        KeyMap.setLauncherShowLabels(ctx, enabled)
                        onMutated()
                    },
                    enabled = launcherEnabled && layoutMode != KeyMap.LauncherLayout.LIST,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    label = { Text(if (showLabels) "有字模式（显示应用名）" else "无字模式（纯净图标）") },
                    secondaryLabel = { Text("对星环聚合与弧形蜂窝均生效") }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("排序、隐藏与手感") }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenTopApps,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("首排置顶应用") },
                    secondaryLabel = { Text(if (topCount == 0) "自定义排在最前的应用" else "已置顶 $topCount 个应用") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenHiddenApps,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("隐藏桌面应用") },
                    secondaryLabel = { Text(if (hiddenCount == 0) "隐藏不常用的系统图标" else "已隐藏 $hiddenCount 个应用") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = {
                        val all = KeyMap.RotaryHaptic.values()
                        val next = all[(all.indexOf(rotaryHaptic) + 1) % all.size]
                        rotaryHaptic = next
                        KeyMap.setRotaryHaptic(ctx, next)
                        onMutated()
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("表圈滚动震动") },
                    secondaryLabel = { Text("${rotaryHaptic.label} · 点按切换 5 档") }
                )
            }

            if (customCount > 0) {
                item {
                    FilledTonalButton(
                        onClick = { confirmResetIcons = true },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                        label = { Text("重置单应用自选图标") },
                        secondaryLabel = { Text("清除已单独修改的 $customCount 个图标") }
                    )
                }
            }
        }
    }

    AlertDialog(
        visible = confirmResetIcons,
        onDismissRequest = { confirmResetIcons = false },
        title = { Text("重置自定义图标？") },
        text = { Text("将清除已为 $customCount 个应用单独选择的图标。") },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    confirmResetIcons = false
                    KeyMap.clearAllCustomIconsApp(ctx)
                    OrbitIconPack.setCustomIconOverrides(emptyMap())
                    customCount = 0
                    onMutated()
                    toastMsg = "已恢复主题默认图标"
                }
            )
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = { confirmResetIcons = false }) }
    )

    SuccessConfirmationDialog(
        visible = toastMsg != null,
        onDismissRequest = { toastMsg = null },
        curvedText = { confirmationDialogCurvedText(toastMsg.orEmpty(), curvedStyle) }
    )
}

/**
 * 图标主题包切换页：内置 4 大手表主题（星屿 / 澎湃手表 / 苹果手表 / 华为手表）+ 系统原生 + 手机蓝牙导入的自定义 ZIP 包。
 */
@Composable
fun IconPacksScreen(
    refreshKey: Int,
    onMutated: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)
    val curvedStyle = ConfirmationDialogDefaults.curvedTextStyle

    val availablePacks = remember { WatchThemeIcons.availableBuiltinPacks(ctx) }
    var activePack by remember(refreshKey) { mutableStateOf(KeyMap.getActiveIconPackApp(ctx)) }
    var customPacks by remember(refreshKey) { mutableStateOf(KeyMap.getCustomPacksApp(ctx)) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { OrbitIconPack.ensureLoadedSync(ctx) }
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            contentPadding = contentPadding
        ) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("图标主题包") }
            }

            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("内置开源图标包与系统原生") }
            }

            items(availablePacks) { pack ->
                RadioButton(
                    selected = activePack == pack.id,
                    onSelect = {
                        activePack = pack.id
                        KeyMap.setActiveIconPack(ctx, pack.id)
                        OrbitIconPack.setActivePackId(pack.id)
                        onMutated()
                        toastMsg = "已切换：${pack.name}"
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(pack.name) },
                    secondaryLabel = { Text(pack.subtitle) }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(
                        if (customPacks.isEmpty()) "手机导入的图标包（可在手机端选择 ZIP 安装）"
                        else "手机已安装的自定义图标包 (${customPacks.size})"
                    )
                }
            }

            if (customPacks.isEmpty()) {
                item {
                    TitleCard(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        title = { Text("独立手机直连") },
                        subtitle = { Text("打开手机「Galaxy WatchTweaks」即可蓝牙一键推送图标包或 ZIP 到手表，无需依赖 WatchBetter") }
                    ) {}
                }
            } else {
                items(customPacks, key = { it.id }) { cp ->
                    val fullId = WatchThemeIcons.PACK_CUSTOM_PREFIX + cp.id
                    RadioButton(
                        selected = activePack == fullId,
                        onSelect = {
                            activePack = fullId
                            KeyMap.setActiveIconPack(ctx, fullId)
                            OrbitIconPack.setActivePackId(fullId)
                            onMutated()
                            toastMsg = "已启用：${cp.name}"
                        },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text(cp.name) },
                        secondaryLabel = { Text("${cp.iconCount} 枚图标 · 手机同步安装") }
                    )
                }
            }
        }
    }

    SuccessConfirmationDialog(
        visible = toastMsg != null,
        onDismissRequest = { toastMsg = null },
        curvedText = { confirmationDialogCurvedText(toastMsg.orEmpty(), curvedStyle) }
    )
}

/**
 * 逐应用图标管理页：展示所有应用当前生效圆标，点按进入多主题可视化选图。
 */
@Composable
fun AppIconManagerScreen(
    refreshKey: Int,
    onSelectApp: (String) -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var customMap by remember(refreshKey) { mutableStateOf(KeyMap.getCustomIconsMapApp(ctx)) }
    val activePack = remember(refreshKey) { KeyMap.getActiveIconPackApp(ctx) }

    LaunchedEffect(refreshKey) {
        withContext(Dispatchers.IO) {
            OrbitIconPack.setActivePackId(activePack)
            OrbitIconPack.ensureLoadedSync(ctx)
            val overrides = KeyMap.getCustomIconsMapApp(ctx)
            OrbitIconPack.setCustomIconOverrides(overrides)
            val entries = Apps.launchableEntries(ctx, includeSelf = true)
            withContext(Dispatchers.Main) {
                customMap = overrides
                allApps = entries
                loading = false
            }
        }
    }

    ScreenScaffold(scrollState = listState, contentPadding = basePadding) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("逐应用自选图标") }
            }

            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(if (loading) "正在加载图标库…" else "点按应用换图（共 ${allApps.size} 个）")
                }
            }

            if (!loading) {
                items(allApps, key = { it.packageName }) { app ->
                    val spec = customMap[app.packageName]
                    val previewBmp by produceState<ImageBitmap?>(null, app.packageName, spec, activePack) {
                        value = withContext(Dispatchers.IO) {
                            OrbitIconPack.ensureLoadedSync(ctx)
                            OrbitIconPack.getIconBitmap(
                                ctx = ctx,
                                packageName = app.packageName,
                                componentKey = app.packageName,
                                label = app.label,
                                fallbackDrawable = null,
                                customSpecOverride = spec,
                                packIdOverride = activePack
                            ).asImageBitmap()
                        }
                    }

                    val statusText = when {
                        spec == OrbitIconPack.SPEC_NATIVE -> "自选：系统原生图标"
                        spec == OrbitIconPack.SPEC_ADAPTIVE -> "自选：通用光感适配框"
                        !spec.isNullOrBlank() -> "自选：${spec.substringAfterLast(':')}"
                        else -> "跟随主题：${WatchThemeIcons.packDisplayName(activePack)}"
                    }

                    FilledTonalButton(
                        onClick = { onSelectApp(app.packageName) },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = {
                            val bmp = previewBmp
                            if (bmp != null) {
                                Image(bmp, null, modifier = Modifier.size(28.dp).clip(CircleShape))
                            } else {
                                Icon(Icons.Default.Edit, contentDescription = null)
                            }
                        },
                        label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(statusText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }
    }
}

/**
 * 单应用多主题可视化选图页：可自由切换浏览「星屿 / 澎湃 / 苹果 / 华为 / 当前导入包」任意图库并点选生效。
 */
@Composable
fun IconChoicePickerScreen(
    packageName: String,
    onSaved: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    val appLabel = remember(packageName) { Apps.labelForPackage(ctx, packageName) }
    var currentSpec by remember(packageName) { mutableStateOf(KeyMap.getCustomIconsMapApp(ctx)[packageName]) }

    val initialPack = remember {
        val active = KeyMap.getActiveIconPackApp(ctx)
        if (active == WatchThemeIcons.PACK_NATIVE) WatchThemeIcons.PACK_ORBIT else active
    }
    var browsingPack by remember { mutableStateOf(initialPack) }
    var iconMetas by remember { mutableStateOf<List<OrbitIconPack.OrbitIconMeta>>(emptyList()) }
    var nativePreview by remember { mutableStateOf<ImageBitmap?>(null) }

    val availablePacks = remember {
        val hasOrbit = WatchThemeIcons.availableBuiltinPacks(ctx).any { it.id == WatchThemeIcons.PACK_ORBIT }
        val list = mutableListOf(
            WatchThemeIcons.PACK_HYPEROS to "澎湃",
            WatchThemeIcons.PACK_WATCHOS to "苹果",
            WatchThemeIcons.PACK_GOOGLE to "谷歌"
        )
        if (hasOrbit) {
            list.add(WatchThemeIcons.PACK_ORBIT to "星屿")
        }
        for (cp in KeyMap.getCustomPacksApp(ctx)) {
            list.add((WatchThemeIcons.PACK_CUSTOM_PREFIX + cp.id) to cp.name.take(4))
        }
        list
    }

    LaunchedEffect(packageName, browsingPack) {
        withContext(Dispatchers.IO) {
            OrbitIconPack.ensureLoadedSync(ctx)
            val metas = OrbitIconPack.getIconMetasForPack(ctx, browsingPack)
            val natBmp = nativePreview ?: OrbitIconPack.getNativeCircleBitmap(
                ctx = ctx,
                packageName = packageName,
                componentKey = "picker_native:$packageName",
                label = appLabel,
                fallbackDrawable = null
            ).asImageBitmap()
            withContext(Dispatchers.Main) {
                iconMetas = metas
                nativePreview = natBmp
            }
        }
    }

    fun buildSpec(packId: String, iconId: String): String = when {
        packId == WatchThemeIcons.PACK_ORBIT -> OrbitIconPack.SPEC_ORBIT_PREFIX + iconId
        packId.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX) -> "$packId:$iconId"
        else -> "$packId:$iconId"
    }

    fun applyChoice(spec: String?) {
        currentSpec = spec
        KeyMap.setCustomIconApp(ctx, packageName, spec)
        OrbitIconPack.setCustomIconOverrides(KeyMap.getCustomIconsMapApp(ctx))
        onSaved()
    }

    val rows = remember(iconMetas) { iconMetas.chunked(3) }

    ScreenScaffold(scrollState = listState, contentPadding = basePadding) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("选图标 · $appLabel", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }

            item {
                RadioButton(
                    selected = currentSpec.isNullOrBlank(),
                    onSelect = { applyChoice(null) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("跟随全局主题") },
                    secondaryLabel = { Text("自动去重匹配或通用光感适配") }
                )
            }

            item {
                RadioButton(
                    selected = currentSpec == OrbitIconPack.SPEC_ADAPTIVE,
                    onSelect = { applyChoice(OrbitIconPack.SPEC_ADAPTIVE) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("通用光感适配框") },
                    secondaryLabel = { Text("自动取色光感圆盘包裹原图标") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = { applyChoice(OrbitIconPack.SPEC_NATIVE) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = {
                        val bmp = nativePreview
                        if (bmp != null) Image(bmp, null, modifier = Modifier.size(28.dp).clip(CircleShape))
                        else Icon(Icons.Default.Home, contentDescription = null)
                    },
                    label = { Text("系统原生图标") },
                    secondaryLabel = { Text(if (currentSpec == OrbitIconPack.SPEC_NATIVE) "当前已选" else "始终使用原应用图标") }
                )
            }

            // 主题源切换胶囊条（星屿 / 澎湃 / 苹果 / 华为 / 导入包）
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                ) {
                    for ((pid, shortName) in availablePacks.take(4)) {
                        val active = browsingPack == pid
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (active) Color(0xFF1D4ED8) else Color(0xFF232830))
                                .clickable { browsingPack = pid }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = shortName,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = Color.White
                            )
                        }
                    }
                }
            }

            if (availablePacks.size > 4) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                    ) {
                        for ((pid, shortName) in availablePacks.drop(4).take(3)) {
                            val active = browsingPack == pid
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (active) Color(0xFF15803D) else Color(0xFF232830))
                                    .clickable { browsingPack = pid }
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = shortName, fontSize = 10.5.sp, color = Color.White)
                            }
                        }
                    }
                }
            }

            items(rows) { rowMetas ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                ) {
                    for (meta in rowMetas) {
                        val spec = buildSpec(browsingPack, meta.id)
                        val isSelected = currentSpec == spec
                        val bmp by produceState<ImageBitmap?>(null, browsingPack, meta.id) {
                            value = withContext(Dispatchers.IO) {
                                OrbitIconPack.getPackIconBitmap(ctx, browsingPack, meta.id)?.asImageBitmap()
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isSelected) Color(0xFF193C2C) else Color(0xFF1C2026))
                                .border(
                                    width = if (isSelected) 1.5.dp else 0.5.dp,
                                    color = if (isSelected) Color(0xFF2FE38B) else Color(0x28FFFFFF),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable { applyChoice(spec) }
                                .padding(vertical = 6.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val b = bmp
                            if (b != null) {
                                Image(b, meta.name, modifier = Modifier.size(36.dp).clip(CircleShape))
                            } else {
                                Box(Modifier.size(36.dp).clip(CircleShape).background(Color(0xFF2B323C)))
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = meta.name,
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) Color(0xFF7AF5B6) else Color(0xFFE0E6EE),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    repeat(3 - rowMetas.size) { Spacer(modifier = Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * 桌面首排置顶应用排序页。
 */
@Composable
fun LauncherTopAppsScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)

    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var topOrder by remember { mutableStateOf(KeyMap.getLauncherTopAppsApp(ctx)) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            OrbitIconPack.ensureLoadedSync(ctx)
            Apps.launchableEntries(ctx, includeSelf = true)
        }
        allApps = loaded
        topOrder = KeyMap.getLauncherTopAppsApp(ctx)
        loading = false
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(onClick = onDone, buttonSize = EdgeButtonSize.Small) {
                Icon(Icons.Default.Check, contentDescription = "完成", modifier = Modifier.size(18.dp))
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("首排置顶应用") }
            }
            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(
                        if (loading) "正在加载…"
                        else if (topOrder.isEmpty()) "勾选即可按顺序排到第一排"
                        else "已置顶 ${topOrder.size} 个应用"
                    )
                }
            }
            items(allApps, key = { it.packageName }) { app ->
                val rank = topOrder.indexOf(app.packageName)
                val checked = rank >= 0
                val iconBmp by produceState<ImageBitmap?>(null, app.packageName) {
                    value = withContext(Dispatchers.IO) {
                        OrbitIconPack.getIconBitmap(ctx, app.packageName, app.packageName, app.label, null).asImageBitmap()
                    }
                }
                SwitchButton(
                    checked = checked,
                    onCheckedChange = { isChecked ->
                        val next = topOrder.toMutableList()
                        if (isChecked) {
                            if (!next.contains(app.packageName)) next.add(app.packageName)
                        } else {
                            next.remove(app.packageName)
                        }
                        topOrder = next
                        KeyMap.setLauncherTopAppsApp(ctx, next)
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = {
                        val bmp = iconBmp
                        if (bmp != null) Image(bmp, null, modifier = Modifier.size(26.dp).clip(CircleShape))
                        else Icon(Icons.Default.Star, contentDescription = null)
                    },
                    label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(if (checked) "置顶第 ${rank + 1} 位" else "未置顶") }
                )
            }
        }
    }
}

/**
 * 隐藏桌面应用页（1:1 补齐 MeoWearLauncher 隐藏应用能力）。
 */
@Composable
fun LauncherHiddenAppsScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)

    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var hiddenSet by remember { mutableStateOf(KeyMap.getLauncherHiddenAppsApp(ctx)) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) { Apps.launchableEntries(ctx, includeSelf = false) }
        allApps = loaded
        hiddenSet = KeyMap.getLauncherHiddenAppsApp(ctx)
        loading = false
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(onClick = onDone, buttonSize = EdgeButtonSize.Small) {
                Icon(Icons.Default.Check, contentDescription = "完成", modifier = Modifier.size(18.dp))
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("隐藏桌面应用") }
            }
            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(if (loading) "正在加载…" else "打开开关即可在自定义桌面隐藏该应用（已隐藏 ${hiddenSet.size} 个）")
                }
            }
            items(allApps, key = { it.packageName }) { app ->
                val isHidden = app.packageName in hiddenSet
                SwitchButton(
                    checked = isHidden,
                    onCheckedChange = { hide ->
                        val next = hiddenSet.toMutableSet()
                        if (hide) next.add(app.packageName) else next.remove(app.packageName)
                        hiddenSet = next
                        KeyMap.setLauncherHiddenAppsApp(ctx, next)
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(if (isHidden) "已在桌面隐藏" else "正常显示") }
                )
            }
        }
    }
}
