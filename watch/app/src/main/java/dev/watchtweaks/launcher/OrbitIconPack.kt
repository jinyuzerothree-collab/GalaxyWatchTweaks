package dev.watchtweaks.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import dev.watchtweaks.KeyMap
import dev.watchtweaks.WatchTweaksConfigProvider
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.sin

/**
 * WatchTweaks 多主题统一圆形图标与零分配 O(1) 缓存引擎。
 *
 * 全面支持：
 * 1. 四大内置手表图标主题：
 *    - `orbit`（星屿 Orbit-Isles · 49 枚原创几何 PNG）
 *    - `hyperos`（澎湃手表 HyperOS Watch · 小米手表 S4/5 风格）
 *    - `watchos`（苹果手表 watchOS · Apple Watch 经典风格）
 *    - `harmonyos`（华为手表 HarmonyOS Watch · 华为 Watch 4/5 风格）
 *    - `native`（系统原生圆形图标）
 * 2. 手机端解析并蓝牙安装到手表上的任意自定义 ZIP 图标包（`custom:<packId>`），
 *    同时兼容 `hyperwear-icon-pack` (`manifest.json` + `icons/` 下 PNG 或 WebP) 与普通图片 ZIP；
 * 3. 单应用逐项覆写（`orbit:<id>` / `hyperos:<id>` / `watchos:<id>` / `harmonyos:<id>` / `custom:<packId>:<id>` / `native`）；
 * 4. **极致性能零卡顿**：所有解析后的最终 Bitmap 均按 `activePack + componentKey` 做 O(1) 扁平缓存，
 *    绝不在 `onDraw()` 60fps 渲染热路径中跑字符串扫描或关键词匹配！
 */
object OrbitIconPack {

    data class OrbitIconMeta(
        val id: String,
        val name: String
    )

    private class LoadedCustomPack(
        val id: String,
        val bitmaps: HashMap<String, Bitmap>,
        val metas: List<OrbitIconMeta>,
        val keywordToId: HashMap<String, String>,
        val pkgToId: HashMap<String, String>
    )

    const val SPEC_NATIVE = "native"
    const val SPEC_ADAPTIVE = "adaptive"
    const val SPEC_ORBIT_PREFIX = "orbit:"

    private const val TAG = "WatchTweaks/OrbitPack"
    private const val ASSET_PREFIX = "assets/orbit_isles/"
    private const val PACKS_ASSET_PREFIX = "assets/packs/"
    private const val ICON_PX = 160

    private val orbitBitmaps = ConcurrentHashMap<String, Bitmap>()
    private val themeBitmaps = ConcurrentHashMap<String, Bitmap>() // "$packId:$iconId"
    private val missingThemeIcons = ConcurrentHashMap<String, Boolean>()
    private val customPacksCache = ConcurrentHashMap<String, LoadedCustomPack>()
    private val fallbackCache = ConcurrentHashMap<String, Bitmap>()
    private val adaptiveCache = ConcurrentHashMap<String, Bitmap>()
    private val resolvedCache = ConcurrentHashMap<String, Bitmap>()
    @Volatile private var dedupAssignedIds: Map<String, String> = emptyMap()
    @Volatile private var dedupPackId: String = ""
    private val manifestKeywords = ConcurrentHashMap<String, String>()

    @Volatile private var orderedOrbitMetas: List<OrbitIconMeta> = emptyList()
    @Volatile private var activePackId: String = WatchThemeIcons.PACK_HYPEROS
    @Volatile private var autoAdaptIcons: Boolean = false
    @Volatile private var customOverrides: Map<String, String> = emptyMap()
    @Volatile private var cacheGeneration: Int = 1
    @Volatile private var cachedModuleApkPath: String? = null
    @Volatile private var cachedModuleResources: android.content.res.Resources? = null

