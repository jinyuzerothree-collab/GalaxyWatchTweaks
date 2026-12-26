package dev.watchtweaks.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class WatchAppItem(val pkg: String, val label: String)
data class WatchActivityItem(val cls: String, val shortName: String, val label: String, val exported: Boolean)
data class WatchPackMeta(val id: String, val name: String, val subtitle: String, val isCustom: Boolean = false, val iconCount: Int = 0)
data class BgColorPreset(val name: String, val colorInt: Int)
data class ConflictSpotDef(
    val code: String,
    val label: String,
    val systemDesc: String,
    val gestures: Set<String>,
    val pages: Set<String>,
    val defaultCustom: Boolean = false,
    val requiresUgsActive: Boolean = false
)
data class PendingPhoneConflict(
    val requestId: String,
    val gestureCode: String,
    val gestureLabel: String,
    val conflictReason: String,
    val actionId: String,
    val actionLabel: String,
    val timeoutSec: Int = 15,
    val receivedAtMs: Long = System.currentTimeMillis()
)

data class WatchRemoteState(
    val connected: Boolean = false,
    val statusText: String = "等待手表 Galaxy WatchTweaks 直连…",
    val watchModel: String = "",
    val moduleActive: Boolean = false,
    val launcherEnabled: Boolean = true,
    val quickBarEnabled: Boolean = true,
    val activePack: String = "hyperos",
    val layout: String = "radial",
    val showLabels: Boolean = false,
    val bgColor: Int = 0,
    val autoAdaptIcons: Boolean = true,
    val streamLightAnim: Boolean = true,
    val streamLightPosY: Float = 0.30f,
    val streamLightFollowKey: Boolean = true,
    val streamLightAutoSpeed: Boolean = true,
    val streamLightDurationMs: Int = 380,
    val blur: Boolean = true,
    val rotaryHaptic: String = "system",
    val engineEnabled: Boolean = true,
    val delaySingle: Boolean = true,
    val tapWindowMs: Long = 300L,
    val sidebarDismissKey: String = "bottom",
    val sidebarAutoUgs: Boolean = true,
    val gestureConflictPolicy: String = "system_first",
    val gestureConflictRules: Map<String, String> = emptyMap(),
    val gesture3pEnabled: Boolean = true,
    val gesture3pPkgs: List<String> = listOf("com.cloudwrist.music"),
    val cloudWristBezelVolume: Boolean = true,
    val systemUgsActive: Boolean = false,
    val beanPodGestureMap: Map<String, String> = mapOf(
        "DOUBLE_PINCH" to "next",
        "KNOCK_KNOCK" to "confirm",
        "WRIST_NOD" to "prev",
        "SHAKE" to "dismiss",
        "PALM_COVER" to "dismiss"
    ),
    val customIcons: Map<String, String> = emptyMap(),
    val keymap: Map<String, String> = emptyMap(),
    val customPacks: List<WatchPackMeta> = emptyList(),
    val pinnedApps: List<String> = emptyList(),
    val installedApps: List<WatchAppItem> = emptyList(),
    val loadedActivitiesPkg: String = "",
    val loadedActivities: List<WatchActivityItem> = emptyList(),
    val pendingConflict: PendingPhoneConflict? = null,
    val lastToast: String = "",
    val toastSeq: Int = 0
)

/**
 * WatchTweaks 独立手机伴侣端蓝牙 RFCOMM SPP 服务端与状态中枢。
 *
 * 完全独立运行（UUID: d8b41c30-7a92-4e11-8c3e-52f91a04b617），不依赖 WatchBetter！
 */
object PhoneLinkHub {

    private const val TAG = "WatchTweaksPhone/Hub"
    val SERVICE_UUID: UUID = UUID.fromString("d8b41c30-7a92-4e11-8c3e-52f91a04b617")
    const val SERVICE_NAME = "WatchTweaksLink"
    const val TYPE_JSON = 1
    const val TYPE_PACK_ZIP = 2

    val BUILTIN_PACKS = listOf(
        WatchPackMeta("hyperos", "澎湃手表 Watch 5", "小米 Watch 5 官方固件真实原标"),
        WatchPackMeta("watchos", "苹果 iOS / watchOS", "GitHub 开源 iOS 18/26 真实圆形原标"),
        WatchPackMeta("google", "谷歌莫奈 Monet", "开源 Lawnicons Material You 莫奈圆标"),
        WatchPackMeta("orbit", "星屿 Orbit-Isles", "49 枚原创几何圆形图标"),
        WatchPackMeta("native", "系统原生图标", "全部保留应用自身原图标（不裁剪）")
    )

