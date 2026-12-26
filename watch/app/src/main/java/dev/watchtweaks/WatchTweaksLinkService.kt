package dev.watchtweaks

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import dev.watchtweaks.launcher.OrbitIconPack
import dev.watchtweaks.launcher.WatchThemeIcons
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * WatchTweaks 独立蓝牙 RFCOMM 伴侣直连服务（100% 脱离 WatchBetter，独立运行）。
 *
 * 使用专属 SPP UUID：`d8b41c30-7a92-4e11-8c3e-52f91a04b617` 直接连接手机端 `WatchTweaksPhone`：
 * - 帧格式：`[4-byte Big-Endian length][1-byte frameType][payload]`
 *   - `TYPE_JSON (1)`：双向配置与状态同步（图标主题、弧形布局、真模糊、表圈震动、按键+手腕手势映射、豆荚置顶应用、系统模块开关、手表应用清单）
 *   - `TYPE_PACK_ZIP (2)`：手机端蓝牙直传自定义图标包 ZIP（支持手机已装图标包提取或本地 ZIP/APK），落盘后零重启热生效
 */
class WatchTweaksLinkService : Service() {

    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    @Volatile private var serverSocket: android.bluetooth.BluetoothServerSocket? = null
    @Volatile private var activeSocket: BluetoothSocket? = null
    private val sendLock = Any()
    @Volatile private var activeOut: DataOutputStream? = null
    @Volatile private var lastNotifText: String = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        startForegroundSafe("被动待机 · 等待手机端连入")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        activeInstance = this
        val ultraSave = runCatching {
            android.provider.Settings.Global.getInt(contentResolver, "wb_ultra_power_save", 0) == 1
        }.getOrDefault(false)
        if (intent?.action == ACTION_STOP || ultraSave) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running.compareAndSet(false, true)) {
            workerThread = Thread(::runPassiveServerLoop, "WatchTweaks-BT-Passive").apply {
                isDaemon = true
                start()
            }
        }
        // START_NOT_STICKY：绝不常驻复活空跑耗电，仅在用户打开伴侣/设置或手机主动连入时工作
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        running.set(false)
        closeSocketQuietly()
        isConnected = false
        statusText = "未连接手机"
        super.onDestroy()
    }

    private fun startForegroundSafe(text: String) {
        if (text == lastNotifText) return
        lastNotifText = text
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel(CHANNEL_ID, "Galaxy WatchTweaks 手机直连", NotificationManager.IMPORTANCE_LOW)
                nm?.createNotificationChannel(ch)
            }
            val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
            val notif = nb.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Galaxy WatchTweaks")
                .setContentText(text)
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startForegroundSafe failed: $t")
        }
    }

    /**
     * 零耗电被动监听循环：
     * 手表端绝不主动扫描或轮询 `sock.connect()` 耗费蓝牙射频，仅在内核级阻塞 `accept()`，
     * 静候手机端 `WatchTweaksPhone` 主动发起连接，连入后即时同步配置与图标包。
     */
    @SuppressLint("MissingPermission")
    private fun runPassiveServerLoop() {
        while (running.get()) {
            try {
                val adapter = getBluetoothAdapter()
                if (adapter == null || !adapter.isEnabled) {
                    updateStatus(false, "蓝牙未开启")
                    Thread.sleep(60_000L)
                    continue
                }
                val srv = try {
                    adapter.listenUsingRfcommWithServiceRecord("WatchTweaksLink", SERVICE_UUID)
                } catch (_: SecurityException) {
                    updateStatus(false, "缺少蓝牙权限")
                    Thread.sleep(60_000L)
                    continue
                }
                serverSocket = srv
                updateStatus(false, "省电待机 · 等待手机端连入")

                // 空闲 5 分钟无手机连入自动释放前台服务，绝不长驻后台耗电
                val sock = try {
                    srv.accept(300_000)
                } catch (_: java.io.IOException) {
                    runCatching { srv.close() }
                    serverSocket = null
                    Log.i(TAG, "Idle 5m with no phone companion connected, auto-stopping service to save battery")
                    running.set(false)
                    stopSelf()
                    break
                }
                runCatching { srv.close() }
                serverSocket = null
                activeSocket = sock

                val devName = runCatching { sock.remoteDevice?.name }.getOrNull().orEmpty().ifBlank { "手机伴侣" }
                updateStatus(true, "已连接 $devName")
                serveSession(sock, devName)
                closeSocketQuietly()
                updateStatus(false, "省电待机 · 等待手机端连入")
            } catch (_: InterruptedException) {
                if (!running.get()) break
            } catch (t: Throwable) {
                if (!running.get()) break
                Log.w(TAG, "passive accept error: $t")
                closeSocketQuietly()
                runCatching { Thread.sleep(15_000L) }
            }
        }
    }

    private fun serveSession(sock: BluetoothSocket, peerName: String) {
        val dis = DataInputStream(BufferedInputStream(sock.inputStream, 32 * 1024))
        val dos = DataOutputStream(BufferedOutputStream(sock.outputStream, 32 * 1024))
        activeOut = dos

        // 连接成功立刻主动推送完整手表状态给手机端
        sendJson(buildFullStateJson())

        while (running.get() && sock.isConnected) {
            val frameLen = dis.readInt()
            if (frameLen <= 0 || frameLen > MAX_FRAME_BYTES) {
                throw IllegalStateException("Invalid frame length: $frameLen")
            }
            val frameType = dis.readByte().toInt()
            val payloadLen = frameLen - 1
            when (frameType) {
                TYPE_JSON -> {
                    val buf = ByteArray(payloadLen)
                    dis.readFully(buf)
                    val txt = buf.toString(Charsets.UTF_8)
                    handleJsonCommand(txt, peerName)
                }
                TYPE_PACK_ZIP -> {
                    handleZipUploadFrame(dis, payloadLen)
                }
                else -> {
                    // 跳过未知帧类型
                    var rem = payloadLen.toLong()
                    while (rem > 0) {
                        val s = dis.skip(rem)
                        if (s <= 0) break
                        rem -= s
                    }
                }
            }
        }
    }

    private fun handleJsonCommand(raw: String, peerName: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (obj.optString("cmd")) {
            "ping", "get_state" -> {
                sendJson(buildFullStateJson())
            }
            "set_launcher" -> {
                if (obj.has("launcherEnabled")) {
                    KeyMap.setFeatureEnabled(this, KeyMap.KEY_HARMONY_LAUNCHER, obj.optBoolean("launcherEnabled", true))
                }
                if (obj.has("quickBarEnabled")) {
                    KeyMap.setFeatureEnabled(this, KeyMap.KEY_HARMONY_QUICKBAR, obj.optBoolean("quickBarEnabled", true))
                }
                if (obj.has("activePack")) {
                    val p = obj.optString("activePack").trim()
                    if (p.isNotEmpty()) {
                        KeyMap.setActiveIconPack(this, p)
                        OrbitIconPack.setActivePackId(p)
                    }
                }
                if (obj.has("layout")) {
                    KeyMap.setLauncherLayout(this, KeyMap.LauncherLayout.fromCode(obj.optString("layout")))
                }
                if (obj.has("showLabels")) {
                    KeyMap.setLauncherShowLabels(this, obj.optBoolean("showLabels", false))
                }
                if (obj.has("bgColor")) {
                    KeyMap.setLauncherBgColor(this, obj.optInt("bgColor", 0))
                }
                if (obj.has("autoAdaptIcons")) {
                    KeyMap.setAutoAdaptIcons(this, obj.optBoolean("autoAdaptIcons", true))
                }
                if (obj.has("streamLightAnim")) {
                    KeyMap.setStreamLightAnimEnabled(this, obj.optBoolean("streamLightAnim", true))
                }
                if (obj.has("streamLightPosY")) {
                    KeyMap.setStreamLightPosY(this, obj.optDouble("streamLightPosY", 0.30).toFloat())
                }
                if (obj.has("streamLightFollowKey")) {
                    KeyMap.setStreamLightFollowKey(this, obj.optBoolean("streamLightFollowKey", true))
                }
                if (obj.has("streamLightAutoSpeed")) {
                    KeyMap.setStreamLightAutoSpeed(this, obj.optBoolean("streamLightAutoSpeed", true))
                }
                if (obj.has("streamLightDurationMs")) {
                    KeyMap.setStreamLightDurationMs(this, obj.optInt("streamLightDurationMs", 380))
                }
                if (obj.has("blur")) {
                    KeyMap.setLauncherBlurEnabled(this, obj.optBoolean("blur", true))
                }
                if (obj.has("rotaryHaptic")) {
                    KeyMap.setRotaryHaptic(this, KeyMap.RotaryHaptic.fromCode(obj.optString("rotaryHaptic")))
                }
                KeyMap.notifyLauncherSync(this)
                sendJson(buildFullStateJson("桌面与图标配置已同步生效"))
            }
            "get_activities" -> {
                val pkg = obj.optString("pkg").trim()
                val arr = JSONArray()
                if (pkg.isNotEmpty()) {
                    for (act in Apps.listAllActivities(this, pkg)) {
                        arr.put(JSONObject().apply {
                            put("cls", act.className)
                            put("short", act.shortName)
                            put("label", act.label)
                            put("exported", act.exported)
                        })
                    }
                }
                sendJson(JSONObject().apply {
                    put("type", "activities")
                    put("pkg", pkg)
                    put("activities", arr)
                })
            }
            "preview_stream_light" -> {
                StreamingLightAnimHook.requestPreview(this, obj.optString("mode", "both"))
                sendJson(JSONObject().apply {
                    put("type", "ack")
                    put("ok", true)
                    put("message", "已在手表端预览流光动画")
                })
            }
            "set_keymap" -> {
                if (obj.has("engineEnabled")) {
                    KeyMap.setEngineEnabled(this, obj.optBoolean("engineEnabled", true))
                }
                if (obj.has("delaySingle")) {
                    KeyMap.setDelaySingleEnabled(this, obj.optBoolean("delaySingle", true))
                }
                if (obj.has("tapWindowMs")) {
                    KeyMap.setTapWindowMs(this, obj.optLong("tapWindowMs", 300L))
                }
                if (obj.has("sidebarDismissKey")) {
                    KeyMap.setSidebarDismissKey(
                        this,
                        KeyMap.SidebarDismissKey.fromCode(obj.optString("sidebarDismissKey"))
                    )
                }
                if (obj.has("sidebarAutoUgs")) {
                    KeyMap.setSidebarAutoUniversalGestures(this, obj.optBoolean("sidebarAutoUgs", true))
                }
                if (obj.has("beanPodGestureMap")) {
                    KeyMap.setBeanPodGestureMapJson(this, obj.optString("beanPodGestureMap"))
                }
                if (obj.has("gestureConflictPolicy")) {
                    KeyMap.setGestureConflictPolicy(
                        this,
                        KeyMap.GestureConflictPolicy.fromCode(obj.optString("gestureConflictPolicy"))
                    )
                }
                if (obj.has("gestureConflictRules")) {
                    KeyMap.setConflictRulesJsonApp(this, obj.optString("gestureConflictRules"))
                }
                if (obj.has("gesture3pEnabled")) {
                    KeyMap.setThirdPartyGestureEnabled(this, obj.optBoolean("gesture3pEnabled", true))
                }
                if (obj.has("gesture3pPkgs")) {
                    val raw = obj.opt("gesture3pPkgs")
                    val list = if (raw is JSONArray) {
                        (0 until raw.length()).mapNotNull { raw.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
                    } else {
                        KeyMap.parseTopAppsJson(obj.optString("gesture3pPkgs"))
                    }
                    KeyMap.setThirdPartyGesturePkgsApp(this, list)
                }
                if (obj.has("cloudWristBezelVolume")) {
                    KeyMap.setCloudWristBezelVolumeEnabled(this, obj.optBoolean("cloudWristBezelVolume", true))
                }
                if (obj.optBoolean("applyUniversalTemplate", false)) {
                    KeyMap.applyUniversalGestureTemplate(this)
                }
                if (obj.has("keymapJson")) {
                    KeyMap.importBindingsFromPhoneJson(this, obj.optString("keymapJson"))
                }
                KeyMap.notifyHookSync(this)
                sendJson(buildFullStateJson("按键与通用手势配置已热同步"))
            }
            "set_custom_icon" -> {
                val pkg = obj.optString("pkg").trim()
                val spec = obj.optString("spec").trim().ifEmpty { null }
                if (pkg.isNotEmpty()) {
                    KeyMap.setCustomIconApp(this, pkg, spec)
                    OrbitIconPack.setCustomIconOverrides(KeyMap.getCustomIconsMapApp(this))
                }
                sendJson(buildFullStateJson("已更新应用图标适配"))
            }
            "set_pinned" -> {
                val arr = obj.optJSONArray("pinnedApps")
                if (arr != null) {
                    val list = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i).trim()
                        if (s.isNotEmpty()) list.add(s)
                    }
                    Apps.setPinnedPackages(this, list)
                }
                sendJson(buildFullStateJson("豆荚常用应用已更新"))
            }
            "delete_pack" -> {
                val pid = WatchTweaksConfigProvider.sanitizePackId(obj.optString("packId"))
                if (pid.isNotEmpty()) {
                    val file = File(WatchTweaksConfigProvider.customPacksDir(this), "$pid.zip")
                    runCatching { file.delete() }
                    KeyMap.removeCustomPackApp(this, pid)
                    OrbitIconPack.invalidateCustomPackCache(pid)
                }
                sendJson(buildFullStateJson("已删除自定义图标包"))
            }
            "exec_action" -> {
                val act = obj.optString("actionId").trim()
                val ok = if (act.isEmpty()) false else {
                    if (WatchTweaksStatus.isModuleActive()) {
                        // 必须转发到拥有 BAL 后台启动特权的 system_server 执行，避免 Android 14/16 静默拦截手电筒/豌豆荚！
                        val relayed = runCatching {
                            val relay = Intent(ShortcutActions.ACTION_EXEC_ACTION).apply {
                                setPackage("android")
                                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                                putExtra(ShortcutActions.EXTRA_ACTION_ID, act)
                            }
                            sendBroadcast(relay)
                            true
                        }.getOrDefault(false)
                        if (relayed) true else KeyMap.executeAction(this, act)
                    } else {
                        KeyMap.executeAction(this, act)
                    }
                }
                sendJson(JSONObject().apply {
                    put("type", "ack")
                    put("ok", ok)
                    put("message", if (ok) "已发送至系统执行：$act" else "执行失败：$act")
                })
            }
            "resolve_conflict" -> {
                val reqId = obj.optString("requestId").trim()
                val choice = obj.optString("choice").trim()
                if (reqId.isNotEmpty() && choice.isNotEmpty()) {
                    dispatchConflictDecision(this, reqId, choice, notifyPhone = false)
                    sendJson(buildFullStateJson("已在手表端执行你的选择"))
                }
            }
            else -> {
                Log.d(TAG, "Unknown cmd from $peerName: $raw")
            }
        }
    }

    private fun handleZipUploadFrame(dis: DataInputStream, payloadLen: Int) {
        var remaining = payloadLen
        val idLen = dis.readUnsignedShort()
        remaining -= 2
        val idBytes = ByteArray(idLen)
        dis.readFully(idBytes)
        remaining -= idLen
        val rawPackId = idBytes.toString(Charsets.UTF_8)
        val packId = WatchTweaksConfigProvider.sanitizePackId(rawPackId).ifEmpty { "phone_pack" }

        val nameLen = dis.readUnsignedShort()
        remaining -= 2
        val nameBytes = ByteArray(nameLen)
        dis.readFully(nameBytes)
        remaining -= nameLen
        val packName = nameBytes.toString(Charsets.UTF_8).trim().ifEmpty { packId }

        val activate = dis.readByte().toInt() != 0
        remaining -= 1

        val dir = WatchTweaksConfigProvider.customPacksDir(this)
        if (!dir.exists()) dir.mkdirs()
        val dst = File(dir, "$packId.zip")
        val tmp = File(dir, "$packId.zip.tmp")

        try {
            FileOutputStream(tmp).use { fos ->
                val buf = ByteArray(16 * 1024)
                while (remaining > 0) {
                    val toRead = minOf(buf.size, remaining)
                    dis.readFully(buf, 0, toRead)
                    fos.write(buf, 0, toRead)
                    remaining -= toRead
                }
            }
            if (dst.exists()) dst.delete()
            tmp.renameTo(dst)
            runCatching {
                dir.setReadable(true, false)
                dir.setExecutable(true, false)
                dst.setReadable(true, false)
            }
            val iconCount = OrbitIconPack.inspectZipIconCount(dst)
            if (iconCount <= 0) {
                runCatching { dst.delete() }
                sendJson(JSONObject().apply {
                    put("type", "pack_ack")
                    put("ok", false)
                    put("message", "压缩包未包含有效 PNG/WebP 图标")
                })
                return
            }
            KeyMap.registerCustomPackApp(this, packId, packName, iconCount, activate = activate)
            OrbitIconPack.invalidateCustomPackCache(packId)
            sendJson(buildFullStateJson("已安装「$packName」（$iconCount 枚图标）并生效"))
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            sendJson(JSONObject().apply {
                put("type", "pack_ack")
                put("ok", false)
                put("message", "接收图标包失败：${t.message ?: t}")
            })
        }
    }

    private fun buildFullStateJson(toastMsg: String? = null): JSONObject {
        val appsArr = JSONArray()
        for (a in Apps.launchableEntries(this, includeSelf = true)) {
            appsArr.put(JSONObject().apply {
                put("pkg", a.packageName)
                put("label", a.label)
            })
        }
        val pinnedArr = JSONArray()
        for (p in Apps.getPinnedPackages(this)) pinnedArr.put(p)

        val builtinPacksArr = JSONArray()
        for (bp in WatchThemeIcons.availableBuiltinPacks(this)) {
            builtinPacksArr.put(JSONObject().apply {
                put("id", bp.id)
                put("name", bp.name)
                put("subtitle", bp.subtitle)
            })
        }

        return JSONObject().apply {
            put("type", "state")
            if (!toastMsg.isNullOrBlank()) put("toast", toastMsg)
            put("watchModel", Build.MODEL)
            put("moduleActive", WatchTweaksStatus.isModuleActive())
            put("launcherEnabled", KeyMap.isFeatureEnabledApp(this@WatchTweaksLinkService, KeyMap.KEY_HARMONY_LAUNCHER, true))
            put("quickBarEnabled", KeyMap.isFeatureEnabledApp(this@WatchTweaksLinkService, KeyMap.KEY_HARMONY_QUICKBAR, true))
            put("activePack", KeyMap.getActiveIconPackApp(this@WatchTweaksLinkService))
            put("layout", KeyMap.getLauncherLayoutApp(this@WatchTweaksLinkService).code)
            put("showLabels", KeyMap.isLauncherShowLabelsApp(this@WatchTweaksLinkService))
            put("bgColor", KeyMap.getLauncherBgColorApp(this@WatchTweaksLinkService))
            put("autoAdaptIcons", KeyMap.isAutoAdaptIconsApp(this@WatchTweaksLinkService))
            put("streamLightAnim", KeyMap.isStreamLightAnimEnabledApp(this@WatchTweaksLinkService))
            put("streamLightPosY", KeyMap.getStreamLightPosYApp(this@WatchTweaksLinkService).toDouble())
            put("streamLightFollowKey", KeyMap.isStreamLightFollowKeyApp(this@WatchTweaksLinkService))
            put("streamLightAutoSpeed", KeyMap.isStreamLightAutoSpeedApp(this@WatchTweaksLinkService))
            put("streamLightDurationMs", KeyMap.getStreamLightDurationMsApp(this@WatchTweaksLinkService))
            put("gesture3pEnabled", KeyMap.isThirdPartyGestureEnabledApp(this@WatchTweaksLinkService))
            put("gesture3pPkgs", JSONArray(KeyMap.getThirdPartyGesturePkgsApp(this@WatchTweaksLinkService).toList()))
            put("cloudWristBezelVolume", KeyMap.isCloudWristBezelVolumeEnabledApp(this@WatchTweaksLinkService))
            put("blur", KeyMap.isLauncherBlurEnabledApp(this@WatchTweaksLinkService))
            put("rotaryHaptic", KeyMap.getRotaryHapticApp(this@WatchTweaksLinkService).code)
            put("engineEnabled", KeyMap.isEngineEnabledApp(this@WatchTweaksLinkService))
            put("delaySingle", KeyMap.isDelaySingleEnabledApp(this@WatchTweaksLinkService))
            put("tapWindowMs", KeyMap.tapWindowMsApp(this@WatchTweaksLinkService))
            put("sidebarDismissKey", KeyMap.getSidebarDismissKeyApp(this@WatchTweaksLinkService).code)
            put("sidebarAutoUgs", KeyMap.isSidebarAutoUniversalGesturesApp(this@WatchTweaksLinkService))
            put("beanPodGestureMap", KeyMap.getBeanPodGestureMapJsonApp(this@WatchTweaksLinkService))
            put("gestureConflictPolicy", KeyMap.getGestureConflictPolicyApp(this@WatchTweaksLinkService).code)
            put("gestureConflictRules", KeyMap.getConflictRulesJsonApp(this@WatchTweaksLinkService))
            put("systemUgsActive", KeyMap.isSystemUniversalGesturesActive(this@WatchTweaksLinkService))
            put("customIconsJson", KeyMap.getCustomIconsJsonApp(this@WatchTweaksLinkService))
            put("keymapJson", KeyMap.exportToJson(this@WatchTweaksLinkService))
            put("customPacksJson", KeyMap.getCustomPacksJsonApp(this@WatchTweaksLinkService))
            put("builtinPacks", builtinPacksArr)
            put("pinnedApps", pinnedArr)
            put("installedApps", appsArr)
        }
    }

    private fun sendJson(obj: JSONObject) {
        val out = activeOut ?: return
        val bytes = obj.toString().toByteArray(Charsets.UTF_8)
        synchronized(sendLock) {
            try {
                out.writeInt(1 + bytes.size)
                out.writeByte(TYPE_JSON)
                out.write(bytes)
                out.flush()
            } catch (t: Throwable) {
                Log.w(TAG, "sendJson failed: $t")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun isPhoneCandidate(dev: BluetoothDevice, lastPhoneMac: String?): Boolean {
        val major = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
        // 明确排除耳机/音箱/音频、外设、穿戴设备、健康设备、玩具、图像设备
        if (major != null && major != BluetoothClass.Device.Major.PHONE) {
            if (major == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                major == BluetoothClass.Device.Major.WEARABLE ||
                major == BluetoothClass.Device.Major.PERIPHERAL ||
                major == BluetoothClass.Device.Major.HEALTH ||
                major == BluetoothClass.Device.Major.IMAGING ||
                major == BluetoothClass.Device.Major.TOY
            ) {
                return false
            }
            // 非 PHONE 类别一律拒绝，除非是历史成功直连过的手机 MAC 且名称不是耳机
            if (lastPhoneMac.isNullOrBlank() || !dev.address.equals(lastPhoneMac, ignoreCase = true)) {
                return false
            }
        }
        val nameLower = runCatching { dev.name }.getOrNull().orEmpty().lowercase()
        val nonPhoneHints = listOf(
            "buds", "airpod", "earbud", "headset", "headphone", "freebuds",
            "enco", "pods", "tws", "speaker", "soundbar", "watch", "band", "earphone", "耳机", "音箱", "手环"
        )
        if (nonPhoneHints.any { nameLower.contains(it) }) return false
        return major == BluetoothClass.Device.Major.PHONE ||
            (!lastPhoneMac.isNullOrBlank() && dev.address.equals(lastPhoneMac, ignoreCase = true))
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val mgr = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return mgr?.adapter
    }

    private fun closeSocketQuietly() {
        activeOut = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { activeSocket?.close() }
        activeSocket = null
    }

    private fun updateStatus(connected: Boolean, msg: String) {
        isConnected = connected
        statusText = msg
        startForegroundSafe(msg)
    }

    companion object {
        private const val TAG = "WatchTweaks/BTLink"
        private const val CHANNEL_ID = "watchtweaks_bt_link"
        private const val NOTIF_ID = 7102
        const val ACTION_STOP = "dev.watchtweaks.ACTION_STOP_LINK"
        const val ACTION_WAKE_PUSH = "dev.watchtweaks.ACTION_WAKE_PUSH"

        /** WatchTweaks 专属独立蓝牙 SPP UUID（不与 WatchBetter 冲突） */
        val SERVICE_UUID: UUID = UUID.fromString("d8b41c30-7a92-4e11-8c3e-52f91a04b617")
        const val TYPE_JSON = 1
        const val TYPE_PACK_ZIP = 2
        private const val MAX_FRAME_BYTES = 24 * 1024 * 1024 // 最大支持 24MB 图标包 ZIP

        @Volatile private var activeInstance: WatchTweaksLinkService? = null
        @Volatile var isConnected: Boolean = false
        @Volatile var statusText: String = "未启动直连"

        fun start(context: Context) {
            val intent = Intent(context, WatchTweaksLinkService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, WatchTweaksLinkService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }

        /** 将手势冲突即时决策推送至手机伴侣端，支持用户在手机通知栏或 App 内直接选定 */
        fun pushConflictPrompt(
            context: Context,
            requestId: String,
            gestureCode: String,
            gestureLabel: String,
            conflictReason: String,
            actionId: String,
            actionLabel: String
        ) {
            val payload = JSONObject().apply {
                put("type", "conflict_prompt")
                put("requestId", requestId)
                put("gestureCode", gestureCode)
                put("gestureLabel", gestureLabel)
                put("conflictReason", conflictReason)
                put("actionId", actionId)
                put("actionLabel", actionLabel)
                put("timeoutSec", 15)
            }
            val inst = activeInstance
            if (inst != null && inst.activeOut != null) {
                Thread { inst.sendJson(payload) }.start()
            } else {
                // 唤醒服务并尝试重连后补发一次
                runCatching {
                    val wake = Intent(context, WatchTweaksLinkService::class.java).apply { action = ACTION_WAKE_PUSH }
                    if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(wake)
                    else context.startService(wake)
                }
                Thread {
                    val deadline = System.currentTimeMillis() + 3000L
                    while (System.currentTimeMillis() < deadline) {
                        val cur = activeInstance
                        if (cur != null && cur.activeOut != null) {
                            cur.sendJson(payload)
                            break
                        }
                        try { Thread.sleep(150L) } catch (_: InterruptedException) { break }
                    }
                }.start()
            }
        }

        /** 统一落盘并转发冲突决策（手表端点击或手机端回传均走此入口，保证两端同步消退） */
        fun dispatchConflictDecision(context: Context, requestId: String, choice: String, notifyPhone: Boolean) {
            val appCtx = context.applicationContext
            if (choice == "always_system") {
                KeyMap.setGestureConflictPolicy(appCtx, KeyMap.GestureConflictPolicy.SYSTEM_FIRST)
            } else if (choice == "always_custom") {
                KeyMap.setGestureConflictPolicy(appCtx, KeyMap.GestureConflictPolicy.ALWAYS_CUSTOM)
            }
            // 1) 回传 system_server 执行系统原厂或自定义动作
            runCatching {
                val resIntent = Intent(KeyMap.ACTION_CONFLICT_RESULT).apply {
                    setPackage("android")
                    addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    putExtra(KeyMap.EXTRA_CONFLICT_ID, requestId)
                    putExtra(KeyMap.EXTRA_CONFLICT_CHOICE, choice)
                }
                appCtx.sendBroadcast(resIntent)
            }
            // 2) 关闭手表端可能正在显示的决策框
            runCatching {
                val dismiss = Intent(KeyMap.ACTION_CONFLICT_DISMISS).apply {
                    setPackage(appCtx.packageName)
                    putExtra(KeyMap.EXTRA_CONFLICT_ID, requestId)
                }
                appCtx.sendBroadcast(dismiss)
            }
            // 3) 通知手机端消除冲突弹窗/通知横幅并刷新状态
            if (notifyPhone) {
                val inst = activeInstance
                if (inst != null && inst.activeOut != null) {
                    Thread {
                        inst.sendJson(JSONObject().apply {
                            put("type", "conflict_resolved")
                            put("requestId", requestId)
                            put("choice", choice)
                        })
                        if (choice == "always_system" || choice == "always_custom") {
                            inst.sendJson(inst.buildFullStateJson())
                        }
                    }.start()
                }
            }
        }
    }
}
