package dev.watchtweaks.phone

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class InstalledIconPackInfo(
    val packageName: String,
    val label: String
)

data class BuiltZipPack(
    val packId: String,
    val packName: String,
    val iconCount: Int,
    val zipBytes: ByteArray
)

/**
 * 手机端图标包解析与优化打包引擎：
 * 1. 自动扫描手机上已安装的任意安卓第三方图标包 APK（Nova / ADW / Apex / Lawnchair 规范）；
 * 2. 解析 `assets/appfilter.xml` 与 `res/xml/appfilter.xml`，提取并转换为 `160×160` 轻量 PNG；
 * 3. 同时支持用户通过文件选择器直选 `.zip` 图标包或 `.apk` 文件打包成标准 `WatchTweaks` 格式推送给手表。
 */
object IconPackExtractor {

    private const val ICON_SIZE = 160
    private const val MAX_ICONS = 160

    fun scanInstalledIconPacks(ctx: Context): List<InstalledIconPackInfo> {
        val pm = ctx.packageManager
        val actions = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme"
        )
        val seen = LinkedHashMap<String, InstalledIconPackInfo>()
        for (act in actions) {
            val ris = runCatching { pm.queryIntentActivities(Intent(act), 0) }.getOrDefault(emptyList())
            for (ri in ris) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == ctx.packageName || seen.containsKey(pkg)) continue
                val label = runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                seen[pkg] = InstalledIconPackInfo(pkg, label)
            }
        }
        return seen.values.sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    /** 直接从手机已安装的第三方图标包 APK 解析并打包为手表端 ZIP */
    fun extractInstalledPackToZip(ctx: Context, pack: InstalledIconPackInfo): BuiltZipPack? {
        val res = runCatching { ctx.packageManager.getResourcesForApplication(pack.packageName) }.getOrNull()
            ?: return null

        val pkgToDrawable = LinkedHashMap<String, String>()
        val drawableNames = LinkedHashSet<String>()

        // 1) 尝试解析 assets/appfilter.xml
        runCatching {
            res.assets.open("appfilter.xml").use { parseAppFilterXml(it, pkgToDrawable, drawableNames) }
        }
        // 2) 兜底解析 res/xml/appfilter.xml
        if (drawableNames.isEmpty()) {
            val xmlId = res.getIdentifier("appfilter", "xml", pack.packageName)
            if (xmlId != 0) {
                runCatching {
                    parseXmlPull(res.getXml(xmlId), pkgToDrawable, drawableNames)
                }
            }
        }

        if (drawableNames.isEmpty()) return null

        val baos = ByteArrayOutputStream(512 * 1024)
        val iconsJson = JSONArray()
        val mappingsJson = JSONObject()
        val exportedNames = HashSet<String>()
        var count = 0

        ZipOutputStream(baos).use { zos ->
            // 优先导出手表常见高频应用图标，再补齐其余图标至 MAX_ICONS
            val prioritized = prioritizeWatchDrawables(drawableNames, pkgToDrawable)
            for (dName in prioritized) {
                if (count >= MAX_ICONS) break
                val resId = res.getIdentifier(dName, "drawable", pack.packageName)
                if (resId == 0) continue
                val d = runCatching { res.getDrawable(resId, null) }.getOrNull() ?: continue
                val png = renderDrawableToPng(d) ?: continue
                val safeId = sanitizeId(dName)
                if (safeId.isEmpty() || !exportedNames.add(safeId)) continue

                zos.putNextEntry(ZipEntry("icons/$safeId.png"))
                zos.write(png)
                zos.closeEntry()

                iconsJson.put(JSONObject().apply {
                    put("file", "icons/$safeId.png")
                    put("name", safeId)
                })
                count++
            }

            for ((pkg, dName) in pkgToDrawable) {
                val safeId = sanitizeId(dName)
                if (safeId in exportedNames) {
                    mappingsJson.put(pkg, "icons/$safeId.png")
                }
            }

            val manifest = JSONObject().apply {
                put("name", pack.label)
                put("source", pack.packageName)
                put("icons", iconsJson)
                put("mappings", mappingsJson)
            }
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifest.toString().toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        if (count == 0) return null
        val packId = sanitizeId(pack.packageName.substringAfterLast('.')).ifEmpty { "iconpack" }
        return BuiltZipPack(packId, pack.label, count, baos.toByteArray())
    }

    /** 将用户从手机存储选择的任意 .zip 图标包重新裁剪优化为轻量手表 ZIP */
    fun importZipFromUri(ctx: Context, uri: Uri, displayName: String): BuiltZipPack? {
        val rawStream = ctx.contentResolver.openInputStream(uri) ?: return null
        val baos = ByteArrayOutputStream(512 * 1024)
        var manifestBytes: ByteArray? = null
        var count = 0

        rawStream.use { input ->
            ZipInputStream(input.buffered()).use { zis ->
                ZipOutputStream(baos).use { zos ->
                    var entry = zis.nextEntry
                    val seen = HashSet<String>()
                    while (entry != null && count < MAX_ICONS) {
                        val name = entry.name
                        val lower = name.lowercase(Locale.ROOT)
                        if (!entry.isDirectory && !name.contains("..") && !lower.startsWith("__macosx/")) {
                            if (lower == "manifest.json" || lower.endsWith("/manifest.json")) {
                                manifestBytes = zis.readBytes()
                            } else if (lower.endsWith(".png") || lower.endsWith(".webp") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
                                val base = sanitizeId(name.substringAfterLast('/').substringBeforeLast('.'))
                                if (base.isNotEmpty() && seen.add(base)) {
                                    val rawBytes = zis.readBytes()
                                    val scaled = reencodeImageBytes(rawBytes)
                                    if (scaled != null) {
                                        zos.putNextEntry(ZipEntry("icons/$base.png"))
                                        zos.write(scaled)
                                        zos.closeEntry()
                                        count++
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                    if (manifestBytes != null) {
                        zos.putNextEntry(ZipEntry("manifest.json"))
                        zos.write(manifestBytes!!)
                        zos.closeEntry()
                    }
                }
            }
        }
        if (count == 0) return null
        val cleanName = displayName.substringBeforeLast('.').ifBlank { "自定义图标包" }
        val packId = sanitizeId(cleanName).ifEmpty { "zip_${System.currentTimeMillis() % 10000}" }
        return BuiltZipPack(packId, cleanName, count, baos.toByteArray())
    }

    private fun parseAppFilterXml(
        stream: InputStream,
        pkgToDrawable: MutableMap<String, String>,
        drawables: MutableSet<String>
    ) {
        val parser = XmlPullParserFactory.newInstance().newPullParser()
        parser.setInput(stream, "UTF-8")
        parseXmlPull(parser, pkgToDrawable, drawables)
    }

    private fun parseXmlPull(
        parser: XmlPullParser,
        pkgToDrawable: MutableMap<String, String>,
        drawables: MutableSet<String>
    ) {
        var ev = parser.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                val comp = parser.getAttributeValue(null, "component").orEmpty()
                val draw = parser.getAttributeValue(null, "drawable").orEmpty().trim()
                if (draw.isNotEmpty()) {
                    drawables.add(draw)
                    val start = comp.indexOf('{')
                    val slash = comp.indexOf('/', start.coerceAtLeast(0))
                    if (start >= 0 && slash > start + 1) {
                        val pkg = comp.substring(start + 1, slash).trim()
                        if (pkg.isNotEmpty()) pkgToDrawable.putIfAbsent(pkg, draw)
                    }
                }
            }
            ev = parser.next()
        }
    }

    private fun prioritizeWatchDrawables(
        allDrawables: Set<String>,
        pkgToDrawable: Map<String, String>
    ): List<String> {
        val priorityKeywords = listOf(
            "setting", "phone", "dialer", "contact", "message", "sms", "wechat", "weixin", "qq",
            "calendar", "clock", "alarm", "timer", "stopwatch", "weather", "compass", "flashlight",
            "calculator", "camera", "record", "music", "spotify", "netease", "map", "navigation",
            "wallet", "alipay", "pay", "health", "fitness", "heart", "sport", "sleep", "note",
            "reminder", "task", "gallery", "photo", "play", "store", "assistant", "find", "home", "file"
        )
        val high = LinkedHashSet<String>()
        for (d in allDrawables) {
            val l = d.lowercase(Locale.ROOT)
            if (priorityKeywords.any { l.contains(it) }) high.add(d)
        }
        // 同时优先保留映射到常见手表包的图标
        for ((pkg, d) in pkgToDrawable) {
            val lp = pkg.lowercase(Locale.ROOT)
            if (lp.contains("samsung") || lp.contains("google") || lp.contains("xiaomi") || lp.contains("tencent") || lp.contains("alipay")) {
                high.add(d)
            }
        }
        val out = ArrayList<String>(allDrawables.size)
        out.addAll(high)
        for (d in allDrawables) if (d !in high) out.add(d)
        return out
    }

    private fun renderDrawableToPng(d: Drawable): ByteArray? {
        val bmp = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        return try {
            val c = Canvas(bmp)
            if (Build.VERSION.SDK_INT >= 26 && d is AdaptiveIconDrawable) {
                val pad = -(ICON_SIZE * 0.12f).toInt()
                d.setBounds(pad, pad, ICON_SIZE - pad, ICON_SIZE - pad)
            } else {
                d.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
            }
            d.draw(c)
            val out = ByteArrayOutputStream(8192)
            bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
            out.toByteArray()
        } catch (_: Throwable) {
            null
        } finally {
            bmp.recycle()
        }
    }

    private fun reencodeImageBytes(bytes: ByteArray): ByteArray? {
        if (bytes.isEmpty()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (maxOf(opts.outWidth, opts.outHeight) / (sample * 2) >= ICON_SIZE) sample *= 2
        val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        return try {
            val scaled = if (raw.width == ICON_SIZE && raw.height == ICON_SIZE) raw
            else Bitmap.createScaledBitmap(raw, ICON_SIZE, ICON_SIZE, true)
            val out = ByteArrayOutputStream(8192)
            scaled.compress(Bitmap.CompressFormat.PNG, 92, out)
            if (scaled !== raw) scaled.recycle()
            out.toByteArray()
        } finally {
            if (!raw.isRecycled) raw.recycle()
        }
    }

    private fun sanitizeId(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9._-]"), "_").take(42).trim('_')
}