    val BG_COLOR_PRESETS = listOf(
        BgColorPreset("默认磨砂", 0x00000000),
        BgColorPreset("酷安暗苔绿", 0xFF232B21.toInt()),
        BgColorPreset("曜石纯黑", 0xFF080A0F.toInt()),
        BgColorPreset("深海藏蓝", 0xFF0D1B2E.toInt()),
        BgColorPreset("暗夜紫晶", 0xFF201329.toInt()),
        BgColorPreset("森林墨绿", 0xFF0F261E.toInt()),
        BgColorPreset("暖砂深棕", 0xFF2A2018.toInt()),
        BgColorPreset("酒红微醺", 0xFF2A1218.toInt())
    )

    val BEANPOD_GESTURE_ACTIONS = listOf(
        "next" to "切换下一个",
        "prev" to "切换上一个",
        "confirm" to "打开当前选中",
        "dismiss" to "收回豌豆荚",
        "none" to "不响应"
    )

    val BUILTIN_ACTIONS = listOf(
        "sidebar" to "打开快捷侧边栏（豆荚）",
        "wake_screen" to "点亮屏幕（亮屏）",
        "sleep_screen" to "熄灭屏幕（流光灭屏）",
        "screen_toggle" to "亮屏 / 灭屏切换",
        "voice_record_now" to "一键开始录音",
        "recents" to "最近应用（多任务）",
        "home" to "返回表盘主页",
        "back" to "返回上一级",
        "notifications" to "展开通知中心",
        "quick_settings" to "展开控制中心",
        "screenshot" to "立即截屏",
        "flashlight" to "手电筒开关",
        "media_play_pause" to "媒体播放 / 暂停",
        "media_next" to "媒体下一曲",
        "media_prev" to "媒体上一曲",
        "volume_up" to "媒体音量 +",
        "volume_down" to "媒体音量 -",
        "brightness_up" to "屏幕亮度 +",
        "brightness_down" to "屏幕亮度 -",
        "waterlock" to "水锁 / 排水",
        "bedtime" to "睡眠模式",
        "theater" to "剧院模式",
        "powersave" to "省电模式",
        "airplane" to "飞行模式",
        "dnd" to "勿扰开 / 关",
        "touchlock" to "触屏锁定",
        "mute" to "一键静音",
        "unmute" to "恢复音量",
        "stamina" to "运动耐力模式",
        "tweaks_settings" to "打开 WatchTweaks 设置"
    )

    val PAGES = listOf(
        "GLOBAL" to "全局通用",
        "SCREEN_OFF" to "息屏时",
        "FACE" to "表盘主页",
        "TILE" to "小组件页",
        "NOTIFY" to "通知页",
        "CONTROL" to "控制中心",
        "LAUNCHER" to "应用列表"
    )

    val WRIST_GESTURES = listOf(
        Triple("DOUBLE_PINCH", "双指互捏", "拇指食指捏合两次 (QuickAction)"),
        Triple("KNOCK_KNOCK", "握拳敲击", "握拳上下轻敲两次 (Knock-Knock)"),
        Triple("SHAKE", "摇动手腕", "左右快速甩腕 (Shake)"),
        Triple("WRIST_NOD", "上下摆腕", "抬腕上下轻点 (Nod)"),
        Triple("PALM_COVER", "掌覆表盘", "手掌覆盖屏幕触发 (Palm Cover)")
    )

