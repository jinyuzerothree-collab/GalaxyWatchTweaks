package dev.watchtweaks

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 供手表端 UI 自检 LSPosed 模块是否真正激活（MainHook 会在 dev.watchtweaks 进程把返回值改为 true）。
 */
object WatchTweaksStatus {
    fun isModuleActive(): Boolean = false
}

/**
 * 按键映射与系统行为配置中心（v1.1 三通道毫秒级热同步 + GLOBAL 全局兜底版）。
 *
 * 彻底解决「修改按键绑定不立即生效」的根因：
 * 1. App 侧所有修改均使用 commit() 同步落盘并写入递增 updated_at 版本戳，紧接着发送 ACTION_KEYMAP_SYNC 实时广播；
 * 2. Hook 侧同时整合「实时广播缓存 + XSharedPreferences（按 updated_at 自动热重载）+ ConfigProvider 后台兜底」，
 *    永远以 updated_at 最新者为准，不再出现旧广播锁死配置或 XSharedPreferences 缓存不刷新的问题；
 * 3. 新增 Page.GLOBAL（全局通用）：任一具体页面未单独覆写时自动继承全局绑定，支持全页面一键生效也支持按页独立覆盖或显式禁用。
 */
object KeyMap {

    const val MODULE_PKG = "dev.watchtweaks"
    const val PREFS = "watchtweaks_keymap"
    const val GESTURE_PREFS = "watchtweaks_gestures"
    const val SETTINGS_PREFS = "watchtweaks"

    const val ACTION_KEYMAP_SYNC = "dev.watchtweaks.ACTION_KEYMAP_SYNC"
    const val ACTION_LAUNCHER_SYNC = "dev.watchtweaks.ACTION_LAUNCHER_SYNC"
    const val ACTION_SIDEBAR_STATE = "dev.watchtweaks.ACTION_SIDEBAR_STATE"
    const val ACTION_SIDEBAR_DISMISS = "dev.watchtweaks.ACTION_SIDEBAR_DISMISS"
    const val ACTION_SIDEBAR_GESTURE_CMD = "dev.watchtweaks.ACTION_SIDEBAR_GESTURE_CMD"
    const val ACTION_CONFLICT_PROMPT = "dev.watchtweaks.ACTION_CONFLICT_PROMPT"
    const val ACTION_CONFLICT_RESULT = "dev.watchtweaks.ACTION_CONFLICT_RESULT"
    const val ACTION_CONFLICT_DISMISS = "dev.watchtweaks.ACTION_CONFLICT_DISMISS"
    const val EXTRA_CONFLICT_ID = "conflict_id"
    const val EXTRA_CONFLICT_GESTURE = "conflict_gesture"
    const val EXTRA_CONFLICT_GESTURE_LABEL = "conflict_gesture_label"
    const val EXTRA_CONFLICT_REASON = "conflict_reason"
    const val EXTRA_CONFLICT_ACTION_ID = "conflict_action_id"
    const val EXTRA_CONFLICT_ACTION_LABEL = "conflict_action_label"
    const val EXTRA_CONFLICT_CHOICE = "conflict_choice"
    const val EXTRA_GESTURE_CMD = "gesture_cmd"
    const val EXTRA_KEYMAP_JSON = "keymap_json"
    const val EXTRA_UPDATED_AT = "updated_at"
    const val EXTRA_ENGINE_ENABLED = "engine_enabled"
    const val EXTRA_DELAY_SINGLE = "delay_single_tap"
    const val EXTRA_TAP_WINDOW_MS = "tap_window_ms"
    const val EXTRA_SIDEBAR_DISMISS_KEY = "sidebar_dismiss_key"
    const val EXTRA_SIDEBAR_DISMISS_WRIST = "sidebar_dismiss_wrist"
    const val EXTRA_SIDEBAR_AUTO_UNIVERSAL_GESTURES = "sidebar_auto_universal_gestures"
    const val EXTRA_BEANPOD_GESTURE_MAP = "beanpod_gesture_map"
    const val EXTRA_GESTURE_CONFLICT_POLICY = "gesture_conflict_policy"
    const val EXTRA_GESTURE_CONFLICT_RULES = "gesture_conflict_rules"
    const val EXTRA_HARMONY_LAUNCHER = "harmony_launcher_enabled"
    const val EXTRA_HARMONY_ICON_PACK = "harmony_icon_pack_enabled"
    const val EXTRA_ACTIVE_ICON_PACK = "harmony_active_icon_pack"
    const val EXTRA_CUSTOM_PACKS_JSON = "harmony_custom_packs_json"
    const val EXTRA_LAUNCHER_LAYOUT = "harmony_launcher_layout"
    const val EXTRA_LAUNCHER_SHOW_LABELS = "harmony_launcher_show_labels"
    const val EXTRA_LAUNCHER_BG_COLOR = "harmony_launcher_bg_color"
    const val EXTRA_AUTO_ADAPT_ICONS = "harmony_auto_adapt_icons"
    const val EXTRA_STREAM_LIGHT_ANIM = "stream_light_anim_enabled"
    const val EXTRA_STREAM_LIGHT_POS_Y = "stream_light_pos_y"
    const val EXTRA_STREAM_LIGHT_FOLLOW_KEY = "stream_light_follow_key"
    const val EXTRA_STREAM_LIGHT_AUTO_SPEED = "stream_light_auto_speed"
    const val EXTRA_STREAM_LIGHT_DURATION_MS = "stream_light_duration_ms"
    const val EXTRA_GESTURE_3P_ENABLED = "gesture_3p_enabled"
    const val EXTRA_GESTURE_3P_PKGS = "gesture_3p_pkgs"
    const val EXTRA_CLOUDWRIST_BEZEL_VOLUME = "cloudwrist_bezel_volume"
    const val EXTRA_DISABLE_SWIPE_BACK = "disable_swipe_back"
    const val EXTRA_CUSTOM_ICONS_JSON = "harmony_custom_icons_json"
    const val EXTRA_LAUNCHER_TOP_APPS = "harmony_launcher_top_apps"
    const val EXTRA_LAUNCHER_HIDDEN_APPS = "harmony_launcher_hidden_apps"
    const val EXTRA_ROTARY_HAPTIC = "harmony_rotary_haptic"
    const val EXTRA_LAUNCHER_BLUR = "harmony_launcher_blur"
    const val EXTRA_RADIAL_BOTTOM_SWIPE_LIST = "harmony_radial_bottom_swipe_list"
    const val EXTRA_LAUNCHER_REMOVE_UNINSTALL = "harmony_launcher_remove_uninstall"
    const val EXTRA_LAUNCHER_AUTO_COMPACT = "harmony_launcher_auto_compact"
    const val EXTRA_LAUNCHER_UPDATED_AT = "harmony_launcher_updated_at"

    const val KEY_PINNED = "pinned_apps"
    const val KEY_ENGINE_ENABLED = "engine_enabled"
    const val KEY_DELAY_SINGLE = "delay_single_tap"
    const val KEY_TAP_WINDOW_MS = "tap_window_ms"
    const val KEY_SIDEBAR_DISMISS_KEY = "sidebar_dismiss_key"
    const val KEY_SIDEBAR_DISMISS_WRIST = "sidebar_dismiss_wrist"
    const val KEY_SIDEBAR_AUTO_UNIVERSAL_GESTURES = "sidebar_auto_universal_gestures"
    const val KEY_BEANPOD_GESTURE_MAP = "beanpod_gesture_map"
    const val KEY_GESTURE_CONFLICT_POLICY = "gesture_conflict_policy"
    const val KEY_GESTURE_CONFLICT_RULES = "gesture_conflict_rules_json"
    const val KEY_HARMONY_LAUNCHER = "harmony_launcher_enabled"
    const val KEY_HARMONY_ICON_PACK = "harmony_icon_pack_enabled"
    const val KEY_ACTIVE_ICON_PACK = "harmony_active_icon_pack"
    const val KEY_CUSTOM_PACKS_JSON = "harmony_custom_packs_json"
    const val KEY_HARMONY_QUICKBAR = "harmony_quickbar_enabled"
    const val KEY_LAUNCHER_LAYOUT = "harmony_launcher_layout"
    const val KEY_LAUNCHER_BLUR = "harmony_launcher_blur"
    const val KEY_RADIAL_BOTTOM_SWIPE_LIST = "harmony_radial_bottom_swipe_list"
    const val KEY_LAUNCHER_REMOVE_UNINSTALL = "harmony_launcher_remove_uninstall"
    const val KEY_LAUNCHER_AUTO_COMPACT = "harmony_launcher_auto_compact"
    const val KEY_LAUNCHER_SHOW_LABELS = "harmony_launcher_show_labels"
    const val KEY_LAUNCHER_BG_COLOR = "harmony_launcher_bg_color"
    const val KEY_AUTO_ADAPT_ICONS = "harmony_auto_adapt_icons"
    const val KEY_STREAM_LIGHT_ANIM = "stream_light_anim_enabled"
    const val KEY_STREAM_LIGHT_POS_Y = "stream_light_pos_y"
    const val KEY_STREAM_LIGHT_FOLLOW_KEY = "stream_light_follow_key"
    const val KEY_STREAM_LIGHT_AUTO_SPEED = "stream_light_auto_speed"
    const val KEY_STREAM_LIGHT_DURATION_MS = "stream_light_duration_ms"
    const val KEY_GESTURE_3P_ENABLED = "gesture_3p_enabled"
    const val KEY_GESTURE_3P_PKGS = "gesture_3p_pkgs"
    const val KEY_CLOUDWRIST_BEZEL_VOLUME = "cloudwrist_bezel_volume"
    const val KEY_DISABLE_SWIPE_BACK = "disable_swipe_back"
    const val KEY_CUSTOM_ICONS_JSON = "harmony_custom_icons_json"
    const val KEY_LAUNCHER_TOP_APPS = "harmony_launcher_top_apps"
    const val KEY_LAUNCHER_HIDDEN_APPS = "harmony_launcher_hidden_apps"
    const val KEY_ROTARY_HAPTIC = "harmony_rotary_haptic"
    private const val KEY_LAUNCHER_UPDATED_AT = "_launcher_updated_at"
    private const val KEY_UPDATED_AT = "_updated_at"
    private const val KEY_DEFAULTS_SEEDED = "_defaults_seeded_v3"
    private const val UNBOUND = "__NONE__"

    data class BgColorPreset(val name: String, val hex: String, val colorInt: Int)

    /** 桌面自定义背景色预设（0 表示默认通透磨砂暗底） */
    val LAUNCHER_BG_PRESETS: List<BgColorPreset> = listOf(
        BgColorPreset("默认磨砂", "#0A0E16", 0x00000000),
        BgColorPreset("酷安暗苔绿", "#232B21", 0xFF232B21.toInt()),
        BgColorPreset("曜石纯黑", "#080A0F", 0xFF080A0F.toInt()),
        BgColorPreset("深海藏蓝", "#0D1B2E", 0xFF0D1B2E.toInt()),
        BgColorPreset("暗夜紫晶", "#201329", 0xFF201329.toInt()),
        BgColorPreset("森林墨绿", "#0F261E", 0xFF0F261E.toInt()),
        BgColorPreset("暖砂深棕", "#2A2018", 0xFF2A2018.toInt()),
        BgColorPreset("酒红微醺", "#2A1218", 0xFF2A1218.toInt())
    )

    /** 精简保留三大桌面排版模式（星环聚合 / 弧形蜂窝 均独立支持「有字 / 无字」切换） */
    enum class LauncherLayout(val code: String, val label: String, val subtitle: String) {
        RADIAL("radial", "星环聚合", "6+1 紧密圆环 · 大图标聚拢 · 底部 7 彩点聚合"),
        HONEYCOMB("honeycomb", "弧形蜂窝", "3-4 交错弧形蜂窝 · 仅上下顺滑竖滚"),
        LIST("list", "大弧度列表", "大幅度圆弧大图标+名称 · 无横栏真模糊");

        companion object {
            fun fromCode(code: String?): LauncherLayout = when (code?.trim()?.lowercase()) {
                "radial" -> RADIAL
                "list" -> LIST
                else -> HONEYCOMB
            }
        }
    }

    /** 1:1 复刻 MeoWearLauncher (s4/b4.java) 表圈/滚动触觉反馈 5 档 */
    enum class RotaryHaptic(val code: String, val label: String, val durationMs: Long, val amplitude: Int) {
        OFF("off", "关闭", 0L, 0),
        SYSTEM("system", "跟随系统", 0L, 0),
        LIGHT("light", "轻柔", 10L, 64),
        STANDARD("standard", "标准", 24L, 140),
        STRONG("strong", "强劲", 45L, 255);

        companion object {
            fun fromCode(code: String?): RotaryHaptic =
                values().firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: SYSTEM
        }
    }

    data class CustomPackMeta(
        val id: String,
        val name: String,
        val iconCount: Int,
        val updatedAt: Long
    )

