package dev.watchtweaks

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import dev.watchtweaks.launcher.OrbitIconPack
import dev.watchtweaks.launcher.WatchThemeIcons
import java.io.File
import java.io.FileNotFoundException

/**
 * 跨进程配置与自定义图标包同步桥（`content://dev.watchtweaks.config`）。
 *
 * 1. `call("get_config" / "get_launcher_config" / "update_launcher_pref")`：毫秒级跨进程读写按键映射与桌面设置；
 * 2. `openFile("content://dev.watchtweaks.config/import/<packId>", "w")`：供 WatchBetter 接收手机蓝牙下发的
 *    ZIP 图标包后直接以流式写入，彻底绕开 1MB Binder 上限；
 * 3. `openFile("content://dev.watchtweaks.config/pack/<packId>", "r")`：供 `sysui` 进程安全只读手机导入的 ZIP 图标包；
 * 4. `call("apply_imported_pack")`：校验注册并激活刚写入的手机自定义图标包，立即热广播到手表桌面生效！
 */
class WatchTweaksConfigProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("no context")
        val segments = uri.pathSegments
        if (segments.size != 2) throw FileNotFoundException("invalid uri: $uri")
        val action = segments[0]
        val packId = sanitizePackId(segments[1])
        if (packId.isEmpty()) throw FileNotFoundException("invalid packId")

        val dir = customPacksDir(ctx)
        val file = File(dir, "$packId.zip")
        return when (action) {
            "import" -> {
                if (!mode.contains("w")) throw SecurityException("import requires write mode")
                if (!dir.exists()) dir.mkdirs()
                ParcelFileDescriptor.open(
                    file,
                    ParcelFileDescriptor.MODE_CREATE or
                        ParcelFileDescriptor.MODE_TRUNCATE or
                        ParcelFileDescriptor.MODE_WRITE_ONLY
                )
            }
            "pack" -> {
                if (!file.exists()) throw FileNotFoundException("pack not found: $packId")
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> throw FileNotFoundException("unknown action: $action")
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        return when (method) {
            METHOD_GET_CONFIG -> {
                KeyMap.ensureDefaultsSeeded(ctx)
                Bundle().apply {
                    putString(KeyMap.EXTRA_KEYMAP_JSON, KeyMap.exportToJson(ctx))
                    putLong(KeyMap.EXTRA_UPDATED_AT, KeyMap.updatedAtApp(ctx))
                    putBoolean(KeyMap.EXTRA_ENGINE_ENABLED, KeyMap.isEngineEnabledApp(ctx))
                    putBoolean(KeyMap.EXTRA_DELAY_SINGLE, KeyMap.isDelaySingleEnabledApp(ctx))
                    putLong(KeyMap.EXTRA_TAP_WINDOW_MS, KeyMap.tapWindowMsApp(ctx))
                    putString(KeyMap.EXTRA_SIDEBAR_DISMISS_KEY, KeyMap.getSidebarDismissKeyApp(ctx).code)
                    putString(KeyMap.EXTRA_SIDEBAR_DISMISS_WRIST, KeyMap.getSidebarDismissWristApp(ctx))
                    putBoolean(
                        KeyMap.EXTRA_SIDEBAR_AUTO_UNIVERSAL_GESTURES,
                        KeyMap.isSidebarAutoUniversalGesturesApp(ctx)
                    )
                    putString(KeyMap.EXTRA_BEANPOD_GESTURE_MAP, KeyMap.getBeanPodGestureMapJsonApp(ctx))
                    putString(KeyMap.EXTRA_GESTURE_CONFLICT_POLICY, KeyMap.getGestureConflictPolicyApp(ctx).code)
                    putString(KeyMap.EXTRA_GESTURE_CONFLICT_RULES, KeyMap.getConflictRulesJsonApp(ctx))
                    putBoolean(KeyMap.EXTRA_GESTURE_3P_ENABLED, KeyMap.isThirdPartyGestureEnabledApp(ctx))
                    putString(KeyMap.EXTRA_GESTURE_3P_PKGS, KeyMap.getThirdPartyGesturePkgsJsonApp(ctx))
                    putBoolean(KeyMap.EXTRA_CLOUDWRIST_BEZEL_VOLUME, KeyMap.isCloudWristBezelVolumeEnabledApp(ctx))
                    putBoolean(KeyMap.EXTRA_DISABLE_SWIPE_BACK, KeyMap.isDisableSwipeBackEnabledApp(ctx))
                }
            }

            METHOD_GET_LAUNCHER_CONFIG -> buildLauncherBundle(ctx)

            METHOD_UPDATE_LAUNCHER_PREF -> {
                if (extras != null) {
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_LAYOUT)) {
                        KeyMap.setLauncherLayout(
                            ctx,
                            KeyMap.LauncherLayout.fromCode(extras.getString(KeyMap.EXTRA_LAUNCHER_LAYOUT))
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_BLUR)) {
                        KeyMap.setLauncherBlurEnabled(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_LAUNCHER_BLUR, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_RADIAL_BOTTOM_SWIPE_LIST)) {
                        KeyMap.setRadialBottomSwipeList(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_RADIAL_BOTTOM_SWIPE_LIST, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_REMOVE_UNINSTALL)) {
                        KeyMap.setLauncherRemoveUninstall(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_LAUNCHER_REMOVE_UNINSTALL, false)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_AUTO_COMPACT)) {
                        KeyMap.setLauncherAutoCompact(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_LAUNCHER_AUTO_COMPACT, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_SHOW_LABELS)) {
                        KeyMap.setLauncherShowLabels(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_LAUNCHER_SHOW_LABELS, false)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_BG_COLOR)) {
                        KeyMap.setLauncherBgColor(
                            ctx,
                            extras.getInt(KeyMap.EXTRA_LAUNCHER_BG_COLOR, 0)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_AUTO_ADAPT_ICONS)) {
                        KeyMap.setAutoAdaptIcons(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_AUTO_ADAPT_ICONS, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_STREAM_LIGHT_ANIM)) {
                        KeyMap.setStreamLightAnimEnabled(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_STREAM_LIGHT_ANIM, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_STREAM_LIGHT_POS_Y)) {
                        KeyMap.setStreamLightPosY(
                            ctx,
                            extras.getFloat(KeyMap.EXTRA_STREAM_LIGHT_POS_Y, 0.30f)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY)) {
                        KeyMap.setStreamLightFollowKey(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_STREAM_LIGHT_AUTO_SPEED)) {
                        KeyMap.setStreamLightAutoSpeed(
                            ctx,
                            extras.getBoolean(KeyMap.EXTRA_STREAM_LIGHT_AUTO_SPEED, true)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS)) {
                        KeyMap.setStreamLightDurationMs(
                            ctx,
                            extras.getInt(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS, 380)
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_ACTIVE_ICON_PACK)) {
                        val p = extras.getString(KeyMap.EXTRA_ACTIVE_ICON_PACK)
                        if (!p.isNullOrBlank()) KeyMap.setActiveIconPack(ctx, p)
                    } else if (extras.containsKey(KeyMap.EXTRA_HARMONY_ICON_PACK)) {
                        val on = extras.getBoolean(KeyMap.EXTRA_HARMONY_ICON_PACK, true)
                        KeyMap.setActiveIconPack(
                            ctx,
                            if (on) WatchThemeIcons.PACK_ORBIT else WatchThemeIcons.PACK_NATIVE
                        )
                    }
                    if (extras.containsKey(KeyMap.EXTRA_ROTARY_HAPTIC)) {
                        KeyMap.setRotaryHaptic(
                            ctx,
                            KeyMap.RotaryHaptic.fromCode(extras.getString(KeyMap.EXTRA_ROTARY_HAPTIC))
                        )
                    }
                    val pinPkg = extras.getString("pin_top_pkg")
                    if (!pinPkg.isNullOrBlank()) {
                        KeyMap.pinLauncherTopApp(ctx, pinPkg)
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_TOP_APPS)) {
                        val list = KeyMap.parseTopAppsJson(extras.getString(KeyMap.EXTRA_LAUNCHER_TOP_APPS))
                        KeyMap.setLauncherTopAppsApp(ctx, list)
                    }
                    if (extras.containsKey(KeyMap.EXTRA_LAUNCHER_HIDDEN_APPS)) {
                        val list = KeyMap.parseTopAppsJson(extras.getString(KeyMap.EXTRA_LAUNCHER_HIDDEN_APPS))
                        KeyMap.setLauncherHiddenAppsApp(ctx, list)
                    }
                    val hidePkg = extras.getString("hide_app_pkg")
                    if (!hidePkg.isNullOrBlank()) {
                        val cur = KeyMap.getLauncherHiddenAppsApp(ctx).toMutableSet()
                        cur.add(hidePkg)
                        KeyMap.setLauncherHiddenAppsApp(ctx, cur)
                    }
                    val unhidePkg = extras.getString("unhide_app_pkg")
                    if (!unhidePkg.isNullOrBlank()) {
                        val cur = KeyMap.getLauncherHiddenAppsApp(ctx).toMutableSet()
                        if (cur.remove(unhidePkg)) {
                            KeyMap.setLauncherHiddenAppsApp(ctx, cur)
                        }
                    }
                }
                buildLauncherBundle(ctx)
            }

            METHOD_APPLY_IMPORTED_PACK -> {
                val packId = sanitizePackId(extras?.getString("pack_id") ?: arg.orEmpty())
                val packName = extras?.getString("pack_name")?.trim().orEmpty().ifEmpty { packId }
                val activate = extras?.getBoolean("activate", true) ?: true
                val file = File(customPacksDir(ctx), "$packId.zip")
                if (packId.isEmpty() || !file.exists() || file.length() <= 22L) {
                    return Bundle().apply {
                        putBoolean("ok", false)
                        putString("message", "图标包文件不存在或损坏")
                    }
                }
                runCatching {
                    customPacksDir(ctx).setReadable(true, false)
                    customPacksDir(ctx).setExecutable(true, false)
                    file.setReadable(true, false)
                }
                val iconCount = OrbitIconPack.inspectZipIconCount(file)
                if (iconCount <= 0) {
                    runCatching { file.delete() }
                    return Bundle().apply {
                        putBoolean("ok", false)
                        putString("message", "压缩包中未找到有效 PNG/WebP 图标")
                    }
                }
                KeyMap.registerCustomPackApp(ctx, packId, packName, iconCount, activate = activate)
                OrbitIconPack.invalidateCustomPackCache(packId)
                Bundle().apply {
                    putBoolean("ok", true)
                    putString("pack_id", packId)
                    putString("pack_name", packName)
                    putInt("icon_count", iconCount)
                    putString("message", "已安装「$packName」（$iconCount 枚图标）并生效")
                }
            }

            else -> null
        }
    }

    private fun buildLauncherBundle(ctx: Context): Bundle = Bundle().apply {
        putBoolean(KeyMap.EXTRA_HARMONY_LAUNCHER, KeyMap.isFeatureEnabledApp(ctx, KeyMap.KEY_HARMONY_LAUNCHER, true))
        val activePack = KeyMap.getActiveIconPackApp(ctx)
        putBoolean(KeyMap.EXTRA_HARMONY_ICON_PACK, activePack != WatchThemeIcons.PACK_NATIVE)
        putString(KeyMap.EXTRA_ACTIVE_ICON_PACK, activePack)
        putString(KeyMap.EXTRA_CUSTOM_PACKS_JSON, KeyMap.getCustomPacksJsonApp(ctx))
        putString(KeyMap.EXTRA_LAUNCHER_LAYOUT, KeyMap.getLauncherLayoutApp(ctx).code)
        putBoolean(KeyMap.EXTRA_LAUNCHER_BLUR, KeyMap.isLauncherBlurEnabledApp(ctx))
        putBoolean(KeyMap.EXTRA_RADIAL_BOTTOM_SWIPE_LIST, KeyMap.isRadialBottomSwipeListApp(ctx))
        putBoolean(KeyMap.EXTRA_LAUNCHER_REMOVE_UNINSTALL, KeyMap.isLauncherRemoveUninstallApp(ctx))
        putBoolean(KeyMap.EXTRA_LAUNCHER_AUTO_COMPACT, KeyMap.isLauncherAutoCompactApp(ctx))
        putBoolean(KeyMap.EXTRA_LAUNCHER_SHOW_LABELS, KeyMap.isLauncherShowLabelsApp(ctx))
        putInt(KeyMap.EXTRA_LAUNCHER_BG_COLOR, KeyMap.getLauncherBgColorApp(ctx))
        putBoolean(KeyMap.EXTRA_AUTO_ADAPT_ICONS, KeyMap.isAutoAdaptIconsApp(ctx))
        putBoolean(KeyMap.EXTRA_STREAM_LIGHT_ANIM, KeyMap.isStreamLightAnimEnabledApp(ctx))
        putFloat(KeyMap.EXTRA_STREAM_LIGHT_POS_Y, KeyMap.getStreamLightPosYApp(ctx))
        putBoolean(KeyMap.EXTRA_STREAM_LIGHT_FOLLOW_KEY, KeyMap.isStreamLightFollowKeyApp(ctx))
        putBoolean(KeyMap.EXTRA_STREAM_LIGHT_AUTO_SPEED, KeyMap.isStreamLightAutoSpeedApp(ctx))
        putInt(KeyMap.EXTRA_STREAM_LIGHT_DURATION_MS, KeyMap.getStreamLightDurationMsApp(ctx))
        putString(KeyMap.EXTRA_CUSTOM_ICONS_JSON, KeyMap.getCustomIconsJsonApp(ctx))
        putString(KeyMap.EXTRA_LAUNCHER_TOP_APPS, KeyMap.getLauncherTopAppsJsonApp(ctx))
        putString(KeyMap.EXTRA_LAUNCHER_HIDDEN_APPS, KeyMap.getLauncherHiddenAppsJsonApp(ctx))
        putString(KeyMap.EXTRA_ROTARY_HAPTIC, KeyMap.getRotaryHapticApp(ctx).code)
        putLong(KeyMap.EXTRA_LAUNCHER_UPDATED_AT, KeyMap.launcherUpdatedAtApp(ctx))
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "dev.watchtweaks.config"
        val CONTENT_URI: Uri = Uri.parse("content://$AUTHORITY")
        const val METHOD_GET_CONFIG = "get_config"
        const val METHOD_GET_LAUNCHER_CONFIG = "get_launcher_config"
        const val METHOD_UPDATE_LAUNCHER_PREF = "update_launcher_pref"
        const val METHOD_APPLY_IMPORTED_PACK = "apply_imported_pack"

        fun customPacksDir(ctx: Context): File = File(ctx.filesDir, "custom_packs")

        fun sanitizePackId(raw: String): String =
            raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_").take(48).trim('_')

        fun importPackUri(packId: String): Uri =
            Uri.parse("content://$AUTHORITY/import/${sanitizePackId(packId)}")

        fun readPackUri(packId: String): Uri =
            Uri.parse("content://$AUTHORITY/pack/${sanitizePackId(packId)}")
    }
}
