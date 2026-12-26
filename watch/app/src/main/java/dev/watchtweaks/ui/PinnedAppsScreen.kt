package dev.watchtweaks.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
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
 * 常用应用与活动（Activity）固定管理 + 豌豆荚通用手势自动化配置页。
 */
@Composable
fun PinnedAppsScreen(
    refreshKey: Int = 0,
    onAddActivity: (() -> Unit)? = null,
    onDone: (() -> Unit)? = null
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = onDone != null)

    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var pinnedOrder by remember(refreshKey) { mutableStateOf(Apps.getPinnedPackages(ctx)) }
    var autoUgs by remember(refreshKey) { mutableStateOf(KeyMap.isSidebarAutoUniversalGesturesApp(ctx)) }

    val pinnedActivities = remember(pinnedOrder) {
        pinnedOrder.mapNotNull { Apps.parsePinnedEntry(ctx, it) }.filter { it.isActivity }
    }

    LaunchedEffect(refreshKey) {
        val loaded = withContext(Dispatchers.IO) { Apps.launchableEntries(ctx) }
        allApps = loaded
        pinnedOrder = Apps.getPinnedPackages(ctx)
        autoUgs = KeyMap.isSidebarAutoUniversalGesturesApp(ctx)
        loading = false
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            if (onDone != null) {
                EdgeButton(
                    onClick = onDone,
                    buttonSize = EdgeButtonSize.Small
                ) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "完成",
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
                    Text("豌豆荚管理")
                }
            }

            item {
                SwitchButton(
                    checked = autoUgs,
                    onCheckedChange = { enabled ->
                        autoUgs = enabled
                        KeyMap.setSidebarAutoUniversalGestures(ctx, enabled)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("自动启用通用手势") },
                    secondaryLabel = {
                        Text(
                            if (autoUgs) "打开豌豆荚时自动开通用手势，退出自动还原"
                            else "使用豌豆荚时自动启用通用手势来管理"
                        )
                    }
                )
            }

            if (onAddActivity != null) {
                item {
                    FilledTonalButton(
                        onClick = onAddActivity,
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.Add, contentDescription = null) },
                        label = { Text("添加应用活动 (Activity)") },
                        secondaryLabel = { Text("将指定软件页面直接固定到豌豆荚") }
                    )
                }
            }

            if (pinnedActivities.isNotEmpty()) {
                item {
                    ListSubHeader(
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec)
                    ) {
                        Text("已固定活动 (${pinnedActivities.size})")
                    }
                }
                items(pinnedActivities, key = { it.raw }, contentType = { "pin_act" }) { item ->
                    val slotIdx = pinnedOrder.indexOf(item.raw)
                    SwitchButton(
                        checked = true,
                        onCheckedChange = { checked ->
                            Apps.setPinned(ctx, item.raw, checked)
                            pinnedOrder = Apps.getPinnedPackages(ctx)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(20.dp)) },
                        label = { Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = {
                            Text(
                                "第 ${slotIdx + 1} 位 · ${Apps.labelForPackage(ctx, item.packageName)}",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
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
                        if (loading) "正在读取应用列表…"
                        else if (pinnedOrder.isEmpty()) "未固定 · 豆荚将展示默认精选应用"
                        else "已选 ${pinnedOrder.size} 项 · 按勾选顺序排入弧形豆荚"
                    )
                }
            }

            if (!loading && allApps.isEmpty()) {
                item {
                    TitleCard(
                        onClick = {},
                        enabled = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        title = { Text("未发现可启动应用") },
                        subtitle = { Text("请确认已授予应用列表查询权限") }
                    )
                }
            } else {
                items(allApps, key = { it.packageName }, contentType = { "pin_app" }) { app ->
                    val slotIdx = pinnedOrder.indexOf(app.packageName)
                    val isPinned = slotIdx >= 0
                    val iconBmp by produceState<ImageBitmap?>(
                        initialValue = Apps.peekCachedIcon(app.packageName),
                        key1 = app.packageName
                    ) {
                        if (value == null) {
                            value = withContext(Dispatchers.IO) { Apps.loadIconBitmap(ctx, app.packageName) }
                        }
                    }
                    SwitchButton(
                        checked = isPinned,
                        onCheckedChange = { checked ->
                            Apps.setPinned(ctx, app.packageName, checked)
                            pinnedOrder = Apps.getPinnedPackages(ctx)
                        },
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
                                when {
                                    slotIdx == 0 -> "豆荚第 1 位 · 旋转光环默认高亮"
                                    slotIdx > 0 -> "豆荚第 ${slotIdx + 1} 位"
                                    else -> "点按加入弧形豆荚"
                                }
                            )
                        }
                    )
                }
            }
        }
    }
}

