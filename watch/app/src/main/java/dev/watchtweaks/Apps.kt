package dev.watchtweaks

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class AppEntry(
    val label: String,
    val packageName: String
)

data class ActivityEntry(
    val packageName: String,
    val className: String,
    val shortName: String,
    val label: String,
    val exported: Boolean,
    val enabled: Boolean
)

/**
 * 应用列表、Activity 嗅探与常用固定管理工具。
 */
object Apps {

    private val iconCache = ConcurrentHashMap<String, ImageBitmap>()

    /** 结构化返回所有桌面可启动应用（按本地语言排序、按包名去重） */
    fun launchableEntries(ctx: Context, includeSelf: Boolean = false): List<AppEntry> {
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Throwable) {
            emptyList()
        }
        val seen = LinkedHashMap<String, AppEntry>()
        for (ri in resolveInfos) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if ((!includeSelf && pkg == ctx.packageName) || seen.containsKey(pkg)) continue
            val label = try {
                ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            } catch (_: Throwable) {
                pkg
            }
            seen[pkg] = AppEntry(label = label, packageName = pkg)
        }
        val collator = Collator.getInstance(Locale.CHINA)
        return seen.values.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    /** 返回本机所有包含至少 1 个 Activity 的已安装包（包含无桌面图标的系统隐藏应用） */
    fun allPackagesWithActivities(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val pkgs = try {
            pm.getInstalledPackages(PackageManager.GET_ACTIVITIES)
        } catch (_: Throwable) {
            emptyList()
        }
        val out = ArrayList<AppEntry>()
        for (pi in pkgs) {
            val pkg = pi.packageName ?: continue
            if (pkg == ctx.packageName) continue
            val acts = pi.activities
            if (acts == null || acts.isEmpty()) continue
            val label = try {
                pi.applicationInfo?.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
            } catch (_: Throwable) {
                pkg
            }
            out.add(AppEntry(label = label, packageName = pkg))
        }
        val collator = Collator.getInstance(Locale.CHINA)
        return out.sortedWith { a, b -> collator.compare(a.label, b.label) }
    }

    /** 嗅探指定软件内声明的全部 Activity（含公开活动与需 Root 拉起的内部/隐藏活动） */
    fun listAllActivities(ctx: Context, pkg: String): List<ActivityEntry> {
        val pm = ctx.packageManager
        val appLabel = labelForPackage(ctx, pkg)
        val pkgInfo = try {
            pm.getPackageInfo(
                pkg,
                PackageManager.GET_ACTIVITIES or PackageManager.MATCH_DISABLED_COMPONENTS
            )
        } catch (_: Throwable) {
            try {
                pm.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            } catch (_: Throwable) {
                null
            }
        } ?: return emptyList()

        val activities = pkgInfo.activities ?: return emptyList()
        val seen = LinkedHashSet<String>()
        val result = ArrayList<ActivityEntry>(activities.size)
        for (ai in activities) {
            val fullCls = ai.name ?: continue
            if (!seen.add(fullCls)) continue
            val shortName = if (fullCls.startsWith("$pkg.")) {
                fullCls.removePrefix(pkg)
            } else {
                fullCls.substringAfterLast('.')
            }
            val simpleName = fullCls.substringAfterLast('.').substringAfterLast('$')
            val rawLabel = try {
                ai.loadLabel(pm)?.toString()?.trim().orEmpty()
            } catch (_: Throwable) {
                ""
            }
            val displayLabel = when {
                rawLabel.isNotEmpty() && rawLabel != appLabel && rawLabel != pkg -> rawLabel
                else -> simpleName
            }
            result.add(
                ActivityEntry(
                    packageName = pkg,
                    className = fullCls,
                    shortName = shortName,
                    label = displayLabel,
                    exported = ai.exported,
                    enabled = ai.enabled
                )
            )
        }
        return result.sortedWith(
            compareByDescending<ActivityEntry> { it.exported }
                .thenBy { it.label.lowercase(Locale.US) }
                .thenBy { it.shortName.lowercase(Locale.US) }
        )
    }

    /** 兼容旧签名：返回 (显示名, 包名) */
    fun launchable(ctx: Context): List<Pair<String, String>> =
        launchableEntries(ctx).map { it.label to it.packageName }

    fun labelForPackage(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        val ai = pm.getApplicationInfo(pkg, 0)
        pm.getApplicationLabel(ai)?.toString()?.trim().orEmpty().ifEmpty { pkg }
    } catch (_: Throwable) {
        pkg
    }

    fun isInstalled(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getLaunchIntentForPackage(pkg) != null
    } catch (_: Throwable) {
        false
    }

    fun peekCachedIcon(pkg: String): ImageBitmap? = iconCache[pkg]

    /** 加载并缓存应用图标为 Compose ImageBitmap，用于 Wear Material 3 按钮前缀图标 */
    fun loadIconBitmap(ctx: Context, pkg: String, sizePx: Int = 56): ImageBitmap? {
        iconCache[pkg]?.let { return it }
        return try {
            val drawable = ctx.packageManager.getApplicationIcon(pkg)
            val bmp = drawable.toBitmap(width = sizePx, height = sizePx)
            val img = bmp.asImageBitmap()
            if (iconCache.size > 120) iconCache.clear()
            iconCache[pkg] = img
            img
        } catch (_: Throwable) {
            null
        }
    }

    // ---------- 常用应用与活动（Pin）持久化（兼容旧包名 + 新增 act:pkg/cls|label 活动格式） ----------

    data class PinnedItem(
        val raw: String,
        val packageName: String,
        val activityClassName: String?,
        val label: String
    ) {
        val isActivity: Boolean get() = !activityClassName.isNullOrBlank()
    }

    const val PIN_ACTIVITY_PREFIX = "act:"

    fun makePinnedActivityEntry(pkg: String, className: String, label: String): String {
        val safeLabel = label.replace(",", " ").replace("|", " ").trim().ifEmpty {
            className.substringAfterLast('.')
        }
        return "$PIN_ACTIVITY_PREFIX$pkg/$className|$safeLabel"
    }

    fun parsePinnedEntry(ctx: Context, raw: String): PinnedItem? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith(PIN_ACTIVITY_PREFIX)) {
            val body = trimmed.removePrefix(PIN_ACTIVITY_PREFIX)
            val pipeIdx = body.indexOf('|')
            val compPart = if (pipeIdx >= 0) body.substring(0, pipeIdx) else body
            val customLabel = if (pipeIdx >= 0) body.substring(pipeIdx + 1).trim() else ""
            val slashIdx = compPart.indexOf('/')
            if (slashIdx <= 0 || slashIdx >= compPart.lastIndex) return null
            val pkg = compPart.substring(0, slashIdx).trim()
            val cls = compPart.substring(slashIdx + 1).trim()
            if (pkg.isEmpty() || cls.isEmpty()) return null
            val display = customLabel.ifEmpty { cls.substringAfterLast('.') }
            return PinnedItem(trimmed, pkg, cls, display)
        }
        return PinnedItem(trimmed, trimmed, null, labelForPackage(ctx, trimmed))
    }

    fun getPinnedItems(ctx: Context): List<PinnedItem> =
        getPinnedPackages(ctx).mapNotNull { parsePinnedEntry(ctx, it) }

    fun getPinnedPackages(ctx: Context): List<String> {
        val sp = KeyMap.settingsPrefs(ctx)
        val ordered = sp.getString(KEY_PINNED_ORDER, null)
        if (!ordered.isNullOrBlank()) {
            return ordered.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        }
        return sp.getStringSet(KeyMap.KEY_PINNED, emptySet())
            ?.filter { it.isNotBlank() }
            ?.sorted()
            ?: emptyList()
    }

    fun setPinned(ctx: Context, entry: String, pinned: Boolean) {
        val clean = entry.trim()
        if (clean.isEmpty()) return
        val current = getPinnedPackages(ctx).toMutableList()
        if (pinned) {
            if (clean !in current) current.add(clean)
        } else {
            current.remove(clean)
        }
        val sp = KeyMap.settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_PINNED_ORDER, current.joinToString(","))
            .putStringSet(KeyMap.KEY_PINNED, current.toSet())
            .apply()
    }

    fun setPinnedPackages(ctx: Context, pkgs: List<String>) {
        val clean = pkgs.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val sp = KeyMap.settingsPrefs(ctx)
        sp.edit()
            .putString(KEY_PINNED_ORDER, clean.joinToString(","))
            .putStringSet(KeyMap.KEY_PINNED, clean.toSet())
            .commit()
    }

    private const val KEY_PINNED_ORDER = "pinned_apps_order"
}