    val CONFLICT_SPOTS = listOf(
        ConflictSpotDef(
            code = "incoming_call",
            label = "来电接听 / 挂断",
            systemDesc = "来电响铃或通话中，双指互捏接听/挂断、摇腕拒接、掌覆静音",
            gestures = setOf("DOUBLE_PINCH", "SHAKE", "PALM_COVER"),
            pages = setOf("GLOBAL", "FACE", "NOTIFY"),
            defaultCustom = false
        ),
        ConflictSpotDef(
            code = "alarm_timer",
            label = "闹钟与计时器关闭",
            systemDesc = "闹钟或计时器响铃时，双指互捏/摇腕关闭、掌覆静音",
            gestures = setOf("DOUBLE_PINCH", "SHAKE", "PALM_COVER"),
            pages = setOf("GLOBAL", "FACE", "NOTIFY"),
            defaultCustom = false
        ),
        ConflictSpotDef(
            code = "camera_remote",
            label = "遥控相机快门",
            systemDesc = "打开相机控制器时，双指互捏触发拍照快门",
            gestures = setOf("DOUBLE_PINCH"),
            pages = setOf("GLOBAL"),
            defaultCustom = false
        ),
        ConflictSpotDef(
            code = "media_control",
            label = "音乐播放 / 暂停",
            systemDesc = "媒体控制器或音乐卡片页面中，双指互捏切换播放/暂停",
            gestures = setOf("DOUBLE_PINCH"),
            pages = setOf("GLOBAL", "TILE"),
            defaultCustom = false
        ),
        ConflictSpotDef(
            code = "notification_action",
            label = "通知查看 / 清除",
            systemDesc = "通知页面中，双指互捏展开/操作，摇腕清除通知",
            gestures = setOf("DOUBLE_PINCH", "SHAKE"),
            pages = setOf("GLOBAL", "NOTIFY"),
            defaultCustom = false
        ),
        ConflictSpotDef(
            code = "quick_launch_knock",
            label = "三星握拳敲击快捷启动",
            systemDesc = "系统自带「握拳敲击两次」快捷启动动作",
            gestures = setOf("KNOCK_KNOCK"),
            pages = setOf("GLOBAL", "FACE", "TILE", "NOTIFY", "CONTROL", "LAUNCHER"),
            defaultCustom = true
        ),
        ConflictSpotDef(
            code = "palm_sleep",
            label = "手掌覆盖息屏",
            systemDesc = "亮屏时用手掌盖住表盘立即熄灭屏幕",
            gestures = setOf("PALM_COVER"),
            pages = setOf("GLOBAL", "FACE", "TILE", "NOTIFY", "CONTROL", "LAUNCHER"),
            defaultCustom = true
        ),
        ConflictSpotDef(
            code = "universal_gestures",
            label = "系统通用手势导航",
            systemDesc = "三星无障碍「通用手势」开启时的全局焦点导航",
            gestures = setOf("DOUBLE_PINCH", "KNOCK_KNOCK", "WRIST_NOD"),
            pages = setOf("GLOBAL", "FACE", "TILE", "NOTIFY", "CONTROL", "LAUNCHER"),
            defaultCustom = false,
            requiresUgsActive = true
        )
    )

    fun conflictRuleKey(gestureCode: String, spotCode: String): String =
        "${gestureCode.lowercase()}:$spotCode"

    fun wristLabel(gestureCode: String): String =
        WRIST_GESTURES.firstOrNull { it.first.equals(gestureCode, ignoreCase = true) }?.second ?: gestureCode

    /** 按「页面 + 手势」精确检测真正冲突的系统场景（息屏页 SCREEN_OFF 永远返回空列表！） */
    fun detectConflictSpots(page: String, gestureCode: String, systemUgsActive: Boolean): List<ConflictSpotDef> {
        if (page == "SCREEN_OFF") return emptyList()
        val g = gestureCode.uppercase()
        return CONFLICT_SPOTS.filter { spot ->
            g in spot.gestures && page in spot.pages && (!spot.requiresUgsActive || systemUgsActive)
        }
    }

    /** 汇总当前手表已绑定手腕手势实际命中的全部冲突项（去重） */
    fun collectAllActiveConflicts(
        keymap: Map<String, String>,
        systemUgsActive: Boolean
    ): List<Pair<String, ConflictSpotDef>> {
        val seen = LinkedHashSet<String>()
        val out = ArrayList<Pair<String, ConflictSpotDef>>()
        for ((slotKey, rawVal) in keymap) {
            if (!slotKey.startsWith("W|")) continue
            val act = rawVal.trim()
            if (act.isEmpty() || act == "__NONE__") continue
            val parts = slotKey.split('|')
            if (parts.size != 3) continue
            val page = parts[1]
            val gesture = parts[2]
            for (spot in detectConflictSpots(page, gesture, systemUgsActive)) {
                val rk = conflictRuleKey(gesture, spot.code)
                if (seen.add(rk)) {
                    out.add(gesture to spot)
                }
            }
        }
        return out
    }

    private val _state = MutableStateFlow(WatchRemoteState())
    val state: StateFlow<WatchRemoteState> = _state.asStateFlow()