    enum class Page(val label: String, val subtitle: String, val inheritsGlobal: Boolean = true) {
        GLOBAL("全局通用", "亮屏全页面默认生效 · 各页可覆盖", inheritsGlobal = false),
        SCREEN_OFF("息屏时", "息屏 / AOD 专属 · 不继承全局，适合手势亮屏", inheritsGlobal = false),
        FACE("表盘主页", "主表盘与待机返回页"),
        TILE("小组件页", "右滑健康 / 工具磁贴页"),
        NOTIFY("通知页", "左滑消息通知列表"),
        CONTROL("控制中心", "下滑快捷开关面板"),
        LAUNCHER("应用列表", "上滑全部应用页")
    }

    enum class Gesture(val label: String) {
        SINGLE("单击"),
        DOUBLE("双击"),
        TRIPLE("三击"),
        LONG("长按")
    }

    enum class Key(val label: String, val hardwareHint: String) {
        TOP("上键", "主页 / 电源键 (26)"),
        BOTTOM("下键", "返回键 (264)")
    }

    /** 侧边栏唤出后用于收回的实体按键：强制推荐与唤出键相反的另一个按键 */
    enum class SidebarDismissKey(val code: String, val label: String, val shortHint: String) {
        TOP("top", "上键（主页/电源键）", "短按上键收回"),
        BOTTOM("bottom", "下键（返回键）", "短按下键收回"),
        SAME("same", "再次按唤出键 / 点空白", "点空白或再按收回");

        companion object {
            fun fromCode(code: String?): SidebarDismissKey = when (code?.trim()?.lowercase()) {
                "top" -> TOP
                "same" -> SAME
                else -> BOTTOM
            }

            fun oppositeOf(key: Key): SidebarDismissKey =
                if (key == Key.TOP) BOTTOM else TOP
        }
    }

    /** 系统手势冲突处理策略（默认优先系统活跃场景，无冲突场景自动执行自定义） */
    enum class GestureConflictPolicy(val code: String, val label: String, val subtitle: String) {
        SYSTEM_FIRST(
            "system_first",
            "优先系统场景（推荐）",
            "来电/闹钟/计时器/相机/媒体等活跃系统场景优先响应系统，其余无冲突场景自动执行自定义"
        ),
        PER_SPOT(
            "per_spot",
            "按场景逐项自定义",
            "针对每个冲突场景单独指定交给系统或执行自定义"
        ),
        ASK_USER(
            "ask_user",
            "按场景逐项自定义（兼容）",
            "沿用各场景逐项决定规则，不再反复弹窗打扰"
        ),
        ALWAYS_CUSTOM(
            "always_custom",
            "优先自定义（除来电/闹钟）",
            "除来电/闹钟响铃外均优先执行自定义手势"
        );

        companion object {
            fun fromCode(code: String?): GestureConflictPolicy = when (code?.trim()?.lowercase()) {
                "always_custom", "custom_first" -> ALWAYS_CUSTOM
                "per_spot" -> PER_SPOT
                "ask_user" -> PER_SPOT
                else -> SYSTEM_FIRST
            }
        }
    }

    /** Galaxy Watch 7 硬件级手腕 / 掌覆手势（直接对接 SemGestureService + PhoneWindowManager） */
    enum class WristGesture(
        val code: String,
        val label: String,
        val subtitle: String,
        val sensorMask: Int,
        val systemConflictSummary: String
    ) {
        DOUBLE_PINCH(
            "double_pinch",
            "双指互捏",
            "拇指食指捏合两次 (QuickAction)",
            256,
            "与三星原生「双指互捏」存在冲突：系统默认用于接听/挂断来电、关闭闹钟与计时器、媒体播放暂停及遥控拍照。"
        ),
        KNOCK_KNOCK(
            "knock_knock",
            "握拳敲击",
            "握拳上下轻敲两次 (Knock-Knock)",
            4,
            "与三星原生「握拳敲击」快捷启动存在冲突：若系统已配置敲击快捷动作，启用自定义后将接管触发。"
        ),
        SHAKE(
            "shake",
            "摇动手腕",
            "左右快速甩腕 (Shake)",
            1,
            "与三星原生「摇腕关闭提醒/拒接来电」存在冲突：系统默认用于拒接来电、关闭闹钟与提醒通知。"
        ),
        WRIST_NOD(
            "wrist_nod",
            "上下摆腕",
            "抬腕上下轻点 (Nod)",
            2,
            "在三星通用手势开启时可能与焦点切换动作冲突，来电/闹钟期间建议放行系统。"
        ),
        PALM_COVER(
            "palm_cover",
            "掌覆表盘",
            "手掌覆盖屏幕触发 (Palm Cover)",
            223,
            "与三星原生「手掌覆盖息屏 / 来电与闹钟静音」存在冲突。"
        );

        companion object {
            fun fromName(name: String?): WristGesture? =
                values().firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) || it.code.equals(name?.trim(), ignoreCase = true) }

            fun fromSemGestureType(type: Int): WristGesture? = when (type) {
                256 -> DOUBLE_PINCH
                4 -> KNOCK_KNOCK
                1 -> SHAKE
                2 -> WRIST_NOD
                else -> null
            }

