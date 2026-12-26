package dev.watchtweaks.phone

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * WatchTweaks 手机端伴侣 v2.0（三星 One UI 7/8 全面屏无白条重构版）：
 * - 100% 沉浸全面屏透明状态栏与透明底部小白条（零白条留白/截断）；
 * - 柔和灰底 + 纯白 26dp 圆角浮卡 + 悬浮磨砂胶囊导航栏；
 * - 完整同步：星环聚合/弧形蜂窝/图文/大弧度列表、通用手势模板与自定义、逐应用通用光感适配图标、自定义 ZIP 图标包。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        @Suppress("DEPRECATION")
        run {
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
        }

        super.onCreate(savedInstanceState)
        requestNecessaryPermissions()
        PhoneLinkService.start(this)

        setContent {
            val isDark = isSystemInDarkTheme()
            val scheme = if (isDark) {
                darkColorScheme(
                    primary = Color(0xFF3AA8FF),
                    onPrimary = Color(0xFF03233E),
                    secondary = Color(0xFF2CE08B),
                    background = Color(0xFF000000),
                    surface = Color(0xFF17191D),
                    surfaceVariant = Color(0xFF242830),
                    outline = Color(0xFF2C313A),
                    onBackground = Color(0xFFF5F7FA),
                    onSurface = Color(0xFFF5F7FA),
                    onSurfaceVariant = Color(0xFF9BA4B0)
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF1B7DF2),
                    onPrimary = Color.White,
                    secondary = Color(0xFF12B870),
                    background = Color(0xFFF2F3F5),
                    surface = Color(0xFFFFFFFF),
                    surfaceVariant = Color(0xFFE9ECEF),
                    outline = Color(0xFFE5E7EB),
                    onBackground = Color(0xFF111317),
                    onSurface = Color(0xFF111317),
                    onSurfaceVariant = Color(0xFF6B7280)
                )
            }
            MaterialTheme(colorScheme = scheme) {
                WatchTweaksPhoneApp(onRequestPerms = { requestNecessaryPermissions() })
            }
        }
    }

    private fun requestNecessaryPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (perms.isNotEmpty()) {
            requestPermissions(perms.toTypedArray(), 3001)
        }
    }
}

private data class EditingSlot(
    val slotKey: String,
    val page: String,
    val title: String,
    val isWrist: Boolean
)

