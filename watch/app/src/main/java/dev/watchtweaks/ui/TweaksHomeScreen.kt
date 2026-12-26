package dev.watchtweaks.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppCard
import androidx.wear.compose.material3.ConfirmationDialogDefaults
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.ListSubHeader
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SuccessConfirmationDialog
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.confirmationDialogCurvedText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.watchtweaks.Apps
import dev.watchtweaks.KeyMap
import dev.watchtweaks.Sidebar
import dev.watchtweaks.WatchTweaksStatus
import dev.watchtweaks.ui.layout.rememberWearListPadding

/**
 * WatchTweaks 手表端控制中心首页（Wear Material 3 官方纯黑深色风格）。
 * 1. LSPosed 模块激活与按键引擎主卡片（点按即可立即向系统框架热同步配置）
 * 2. 分页按键手势映射入口（5 页面 × 上/下键 × 单/双/三击/长按）
 * 3. 快捷侧边栏与常用应用管理入口
 * 4. 系统行为 Hook 开关与诊断入口
 */
@Composable
fun TweaksHomeScreen(
    refreshKey: Int,
    onOpenLauncherSettings: () -> Unit,
    onOpenKeyMap: () -> Unit,
    onOpenPinnedApps: () -> Unit,
    onOpenHooks: () -> Unit,
    onOpenAbout: () -> Unit
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)
    val curvedStyle = ConfirmationDialogDefaults.curvedTextStyle

    val moduleActive = WatchTweaksStatus.isModuleActive()
    val engineEnabled = remember(refreshKey) { KeyMap.isEngineEnabledApp(ctx) }
    val totalBindings = remember(refreshKey) { KeyMap.totalBindingCount(ctx) }
    val totalWristBindings = remember(refreshKey) { KeyMap.totalWristBindingCount(ctx) }
    val pinnedCount = remember(refreshKey) { Apps.getPinnedPackages(ctx).size }
    val layoutMode = remember(refreshKey) { KeyMap.getLauncherLayoutApp(ctx) }
    var linkStatus by remember(refreshKey) { mutableStateOf(dev.watchtweaks.WatchTweaksLinkService.statusText) }
    var successMsg by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(
                onClick = { Sidebar.show(ctx) },
                buttonSize = EdgeButtonSize.Small
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "打开侧边栏",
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
                    Text("Galaxy WatchTweaks")
                }
            }

            item {
                AppCard(
                    onClick = {
                        KeyMap.notifyHookSync(ctx)
                        KeyMap.notifyLauncherSync(ctx)
                        successMsg = "配置已同步至系统"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    appImage = {
                        Icon(
                            imageVector = if (moduleActive) Icons.Default.CheckCircle else Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    appName = { Text(if (moduleActive) "已激活" else "未激活") },
                    time = {
                        Text(
                            when {
                                !moduleActive -> "待激活"
                                engineEnabled -> "运行中"
                                else -> "已暂停"
                            }
                        )
                    },
                    title = {
                        Text(
                            text = "按键与系统引擎",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                ) {
                    Text(
                        text = if (moduleActive) {
                            "已配 $totalBindings 项 · 点此同步"
                        } else {
                            "请勾选作用域并重启"
                        },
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
                    Text("手表桌面与图标")
                }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenLauncherSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Home, contentDescription = null) },
                    label = { Text("桌面布局与图标") },
                    secondaryLabel = {
                        val packLabel = dev.watchtweaks.launcher.WatchThemeIcons.packDisplayName(KeyMap.getActiveIconPackApp(ctx))
                        Text("${layoutMode.label} · $packLabel")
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
                    Text("按键与侧边栏")
                }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenKeyMap,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    label = { Text("按键与手势映射") },
                    secondaryLabel = { Text("按键 $totalBindings 项 · 手腕手势 $totalWristBindings 项") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = {
                        dev.watchtweaks.WatchTweaksLinkService.start(ctx)
                        linkStatus = dev.watchtweaks.WatchTweaksLinkService.statusText
                        successMsg = "已触发手机直连"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("独立手机直连") },
                    secondaryLabel = { Text(linkStatus, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }

            item {
                FilledTonalButton(
                    onClick = { Sidebar.show(ctx) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Menu, contentDescription = null) },
                    label = { Text("鸿蒙豆荚快捷栏") },
                    secondaryLabel = { Text("移植华为 3 槽弧形豆荚 · 旋转光环与表圈切换") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenPinnedApps,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("管理常用应用") },
                    secondaryLabel = {
                        Text(if (pinnedCount == 0) "点击固定快捷应用" else "已固定 $pinnedCount 个应用")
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
                    Text("引擎与诊断")
                }
            }

            item {
                val dismissKey = remember(refreshKey) { KeyMap.getSidebarDismissKeyApp(ctx) }
                FilledTonalButton(
                    onClick = onOpenHooks,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("引擎与收回键设置") },
                    secondaryLabel = { Text("收回键：${dismissKey.label} · 流光与豆荚开关") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = onOpenAbout,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Star, contentDescription = null) },
                    label = { Text("开发者详情") },
                    secondaryLabel = { Text("酷安 @雪糕Ovo · 版本与声明") }
                )
            }
        }
    }

    SuccessConfirmationDialog(
        visible = successMsg != null,
        onDismissRequest = { successMsg = null },
        curvedText = { confirmationDialogCurvedText(successMsg.orEmpty(), curvedStyle) }
    )
}