            /**
             * 三星 `SemGestureService` 在 `"Access"` 模式（通用手势硬件算法，掩码 248）上报的手势值：
             * - `32` (PINCH1 单捏) -> 映射至 DOUBLE_PINCH（默认：切换下一个）
             * - `64` (PINCH2 双捏) -> 映射至 SHAKE（默认：切换上一个）
             * - `8`  (OCO1 单握拳) -> 映射至 KNOCK_KNOCK（默认：打开当前选中）
             * - `16` (OCO2 双握拳) / `128` (INOUT 甩腕) -> 映射至 WRIST_NOD（默认：收回豌豆荚）
             */
            fun fromAccessSemGestureType(type: Int): WristGesture? = when (type) {
                32 -> DOUBLE_PINCH
                64 -> SHAKE
                8 -> KNOCK_KNOCK
                16, 128 -> WRIST_NOD
                else -> null
            }
        }
    }

    /**
     * 三星手表真实系统手势冲突场景（严格按「页面范围 + 手势类型」精确匹配，绝不误报！）。
     * - 仅在 `Page.SCREEN_OFF`（息屏时）绑定手势时，因来电/闹钟会自动亮屏，与所有亮屏场景零冲突；
     * - 当确实存在冲突时，按每个冲突场景分别询问用户「交给系统」或「执行自定义」，永久保存独立决定。
     */
    enum class SystemConflictSpot(
        val code: String,
        val label: String,
        val systemDesc: String,
        val gestures: Set<WristGesture>,
        val pages: Set<Page>,
        val defaultCustom: Boolean = false,
        val requiresUgsActive: Boolean = false
    ) {
        INCOMING_CALL(
            code = "incoming_call",
            label = "来电接听 / 挂断",
            systemDesc = "来电响铃或通话中，双指互捏接听/挂断、摇腕拒接、掌覆静音",
            gestures = setOf(WristGesture.DOUBLE_PINCH, WristGesture.SHAKE, WristGesture.PALM_COVER),
            pages = setOf(Page.GLOBAL, Page.FACE, Page.NOTIFY),
            defaultCustom = false
        ),
        ALARM_TIMER(
            code = "alarm_timer",
            label = "闹钟与计时器关闭",
            systemDesc = "闹钟或计时器响铃时，双指互捏/摇腕关闭、掌覆静音",
            gestures = setOf(WristGesture.DOUBLE_PINCH, WristGesture.SHAKE, WristGesture.PALM_COVER),
            pages = setOf(Page.GLOBAL, Page.FACE, Page.NOTIFY),
            defaultCustom = false
        ),
        CAMERA_REMOTE(
            code = "camera_remote",
            label = "遥控相机快门",
            systemDesc = "打开相机控制器时，双指互捏触发拍照快门",
            gestures = setOf(WristGesture.DOUBLE_PINCH),
            pages = setOf(Page.GLOBAL),
            defaultCustom = false
        ),
        MEDIA_CONTROL(
            code = "media_control",
            label = "音乐播放 / 暂停",
            systemDesc = "媒体控制器或音乐卡片页面中，双指互捏切换播放/暂停",
            gestures = setOf(WristGesture.DOUBLE_PINCH),
            pages = setOf(Page.GLOBAL, Page.TILE),
            defaultCustom = false
        ),
        NOTIFICATION_ACTION(
            code = "notification_action",
            label = "通知查看 / 清除",
            systemDesc = "通知页面中，双指互捏展开/操作，摇腕清除通知",
            gestures = setOf(WristGesture.DOUBLE_PINCH, WristGesture.SHAKE),
            pages = setOf(Page.GLOBAL, Page.NOTIFY),
            defaultCustom = false
        ),
        QUICK_LAUNCH_KNOCK(
            code = "quick_launch_knock",
            label = "三星握拳敲击快捷启动",
            systemDesc = "系统自带「握拳敲击两次」快捷启动动作",
            gestures = setOf(WristGesture.KNOCK_KNOCK),
            pages = setOf(Page.GLOBAL, Page.FACE, Page.TILE, Page.NOTIFY, Page.CONTROL, Page.LAUNCHER),
            defaultCustom = true
        ),
        PALM_SLEEP(
            code = "palm_sleep",
            label = "手掌覆盖息屏",
            systemDesc = "亮屏时用手掌盖住表盘立即熄灭屏幕",
            gestures = setOf(WristGesture.PALM_COVER),
            pages = setOf(Page.GLOBAL, Page.FACE, Page.TILE, Page.NOTIFY, Page.CONTROL, Page.LAUNCHER),
            defaultCustom = true
        ),
        UNIVERSAL_GESTURES(
            code = "universal_gestures",
            label = "系统通用手势导航",
            systemDesc = "三星无障碍「通用手势」开启时的全局焦点导航",
            gestures = setOf(WristGesture.DOUBLE_PINCH, WristGesture.KNOCK_KNOCK, WristGesture.WRIST_NOD),
            pages = setOf(Page.GLOBAL, Page.FACE, Page.TILE, Page.NOTIFY, Page.CONTROL, Page.LAUNCHER),
            defaultCustom = false,
            requiresUgsActive = true
        );

        companion object {
            fun fromCode(code: String?): SystemConflictSpot? =
                values().firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) }
        }
    }

    fun conflictRuleKey(wg: WristGesture, spot: SystemConflictSpot): String = "${wg.code}:${spot.code}"

    fun parseConflictRulesJson(raw: String?): MutableMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (raw.isNullOrBlank()) return out
        runCatching {
            val obj = JSONObject(raw)
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k).trim().lowercase()
                if (v == "system" || v == "custom") {
                    out[k] = v
                }
            }
        }
        return out
    }

    fun encodeConflictRulesJson(map: Map<String, String>): String {
        val obj = JSONObject()
        for ((k, v) in map) {
            val clean = v.trim().lowercase()
            if (clean == "system" || clean == "custom") {
                obj.put(k, clean)
            }
        }
        return obj.toString()
    }

    /** 豌豆荚展开时的通用手势控制动作（内置三星通用手势模板，并支持用户逐项自定义） */
    enum class BeanPodGestureAction(val code: String, val label: String) {
        NEXT("next", "切换下一个"),
        PREV("prev", "切换上一个"),
        CONFIRM("confirm", "打开当前选中"),
        DISMISS("dismiss", "收回豌豆荚"),
        NONE("none", "不响应");

        companion object {
            fun fromCode(code: String?): BeanPodGestureAction =
                values().firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: NONE
        }
    }

    /** 默认「三星通用手势模板」：双指互捏切换下一项，握拳敲击确认打开，摆腕切上一项，摇腕/掌覆收回 */
    val UNIVERSAL_GESTURE_TEMPLATE: Map<WristGesture, BeanPodGestureAction> = linkedMapOf(
        WristGesture.DOUBLE_PINCH to BeanPodGestureAction.NEXT,
        WristGesture.KNOCK_KNOCK to BeanPodGestureAction.CONFIRM,
        WristGesture.WRIST_NOD to BeanPodGestureAction.PREV,
        WristGesture.SHAKE to BeanPodGestureAction.DISMISS,
        WristGesture.PALM_COVER to BeanPodGestureAction.DISMISS
    )

    fun parseBeanPodGestureMap(rawJson: String?): Map<WristGesture, BeanPodGestureAction> {
        val result = LinkedHashMap<WristGesture, BeanPodGestureAction>(UNIVERSAL_GESTURE_TEMPLATE)
        if (rawJson.isNullOrBlank()) return result
        runCatching {
            val obj = JSONObject(rawJson)
            for (wg in WristGesture.values()) {
                if (obj.has(wg.name)) {
                    result[wg] = BeanPodGestureAction.fromCode(obj.optString(wg.name))
                } else if (obj.has(wg.code)) {
                    result[wg] = BeanPodGestureAction.fromCode(obj.optString(wg.code))
                }
            }
        }
        return result
    }

    fun encodeBeanPodGestureMap(map: Map<WristGesture, BeanPodGestureAction>): String {
        val obj = JSONObject()
        for (wg in WristGesture.values()) {
            obj.put(wg.name, (map[wg] ?: UNIVERSAL_GESTURE_TEMPLATE[wg] ?: BeanPodGestureAction.NONE).code)
        }
        return obj.toString()
    }

    fun getBeanPodGestureMapJsonApp(ctx: Context): String {
        val raw = settingsPrefs(ctx).getString(KEY_BEANPOD_GESTURE_MAP, null)
        return if (raw.isNullOrBlank()) encodeBeanPodGestureMap(UNIVERSAL_GESTURE_TEMPLATE) else raw
    }

    fun getBeanPodGestureMapApp(ctx: Context): Map<WristGesture, BeanPodGestureAction> =
        parseBeanPodGestureMap(getBeanPodGestureMapJsonApp(ctx))

    fun setBeanPodGestureAction(ctx: Context, gesture: WristGesture, action: BeanPodGestureAction) {
        val next = LinkedHashMap(getBeanPodGestureMapApp(ctx))
        next[gesture] = action
        setBeanPodGestureMapJson(ctx, encodeBeanPodGestureMap(next))
    }

    fun applyUniversalGestureTemplate(ctx: Context) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_SIDEBAR_AUTO_UNIVERSAL_GESTURES, true)
            .putString(KEY_BEANPOD_GESTURE_MAP, encodeBeanPodGestureMap(UNIVERSAL_GESTURE_TEMPLATE))
            .commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    fun setBeanPodGestureMapJson(ctx: Context, jsonText: String) {
        val clean = encodeBeanPodGestureMap(parseBeanPodGestureMap(jsonText))
        settingsPrefs(ctx).edit().putString(KEY_BEANPOD_GESTURE_MAP, clean).commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    /** 出厂默认映射落在 GLOBAL，任意页面开箱即用，且可在各独立页面覆盖或解绑 */
    val DEFAULT_BINDINGS: Map<String, String> = mapOf(
        id(Page.GLOBAL, Key.TOP, Gesture.DOUBLE) to "sidebar",
        id(Page.GLOBAL, Key.BOTTOM, Gesture.DOUBLE) to "sidebar",
        id(Page.GLOBAL, Key.TOP, Gesture.LONG) to "flashlight"
    )

    /** 内置动作注册表（全系统直达操作）：id -> (显示名, 执行器) */
    val ACTIONS: LinkedHashMap<String, Pair<String, (Context) -> Unit>> = linkedMapOf(
        "sidebar" to ("打开快捷侧边栏" to { ctx -> Sidebar.show(ctx) }),
        "wake_screen" to ("点亮屏幕（亮屏）" to { ctx -> ShortcutActions.wakeScreen(ctx) }),
        "sleep_screen" to ("熄灭屏幕（流光灭屏）" to { ctx -> ShortcutActions.sleepScreen(ctx) }),
        "screen_toggle" to ("亮屏 / 灭屏切换" to { ctx -> ShortcutActions.toggleScreen(ctx) }),
        "voice_record_now" to ("一键开始录音" to { ctx -> ShortcutActions.startVoiceRecording(ctx) }),
        "recents" to ("最近应用（多任务）" to { ctx -> ShortcutActions.openRecents(ctx) }),
        "home" to ("返回表盘主页" to { ctx -> ShortcutActions.goHome(ctx) }),
        "back" to ("返回上一级" to { ctx -> ShortcutActions.goBack(ctx) }),
        "notifications" to ("展开通知中心" to { ctx -> ShortcutActions.expandNotifications(ctx) }),
        "quick_settings" to ("展开控制中心" to { ctx -> ShortcutActions.expandQuickSettings(ctx) }),
        "screenshot" to ("立即截屏" to { ctx -> ShortcutActions.takeScreenshot(ctx) }),
        "flashlight" to ("手电筒开关" to { ctx -> ShortcutActions.toggleFlashlight(ctx) }),
        "media_play_pause" to ("媒体播放 / 暂停" to { ctx -> ShortcutActions.dispatchMediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }),
        "media_next" to ("媒体下一曲" to { ctx -> ShortcutActions.dispatchMediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }),
        "media_prev" to ("媒体上一曲" to { ctx -> ShortcutActions.dispatchMediaKey(ctx, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) }),
        "volume_up" to ("媒体音量 +" to { ctx -> ShortcutActions.adjustVolume(ctx, android.media.AudioManager.ADJUST_RAISE) }),
        "volume_down" to ("媒体音量 -" to { ctx -> ShortcutActions.adjustVolume(ctx, android.media.AudioManager.ADJUST_LOWER) }),
        "brightness_up" to ("屏幕亮度 +" to { ctx -> ShortcutActions.adjustBrightness(ctx, 36) }),
        "brightness_down" to ("屏幕亮度 -" to { ctx -> ShortcutActions.adjustBrightness(ctx, -36) }),
        "waterlock" to ("水锁 / 排水" to { ctx -> ShortcutActions.toggleWaterLock(ctx) }),
        "bedtime" to ("睡眠模式" to { ctx -> ShortcutActions.toggleBedtime(ctx) }),
        "theater" to ("剧院模式" to { ctx -> ShortcutActions.toggleTheater(ctx) }),
        "powersave" to ("省电模式" to { ctx -> ShortcutActions.togglePowerSave(ctx) }),
        "airplane" to ("飞行模式" to { ctx -> ShortcutActions.toggleAirplane(ctx) }),
        "dnd" to ("勿扰开 / 关" to { ctx ->
            if (ShortcutActions.isDndOn(ctx)) ShortcutActions.dndOff(ctx) else ShortcutActions.dndOn(ctx)
        }),
        "touchlock" to ("触屏锁定" to { ctx -> ShortcutActions.toggleTouchLock(ctx) }),
        "mute" to ("一键静音" to { ctx -> ShortcutActions.mute(ctx) }),
        "unmute" to ("恢复音量" to { ctx -> ShortcutActions.unmute(ctx) }),
        "stamina" to ("运动耐力模式" to { ctx -> ShortcutActions.toggleStamina(ctx) }),
        "tweaks_settings" to ("WatchTweaks 设置" to { ctx -> Sidebar.showSettings(ctx) })
    )

    fun id(page: Page, key: Key, gesture: Gesture): String =
        "${page.name}|${key.name}|${gesture.name}"

    fun wristId(page: Page, gesture: WristGesture): String =
        "W|${page.name}|${gesture.name}"

    fun bindWrist(ctx: Context, page: Page, gesture: WristGesture, actionId: String) {
        ensureDefaultsSeeded(ctx)
        val sp = prefs(ctx)
        sp.edit()
            .putString(wristId(page, gesture), actionId)
            .putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp))
            .commit()
        notifyHookSync(ctx)
    }

    fun unbindWrist(ctx: Context, page: Page, gesture: WristGesture, blockGlobal: Boolean = !page.inheritsGlobal) {
        ensureDefaultsSeeded(ctx)
        val sp = prefs(ctx)
        val editor = sp.edit()
        if (!page.inheritsGlobal || blockGlobal) {
            editor.putString(wristId(page, gesture), UNBOUND)
        } else {
            editor.remove(wristId(page, gesture))
        }
        editor.putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp))
        editor.commit()
        notifyHookSync(ctx)
    }

    fun lookupWristRawApp(ctx: Context, page: Page, gesture: WristGesture): String? {
        val sp = prefs(ctx)
        val slot = wristId(page, gesture)
        if (sp.contains(slot)) return sp.getString(slot, null)
        return null
    }

    fun lookupWristApp(ctx: Context, page: Page, gesture: WristGesture): String? {
        val direct = lookupWristRawApp(ctx, page, gesture)
        if (direct != null) return normalizeActionId(direct)
        if (page.inheritsGlobal) {
            return normalizeActionId(lookupWristRawApp(ctx, Page.GLOBAL, gesture))
        }
        return null
    }

    fun isWristExplicitlyBlockedOnPage(ctx: Context, page: Page, gesture: WristGesture): Boolean =
        page.inheritsGlobal && lookupWristRawApp(ctx, page, gesture) == UNBOUND

    fun isWristInheritingGlobal(ctx: Context, page: Page, gesture: WristGesture): Boolean =
        page.inheritsGlobal &&
            lookupWristRawApp(ctx, page, gesture) == null &&
            normalizeActionId(lookupWristRawApp(ctx, Page.GLOBAL, gesture)) != null

    fun describeWristSlotForUi(ctx: Context, page: Page, gesture: WristGesture): String {
        val raw = lookupWristRawApp(ctx, page, gesture)
        if (page.inheritsGlobal) {
            if (raw == UNBOUND) return "本页禁用（透传系统）"
            if (raw == null) {
                val globalAct = normalizeActionId(lookupWristRawApp(ctx, Page.GLOBAL, gesture))
                if (globalAct != null) return "继承全局：${describeAction(ctx, globalAct)}"
                return "系统默认（透传）"
            }
        }
        return describeAction(ctx, normalizeActionId(raw))
    }

    fun countWristBindingsForPage(ctx: Context, page: Page): Int {
        var count = 0
        for (g in WristGesture.values()) {
            if (normalizeActionId(lookupWristRawApp(ctx, page, g)) != null) count++
        }
        return count
    }

    fun totalWristBindingCount(ctx: Context): Int = Page.values().sumOf { countWristBindingsForPage(ctx, it) }

    // ---------- App 进程侧读写（commit 同步落盘 + 广播热同步） ----------

    @Suppress("DEPRECATION")
    private fun worldReadablePrefs(ctx: Context, name: String): SharedPreferences = try {
        ctx.getSharedPreferences(name, Context.MODE_WORLD_READABLE)
    } catch (_: SecurityException) {
        ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    fun prefs(ctx: Context): SharedPreferences = worldReadablePrefs(ctx, PREFS)

    fun settingsPrefs(ctx: Context): SharedPreferences = worldReadablePrefs(ctx, SETTINGS_PREFS)

    fun gesturePrefs(ctx: Context): SharedPreferences = worldReadablePrefs(ctx, GESTURE_PREFS)

    fun updatedAtApp(ctx: Context): Long = prefs(ctx).getLong(KEY_UPDATED_AT, 0L)

    private fun nextVersionTimestamp(sp: SharedPreferences): Long {
        val prev = sp.getLong(KEY_UPDATED_AT, 0L)
        val now = System.currentTimeMillis()
        return if (now > prev) now else prev + 1L
    }

    /** 首次运行写入出厂默认映射，并迁移旧版 FACE 默认到 GLOBAL（若用户尚未自定义） */
    fun ensureDefaultsSeeded(ctx: Context) {
        val sp = prefs(ctx)
        if (sp.getBoolean(KEY_DEFAULTS_SEEDED, false)) return
        val editor = sp.edit()
        for ((k, v) in DEFAULT_BINDINGS) {
            if (!sp.contains(k)) {
                editor.putString(k, v)
            }
        }
        editor.putBoolean(KEY_DEFAULTS_SEEDED, true)
        editor.putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp))
        editor.commit()
        notifyHookSync(ctx)
    }

    fun bind(ctx: Context, page: Page, key: Key, gesture: Gesture, actionId: String) {
        ensureDefaultsSeeded(ctx)
        val sp = prefs(ctx)
        sp.edit()
            .putString(id(page, key, gesture), actionId)
            .putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp))
            .commit()
        notifyHookSync(ctx)
    }

    /**
     * 解绑指定槽位：
     * - GLOBAL 页写入 UNBOUND（关闭全局默认）；
     * - 具体子页移除该页覆盖（或显式写入 UNBOUND 屏蔽全局），这里按传入参数区分：
     *   blockGlobal=true 时强制该页透传系统默认，即使 GLOBAL 绑定了动作；
     *   blockGlobal=false 时恢复继承 GLOBAL。
     */
    fun unbind(ctx: Context, page: Page, key: Key, gesture: Gesture, blockGlobal: Boolean = !page.inheritsGlobal) {
        ensureDefaultsSeeded(ctx)
        val sp = prefs(ctx)
        val editor = sp.edit()
        if (!page.inheritsGlobal || blockGlobal) {
            editor.putString(id(page, key, gesture), UNBOUND)
        } else {
            editor.remove(id(page, key, gesture))
        }
        editor.putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp))
        editor.commit()
        notifyHookSync(ctx)
    }

    fun resetDefaults(ctx: Context) {
        val sp = prefs(ctx)
        val ts = nextVersionTimestamp(sp)
        val editor = sp.edit().clear()
        for ((k, v) in DEFAULT_BINDINGS) {
            editor.putString(k, v)
        }
        editor.putBoolean(KEY_DEFAULTS_SEEDED, true)
        editor.putLong(KEY_UPDATED_AT, ts)
        editor.commit()
        notifyHookSync(ctx)
    }

    /** App 进程读取该页显式值（不展开 GLOBAL 继承，用于 UI 准确展示“继承全局”或“显式透传”） */
    fun lookupRawApp(ctx: Context, page: Page, key: Key, gesture: Gesture): String? {
        val sp = prefs(ctx)
        val slot = id(page, key, gesture)
        if (sp.contains(slot)) return sp.getString(slot, null)
        if (!sp.getBoolean(KEY_DEFAULTS_SEEDED, false)) return DEFAULT_BINDINGS[slot]
        return null
    }

    /** App 进程读取最终生效动作（含 GLOBAL 继承；SCREEN_OFF 独立不继承全局；null 表示系统默认透传） */
    fun lookup(ctx: Context, page: Page, key: Key, gesture: Gesture): String? {
        val direct = lookupRawApp(ctx, page, key, gesture)
        if (direct != null) return normalizeActionId(direct)
        if (page.inheritsGlobal) {
            return normalizeActionId(lookupRawApp(ctx, Page.GLOBAL, key, gesture))
        }
        return null
    }

    fun isExplicitlyBlockedOnPage(ctx: Context, page: Page, key: Key, gesture: Gesture): Boolean =
        page.inheritsGlobal && lookupRawApp(ctx, page, key, gesture) == UNBOUND

    fun isInheritingGlobal(ctx: Context, page: Page, key: Key, gesture: Gesture): Boolean =
        page.inheritsGlobal &&
            lookupRawApp(ctx, page, key, gesture) == null &&
            normalizeActionId(lookupRawApp(ctx, Page.GLOBAL, key, gesture)) != null

    fun countBindingsForPage(ctx: Context, page: Page): Int {
        var count = 0
        for (key in Key.values()) {
            for (gesture in Gesture.values()) {
                val raw = lookupRawApp(ctx, page, key, gesture)
                if (normalizeActionId(raw) != null) count++
            }
        }
        return count
    }

    fun totalBindingCount(ctx: Context): Int = Page.values().sumOf { countBindingsForPage(ctx, it) }

    fun describeAction(ctx: Context, actionId: String?): String {
        if (actionId.isNullOrBlank() || actionId == UNBOUND) return "系统默认（透传）"
        ACTIONS[actionId]?.let { return it.first }
        if (actionId.startsWith("app:")) {
            val pkg = actionId.removePrefix("app:")
            return "应用：${Apps.labelForPackage(ctx, pkg)}"
        }
        if (actionId.startsWith("activity:")) {
            val rest = actionId.removePrefix("activity:")
            val slash = rest.indexOf('/')
            if (slash > 0) {
                val pkg = rest.substring(0, slash)
                val cls = rest.substring(slash + 1)
                val appLabel = Apps.labelForPackage(ctx, pkg)
                val shortCls = cls.substringAfterLast('.').substringAfterLast('$')
                return "$appLabel · $shortCls"
            }
            return "活动：${rest.substringAfterLast('.')}"
        }
        if (actionId.startsWith("cmd:")) {
            return "命令：${actionId.removePrefix("cmd:").take(20)}"
        }
        return actionId
    }

    fun describeSlotForUi(ctx: Context, page: Page, key: Key, gesture: Gesture): String {
        val raw = lookupRawApp(ctx, page, key, gesture)
        if (page.inheritsGlobal) {
            if (raw == UNBOUND) return "本页禁用（透传系统）"
            if (raw == null) {
                val globalAct = normalizeActionId(lookupRawApp(ctx, Page.GLOBAL, key, gesture))
                if (globalAct != null) return "继承全局：${describeAction(ctx, globalAct)}"
                return "系统默认（透传）"
            }
        }
        return describeAction(ctx, normalizeActionId(raw))
    }

    /** 直接在 App 内测试执行某个动作 ID（供配置页“试运行”验证 Activity / App / 系统动作） */
    fun executeAction(ctx: Context, actionId: String): Boolean {
        if (actionId.startsWith("app:")) {
            return ShortcutActions.launch(ctx, actionId.removePrefix("app:"))
        }
        if (actionId.startsWith("activity:")) {
            val rest = actionId.removePrefix("activity:")
            val slash = rest.indexOf('/')
            if (slash > 0) {
                return ShortcutActions.launchActivity(ctx, rest.substring(0, slash), rest.substring(slash + 1))
            }
            return false
        }
        if (actionId.startsWith("cmd:")) {
            ShortcutActions.runRootAsync(actionId.removePrefix("cmd:"))
            return true
        }
        val action = ACTIONS[actionId] ?: return false
        return try {
            action.second(ctx)
            true
        } catch (_: Throwable) {
            false
        }
    }

    // ---------- 通用开关（App 侧同步落盘 + 广播） ----------

    fun isEngineEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_ENGINE_ENABLED, true)

    fun setEngineEnabled(ctx: Context, enabled: Boolean) {
        val sp = prefs(ctx)
        settingsPrefs(ctx).edit().putBoolean(KEY_ENGINE_ENABLED, enabled).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    fun isDelaySingleEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_DELAY_SINGLE, true)

    fun setDelaySingleEnabled(ctx: Context, enabled: Boolean) {
        val sp = prefs(ctx)
        settingsPrefs(ctx).edit().putBoolean(KEY_DELAY_SINGLE, enabled).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    fun tapWindowMsApp(ctx: Context): Long =
        settingsPrefs(ctx).getLong(KEY_TAP_WINDOW_MS, 300L).coerceIn(200L, 500L)

    fun setTapWindowMs(ctx: Context, ms: Long) {
        val sp = prefs(ctx)
        settingsPrefs(ctx).edit().putLong(KEY_TAP_WINDOW_MS, ms.coerceIn(200L, 500L)).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    fun getSidebarDismissKeyApp(ctx: Context): SidebarDismissKey =
        SidebarDismissKey.fromCode(settingsPrefs(ctx).getString(KEY_SIDEBAR_DISMISS_KEY, SidebarDismissKey.BOTTOM.code))

    fun setSidebarDismissKey(ctx: Context, key: SidebarDismissKey) {
        val sp = prefs(ctx)
        settingsPrefs(ctx).edit().putString(KEY_SIDEBAR_DISMISS_KEY, key.code).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    /** 手势唤出豌豆荚后的收回手势（"same" 表示复用同一个唤出手势，或指定任意 WristGesture.code） */
    fun getSidebarDismissWristApp(ctx: Context): String =
        settingsPrefs(ctx).getString(KEY_SIDEBAR_DISMISS_WRIST, "same")?.trim().orEmpty().ifEmpty { "same" }

    fun setSidebarDismissWrist(ctx: Context, code: String) {
        val sp = prefs(ctx)
        val clean = code.trim().ifEmpty { "same" }
        settingsPrefs(ctx).edit().putString(KEY_SIDEBAR_DISMISS_WRIST, clean).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    /** 使用豌豆荚时自动由本模块接管通用手势（单捏/双捏/握拳/双拳），不拉起三星系统无障碍通用手势 */
    fun isSidebarAutoUniversalGesturesApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_SIDEBAR_AUTO_UNIVERSAL_GESTURES, true)

    fun setSidebarAutoUniversalGestures(ctx: Context, enabled: Boolean) {
        val sp = prefs(ctx)
        settingsPrefs(ctx).edit().putBoolean(KEY_SIDEBAR_AUTO_UNIVERSAL_GESTURES, enabled).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    fun getGestureConflictPolicyApp(ctx: Context): GestureConflictPolicy =
        GestureConflictPolicy.fromCode(
            settingsPrefs(ctx).getString(KEY_GESTURE_CONFLICT_POLICY, GestureConflictPolicy.SYSTEM_FIRST.code)
        )

    fun setGestureConflictPolicy(ctx: Context, policy: GestureConflictPolicy) {
        val sp = prefs(ctx)
        settingsPrefs(ctx).edit().putString(KEY_GESTURE_CONFLICT_POLICY, policy.code).commit()
        sp.edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(sp)).commit()
        notifyHookSync(ctx)
    }

    /** 读取三星系统无障碍「通用手势」是否处于开启态 */
    fun isSystemUniversalGesturesActive(ctx: Context): Boolean = runCatching {
        android.provider.Settings.System.getInt(ctx.contentResolver, "is_universal_gesture_activated", 0) == 1
    }.getOrDefault(false)

    /** 精确计算指定「页面 + 手势」真正会发生冲突的系统场景列表（如息屏页绑定双指捏合返回空列表，绝不误报！） */
    fun detectConflictSpotsForSlot(ctx: Context, page: Page, wg: WristGesture): List<SystemConflictSpot> {
        if (page == Page.SCREEN_OFF) return emptyList()
        val ugsOn = isSystemUniversalGesturesActive(ctx)
        return SystemConflictSpot.values().filter { spot ->
            wg in spot.gestures && page in spot.pages && (!spot.requiresUgsActive || ugsOn)
        }
    }

    /** 汇总当前手表所有已绑定手腕手势实际命中的系统冲突点（去重并保持顺序，用于逐项管理页） */
    fun collectAllActiveConflictSpotsApp(ctx: Context): List<Pair<WristGesture, SystemConflictSpot>> {
        val seen = LinkedHashSet<String>()
        val result = ArrayList<Pair<WristGesture, SystemConflictSpot>>()
        for (page in Page.values()) {
            if (page == Page.SCREEN_OFF) continue
            for (wg in WristGesture.values()) {
                val bound = normalizeActionId(lookupWristRawApp(ctx, page, wg)) ?: continue
                if (bound.isBlank()) continue
                for (spot in detectConflictSpotsForSlot(ctx, page, wg)) {
                    val key = conflictRuleKey(wg, spot)
                    if (seen.add(key)) {
                        result.add(wg to spot)
                    }
                }
            }
        }
        return result
    }

    fun getConflictRulesJsonApp(ctx: Context): String =
        settingsPrefs(ctx).getString(KEY_GESTURE_CONFLICT_RULES, "{}").orEmpty().ifBlank { "{}" }

    fun getConflictRulesMapApp(ctx: Context): Map<String, String> =
        parseConflictRulesJson(getConflictRulesJsonApp(ctx))

    fun isConflictSpotCustomApp(ctx: Context, wg: WristGesture, spot: SystemConflictSpot): Boolean {
        val saved = getConflictRulesMapApp(ctx)[conflictRuleKey(wg, spot)]
        return when (saved) {
            "custom" -> true
            "system" -> false
            else -> spot.defaultCustom
        }
    }

    fun setConflictSpotChoiceApp(ctx: Context, wg: WristGesture, spot: SystemConflictSpot, useCustom: Boolean) {
        val next = parseConflictRulesJson(getConflictRulesJsonApp(ctx))
        next[conflictRuleKey(wg, spot)] = if (useCustom) "custom" else "system"
        setConflictRulesJsonApp(ctx, encodeConflictRulesJson(next))
    }

    fun setConflictRulesBatchApp(ctx: Context, updates: Map<String, String>) {
        if (updates.isEmpty()) return
        val next = parseConflictRulesJson(getConflictRulesJsonApp(ctx))
        for ((k, v) in updates) {
            val clean = v.trim().lowercase()
            if (clean == "system" || clean == "custom") next[k] = clean
        }
        setConflictRulesJsonApp(ctx, encodeConflictRulesJson(next))
    }

    fun setConflictRulesJsonApp(ctx: Context, jsonText: String) {
        val clean = encodeConflictRulesJson(parseConflictRulesJson(jsonText))
        settingsPrefs(ctx).edit().putString(KEY_GESTURE_CONFLICT_RULES, clean).commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    /** 检测指定手腕/掌覆手势与三星手表原生手势的实时冲突详情（保留兼容旧调用） */
    fun detectSystemGestureConflict(ctx: Context, wg: WristGesture, page: Page = Page.GLOBAL): String {
        val spots = detectConflictSpotsForSlot(ctx, page, wg)
        if (spots.isEmpty()) return "该页面与三星系统手势无冲突。"
        return "检测到 ${spots.size} 处冲突（${spots.joinToString("、") { it.label }}），请逐项决定交给系统还是执行自定义。"
    }

    fun isFeatureEnabledApp(ctx: Context, key: String, defaultValue: Boolean = true): Boolean =
        settingsPrefs(ctx).getBoolean(key, defaultValue)

    fun setFeatureEnabled(ctx: Context, key: String, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(key, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        if (key == KEY_HARMONY_LAUNCHER || key == KEY_HARMONY_ICON_PACK) {
            notifyLauncherSync(ctx)
        }
    }

    private fun nextLauncherTs(sp: SharedPreferences): Long {
        val prev = sp.getLong(KEY_LAUNCHER_UPDATED_AT, 0L)
        val now = System.currentTimeMillis()
        return if (now > prev) now else prev + 1L
    }

    fun launcherUpdatedAtApp(ctx: Context): Long =
        settingsPrefs(ctx).getLong(KEY_LAUNCHER_UPDATED_AT, 0L)

    fun getLauncherLayoutApp(ctx: Context): LauncherLayout =
        LauncherLayout.fromCode(settingsPrefs(ctx).getString(KEY_LAUNCHER_LAYOUT, LauncherLayout.HONEYCOMB.code))

    fun setLauncherLayout(ctx: Context, layout: LauncherLayout) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_LAUNCHER_LAYOUT, layout.code)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isLauncherBlurEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_LAUNCHER_BLUR, true)

    fun setLauncherBlurEnabled(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_LAUNCHER_BLUR, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isRadialBottomSwipeListApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_RADIAL_BOTTOM_SWIPE_LIST, true)

    fun setRadialBottomSwipeList(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_RADIAL_BOTTOM_SWIPE_LIST, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isLauncherRemoveUninstallApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_LAUNCHER_REMOVE_UNINSTALL, false)

    fun setLauncherRemoveUninstall(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_LAUNCHER_REMOVE_UNINSTALL, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isLauncherAutoCompactApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_LAUNCHER_AUTO_COMPACT, true)

    fun setLauncherAutoCompact(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_LAUNCHER_AUTO_COMPACT, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isLauncherShowLabelsApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_LAUNCHER_SHOW_LABELS, false)

    fun setLauncherShowLabels(ctx: Context, show: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_LAUNCHER_SHOW_LABELS, show)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun getLauncherBgColorApp(ctx: Context): Int =
        settingsPrefs(ctx).getInt(KEY_LAUNCHER_BG_COLOR, 0)

    fun setLauncherBgColor(ctx: Context, colorInt: Int) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putInt(KEY_LAUNCHER_BG_COLOR, colorInt)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isAutoAdaptIconsApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_AUTO_ADAPT_ICONS, true)

    fun setAutoAdaptIcons(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_AUTO_ADAPT_ICONS, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        dev.watchtweaks.launcher.OrbitIconPack.setAutoAdaptIcons(enabled)
        notifyLauncherSync(ctx)
    }

    fun isStreamLightAnimEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_STREAM_LIGHT_ANIM, true)

    fun setStreamLightAnimEnabled(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_STREAM_LIGHT_ANIM, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun getStreamLightPosYApp(ctx: Context): Float =
        settingsPrefs(ctx).getFloat(KEY_STREAM_LIGHT_POS_Y, 0.30f).coerceIn(0.15f, 0.85f)

    fun setStreamLightPosY(ctx: Context, posY: Float) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putFloat(KEY_STREAM_LIGHT_POS_Y, posY.coerceIn(0.15f, 0.85f))
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isStreamLightFollowKeyApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_STREAM_LIGHT_FOLLOW_KEY, true)

    fun setStreamLightFollowKey(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_STREAM_LIGHT_FOLLOW_KEY, enabled)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun isStreamLightAutoSpeedApp(ctx: Context): Boolean = false

    fun setStreamLightAutoSpeed(ctx: Context, enabled: Boolean) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_STREAM_LIGHT_AUTO_SPEED, false)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun getStreamLightDurationMsApp(ctx: Context): Int =
        settingsPrefs(ctx).getInt(KEY_STREAM_LIGHT_DURATION_MS, 1100).coerceIn(450, 2200)

    fun setStreamLightDurationMs(ctx: Context, durationMs: Int) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putBoolean(KEY_STREAM_LIGHT_AUTO_SPEED, false)
            .putInt(KEY_STREAM_LIGHT_DURATION_MS, durationMs.coerceIn(450, 2200))
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    val DEFAULT_3P_GESTURE_PKGS: Set<String> = linkedSetOf("com.cloudwrist.music")

    fun isThirdPartyGestureEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_GESTURE_3P_ENABLED, true)

    fun setThirdPartyGestureEnabled(ctx: Context, enabled: Boolean) {
        settingsPrefs(ctx).edit().putBoolean(KEY_GESTURE_3P_ENABLED, enabled).commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    fun getThirdPartyGesturePkgsJsonApp(ctx: Context): String {
        val raw = settingsPrefs(ctx).getString(KEY_GESTURE_3P_PKGS, null)
        if (!raw.isNullOrBlank()) return raw
        val arr = org.json.JSONArray()
        DEFAULT_3P_GESTURE_PKGS.forEach { arr.put(it) }
        return arr.toString()
    }

    fun getThirdPartyGesturePkgsApp(ctx: Context): Set<String> =
        parseTopAppsJson(getThirdPartyGesturePkgsJsonApp(ctx)).toSet()

    fun setThirdPartyGesturePkgsApp(ctx: Context, pkgs: Collection<String>) {
        val arr = org.json.JSONArray()
        val seen = LinkedHashSet<String>()
        for (p in pkgs) {
            val clean = p.trim()
            if (clean.isNotEmpty() && seen.add(clean)) arr.put(clean)
        }
        settingsPrefs(ctx).edit().putString(KEY_GESTURE_3P_PKGS, arr.toString()).commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    fun isCloudWristBezelVolumeEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_CLOUDWRIST_BEZEL_VOLUME, true)

    fun setCloudWristBezelVolumeEnabled(ctx: Context, enabled: Boolean) {
        settingsPrefs(ctx).edit().putBoolean(KEY_CLOUDWRIST_BEZEL_VOLUME, enabled).commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    fun isDisableSwipeBackEnabledApp(ctx: Context): Boolean =
        settingsPrefs(ctx).getBoolean(KEY_DISABLE_SWIPE_BACK, false)

    fun setDisableSwipeBackEnabled(ctx: Context, enabled: Boolean) {
        settingsPrefs(ctx).edit().putBoolean(KEY_DISABLE_SWIPE_BACK, enabled).commit()
        prefs(ctx).edit().putLong(KEY_UPDATED_AT, nextVersionTimestamp(prefs(ctx))).commit()
        notifyHookSync(ctx)
    }

    fun getCustomIconsJsonApp(ctx: Context): String =
        settingsPrefs(ctx).getString(KEY_CUSTOM_ICONS_JSON, "{}").orEmpty().ifBlank { "{}" }

    fun getCustomIconsMapApp(ctx: Context): Map<String, String> =
        parseCustomIconsJson(getCustomIconsJsonApp(ctx))

    fun setCustomIconApp(ctx: Context, packageName: String, iconSpec: String?) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val map = LinkedHashMap(getCustomIconsMapApp(ctx))
        val clean = iconSpec?.trim().orEmpty()
        if (clean.isEmpty()) {
            map.remove(pkg)
        } else {
            map[pkg] = clean
        }
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_CUSTOM_ICONS_JSON, obj.toString())
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun clearAllCustomIconsApp(ctx: Context) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_CUSTOM_ICONS_JSON, "{}")
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun getLauncherTopAppsJsonApp(ctx: Context): String =
        settingsPrefs(ctx).getString(KEY_LAUNCHER_TOP_APPS, "[]").orEmpty().ifBlank { "[]" }

    fun getLauncherTopAppsApp(ctx: Context): List<String> =
        parseTopAppsJson(getLauncherTopAppsJsonApp(ctx))

    fun setLauncherTopAppsApp(ctx: Context, packages: List<String>) {
        val arr = org.json.JSONArray()
        val seen = LinkedHashSet<String>()
        for (p in packages) {
            val clean = p.trim()
            if (clean.isNotEmpty() && seen.add(clean)) arr.put(clean)
        }
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_LAUNCHER_TOP_APPS, arr.toString())
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun pinLauncherTopApp(ctx: Context, packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        val current = getLauncherTopAppsApp(ctx).toMutableList()
        current.remove(pkg)
        current.add(0, pkg)
        setLauncherTopAppsApp(ctx, current)
    }

    fun parseCustomIconsJson(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k).trim()
                if (k.isNotBlank() && v.isNotEmpty()) out[k] = v
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    fun parseTopAppsJson(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty()) out.add(s)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun getActiveIconPackApp(ctx: Context): String {
        val sp = settingsPrefs(ctx)
        val raw = sp.getString(KEY_ACTIVE_ICON_PACK, null)?.trim()
        if (!raw.isNullOrEmpty()) return dev.watchtweaks.launcher.WatchThemeIcons.normalizePackId(raw)
        return if (sp.getBoolean(KEY_HARMONY_ICON_PACK, true)) {
            dev.watchtweaks.launcher.WatchThemeIcons.PACK_HYPEROS
        } else {
            dev.watchtweaks.launcher.WatchThemeIcons.PACK_NATIVE
        }
    }

    fun setActiveIconPack(ctx: Context, packId: String) {
        val clean = packId.trim().ifEmpty { dev.watchtweaks.launcher.WatchThemeIcons.PACK_ORBIT }
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_ACTIVE_ICON_PACK, clean)
            .putBoolean(KEY_HARMONY_ICON_PACK, clean != dev.watchtweaks.launcher.WatchThemeIcons.PACK_NATIVE)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun getCustomPacksJsonApp(ctx: Context): String =
        settingsPrefs(ctx).getString(KEY_CUSTOM_PACKS_JSON, "[]").orEmpty().ifBlank { "[]" }

    fun getCustomPacksApp(ctx: Context): List<CustomPackMeta> =
        parseCustomPacksJson(getCustomPacksJsonApp(ctx))

    fun registerCustomPackApp(ctx: Context, id: String, name: String, iconCount: Int, activate: Boolean = true) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return
        val list = getCustomPacksApp(ctx).filterNot { it.id == cleanId }.toMutableList()
        list.add(0, CustomPackMeta(cleanId, name.trim().ifEmpty { cleanId }, iconCount, System.currentTimeMillis()))
        val arr = org.json.JSONArray()
        for (m in list.take(24)) {
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("name", m.name)
                put("iconCount", m.iconCount)
                put("updatedAt", m.updatedAt)
            })
        }
        val sp = settingsPrefs(ctx)
        val ed = sp.edit()
            .putString(KEY_CUSTOM_PACKS_JSON, arr.toString())
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
        if (activate) {
            ed.putString(KEY_ACTIVE_ICON_PACK, dev.watchtweaks.launcher.WatchThemeIcons.PACK_CUSTOM_PREFIX + cleanId)
            ed.putBoolean(KEY_HARMONY_ICON_PACK, true)
        }
        ed.commit()
        notifyLauncherSync(ctx)
    }

    fun removeCustomPackApp(ctx: Context, packId: String) {
        val list = getCustomPacksApp(ctx).filterNot { it.id == packId }
        val arr = org.json.JSONArray()
        for (m in list) {
            arr.put(JSONObject().apply {
                put("id", m.id)
                put("name", m.name)
                put("iconCount", m.iconCount)
                put("updatedAt", m.updatedAt)
            })
        }
        val sp = settingsPrefs(ctx)
        val ed = sp.edit()
            .putString(KEY_CUSTOM_PACKS_JSON, arr.toString())
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
        if (getActiveIconPackApp(ctx) == dev.watchtweaks.launcher.WatchThemeIcons.PACK_CUSTOM_PREFIX + packId) {
            ed.putString(KEY_ACTIVE_ICON_PACK, dev.watchtweaks.launcher.WatchThemeIcons.PACK_ORBIT)
        }
        ed.commit()
        notifyLauncherSync(ctx)
    }

    fun getRotaryHapticApp(ctx: Context): RotaryHaptic =
        RotaryHaptic.fromCode(settingsPrefs(ctx).getString(KEY_ROTARY_HAPTIC, RotaryHaptic.SYSTEM.code))

    fun setRotaryHaptic(ctx: Context, mode: RotaryHaptic) {
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_ROTARY_HAPTIC, mode.code)
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun getLauncherHiddenAppsJsonApp(ctx: Context): String =
        settingsPrefs(ctx).getString(KEY_LAUNCHER_HIDDEN_APPS, "[]").orEmpty().ifBlank { "[]" }

    fun getLauncherHiddenAppsApp(ctx: Context): Set<String> =
        parseTopAppsJson(getLauncherHiddenAppsJsonApp(ctx)).toSet()

    fun setLauncherHiddenAppsApp(ctx: Context, hiddenPkgs: Collection<String>) {
        val arr = org.json.JSONArray()
        val seen = LinkedHashSet<String>()
        for (p in hiddenPkgs) {
            val clean = p.trim()
            if (clean.isNotEmpty() && clean != MODULE_PKG && seen.add(clean)) arr.put(clean)
        }
        val sp = settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_LAUNCHER_HIDDEN_APPS, arr.toString())
            .putLong(KEY_LAUNCHER_UPDATED_AT, nextLauncherTs(sp))
            .commit()
        notifyLauncherSync(ctx)
    }

    fun parseCustomPacksJson(raw: String?): List<CustomPackMeta> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val out = ArrayList<CustomPackMeta>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isNotEmpty()) {
                    out.add(
                        CustomPackMeta(
                            id = id,
                            name = o.optString("name", id).ifBlank { id },
                            iconCount = o.optInt("iconCount", 0),
                            updatedAt = o.optLong("updatedAt", 0L)
                        )
                    )
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun notifyLauncherSync(ctx: Context) {
        val harmony = isFeatureEnabledApp(ctx, KEY_HARMONY_LAUNCHER, true)
        val activePack = getActiveIconPackApp(ctx)
        val orbit = activePack != dev.watchtweaks.launcher.WatchThemeIcons.PACK_NATIVE
        val layout = getLauncherLayoutApp(ctx).code
        val showLabels = isLauncherShowLabelsApp(ctx)
        val bgColor = getLauncherBgColorApp(ctx)
        val autoAdapt = isAutoAdaptIconsApp(ctx)
        val streamLight = isStreamLightAnimEnabledApp(ctx)
        val streamLightPosY = getStreamLightPosYApp(ctx)
        val streamLightFollowKey = isStreamLightFollowKeyApp(ctx)
        val streamLightAutoSpeed = isStreamLightAutoSpeedApp(ctx)
        val streamLightDurMs = getStreamLightDurationMsApp(ctx)
        val customIcons = getCustomIconsJsonApp(ctx)
        val topApps = getLauncherTopAppsJsonApp(ctx)
        val hiddenApps = getLauncherHiddenAppsJsonApp(ctx)
        val customPacks = getCustomPacksJsonApp(ctx)
        val rotaryHaptic = getRotaryHapticApp(ctx).code
        val blurEnabled = isLauncherBlurEnabledApp(ctx)
        val radialBottomSwipe = isRadialBottomSwipeListApp(ctx)
        val removeUninstall = isLauncherRemoveUninstallApp(ctx)
        val autoCompact = isLauncherAutoCompactApp(ctx)
        val ts = launcherUpdatedAtApp(ctx).coerceAtLeast(System.currentTimeMillis())
        for (targetPkg in listOf("com.samsung.android.wearable.sysui", "android", null)) {
            try {
                val intent = Intent(ACTION_LAUNCHER_SYNC).apply {
                    if (targetPkg != null) setPackage(targetPkg)
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(EXTRA_HARMONY_LAUNCHER, harmony)
                    putExtra(EXTRA_HARMONY_ICON_PACK, orbit)
                    putExtra(EXTRA_ACTIVE_ICON_PACK, activePack)
                    putExtra(EXTRA_CUSTOM_PACKS_JSON, customPacks)
                    putExtra(EXTRA_LAUNCHER_LAYOUT, layout)
                    putExtra(EXTRA_LAUNCHER_BLUR, blurEnabled)
                    putExtra(EXTRA_RADIAL_BOTTOM_SWIPE_LIST, radialBottomSwipe)
                    putExtra(EXTRA_LAUNCHER_REMOVE_UNINSTALL, removeUninstall)
                    putExtra(EXTRA_LAUNCHER_AUTO_COMPACT, autoCompact)
                    putExtra(EXTRA_LAUNCHER_SHOW_LABELS, showLabels)
                    putExtra(EXTRA_LAUNCHER_BG_COLOR, bgColor)
                    putExtra(EXTRA_AUTO_ADAPT_ICONS, autoAdapt)
                    putExtra(EXTRA_STREAM_LIGHT_ANIM, streamLight)
                    putExtra(EXTRA_STREAM_LIGHT_POS_Y, streamLightPosY)
                    putExtra(EXTRA_STREAM_LIGHT_FOLLOW_KEY, streamLightFollowKey)
                    putExtra(EXTRA_STREAM_LIGHT_AUTO_SPEED, streamLightAutoSpeed)
                    putExtra(EXTRA_STREAM_LIGHT_DURATION_MS, streamLightDurMs)
                    putExtra(EXTRA_CUSTOM_ICONS_JSON, customIcons)
                    putExtra(EXTRA_LAUNCHER_TOP_APPS, topApps)
                    putExtra(EXTRA_LAUNCHER_HIDDEN_APPS, hiddenApps)
                    putExtra(EXTRA_ROTARY_HAPTIC, rotaryHaptic)
                    putExtra(EXTRA_LAUNCHER_UPDATED_AT, ts)
                }
                ctx.sendBroadcast(intent)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------- JSON 序列化 & 广播热同步 ----------

    fun exportToJson(ctx: Context): String {
        val obj = JSONObject()
        for (page in Page.values()) {
            for (key in Key.values()) {
                for (gesture in Gesture.values()) {
                    val slot = id(page, key, gesture)
                    val raw = lookupRawApp(ctx, page, key, gesture)
                    if (raw != null) {
                        obj.put(slot, raw)
                    }
                }
            }
            for (wg in WristGesture.values()) {
                val slot = wristId(page, wg)
                val raw = lookupWristRawApp(ctx, page, wg)
                if (raw != null) {
                    obj.put(slot, raw)
                }
            }
        }
        return obj.toString()
    }

    fun notifyHookSync(ctx: Context) {
        val json = exportToJson(ctx)
        val ts = updatedAtApp(ctx).coerceAtLeast(System.currentTimeMillis())
        val engine = isEngineEnabledApp(ctx)
        val delay = isDelaySingleEnabledApp(ctx)
        val window = tapWindowMsApp(ctx)
        val dismissKey = getSidebarDismissKeyApp(ctx).code
        val dismissWrist = getSidebarDismissWristApp(ctx)
        val autoUgs = isSidebarAutoUniversalGesturesApp(ctx)
        val bpGestureMap = getBeanPodGestureMapJsonApp(ctx)
        val conflictPolicy = getGestureConflictPolicyApp(ctx).code
        val conflictRules = getConflictRulesJsonApp(ctx)
        val g3pEnabled = isThirdPartyGestureEnabledApp(ctx)
        val g3pPkgs = getThirdPartyGesturePkgsJsonApp(ctx)
        val bezelVol = isCloudWristBezelVolumeEnabledApp(ctx)
        val disableSwipeBack = isDisableSwipeBackEnabledApp(ctx)

        fun buildIntent(targetPkg: String?): Intent = Intent(ACTION_KEYMAP_SYNC).apply {
            if (targetPkg != null) setPackage(targetPkg)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(EXTRA_KEYMAP_JSON, json)
            putExtra(EXTRA_UPDATED_AT, ts)
            putExtra(EXTRA_ENGINE_ENABLED, engine)
            putExtra(EXTRA_DELAY_SINGLE, delay)
            putExtra(EXTRA_TAP_WINDOW_MS, window)
            putExtra(EXTRA_SIDEBAR_DISMISS_KEY, dismissKey)
            putExtra(EXTRA_SIDEBAR_DISMISS_WRIST, dismissWrist)
            putExtra(EXTRA_SIDEBAR_AUTO_UNIVERSAL_GESTURES, autoUgs)
            putExtra(EXTRA_BEANPOD_GESTURE_MAP, bpGestureMap)
            putExtra(EXTRA_GESTURE_CONFLICT_POLICY, conflictPolicy)
            putExtra(EXTRA_GESTURE_CONFLICT_RULES, conflictRules)
            putExtra(EXTRA_GESTURE_3P_ENABLED, g3pEnabled)
            putExtra(EXTRA_GESTURE_3P_PKGS, g3pPkgs)
            putExtra(EXTRA_CLOUDWRIST_BEZEL_VOLUME, bezelVol)
            putExtra(EXTRA_DISABLE_SWIPE_BACK, disableSwipeBack)
        }

        try {
            ctx.sendBroadcast(buildIntent("android"))
        } catch (_: Throwable) {
        }
        try {
            ctx.sendBroadcast(buildIntent(null))
        } catch (_: Throwable) {
        }
    }

    // ---------- Hook 进程侧读取（实时时间戳合并，绝不滞后） ----------

    private val hookBindingsCache = ConcurrentHashMap<String, String>()
    @Volatile private var liveSyncUpdatedAt = -1L
    @Volatile private var hookEngineEnabled = true
    @Volatile private var hookDelaySingle = true
    @Volatile private var hookTapWindowMs = 300L
    @Volatile private var hookSidebarDismissKey: SidebarDismissKey = SidebarDismissKey.BOTTOM
    @Volatile private var hookSidebarDismissWrist: String = "same"
    @Volatile private var hookSidebarAutoUniversalGestures: Boolean = true
    @Volatile private var hookBeanPodGestureMap: Map<WristGesture, BeanPodGestureAction> = UNIVERSAL_GESTURE_TEMPLATE
    @Volatile private var hookGestureConflictPolicy: GestureConflictPolicy = GestureConflictPolicy.SYSTEM_FIRST
    @Volatile private var hookConflictRulesMap: Map<String, String> = emptyMap()
    @Volatile private var hookThirdPartyGestureEnabled: Boolean = true
    @Volatile private var hookThirdPartyGesturePkgs: Set<String> = DEFAULT_3P_GESTURE_PKGS
    @Volatile private var hookCloudWristBezelVolume: Boolean = true
    @Volatile private var hookDisableSwipeBack: Boolean = false

    @Volatile private var xKeymapPrefs: XSharedPreferences? = null
    @Volatile private var xSettingsPrefs: XSharedPreferences? = null

    private val providerSyncRunning = AtomicBoolean(false)
    @Volatile private var lastProviderPullAt = 0L
    private val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WatchTweaks-Sync").apply { isDaemon = true }
    }

    fun applySyncBroadcast(intent: Intent) {
        val ts = intent.getLongExtra(EXTRA_UPDATED_AT, System.currentTimeMillis())
        val jsonText = intent.getStringExtra(EXTRA_KEYMAP_JSON)
        applySnapshot(
            updatedAt = ts,
            jsonText = jsonText,
            engineEnabled = if (intent.hasExtra(EXTRA_ENGINE_ENABLED)) intent.getBooleanExtra(EXTRA_ENGINE_ENABLED, true) else null,
            delaySingle = if (intent.hasExtra(EXTRA_DELAY_SINGLE)) intent.getBooleanExtra(EXTRA_DELAY_SINGLE, true) else null,
            tapWindowMs = if (intent.hasExtra(EXTRA_TAP_WINDOW_MS)) intent.getLongExtra(EXTRA_TAP_WINDOW_MS, 300L) else null,
            sidebarDismissKey = intent.getStringExtra(EXTRA_SIDEBAR_DISMISS_KEY),
            sidebarDismissWrist = intent.getStringExtra(EXTRA_SIDEBAR_DISMISS_WRIST),
            sidebarAutoUgs = if (intent.hasExtra(EXTRA_SIDEBAR_AUTO_UNIVERSAL_GESTURES)) {
                intent.getBooleanExtra(EXTRA_SIDEBAR_AUTO_UNIVERSAL_GESTURES, true)
            } else null,
            beanPodGestureJson = intent.getStringExtra(EXTRA_BEANPOD_GESTURE_MAP),
            conflictPolicyCode = intent.getStringExtra(EXTRA_GESTURE_CONFLICT_POLICY),
            conflictRulesJson = intent.getStringExtra(EXTRA_GESTURE_CONFLICT_RULES),
            g3pEnabled = if (intent.hasExtra(EXTRA_GESTURE_3P_ENABLED)) intent.getBooleanExtra(EXTRA_GESTURE_3P_ENABLED, true) else null,
            g3pPkgsJson = intent.getStringExtra(EXTRA_GESTURE_3P_PKGS),
            cloudWristBezelVol = if (intent.hasExtra(EXTRA_CLOUDWRIST_BEZEL_VOLUME)) intent.getBooleanExtra(EXTRA_CLOUDWRIST_BEZEL_VOLUME, true) else null,
            disableSwipeBack = if (intent.hasExtra(EXTRA_DISABLE_SWIPE_BACK)) intent.getBooleanExtra(EXTRA_DISABLE_SWIPE_BACK, false) else null,
            source = "broadcast"
        )
    }

    /** 后台异步从 WatchTweaksConfigProvider 拉取一次最新配置，避免在 InputDispatcher 线程阻塞 */
    fun requestAsyncProviderPull(systemCtx: Context?, force: Boolean = false) {
        val ctx = systemCtx ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastProviderPullAt < 1500L) return
        if (!providerSyncRunning.compareAndSet(false, true)) return
        lastProviderPullAt = now
        bgExecutor.execute {
            try {
                val bundle: Bundle? = ctx.contentResolver.call(
                    WatchTweaksConfigProvider.CONTENT_URI,
                    WatchTweaksConfigProvider.METHOD_GET_CONFIG,
                    null,
                    null
                )
                if (bundle != null) {
                    applySnapshot(
                        updatedAt = bundle.getLong(EXTRA_UPDATED_AT, System.currentTimeMillis()),
                        jsonText = bundle.getString(EXTRA_KEYMAP_JSON),
                        engineEnabled = bundle.getBoolean(EXTRA_ENGINE_ENABLED, true),
                        delaySingle = bundle.getBoolean(EXTRA_DELAY_SINGLE, true),
                        tapWindowMs = bundle.getLong(EXTRA_TAP_WINDOW_MS, 300L),
                        sidebarDismissKey = bundle.getString(EXTRA_SIDEBAR_DISMISS_KEY),
                        sidebarDismissWrist = bundle.getString(EXTRA_SIDEBAR_DISMISS_WRIST),
                        sidebarAutoUgs = bundle.getBoolean(EXTRA_SIDEBAR_AUTO_UNIVERSAL_GESTURES, true),
                        beanPodGestureJson = bundle.getString(EXTRA_BEANPOD_GESTURE_MAP),
                        conflictPolicyCode = bundle.getString(EXTRA_GESTURE_CONFLICT_POLICY),
                        conflictRulesJson = bundle.getString(EXTRA_GESTURE_CONFLICT_RULES),
                        g3pEnabled = if (bundle.containsKey(EXTRA_GESTURE_3P_ENABLED)) bundle.getBoolean(EXTRA_GESTURE_3P_ENABLED, true) else null,
                        g3pPkgsJson = bundle.getString(EXTRA_GESTURE_3P_PKGS),
                        cloudWristBezelVol = if (bundle.containsKey(EXTRA_CLOUDWRIST_BEZEL_VOLUME)) bundle.getBoolean(EXTRA_CLOUDWRIST_BEZEL_VOLUME, true) else null,
                        disableSwipeBack = if (bundle.containsKey(EXTRA_DISABLE_SWIPE_BACK)) bundle.getBoolean(EXTRA_DISABLE_SWIPE_BACK, false) else null,
                        source = "provider"
                    )
                }
            } catch (_: Throwable) {
            } finally {
                providerSyncRunning.set(false)
            }
        }
    }

    private fun applySnapshot(
        updatedAt: Long,
        jsonText: String?,
        engineEnabled: Boolean?,
        delaySingle: Boolean?,
        tapWindowMs: Long?,
        sidebarDismissKey: String? = null,
        sidebarDismissWrist: String? = null,
        sidebarAutoUgs: Boolean? = null,
        beanPodGestureJson: String? = null,
        conflictPolicyCode: String? = null,
        conflictRulesJson: String? = null,
        g3pEnabled: Boolean? = null,
        g3pPkgsJson: String? = null,
        cloudWristBezelVol: Boolean? = null,
        disableSwipeBack: Boolean? = null,
        source: String
    ) {
        if (updatedAt < liveSyncUpdatedAt) return
        if (engineEnabled != null) hookEngineEnabled = engineEnabled
        if (delaySingle != null) hookDelaySingle = delaySingle
        if (tapWindowMs != null) hookTapWindowMs = tapWindowMs.coerceIn(200L, 500L)
        if (!sidebarDismissKey.isNullOrBlank()) {
            hookSidebarDismissKey = SidebarDismissKey.fromCode(sidebarDismissKey)
        }
        if (!sidebarDismissWrist.isNullOrBlank()) {
            hookSidebarDismissWrist = sidebarDismissWrist.trim()
        }
        if (sidebarAutoUgs != null) {
            hookSidebarAutoUniversalGestures = sidebarAutoUgs
        }
        if (!beanPodGestureJson.isNullOrBlank()) {
            hookBeanPodGestureMap = parseBeanPodGestureMap(beanPodGestureJson)
        }
        if (!conflictPolicyCode.isNullOrBlank()) {
            hookGestureConflictPolicy = GestureConflictPolicy.fromCode(conflictPolicyCode)
        }
        if (conflictRulesJson != null) {
            hookConflictRulesMap = parseConflictRulesJson(conflictRulesJson)
        }
        if (g3pEnabled != null) hookThirdPartyGestureEnabled = g3pEnabled
        if (g3pPkgsJson != null) {
            hookThirdPartyGesturePkgs = parseTopAppsJson(g3pPkgsJson).toSet()
        }
        if (cloudWristBezelVol != null) hookCloudWristBezelVolume = cloudWristBezelVol
        if (disableSwipeBack != null) hookDisableSwipeBack = disableSwipeBack
        if (jsonText != null) {
            try {
                val obj = JSONObject(jsonText)
                val next = HashMap<String, String>()
                val it = obj.keys()
                while (it.hasNext()) {
                    val k = it.next()
                    next[k] = obj.optString(k, UNBOUND)
                }
                hookBindingsCache.clear()
                hookBindingsCache.putAll(next)
                liveSyncUpdatedAt = updatedAt
                XposedBridge.log("WatchTweaks keymap loaded ($source, ts=$updatedAt, entries=${next.size})")
            } catch (_: Throwable) {
            }
        }
    }

    /** 每次读取检查文件变化并热重载；若上次构造时文件尚不可读则自动重建 XSharedPreferences */
    private fun readXKeymap(): XSharedPreferences? = try {
        var cached = xKeymapPrefs
        if (cached == null || !cached.file.canRead()) {
            cached = XSharedPreferences(MODULE_PKG, PREFS)
            xKeymapPrefs = cached
        }
        if (cached.file.canRead()) {
            if (cached.hasFileChanged()) cached.reload()
            cached
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }

    private fun readXSettings(): XSharedPreferences? = try {
        var cached = xSettingsPrefs
        if (cached == null || !cached.file.canRead()) {
            cached = XSharedPreferences(MODULE_PKG, SETTINGS_PREFS)
            xSettingsPrefs = cached
        }
        if (cached.file.canRead()) {
            if (cached.hasFileChanged()) cached.reload()
            cached
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }

    /** 若 XSharedPreferences 磁盘版本比内存广播更新，则立即以磁盘为准 */
    private fun syncDiskIfNewer(systemCtx: Context?) {
        val xp = readXKeymap()
        if (xp != null) {
            val diskTs = xp.getLong(KEY_UPDATED_AT, 0L)
            if (diskTs > liveSyncUpdatedAt) {
                val xs = readXSettings()
                val next = HashMap<String, String>()
                for ((k, v) in xp.all) {
                    if (v is String && isValidSlotKey(k)) {
                        next[k] = v
                    }
                }
                if (xs != null) {
                    hookEngineEnabled = xs.getBoolean(KEY_ENGINE_ENABLED, true)
                    hookDelaySingle = xs.getBoolean(KEY_DELAY_SINGLE, true)
                    hookTapWindowMs = xs.getLong(KEY_TAP_WINDOW_MS, 300L).coerceIn(200L, 500L)
                    hookSidebarDismissKey = SidebarDismissKey.fromCode(
                        xs.getString(KEY_SIDEBAR_DISMISS_KEY, SidebarDismissKey.BOTTOM.code)
                    )
                    hookSidebarDismissWrist = xs.getString(KEY_SIDEBAR_DISMISS_WRIST, "same")
                        ?.trim().orEmpty().ifEmpty { "same" }
                    hookSidebarAutoUniversalGestures = xs.getBoolean(KEY_SIDEBAR_AUTO_UNIVERSAL_GESTURES, true)
                    hookBeanPodGestureMap = parseBeanPodGestureMap(xs.getString(KEY_BEANPOD_GESTURE_MAP, null))
                    hookGestureConflictPolicy = GestureConflictPolicy.fromCode(
                        xs.getString(KEY_GESTURE_CONFLICT_POLICY, GestureConflictPolicy.SYSTEM_FIRST.code)
                    )
                    hookConflictRulesMap = parseConflictRulesJson(xs.getString(KEY_GESTURE_CONFLICT_RULES, null))
                    hookThirdPartyGestureEnabled = xs.getBoolean(KEY_GESTURE_3P_ENABLED, true)
                    val g3pRaw = xs.getString(KEY_GESTURE_3P_PKGS, null)
                    hookThirdPartyGesturePkgs = if (g3pRaw != null) parseTopAppsJson(g3pRaw).toSet() else DEFAULT_3P_GESTURE_PKGS
                    hookCloudWristBezelVolume = xs.getBoolean(KEY_CLOUDWRIST_BEZEL_VOLUME, true)
                }
                hookBindingsCache.clear()
                hookBindingsCache.putAll(next)
                liveSyncUpdatedAt = diskTs
                XposedBridge.log("WatchTweaks keymap refreshed from XPrefs (ts=$diskTs, entries=${next.size})")
            }
        } else if (liveSyncUpdatedAt < 0L) {
            // 冷启动且 XPrefs 不可读时，异步拉一次 ConfigProvider
            requestAsyncProviderPull(systemCtx, force = false)
        }
    }

    fun isEngineEnabledHook(systemCtx: Context? = null): Boolean {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookEngineEnabled
        return readXSettings()?.getBoolean(KEY_ENGINE_ENABLED, true) ?: true
    }

    fun isDelaySingleEnabledHook(systemCtx: Context? = null): Boolean {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookDelaySingle
        return readXSettings()?.getBoolean(KEY_DELAY_SINGLE, true) ?: true
    }

    fun tapWindowMsHook(systemCtx: Context? = null): Long {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookTapWindowMs
        return (readXSettings()?.getLong(KEY_TAP_WINDOW_MS, 300L) ?: 300L).coerceIn(200L, 500L)
    }

    fun sidebarDismissKeyHook(systemCtx: Context? = null): SidebarDismissKey {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookSidebarDismissKey
        return SidebarDismissKey.fromCode(
            readXSettings()?.getString(KEY_SIDEBAR_DISMISS_KEY, SidebarDismissKey.BOTTOM.code)
        )
    }

    fun sidebarDismissWristHook(systemCtx: Context? = null): String {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookSidebarDismissWrist
        return readXSettings()?.getString(KEY_SIDEBAR_DISMISS_WRIST, "same")?.trim().orEmpty().ifEmpty { "same" }
    }

    fun isSidebarAutoUniversalGesturesHook(systemCtx: Context? = null): Boolean {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookSidebarAutoUniversalGestures
        return readXSettings()?.getBoolean(KEY_SIDEBAR_AUTO_UNIVERSAL_GESTURES, true) ?: true
    }

    fun getBeanPodGestureActionHook(systemCtx: Context? = null, gesture: WristGesture): BeanPodGestureAction {
        syncDiskIfNewer(systemCtx)
        val map = if (liveSyncUpdatedAt >= 0L) hookBeanPodGestureMap
        else parseBeanPodGestureMap(readXSettings()?.getString(KEY_BEANPOD_GESTURE_MAP, null))
        return map[gesture] ?: UNIVERSAL_GESTURE_TEMPLATE[gesture] ?: BeanPodGestureAction.NONE
    }

    fun getGestureConflictPolicyHook(systemCtx: Context? = null): GestureConflictPolicy {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookGestureConflictPolicy
        return GestureConflictPolicy.fromCode(
            readXSettings()?.getString(KEY_GESTURE_CONFLICT_POLICY, GestureConflictPolicy.SYSTEM_FIRST.code)
        )
    }

    /** Hook 侧按具体冲突点查询用户决定（优先读取该冲突点的逐项决定，未配置时回退默认安全策略） */
    fun isConflictSpotCustomHook(systemCtx: Context?, wg: WristGesture, spot: SystemConflictSpot): Boolean {
        syncDiskIfNewer(systemCtx)
        val rules = if (liveSyncUpdatedAt >= 0L) hookConflictRulesMap
        else parseConflictRulesJson(readXSettings()?.getString(KEY_GESTURE_CONFLICT_RULES, null))
        val explicit = rules[conflictRuleKey(wg, spot)]
        return when (explicit) {
            "custom" -> true
            "system" -> false
            else -> spot.defaultCustom
        }
    }

    /** Hook 侧汇总亮屏态所需监听的 SemGesture 掩码（不含 SCREEN_OFF 专属手势，也不含 PALM_COVER=223） */
    fun screenOnSemGestureMaskForHook(systemCtx: Context? = null, sidebarOpen: Boolean = false): Int {
        syncDiskIfNewer(systemCtx)
        if (!isEngineEnabledHook(systemCtx)) return 0
        var mask = 0
        for (page in Page.values()) {
            if (page == Page.SCREEN_OFF) continue
            for (wg in WristGesture.values()) {
                if (wg == WristGesture.PALM_COVER) continue
                val raw = hookBindingsCache[wristId(page, wg)]
                if (normalizeActionId(raw) != null) {
                    mask = mask or wg.sensorMask
                }
            }
        }
        if (sidebarOpen) {
            val dismissWg = WristGesture.fromName(sidebarDismissWristHook(systemCtx))
            if (dismissWg != null && dismissWg != WristGesture.PALM_COVER) {
                mask = mask or dismissWg.sensorMask
            }
            if (isSidebarAutoUniversalGesturesHook(systemCtx)) {
                for (wg in WristGesture.values()) {
                    if (wg == WristGesture.PALM_COVER) continue
                    if (getBeanPodGestureActionHook(systemCtx, wg) != BeanPodGestureAction.NONE) {
                        mask = mask or wg.sensorMask
                    }
                }
            }
        }
        if (isThirdPartyGestureEnabledHook(systemCtx) && getThirdPartyGesturePkgsHook(systemCtx).isNotEmpty()) {
            mask = mask or WristGesture.DOUBLE_PINCH.sensorMask or WristGesture.SHAKE.sensorMask
        }
        return mask
    }

    /** Hook 侧汇总息屏态（SCREEN_OFF 专属页 + 任意手势亮屏）所需监听的 SemGesture 掩码 */
    fun screenOffSemGestureMaskForHook(systemCtx: Context? = null): Int {
        syncDiskIfNewer(systemCtx)
        if (!isEngineEnabledHook(systemCtx)) return 0
        var mask = 0
        for (wg in WristGesture.values()) {
            if (wg == WristGesture.PALM_COVER) continue
            val offAct = normalizeActionId(hookBindingsCache[wristId(Page.SCREEN_OFF, wg)])
            if (offAct != null) {
                mask = mask or wg.sensorMask
                continue
            }
            val globalAct = normalizeActionId(hookBindingsCache[wristId(Page.GLOBAL, wg)])
            if (globalAct == "wake_screen" || globalAct == "screen_toggle") {
                mask = mask or wg.sensorMask
            }
        }
        return mask
    }

    fun isFeatureEnabledHook(key: String, defaultValue: Boolean = true): Boolean =
        readXSettings()?.getBoolean(key, defaultValue) ?: defaultValue

    fun getLauncherLayoutHook(): LauncherLayout =
        LauncherLayout.fromCode(readXSettings()?.getString(KEY_LAUNCHER_LAYOUT, LauncherLayout.HONEYCOMB.code))

    fun isLauncherBlurEnabledHook(): Boolean =
        readXSettings()?.getBoolean(KEY_LAUNCHER_BLUR, true) ?: true

    fun isRadialBottomSwipeListHook(): Boolean =
        readXSettings()?.getBoolean(KEY_RADIAL_BOTTOM_SWIPE_LIST, true) ?: true

    fun isLauncherRemoveUninstallHook(): Boolean =
        readXSettings()?.getBoolean(KEY_LAUNCHER_REMOVE_UNINSTALL, false) ?: false

    fun isLauncherAutoCompactHook(): Boolean =
        readXSettings()?.getBoolean(KEY_LAUNCHER_AUTO_COMPACT, true) ?: true

    fun isLauncherShowLabelsHook(): Boolean =
        readXSettings()?.getBoolean(KEY_LAUNCHER_SHOW_LABELS, false) ?: false

    fun getLauncherBgColorHook(): Int =
        readXSettings()?.getInt(KEY_LAUNCHER_BG_COLOR, 0) ?: 0

    fun isAutoAdaptIconsHook(): Boolean =
        readXSettings()?.getBoolean(KEY_AUTO_ADAPT_ICONS, true) ?: true

    fun isStreamLightAnimEnabledHook(): Boolean =
        readXSettings()?.getBoolean(KEY_STREAM_LIGHT_ANIM, true) ?: true

    fun getStreamLightPosYHook(): Float =
        (readXSettings()?.getFloat(KEY_STREAM_LIGHT_POS_Y, 0.30f) ?: 0.30f).coerceIn(0.15f, 0.85f)

    fun isStreamLightFollowKeyHook(): Boolean =
        readXSettings()?.getBoolean(KEY_STREAM_LIGHT_FOLLOW_KEY, true) ?: true

    fun isStreamLightAutoSpeedHook(): Boolean = false

    fun getStreamLightDurationMsHook(): Int =
        (readXSettings()?.getInt(KEY_STREAM_LIGHT_DURATION_MS, 1100) ?: 1100).coerceIn(450, 2200)

    fun isThirdPartyGestureEnabledHook(systemCtx: Context? = null): Boolean {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookThirdPartyGestureEnabled
        return readXSettings()?.getBoolean(KEY_GESTURE_3P_ENABLED, true) ?: true
    }

    fun getThirdPartyGesturePkgsHook(systemCtx: Context? = null): Set<String> {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookThirdPartyGesturePkgs
        val raw = readXSettings()?.getString(KEY_GESTURE_3P_PKGS, null)
        return if (raw != null) parseTopAppsJson(raw).toSet() else DEFAULT_3P_GESTURE_PKGS
    }

    fun isCloudWristBezelVolumeEnabledHook(): Boolean =
        readXSettings()?.getBoolean(KEY_CLOUDWRIST_BEZEL_VOLUME, true) ?: true

    fun isDisableSwipeBackHook(systemCtx: Context? = null): Boolean {
        syncDiskIfNewer(systemCtx)
        if (liveSyncUpdatedAt >= 0L) return hookDisableSwipeBack
        return readXSettings()?.getBoolean(KEY_DISABLE_SWIPE_BACK, false) ?: false
    }

    fun hasScreenOffWakeGestureHook(systemCtx: Context? = null): Boolean {
        syncDiskIfNewer(systemCtx)
        if (!isEngineEnabledHook(systemCtx)) return false
        for (wg in WristGesture.values()) {
            // 息屏页绑定的任意手腕手势均需息屏保持监听
            if (normalizeActionId(hookBindingsCache[wristId(Page.SCREEN_OFF, wg)]) != null) return true
        }
        for (page in Page.values()) {
            for (wg in WristGesture.values()) {
                val act = normalizeActionId(hookBindingsCache[wristId(page, wg)])
                if (act == "wake_screen" || act == "screen_toggle") return true
            }
        }
        return false
    }

    /** 运行时临时更新 Hook 侧冲突策略缓存（供 system_server 收到冲突弹窗「总是系统/总是自定义」即时生效） */
    fun updateHookConflictPolicyLive(policy: GestureConflictPolicy) {
        hookGestureConflictPolicy = policy
    }

    fun getCustomIconsJsonHook(): String =
        readXSettings()?.getString(KEY_CUSTOM_ICONS_JSON, "{}").orEmpty().ifBlank { "{}" }

    fun getLauncherTopAppsJsonHook(): String =
        readXSettings()?.getString(KEY_LAUNCHER_TOP_APPS, "[]").orEmpty().ifBlank { "[]" }

    fun getLauncherUpdatedAtHook(): Long =
        readXSettings()?.getLong(KEY_LAUNCHER_UPDATED_AT, 0L) ?: 0L

    fun getActiveIconPackHook(): String {
        val xs = readXSettings() ?: return dev.watchtweaks.launcher.WatchThemeIcons.PACK_HYPEROS
        val raw = xs.getString(KEY_ACTIVE_ICON_PACK, null)?.trim()
        if (!raw.isNullOrEmpty()) return dev.watchtweaks.launcher.WatchThemeIcons.normalizePackId(raw)
        return if (xs.getBoolean(KEY_HARMONY_ICON_PACK, true)) {
            dev.watchtweaks.launcher.WatchThemeIcons.PACK_HYPEROS
        } else {
            dev.watchtweaks.launcher.WatchThemeIcons.PACK_NATIVE
        }
    }

    fun getLauncherHiddenAppsJsonHook(): String =
        readXSettings()?.getString(KEY_LAUNCHER_HIDDEN_APPS, "[]").orEmpty().ifBlank { "[]" }

    fun getRotaryHapticHook(): RotaryHaptic =
        RotaryHaptic.fromCode(readXSettings()?.getString(KEY_ROTARY_HAPTIC, RotaryHaptic.SYSTEM.code))

    /** Hook 侧查询按键动作：先查当前页显式配置，允许继承全局的页面自动继承 GLOBAL（SCREEN_OFF 独立绝不继承 GLOBAL） */
    fun lookupForHook(page: Page, key: Key, gesture: Gesture, systemCtx: Context? = null): String? {
        syncDiskIfNewer(systemCtx)
        if (!isEngineEnabledHook(systemCtx)) return null

        val directSlot = id(page, key, gesture)
        val globalSlot = id(Page.GLOBAL, key, gesture)

        if (liveSyncUpdatedAt >= 0L) {
            val direct = hookBindingsCache[directSlot]
            if (direct != null) return normalizeActionId(direct)
            if (page.inheritsGlobal) {
                val globalVal = hookBindingsCache[globalSlot]
                if (globalVal != null) return normalizeActionId(globalVal)
            }
            return null
        }

        // 尚未收到任何广播或 XPrefs（首次开机未打开过 App）：走默认映射（息屏不继承全局）
        val fallback = DEFAULT_BINDINGS[directSlot]
            ?: if (page.inheritsGlobal) DEFAULT_BINDINGS[globalSlot] else null
        return normalizeActionId(fallback)
    }

    /** 当前页该按键所需的最大多击次数（1 / 2 / 3） */
    fun maxMultiTapForHook(page: Page, key: Key, systemCtx: Context? = null): Int {
        if (!isEngineEnabledHook(systemCtx)) return 1
        if (lookupForHook(page, key, Gesture.TRIPLE, systemCtx) != null) return 3
        if (lookupForHook(page, key, Gesture.DOUBLE, systemCtx) != null) return 2
        return 1
    }

    /** Hook 侧查询手腕/掌覆手势动作（允许继承的页面自动继承 GLOBAL，SCREEN_OFF 独立不继承 GLOBAL） */
    fun lookupWristForHook(page: Page, gesture: WristGesture, systemCtx: Context? = null): String? {
        syncDiskIfNewer(systemCtx)
        if (!isEngineEnabledHook(systemCtx)) return null

        val directSlot = wristId(page, gesture)
        val globalSlot = wristId(Page.GLOBAL, gesture)

        if (liveSyncUpdatedAt >= 0L) {
            val direct = hookBindingsCache[directSlot]
            if (direct != null) return normalizeActionId(direct)
            if (page.inheritsGlobal) {
                val globalVal = hookBindingsCache[globalSlot]
                if (globalVal != null) return normalizeActionId(globalVal)
            }
            return null
        }
        return null
    }

    /** Hook 侧汇总所有已配置的 SemGesture 硬件传感器掩码（不含 PALM_COVER=223） */
    fun activeSemGestureMaskForHook(systemCtx: Context? = null): Int {
        syncDiskIfNewer(systemCtx)
        if (!isEngineEnabledHook(systemCtx)) return 0
        var mask = 0
        for (page in Page.values()) {
            for (wg in WristGesture.values()) {
                if (wg == WristGesture.PALM_COVER) continue
                val raw = hookBindingsCache[wristId(page, wg)]
                if (normalizeActionId(raw) != null) {
                    mask = mask or wg.sensorMask
                }
            }
        }
        // 同时并入手势收回豆荚 + 豆荚通用手势控制模板所需的所有硬件手势传感器掩码
        val dismissWg = WristGesture.fromName(sidebarDismissWristHook(systemCtx))
        if (dismissWg != null && dismissWg != WristGesture.PALM_COVER) {
            mask = mask or dismissWg.sensorMask
        }
        if (isSidebarAutoUniversalGesturesHook(systemCtx)) {
            for (wg in WristGesture.values()) {
                if (wg == WristGesture.PALM_COVER) continue
                if (getBeanPodGestureActionHook(systemCtx, wg) != BeanPodGestureAction.NONE) {
                    mask = mask or wg.sensorMask
                }
            }
        }
        if (isThirdPartyGestureEnabledHook(systemCtx) && getThirdPartyGesturePkgsHook(systemCtx).isNotEmpty()) {
            mask = mask or WristGesture.DOUBLE_PINCH.sensorMask or WristGesture.SHAKE.sensorMask
        }
        return mask
    }

    /** 从手机伴侣端全量导入按键与手腕手势 JSON（含清空未列出槽位并立即热同步） */
    fun importBindingsFromPhoneJson(ctx: Context, jsonText: String) {
        ensureDefaultsSeeded(ctx)
        val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return
        val sp = prefs(ctx)
        val ts = nextVersionTimestamp(sp)
        val ed = sp.edit().clear()
        val it = obj.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (isValidSlotKey(k)) {
                ed.putString(k, obj.optString(k, UNBOUND))
            }
        }
        ed.putBoolean(KEY_DEFAULTS_SEEDED, true)
        ed.putLong(KEY_UPDATED_AT, ts)
        ed.commit()
        notifyHookSync(ctx)
    }

    private fun normalizeActionId(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == UNBOUND) return null
        return trimmed
    }

    private fun isValidSlotKey(slot: String): Boolean {
        val parts = slot.split('|')
        if (parts.size != 3) return false
        if (parts[0] == "W") {
            return Page.values().any { it.name == parts[1] } &&
                WristGesture.values().any { it.name == parts[2] }
        }
        return Page.values().any { it.name == parts[0] } &&
            Key.values().any { it.name == parts[1] } &&
            Gesture.values().any { it.name == parts[2] }
    }
}