    @Volatile var onConflictPrompt: ((PendingPhoneConflict) -> Unit)? = null
    @Volatile var onConflictCleared: ((String) -> Unit)? = null

    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: BluetoothServerSocket? = null
    @Volatile private var clientSocket: BluetoothSocket? = null
    @Volatile private var activeOut: DataOutputStream? = null
    private val writeLock = Any()
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "WatchTweaksPhone-IO").apply { isDaemon = true }
    }
    private var acceptThread: Thread? = null

    fun startServer(context: Context) {
        if (!running.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        acceptThread = Thread({ runAcceptLoop(appCtx) }, "WatchTweaksPhone-BTServer").apply {
            isDaemon = true
            start()
        }
    }

    fun stopServer() {
        running.set(false)
        closeSockets()
        _state.value = _state.value.copy(connected = false, statusText = "伴侣直连服务已停止")
    }

    /**
     * 手机端主动连接手表（主从反转省电架构）：
     * 手表端纯被动 `accept()` 零轮询耗电；手机端仅在运行伴侣时向已配对的 Galaxy Watch 主动发起 RFCOMM 连接。
     */
    @SuppressLint("MissingPermission")
    private fun runAcceptLoop(ctx: Context) {
        var backoffMs = 3_000L
        val prefs = ctx.getSharedPreferences("wt_phone_link", Context.MODE_PRIVATE)
        while (running.get()) {
            try {
                val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter: BluetoothAdapter? = mgr?.adapter
                if (adapter == null || !adapter.isEnabled) {
                    _state.value = _state.value.copy(connected = false, statusText = "请先开启手机蓝牙")
                    Thread.sleep(5000L)
                    continue
                }
                val bonded = try {
                    adapter.bondedDevices?.toList().orEmpty()
                } catch (_: SecurityException) {
                    _state.value = _state.value.copy(connected = false, statusText = "缺少蓝牙连接权限，请点击上方授权")
                    Thread.sleep(4000L)
                    continue
                }
                val lastWatchMac = prefs.getString("last_watch_mac", null)
                val candidates = bonded.filter { dev ->
                    val name = runCatching { dev.name }.getOrNull().orEmpty().lowercase()
                    val major = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull() ?: -1
                    val nonWatchHints = listOf("buds", "airpod", "earbud", "headset", "headphone", "freebuds", "pods", "tws", "speaker", "耳机", "音箱")
                    if (nonWatchHints.any { name.contains(it) }) return@filter false
                    name.contains("watch") || name.contains("galaxy") || name.contains("sm-l") || name.contains("sm-r") ||
                        major == android.bluetooth.BluetoothClass.Device.Major.WEARABLE ||
                        (!lastWatchMac.isNullOrBlank() && dev.address.equals(lastWatchMac, ignoreCase = true))
                }.sortedByDescending { !lastWatchMac.isNullOrBlank() && it.address.equals(lastWatchMac, ignoreCase = true) }

                if (candidates.isEmpty()) {
                    _state.value = _state.value.copy(connected = false, statusText = "未找到已配对 Galaxy Watch，请确认蓝牙已配对")
                    Thread.sleep(6000L)
                    continue
                }

                var connectedAny = false
                for (dev in candidates) {
                    if (!running.get()) break
                    val peerName = runCatching { dev.name }.getOrNull().orEmpty().ifBlank { "Galaxy Watch" }
                    _state.value = _state.value.copy(connected = false, statusText = "正在主动连接 $peerName…")
                    val sock = runCatching { dev.createRfcommSocketToServiceRecord(SERVICE_UUID) }.getOrNull() ?: continue
                    val ok = runCatching { sock.connect(); true }.getOrDefault(false)
                    if (ok) {
                        connectedAny = true
                        backoffMs = 3_000L
                        clientSocket = sock
                        prefs.edit().putString("last_watch_mac", dev.address).apply()
                        _state.value = _state.value.copy(connected = true, statusText = "已直连 $peerName")
                        handleClient(sock, peerName)
                        closeClientOnly()
                        _state.value = _state.value.copy(connected = false, statusText = "手表已断开，等待重新连入…")
                        break
                    } else {
                        runCatching { sock.close() }
                    }
                }
                if (!connectedAny && running.get()) {
                    _state.value = _state.value.copy(connected = false, statusText = "等待手表 WatchTweaks 就绪（打开手表端设置可立即连上）")
                    Thread.sleep(backoffMs)
                    backoffMs = (backoffMs * 2).coerceAtMost(20_000L)
                }
            } catch (_: InterruptedException) {
                break
            } catch (t: Throwable) {
                Log.w(TAG, "client connect loop err: $t")
                closeSockets()
                if (running.get()) {
                    _state.value = _state.value.copy(connected = false, statusText = "正在重试连接手表…")
                    runCatching { Thread.sleep(4000L) }
                }
            }
        }
    }

    private fun handleClient(sock: BluetoothSocket, peerName: String) {
        val dis = DataInputStream(BufferedInputStream(sock.inputStream, 32 * 1024))
        val dos = DataOutputStream(BufferedOutputStream(sock.outputStream, 32 * 1024))
        activeOut = dos

        sendJsonAsync(JSONObject().put("cmd", "get_state"))

        while (running.get() && sock.isConnected) {
            val frameLen = dis.readInt()
            if (frameLen <= 0 || frameLen > 8 * 1024 * 1024) break
            val frameType = dis.readByte().toInt()
            val payloadLen = frameLen - 1
            val buf = ByteArray(payloadLen)
            dis.readFully(buf)
            if (frameType == TYPE_JSON) {
                parseWatchMessage(buf.toString(Charsets.UTF_8), peerName)
            }
        }
    }

    private fun parseWatchMessage(raw: String, peerName: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val type = obj.optString("type")
        if (type == "conflict_prompt") {
            val reqId = obj.optString("requestId").trim()
            if (reqId.isNotEmpty()) {
                val prompt = PendingPhoneConflict(
                    requestId = reqId,
                    gestureCode = obj.optString("gestureCode"),
                    gestureLabel = obj.optString("gestureLabel", "手腕手势"),
                    conflictReason = obj.optString("conflictReason", "系统手势场景冲突"),
                    actionId = obj.optString("actionId"),
                    actionLabel = obj.optString("actionLabel", "自定义动作"),
                    timeoutSec = obj.optInt("timeoutSec", 15).coerceIn(5, 30)
                )
                _state.value = _state.value.copy(pendingConflict = prompt)
                runCatching { onConflictPrompt?.invoke(prompt) }
            }
            return
        }
        if (type == "conflict_resolved") {
            val reqId = obj.optString("requestId").trim()
            val cur = _state.value.pendingConflict
            if (cur == null || reqId.isEmpty() || cur.requestId == reqId) {
                _state.value = _state.value.copy(pendingConflict = null)
            }
            runCatching { onConflictCleared?.invoke(reqId) }
            return
        }
        if (type == "ack" || type == "pack_ack") {
            val msg = obj.optString("message").ifBlank { "同步完成" }
            val cur = _state.value
            _state.value = cur.copy(lastToast = msg, toastSeq = cur.toastSeq + 1)
            return
        }
        if (type == "activities") {
            val pkg = obj.optString("pkg")
            val arr = obj.optJSONArray("activities")
            val list = ArrayList<WatchActivityItem>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val cls = o.optString("cls")
                    if (cls.isNotBlank()) {
                        list.add(
                            WatchActivityItem(
                                cls = cls,
                                shortName = o.optString("short", cls.substringAfterLast('.')),
                                label = o.optString("label", cls.substringAfterLast('.')),
                                exported = o.optBoolean("exported", true)
                            )
                        )
                    }
                }
            }
            _state.value = _state.value.copy(loadedActivitiesPkg = pkg, loadedActivities = list)
            return
        }
        if (type != "state") return

        val keymapObj = runCatching { JSONObject(obj.optString("keymapJson", "{}")) }.getOrNull()
        val km = LinkedHashMap<String, String>()
        if (keymapObj != null) {
            val it = keymapObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                km[k] = keymapObj.optString(k)
            }
        }

        val customPacksArr = runCatching { JSONArray(obj.optString("customPacksJson", "[]")) }.getOrNull()
        val cPacks = ArrayList<WatchPackMeta>()
        if (customPacksArr != null) {
            for (i in 0 until customPacksArr.length()) {
                val o = customPacksArr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isNotBlank()) {
                    cPacks.add(
                        WatchPackMeta(
                            id = "custom:$id",
                            name = o.optString("name", id),
                            subtitle = "${o.optInt("iconCount", 0)} 枚图标 · 手机同步安装",
                            isCustom = true,
                            iconCount = o.optInt("iconCount", 0)
                        )
                    )
                }
            }
        }

        val pinnedArr = obj.optJSONArray("pinnedApps")
        val pinned = ArrayList<String>()
        if (pinnedArr != null) {
            for (i in 0 until pinnedArr.length()) {
                val s = pinnedArr.optString(i)
                if (s.isNotBlank()) pinned.add(s)
            }
        }

        val appsArr = obj.optJSONArray("installedApps")
        val apps = ArrayList<WatchAppItem>()
        if (appsArr != null) {
            for (i in 0 until appsArr.length()) {
                val o = appsArr.optJSONObject(i) ?: continue
                val pkg = o.optString("pkg")
                if (pkg.isNotBlank()) {
                    apps.add(WatchAppItem(pkg, o.optString("label", pkg)))
                }
            }
        }

        val bpMapObj = runCatching { JSONObject(obj.optString("beanPodGestureMap", "{}")) }.getOrNull()
        val bpMap = LinkedHashMap<String, String>(
            mapOf(
                "DOUBLE_PINCH" to "next",
                "KNOCK_KNOCK" to "confirm",
                "WRIST_NOD" to "prev",
                "SHAKE" to "dismiss",
                "PALM_COVER" to "dismiss"
            )
        )
        if (bpMapObj != null) {
            val it = bpMapObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                bpMap[k] = bpMapObj.optString(k, "none")
            }
        }

        val ciObj = runCatching { JSONObject(obj.optString("customIconsJson", "{}")) }.getOrNull()
        val ciMap = LinkedHashMap<String, String>()
        if (ciObj != null) {
            val it = ciObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = ciObj.optString(k)
                if (v.isNotBlank()) ciMap[k] = v
            }
        }

        val crObj = runCatching { JSONObject(obj.optString("gestureConflictRules", "{}")) }.getOrNull()
        val crMap = LinkedHashMap<String, String>()
        if (crObj != null) {
            val it = crObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = crObj.optString(k).trim().lowercase()
                if (v == "system" || v == "custom") crMap[k] = v
            }
        }

        val g3pArr = obj.optJSONArray("gesture3pPkgs")
        val g3pList = ArrayList<String>()
        if (g3pArr != null) {
            for (i in 0 until g3pArr.length()) {
                val s = g3pArr.optString(i).trim()
                if (s.isNotEmpty()) g3pList.add(s)
            }
        } else {
            g3pList.add("com.cloudwrist.music")
        }

        val toast = obj.optString("toast").trim()
        val cur = _state.value
        _state.value = cur.copy(
            connected = true,
            statusText = "已直连 $peerName",
            watchModel = obj.optString("watchModel", peerName),
            moduleActive = obj.optBoolean("moduleActive", false),
            launcherEnabled = obj.optBoolean("launcherEnabled", true),
            quickBarEnabled = obj.optBoolean("quickBarEnabled", true),
            activePack = obj.optString("activePack", "hyperos"),
            layout = obj.optString("layout", "radial"),
            showLabels = obj.optBoolean("showLabels", false),
            bgColor = obj.optInt("bgColor", 0),
            autoAdaptIcons = obj.optBoolean("autoAdaptIcons", true),
            streamLightAnim = obj.optBoolean("streamLightAnim", true),
            streamLightPosY = obj.optDouble("streamLightPosY", 0.30).toFloat(),
            streamLightFollowKey = obj.optBoolean("streamLightFollowKey", true),
            streamLightAutoSpeed = obj.optBoolean("streamLightAutoSpeed", true),
            streamLightDurationMs = obj.optInt("streamLightDurationMs", 380),
            blur = obj.optBoolean("blur", true),
            rotaryHaptic = obj.optString("rotaryHaptic", "system"),
            engineEnabled = obj.optBoolean("engineEnabled", true),
            delaySingle = obj.optBoolean("delaySingle", true),
            tapWindowMs = obj.optLong("tapWindowMs", 300L),
            sidebarDismissKey = obj.optString("sidebarDismissKey", "bottom"),
            sidebarAutoUgs = obj.optBoolean("sidebarAutoUgs", true),
            gestureConflictPolicy = obj.optString("gestureConflictPolicy", "system_first"),
            gestureConflictRules = crMap,
            gesture3pEnabled = obj.optBoolean("gesture3pEnabled", true),
            gesture3pPkgs = g3pList,
            cloudWristBezelVolume = obj.optBoolean("cloudWristBezelVolume", true),
            systemUgsActive = obj.optBoolean("systemUgsActive", false),
            beanPodGestureMap = bpMap,
            customIcons = ciMap,
            keymap = km,
            customPacks = cPacks,
            pinnedApps = pinned,
            installedApps = apps,
            lastToast = if (toast.isNotEmpty()) toast else cur.lastToast,
            toastSeq = if (toast.isNotEmpty()) cur.toastSeq + 1 else cur.toastSeq
        )
    }

    // ---------- 手机 -> 手表指令 ----------

    fun requestState() {
        sendJsonAsync(JSONObject().put("cmd", "get_state"))
    }

    fun requestAppActivities(pkg: String) {
        _state.value = _state.value.copy(loadedActivitiesPkg = pkg, loadedActivities = emptyList())
        sendJsonAsync(JSONObject().put("cmd", "get_activities").put("pkg", pkg))
    }

    fun previewStreamLightOnWatch(mode: String = "both") {
        sendJsonAsync(JSONObject().put("cmd", "preview_stream_light").put("mode", mode))
    }

    fun updateLauncher(
        launcherEnabled: Boolean? = null,
        quickBarEnabled: Boolean? = null,
        activePack: String? = null,
        layout: String? = null,
        showLabels: Boolean? = null,
        bgColor: Int? = null,
        autoAdaptIcons: Boolean? = null,
        streamLightAnim: Boolean? = null,
        streamLightPosY: Float? = null,
        streamLightFollowKey: Boolean? = null,
        streamLightAutoSpeed: Boolean? = null,
        streamLightDurationMs: Int? = null,
        blur: Boolean? = null,
        rotaryHaptic: String? = null
    ) {
        val obj = JSONObject().put("cmd", "set_launcher")
        if (launcherEnabled != null) obj.put("launcherEnabled", launcherEnabled)
        if (quickBarEnabled != null) obj.put("quickBarEnabled", quickBarEnabled)
        if (activePack != null) obj.put("activePack", activePack)
        if (layout != null) obj.put("layout", layout)
        if (showLabels != null) obj.put("showLabels", showLabels)
        if (bgColor != null) obj.put("bgColor", bgColor)
        if (autoAdaptIcons != null) obj.put("autoAdaptIcons", autoAdaptIcons)
        if (streamLightAnim != null) obj.put("streamLightAnim", streamLightAnim)
        if (streamLightPosY != null) obj.put("streamLightPosY", streamLightPosY.toDouble())
        if (streamLightFollowKey != null) obj.put("streamLightFollowKey", streamLightFollowKey)
        if (streamLightAutoSpeed != null) obj.put("streamLightAutoSpeed", streamLightAutoSpeed)
        if (streamLightDurationMs != null) obj.put("streamLightDurationMs", streamLightDurationMs)
        if (blur != null) obj.put("blur", blur)
        if (rotaryHaptic != null) obj.put("rotaryHaptic", rotaryHaptic)
        sendJsonAsync(obj)
    }

    fun updateKeymap(
        keymap: Map<String, String>? = null,
        engineEnabled: Boolean? = null,
        delaySingle: Boolean? = null,
        tapWindowMs: Long? = null,
        sidebarDismissKey: String? = null,
        sidebarAutoUgs: Boolean? = null,
        gestureConflictPolicy: String? = null,
        gestureConflictRules: Map<String, String>? = null,
        gesture3pEnabled: Boolean? = null,
        gesture3pPkgs: List<String>? = null,
        cloudWristBezelVolume: Boolean? = null,
        beanPodGestureMap: Map<String, String>? = null,
        applyUniversalTemplate: Boolean = false
    ) {
        val obj = JSONObject().put("cmd", "set_keymap")
        if (engineEnabled != null) obj.put("engineEnabled", engineEnabled)
        if (delaySingle != null) obj.put("delaySingle", delaySingle)
        if (tapWindowMs != null) obj.put("tapWindowMs", tapWindowMs)
        if (sidebarDismissKey != null) obj.put("sidebarDismissKey", sidebarDismissKey)
        if (sidebarAutoUgs != null) obj.put("sidebarAutoUgs", sidebarAutoUgs)
        if (gestureConflictPolicy != null) obj.put("gestureConflictPolicy", gestureConflictPolicy)
        if (gestureConflictRules != null) {
            val cr = JSONObject()
            for ((k, v) in gestureConflictRules) cr.put(k, v)
            obj.put("gestureConflictRules", cr.toString())
        }
        if (gesture3pEnabled != null) obj.put("gesture3pEnabled", gesture3pEnabled)
        if (gesture3pPkgs != null) obj.put("gesture3pPkgs", JSONArray(gesture3pPkgs))
        if (cloudWristBezelVolume != null) obj.put("cloudWristBezelVolume", cloudWristBezelVolume)
        if (applyUniversalTemplate) obj.put("applyUniversalTemplate", true)
        if (beanPodGestureMap != null) {
            val bm = JSONObject()
            for ((k, v) in beanPodGestureMap) bm.put(k, v)
            obj.put("beanPodGestureMap", bm.toString())
        }
        if (keymap != null) {
            val mapObj = JSONObject()
            for ((k, v) in keymap) mapObj.put(k, v)
            obj.put("keymapJson", mapObj.toString())
        }
        sendJsonAsync(obj)
    }

    fun setAppCustomIcon(pkg: String, spec: String?) {
        val obj = JSONObject()
            .put("cmd", "set_custom_icon")
            .put("pkg", pkg)
            .put("spec", spec.orEmpty())
        sendJsonAsync(obj)
    }

    fun updatePinnedApps(pkgs: List<String>) {
        val arr = JSONArray()
        pkgs.forEach { arr.put(it) }
        sendJsonAsync(JSONObject().put("cmd", "set_pinned").put("pinnedApps", arr))
    }

    fun deleteCustomPack(rawPackId: String) {
        val clean = rawPackId.removePrefix("custom:")
        sendJsonAsync(JSONObject().put("cmd", "delete_pack").put("packId", clean))
    }

    fun execActionOnWatch(actionId: String) {
        sendJsonAsync(JSONObject().put("cmd", "exec_action").put("actionId", actionId))
    }

    /** 将用户在手机端通知栏或 App 内作出的冲突选择毫秒级回传手表执行 */
    fun resolveConflict(requestId: String, choice: String) {
        val cur = _state.value.pendingConflict
        if (cur != null && (requestId.isBlank() || cur.requestId == requestId)) {
            _state.value = _state.value.copy(pendingConflict = null)
        }
        runCatching { onConflictCleared?.invoke(requestId) }
        sendJsonAsync(
            JSONObject()
                .put("cmd", "resolve_conflict")
                .put("requestId", requestId)
                .put("choice", choice)
        )
    }

    fun pushIconPackZip(
        packId: String,
        packName: String,
        zipBytes: ByteArray,
        activate: Boolean = true,
        onResult: (Boolean, String) -> Unit
    ) {
        ioExecutor.execute {
            val out = activeOut
            if (out == null) {
                onResult(false, "手表尚未连接，请先打开手表 WatchTweaks 触发直连")
                return@execute
            }
            try {
                val idBytes = packId.toByteArray(Charsets.UTF_8)
                val nameBytes = packName.toByteArray(Charsets.UTF_8)
                val totalPayload = 2 + idBytes.size + 2 + nameBytes.size + 1 + zipBytes.size
                synchronized(writeLock) {
                    out.writeInt(1 + totalPayload)
                    out.writeByte(TYPE_PACK_ZIP)
                    out.writeShort(idBytes.size)
                    out.write(idBytes)
                    out.writeShort(nameBytes.size)
                    out.write(nameBytes)
                    out.writeByte(if (activate) 1 else 0)
                    out.write(zipBytes)
                    out.flush()
                }
                onResult(true, "已发送「$packName」（${zipBytes.size / 1024} KB）至手表安装…")
            } catch (t: Throwable) {
                onResult(false, "蓝牙推送失败：${t.message ?: t}")
            }
        }
    }

    private fun sendJsonAsync(obj: JSONObject) {
        ioExecutor.execute {
            val out = activeOut ?: return@execute
            val bytes = obj.toString().toByteArray(Charsets.UTF_8)
            synchronized(writeLock) {
                try {
                    out.writeInt(1 + bytes.size)
                    out.writeByte(TYPE_JSON)
                    out.write(bytes)
                    out.flush()
                } catch (t: Throwable) {
                    Log.w(TAG, "sendJsonAsync failed: $t")
                }
            }
        }
    }

    private fun closeClientOnly() {
        activeOut = null
        runCatching { clientSocket?.close() }
        clientSocket = null
    }

    private fun closeSockets() {
        closeClientOnly()
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}