    private val loaded = AtomicBoolean(false)
    private val loading = AtomicBoolean(false)
    private val loaderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WatchTweaks-OrbitIcons").apply { isDaemon = true }
    }

    @Volatile
    private var cachedSwitcherBitmap: Bitmap? = null

    /** Galaxy Watch 7 及常见 Wear OS 应用精确包名 -> 统一语义图标 ID */
    private val PACKAGE_MAP: Map<String, String> = mapOf(
        "com.google.android.apps.wearable.settings" to "settings",
        "com.android.settings" to "settings",
        "com.samsung.android.calendar" to "calendar",
        "com.samsung.android.watch.alarm" to "alarm",
        "com.samsung.android.watch.stopwatch" to "stopwatch",
        "com.samsung.android.watch.timer" to "timer",
        "com.samsung.android.watch.worldclock" to "world-clock",
        "com.samsung.android.watch.compass" to "compass",
        "com.samsung.android.watch.flashlight" to "flashlight",
        "com.samsung.android.wear.calculator" to "calculator",
        "com.samsung.android.watch.weather" to "weather",
        "com.samsung.android.watch.cameracontroller" to "camera",
        "com.samsung.android.wear.voicerecorder" to "recorder",
        "com.samsung.android.watch.findmyphone" to "find-phone",
        "com.samsung.android.watch.findmywatch" to "find-phone",
        "com.samsung.android.app.find" to "find-phone",
        "com.samsung.android.app.reminder" to "tasks",
        "com.samsung.android.app.sreminder" to "tasks",
        "com.samsung.android.bixby.agent" to "voice-assistant",
        "com.google.android.wearable.assistant" to "voice-assistant",
        "com.samsung.android.oneconnect" to "devices",
        "com.samsung.android.app.routines" to "connection",
        "com.samsung.android.wear.smartswitchassistant" to "connection",
        "com.samsung.android.gallery.watch" to "cards",
        "com.sec.android.app.samsungapps" to "cards",
        "com.android.vending" to "cards",
        "com.samsung.android.watch.selfdiagnostics" to "research",
        "com.samsung.sree" to "research",
        "com.samsung.android.watch.safety_assistance" to "research",

        "com.samsung.android.wear.shealth" to "sport",
        "com.samsung.android.shealthmonitor" to "heart",
        "com.watchbetter" to "vitality",
        "dev.watchtweaks" to "tools",

        "com.samsung.android.dialer" to "phone",
        "com.samsung.android.app.contacts" to "contacts",
        "com.samsung.android.messaging" to "message",
        "com.google.android.apps.messaging" to "message",
        "com.microsoft.office.outlook" to "message",
        "com.tencent.mm" to "chat",
        "com.tencent.qqlite" to "chat",
        "com.tencent.mobileqq" to "chat",

        "com.samsung.android.samsungpay.gear" to "wallet",
        "com.google.android.apps.walletnfcrel" to "wallet",
        "com.eg.android.AlipayGphone" to "wallet",
        "com.samsung.android.watch.batterytile" to "card-holder",

        "com.samsung.android.wearable.music" to "music",
        "com.samsung.android.mediacontroller" to "music",
        "com.samsung.android.watch.budscontroller" to "headphones",
        "com.netease.cloudmusic" to "stream-audio",
        "com.tencent.qqmusicwatch" to "stream-audio",
        "com.kugou.android" to "headphones",
        "com.ximalayaos.wear.common" to "audiobook",

        "com.google.android.apps.maps" to "map",
        "com.autonavi.minimap" to "map",
        "com.baidu.BaiduMap" to "navigation",
        "com.baidu.map.location" to "navigation",

        "com.termux" to "code",
        "com.samsung.android.watch.stf" to "code"
    )

    private val LABEL_KEYWORDS: List<Pair<List<String>, String>> = listOf(
        listOf("设置", "settings") to "settings",
        listOf("三星健康监测", "健康监测", "心率", "血压", "心电", "heart", "ecg", "shm") to "heart",
        listOf("全身体检", "一键体检", "watchbetter", "活力", "vitality") to "vitality",
        listOf("watchtweaks", "工具", "tweaks", "tool") to "tools",
        listOf("三星健康", "运动", "锻炼", "workout", "sport", "health") to "sport",
        listOf("运动记录", "记录") to "workout-log",
        listOf("训练", "training") to "training",
        listOf("睡眠", "sleep") to "sleep",
        listOf("血氧", "oxygen", "spo2") to "oxygen",
        listOf("压力", "stress") to "stress",
        listOf("呼吸", "breathe", "breathing") to "breathing",
        listOf("活动", "activity") to "activity",
        listOf("站立", "stand") to "stand",
        listOf("海拔", "气压", "altitude", "barometer") to "altitude",
        listOf("体温", "温度", "temperature") to "temperature",
        listOf("生理周期", "经期", "cycle") to "cycle",
        listOf("日历", "calendar") to "calendar",
        listOf("闹钟", "alarm") to "alarm",
        listOf("秒表", "stopwatch") to "stopwatch",
        listOf("计时器", "倒计时", "timer") to "timer",
        listOf("世界时钟", "时钟", "world clock", "clock") to "world-clock",
        listOf("指南针", "罗盘", "compass") to "compass",
        listOf("手电筒", "手电", "flashlight") to "flashlight",
        listOf("计算器", "calculator") to "calculator",
        listOf("天气", "weather") to "weather",
        listOf("相机", "拍照", "camera") to "camera",
        listOf("录音", "语音备忘", "recorder") to "recorder",
        listOf("电话", "拨号", "phone") to "phone",
        listOf("联系人", "通讯录", "contacts") to "contacts",
        listOf("微信", "wechat", "qq") to "chat",
        listOf("信息", "短信", "消息", "邮件", "message", "mail", "outlook") to "message",
        listOf("查找", "寻回", "find") to "find-phone",
        listOf("钱包", "支付", "pay", "wallet", "支付宝") to "wallet",
        listOf("卡包", "交通卡", "门禁", "card") to "card-holder",
        listOf("网易云", "qq音乐", "spotify") to "stream-audio",
        listOf("耳机", "buds", "酷狗", "headphone") to "headphones",
        listOf("听书", "喜马拉雅", "播客", "audiobook") to "audiobook",
        listOf("音乐", "媒体", "music", "media") to "music",
        listOf("提醒", "待办", "备忘", "reminder", "task", "note") to "tasks",
        listOf("bixby", "语音助手", "小爱", "小艺", "assistant", "alexa", "siri") to "voice-assistant",
        listOf("smartthings", "互联", "智能家居", "devices") to "devices",
        listOf("小米", "米家", "xiaomi") to "device-hub",
        listOf("离线地图", "独立版") to "offline-map",
        listOf("百度地图", "导航", "navigation") to "navigation",
        listOf("地图", "高德", "map") to "map",
        listOf("相册", "图库", "商店", "卡片", "gallery", "store", "play") to "cards",
        listOf("日常", "连接", "模式", "routine", "connect") to "connection",
        listOf("研究", "诊断", "安全", "research", "diagnostic") to "research",
        listOf("lua", "终端", "代码", "termux", "code", "shell") to "code"
    )

    fun isReady(): Boolean = loaded.get()

    fun getCacheGeneration(): Int = cacheGeneration

    fun getActivePackId(): String = activePackId

    fun setActivePackId(packId: String): Boolean {
        val clean = WatchThemeIcons.normalizePackId(packId)
        if (activePackId == clean) return false
        activePackId = clean
        resolvedCache.clear()
        dedupAssignedIds = emptyMap()
        dedupPackId = ""
        cacheGeneration++
        return true
    }

    fun isAutoAdaptIcons(): Boolean = autoAdaptIcons

    fun setAutoAdaptIcons(enabled: Boolean): Boolean {
        if (autoAdaptIcons == enabled) return false
        autoAdaptIcons = enabled
        resolvedCache.clear()
        cacheGeneration++
        return true
    }

    fun setCustomIconOverrides(overrides: Map<String, String>): Boolean {
        if (customOverrides == overrides) return false
        customOverrides = HashMap(overrides)
        resolvedCache.clear()
        dedupAssignedIds = emptyMap()
        cacheGeneration++
        return true
    }

    /**
     * 桌面全局 1 对 1 图标去重分配器：
     * - 精确包名优先认领本主题包中真实存在的图标，每个主题图标最多只分配给 1 个应用，彻底杜绝多软件撞标！
     * - 未认领到独立主题图标的应用自动使用「通用光感适配模板」包裹其自身原图标，风格统一且绝不重合。
     */
    fun assignDistinctThemeIcons(
        ctx: Context,
        packId: String,
        apps: List<Triple<String, String?, String>>
    ): Map<String, String> {
        val normPack = WatchThemeIcons.normalizePackId(packId)
        if (normPack == WatchThemeIcons.PACK_NATIVE || apps.isEmpty()) {
            dedupAssignedIds = emptyMap()
            dedupPackId = normPack
            return emptyMap()
        }
        val assigned = HashMap<String, String>(apps.size)
        val usedBitmaps = HashSet<String>()

        fun hasRealBitmap(iconId: String): String? {
            return when {
                normPack == WatchThemeIcons.PACK_ORBIT -> {
                    if (orbitBitmaps.containsKey(iconId)) iconId else null
                }
                WatchThemeIcons.isBundledRealPack(normPack) -> {
                    // 优先判断精确 iconId 是否存在真实原包图，避免把 audiobook/stream-audio/training 等独立真图标误判为撞标
                    if (hasExactBundledBitmap(ctx, normPack, iconId)) {
                        iconId
                    } else {
                        val canon = WatchThemeIcons.canonicalIconId(iconId)
                        if (canon != iconId && hasExactBundledBitmap(ctx, normPack, canon)) canon else null
                    }
                }
                normPack.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX) -> {
                    val cid = normPack.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
                    val cp = loadCustomPackSync(ctx, cid) ?: return null
                    when {
                        cp.bitmaps.containsKey(iconId) -> iconId
                        cp.bitmaps.containsKey(WatchThemeIcons.canonicalIconId(iconId)) -> WatchThemeIcons.canonicalIconId(iconId)
                        else -> null
                    }
                }
                else -> null
            }
        }

        // Pass 1: 精确包名优先认领，保证系统核心应用独占最贴合的原包图标
        for ((compKey, pkg, _) in apps) {
            val cleanPkg = pkg?.trim().orEmpty()
            if (cleanPkg.isEmpty() || customOverrides.containsKey(cleanPkg)) continue
            val exactId = PACKAGE_MAP[cleanPkg] ?: continue
            val realKey = hasRealBitmap(exactId) ?: continue
            if (usedBitmaps.add(realKey)) {
                assigned[compKey] = exactId
            }
        }

        // Pass 2: 其余应用按关键词/子串认领「尚未被占用的」主题图标
        for ((compKey, pkg, label) in apps) {
            if (assigned.containsKey(compKey)) continue
            val cleanPkg = pkg?.trim().orEmpty()
            if (cleanPkg.isNotEmpty() && customOverrides.containsKey(cleanPkg)) continue
            val candId = resolveIconId(pkg, label) ?: continue
            val realKey = hasRealBitmap(candId) ?: continue
            if (usedBitmaps.add(realKey)) {
                assigned[compKey] = candId
            }
        }

        dedupAssignedIds = assigned
        dedupPackId = normPack
        resolvedCache.clear()
        cacheGeneration++
        return assigned
    }

    fun getCustomIconOverrides(): Map<String, String> = customOverrides

    fun invalidateCustomPackCache(packId: String) {
        customPacksCache.remove(packId)
        resolvedCache.clear()
        cacheGeneration++
    }

    /** 列出指定图标包中所有可供挑选的图标元数据 */
    fun getIconMetasForPack(ctx: Context, packId: String = activePackId): List<OrbitIconMeta> {
        return when {
            packId == WatchThemeIcons.PACK_ORBIT -> getAllIconMetas()
            WatchThemeIcons.isProceduralPack(packId) -> WatchThemeIcons.CORE_ICON_METAS
            packId.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX) -> {
                val cid = packId.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
                loadCustomPackSync(ctx, cid)?.metas ?: emptyList()
            }
            else -> getAllIconMetas()
        }
    }

    fun getAllIconMetas(): List<OrbitIconMeta> {
        val list = orderedOrbitMetas
        if (list.isNotEmpty()) return list
        return orbitBitmaps.keys.sorted().map { OrbitIconMeta(it, it) }
    }

    fun getPackIconBitmap(ctx: Context, packId: String, iconId: String): Bitmap? {
        return when {
            packId == WatchThemeIcons.PACK_ORBIT -> orbitBitmaps[iconId]
            WatchThemeIcons.isBundledRealPack(packId) -> getBundledThemeBitmap(ctx, packId, iconId)
            packId.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX) -> {
                val cid = packId.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
                loadCustomPackSync(ctx, cid)?.bitmaps?.get(iconId)
            }
            else -> orbitBitmaps[iconId]
        }
    }

    fun getOrbitBitmap(iconId: String): Bitmap? = orbitBitmaps[iconId]

    fun getIconDisplayName(iconId: String): String {
        orderedOrbitMetas.firstOrNull { it.id == iconId }?.let { return it.name }
        WatchThemeIcons.CORE_ICON_METAS.firstOrNull { it.id == iconId }?.let { return it.name }
        return iconId
    }

    fun preloadAsync(ctx: Context, moduleApkPath: String?, onLoaded: () -> Unit) {
        val appCtx = ctx.applicationContext ?: ctx
        val currentPack = activePackId
        if (loaded.get() && (!currentPack.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX) ||
                customPacksCache.containsKey(currentPack.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)))
        ) {
            onLoaded()
            return
        }
        if (!loading.compareAndSet(false, true)) return
        loaderExecutor.execute {
            try {
                if (!loaded.get()) {
                    val apkPath = resolveApkPath(appCtx, moduleApkPath)
                    if (!apkPath.isNullOrBlank()) {
                        cachedModuleApkPath = apkPath
                        loadFromZip(apkPath)
                    } else {
                        loadFromAssets(appCtx)
                    }
                    if (orbitBitmaps.isNotEmpty() || themeBitmaps.isNotEmpty()) {
                        loaded.set(true)
                        safeLog("loaded ${orbitBitmaps.size} Orbit + ${themeBitmaps.size} real brand icons from ${apkPath ?: "assets"}")
                    }
                }
                val packNow = activePackId
                if (packNow.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
                    val cid = packNow.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
                    loadCustomPackSync(appCtx, cid)
                }
                resolvedCache.clear()
                cacheGeneration++
            } catch (t: Throwable) {
                safeLog("preload failed: $t")
            } finally {
                loading.set(false)
                onLoaded()
            }
        }
    }

    fun ensureLoadedSync(ctx: Context, moduleApkPath: String? = null) {
        val appCtx = ctx.applicationContext ?: ctx
        if (!loaded.get()) {
            synchronized(this) {
                if (!loaded.get()) {
                    try {
                        val apkPath = resolveApkPath(appCtx, moduleApkPath)
                        if (!apkPath.isNullOrBlank()) {
                            cachedModuleApkPath = apkPath
                            loadFromZip(apkPath)
                        } else {
                            loadFromAssets(appCtx)
                        }
                        if (orbitBitmaps.isNotEmpty() || themeBitmaps.isNotEmpty()) {
                            loaded.set(true)
                        }
                    } catch (t: Throwable) {
                        safeLog("ensureLoadedSync failed: $t")
                    }
                }
            }
        }
        val packNow = activePackId
        if (WatchThemeIcons.isBundledRealPack(packNow)) {
            ensurePackAssetsLoaded(appCtx, packNow, moduleApkPath)
        }
        if (packNow.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX)) {
            val cid = packNow.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
            loadCustomPackSync(appCtx, cid)
        }
    }

    /**
     * 针对已安装更新 APK 或热切 `google` / `watchos` / `hyperos` 图标包的兜底强加载：
     * 若当前内存 `themeBitmaps` 尚无目标主题的 PNG/WebP，强制用 PackageManager 实时定位最新 base.apk 重新解包，
     * 彻底杜绝选谷歌原生却回退显示小米图标的问题。
     */
    fun ensurePackAssetsLoaded(ctx: Context, packId: String, explicitApkPath: String? = null): Boolean {
        val norm = WatchThemeIcons.normalizePackId(packId)
        if (!WatchThemeIcons.isBundledRealPack(norm)) return true
        val prefix = "$norm:"
        if (themeBitmaps.keys.any { it.startsWith(prefix) }) return true

        synchronized(this) {
            if (themeBitmaps.keys.any { it.startsWith(prefix) }) return true
            val appCtx = ctx.applicationContext ?: ctx
            // 清除旧的缺失缓存，防止热更后命中陈旧 negative cache
            missingThemeIcons.keys.removeAll { it.startsWith(prefix) }
            val latestApk = runCatching {
                appCtx.packageManager.getApplicationInfo(KeyMap.MODULE_PKG, 0).sourceDir
            }.getOrNull() ?: explicitApkPath ?: cachedModuleApkPath

            if (!latestApk.isNullOrBlank()) {
                runCatching {
                    cachedModuleApkPath = latestApk
                    loadFromZip(latestApk)
                }.onFailure { safeLog("ensurePackAssetsLoaded zip($latestApk) failed: $it") }
            }
            if (themeBitmaps.keys.none { it.startsWith(prefix) }) {
                runCatching {
                    val modCtx = if (appCtx.packageName == KeyMap.MODULE_PKG) appCtx
                    else appCtx.createPackageContext(KeyMap.MODULE_PKG, Context.CONTEXT_IGNORE_SECURITY)
                    loadFromAssets(modCtx)
                }.onFailure { safeLog("ensurePackAssetsLoaded assets($norm) failed: $it") }
            }
            val count = themeBitmaps.keys.count { it.startsWith(prefix) }
            if (count > 0) {
                loaded.set(true)
                resolvedCache.clear()
                dedupAssignedIds = emptyMap()
                dedupPackId = ""
                cacheGeneration++
                safeLog("hot-loaded $count icons for pack '$norm' (apk=$latestApk)")
                return true
            }
            return false
        }
    }

    /** 校验自定义 ZIP 图标包内包含多少有效图片（供导入落盘前安全检查） */
    fun inspectZipIconCount(file: File): Int {
        if (!file.exists() || file.length() <= 22L) return 0
        var count = 0
        return try {
            ZipFile(file).use { zf ->
                val entries = zf.entries()
                while (entries.hasMoreElements()) {
                    val e = entries.nextElement()
                    if (e.isDirectory) continue
                    val n = e.name.lowercase(Locale.ROOT)
                    if (n.contains("..") || n.startsWith("__macosx/")) continue
                    if (n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".jpg") || n.endsWith(".jpeg")) {
                        count++
                        if (count >= 512) break
                    }
                }
            }
            count
        } catch (_: Throwable) {
            0
        }
    }

    /** 加载手机端导入到 WatchTweaks 的自定义 ZIP 图标包（兼容本进程直读与 `sysui` 通过 ContentProvider 跨进程读取） */
    private fun loadCustomPackSync(ctx: Context, packId: String): LoadedCustomPack? {
        customPacksCache[packId]?.let { return it }
        synchronized(this) {
            customPacksCache[packId]?.let { return it }
            val stream: InputStream? = try {
                val localFile = File(WatchTweaksConfigProvider.customPacksDir(ctx), "$packId.zip")
                if (localFile.exists() && localFile.canRead()) {
                    localFile.inputStream()
                } else {
                    ctx.contentResolver.openInputStream(WatchTweaksConfigProvider.readPackUri(packId))
                }
            } catch (t: Throwable) {
                safeLog("open custom pack $packId failed: $t")
                null
            }
            if (stream == null) return null

            val bitmaps = HashMap<String, Bitmap>()
            val kwMap = HashMap<String, String>()
            val pkgMap = HashMap<String, String>()
            val manifestMetas = ArrayList<OrbitIconMeta>()
            var manifestText: String? = null

            try {
                ZipInputStream(stream.buffered()).use { zis ->
                    var entry = zis.nextEntry
                    var loadedCount = 0
                    while (entry != null && loadedCount < 256) {
                        val name = entry.name
                        val lower = name.lowercase(Locale.ROOT)
                        if (!entry.isDirectory && !name.contains("..") && !lower.startsWith("__macosx/")) {
                            if (lower == "manifest.json" || lower.endsWith("/manifest.json")) {
                                manifestText = zis.readBytes().toString(Charsets.UTF_8)
                            } else if (lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
                                val base = name.substringAfterLast('/').substringBeforeLast('.')
                                if (base.isNotBlank()) {
                                    val bytes = zis.readBytes()
                                    decodeCircularBitmapBytes(bytes)?.let { bmp ->
                                        bitmaps[base] = bmp
                                        kwMap[base.lowercase(Locale.ROOT)] = base
                                        loadedCount++
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } catch (t: Throwable) {
                safeLog("parse custom pack $packId failed: $t")
                return null
            }

            if (bitmaps.isEmpty()) return null

            if (!manifestText.isNullOrBlank()) {
                runCatching {
                    val root = JSONObject(manifestText!!)
                    val iconsArr = root.optJSONArray("icons")
                    if (iconsArr != null) {
                        for (i in 0 until iconsArr.length()) {
                            val o = iconsArr.optJSONObject(i) ?: continue
                            val file = o.optString("file")
                            val rawName = o.optString("name").trim()
                            val id = file.substringAfterLast('/').substringBeforeLast('.')
                            if (id.isNotBlank() && bitmaps.containsKey(id)) {
                                val display = rawName.ifEmpty { id }
                                manifestMetas.add(OrbitIconMeta(id, display))
                                kwMap[display.lowercase(Locale.ROOT)] = id
                            }
                        }
                    }
                    val mappingsObj = root.optJSONObject("mappings")
                    if (mappingsObj != null) {
                        val keys = mappingsObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = mappingsObj.optString(k).substringAfterLast('/').substringBeforeLast('.')
                            if (k.isNotBlank() && bitmaps.containsKey(v)) {
                                pkgMap[k] = v
                            }
                        }
                    }
                }
            }

            val finalMetas = if (manifestMetas.isNotEmpty()) {
                val seen = manifestMetas.mapTo(HashSet()) { it.id }
                val extra = bitmaps.keys.filterNot { it in seen }.sorted().map { OrbitIconMeta(it, it) }
                manifestMetas + extra
            } else {
                bitmaps.keys.sorted().map { OrbitIconMeta(it, it) }
            }

            val loadedPack = LoadedCustomPack(packId, bitmaps, finalMetas, kwMap, pkgMap)
            customPacksCache[packId] = loadedPack
            safeLog("loaded custom icon pack '$packId' (${bitmaps.size} icons)")
            return loadedPack
        }
    }

    private fun resolveApkPath(ctx: Context, explicitPath: String?): String? {
        if (!explicitPath.isNullOrBlank()) return explicitPath
        return try {
            ctx.packageManager.getApplicationInfo(KeyMap.MODULE_PKG, 0).sourceDir
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadFromZip(apkPath: String) {
        ZipFile(apkPath).use { zip ->
            val manifestEntry = zip.getEntry("${ASSET_PREFIX}manifest.json")
            if (manifestEntry != null) {
                val jsonText = zip.getInputStream(manifestEntry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                parseManifest(jsonText)
            }
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val name = entry.name
                if (entry.isDirectory) continue
                if (name.startsWith("${ASSET_PREFIX}icons/") && name.endsWith(".png")) {
                    val iconId = name.substringAfterLast('/').removeSuffix(".png")
                    zip.getInputStream(entry).use { stream ->
                        decodeCircularBitmap(stream)?.let { bmp ->
                            orbitBitmaps[iconId] = bmp
                        }
                    }
                } else if (name.startsWith(PACKS_ASSET_PREFIX) && (name.endsWith(".png") || name.endsWith(".webp"))) {
                    val rel = name.removePrefix(PACKS_ASSET_PREFIX)
                    val slash = rel.indexOf('/')
                    if (slash > 0) {
                        val packId = rel.substring(0, slash)
                        val iconId = rel.substring(slash + 1).substringBeforeLast('.')
                        if (packId.isNotBlank() && iconId.isNotBlank()) {
                            zip.getInputStream(entry).use { stream ->
                                decodeCircularBitmap(stream)?.let { bmp ->
                                    themeBitmaps["$packId:$iconId"] = bmp
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun loadFromAssets(ctx: Context) {
        try {
            val am = ctx.assets
            am.open("orbit_isles/manifest.json").bufferedReader(Charsets.UTF_8).use {
                parseManifest(it.readText())
            }
            val files = am.list("orbit_isles/icons")
            if (files != null) {
                for (file in files) {
                    if (file.endsWith(".png")) {
                        val iconId = file.removeSuffix(".png")
                        am.open("orbit_isles/icons/$file").use { stream ->
                            decodeCircularBitmap(stream)?.let { bmp ->
                                orbitBitmaps[iconId] = bmp
                            }
                        }
                    }
                }
            }
            for (packId in WatchThemeIcons.BUNDLED_REAL_PACKS) {
                val packFiles = runCatching { am.list("packs/$packId") }.getOrNull() ?: continue
                for (file in packFiles) {
                    if (file.endsWith(".png") || file.endsWith(".webp")) {
                        val iconId = file.substringBeforeLast('.')
                        am.open("packs/$packId/$file").use { stream ->
                            decodeCircularBitmap(stream)?.let { bmp ->
                                themeBitmaps["$packId:$iconId"] = bmp
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            safeLog("loadFromAssets failed: $t")
        }
    }

    private fun safeLog(msg: String) {
        try {
            Log.d(TAG, msg)
        } catch (_: Throwable) {
        }
        try {
            de.robv.android.xposed.XposedBridge.log("$TAG $msg")
        } catch (_: Throwable) {
        }
    }

    private fun parseManifest(jsonText: String) {
        try {
            val root = JSONObject(jsonText)
            val arr = root.optJSONArray("icons") ?: return
            val metas = ArrayList<OrbitIconMeta>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val file = obj.optString("file")
                val rawName = obj.optString("name").trim()
                val name = rawName.lowercase(Locale.ROOT)
                val id = file.substringAfterLast('/').removeSuffix(".png")
                if (id.isNotBlank() && name.isNotBlank()) {
                    manifestKeywords[name] = id
                    metas.add(OrbitIconMeta(id = id, name = rawName))
                }
            }
            if (metas.isNotEmpty()) {
                orderedOrbitMetas = metas
            }
        } catch (_: Throwable) {
        }
    }

    fun resolveIconId(packageName: String?, label: String?): String? {
        val pkg = packageName?.trim().orEmpty()
        if (pkg.isNotEmpty()) {
            PACKAGE_MAP[pkg]?.let { return it }
            val lowerPkg = pkg.lowercase(Locale.ROOT)
            when {
                lowerPkg.contains("shealthmonitor") -> return "heart"
                lowerPkg.contains("shealth") -> return "sport"
                lowerPkg.contains("watchbetter") -> return "vitality"
                lowerPkg.contains("watchtweaks") -> return "tools"
                lowerPkg.contains("calendar") -> return "calendar"
                lowerPkg.contains("alarm") -> return "alarm"
                lowerPkg.contains("stopwatch") -> return "stopwatch"
                lowerPkg.contains("timer") -> return "timer"
                lowerPkg.contains("worldclock") -> return "world-clock"
                lowerPkg.contains("compass") -> return "compass"
                lowerPkg.contains("flashlight") -> return "flashlight"
                lowerPkg.contains("calculator") -> return "calculator"
                lowerPkg.contains("weather") -> return "weather"
                lowerPkg.contains("dialer") -> return "phone"
                lowerPkg.contains("contacts") -> return "contacts"
                lowerPkg.contains("messaging") -> return "message"
                lowerPkg.contains("voicerecorder") -> return "recorder"
                lowerPkg.contains("cameracontroller") -> return "camera"
                lowerPkg.contains("samsungpay") || lowerPkg.contains("wallet") -> return "wallet"
                lowerPkg.contains("music") || lowerPkg.contains("mediacontroller") -> return "music"
                lowerPkg.contains("budscontroller") -> return "headphones"
                lowerPkg.contains("findmy") || lowerPkg.endsWith(".find") -> return "find-phone"
                lowerPkg.contains("reminder") -> return "tasks"
                lowerPkg.contains("bixby") || lowerPkg.contains("assistant") -> return "voice-assistant"
                lowerPkg.contains("oneconnect") -> return "devices"
                lowerPkg.contains("xiaomi") || lowerPkg.startsWith("com.mi.") -> return "device-hub"
                lowerPkg.contains("gallery") -> return "cards"
                lowerPkg.contains("routines") -> return "connection"
            }
        }

        val lowerLabel = label?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (lowerLabel.isNotEmpty()) {
            manifestKeywords[lowerLabel]?.let { return it }
            for ((keywords, iconId) in LABEL_KEYWORDS) {
                for (kw in keywords) {
                    if (lowerLabel.contains(kw)) return iconId
                }
            }
        }
        return null
    }

    private fun getModuleResources(ctx: Context): android.content.res.Resources? {
        cachedModuleResources?.let { return it }
        val res = runCatching {
            if (ctx.packageName == KeyMap.MODULE_PKG) ctx.resources
            else ctx.packageManager.getResourcesForApplication(KeyMap.MODULE_PKG)
        }.getOrNull() ?: runCatching {
            val apkPath = cachedModuleApkPath ?: resolveApkPath(ctx, null)
            if (!apkPath.isNullOrBlank()) {
                android.content.res.XModuleResources.createInstance(apkPath, null)
            } else null
        }.getOrNull()
        if (res != null) cachedModuleResources = res
        return res
    }

    private fun hasExactBundledBitmap(ctx: Context, packId: String, iconId: String): Boolean {
        val exactKey = "$packId:$iconId"
        if (themeBitmaps.containsKey(exactKey)) return true
        if (missingThemeIcons.containsKey(exactKey)) return false
        val loaded = loadDrawableResourceBitmap(ctx, packId, iconId)
        if (loaded != null) {
            themeBitmaps[exactKey] = loaded
            return true
        }
        missingThemeIcons[exactKey] = true
        return false
    }

    /**
     * 按需读取四大真实品牌原包图标：
     * 1) 优先命中 `assets/packs/<packId>/<iconId>.(png|webp)` 已预载位图；
     * 2) 其次命中 `res/drawable/wt_<packId>_<normIconId>`（从 Watch 5 / Watch 2 原生无损解出的 `<vector>` / `<adaptive-icon>`）；
     * 3) 再尝试规范化别名 `canonicalIconId(iconId)`；
     * 4) 均未命中返回 null（由调用方回退应用原生圆标，绝不使用廉价仿绘假图标）。
     */
    private fun getBundledThemeBitmap(ctx: Context, packId: String, iconId: String): Bitmap? {
        val exactKey = "$packId:$iconId"
        themeBitmaps[exactKey]?.let { return it }

        if (!missingThemeIcons.containsKey(exactKey)) {
            val loaded = loadDrawableResourceBitmap(ctx, packId, iconId)
            if (loaded != null) {
                themeBitmaps[exactKey] = loaded
                return loaded
            }
            missingThemeIcons[exactKey] = true
        }

        val canon = WatchThemeIcons.canonicalIconId(iconId)
        if (canon != iconId) {
            val canonKey = "$packId:$canon"
            themeBitmaps[canonKey]?.let { return it }
            if (!missingThemeIcons.containsKey(canonKey)) {
                val loaded = loadDrawableResourceBitmap(ctx, packId, canon)
                if (loaded != null) {
                    themeBitmaps[canonKey] = loaded
                    return loaded
                }
                missingThemeIcons[canonKey] = true
            }
        }
        return null
    }

    private fun loadDrawableResourceBitmap(ctx: Context, packId: String, iconId: String): Bitmap? {
        val norm = iconId.replace('-', '_')
        val resName = "wt_${packId}_${norm}"
        val res = getModuleResources(ctx) ?: return null
        val resId = res.getIdentifier(resName, "drawable", KeyMap.MODULE_PKG)
        if (resId == 0) return null
        return runCatching {
            val d = res.getDrawable(resId, null) ?: return null
            renderDrawableToCircle(d)
        }.getOrNull()
    }

    /**
     * 获取应用圆形图标（带 O(1) 扁平结果缓存，零热路径字符串分配）。
     */
    fun getIconBitmap(
        ctx: Context,
        packageName: String?,
        componentKey: String,
        label: String?,
        fallbackDrawable: Drawable?,
        useOrbitPack: Boolean = true,
        customSpecOverride: String? = null,
        packIdOverride: String? = null
    ): Bitmap {
        val effectivePack = packIdOverride ?: if (!useOrbitPack) WatchThemeIcons.PACK_NATIVE else activePackId
        val pkg = packageName?.trim().orEmpty()
        val effectiveOverride = customSpecOverride ?: if (pkg.isNotEmpty()) customOverrides[pkg] else null

        val fastKey = "$effectivePack|$componentKey|${effectiveOverride.orEmpty()}"
        resolvedCache[fastKey]?.let { return it }

        val resolved = resolveIconBitmapUncached(ctx, packageName, componentKey, label, fallbackDrawable, effectivePack, effectiveOverride)
        resolvedCache[fastKey] = resolved
        return resolved
    }

    /**
     * 豌豆荚 Activity 快捷入口图标解析：
     * 1) 若属于系统应用且该 Activity 自带独立图标（非应用默认图标）-> 直接保留系统专属活动图标；
     * 2) 否则复用主应用图标（自动遵循当前主题包）；
     * 3) 若仍缺失/未适配 -> 使用当前主题专属兜底圆标。
     */
    fun getActivityIconBitmap(
        ctx: Context,
        packageName: String?,
        activityClassName: String?,
        label: String?,
        useOrbitPack: Boolean = true
    ): Bitmap {
        val pkg = packageName?.trim().orEmpty()
        val cls = activityClassName?.trim().orEmpty()
        if (pkg.isNotEmpty() && cls.isNotEmpty()) {
            val sysActBmp = runCatching {
                val pm = ctx.packageManager
                val actInfo = pm.getActivityInfo(android.content.ComponentName(pkg, cls), 0)
                val appFlags = actInfo.applicationInfo?.flags ?: 0
                val isSys = (appFlags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (appFlags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val hasOwnIcon = actInfo.icon != 0 && actInfo.icon != actInfo.applicationInfo?.icon
                if (isSys && hasOwnIcon) {
                    val d = actInfo.loadIcon(pm)
                    getNativeCircleBitmap(ctx, pkg, "act:$pkg/$cls", label, d)
                } else null
            }.getOrNull()
            if (sysActBmp != null) return sysActBmp
        }
        val mainExists = pkg.isNotEmpty() && runCatching {
            ctx.packageManager.getApplicationInfo(pkg, 0)
            true
        }.getOrDefault(false)
        if (mainExists) {
            return getIconBitmap(
                ctx = ctx,
                packageName = pkg,
                componentKey = pkg,
                label = label,
                fallbackDrawable = null,
                useOrbitPack = useOrbitPack
            )
        }
        return if (useOrbitPack && activePackId != WatchThemeIcons.PACK_NATIVE) {
            getThemeFallbackBitmap(ctx, activePackId)
        } else {
            renderLetterCircle(label)
        }
    }

    /** 各主题包统一风格的未适配/缺失图标专属兜底圆标 */
    fun getThemeFallbackBitmap(ctx: Context, packId: String): Bitmap {
        val norm = WatchThemeIcons.normalizePackId(packId)
        val cacheKey = "theme_fallback:$norm"
        adaptiveCache[cacheKey]?.let { return it }
        val poolPicked = when (norm) {
            WatchThemeIcons.PACK_GOOGLE, WatchThemeIcons.PACK_WATCHOS ->
                getBundledThemeBitmap(ctx, norm, "auto_01") ?: getBundledThemeBitmap(ctx, norm, "tools")
            WatchThemeIcons.PACK_HYPEROS ->
                getBundledThemeBitmap(ctx, norm, "tools") ?: getBundledThemeBitmap(ctx, norm, "cards")
            WatchThemeIcons.PACK_ORBIT ->
                orbitBitmaps["tools"] ?: orbitBitmaps["cards"]
            else -> null
        }
        val bmp = poolPicked ?: renderLetterCircle("✦")
        adaptiveCache[cacheKey] = bmp
        return bmp
    }

    private fun resolveIconBitmapUncached(
        ctx: Context,
        packageName: String?,
        componentKey: String,
        label: String?,
        fallbackDrawable: Drawable?,
        effectivePack: String,
        effectiveOverride: String?
    ): Bitmap {
        // 1. 单应用自定义覆写优先（支持原生 / 通用光感适配框 / 任意主题图标）
        if (!effectiveOverride.isNullOrBlank()) {
            when {
                effectiveOverride == SPEC_NATIVE -> {
                    return getNativeCircleBitmap(ctx, packageName, componentKey, label, fallbackDrawable)
                }
                effectiveOverride == SPEC_ADAPTIVE -> {
                    return getUniversalAdaptiveBitmap(ctx, packageName, componentKey, label, fallbackDrawable)
                }
                effectiveOverride.startsWith(SPEC_ORBIT_PREFIX) -> {
                    val id = effectiveOverride.removePrefix(SPEC_ORBIT_PREFIX)
                    orbitBitmaps[id]?.let { return it }
                }
                effectiveOverride.startsWith("hyperos:") -> {
                    getBundledThemeBitmap(ctx, WatchThemeIcons.PACK_HYPEROS, effectiveOverride.removePrefix("hyperos:"))?.let { return it }
                }
                effectiveOverride.startsWith("watchos:") -> {
                    getBundledThemeBitmap(ctx, WatchThemeIcons.PACK_WATCHOS, effectiveOverride.removePrefix("watchos:"))?.let { return it }
                }
                effectiveOverride.startsWith("google:") -> {
                    getBundledThemeBitmap(ctx, WatchThemeIcons.PACK_GOOGLE, effectiveOverride.removePrefix("google:"))?.let { return it }
                }
                effectiveOverride.startsWith("custom:") -> {
                    val rest = effectiveOverride.removePrefix("custom:")
                    val sep = rest.indexOf(':')
                    if (sep > 0) {
                        val cid = rest.substring(0, sep)
                        val iconId = rest.substring(sep + 1)
                        loadCustomPackSync(ctx, cid)?.bitmaps?.get(iconId)?.let { return it }
                    }
                }
            }
        }

        // 2. 全局主题图标包匹配（若已运行 1 对 1 去重分配则严格按独占槽位取图，零撞标！）
        val hasDedupTable = dedupPackId == effectivePack && dedupAssignedIds.isNotEmpty()
        val dedupId = if (hasDedupTable) dedupAssignedIds[componentKey] else null

        when {
            effectivePack == WatchThemeIcons.PACK_NATIVE -> {
                return getNativeCircleBitmap(ctx, packageName, componentKey, label, fallbackDrawable)
            }
            effectivePack == WatchThemeIcons.PACK_ORBIT -> {
                val iconId = if (hasDedupTable) dedupId else resolveIconId(packageName, label)
                if (iconId != null) {
                    orbitBitmaps[iconId]?.let { return it }
                }
            }
            WatchThemeIcons.isBundledRealPack(effectivePack) -> {
                val iconId = if (hasDedupTable) dedupId else resolveIconId(packageName, label)
                if (iconId != null) {
                    getBundledThemeBitmap(ctx, effectivePack, iconId)?.let { return it }
                }
            }
            effectivePack.startsWith(WatchThemeIcons.PACK_CUSTOM_PREFIX) -> {
                val cid = effectivePack.removePrefix(WatchThemeIcons.PACK_CUSTOM_PREFIX)
                val customPack = loadCustomPackSync(ctx, cid)
                if (customPack != null) {
                    val pkg = packageName?.trim().orEmpty()
                    if (pkg.isNotEmpty()) {
                        customPack.pkgToId[pkg]?.let { customPack.bitmaps[it]?.let { bmp -> return bmp } }
                        customPack.bitmaps[pkg]?.let { return it }
                    }
                    val semanticId = if (hasDedupTable) dedupId else resolveIconId(packageName, label)
                    if (semanticId != null) {
                        customPack.bitmaps[semanticId]?.let { return it }
                        customPack.bitmaps[WatchThemeIcons.canonicalIconId(semanticId)]?.let { return it }
                    }
                    val lowerLabel = label?.trim()?.lowercase(Locale.ROOT).orEmpty()
                    if (!hasDedupTable && lowerLabel.isNotEmpty()) {
                        customPack.keywordToId[lowerLabel]?.let { customPack.bitmaps[it]?.let { bmp -> return bmp } }
                    }
                }
            }
        }

        // 3. 莫奈主题下优先提取应用自身 Android 13+ 原生 <monochrome> 单色层，直接渲染为统一 Pixel Dark Monet 莫奈圆标
        if (effectivePack == WatchThemeIcons.PACK_GOOGLE) {
            renderSystemMonetMonochromeBitmap(ctx, packageName, componentKey, fallbackDrawable)?.let { return it }
        }

        // 4. 开启「自动适配未收录图标」时，自动按包名哈希从当前主题的精选配套图标池中挑出同风格图标（绝不出现违和方块/安卓小人）
        if (autoAdaptIcons && effectivePack != WatchThemeIcons.PACK_NATIVE) {
            pickAutoAdaptedPackBitmap(ctx, effectivePack, packageName ?: componentKey)?.let { return it }
        }

        // 5. 其余未命中应用：严格 1:1 保留原图标尺寸，不裁剪放大、不缩小套圈
        return getNativeCircleBitmap(ctx, packageName, componentKey, label, fallbackDrawable)
    }

    /**
     * 为未收录于 61 枚 Lawnicons 槽位、但自身支持 Android 13+ Material You `<monochrome>` 图层的现代应用
     * 实时合成与内置莫奈包完全一致的 Pixel Dark Monet 圆标（深冰蓝底盘 + `#BDD9FF` 柔光单色前景）。
     */
    private fun renderSystemMonetMonochromeBitmap(
        ctx: Context,
        packageName: String?,
        componentKey: String,
        fallbackDrawable: Drawable?
    ): Bitmap? {
        if (Build.VERSION.SDK_INT < 33) return null
        val cacheKey = "monet:$componentKey"
        adaptiveCache[cacheKey]?.let { return it }

        val drawable = fallbackDrawable ?: run {
            if (!packageName.isNullOrBlank()) {
                runCatching { ctx.packageManager.getApplicationIcon(packageName) }.getOrNull()
            } else null
        } ?: return null

        val adaptive = drawable as? AdaptiveIconDrawable ?: return null
        val monoRaw = runCatching { adaptive.monochrome }.getOrNull() ?: return null
        val mono = monoRaw.constantState?.newDrawable()?.mutate() ?: monoRaw.mutate()

        val size = ICON_PX
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val r = size * 0.5f - 0.5f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                size * 0.32f,
                size * 0.28f,
                size * 0.72f,
                intArrayOf(Color.parseColor("#2B425E"), Color.parseColor("#213349"), Color.parseColor("#1B2A3C")),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(cx, cy, r, bgPaint)

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(36, 189, 217, 255)
        }
        c.drawCircle(cx, cy, r - 1f, rimPaint)

        // AdaptiveIconDrawable 的 monochrome 图层采用 108dp 全幅（安全区 66dp），按 -10% 边距绘制居中饱满
        val fgPad = -(size * 0.08f).toInt()
        mono.colorFilter = android.graphics.PorterDuffColorFilter(
            Color.parseColor("#BDD9FF"),
            android.graphics.PorterDuff.Mode.SRC_IN
        )
        mono.setBounds(fgPad, fgPad, size - fgPad, size - fgPad)
        mono.draw(c)

        val clipped = cropBitmapToCircle(out, size)
        out.recycle()
        adaptiveCache[cacheKey] = clipped
        return clipped
    }

    private fun pickAutoAdaptedPackBitmap(ctx: Context, packId: String, seedKey: String): Bitmap? {
        val hash = (seedKey.hashCode() and 0x7fffffff)
        return when {
            packId == WatchThemeIcons.PACK_WATCHOS || packId == WatchThemeIcons.PACK_GOOGLE -> {
                val idx = (hash % 12) + 1
                val autoId = String.format(Locale.US, "auto_%02d", idx)
                themeBitmaps["$packId:$autoId"] ?: getBundledThemeBitmap(ctx, packId, autoId)
            }
            packId == WatchThemeIcons.PACK_HYPEROS -> {
                val pool = arrayOf("tools", "connection", "device-hub", "devices", "cards", "tasks", "research", "code", "compass", "calendar")
                val chosen = pool[hash % pool.size]
                getBundledThemeBitmap(ctx, packId, chosen)
            }
            packId == WatchThemeIcons.PACK_ORBIT -> {
                val pool = arrayOf("tools", "connection", "device-hub", "devices", "cards", "tasks", "research", "code", "compass", "vitality")
                val chosen = pool[hash % pool.size]
                orbitBitmaps[chosen]
            }
            else -> null
        }
    }

    /**
     * 通用纯色圆底适配渲染器（仅当用户手动为单个应用选择「通用适配框」时使用）：
     * 无外圈白边、无刺眼光晕；若原图标是 AdaptiveIconDrawable 则直接提取前景层居中绘制，避免「圆套圆」。
     */
    fun getUniversalAdaptiveBitmap(
        ctx: Context,
        packageName: String?,
        componentKey: String,
        label: String?,
        fallbackDrawable: Drawable?
    ): Bitmap {
        val cacheKey = "a:$componentKey"
        adaptiveCache[cacheKey]?.let { return it }

        val drawable = fallbackDrawable ?: run {
            if (!packageName.isNullOrBlank()) {
                runCatching { ctx.packageManager.getApplicationIcon(packageName) }.getOrNull()
            } else null
        }
        val nativeBmp = if (drawable != null) renderDrawableToCircle(drawable) else renderLetterCircle(label)

        // 从原标采样提取和谐纯色梯度，贴近澎湃手表原标纯圆质感（零描边、零外环光圈）
        val accent = sampleAccentColor(nativeBmp)
        val hsv = FloatArray(3)
        Color.colorToHSV(accent, hsv)
        val topColor = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.58f).coerceIn(0.16f, 0.68f), (hsv[2] * 0.50f + 0.24f).coerceIn(0.30f, 0.62f)))
        val botColor = Color.HSVToColor(floatArrayOf(hsv[0], (hsv[1] * 0.68f).coerceIn(0.20f, 0.74f), (hsv[2] * 0.34f + 0.14f).coerceIn(0.18f, 0.40f)))

        val size = ICON_PX
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val r = size * 0.5f - 0.5f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f, 0f, 0f, size.toFloat(),
                topColor, botColor,
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(cx, cy, r, bgPaint)

        val fgDrawable = if (Build.VERSION.SDK_INT >= 26 && drawable is AdaptiveIconDrawable) {
            drawable.foreground
        } else null

        if (fgDrawable != null) {
            val fgPad = -(size * 0.10f).toInt()
            fgDrawable.setBounds(fgPad, fgPad, size - fgPad, size - fgPad)
            fgDrawable.draw(c)
        } else {
            val inset = size * 0.14f
            c.drawBitmap(
                nativeBmp,
                null,
                RectF(inset, inset, size - inset, size - inset),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
        }

        val clipped = cropBitmapToCircle(out, size)
        out.recycle()
        adaptiveCache[cacheKey] = clipped
        return clipped
    }

    private fun sampleAccentColor(bmp: Bitmap): Int {
        var rSum = 0L; var gSum = 0L; var bSum = 0L; var cnt = 0L
        val step = (bmp.width / 8).coerceAtLeast(1)
        var y = step
        while (y < bmp.height - step) {
            var x = step
            while (x < bmp.width - step) {
                val px = bmp.getPixel(x, y)
                if (Color.alpha(px) > 160) {
                    val r = Color.red(px); val g = Color.green(px); val b = Color.blue(px)
                    val maxC = maxOf(r, g, b); val minC = minOf(r, g, b)
                    if (maxC - minC > 24) {
                        rSum += r; gSum += g; bSum += b; cnt++
                    }
                }
                x += step
            }
            y += step
        }
        return if (cnt > 0) Color.rgb((rSum / cnt).toInt(), (gSum / cnt).toInt(), (bSum / cnt).toInt())
        else Color.rgb(66, 133, 244)
    }

    fun getNativeCircleBitmap(
        ctx: Context,
        packageName: String?,
        componentKey: String,
        label: String?,
        fallbackDrawable: Drawable?
    ): Bitmap {
        val cacheKey = "n:$componentKey"
        fallbackCache[cacheKey]?.let { return it }

        val drawable = fallbackDrawable ?: run {
            if (!packageName.isNullOrBlank()) {
                try {
                    ctx.packageManager.getApplicationIcon(packageName)
                } catch (_: Throwable) {
                    null
                }
            } else null
        }

        val rendered = if (drawable != null) {
            renderDrawableToCircle(drawable)
        } else {
            renderLetterCircle(label)
        }
        fallbackCache[cacheKey] = rendered
        return rendered
    }

    fun clearFallbackCache() {
        fallbackCache.clear()
        resolvedCache.clear()
        cacheGeneration++
    }

    fun getSwitcherBitmap(): Bitmap {
        cachedSwitcherBitmap?.let { return it }
        val size = ICON_PX
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = size * 0.5f
        val cy = size * 0.5f
        val radius = size * 0.5f - 1f

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - radius * 0.25f,
                cy - radius * 0.28f,
                radius * 1.45f,
                intArrayOf(Color.parseColor("#353B41"), Color.parseColor("#262B30"), Color.parseColor("#1E2226")),
                floatArrayOf(0f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, bgPaint)

        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(26, 255, 255, 255)
        }
        canvas.drawCircle(cx, cy, radius - 1f, rimPaint)

        val dotRadius = size * 0.090f
        val ringDist = size * 0.260f
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        dotPaint.color = Color.parseColor("#5FA0FF")
        canvas.drawCircle(cx, cy, dotRadius, dotPaint)

        val outerDots = listOf(
            -90.0 to Color.parseColor("#F03E5E"),
            -30.0 to Color.parseColor("#FFAB40"),
            30.0 to Color.parseColor("#B488FF"),
            90.0 to Color.parseColor("#F3F6FA"),
            150.0 to Color.parseColor("#7BE499"),
            -150.0 to Color.parseColor("#DCE857")
        )
        for ((deg, color) in outerDots) {
            val rad = Math.toRadians(deg)
            val dx = cx + (ringDist * cos(rad)).toFloat()
            val dy = cy + (ringDist * sin(rad)).toFloat()
            dotPaint.color = color
            canvas.drawCircle(dx, dy, dotRadius, dotPaint)
        }

        cachedSwitcherBitmap = bmp
        return bmp
    }

    private fun decodeCircularBitmap(stream: InputStream): Bitmap? {
        val raw = BitmapFactory.decodeStream(stream) ?: return null
        return try {
            cropBitmapToCircle(raw, ICON_PX)
        } finally {
            if (!raw.isRecycled) raw.recycle()
        }
    }

    private fun decodeCircularBitmapBytes(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        val maxSide = maxOf(opts.outWidth, opts.outHeight)
        while (maxSide / (sample * 2) >= ICON_PX) sample *= 2
        val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decOpts) ?: return null
        return try {
            cropBitmapToCircle(raw, ICON_PX)
        } finally {
            if (!raw.isRecycled) raw.recycle()
        }
    }

    private fun cropBitmapToCircle(src: Bitmap, outSize: Int): Bitmap {
        val out = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val matrix = Matrix()
        val scaleX = outSize.toFloat() / src.width.coerceAtLeast(1)
        val scaleY = outSize.toFloat() / src.height.coerceAtLeast(1)
        val scale = maxOf(scaleX, scaleY)
        val dx = (outSize - src.width * scale) * 0.5f
        val dy = (outSize - src.height * scale) * 0.5f
        matrix.setScale(scale, scale)
        matrix.postTranslate(dx, dy)
        shader.setLocalMatrix(matrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        val r = outSize * 0.5f - 0.5f
        canvas.drawCircle(outSize * 0.5f, outSize * 0.5f, r, paint)
        return out
    }

    private fun renderDrawableToCircle(drawable: Drawable): Bitmap {
        val temp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val tc = Canvas(temp)
        if (Build.VERSION.SDK_INT >= 26 && drawable is AdaptiveIconDrawable) {
            // 原生 AdaptiveIconDrawable 本身已包含 108dp->72dp 安全裁切与圆形遮罩，0..ICON_PX 直接按原尺寸绘制，绝不额外放大裁剪！
            drawable.setBounds(0, 0, ICON_PX, ICON_PX)
            drawable.draw(tc)
            val out = cropBitmapToCircle(temp, ICON_PX)
            temp.recycle()
            return out
        } else if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
            val bmp = drawable.bitmap
            val bw = bmp.width.coerceAtLeast(1).toFloat()
            val bh = bmp.height.coerceAtLeast(1).toFloat()
            val scale = minOf(ICON_PX / bw, ICON_PX / bh)
            val dw = bw * scale
            val dh = bh * scale
            val left = (ICON_PX - dw) * 0.5f
            val top = (ICON_PX - dh) * 0.5f
            tc.drawBitmap(
                bmp,
                null,
                RectF(left, top, left + dw, top + dh),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            )
            // 仅在原位图四边不透明（矩形满铺图标）时才做圆形外框蒙版；原本就是圆形/透明底的图标直接 1:1 保留原大小不裁剪不缩放！
            val opaqueEdges =
                Color.alpha(temp.getPixel(ICON_PX / 2, 2)) > 200 &&
                Color.alpha(temp.getPixel(2, ICON_PX / 2)) > 200
            if (!opaqueEdges) {
                return temp
            }
            val out = cropBitmapToCircle(temp, ICON_PX)
            temp.recycle()
            return out
        } else {
            drawable.setBounds(0, 0, ICON_PX, ICON_PX)
            drawable.draw(tc)
            val opaqueEdges =
                Color.alpha(temp.getPixel(ICON_PX / 2, 2)) > 200 &&
                Color.alpha(temp.getPixel(2, ICON_PX / 2)) > 200
            if (!opaqueEdges) {
                return temp
            }
            val out = cropBitmapToCircle(temp, ICON_PX)
            temp.recycle()
            return out
        }
    }

    private fun tryTrimSolidShape(src: Bitmap): Bitmap? {
        val w = src.width
        val h = src.height
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if (Color.alpha(src.getPixel(x, y)) > 48) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
                x += 2
            }
            y += 2
        }
        if (maxX <= minX || maxY <= minY) return null
        val bw = (maxX - minX + 1).coerceAtMost(w - minX)
        val bh = (maxY - minY + 1).coerceAtMost(h - minY)
        if (bw < w / 2 || bh < h / 2) return null
        if (kotlin.math.abs(bw - bh) > w * 0.16f) return null
        val midX = (minX + maxX) / 2
        val midY = (minY + maxY) / 2
        val edgeInset = 4.coerceAtMost(minOf(bw, bh) / 6)
        val solidEdges =
            Color.alpha(src.getPixel(midX, (minY + edgeInset).coerceIn(0, h - 1))) > 180 &&
            Color.alpha(src.getPixel(midX, (maxY - edgeInset).coerceIn(0, h - 1))) > 180 &&
            Color.alpha(src.getPixel((minX + edgeInset).coerceIn(0, w - 1), midY)) > 180 &&
            Color.alpha(src.getPixel((maxX - edgeInset).coerceIn(0, w - 1), midY)) > 180
        if (!solidEdges) return null
        return Bitmap.createBitmap(src, minX, minY, bw, bh)
    }

    private fun renderLetterCircle(label: String?): Bitmap {
        val out = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2E3742") }
        c.drawCircle(ICON_PX * 0.5f, ICON_PX * 0.5f, ICON_PX * 0.5f - 0.5f, bg)
        val ch = label?.trim()?.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = ICON_PX * 0.44f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val fm = tp.fontMetrics
        val baseline = ICON_PX * 0.5f - (fm.ascent + fm.descent) * 0.5f
        c.drawText(ch, ICON_PX * 0.5f, baseline, tp)
        return out
    }
}
