package dev.watchtweaks.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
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
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TitleCard
import androidx.wear.compose.material3.confirmationDialogCurvedText
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import dev.watchtweaks.KeyMap
import dev.watchtweaks.WatchTweaksStatus
import dev.watchtweaks.ui.layout.rememberWearListPadding

private val TAP_WINDOWS = listOf(250L, 300L, 350L, 400L)

/**
 * WatchTweaks 引擎与侧边栏收回键设置页：
 * 纯粹聚焦「侧边栏 + 按键手势映射 + 桌面图标布局」（文件选择器 / SHM / 日程已统一归入 WatchBetter）。
 */
@Composable
fun HooksStatusScreen(
    refreshKey: Int = 0,
    onOpenConflictPolicy: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)
    val curvedStyle = ConfirmationDialogDefaults.curvedTextStyle

    val moduleActive = WatchTweaksStatus.isModuleActive()
    var engineEnabled by remember { mutableStateOf(KeyMap.isEngineEnabledApp(ctx)) }
    var delaySingle by remember { mutableStateOf(KeyMap.isDelaySingleEnabledApp(ctx)) }
    var tapWindowMs by remember { mutableLongStateOf(KeyMap.tapWindowMsApp(ctx)) }
    var dismissKey by remember { mutableStateOf(KeyMap.getSidebarDismissKeyApp(ctx)) }
    var autoUgs by remember { mutableStateOf(KeyMap.isSidebarAutoUniversalGesturesApp(ctx)) }
    var bpGestureMap by remember { mutableStateOf(KeyMap.getBeanPodGestureMapApp(ctx)) }
    var harmonyLauncher by remember { mutableStateOf(KeyMap.isFeatureEnabledApp(ctx, KeyMap.KEY_HARMONY_LAUNCHER, true)) }
    var harmonyIconPack by remember { mutableStateOf(KeyMap.isFeatureEnabledApp(ctx, KeyMap.KEY_HARMONY_ICON_PACK, true)) }
    var harmonyQuickBar by remember { mutableStateOf(KeyMap.isFeatureEnabledApp(ctx, KeyMap.KEY_HARMONY_QUICKBAR, true)) }
    var streamLightAnim by remember { mutableStateOf(KeyMap.isStreamLightAnimEnabledApp(ctx)) }
    var streamLightPosY by remember { mutableStateOf(KeyMap.getStreamLightPosYApp(ctx)) }
    var streamLightFollowKey by remember { mutableStateOf(KeyMap.isStreamLightFollowKeyApp(ctx)) }
    var streamLightAutoSpeed by remember { mutableStateOf(KeyMap.isStreamLightAutoSpeedApp(ctx)) }
    var streamLightDurMs by remember { mutableStateOf(KeyMap.getStreamLightDurationMsApp(ctx)) }
    val conflictPolicy = remember(refreshKey) { KeyMap.getGestureConflictPolicyApp(ctx) }
    var g3pEnabled by remember { mutableStateOf(KeyMap.isThirdPartyGestureEnabledApp(ctx)) }
    var disableSwipeBack by remember { mutableStateOf(KeyMap.isDisableSwipeBackEnabledApp(ctx)) }
    var successMsg by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(
        scrollState = listState,
        contentPadding = basePadding,
        edgeButton = {
            EdgeButton(
                onClick = {
                    KeyMap.notifyHookSync(ctx)
                    KeyMap.notifyLauncherSync(ctx)
                    successMsg = "配置已同步至系统"
                },
                buttonSize = EdgeButtonSize.Small
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "立即同步",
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
                    Text("引擎与诊断")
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
                    title = { Text("模块职责与状态") },
                    subtitle = {
                        Text(
                            if (moduleActive) {
                                "已激活 · 专注侧边栏 / 按键手势 / 弧形桌面（SHM、日程与文件选择器已移至 Galaxy WatchBetter）"
                            } else {
                                "未激活 · 请在 LSPosed 勾选「系统框架」与「SysUI」并重启"
                            }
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
                    Text("按键与手势引擎")
                }
            }

            item {
                SwitchButton(
                    checked = engineEnabled,
                    onCheckedChange = { enabled ->
                        engineEnabled = enabled
                        KeyMap.setEngineEnabled(ctx, enabled)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("按键手势总开关") },
                    secondaryLabel = { Text(if (engineEnabled) "实时拦截已配置按键与手腕手势" else "全部按键透传系统") }
                )
            }

            item {
                SwitchButton(
                    checked = disableSwipeBack,
                    onCheckedChange = { enabled ->
                        disableSwipeBack = enabled
                        KeyMap.setDisableSwipeBackEnabled(ctx, enabled)
                        successMsg = if (enabled) "已禁用应用内右滑返回" else "已恢复系统右滑返回"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("禁用右滑返回") },
                    secondaryLabel = { Text(if (disableSwipeBack) "已屏蔽应用内左边缘右滑返回 · 保留返回键与表盘侧滑" else "开启后可防止滑动操作误触发右滑返回") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = {
                        val all = KeyMap.SidebarDismissKey.values()
                        val next = all[(all.indexOf(dismissKey) + 1) % all.size]
                        dismissKey = next
                        KeyMap.setSidebarDismissKey(ctx, next)
                        successMsg = "收回键：${next.label}"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Menu, contentDescription = null) },
                    label = { Text("侧边栏收回按键") },
                    secondaryLabel = { Text("${dismissKey.label} · 点按切换") }
                )
            }

            item {
                SwitchButton(
                    checked = autoUgs,
                    onCheckedChange = { enabled ->
                        autoUgs = enabled
                        KeyMap.setSidebarAutoUniversalGestures(ctx, enabled)
                        successMsg = if (enabled) "已启用豌豆荚通用手势控制" else "已关闭豌豆荚通用手势"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("通用手势控制豌豆荚") },
                    secondaryLabel = { Text(if (autoUgs) "双指捏合切项 · 握拳打开 · 摇腕收回" else "点按开启后可用手腕手势操控豆荚") }
                )
            }

            if (autoUgs) {
                item {
                    FilledTonalButton(
                        onClick = {
                            KeyMap.applyUniversalGestureTemplate(ctx)
                            bpGestureMap = KeyMap.getBeanPodGestureMapApp(ctx)
                            successMsg = "已套用通用手势模板"
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                        label = { Text("一键恢复通用手势模板") },
                        secondaryLabel = { Text("捏合下一项 · 敲击打开 · 摆腕上一项 · 摇腕收回") }
                    )
                }

                for (wg in KeyMap.WristGesture.values()) {
                    val curAct = bpGestureMap[wg] ?: KeyMap.BeanPodGestureAction.NONE
                    item(key = "bp_wg_${wg.name}") {
                        FilledTonalButton(
                            onClick = {
                                val all = KeyMap.BeanPodGestureAction.values()
                                val next = all[(all.indexOf(curAct) + 1) % all.size]
                                KeyMap.setBeanPodGestureAction(ctx, wg, next)
                                bpGestureMap = KeyMap.getBeanPodGestureMapApp(ctx)
                                successMsg = "${wg.label} → ${next.label}"
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            label = { Text("豆荚 · ${wg.label}") },
                            secondaryLabel = { Text("${curAct.label}（点按自定义）") }
                        )
                    }
                }
            }

            item {
                SwitchButton(
                    checked = delaySingle,
                    onCheckedChange = { enabled ->
                        delaySingle = enabled
                        KeyMap.setDelaySingleEnabled(ctx, enabled)
                    },
                    enabled = engineEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    label = { Text("单击延迟防误触") },
                    secondaryLabel = { Text("有双击时等待窗口结束再触发单击") }
                )
            }

            item {
                FilledTonalButton(
                    onClick = {
                        val idx = TAP_WINDOWS.indexOfFirst { it >= tapWindowMs }.coerceAtLeast(0)
                        val next = TAP_WINDOWS[(idx + 1) % TAP_WINDOWS.size]
                        tapWindowMs = next
                        KeyMap.setTapWindowMs(ctx, next)
                    },
                    enabled = engineEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.DateRange, contentDescription = null) },
                    label = { Text("连击判定窗口") },
                    secondaryLabel = { Text("${tapWindowMs} ms · 点按切换档位") }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("桌面与豆荚侧边栏")
                }
            }

            item {
                SwitchButton(
                    checked = harmonyLauncher,
                    onCheckedChange = { v ->
                        harmonyLauncher = v
                        KeyMap.setFeatureEnabled(ctx, KeyMap.KEY_HARMONY_LAUNCHER, v)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("弧形模糊手表桌面") },
                    secondaryLabel = { Text("三列弧形蜂窝 / 图文 / 大弧度列表 · 真模糊无顶栏") }
                )
            }

            item {
                SwitchButton(
                    checked = harmonyQuickBar,
                    onCheckedChange = { v ->
                        harmonyQuickBar = v
                        KeyMap.setFeatureEnabled(ctx, KeyMap.KEY_HARMONY_QUICKBAR, v)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("鸿蒙豆荚侧边栏") },
                    secondaryLabel = { Text("纯净无遮罩悬浮豆荚 · 60fps 硬件平滑收回") }
                )
            }

            item {
                SwitchButton(
                    checked = harmonyIconPack,
                    onCheckedChange = { v ->
                        harmonyIconPack = v
                        KeyMap.setFeatureEnabled(ctx, KeyMap.KEY_HARMONY_ICON_PACK, v)
                    },
                    enabled = harmonyLauncher || harmonyQuickBar,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("桌面主题图标包") },
                    secondaryLabel = { Text("澎湃 Watch 5 / 苹果 iOS / 谷歌莫奈 Monet / 原生") }
                )
            }

            item {
                ListSubHeader(
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text("流光亮屏 / 灭屏动画（内嵌版）")
                }
            }

            item {
                SwitchButton(
                    checked = streamLightAnim,
                    onCheckedChange = { v ->
                        streamLightAnim = v
                        KeyMap.setStreamLightAnimEnabled(ctx, v)
                        successMsg = if (v) "已启用流光亮屏/灭屏动画" else "已关闭流光动画"
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("流光亮屏 / 灭屏动效") },
                    secondaryLabel = { Text("内嵌流光启幕光晕 · 100% 保留抬腕亮屏显示") }
                )
            }

            if (streamLightAnim) {
                item {
                    SwitchButton(
                        checked = streamLightFollowKey,
                        onCheckedChange = { v ->
                            streamLightFollowKey = v
                            KeyMap.setStreamLightFollowKey(ctx, v)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                        label = { Text("跟随点亮按键起点") },
                        secondaryLabel = { Text(if (streamLightFollowKey) "按上键从上键亮 · 按下键从下键亮" else "固定使用下方预设起点") }
                    )
                }

                if (!streamLightFollowKey) {
                    item {
                        val posLabel = when {
                            streamLightPosY <= 0.36f -> "上键位置 (30%)"
                            streamLightPosY >= 0.64f -> "下键位置 (70%)"
                            else -> "右侧居中 (50%)"
                        }
                        FilledTonalButton(
                            onClick = {
                                val next = when {
                                    streamLightPosY <= 0.36f -> 0.50f
                                    streamLightPosY >= 0.64f -> 0.30f
                                    else -> 0.70f
                                }
                                streamLightPosY = next
                                KeyMap.setStreamLightPosY(ctx, next)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .transformedHeight(this, transformationSpec),
                            transformation = SurfaceTransformation(transformationSpec),
                            icon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            label = { Text("流光发散起点") },
                            secondaryLabel = { Text("$posLabel · 点按切换") }
                        )
                    }
                }

                item {
                    val speedPresets = listOf(650, 850, 1100, 1400, 1750, 2100)
                    val speedLabel = when {
                        streamLightDurMs <= 720 -> "偏快 (${streamLightDurMs}ms)"
                        streamLightDurMs <= 950 -> "流畅 (${streamLightDurMs}ms)"
                        streamLightDurMs <= 1220 -> "优雅 (${streamLightDurMs}ms)"
                        streamLightDurMs <= 1550 -> "舒缓 (${streamLightDurMs}ms)"
                        streamLightDurMs <= 1900 -> "慢享 (${streamLightDurMs}ms)"
                        else -> "极慢 (${streamLightDurMs}ms)"
                    }
                    FilledTonalButton(
                        onClick = {
                            val idx = speedPresets.indexOfFirst { it >= streamLightDurMs }.coerceAtLeast(0)
                            val next = speedPresets[(idx + 1) % speedPresets.size]
                            streamLightAutoSpeed = false
                            streamLightDurMs = next
                            KeyMap.setStreamLightAutoSpeed(ctx, false)
                            KeyMap.setStreamLightDurationMs(ctx, next)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.DateRange, contentDescription = null) },
                        label = { Text("流光动画时长（手动）") },
                        secondaryLabel = { Text("$speedLabel · 亮/灭屏同步调节") }
                    )
                }

                item {
                    FilledTonalButton(
                        onClick = {
                            dev.watchtweaks.StreamingLightAnimHook.requestPreview(ctx, "both")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .transformedHeight(this, transformationSpec),
                        transformation = SurfaceTransformation(transformationSpec),
                        icon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                        label = { Text("预览流光灭屏与亮屏") },
                        secondaryLabel = { Text("GPU 硬件加速 60fps 即时演示") }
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
                    Text("手势冲突与三方音乐适配")
                }
            }

            item {
                FilledTonalButton(
                    onClick = onOpenConflictPolicy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.Build, contentDescription = null) },
                    label = { Text("手势冲突策略") },
                    secondaryLabel = { Text("${conflictPolicy.label} · 点按进入选择") }
                )
            }

            item {
                SwitchButton(
                    checked = g3pEnabled,
                    onCheckedChange = { v ->
                        g3pEnabled = v
                        KeyMap.setThirdPartyGestureEnabled(ctx, v)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    icon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    label = { Text("三方应用系统手势") },
                    secondaryLabel = { Text("云腕音乐等支持双指捏合播放/暂停与摇腕切歌") }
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