@Composable
private fun WatchTweaksPhoneApp(onRequestPerms: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by PhoneLinkHub.state.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var installedPhonePacks by remember { mutableStateOf<List<InstalledIconPackInfo>>(emptyList()) }
    var editingSlot by remember { mutableStateOf<EditingSlot?>(null) }
    var showDeveloperAbout by remember { mutableStateOf(false) }
    var sidebarDismissPromptSlot by remember { mutableStateOf<EditingSlot?>(null) }
    var pendingWakeSlot by remember { mutableStateOf<Pair<EditingSlot, String>?>(null) }
    var pendingConflictSlot by remember { mutableStateOf<Pair<EditingSlot, String>?>(null) }

    LaunchedEffect(Unit) {
        installedPhonePacks = withContext(Dispatchers.IO) {
            IconPackExtractor.scanInstalledIconPacks(ctx)
        }
    }

    LaunchedEffect(state.toastSeq) {
        if (state.toastSeq > 0 && state.lastToast.isNotBlank()) {
            Toast.makeText(ctx, state.lastToast, Toast.LENGTH_SHORT).show()
        }
    }

    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busyMessage = "正在解析并优化压缩包图标…"
            val fileName = queryDisplayName(ctx, uri) ?: "custom_pack.zip"
            val built = withContext(Dispatchers.IO) {
                IconPackExtractor.importZipFromUri(ctx, uri, fileName)
            }
            if (built == null) {
                busyMessage = null
                Toast.makeText(ctx, "压缩包中未检测到有效 PNG/WebP 图标", Toast.LENGTH_LONG).show()
                return@launch
            }
            busyMessage = "正在蓝牙推送「${built.packName}」(${built.iconCount} 枚)…"
            PhoneLinkHub.pushIconPackZip(built.packId, built.packName, built.zipBytes, activate = true) { _, msg ->
                scope.launch {
                    busyMessage = null
                    Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val tabTitle = when (tab) {
        0 -> "桌面与图标"
        1 -> "按键与手势"
        else -> "豆荚侧边栏"
    }

    // 100% 全面屏画布延伸至透明状态栏与透明小白条后方（彻底无底部白条区块）
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // One UI 7/8 轻盈顶栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Galaxy WatchTweaks · $tabTitle",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (state.connected) "直连 ${state.watchModel} · 独立蓝牙通道" else state.statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.connected) Color(0xFF16A34A) else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    modifier = Modifier.size(42.dp)
                ) {
                    IconButton(onClick = {
                        onRequestPerms()
                        PhoneLinkService.start(ctx)
                        PhoneLinkHub.requestState()
                        Toast.makeText(ctx, "已刷新与手表直连状态", Toast.LENGTH_SHORT).show()
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新", modifier = Modifier.size(20.dp))
                    }
                }
            }

            if (!busyMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primary
                ) {
                    Text(
                        text = busyMessage!!,
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                when (tab) {
                    0 -> LauncherAndIconsTab(
                        state = state,
                        installedPhonePacks = installedPhonePacks,
                        onPickZip = { zipPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        onPushInstalledPack = { pack ->
                            scope.launch {
                                busyMessage = "正在提取「${pack.label}」图标…"
                                val built = withContext(Dispatchers.IO) {
                                    IconPackExtractor.extractInstalledPackToZip(ctx, pack)
                                }
                                if (built == null) {
                                    busyMessage = null
                                    Toast.makeText(ctx, "未在该图标包内找到 appfilter 图标映射", Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                busyMessage = "正在推送「${built.packName}」(${built.iconCount} 枚)…"
                                PhoneLinkHub.pushIconPackZip(built.packId, built.packName, built.zipBytes, activate = true) { _, msg ->
                                    scope.launch {
                                        busyMessage = null
                                        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        },
                        onRescanPacks = {
                            scope.launch {
                                installedPhonePacks = withContext(Dispatchers.IO) {
                                    IconPackExtractor.scanInstalledIconPacks(ctx)
                                }
                                Toast.makeText(ctx, "发现 ${installedPhonePacks.size} 个手机图标包", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                    1 -> KeysAndGesturesTab(state = state, onOpenPicker = { editingSlot = it })
                    else -> DockAndSystemTab(state = state, onOpenAbout = { showDeveloperAbout = true })
                }
            }
        }

        // 悬浮 One UI 磨砂白胶囊导航栏（留出透明小白条全屏延伸，绝不截断底栏）
        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp),
            shape = RoundedCornerShape(999.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
            shadowElevation = 8.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val navTabs = listOf(
                    Triple(0, "桌面", Icons.Default.Home),
                    Triple(1, "手势", Icons.Default.Edit),
                    Triple(2, "豆荚", Icons.Default.Menu)
                )
                navTabs.forEach { (idx, label, icon) ->
                    val sel = tab == idx
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { tab = idx }
                            .padding(horizontal = 18.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = label,
                            tint = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        if (sel) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeveloperAbout) {
        val ver = remember {
            runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty().ifBlank { "2.5.0" }
        }
        AlertDialog(
            onDismissRequest = { showDeveloperAbout = false },
            title = { Text("开发者详情", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Galaxy WatchTweaks", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("当前版本：v$ver", fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("开发者：酷安 @雪糕Ovo", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    Text(
                        "仅学习交流，请在下载后 24 小时删除。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showDeveloperAbout = false }) {
                    Text("知道了")
                }
            }
        )
    }

    val slot = editingSlot
    if (slot != null) {
        ActionPickerDialog(
            slot = slot,
            state = state,
            onDismiss = { editingSlot = null },
            onSelectAction = { newVal ->
                val isUnbinding = newVal == null || newVal == "__NONE__"
                if (slot.isWrist && !isUnbinding && newVal != null) {
                    val gestureCode = slot.slotKey.substringAfterLast('|')
                    val spots = PhoneLinkHub.detectConflictSpots(slot.page, gestureCode, state.systemUgsActive)
                    editingSlot = null
                    if (spots.isNotEmpty()) {
                        pendingConflictSlot = slot to newVal
                    } else if (slot.page == "SCREEN_OFF" || newVal == "wake_screen" || newVal == "screen_toggle") {
                        pendingWakeSlot = slot to newVal
                    } else {
                        val nextMap = LinkedHashMap(state.keymap)
                        nextMap[slot.slotKey] = newVal
                        PhoneLinkHub.updateKeymap(keymap = nextMap)
                        if (newVal == "sidebar") sidebarDismissPromptSlot = slot
                    }
                    return@ActionPickerDialog
                }
                val nextMap = LinkedHashMap(state.keymap)
                if (newVal == null) nextMap.remove(slot.slotKey) else nextMap[slot.slotKey] = newVal
                PhoneLinkHub.updateKeymap(keymap = nextMap)
                val boundSlot = slot
                editingSlot = null
                if (newVal == "sidebar") sidebarDismissPromptSlot = boundSlot
            }
        )
    }

    val conflictWarn = pendingConflictSlot
    if (conflictWarn != null) {
        val (cSlot, cAct) = conflictWarn
        val gestureCode = cSlot.slotKey.substringAfterLast('|')
        val spots = remember(cSlot.page, gestureCode, state.systemUgsActive) {
            PhoneLinkHub.detectConflictSpots(cSlot.page, gestureCode, state.systemUgsActive)
        }
        var draftRules by remember(cSlot.slotKey, cAct) {
            val init = LinkedHashMap(state.gestureConflictRules)
            for (spot in spots) {
                val rk = PhoneLinkHub.conflictRuleKey(gestureCode, spot.code)
                if (rk !in init) init[rk] = if (spot.defaultCustom) "custom" else "system"
            }
            mutableStateOf<Map<String, String>>(init)
        }
        AlertDialog(
            onDismissRequest = { pendingConflictSlot = null },
            title = { Text("发现 ${spots.size} 处冲突 · 请逐项决定", fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            "仅列出当前页面真实重叠的系统手势场景，逐项决定后将永久记住，不会每次触发都弹窗：",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(spots) { spot ->
                        val rk = PhoneLinkHub.conflictRuleKey(gestureCode, spot.code)
                        val cur = draftRules[rk] ?: if (spot.defaultCustom) "custom" else "system"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(spot.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(spot.systemDesc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = cur == "system",
                                    onClick = {
                                        val next = LinkedHashMap(draftRules)
                                        next[rk] = "system"
                                        draftRules = next
                                    },
                                    label = { Text(if (!spot.defaultCustom) "交给系统（推荐）" else "交给系统", fontSize = 12.sp) }
                                )
                                FilterChip(
                                    selected = cur == "custom",
                                    onClick = {
                                        val next = LinkedHashMap(draftRules)
                                        next[rk] = "custom"
                                        draftRules = next
                                    },
                                    label = { Text(if (spot.defaultCustom) "执行自定义（推荐）" else "执行自定义", fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val mergedRules = LinkedHashMap(state.gestureConflictRules)
                    mergedRules.putAll(draftRules)
                    pendingConflictSlot = null
                    if (cSlot.page == "SCREEN_OFF" || cAct == "wake_screen" || cAct == "screen_toggle") {
                        PhoneLinkHub.updateKeymap(gestureConflictRules = mergedRules)
                        pendingWakeSlot = cSlot to cAct
                    } else {
                        val nextMap = LinkedHashMap(state.keymap)
                        nextMap[cSlot.slotKey] = cAct
                        PhoneLinkHub.updateKeymap(keymap = nextMap, gestureConflictRules = mergedRules)
                        if (cAct == "sidebar") sidebarDismissPromptSlot = cSlot
                    }
                }) { Text("保存逐项决定") }
            },
            dismissButton = {
                TextButton(onClick = { pendingConflictSlot = null }) { Text("取消") }
            }
        )
    }

    val liveConflict = state.pendingConflict
    if (liveConflict != null) {
        AlertDialog(
            onDismissRequest = {
                PhoneLinkHub.resolveConflict(liveConflict.requestId, "system")
            },
            title = { Text("手表手势冲突 · ${liveConflict.gestureLabel}", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "手表当前处于【${liveConflict.conflictReason}】，请选择本次处理方式（点击后手表立即执行）：",
                        fontSize = 14.sp
                    )
                    DialogOption("交给系统处理", "立即放行三星原生手势（接听/静音/关闭提醒）") {
                        PhoneLinkHub.resolveConflict(liveConflict.requestId, "system")
                    }
                    DialogOption("执行自定义：${liveConflict.actionLabel}", "立即在手表触发你的自定义绑定动作") {
                        PhoneLinkHub.resolveConflict(liveConflict.requestId, "custom")
                    }
                    DialogOption("以后都系统优先", "执行本次系统手势，并切为「系统场景优先」") {
                        PhoneLinkHub.resolveConflict(liveConflict.requestId, "always_system")
                    }
                    DialogOption("以后都自定义覆盖", "执行本次自定义动作，并切为「始终自定义覆盖」") {
                        PhoneLinkHub.resolveConflict(liveConflict.requestId, "always_custom")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    PhoneLinkHub.resolveConflict(liveConflict.requestId, "system")
                }) { Text("放行系统") }
            }
        )
    }

    val wakeWarn = pendingWakeSlot
    if (wakeWarn != null) {
        AlertDialog(
            onDismissRequest = { pendingWakeSlot = null },
            title = { Text("息屏手势耗电提醒", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "在「息屏时」绑定手势或启用「手势亮屏」会在手表息屏期间保持手势传感器监听，可能增加日常耗电（原有抬腕亮屏功能不受影响）。确认启用吗？",
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(onClick = {
                    val (wSlot, act) = wakeWarn
                    val nextMap = LinkedHashMap(state.keymap)
                    nextMap[wSlot.slotKey] = act
                    PhoneLinkHub.updateKeymap(keymap = nextMap)
                    pendingWakeSlot = null
                }) { Text("确认启用") }
            },
            dismissButton = {
                TextButton(onClick = { pendingWakeSlot = null }) { Text("取消") }
            }
        )
    }

    val promptSlot = sidebarDismissPromptSlot
    if (promptSlot != null) {
        val isTopTrigger = promptSlot.slotKey.contains("|TOP|")
        val recommendedCode = if (isTopTrigger) "bottom" else "top"
        val recommendedLabel = if (recommendedCode == "top") "上键（主页/电源键）" else "下键（返回键）"
        AlertDialog(
            onDismissRequest = { sidebarDismissPromptSlot = null },
            title = { Text("设置侧边栏收回按键", fontWeight = FontWeight.Bold) },
            text = { Text("已将「${promptSlot.title}」设为唤出侧边栏，建议用【$recommendedLabel】收回以防冲突：", fontSize = 14.sp) },
            confirmButton = {
                Button(onClick = {
                    PhoneLinkHub.updateKeymap(sidebarDismissKey = recommendedCode)
                    sidebarDismissPromptSlot = null
                }) { Text("设为$recommendedLabel") }
            },
            dismissButton = {
                TextButton(onClick = {
                    PhoneLinkHub.updateKeymap(sidebarDismissKey = "same")
                    sidebarDismissPromptSlot = null
                }) { Text("点空白/再按") }
            }
        )
    }
}

@Composable
private fun OneUiCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            content()
        }
    }
}

@Composable
private fun ConnectionBanner(state: WatchRemoteState) {
    OneUiCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        (if (state.connected) Color(0xFF16A34A) else Color(0xFFF59E0B)).copy(alpha = 0.14f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (state.connected) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (state.connected) Color(0xFF16A34A) else Color(0xFFD97706),
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (state.connected) "手表直连在线 (${state.watchModel})" else "等待手表 WatchTweaks 连接",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = if (state.connected) {
                        "LSPosed: ${if (state.moduleActive) "已激活" else "未激活"} · 独立通道实时热同步"
                    } else {
                        "在手表打开 Galaxy WatchTweaks 点一下「独立手机直连」即可秒连"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (state.connected) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { PhoneLinkHub.execActionOnWatch("sidebar") },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Menu, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("远程测试豆荚", fontSize = 12.5.sp)
                }
                OutlinedButton(
                    onClick = { PhoneLinkHub.execActionOnWatch("flashlight") },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("远程手电筒", fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
private fun LauncherAndIconsTab(
    state: WatchRemoteState,
    installedPhonePacks: List<InstalledIconPackInfo>,
    onPickZip: () -> Unit,
    onPushInstalledPack: (InstalledIconPackInfo) -> Unit,
    onRescanPacks: () -> Unit
) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { ConnectionBanner(state) }

        item {
            OneUiCard {
                SectionTitle("手表桌面形态（均支持长按拖动排序与删除）")
                SwitchRow(
                    title = "启用自定义弧形桌面",
                    subtitle = "接管上滑抽屉 · 无顶底横栏 · 长按可拖动排序/删除/换图标",
                    checked = state.launcherEnabled,
                    onCheckedChange = { PhoneLinkHub.updateLauncher(launcherEnabled = it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                SwitchRow(
                    title = "实时毛玻璃背景模糊",
                    subtitle = "表盘色彩柔透浮现，关闭后为深色半透明底",
                    checked = state.blur,
                    onCheckedChange = { PhoneLinkHub.updateLauncher(blur = it) }
                )

                val layouts = listOf(
                    Triple("radial", "星环聚合（6+1 圆环）", "紧密大图标 6+1 聚拢 + 底部 7 彩点聚合按钮直达列表"),
                    Triple("honeycomb", "弧形蜂窝（三列竖滚）", "3-4 交错弧形蜂窝 + 底部 7 彩点聚合按钮"),
                    Triple("list", "大弧度列表", "大幅度圆弧大图标+名称 · 真模糊无横栏")
                )
                layouts.forEach { (code, label, sub) ->
                    SelectableRow(
                        title = label,
                        subtitle = sub,
                        selected = state.layout == code,
                        onClick = { PhoneLinkHub.updateLauncher(layout = code) }
                    )
                }

                if (state.layout != "list") {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    SwitchRow(
                        title = if (state.showLabels) "有字模式（显示应用名称）" else "无字模式（纯净图标）",
                        subtitle = "同时作用于星环聚合与弧形蜂窝布局",
                        checked = state.showLabels,
                        onCheckedChange = { PhoneLinkHub.updateLauncher(showLabels = it) }
                    )
                }

                Text("桌面自定义背景颜色", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PhoneLinkHub.BG_COLOR_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = state.bgColor == preset.colorInt,
                            onClick = { PhoneLinkHub.updateLauncher(bgColor = preset.colorInt) },
                            leadingIcon = {
                                val sw = if (preset.colorInt == 0) Color(0xFF0A0E16) else Color(preset.colorInt)
                                Box(
                                    modifier = Modifier
                                        .size(14.dp)
                                        .clip(CircleShape)
                                        .background(sw)
                                )
                            },
                            label = { Text(preset.name, fontSize = 12.sp) }
                        )
                    }
                }

                Text("表圈/滚动震动手感", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("off" to "关闭", "system" to "系统", "light" to "轻柔", "standard" to "标准", "strong" to "强劲")
                        .forEach { (code, name) ->
                            FilterChip(
                                selected = state.rotaryHaptic == code,
                                onClick = { PhoneLinkHub.updateLauncher(rotaryHaptic = code) },
                                label = { Text(name, fontSize = 12.sp) }
                            )
                        }
                }
            }
        }

        item {
            OneUiCard {
                SectionTitle("真实开源图标包（保留原标尺寸 · 不裁剪放大）")
                SwitchRow(
                    title = "自动适配未收录图标",
                    subtitle = "开启后未收录软件自动套用当前主题配套圆标，彻底告别违和方块",
                    checked = state.autoAdaptIcons,
                    onCheckedChange = { PhoneLinkHub.updateLauncher(autoAdaptIcons = it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                PhoneLinkHub.BUILTIN_PACKS.forEach { pack ->
                    SelectableRow(
                        title = pack.name,
                        subtitle = pack.subtitle,
                        selected = state.activePack == pack.id,
                        onClick = { PhoneLinkHub.updateLauncher(activePack = pack.id) }
                    )
                }
            }
        }

        if (state.installedApps.isNotEmpty()) {
            item {
                OneUiCard {
                    SectionTitle("单应用通用图标适配（点按切换：跟随主题 / 通用光感框 / 原生）")
                    state.installedApps.take(24).forEach { app ->
                        val curSpec = state.customIcons[app.pkg].orEmpty()
                        val modeText = when (curSpec) {
                            "adaptive" -> "通用光感适配框"
                            "native" -> "系统原生原标"
                            "" -> "跟随主题（自动去重）"
                            else -> "自选：${curSpec.substringAfterLast(':')}"
                        }
                        SelectableRow(
                            title = app.label,
                            subtitle = modeText,
                            selected = curSpec.isNotEmpty(),
                            onClick = {
                                val nextSpec = when (curSpec) {
                                    "" -> "adaptive"
                                    "adaptive" -> "native"
                                    else -> null
                                }
                                PhoneLinkHub.setAppCustomIcon(app.pkg, nextSpec)
                            }
                        )
                    }
                }
            }
        }

        if (state.customPacks.isNotEmpty()) {
            item {
                OneUiCard {
                    SectionTitle("手表已装自定义图标包 (${state.customPacks.size})")
                    state.customPacks.forEach { cp ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (state.activePack == cp.id) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                )
                                .clickable { PhoneLinkHub.updateLauncher(activePack = cp.id) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cp.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text(cp.subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (state.activePack == cp.id) {
                                Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { PhoneLinkHub.deleteCustomPack(cp.id) }) {
                                Icon(Icons.Default.Delete, "删除", tint = Color(0xFFEF4444))
                            }
                        }
                    }
                }
            }
        }

        item {
            OneUiCard {
                SectionTitle("从手机导入 / 提取第三方图标包")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onPickZip,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("导入本地 ZIP 图标包")
                    }
                    OutlinedButton(onClick = onRescanPacks, shape = RoundedCornerShape(999.dp)) {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                    }
                }
                Text(
                    text = if (installedPhonePacks.isEmpty()) "未检测到手机已装图标包 APK（支持 Nova/ADW 规范）"
                    else "检测到 ${installedPhonePacks.size} 个手机图标包（点按一键提取推送至手表）：",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                installedPhonePacks.forEach { pack ->
                    SelectableRow(
                        title = pack.label,
                        subtitle = pack.packageName,
                        selected = false,
                        onClick = { onPushInstalledPack(pack) }
                    )
                }
            }
        }
    }
}

@Composable
private fun KeysAndGesturesTab(
    state: WatchRemoteState,
    onOpenPicker: (EditingSlot) -> Unit
) {
    var selectedPage by remember { mutableStateOf("GLOBAL") }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { ConnectionBanner(state) }

        // 1) 豆荚通用手势控制模板 + 逐手势自定义卡
        item {
            OneUiCard {
                SectionTitle("豌豆荚通用手势控制（模板 + 逐项自定义）")
                SwitchRow(
                    title = "采用通用手势逻辑控制豌豆荚",
                    subtitle = "豆荚展开时直接由手表硬件手腕手势驱动切换/打开/收回",
                    checked = state.sidebarAutoUgs,
                    onCheckedChange = { PhoneLinkHub.updateKeymap(sidebarAutoUgs = it) }
                )
                Button(
                    onClick = { PhoneLinkHub.updateKeymap(applyUniversalTemplate = true) },
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Star, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("一键套用三星通用手势模板")
                }
                if (state.sidebarAutoUgs) {
                    PhoneLinkHub.WRIST_GESTURES.forEach { (code, label, _) ->
                        val curAct = state.beanPodGestureMap[code] ?: "none"
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(label, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                PhoneLinkHub.BEANPOD_GESTURE_ACTIONS.forEach { (actCode, actLabel) ->
                                    FilterChip(
                                        selected = curAct == actCode,
                                        onClick = {
                                            val next = LinkedHashMap(state.beanPodGestureMap)
                                            next[code] = actCode
                                            PhoneLinkHub.updateKeymap(beanPodGestureMap = next)
                                        },
                                        label = { Text(actLabel, fontSize = 11.5.sp) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 2) 按键总引擎设置 + 系统手势冲突策略
        item {
            OneUiCard {
                SectionTitle("物理按键与手势总引擎")
                SwitchRow(
                    title = "按键与手势总引擎",
                    subtitle = "关闭后所有实体键与手腕手势透传系统默认",
                    checked = state.engineEnabled,
                    onCheckedChange = { PhoneLinkHub.updateKeymap(engineEnabled = it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Text("系统手势冲突策略", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "system_first" to "优先系统场景",
                        "per_spot" to "按场景逐项",
                        "always_custom" to "优先自定义"
                    ).forEach { (code, lbl) ->
                        FilterChip(
                            selected = state.gestureConflictPolicy == code || (code == "per_spot" && state.gestureConflictPolicy == "ask_user"),
                            onClick = { PhoneLinkHub.updateKeymap(gestureConflictPolicy = code) },
                            label = { Text(lbl, fontSize = 11.5.sp) }
                        )
                    }
                }
                SwitchRow(
                    title = "第三方应用系统手势（音乐/实时窗）",
                    subtitle = "默认支持云腕音乐：双指互捏播放/暂停、摇腕下一曲",
                    checked = state.gesture3pEnabled,
                    onCheckedChange = { PhoneLinkHub.updateKeymap(gesture3pEnabled = it) }
                )
                SwitchRow(
                    title = "云腕音乐触摸表圈调音量",
                    subtitle = "沿手表表圈滑动平滑增减媒体音量",
                    checked = state.cloudWristBezelVolume,
                    onCheckedChange = { PhoneLinkHub.updateKeymap(cloudWristBezelVolume = it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                val activeConflicts = remember(state.keymap, state.systemUgsActive) {
                    PhoneLinkHub.collectAllActiveConflicts(state.keymap, state.systemUgsActive)
                }
                Text(
                    if (activeConflicts.isEmpty()) "系统手势冲突逐项决定（当前零冲突）"
                    else "系统手势冲突逐项决定（已检测 ${activeConflicts.size} 处）",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (activeConflicts.isEmpty()) Color(0xFF16A34A) else MaterialTheme.colorScheme.primary
                )
                if (activeConflicts.isEmpty()) {
                    Text(
                        "你当前绑定的手势与三星系统零冲突（例如仅在「息屏时」绑定双指互捏亮屏，不会干扰亮屏时的来电、闹钟、相机或媒体操控）。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    activeConflicts.forEach { (gestureCode, spot) ->
                        val rk = PhoneLinkHub.conflictRuleKey(gestureCode, spot.code)
                        val cur = state.gestureConflictRules[rk] ?: if (spot.defaultCustom) "custom" else "system"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "${PhoneLinkHub.wristLabel(gestureCode)} · ${spot.label}",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.5.sp
                            )
                            Text(
                                spot.systemDesc,
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = cur == "system",
                                    onClick = {
                                        val next = LinkedHashMap(state.gestureConflictRules)
                                        next[rk] = "system"
                                        PhoneLinkHub.updateKeymap(gestureConflictRules = next)
                                    },
                                    label = { Text("交给系统", fontSize = 12.sp) }
                                )
                                FilterChip(
                                    selected = cur == "custom",
                                    onClick = {
                                        val next = LinkedHashMap(state.gestureConflictRules)
                                        next[rk] = "custom"
                                        PhoneLinkHub.updateKeymap(gestureConflictRules = next)
                                    },
                                    label = { Text("执行自定义", fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                SwitchRow(
                    title = "单击延迟防误触",
                    subtitle = "已配双击时等待连击窗口结束再触发单击",
                    checked = state.delaySingle,
                    onCheckedChange = { PhoneLinkHub.updateKeymap(delaySingle = it) }
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("连击窗口：", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    listOf(250L, 300L, 350L, 400L).forEach { ms ->
                        FilterChip(
                            selected = state.tapWindowMs == ms,
                            onClick = { PhoneLinkHub.updateKeymap(tapWindowMs = ms) },
                            label = { Text("${ms}ms", fontSize = 11.5.sp) }
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PhoneLinkHub.PAGES.forEach { (code, label) ->
                    FilterChip(
                        selected = selectedPage == code,
                        onClick = { selectedPage = code },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }
        }

        if (selectedPage == "SCREEN_OFF") {
            item {
                OneUiCard {
                    Text(
                        "息屏 / AOD 待机专属页面",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        "本页独立生效、绝不继承「全局通用」映射，也不会干扰亮屏日常操作；适合单独绑定「点亮屏幕（亮屏）」或息屏快捷启动手势。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        val pageInheritsGlobal = selectedPage != "GLOBAL" && selectedPage != "SCREEN_OFF"

        item {
            OneUiCard {
                SectionTitle("手腕与掌覆手势唤起映射")
                PhoneLinkHub.WRIST_GESTURES.forEach { (code, label, sub) ->
                    val slotKey = "W|$selectedPage|$code"
                    val desc = describeSlot(state, slotKey, "W|GLOBAL|$code", pageInheritsGlobal)
                    SlotItemRow(
                        title = label,
                        subtitle = "$desc · $sub",
                        bound = !desc.startsWith("系统默认"),
                        onClick = { onOpenPicker(EditingSlot(slotKey, selectedPage, "$label（手势）", isWrist = true)) }
                    )
                }
            }
        }

        val keys = listOf("TOP" to "上键（主页/电源）", "BOTTOM" to "下键（返回）")
        val triggers = listOf("SINGLE" to "单击", "DOUBLE" to "双击", "TRIPLE" to "三击", "LONG" to "长按")
        items(keys) { (keyCode, keyLabel) ->
            OneUiCard {
                SectionTitle(keyLabel)
                triggers.forEach { (trigCode, trigLabel) ->
                    val slotKey = "$selectedPage|$keyCode|$trigCode"
                    val globalKey = "GLOBAL|$keyCode|$trigCode"
                    val desc = describeSlot(state, slotKey, globalKey, pageInheritsGlobal)
                    SlotItemRow(
                        title = "${keyLabel.take(2)}$trigLabel",
                        subtitle = desc,
                        bound = !desc.startsWith("系统默认"),
                        onClick = { onOpenPicker(EditingSlot(slotKey, selectedPage, "${keyLabel.take(2)}$trigLabel", isWrist = false)) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DockAndSystemTab(state: WatchRemoteState, onOpenAbout: () -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { ConnectionBanner(state) }

        item {
            OneUiCard {
                SectionTitle("鸿蒙豆荚侧边栏设置")
                SwitchRow(
                    title = "启用鸿蒙豆荚侧边栏",
                    subtitle = "纯净悬浮贴合下键 · 无全屏黑遮罩 · 60fps 硬件丝滑收回",
                    checked = state.quickBarEnabled,
                    onCheckedChange = { PhoneLinkHub.updateLauncher(quickBarEnabled = it) }
                )
                Text("收回侧边栏按键", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("top" to "上键收回", "bottom" to "下键收回", "same" to "点空白 / 再按").forEach { (code, label) ->
                        FilterChip(
                            selected = state.sidebarDismissKey == code,
                            onClick = { PhoneLinkHub.updateKeymap(sidebarDismissKey = code) },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }
            }
        }

        item {
            OneUiCard {
                SectionTitle("流光亮屏 / 灭屏动画（模块内嵌 · 保留抬腕亮屏）")
                SwitchRow(
                    title = "启用流光启幕亮屏 / 灭屏动画",
                    subtitle = "内嵌流光启幕径向光晕效果，100% 保留手表原有抬起手腕亮屏显示",
                    checked = state.streamLightAnim,
                    onCheckedChange = { PhoneLinkHub.updateLauncher(streamLightAnim = it) }
                )
                if (state.streamLightAnim) {
                    SwitchRow(
                        title = "跟随点亮按键位置",
                        subtitle = "按上键从上键绽放，按下键从下键绽放",
                        checked = state.streamLightFollowKey,
                        onCheckedChange = { PhoneLinkHub.updateLauncher(streamLightFollowKey = it) }
                    )
                    if (!state.streamLightFollowKey) {
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("固定起点：", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            listOf(0.30f to "上键 30%", 0.50f to "居中 50%", 0.70f to "下键 70%").forEach { (py, lbl) ->
                                FilterChip(
                                    selected = kotlin.math.abs(state.streamLightPosY - py) < 0.08f,
                                    onClick = { PhoneLinkHub.updateLauncher(streamLightPosY = py) },
                                    label = { Text(lbl, fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                    Text(
                        text = "动画时长（手动调节）：${state.streamLightDurationMs} ms",
                        fontSize = 12.5.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Slider(
                        value = state.streamLightDurationMs.coerceIn(500, 2200).toFloat(),
                        onValueChange = { v ->
                            val snapped = ((v / 50f).toInt() * 50).coerceIn(500, 2200)
                            PhoneLinkHub.updateLauncher(
                                streamLightAutoSpeed = false,
                                streamLightDurationMs = snapped
                            )
                        },
                        valueRange = 500f..2200f,
                        steps = 33,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(700 to "偏快 700ms", 1100 to "优雅 1100ms", 1450 to "舒缓 1450ms", 1850 to "慢享 1850ms").forEach { (ms, lbl) ->
                            FilterChip(
                                selected = kotlin.math.abs(state.streamLightDurationMs - ms) < 60,
                                onClick = {
                                    PhoneLinkHub.updateLauncher(
                                        streamLightAutoSpeed = false,
                                        streamLightDurationMs = ms
                                    )
                                },
                                label = { Text(lbl, fontSize = 11.5.sp) }
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { PhoneLinkHub.previewStreamLightOnWatch("both") },
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("在手表上预览流光动画（GPU 60fps）", fontSize = 12.5.sp)
                    }
                }
            }
        }

        item {
            OneUiCard {
                SectionTitle("豆荚固定应用（已选 ${state.pinnedApps.size} 个）")
                if (state.installedApps.isEmpty()) {
                    Text(
                        "连接手表后将自动同步应用列表，可直接勾选固定到豆荚侧边栏。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    state.installedApps.forEach { app ->
                        val isPinned = app.pkg in state.pinnedApps
                        SelectableRow(
                            title = app.label,
                            subtitle = app.pkg,
                            selected = isPinned,
                            onClick = {
                                val next = state.pinnedApps.toMutableList()
                                if (isPinned) next.remove(app.pkg) else next.add(app.pkg)
                                PhoneLinkHub.updatePinnedApps(next)
                            }
                        )
                    }
                }
            }
        }
        item {
            OneUiCard {
                SectionTitle("开发者详情")
                SelectableRow(
                    title = "Galaxy WatchTweaks · v2.5.1",
                    subtitle = "开发者：酷安 @雪糕Ovo · 仅学习交流，请在下载后 24 小时删除",
                    selected = false,
                    onClick = onOpenAbout
                )
            }
        }
    }
}

@Composable
private fun ActionPickerDialog(
    slot: EditingSlot,
    state: WatchRemoteState,
    onDismiss: () -> Unit,
    onSelectAction: (String?) -> Unit
) {
    var browsingPkg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (browsingPkg == null) "配置：${slot.title}" else "选择活动：$browsingPkg",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            if (browsingPkg != null) {
                val pkg = browsingPkg!!
                val acts = if (state.loadedActivitiesPkg == pkg) state.loadedActivities else emptyList()
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        DialogOption("← 返回动作与应用列表", "切换其他软件") { browsingPkg = null }
                    }
                    item {
                        DialogOption("打开该应用主入口", "app:$pkg") { onSelectAction("app:$pkg") }
                    }
                    if (acts.isEmpty()) {
                        item {
                            Text(
                                "正在从手表读取全部活动列表…",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    } else {
                        items(acts) { act ->
                            val tag = if (act.exported) "公开" else "内部"
                            DialogOption(act.label, "$tag · ${act.shortName}") {
                                onSelectAction("activity:$pkg/${act.cls}")
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (slot.page == "GLOBAL" || slot.page == "SCREEN_OFF") {
                        item {
                            DialogOption(
                                "系统默认（透传）",
                                if (slot.page == "SCREEN_OFF") "息屏时不触发任何自定义动作" else "不拦截，保留系统原功能"
                            ) { onSelectAction("__NONE__") }
                        }
                    } else {
                        item { DialogOption("跟随全局设置", "恢复继承 GLOBAL 页配置") { onSelectAction(null) } }
                        item { DialogOption("本页禁用（透传系统）", "屏蔽全局设置，仅此页透传") { onSelectAction("__NONE__") } }
                    }
                    item { Text("系统直达动作（含亮屏/灭屏/一键录音）", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp)) }
                    items(PhoneLinkHub.BUILTIN_ACTIONS) { (actId, actLabel) ->
                        DialogOption(actLabel, actId) { onSelectAction(actId) }
                    }
                    if (state.installedApps.isNotEmpty()) {
                        item { Text("启动手表应用或展开其全部活动 (${state.installedApps.size})", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp)) }
                        items(state.installedApps) { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onSelectAction("app:${app.pkg}") }
                                ) {
                                    Text(app.label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                                    Text(app.pkg, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = {
                                    browsingPkg = app.pkg
                                    PhoneLinkHub.requestAppActivities(app.pkg)
                                }) {
                                    Text("活动", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun DialogOption(title: String, subtitle: String, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Text(subtitle, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SelectableRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.52f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
            Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            Box(
                modifier = Modifier.size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
            }
        }
    }
}

@Composable
private fun SlotItemRow(
    title: String,
    subtitle: String,
    bound: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (bound) MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.50f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
            Text(
                subtitle,
                fontSize = 12.sp,
                color = if (bound) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(Icons.Default.Settings, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

private fun describeSlot(state: WatchRemoteState, slotKey: String, globalKey: String, isSubPage: Boolean): String {
    val raw = state.keymap[slotKey]
    if (isSubPage) {
        if (raw == "__NONE__") return "本页禁用（透传系统）"
        if (raw == null) {
            val g = state.keymap[globalKey]?.takeIf { it.isNotBlank() && it != "__NONE__" }
            return if (g != null) "继承全局：${describeAction(state, g)}" else "系统默认（透传）"
        }
    }
    val eff = raw?.takeIf { it.isNotBlank() && it != "__NONE__" } ?: return "系统默认（透传）"
    return describeAction(state, eff)
}

private fun describeAction(state: WatchRemoteState, actionId: String): String {
    PhoneLinkHub.BUILTIN_ACTIONS.firstOrNull { it.first == actionId }?.let { return it.second }
    if (actionId.startsWith("app:")) {
        val pkg = actionId.removePrefix("app:")
        val label = state.installedApps.firstOrNull { it.pkg == pkg }?.label ?: pkg
        return "应用：$label"
    }
    if (actionId.startsWith("activity:")) {
        return "活动：${actionId.substringAfterLast('.')}"
    }
    return actionId
}

private fun queryDisplayName(ctx: android.content.Context, uri: Uri): String? =
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
