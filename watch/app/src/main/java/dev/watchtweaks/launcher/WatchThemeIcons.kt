package dev.watchtweaks.launcher

/**
 * WatchTweaks 内置真实原版手表图标包元数据中心（v2.2 彻底替换掉旧版假仿绘矢量）。
 *
 * 五大真实图标主题 + 系统原生：
 * - `hyperos`：澎湃手表 Watch 5 原包（直接提取自小米 Watch 5 官方固件 PNG/WebP + 原生矢量）
 * - `harmonyos`：华为鸿蒙 6 光感原包（HarmonyOS 6.0.0.48 原生分层 + 官方 HMSymbol 2.3 光感玻璃层）
 * - `watchos`：苹果原包 iOS 18 / watchOS（提取自 Apple 原版高精图标包）
 * - `google`：谷歌原生 Wear OS（提取自 Wear OS 官方原生 Google 应用矢量与自适应图标）
 * - `orbit`：星屿 Orbit-Isles（49 枚原创几何圆形 PNG）
 * - `native`：系统原生图标（全部保留应用自身原图标）
 */
object WatchThemeIcons {

    const val PACK_HYPEROS = "hyperos"
    const val PACK_HARMONYOS = "harmonyos"
    const val PACK_WATCHOS = "watchos"
    const val PACK_GOOGLE = "google"
    const val PACK_ORBIT = "orbit"
    const val PACK_NATIVE = "native"
    const val PACK_CUSTOM_PREFIX = "custom:"

    data class BuiltinPackInfo(
        val id: String,
        val name: String,
        val subtitle: String
    )

    val BUILTIN_PACKS: List<BuiltinPackInfo> = listOf(
        BuiltinPackInfo(PACK_HYPEROS, "澎湃手表 Watch 5", "小米 Watch 5 官方固件真实原标"),
        BuiltinPackInfo(PACK_WATCHOS, "苹果 iOS / watchOS", "GitHub 开源 iOS 18/26 真实圆形原标"),
        BuiltinPackInfo(PACK_GOOGLE, "谷歌莫奈 Monet", "开源 Lawnicons Material You 莫奈圆标"),
        BuiltinPackInfo(PACK_ORBIT, "星屿 Orbit-Isles", "49 枚原创几何圆形图标"),
        BuiltinPackInfo(PACK_NATIVE, "系统原生图标", "全部保留应用自身原图标（不裁剪）")
    )

    /** 运行时按资源存在性过滤（开源构建排除 assets/orbit_isles 时自动隐藏「星屿」） */
    fun availableBuiltinPacks(ctx: android.content.Context): List<BuiltinPackInfo> {
        val hasOrbit = runCatching {
            val list = ctx.assets.list("orbit_isles")
            !list.isNullOrEmpty()
        }.getOrDefault(false)
        return if (hasOrbit) BUILTIN_PACKS else BUILTIN_PACKS.filterNot { it.id == PACK_ORBIT }
    }

    val BUNDLED_REAL_PACKS: Set<String> = setOf(
        PACK_HYPEROS,
        PACK_WATCHOS,
        PACK_GOOGLE
    )

    /** 兼容旧版配置迁移 */
    fun normalizePackId(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return PACK_HYPEROS
        if (clean.startsWith(PACK_CUSTOM_PREFIX)) return clean
        return when (clean) {
            PACK_HYPEROS, PACK_WATCHOS, PACK_GOOGLE, PACK_ORBIT, PACK_NATIVE -> clean
            else -> PACK_HYPEROS
        }
    }

    /** 所有内置主题共同支持的 36 个核心手表图标 ID 与中文名 */
    val CORE_ICON_METAS: List<OrbitIconPack.OrbitIconMeta> = listOf(
        OrbitIconPack.OrbitIconMeta("settings", "设置"),
        OrbitIconPack.OrbitIconMeta("sport", "运动健康"),
        OrbitIconPack.OrbitIconMeta("vitality", "全身体检"),
        OrbitIconPack.OrbitIconMeta("heart", "心率"),
        OrbitIconPack.OrbitIconMeta("oxygen", "血氧"),
        OrbitIconPack.OrbitIconMeta("sleep", "睡眠"),
        OrbitIconPack.OrbitIconMeta("stress", "压力"),
        OrbitIconPack.OrbitIconMeta("breathing", "呼吸"),
        OrbitIconPack.OrbitIconMeta("activity", "活动三环"),
        OrbitIconPack.OrbitIconMeta("phone", "电话"),
        OrbitIconPack.OrbitIconMeta("contacts", "联系人"),
        OrbitIconPack.OrbitIconMeta("message", "信息"),
        OrbitIconPack.OrbitIconMeta("chat", "微信社交"),
        OrbitIconPack.OrbitIconMeta("calendar", "日历"),
        OrbitIconPack.OrbitIconMeta("alarm", "闹钟"),
        OrbitIconPack.OrbitIconMeta("timer", "计时器"),
        OrbitIconPack.OrbitIconMeta("stopwatch", "秒表"),
        OrbitIconPack.OrbitIconMeta("world-clock", "世界时钟"),
        OrbitIconPack.OrbitIconMeta("weather", "天气"),
        OrbitIconPack.OrbitIconMeta("map", "地图"),
        OrbitIconPack.OrbitIconMeta("navigation", "导航"),
        OrbitIconPack.OrbitIconMeta("music", "音乐"),
        OrbitIconPack.OrbitIconMeta("headphones", "耳机"),
        OrbitIconPack.OrbitIconMeta("wallet", "钱包"),
        OrbitIconPack.OrbitIconMeta("card-holder", "卡包"),
        OrbitIconPack.OrbitIconMeta("compass", "指南针"),
        OrbitIconPack.OrbitIconMeta("flashlight", "手电筒"),
        OrbitIconPack.OrbitIconMeta("calculator", "计算器"),
        OrbitIconPack.OrbitIconMeta("camera", "相机"),
        OrbitIconPack.OrbitIconMeta("recorder", "录音"),
        OrbitIconPack.OrbitIconMeta("find-phone", "查找手机"),
        OrbitIconPack.OrbitIconMeta("voice-assistant", "语音助手"),
        OrbitIconPack.OrbitIconMeta("tasks", "提醒待办"),
        OrbitIconPack.OrbitIconMeta("devices", "互联设备"),
        OrbitIconPack.OrbitIconMeta("tools", "工具箱"),
        OrbitIconPack.OrbitIconMeta("cards", "应用商店")
    )

    fun isBundledRealPack(packId: String): Boolean = packId in BUNDLED_REAL_PACKS

    /** 兼容旧调用名 */
    fun isProceduralPack(packId: String): Boolean = isBundledRealPack(packId)

    fun packDisplayName(packId: String): String {
        val norm = normalizePackId(packId)
        BUILTIN_PACKS.firstOrNull { it.id == norm }?.let { return it.name }
        if (norm.startsWith(PACK_CUSTOM_PREFIX)) {
            return "自定义包·${norm.removePrefix(PACK_CUSTOM_PREFIX)}"
        }
        return "澎湃手表 Watch 5"
    }

    /** 归一化辅助语义 ID 到核心槽位，保证任意包名映射都能命中 */
    fun canonicalIconId(rawId: String): String = when (rawId) {
        "training", "workout-log", "stand" -> "sport"
        "stream-audio", "audiobook" -> "music"
        "offline-map" -> "navigation"
        "device-hub", "connection" -> "devices"
        "research", "cycle", "temperature", "altitude" -> "vitality"
        "code" -> "tools"
        else -> rawId
    }
}
