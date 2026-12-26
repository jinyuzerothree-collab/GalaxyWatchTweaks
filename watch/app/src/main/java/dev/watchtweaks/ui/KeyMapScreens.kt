package dev.watchtweaks.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.watchtweaks.ActivityEntry
import dev.watchtweaks.AppEntry
import dev.watchtweaks.Apps
import dev.watchtweaks.KeyMap
import dev.watchtweaks.ui.layout.rememberWearListPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 分页选择页：GLOBAL 全局通用 + 5 个手表独立页面，改绑立即热同步生效。
 */
@Composable
fun KeyMapPagesScreen(
    refreshKey: Int,
    onSelectPage: (KeyMap.Page) -> Unit,
    onOpenConflictPolicy: () -> Unit,
    onOpenConflictManager: () -> Unit,
    onOpenThirdPartyApps: () -> Unit,
    onMutated: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)
    val curvedStyle = ConfirmationDialogDefaults.curvedTextStyle

    var showResetConfirm by remember { mutableStateOf(false) }
    var successMsg by remember { mutableStateOf<String?>(null) }
    var autoUgs by remember(refreshKey) { mutableStateOf(KeyMap.isSidebarAutoUniversalGesturesApp(ctx)) }
    var conflictPolicy by remember(refreshKey) { mutableStateOf(KeyMap.getGestureConflictPolicyApp(ctx)) }
    var g3pEnabled by remember(refreshKey) { mutableStateOf(KeyMap.isThirdPartyGestureEnabledApp(ctx)) }
    val g3pCount = remember(refreshKey) { KeyMap.getThirdPartyGesturePkgsApp(ctx).size }
    var bezelVol by remember(refreshKey) { mutableStateOf(KeyMap.isCloudWristBezelVolumeEnabledApp(ctx)) }
    val activeConflicts = remember(refreshKey) { KeyMap.collectAllActiveConflictSpotsApp(ctx) }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(
                onClick = { showResetConfirm = true },
                buttonSize = EdgeButtonSize.Small
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "恢复默认",
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            contentPadding = contentPadding
        ) {
            item {
                ListHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("按键与手势映射")
                }
            }

            item {
                SwitchButton(
                    checked = autoUgs,
                    onCheckedChange = { enabled ->
                        autoUgs = enabled
                        KeyMap.setSidebarAutoUniversalGestures(ctx, enabled)
                        onMutated()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("豌豆荚自动通用手势") },
                    secondaryLabel = {
                        Text(
                            if (autoUgs) "呼出豌豆荚时自动开通用手势，退出自动还原"
                            else "使用豌豆荚时自动启用通用手势来管理"
                        )
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenConflictPolicy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Lock, contentDescription = null) },
                    label = { Text("手势冲突策略") },
                    secondaryLabel = { Text("${conflictPolicy.label} · 点按进入选择", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }

            item {
                SwitchButton(
                    checked = g3pEnabled,
                    onCheckedChange = { enabled ->
                        g3pEnabled = enabled
                        KeyMap.setThirdPartyGestureEnabled(ctx, enabled)
                        onMutated()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    label = { Text("三方应用系统手势") },
                    secondaryLabel = { Text("支持双指互捏播放/暂停与摇腕切歌") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenThirdPartyApps,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Menu, contentDescription = null) },
                    label = { Text("选择三方手势应用") },
                    secondaryLabel = { Text("已选 $g3pCount 个（默认含云腕音乐）") }
                )
            }

            item {
                SwitchButton(
                    checked = bezelVol,
                    onCheckedChange = { enabled ->
                        bezelVol = enabled
                        KeyMap.setCloudWristBezelVolumeEnabled(ctx, enabled)
                        onMutated()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("云腕音乐表圈调音量") },
                    secondaryLabel = { Text("触摸表圈旋转滑动调节媒体音量") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenConflictManager,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("手势冲突逐项决定") },
                    secondaryLabel = {
                        Text(
                            if (activeConflicts.isEmpty()) "当前绑定无系统手势冲突"
                            else "检测到 ${activeConflicts.size} 处冲突 · 点击逐项选择",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("实体键 + 5 种手腕/掌覆手势")
                }
            }

            items(KeyMap.Page.values().toList(), key = { it.name }) { page ->
                val keyCount = remember(refreshKey, page) { KeyMap.countBindingsForPage(ctx, page) }
                val wristCount = remember(refreshKey, page) { KeyMap.countWristBindingsForPage(ctx, page) }
                val total = keyCount + wristCount
                FilledTonalButton(
                    onClick = { onSelectPage(page) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(pageIcon(page), contentDescription = null) },
                    label = { Text(page.label) },
                    secondaryLabel = {
                        Text(
                            if (total > 0) "按键 $keyCount · 手势 $wristCount · ${page.subtitle}"
                            else page.subtitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }

    AlertDialog(
        visible = showResetConfirm,
        onDismissRequest = { showResetConfirm = false },
        title = { Text("恢复默认映射") },
        text = { Text("重置全局与各页按键绑定为出厂默认（双键双击侧边栏、上键长按手电筒），修改立即生效。") },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    showResetConfirm = false
                    KeyMap.resetDefaults(ctx)
                    onMutated()
                    successMsg = "已恢复默认"
                }
            )
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = { showResetConfirm = false }
            )
        }
    )

    SuccessConfirmationDialog(
        visible = successMsg != null,
        onDismissRequest = { successMsg = null },
        curvedText = { confirmationDialogCurvedText(successMsg.orEmpty(), curvedStyle) }
    )
}

/**
 * 单页按键 × 手势绑定清单：上键（主页/电源）与下键（返回）各 4 种手势。
 */
@Composable
fun PageBindingsScreen(
    page: KeyMap.Page,
    refreshKey: Int,
    onEditSlot: (KeyMap.Key, KeyMap.Gesture) -> Unit,
    onEditWristSlot: (KeyMap.WristGesture) -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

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
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(page.label)
                }
            }

            for (key in KeyMap.Key.values()) {
                item(key = "header_${key.name}") {
                    ListSubHeader(
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec)
                    ) {
                        Text("${key.label} · ${key.hardwareHint}")
                    }
                }

                items(KeyMap.Gesture.values().toList(), key = { "${key.name}_${it.name}" }) { gesture ->
                    val desc = remember(refreshKey, page, key, gesture) {
                        KeyMap.describeSlotForUi(ctx, page, key, gesture)
                    }
                    FilledTonalButton(
                        onClick = { onEditSlot(key, gesture) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = {
                            Icon(
                                imageVector = if (key == KeyMap.Key.TOP) Icons.Default.KeyboardArrowUp
                                else Icons.Default.KeyboardArrowDown,
                                contentDescription = null
                            )
                        },
                        label = { Text("${key.label}${gesture.label}") },
                        secondaryLabel = {
                            Text(
                                text = desc,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            item(key = "header_wrist_gestures") {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("手腕与掌覆手势（Watch 7 硬件）")
                }
            }

            items(KeyMap.WristGesture.values().toList(), key = { "wg_${it.name}" }) { wg ->
                val desc = remember(refreshKey, page, wg) {
                    KeyMap.describeWristSlotForUi(ctx, page, wg)
                }
                FilledTonalButton(
                    onClick = { onEditWristSlot(wg) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text(wg.label) },
                    secondaryLabel = {
                        Text(
                            text = desc,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }
}

/**
 * 动作选择页：支持解绑/继承全局、全部内置动作、任意软件主入口、以及浏览任意软件全部 Activity。
 */
@Composable
fun ActionPickerScreen(
    page: KeyMap.Page,
    key: KeyMap.Key,
    gesture: KeyMap.Gesture,
    onOpenActivityBrowser: () -> Unit,
    onSaved: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    val rawCurrent = remember(page, key, gesture) { KeyMap.lookupRawApp(ctx, page, key, gesture) }
    val effectiveCurrent = remember(page, key, gesture) { KeyMap.lookup(ctx, page, key, gesture) }
    val isBlockedOnPage = remember(page, key, gesture) { KeyMap.isExplicitlyBlockedOnPage(ctx, page, key, gesture) }
    val isInheriting = remember(page, key, gesture) { KeyMap.isInheritingGlobal(ctx, page, key, gesture) }

    var selectedAction by remember { mutableStateOf(if (isInheriting) null else effectiveCurrent) }
    var installedApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var showSidebarDismissPrompt by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) { Apps.launchableEntries(ctx) }
    }

    val builtinActions = remember { KeyMap.ACTIONS.entries.toList() }

    fun applyBind(actionId: String) {
        selectedAction = actionId
        KeyMap.bind(ctx, page, key, gesture, actionId)
        if (actionId == "sidebar") {
            showSidebarDismissPrompt = true
        } else {
            onSaved()
        }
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("${key.label}${gesture.label}")
                }
            }

            // 当前已绑定动作时提供「试运行」按钮，便于立刻验证打开目标软件或指定活动
            if (effectiveCurrent != null) {
                item {
                    FilledTonalButton(
                        onClick = { KeyMap.executeAction(ctx, effectiveCurrent) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                        label = { Text("试运行当前绑定") },
                        secondaryLabel = {
                            Text(
                                text = KeyMap.describeAction(ctx, effectiveCurrent),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            if (!page.inheritsGlobal) {
                item {
                    RadioButton(
                        selected = effectiveCurrent == null,
                        onSelect = {
                            KeyMap.unbind(ctx, page, key, gesture, blockGlobal = true)
                            onSaved()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("系统默认（透传）") },
                        secondaryLabel = { Text("不拦截，保留手表原始功能") }
                    )
                }
            } else {
                item {
                    RadioButton(
                        selected = rawCurrent == null,
                        onSelect = {
                            KeyMap.unbind(ctx, page, key, gesture, blockGlobal = false)
                            onSaved()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("跟随全局设置") },
                        secondaryLabel = {
                            val g = KeyMap.lookup(ctx, KeyMap.Page.GLOBAL, key, gesture)
                            Text(
                                text = if (g != null) KeyMap.describeAction(ctx, g) else "系统默认（透传）",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
                item {
                    RadioButton(
                        selected = isBlockedOnPage,
                        onSelect = {
                            KeyMap.unbind(ctx, page, key, gesture, blockGlobal = true)
                            onSaved()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("本页禁用（透传系统）") },
                        secondaryLabel = { Text("覆盖全局设置，仅此页还原默认") }
                    )
                }
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("指定软件活动 (Activity)")
                }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenActivityBrowser,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("选择软件内指定活动") },
                    secondaryLabel = { Text("列出全部页面 · 支持隐藏 Activity") }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("系统快捷动作")
                }
            }

            items(builtinActions, key = { "act_${it.key}" }) { (actionId, pair) ->
                RadioButton(
                    selected = !isInheriting && selectedAction == actionId,
                    onSelect = { applyBind(actionId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = pair.first,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("启动应用（主入口）")
                }
            }

            items(installedApps, key = { "app_${it.packageName}" }, contentType = { "app_radio" }) { app ->
                val actionId = "app:${app.packageName}"
                RadioButton(
                    selected = !isInheriting && selectedAction == actionId,
                    onSelect = { applyBind(actionId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            text = app.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = app.packageName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }

    val otherKey = if (key == KeyMap.Key.TOP) KeyMap.Key.BOTTOM else KeyMap.Key.TOP
    val recommendedDismiss = KeyMap.SidebarDismissKey.oppositeOf(key)
    AlertDialog(
        visible = showSidebarDismissPrompt,
        onDismissRequest = {
            showSidebarDismissPrompt = false
            KeyMap.setSidebarDismissKey(ctx, recommendedDismiss)
            onSaved()
        },
        title = { Text("请设置收回按键") },
        text = {
            Text("已将「${key.label}${gesture.label}」设为唤出侧边栏。请务必用【另一个按键（${otherKey.label}）】来收回侧边栏：点 ✓ 设为${otherKey.label}收回，点 × 改用点空白/再按收回。")
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    showSidebarDismissPrompt = false
                    KeyMap.setSidebarDismissKey(ctx, recommendedDismiss)
                    onSaved()
                }
            )
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = {
                    showSidebarDismissPrompt = false
                    KeyMap.setSidebarDismissKey(ctx, KeyMap.SidebarDismissKey.SAME)
                    onSaved()
                }
            )
        }
    )
}

/**
 * 第一步：选择要嗅探全部 Activity 的软件（支持切换是否包含无图标系统隐藏包）。
 */
@Composable
fun AppActivityAppsScreen(
    onSelectApp: (String) -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    var includeSystem by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(includeSystem) {
        loading = true
        apps = withContext(Dispatchers.IO) {
            if (includeSystem) Apps.allPackagesWithActivities(ctx)
            else Apps.launchableEntries(ctx)
        }
        loading = false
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("选择软件")
                }
            }

            item {
                SwitchButton(
                    checked = includeSystem,
                    onCheckedChange = { includeSystem = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("包含系统隐藏包") },
                    secondaryLabel = {
                        Text(
                            if (loading) "读取中…"
                            else "共 ${apps.size} 个软件"
                        )
                    }
                )
            }

            items(apps, key = { it.packageName }, contentType = { "activity_app" }) { app ->
                val iconBmp by produceState<ImageBitmap?>(
                    initialValue = Apps.peekCachedIcon(app.packageName),
                    key1 = app.packageName
                ) {
                    if (value == null) {
                        value = withContext(Dispatchers.IO) { Apps.loadIconBitmap(ctx, app.packageName) }
                    }
                }
                FilledTonalButton(
                    onClick = { onSelectApp(app.packageName) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = {
                        val bmp = iconBmp
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    label = {
                        Text(
                            text = app.label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            text = app.packageName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }
    }
}

/**
 * 第二步：展示该软件声明的全部 Activity（公开 + 内部隐藏页），点选直接绑定并支持底部一键试启动。
 */
@Composable
fun AppActivitiesPickerScreen(
    page: KeyMap.Page,
    key: KeyMap.Key?,
    gesture: KeyMap.Gesture?,
    wristGesture: KeyMap.WristGesture? = null,
    packageName: String,
    onSaved: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)

    val appLabel = remember(packageName) { Apps.labelForPackage(ctx, packageName) }
    val currentAction = remember(page, key, gesture, wristGesture) {
        if (wristGesture != null) KeyMap.lookupWristApp(ctx, page, wristGesture)
        else KeyMap.lookup(ctx, page, key ?: KeyMap.Key.TOP, gesture ?: KeyMap.Gesture.DOUBLE)
    }
    var activities by remember { mutableStateOf<List<ActivityEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val canLaunchMain = remember(packageName) { Apps.isInstalled(ctx, packageName) }

    fun saveTarget(actionId: String) {
        if (wristGesture != null) {
            KeyMap.bindWrist(ctx, page, wristGesture, actionId)
        } else {
            KeyMap.bind(ctx, page, key ?: KeyMap.Key.TOP, gesture ?: KeyMap.Gesture.DOUBLE, actionId)
        }
        onSaved()
    }

    LaunchedEffect(packageName) {
        loading = true
        activities = withContext(Dispatchers.IO) { Apps.listAllActivities(ctx, packageName) }
        loading = false
    }

    val previewActionId = remember(currentAction, packageName, activities) {
        when {
            currentAction != null && currentAction.contains(packageName) -> currentAction
            activities.isNotEmpty() -> "activity:$packageName/${activities.first().className}"
            canLaunchMain -> "app:$packageName"
            else -> null
        }
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            if (previewActionId != null) {
                EdgeButton(
                    onClick = { KeyMap.executeAction(ctx, previewActionId) },
                    buttonSize = EdgeButtonSize.Small
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "试启动",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(
            state = listState,
            contentPadding = contentPadding
        ) {
            item {
                ListHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(
                        text = appLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(
                        if (loading) "正在嗅探全部活动…"
                        else "共 ${activities.size} 个活动 · 点选绑定"
                    )
                }
            }

            if (canLaunchMain) {
                val mainId = "app:$packageName"
                item(key = "main_launcher") {
                    RadioButton(
                        selected = currentAction == mainId,
                        onSelect = { saveTarget(mainId) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("应用主入口") },
                        secondaryLabel = { Text("默认启动首页") }
                    )
                }
            }

            if (!loading && activities.isEmpty()) {
                item {
                    TitleCard(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        title = { Text("未发现可打开活动") },
                        subtitle = { Text("该包未声明任何 Activity 组件") }
                    )
                }
            } else {
                items(activities, key = { it.className }, contentType = { "activity_item" }) { act ->
                    val actionId = "activity:${act.packageName}/${act.className}"
                    val tag = when {
                        !act.enabled -> "已禁用 · Root"
                        act.exported -> "公开"
                        else -> "内部 · Root"
                    }
                    RadioButton(
                        selected = currentAction == actionId,
                        onSelect = { saveTarget(actionId) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = {
                            Text(
                                text = act.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                text = "$tag · ${act.shortName}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }
    }
}

/**
 * 手腕/掌覆硬件手势动作选择页：支持系统默认/跟随全局/本页禁用、全部内置动作与任意已装软件。
 */
@Composable
fun WristActionPickerScreen(
    page: KeyMap.Page,
    wristGesture: KeyMap.WristGesture,
    onOpenActivityBrowser: () -> Unit,
    onSaved: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    val rawCurrent = remember(page, wristGesture) { KeyMap.lookupWristRawApp(ctx, page, wristGesture) }
    val effectiveCurrent = remember(page, wristGesture) { KeyMap.lookupWristApp(ctx, page, wristGesture) }
    val isBlockedOnPage = remember(page, wristGesture) { KeyMap.isWristExplicitlyBlockedOnPage(ctx, page, wristGesture) }
    val isInheriting = remember(page, wristGesture) { KeyMap.isWristInheritingGlobal(ctx, page, wristGesture) }

    var selectedAction by remember { mutableStateOf(if (isInheriting) null else effectiveCurrent) }
    var installedApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var showWristDismissPrompt by remember { mutableStateOf(false) }
    var pendingWakeActionId by remember { mutableStateOf<String?>(null) }
    var pendingConflictActionId by remember { mutableStateOf<String?>(null) }
    var conflictStepIdx by remember { mutableStateOf(0) }
    val conflictDraftChoices = remember { LinkedHashMap<String, String>() }
    val conflictSpots = remember(page, wristGesture) {
        KeyMap.detectConflictSpotsForSlot(ctx, page, wristGesture)
    }

    LaunchedEffect(Unit) {
        installedApps = withContext(Dispatchers.IO) { Apps.launchableEntries(ctx) }
    }

    val builtinActions = remember { KeyMap.ACTIONS.entries.toList() }

    fun commitBind(actionId: String) {
        selectedAction = actionId
        KeyMap.bindWrist(ctx, page, wristGesture, actionId)
        if (actionId == "sidebar") {
            showWristDismissPrompt = true
        } else {
            onSaved()
        }
    }

    fun proceedAfterConflicts(actionId: String) {
        if (page == KeyMap.Page.SCREEN_OFF || actionId == "wake_screen" || actionId == "screen_toggle") {
            pendingWakeActionId = actionId
        } else {
            commitBind(actionId)
        }
    }

    fun applyBind(actionId: String) {
        // 严格按「页面 + 手势」精确检测冲突：息屏页(SCREEN_OFF)零冲突直接跳过；有冲突时逐项询问用户决定
        if (conflictSpots.isEmpty()) {
            proceedAfterConflicts(actionId)
            return
        }
        conflictDraftChoices.clear()
        for (spot in conflictSpots) {
            val k = KeyMap.conflictRuleKey(wristGesture, spot)
            conflictDraftChoices[k] = if (KeyMap.isConflictSpotCustomApp(ctx, wristGesture, spot)) "custom" else "system"
        }
        conflictStepIdx = 0
        pendingConflictActionId = actionId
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(wristGesture.label)
                }
            }

            item {
                TitleCard(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    title = { Text(wristGesture.subtitle) },
                    subtitle = { Text("需在 LSPosed 勾选「系统框架」与「SysUI」并启用") }
                ) {}
            }

            if (effectiveCurrent != null) {
                item {
                    FilledTonalButton(
                        onClick = { KeyMap.executeAction(ctx, effectiveCurrent) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                        label = { Text("试运行当前绑定") },
                        secondaryLabel = {
                            Text(
                                text = KeyMap.describeAction(ctx, effectiveCurrent),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            if (!page.inheritsGlobal) {
                item {
                    RadioButton(
                        selected = effectiveCurrent == null,
                        onSelect = {
                            KeyMap.unbindWrist(ctx, page, wristGesture, blockGlobal = true)
                            onSaved()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("系统默认（透传）") },
                        secondaryLabel = {
                            Text(
                                if (page == KeyMap.Page.SCREEN_OFF) "息屏时不触发任何自定义手势"
                                else "保留三星手表原始手势功能"
                            )
                        }
                    )
                }
            } else {
                item {
                    RadioButton(
                        selected = rawCurrent == null,
                        onSelect = {
                            KeyMap.unbindWrist(ctx, page, wristGesture, blockGlobal = false)
                            onSaved()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("跟随全局设置") },
                        secondaryLabel = {
                            val g = KeyMap.lookupWristApp(ctx, KeyMap.Page.GLOBAL, wristGesture)
                            Text(
                                text = if (g != null) KeyMap.describeAction(ctx, g) else "系统默认（透传）",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
                item {
                    RadioButton(
                        selected = isBlockedOnPage,
                        onSelect = {
                            KeyMap.unbindWrist(ctx, page, wristGesture, blockGlobal = true)
                            onSaved()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text("本页禁用（透传系统）") },
                        secondaryLabel = { Text("覆盖全局设置，仅此页还原默认") }
                    )
                }
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("指定软件活动 (Activity)") }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenActivityBrowser,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Search, contentDescription = null) },
                    label = { Text("浏览全部软件活动") },
                    secondaryLabel = { Text("直接列出全部页面（如一键录音）无需搜索") }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("系统直达动作（含亮屏/灭屏）") }
            }

            items(builtinActions, key = { "wact_${it.key}" }) { (actionId, pair) ->
                RadioButton(
                    selected = !isInheriting && selectedAction == actionId,
                    onSelect = { applyBind(actionId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(pair.first, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("启动应用（主入口）") }
            }

            items(installedApps, key = { "wapp_${it.packageName}" }) { app ->
                val actionId = "app:${app.packageName}"
                RadioButton(
                    selected = !isInheriting && selectedAction == actionId,
                    onSelect = { applyBind(actionId) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    }

    val altDismissGesture = remember(wristGesture) {
        if (wristGesture == KeyMap.WristGesture.SHAKE) KeyMap.WristGesture.KNOCK_KNOCK
        else KeyMap.WristGesture.SHAKE
    }

    AlertDialog(
        visible = showWristDismissPrompt,
        onDismissRequest = {
            showWristDismissPrompt = false
            KeyMap.setSidebarDismissWrist(ctx, "same")
            onSaved()
        },
        title = { Text("选择手势收回方式") },
        text = {
            Text("已将「${wristGesture.label}」设为唤出豌豆荚。手势唤出需用手势收回：点 ✓ 用同一手势（${wristGesture.label}）收回，点 × 用「${altDismissGesture.label}」收回。")
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    showWristDismissPrompt = false
                    KeyMap.setSidebarDismissWrist(ctx, "same")
                    onSaved()
                }
            )
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = {
                    showWristDismissPrompt = false
                    KeyMap.setSidebarDismissWrist(ctx, altDismissGesture.code)
                    onSaved()
                }
            )
        }
    )

    fun answerCurrentConflictSpot(useCustom: Boolean) {
        val act = pendingConflictActionId ?: return
        val spot = conflictSpots.getOrNull(conflictStepIdx) ?: run {
            pendingConflictActionId = null
            proceedAfterConflicts(act)
            return
        }
        conflictDraftChoices[KeyMap.conflictRuleKey(wristGesture, spot)] = if (useCustom) "custom" else "system"
        if (conflictStepIdx + 1 < conflictSpots.size) {
            conflictStepIdx++
        } else {
            KeyMap.setConflictRulesBatchApp(ctx, conflictDraftChoices)
            pendingConflictActionId = null
            proceedAfterConflicts(act)
        }
    }

    val currentSpot = if (pendingConflictActionId != null) conflictSpots.getOrNull(conflictStepIdx) else null
    AlertDialog(
        visible = currentSpot != null,
        onDismissRequest = { pendingConflictActionId = null },
        title = {
            Text(
                if (currentSpot != null) "冲突 ${conflictStepIdx + 1}/${conflictSpots.size} · ${currentSpot.label}"
                else "手势冲突决定"
            )
        },
        text = {
            if (currentSpot != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${currentSpot.systemDesc}\n\n请决定此处冲突交给系统还是执行你的自定义动作（决定后永久记住，不会每次触发弹窗）：")
                    FilledTonalButton(
                        onClick = { answerCurrentConflictSpot(useCustom = false) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (!currentSpot.defaultCustom) "交给系统（推荐）" else "交给系统") },
                        secondaryLabel = { Text("该场景保留三星原厂手势", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                    FilledTonalButton(
                        onClick = { answerCurrentConflictSpot(useCustom = true) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(if (currentSpot.defaultCustom) "执行自定义（推荐）" else "执行自定义") },
                        secondaryLabel = { Text("该场景改用我的自定义绑定", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = { answerCurrentConflictSpot(useCustom = currentSpot?.defaultCustom ?: false) }
            )
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = { pendingConflictActionId = null }
            )
        }
    )

    AlertDialog(
        visible = pendingWakeActionId != null,
        onDismissRequest = { pendingWakeActionId = null },
        title = { Text("息屏手势耗电提醒") },
        text = {
            Text("在「息屏时」绑定手势或启用「手势亮屏」会在息屏佩戴期间保持手势传感器监听，可能增加日常耗电（摘表/睡眠/剧院模式自动停传感，原有抬腕亮屏不受影响）。确认启用吗？")
        },
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    val act = pendingWakeActionId
                    pendingWakeActionId = null
                    if (act != null) commitBind(act)
                }
            )
        },
        dismissButton = {
            AlertDialogDefaults.DismissButton(
                onClick = { pendingWakeActionId = null }
            )
        }
    )
}

/**
 * 逐项冲突管理页：仅列出当前已绑定手势真实命中的每个三星系统手势冲突点，点按独立切换「交给系统 / 执行自定义」。
 */
@Composable
fun GestureConflictPolicyScreen(
    refreshKey: Int,
    onOpenConflictManager: () -> Unit,
    onMutated: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)
    val initialPolicy = remember(refreshKey) {
        KeyMap.getGestureConflictPolicyApp(ctx).let {
            if (it == KeyMap.GestureConflictPolicy.ASK_USER) KeyMap.GestureConflictPolicy.PER_SPOT else it
        }
    }
    var selectedPolicy by remember(refreshKey) { mutableStateOf(initialPolicy) }
    val options = remember {
        listOf(
            KeyMap.GestureConflictPolicy.SYSTEM_FIRST,
            KeyMap.GestureConflictPolicy.PER_SPOT,
            KeyMap.GestureConflictPolicy.ALWAYS_CUSTOM
        )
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("手势冲突策略")
                }
            }

            items(options, key = { it.code }) { option ->
                val isSelected = (selectedPolicy == option)
                RadioButton(
                    selected = isSelected,
                    onSelect = {
                        selectedPolicy = option
                        KeyMap.setGestureConflictPolicy(ctx, option)
                        onMutated()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = {
                        Text(
                            option.label,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    secondaryLabel = {
                        Text(
                            option.subtitle,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenConflictManager,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("管理各场景冲突规则") },
                    secondaryLabel = { Text("逐项指定来电/媒体/通知等冲突处理") }
                )
            }
        }
    }
}

@Composable
fun GestureConflictsScreen(
    refreshKey: Int,
    onMutated: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)
    var localTick by remember { mutableStateOf(0) }
    val conflicts = remember(refreshKey, localTick) { KeyMap.collectAllActiveConflictSpotsApp(ctx) }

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
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("冲突项逐项决定")
                }
            }

            if (conflicts.isEmpty()) {
                item {
                    TitleCard(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        title = { Text("当前零系统冲突") },
                        subtitle = { Text("仅在「息屏时」绑定的手势不会干扰亮屏来电、闹钟、相机或媒体操控；也可在手机伴侣端统一管理。") }
                    ) {}
                }
            } else {
                item {
                    ListSubHeader(
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec)
                    ) {
                        Text("共 ${conflicts.size} 处 · 点按独立切换")
                    }
                }
                items(conflicts, key = { (wg, spot) -> KeyMap.conflictRuleKey(wg, spot) }) { (wg, spot) ->
                    val useCustom = remember(refreshKey, localTick, wg, spot) {
                        KeyMap.isConflictSpotCustomApp(ctx, wg, spot)
                    }
                    FilledTonalButton(
                        onClick = {
                            KeyMap.setConflictSpotChoiceApp(ctx, wg, spot, !useCustom)
                            localTick++
                            onMutated()
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = {
                            Text(
                                "${wg.label} · ${spot.label}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        secondaryLabel = {
                            Text(
                                if (useCustom) "当前：执行自定义（点按改交系统）" else "当前：交给系统（点按改自定义）",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
        }
    }
}

private fun pageIcon(page: KeyMap.Page): ImageVector = when (page) {
    KeyMap.Page.GLOBAL -> Icons.Default.Star
    KeyMap.Page.SCREEN_OFF -> Icons.Default.Lock
    KeyMap.Page.FACE -> Icons.Default.Home
    KeyMap.Page.TILE -> Icons.Default.DateRange
    KeyMap.Page.NOTIFY -> Icons.Default.Notifications
    KeyMap.Page.CONTROL -> Icons.Default.Settings
    KeyMap.Page.LAUNCHER -> Icons.Default.Menu
}