/** 固定 Activity 第 1 步：选择所属软件 */
@Composable
fun PinActivityAppsScreen(
    onSelectApp: (String) -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { Apps.allPackagesWithActivities(ctx) }
        loading = false
    }

    ScreenScaffold(scrollState = listState, contentPadding = basePadding) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text("选择软件以固定活动") }
            }
            if (loading) {
                item {
                    ListSubHeader(
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec)
                    ) { Text("正在扫描全部已安装软件…") }
                }
            } else {
                items(apps, key = { it.packageName }) { app ->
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
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = {
                            val bmp = iconBmp
                            if (bmp != null) {
                                Image(bitmap = bmp, contentDescription = null, modifier = Modifier.size(22.dp).clip(CircleShape))
                            } else {
                                Icon(Icons.Default.Menu, contentDescription = null, modifier = Modifier.size(20.dp))
                            }
                        },
                        label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = { Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    )
                }
            }
        }
    }
}

/** 固定 Activity 第 2 步：勾选该软件内任意 Activity 固定进豌豆荚 */
@Composable
fun PinActivitiesPickerScreen(
    packageName: String,
    onSaved: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)

    val appLabel = remember(packageName) { Apps.labelForPackage(ctx, packageName) }
    var activities by remember { mutableStateOf<List<ActivityEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var pinnedOrder by remember { mutableStateOf(Apps.getPinnedPackages(ctx)) }

    LaunchedEffect(packageName) {
        activities = withContext(Dispatchers.IO) { Apps.listAllActivities(ctx, packageName) }
        pinnedOrder = Apps.getPinnedPackages(ctx)
        loading = false
    }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(onClick = onSaved, buttonSize = EdgeButtonSize.Small) {
                Icon(Icons.Default.Check, contentDescription = "完成", modifier = Modifier.size(18.dp))
            }
        }
    ) { contentPadding ->
        TransformingLazyColumn(state = listState, contentPadding = contentPadding) {
            item {
                ListHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) { Text(appLabel) }
            }
            if (loading) {
                item {
                    ListSubHeader(
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec)
                    ) { Text("正在读取 Activity…") }
                }
            } else {
                items(activities, key = { it.className }) { act ->
                    val entryKey = Apps.makePinnedActivityEntry(act.packageName, act.className, act.label)
                    val checked = pinnedOrder.any { it.startsWith("${Apps.PIN_ACTIVITY_PREFIX}${act.packageName}/${act.className}") }
                    SwitchButton(
                        checked = checked,
                        onCheckedChange = { on ->
                            if (!on) {
                                pinnedOrder
                                    .filter { it.startsWith("${Apps.PIN_ACTIVITY_PREFIX}${act.packageName}/${act.className}") }
                                    .forEach { Apps.setPinned(ctx, it, false) }
                            } else {
                                Apps.setPinned(ctx, entryKey, true)
                            }
                            pinnedOrder = Apps.getPinnedPackages(ctx)
                        },
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        label = { Text(act.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        secondaryLabel = {
                            Text(
                                (if (act.exported) "公开 · " else "内部 · ") + act.shortName,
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
