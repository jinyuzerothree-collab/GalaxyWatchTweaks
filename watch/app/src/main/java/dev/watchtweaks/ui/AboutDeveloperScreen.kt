package dev.watchtweaks.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.AppCard
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.AppCard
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
import dev.watchtweaks.AppEntry
import dev.watchtweaks.Apps
import dev.watchtweaks.KeyMap
import dev.watchtweaks.ui.layout.rememberWearListPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 开发者详情页（手表端）：图标、名称、当前版本、酷安 @雪糕Ovo、24 小时学习交流声明。
 */
@Composable
fun AboutDeveloperScreen() {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = false)

    val versionName = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty().ifBlank { "2.9.0" }
    }
    val appIcon: Bitmap? = remember {
        runCatching { ctx.applicationInfo.loadIcon(ctx.packageManager).toBitmap(128, 128) }.getOrNull()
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
                ) { Text("开发者详情") }
            }

            item {
                AppCard(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    appImage = {
                        if (appIcon != null) {
                            Image(
                                bitmap = appIcon.asImageBitmap(),
                                contentDescription = "应用图标",
                                modifier = Modifier.size(24.dp).clip(CircleShape)
                            )
                        } else {
                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                    },
                    appName = { Text("v$versionName") },
                    title = {
                        Text("Galaxy WatchTweaks", fontWeight = FontWeight.Bold)
                    }
                ) {
                    Text("开发者：酷安 @雪糕Ovo")
                }
            }

            item {
                TitleCard(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    title = { Text("使用声明") }
                ) {
                    Text("仅学习交流，请在下载后 24 小时删除。")
                }
            }

            item {
                FilledTonalButton(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text("开源与发布说明") },
                    secondaryLabel = { Text("本地自用含星屿图标包；公开构建传入 -PexcludePersonalIcons=true 可自动剥离") }
                )
            }
            item { Spacer(Modifier.height(10.dp)) }
        }
    }
}

/**
 * 第三方应用支持系统手势的多选应用列表（默认包含 `云腕音乐 com.cloudwrist.music`）。
 */
@Composable
fun ThirdPartyGestureAppsScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val listState = rememberTransformingLazyColumnState()
    val transformationSpec = rememberTransformationSpec()
    val basePadding = rememberWearListPadding(hasEdgeButton = true)

    var allApps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var selected by remember { mutableStateOf(KeyMap.getThirdPartyGesturePkgsApp(ctx)) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            Apps.launchableEntries(ctx, includeSelf = false)
        }
        allApps = loaded
        selected = KeyMap.getThirdPartyGesturePkgsApp(ctx)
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
                ) { Text("支持系统手势的应用") }
            }
            item {
                ListSubHeader(
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec)
                ) {
                    Text(if (loading) "正在加载…" else "已勾选 ${selected.size} 个（双指互捏播放/暂停 · 摇腕切歌）")
                }
            }
            items(allApps, key = { it.packageName }) { app ->
                val checked = app.packageName in selected
                SwitchButton(
                    checked = checked,
                    onCheckedChange = { on ->
                        val next = selected.toMutableSet()
                        if (on) next.add(app.packageName) else next.remove(app.packageName)
                        selected = next
                        KeyMap.setThirdPartyGesturePkgsApp(ctx, next)
                    },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, transformationSpec),
                    transformation = SurfaceTransformation(transformationSpec),
                    label = { Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                )
            }
        }
    }
}
