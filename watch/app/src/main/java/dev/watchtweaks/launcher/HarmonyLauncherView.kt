package dev.watchtweaks.launcher

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import dev.watchtweaks.KeyMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

/**
 * WatchTweaks 1:1 复刻 MeoWearLauncher（妙腕桌面 `s4.h`）高帧率零分配自定义圆屏桌面。
 *
 * 严格满足：
 * 1. **零顶栏、零底栏、零内嵌设置页**：所有设置统一在 WatchTweaks App 或独立手机端完成，桌面本身纯净全屏；
 * 2. **实时透明毛玻璃模糊背景**：不再使用纯黑遮罩盖死底层，与 `HarmonyLauncherHook` 的窗口/GPU 实时模糊协同，
 *    表盘色彩柔和透过磨砂玻璃浮现；
 * 3. **精确复刻 MeoWear 三大单向竖滚模式**（严禁 2D 左右乱滑，无表冠单指顺滑一滑到底）：
 *    - `HONEYCOMB`（默认）：3-4-3-4 交错弧形蜂窝（`s4.h.I` + `s4.h.L` 球面穹顶投影 + 表圈自适应收敛），仅上下竖滚；
 *    - `ICON_TEXT`：3-4-3-4 交错弧形图文（`s4.h.M` 球面穹顶投影 + 图标下方居中应用名），仅上下竖滚；
 *    - `LIST`：大幅度圆弧列表（`x = (|dy|/160)^1.7 * 54 - 134`, `scale = 1.28`，大圆标 + 跟随大弧度文字，无横栏）。
 */
class HarmonyLauncherView(context: Context) : View(context) {

    class AppEntry(
        val id: String,
        val componentName: ComponentName?,
        val label: String,
        val iconDrawable: Drawable?,
        val isSwitcher: Boolean = false
    ) {
        val packageName: String? get() = componentName?.packageName
        val componentKey: String get() = componentName?.flattenToShortString() ?: id

        @Volatile var cachedBitmap: Bitmap? = null
        @Volatile var cachedBitmapGen: Int = -1
        @Volatile var cachedGridLabel: String = ""
        @Volatile var cachedListLabel: String = ""
    }

    var onLaunchApp: ((AppEntry, Rect) -> Unit)? = null
    var onCloseRequested: (() -> Unit)? = null
    var onOrderChanged: ((List<String>) -> Unit)? = null
    var onDeleteOrHideApp: ((AppEntry) -> Unit)? = null
    var onRestoreAppToDesktop: ((AppEntry) -> Unit)? = null
    var onCustomizeIcon: ((AppEntry) -> Unit)? = null

    private var activePackId: String = WatchThemeIcons.PACK_HYPEROS
    private var layoutMode: KeyMap.LauncherLayout = KeyMap.LauncherLayout.HONEYCOMB
    private var showLabels: Boolean = false
    private var customBgColor: Int = 0
    private var temporaryListOverlay: Boolean = false
    private val effectiveLayout: KeyMap.LauncherLayout
        get() = if (temporaryListOverlay) KeyMap.LauncherLayout.LIST else layoutMode
    private var blurEnabled: Boolean = true
    private var radialBottomSwipeListEnabled: Boolean = false

    fun setRadialBottomSwipeListEnabled(enabled: Boolean) {
        radialBottomSwipeListEnabled = enabled
    }
    private var autoCompactEnabled: Boolean = true

    fun setAutoCompactEnabled(enabled: Boolean) {
        if (autoCompactEnabled != enabled) {
            autoCompactEnabled = enabled
            rebuildOrderedApps()
        }
    }
    private var rotaryHaptic: KeyMap.RotaryHaptic = KeyMap.RotaryHaptic.SYSTEM
    private var topAppPackages: List<String> = emptyList()
    private var hiddenAppPackages: Set<String> = emptySet()

    private var rawAppsCache: List<AppEntry> = emptyList()
    private var allListApps: List<AppEntry> = emptyList()
    private var desktopApps: List<AppEntry> = emptyList()
    private var orderedApps: List<AppEntry> = emptyList()

    // 预分配每单元格坐标（归一化 400×400 空间）与命中缓存，零每帧 GC
    private var cellX = FloatArray(128)
    private var cellY = FloatArray(128)
    private var hitCount = 0
    private var hitIdx = IntArray(128)
    private var hitCx = FloatArray(128)
    private var hitCy = FloatArray(128)
    private var hitR = FloatArray(128)
    private var hitRowTop = FloatArray(128)
    private var hitRowBottom = FloatArray(128)
    private var hitRowLeft = FloatArray(128)
    private var hitRowRight = FloatArray(128)

    // 1D 严格垂直滚动物理状态（归一化 400×400 单位）
    private var scrollY = 0f
    private var savedScrollYBeforeList = 0f
    private var targetScrollY: Float? = null
    private var velY = 0f
    private var maxScrollY = 0f
    private var aggCellX = 0f
    private var aggCellY = 0f

    private var pressedIndex = -1
    private var entryProgress = 1f
    private var morphProgress = 1f
    private var lastFrameMs = 0L
    private var animRunning = false
    private var lastLabelLayoutDim = 0
    private var lastHapticRowBucket = Int.MIN_VALUE

    // 长按编辑态（原厂晃动/弹跳 + 右上角删除角标 + 无重影虚线槽位 + 边缘自动滚动 + 快捷浮层）
    private var isEditMode = false
    private var editAnimPhase = 0f
    private var lastSwapAtMs = 0L
    private var draggingAppIndex = -1
    private var dragFingerX = 0f
    private var dragFingerY = 0f
    private var dragMovedSinceLongPress = false
    private var dragHoverTrash = false
    private var dragOrderMutated = false
    private var quickActionAppIndex = -1
    private var badgeHitCount = 0
    private val badgeHitIdx = IntArray(128)
    private val badgeHitCx = FloatArray(128)
    private val badgeHitCy = FloatArray(128)
    private val badgeHitR = FloatArray(128)
    private val doneEditRect = android.graphics.RectF()
    private val trashRect = android.graphics.RectF()
    private val quickChangeIconRect = android.graphics.RectF()
    private val quickRemoveRect = android.graphics.RectF()
    private val dashedSlotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(145, 220, 232, 255)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val deleteBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(240, 229, 57, 53)
    }
    private val deleteBadgeGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }
    private val trashBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trashTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val longPressRunnable = Runnable { triggerLongPressEdit() }
    private val idleAutoSnapRunnable = Runnable { performIdleAutoSnap() }

    private fun cancelIdleAutoSnap() {
        removeCallbacks(idleAutoSnapRunnable)
    }

    private fun scheduleIdleAutoSnap() {
        removeCallbacks(idleAutoSnapRunnable)
        postDelayed(idleAutoSnapRunnable, 2000L)
    }

    /** 2 秒无操作自动归位：清理残留按压/半悬空态，并将偏移平滑对齐到最近整行（彻底消除图标诡异突出） */
    private fun performIdleAutoSnap() {
        if (visibility != VISIBLE || isDragging || draggingAppIndex in orderedApps.indices) return
        pressedIndex = -1
        dragHoverTrash = false
        val clamped = scrollY.coerceIn(0f, maxScrollY)
        if (isEditMode) {
            if (abs(clamped - scrollY) > 0.5f) {
                velY = 0f
                targetScrollY = clamped
                startPhysicsLoop()
            } else {
                invalidate()
            }
            return
        }
        val pitch = when (effectiveLayout) {
            KeyMap.LauncherLayout.RADIAL -> if (showLabels) 126f else 108f
            KeyMap.LauncherLayout.HONEYCOMB -> if (showLabels) 113f else 104f
            KeyMap.LauncherLayout.LIST -> 112f
        }
        val snapped = when {
            maxScrollY <= 0f -> 0f
            clamped <= pitch * 0.35f -> 0f
            clamped >= maxScrollY - pitch * 0.35f -> maxScrollY
            else -> (kotlin.math.round(clamped / pitch) * pitch).coerceIn(0f, maxScrollY)
        }
        if (abs(snapped - scrollY) > 1.5f || scrollY < 0f || scrollY > maxScrollY) {
            velY = 0f
            targetScrollY = snapped
            startPhysicsLoop()
        } else {
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        cancelIdleAutoSnap()
        removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceAtLeast(10f)
    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchY = 0f
    private var isDragging = false
    private var startedAtTopEdge = false
    private var isHorizontalSwipe = false

    private val vibrator: Vibrator? = runCatching {
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }.getOrNull()

    // 复用画笔
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pressRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(175, 255, 255, 255)
    }
    private val iconShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(72, 0, 0, 0)
    }
    private val frostedGlassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val edgeGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(244, 248, 250, 255)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(4f, 0f, 1.5f, Color.argb(170, 0, 0, 0))
    }
    private val listLabelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(248, 252, 253, 255)
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(5f, 0f, 2f, Color.argb(175, 0, 0, 0))
    }
    private val aggregateBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(232, 34, 38, 42)
    }
    private val aggregateStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(46, 255, 255, 255)
    }
    private val aggregateDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val drawDstRect = Rect()
    private val projTmp = FloatArray(4) // [x, y, scale, alpha]
    private val outerTmp = FloatArray(4)

    init {
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        setWillNotDraw(false)
    }

    // ---------- 外部配置接口 ----------

    fun setApps(entries: List<AppEntry>) {
        rawAppsCache = entries.filterNot { it.isSwitcher }
        rebuildOrderedApps()
    }

    fun hasApps(): Boolean = rawAppsCache.isNotEmpty()

    fun onPrepareShow() {
        cancelIdleAutoSnap()
        entryProgress = 0.05f
        pressedIndex = -1
        isEditMode = false
        draggingAppIndex = -1
        quickActionAppIndex = -1
        velY = 0f
        targetScrollY = null
        scrollY = 0f
        if (temporaryListOverlay) {
            temporaryListOverlay = false
            syncActiveOrderedApps()
            rebuildCellCoordinates()
        }
        invalidate()
    }

    fun setActivePackId(packId: String) {
        val clean = WatchThemeIcons.normalizePackId(packId)
        if (activePackId != clean) {
            activePackId = clean
            OrbitIconPack.setActivePackId(clean)
            invalidateIcons()
        }
    }

    fun setLayoutMode(mode: KeyMap.LauncherLayout) {
        if (layoutMode != mode) {
            layoutMode = mode
            temporaryListOverlay = false
            scrollY = 0f
            targetScrollY = null
            velY = 0f
            pressedIndex = -1
            syncActiveOrderedApps()
            rebuildCellCoordinates()
            invalidate()
        }
    }

    fun setBlurEnabled(enabled: Boolean) {
        if (blurEnabled != enabled) {
            blurEnabled = enabled
            invalidate()
        }
    }

    fun setShowLabels(show: Boolean) {
        if (showLabels != show) {
            showLabels = show
            rebuildCellCoordinates()
            invalidate()
        }
    }

    fun setCustomBgColor(colorInt: Int) {
        if (customBgColor != colorInt) {
            customBgColor = colorInt
            invalidate()
        }
    }

    fun setRotaryHaptic(mode: KeyMap.RotaryHaptic) {
        rotaryHaptic = mode
    }

    fun setTopAppPackages(pkgs: List<String>) {
        if (topAppPackages != pkgs) {
            topAppPackages = pkgs
            rebuildOrderedApps()
        }
    }

    fun setHiddenAppPackages(pkgs: Set<String>) {
        if (hiddenAppPackages != pkgs) {
            hiddenAppPackages = pkgs
            rebuildOrderedApps()
        }
    }

    fun invalidateIcons() {
        for (a in orderedApps) {
            a.cachedBitmap = null
            a.cachedBitmapGen = -1
        }
        invalidate()
    }

    fun currentEntryProgress(): Float = entryProgress

    fun setEntryProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        if (abs(p - entryProgress) > 0.002f) {
            entryProgress = p
            invalidate()
        }
    }

    fun onOpened() {
        entryProgress = 1f
        pressedIndex = -1
        velY = 0f
        targetScrollY = null
        scrollY = scrollY.coerceIn(0f, maxScrollY)
        requestFocus()
        invalidate()
    }

    fun onClosed() {
        removeCallbacks(longPressRunnable)
        draggingAppIndex = -1
        quickActionAppIndex = -1
        dragHoverTrash = false
        animRunning = false
        velY = 0f
        targetScrollY = null
        pressedIndex = -1
        scrollY = 0f
        morphProgress = 1f
        isEditMode = false
        if (temporaryListOverlay) {
            temporaryListOverlay = false
            syncActiveOrderedApps()
            rebuildCellCoordinates()
        }
        clearFocus()
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    fun handleBackPress(): Boolean {
        if (quickActionAppIndex >= 0 || draggingAppIndex >= 0) {
            quickActionAppIndex = -1
            draggingAppIndex = -1
            dragHoverTrash = false
            invalidate()
            return true
        }
        if (temporaryListOverlay) {
            temporaryListOverlay = false
            targetScrollY = null
            velY = 0f
            pressedIndex = -1
            morphProgress = 0.08f
            syncActiveOrderedApps()
            rebuildCellCoordinates()
            scrollY = savedScrollYBeforeList.coerceIn(0f, maxScrollY)
            startPhysicsLoop()
            invalidate()
            return true
        }
        return false
    }

    fun onRotaryScroll(delta: Float): Boolean {
        if (abs(delta) < 0.001f || maxScrollY <= 0f) return false
        val step = when (effectiveLayout) {
            KeyMap.LauncherLayout.LIST -> 112f
            KeyMap.LauncherLayout.RADIAL -> 118f
            else -> 96f
        }
        val cur = targetScrollY ?: scrollY
        val next = (cur - delta * step).coerceIn(0f, maxScrollY)
        targetScrollY = next
        velY = 0f
        triggerScrollHaptic(next)
        startPhysicsLoop()
        scheduleIdleAutoSnap()
        return true
    }

    // ---------- 网格构建（1:1 MeoWear s4.h.I） ----------

    private fun syncActiveOrderedApps() {
        orderedApps = if (effectiveLayout == KeyMap.LauncherLayout.LIST) allListApps else desktopApps
        lastLabelLayoutDim = 0
    }

    private fun rebuildOrderedApps() {
        val allBase = rawAppsCache
        // 先跑一次全局 1 对 1 去重分配，保证每个主题图标绝不在多个软件之间重复出现
        OrbitIconPack.assignDistinctThemeIcons(
            context,
            activePackId,
            allBase.map { Triple(it.componentKey, it.packageName, it.label) }
        )
        val sortedAll = if (topAppPackages.isEmpty()) {
            allBase
        } else {
            val orderMap = HashMap<String, Int>(topAppPackages.size * 2)
            topAppPackages.forEachIndexed { idx, pkg -> orderMap[pkg] = idx }
            allBase.sortedWith(
                compareBy<AppEntry> { entry ->
                    val pkg = entry.packageName
                    orderMap[pkg] ?: if (pkg == RECENT_APP_PKG) -1 else Int.MAX_VALUE
                }
            )
        }
        allListApps = sortedAll
        desktopApps = if (autoCompactEnabled) {
            sortedAll.filterNot {
                val pkg = it.packageName
                !pkg.isNullOrBlank() && pkg != RECENT_APP_PKG && pkg in hiddenAppPackages
            }
        } else {
            sortedAll.map { entry ->
                val pkg = entry.packageName
                if (!pkg.isNullOrBlank() && pkg != RECENT_APP_PKG && pkg in hiddenAppPackages) {
                    AppEntry(id = EMPTY_SLOT_ID, componentName = null, label = "", iconDrawable = null)
                } else {
                    entry
                }
            }
        }
        syncActiveOrderedApps()
        for (a in allListApps) {
            a.cachedBitmap = null
            a.cachedBitmapGen = -1
        }
        lastLabelLayoutDim = 0
        rebuildCellCoordinates()
        invalidate()
    }

    private fun ensureCapacity(n: Int) {
        val needed = n + 4
        if (cellX.size < needed) {
            val cap = max(needed, cellX.size * 2)
            cellX = FloatArray(cap)
            cellY = FloatArray(cap)
            hitIdx = IntArray(cap)
            hitCx = FloatArray(cap)
            hitCy = FloatArray(cap)
            hitR = FloatArray(cap)
            hitRowTop = FloatArray(cap)
            hitRowBottom = FloatArray(cap)
            hitRowLeft = FloatArray(cap)
            hitRowRight = FloatArray(cap)
        }
    }

    private fun rebuildCellCoordinates() {
        val n = orderedApps.size
        ensureCapacity(n)
        if (n == 0) {
            maxScrollY = 0f
            scrollY = 0f
            return
        }

        when (effectiveLayout) {
            KeyMap.LauncherLayout.LIST -> {
                // MeoWear LIST 模式：cellX = -134f, cellY = i * 112f - 112f
                for (i in 0 until n) {
                    cellX[i] = -134f
                    cellY[i] = i * 112f - 112f
                }
                val lastY = cellY[n - 1]
                maxScrollY = (lastY - 112f).coerceAtLeast(0f)
            }

            KeyMap.LauncherLayout.RADIAL -> {
                // 1:1 对齐 图1.png 的 6+1 星环聚合布局：
                // 底部始终构成对称 6+1 星环：1(顶) - 2(左上/右上) - 1(正中) - 2(左下/右下) - 1(7彩点应用列表置于 6 点钟正中底部!)
                val colX = if (showLabels) 96f else 92f
                val rowStepY = if (showLabels) 63f else 54f
                val sameColStepY = if (showLabels) 114f else 98f
                val total = n + 1
                val aggSlot = total - 1
                when {
                    n <= 1 -> {
                        cellX[0] = 0f; cellY[0] = -rowStepY
                        aggCellX = 0f; aggCellY = rowStepY
                        maxScrollY = 0f
                    }
                    n == 2 -> {
                        cellX[0] = -colX; cellY[0] = -rowStepY
                        cellX[1] = colX; cellY[1] = -rowStepY
                        aggCellX = 0f; aggCellY = rowStepY
                        maxScrollY = 0f
                    }
                    n == 3 -> {
                        cellX[0] = 0f; cellY[0] = -rowStepY
                        cellX[1] = -colX; cellY[1] = 0f
                        cellX[2] = colX; cellY[2] = 0f
                        aggCellX = 0f; aggCellY = rowStepY
                        maxScrollY = 0f
                    }
                    else -> {
                        // 无空洞对称星环排布：任意 total >= 5 均可严格收束至底部居中 1(AGG)
                        val rowCounts = ArrayList<Int>()
                        var rem = total
                        when (total % 3) {
                            0 -> {
                                // [2, 1, 2, 1, ..., 2, 1(AGG)]
                                while (rem > 0) {
                                    rowCounts.add(2); rem -= 2
                                    rowCounts.add(1); rem -= 1
                                }
                            }
                            1 -> {
                                // [1, 2, 1, 2, ..., 2, 1(AGG)]
                                rowCounts.add(1); rem -= 1
                                while (rem > 0) {
                                    rowCounts.add(2); rem -= 2
                                    rowCounts.add(1); rem -= 1
                                }
                            }
                            else -> {
                                // total % 3 == 2 -> 严格对称 1, 1, 2, 1, ..., 2, 1(AGG)（无拥挤三列行，AGG 永远底部正中）
                                rowCounts.add(1); rem -= 1
                                rowCounts.add(1); rem -= 1
                                while (rem > 0) {
                                    rowCounts.add(2); rem -= 2
                                    rowCounts.add(1); rem -= 1
                                }
                            }
                        }

                        var curY = -2f * rowStepY
                        var slot = 0
                        var appIdx = 0
                        for (row in rowCounts.indices) {
                            if (row > 0) {
                                val sameParity = (rowCounts[row] % 2 == rowCounts[row - 1] % 2)
                                curY += if (sameParity) sameColStepY else rowStepY
                            }
                            val colsInRow = rowCounts[row]
                            val sy = curY
                            for (col in 0 until colsInRow) {
                                val sx = when (colsInRow) {
                                    1 -> 0f
                                    2 -> if (col == 0) -colX else colX
                                    else -> (col - 1) * (colX * 0.94f)
                                }
                                if (slot == aggSlot) {
                                    aggCellX = 0f
                                    aggCellY = sy
                                } else if (appIdx < n) {
                                    cellX[appIdx] = sx
                                    cellY[appIdx] = sy
                                    appIdx++
                                }
                                slot++
                            }
                        }
                        // 让底部最终 6+1 星环的中心应用恰好落在屏幕正中 (dy=0)，顶在12点、7彩点在6点钟
                        val bottomFocusY = if (total >= 7) aggCellY - 2f * rowStepY else aggCellY - rowStepY
                        maxScrollY = bottomFocusY.coerceAtLeast(0f)
                    }
                }
            }

            KeyMap.LauncherLayout.HONEYCOMB -> {
                // 经典紧凑 3-4-3-4 交错弧形蜂窝：将 7 彩点聚合图标嵌入底部区域的 3 列满行正中 (col=1, x=0)，
                // 保持相邻行严格奇偶交替，使聚合图标左右与上下均被应用图标自然环绕
                val isText = showLabels
                val xScale = if (isText) 0.92f else 1f
                val yScale = if (isText) 1.0866f else 1f
                val rawPitchY = 104f
                val rawStepX = 116f
                val total = n + 1
                val rowCounts = ArrayList<Int>()
                var aggRowIdx = 0
                var aggColIdx = 1

                if (total <= 6) {
                    when (total) {
                        2 -> { rowCounts += listOf(1, 1); aggRowIdx = 1; aggColIdx = 0 }
                        3 -> { rowCounts += listOf(3); aggRowIdx = 0; aggColIdx = 1 }
                        4 -> { rowCounts += listOf(1, 3); aggRowIdx = 1; aggColIdx = 1 }
                        5 -> { rowCounts += listOf(2, 3); aggRowIdx = 1; aggColIdx = 1 }
                        else -> { rowCounts += listOf(3, 2, 1); aggRowIdx = 0; aggColIdx = 1 }
                    }
                } else {
                    val q = total / 7
                    when (total % 7) {
                        0 -> {
                            repeat(q) { rowCounts += 3; rowCounts += 4 }
                            aggRowIdx = rowCounts.lastIndex - 1
                        }
                        1 -> {
                            rowCounts += 2
                            repeat(q - 1) { rowCounts += 3; rowCounts += 4 }
                            rowCounts += listOf(3, 2, 1)
                            aggRowIdx = rowCounts.lastIndex - 2
                        }
                        2 -> {
                            repeat(q) { rowCounts += 4; rowCounts += 3 }
                            rowCounts += 2
                            aggRowIdx = rowCounts.lastIndex - 1
                        }
                        3 -> {
                            repeat(q) { rowCounts += 3; rowCounts += 4 }
                            rowCounts += 3
                            aggRowIdx = rowCounts.lastIndex
                        }
                        4 -> {
                            repeat(q) { rowCounts += 4; rowCounts += 3 }
                            rowCounts += 4
                            aggRowIdx = rowCounts.lastIndex - 1
                        }
                        5 -> {
                            repeat(q) { rowCounts += 3; rowCounts += 4 }
                            rowCounts += listOf(3, 2)
                            aggRowIdx = rowCounts.lastIndex - 1
                        }
                        else -> { // r == 6
                            repeat(q) { rowCounts += 3; rowCounts += 4 }
                            rowCounts += listOf(3, 2, 1)
                            aggRowIdx = rowCounts.lastIndex - 2
                        }
                    }
                    aggColIdx = 1
                }

                var appIdx = 0
                for (rowIdx in rowCounts.indices) {
                    val w = rowCounts[rowIdx]
                    val rawY = rowIdx * rawPitchY - rawPitchY
                    for (col in 0 until w) {
                        val rawX = (col - (w - 1) * 0.5f) * rawStepX
                        if (rowIdx == aggRowIdx && col == aggColIdx) {
                            aggCellX = 0f
                            aggCellY = rawY * yScale
                        } else if (appIdx < n) {
                            cellX[appIdx] = rawX * xScale
                            cellY[appIdx] = rawY * yScale
                            appIdx++
                        }
                    }
                }
                val rowsBelowAgg = (rowCounts.lastIndex - aggRowIdx).coerceAtLeast(0)
                val bottomTargetY = when (rowsBelowAgg) {
                    0 -> aggCellY - 64f * yScale
                    1 -> aggCellY + 12f * yScale
                    else -> aggCellY + 52f * yScale
                }
                maxScrollY = bottomTargetY.coerceAtLeast(0f)
            }
        }
        scrollY = scrollY.coerceIn(0f, maxScrollY)
    }

    // ---------- MeoWear s4.h.L / s4.h.M 精确球面穹顶 & 大弧度列表投影 ----------

    private fun smoothstep(edge: Float): Float {
        val t = edge.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * MeoWear `s4.h.L` 精确单向竖滚弧形蜂窝穹顶投影（输出至 `out = [x, y, scale, alpha]`）。
     */
    private fun projectHoneycombCore(
        cxRaw: Float,
        cyRaw: Float,
        curScrollY: Float,
        pitchY: Float,
        maxOuterX: Float,
        out: FloatArray
    ) {
        val dy = cyRaw - curScrollY
        val absY = abs(dy)
        if (absY > pitchY * 2.55f) {
            out[0] = 0f; out[1] = 0f; out[2] = 0f; out[3] = 0f
            return
        }

        val tY = smoothstep((absY - pitchY) / pitchY)
        val normX = min(abs(cxRaw) / maxOuterX, 1f)
        val tX = smoothstep((normX - 1f / 3f) / (2f / 3f))
        val sgnX = sign(cxRaw)
        val sgnY = if (dy >= 0f) 1f else -1f

        val x0 = cxRaw * 0.83f * (1f - 0.40f * tY) - sgnX * 4f * tX * (1f - tY)
        val yRad0 = if (absY <= pitchY) absY else pitchY + 76f * tanh(((absY - pitchY) / 76f).toDouble()).toFloat()
        val y0 = sgnY * yRad0 * (1f - (0.30f - 0.18f * tX) * (1f - 0.75f * tY) * normX * normX)

        val baseScale = if (absY <= pitchY) {
            1.16f - 0.04f * smoothstep(absY / pitchY)
        } else {
            val fall = (1f - (absY - pitchY) / (pitchY * 1.5f)).coerceIn(0f, 1f)
            1.12f * fall.pow(1.6f)
        }
        val edgeLift = baseScale + 0.24f * tY * tY * tY * (1f - smoothstep((absY - pitchY * 2f) / (pitchY * 0.5f)))
        val r0 = hypot(x0, y0)
        val centerBoost = 1f + 0.09f * exp(-((r0 / 80f) * (r0 / 80f)).toDouble()).toFloat()
        val scale = (edgeLift * (1f - (0.12f + 0.13f * tY) * normX * normX) * centerBoost).coerceAtLeast(0f)

        // 3 列行收拢 0.90，4 列行收拢 0.62，呈现紧凑饱满圆屏弧形蜂窝
        val isThreeColRow = abs(cxRaw) < 0.5f || abs(abs(cxRaw) - maxOuterX * (2f / 3f)) < 4f
        val colFactor = if (isThreeColRow) 0.90f else 0.62f
        var x = cxRaw * 0.78f * (1f - (1f - colFactor) * tY) - sgnX * 3.5f * tX * (1f - tY)

        // Hermite Y 样条严格对齐 pitchY（消除硬编码 112f 脱节）
        val yBase = when {
            absY <= pitchY -> absY
            absY <= pitchY * 2f -> {
                val p = (absY - pitchY) / pitchY
                val h = p * p * (3f - 2f * p)
                pitchY + (182f - pitchY) * h
            }
            else -> 182f + 16f * tanh(((absY - pitchY * 2f) / 36f).toDouble()).toFloat()
        }
        val yBow = 1f - ((0.32f - 0.06f * tY) - (0.17f - 0.03f * tY) * tX) * normX * normX
        var y = sgnY * yBase * yBow

        // 圆形表圈边界严格钳位，防止图标被圆屏边缘切掉
        val maxR = (198f - 33.5f * scale).coerceAtLeast(10f)
        val dist = hypot(x, y)
        if (dist > maxR && dist > 0.001f) {
            val k = maxR / dist
            x *= k
            y *= k
        }

        val alpha = (1f - smoothstep((absY - pitchY * 1.95f) / (pitchY * 0.55f))).coerceIn(0f, 1f)
        out[0] = x
        out[1] = y
        out[2] = scale
        out[3] = alpha
    }

    private fun projectHoneycomb(
        cxRaw: Float,
        cyRaw: Float,
        curScrollY: Float,
        pitchY: Float,
        maxOuterX: Float,
        out: FloatArray
    ) {
        projectHoneycombCore(cxRaw, cyRaw, curScrollY, pitchY, maxOuterX, out)
        // MeoWear 精确内列（±62）与外列（±186）等距修正
        val innerColRef = maxOuterX / 3f
        if (abs(abs(cxRaw) - innerColRef) < 4f && out[2] > 0.01f) {
            val sgnX = sign(cxRaw)
            projectHoneycombCore(maxOuterX, cyRaw, curScrollY, pitchY, maxOuterX, outerTmp)
            if (outerTmp[2] > 0.01f) {
                var refinedX = ((out[2] - outerTmp[2]) * 33.5f + outerTmp[0]) * sgnX / 3f
                var y = out[1]
                val maxR = (198f - 33.5f * out[2]).coerceAtLeast(10f)
                val dist = hypot(refinedX, y)
                if (dist > maxR && dist > 0.001f) {
                    val k = maxR / dist
                    refinedX *= k
                    y *= k
                }
                out[0] = refinedX
                out[1] = y
            }
        }
    }

    // ---------- 渲染主循环（60fps 零分配） ----------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val r = min(w, h) * 0.5f
        // 微妙的圆屏边缘玻璃光晕（模拟 MeoWear 磨砂玻璃边框折射感）
        edgeGlowPaint.shader = RadialGradient(
            w * 0.5f,
            h * 0.5f,
            r,
            intArrayOf(
                Color.argb(0, 255, 255, 255),
                Color.argb(0, 255, 255, 255),
                Color.argb(18, 190, 220, 255),
                Color.argb(38, 220, 238, 255)
            ),
            floatArrayOf(0f, 0.84f, 0.96f, 1f),
            Shader.TileMode.CLAMP
        )
        lastLabelLayoutDim = 0
    }

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val minDim = min(w, h)
        val fMin = minDim / 400f
        val cx0 = w * 0.5f
        val cy0 = h * 0.5f

        // 1. 透明磨砂毛玻璃底色 / 自定义背景色（支持酷安暗苔绿、曜石黑等自定义底色）
        val bgAlpha = if (customBgColor != 0) {
            if (blurEnabled) (176f * entryProgress).toInt().coerceIn(0, 192)
            else (242f * entryProgress).toInt().coerceIn(0, 248)
        } else {
            if (blurEnabled) (116f * entryProgress).toInt().coerceIn(0, 140)
            else (214f * entryProgress).toInt().coerceIn(0, 230)
        }
        val bgR = if (customBgColor != 0) Color.red(customBgColor) else 10
        val bgG = if (customBgColor != 0) Color.green(customBgColor) else 14
        val bgB = if (customBgColor != 0) Color.blue(customBgColor) else 22
        frostedGlassPaint.color = Color.argb(bgAlpha, bgR, bgG, bgB)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), frostedGlassPaint)
        if (blurEnabled && entryProgress > 0.08f) {
            edgeGlowPaint.alpha = (255f * entryProgress).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx0, cy0, minDim * 0.5f, edgeGlowPaint)
        }

        // 确保文字省略缓存已按当前屏幕尺寸生成
        ensureLabelCaches(fMin)

        // 上滑跟手入场 + 聚合切换顺滑绽放动效
        val morphEase = 1f - (1f - morphProgress.coerceIn(0f, 1f)).pow(3f)
        val entryScale = (0.88f + 0.12f * entryProgress) * (0.90f + 0.10f * morphEase)
        val entryAlpha = entryProgress.coerceIn(0f, 1f) * (0.35f + 0.65f * morphEase)

        hitCount = 0
        badgeHitCount = 0
        when (effectiveLayout) {
            KeyMap.LauncherLayout.LIST -> drawCurvedList(canvas, cx0, cy0, fMin, entryScale, entryAlpha)
            KeyMap.LauncherLayout.RADIAL -> drawRadialHub(canvas, cx0, cy0, fMin, entryScale, entryAlpha, withLabels = showLabels)
            KeyMap.LauncherLayout.HONEYCOMB -> drawCurvedHoneycomb(canvas, cx0, cy0, fMin, entryScale, entryAlpha, withLabels = showLabels)
        }

        // 长按拖动悬浮图标与顶部红色删除区 / 编辑态完成按钮 / 长按快捷菜单
        drawDragAndQuickActionOverlays(canvas, cx0, cy0, fMin)
    }

    private fun drawEditCornerBadge(canvas: Canvas, iconCx: Float, iconCy: Float, iconR: Float, fMin: Float, appIdx: Int, alphaInt: Int) {
        if (!isEditMode || draggingAppIndex == appIdx || iconR < 16f || alphaInt < 80) return
        if (orderedApps.getOrNull(appIdx)?.packageName == RECENT_APP_PKG) return
        val br = (10.5f * fMin).coerceAtMost(iconR * 0.34f)
        val bx = iconCx + iconR * 0.72f
        val by = iconCy - iconR * 0.72f
        deleteBadgeBgPaint.alpha = (alphaInt * 0.94f).toInt()
        canvas.drawCircle(bx, by, br, deleteBadgeBgPaint)
        deleteBadgeGlyphPaint.alpha = alphaInt
        deleteBadgeGlyphPaint.strokeWidth = (2.2f * fMin).coerceAtLeast(1.8f)
        val barHalf = br * 0.46f
        canvas.drawLine(bx - barHalf, by, bx + barHalf, by, deleteBadgeGlyphPaint)
        if (badgeHitCount < badgeHitIdx.size) {
            val bi = badgeHitCount++
            badgeHitIdx[bi] = appIdx
            badgeHitCx[bi] = bx
            badgeHitCy[bi] = by
            badgeHitR[bi] = max(br * 2.1f, 20f * fMin)
        }
    }

    private fun hitTestEditBadge(x: Float, y: Float): Int {
        if (!isEditMode || badgeHitCount <= 0) return -1
        var best = -1
        var bestD = Float.MAX_VALUE
        for (k in 0 until badgeHitCount) {
            val d = hypot(x - badgeHitCx[k], y - badgeHitCy[k])
            if (d <= badgeHitR[k] && d < bestD) {
                bestD = d
                best = badgeHitIdx[k]
            }
        }
        return best
    }

    private fun exitEditModeAndSave() {
        val wasEdit = isEditMode
        isEditMode = false
        draggingAppIndex = -1
        quickActionAppIndex = -1
        doneEditRect.setEmpty()
        if (wasEdit && dragOrderMutated) {
            val pkgs = orderedApps.mapNotNull { it.packageName }
            topAppPackages = pkgs
            onOrderChanged?.invoke(pkgs)
            dragOrderMutated = false
        }
        invalidate()
    }

    private fun drawDragAndQuickActionOverlays(canvas: Canvas, cx0: Float, cy0: Float, fMin: Float) {
        if (draggingAppIndex in orderedApps.indices) {
            val app = orderedApps[draggingAppIndex]
            val isProtectedRecent = app.packageName == RECENT_APP_PKG
            if (!isProtectedRecent) {
                // 顶部红色毛玻璃删除投放区
                val tw = (if (dragHoverTrash) 166f else 148f) * fMin
                val th = (if (dragHoverTrash) 42f else 36f) * fMin
                val ty = 46f * fMin
                trashRect.set(cx0 - tw * 0.5f, ty - th * 0.5f, cx0 + tw * 0.5f, ty + th * 0.5f)
                trashBgPaint.color = if (dragHoverTrash) Color.argb(242, 239, 68, 68) else Color.argb(210, 185, 28, 28)
                canvas.drawRoundRect(trashRect, th * 0.5f, th * 0.5f, trashBgPaint)
                trashTextPaint.textSize = 14.5f * fMin
                val fm = trashTextPaint.fontMetrics
                canvas.drawText(
                    if (dragHoverTrash) "松手删除 / 隐藏" else "拖至此处删除",
                    cx0,
                    ty - (fm.ascent + fm.descent) * 0.5f,
                    trashTextPaint
                )
            } else {
                trashRect.setEmpty()
            }

            // 跟随手指放大的拖动图标
            val bmp = resolveCachedBitmap(app)
            val r = 44f * fMin
            iconShadowPaint.alpha = 140
            canvas.drawCircle(dragFingerX, dragFingerY + 5f * fMin, r * 1.04f, iconShadowPaint)
            bitmapPaint.alpha = 248
            drawDstRect.set((dragFingerX - r).toInt(), (dragFingerY - r).toInt(), (dragFingerX + r).toInt(), (dragFingerY + r).toInt())
            canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)
            pressRingPaint.strokeWidth = 3f * fMin
            pressRingPaint.alpha = 225
            canvas.drawCircle(dragFingerX, dragFingerY, r + 3f * fMin, pressRingPaint)
            return
        }

        if (quickActionAppIndex in orderedApps.indices) {
            val app = orderedApps[quickActionAppIndex]
            // 半透暗幕 + 居中双按钮编辑胶囊（更换图标 / 隐藏或卸载）
            trashBgPaint.color = Color.argb(185, 6, 10, 16)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), trashBgPaint)

            val bmp = resolveCachedBitmap(app)
            val r = 36f * fMin
            val iconCy = cy0 - 52f * fMin
            bitmapPaint.alpha = 255
            drawDstRect.set((cx0 - r).toInt(), (iconCy - r).toInt(), (cx0 + r).toInt(), (iconCy + r).toInt())
            canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)

            trashTextPaint.textSize = 16.5f * fMin
            canvas.drawText(app.label.take(10), cx0, iconCy + r + 24f * fMin, trashTextPaint)

            val btnW = 130f * fMin
            val btnH = 44f * fMin
            val rowY = cy0 + 42f * fMin
            val isProtectedRecent = app.packageName == RECENT_APP_PKG
            if (isProtectedRecent) {
                quickChangeIconRect.set(cx0 - btnW * 0.65f, rowY - btnH * 0.5f, cx0 + btnW * 0.65f, rowY + btnH * 0.5f)
                quickRemoveRect.setEmpty()
                trashBgPaint.color = Color.argb(235, 37, 99, 235)
                canvas.drawRoundRect(quickChangeIconRect, btnH * 0.5f, btnH * 0.5f, trashBgPaint)
                trashTextPaint.textSize = 14.5f * fMin
                val fm = trashTextPaint.fontMetrics
                val ty = rowY - (fm.ascent + fm.descent) * 0.5f
                canvas.drawText("更换图标", quickChangeIconRect.centerX(), ty, trashTextPaint)
            } else {
                quickChangeIconRect.set(cx0 - btnW - 8f * fMin, rowY - btnH * 0.5f, cx0 - 8f * fMin, rowY + btnH * 0.5f)
                quickRemoveRect.set(cx0 + 8f * fMin, rowY - btnH * 0.5f, cx0 + btnW + 8f * fMin, rowY + btnH * 0.5f)

                trashBgPaint.color = Color.argb(235, 37, 99, 235)
                canvas.drawRoundRect(quickChangeIconRect, btnH * 0.5f, btnH * 0.5f, trashBgPaint)
                trashBgPaint.color = Color.argb(235, 220, 38, 38)
                canvas.drawRoundRect(quickRemoveRect, btnH * 0.5f, btnH * 0.5f, trashBgPaint)

                trashTextPaint.textSize = 14.5f * fMin
                val fm = trashTextPaint.fontMetrics
                val ty = rowY - (fm.ascent + fm.descent) * 0.5f
                canvas.drawText("更换图标", quickChangeIconRect.centerX(), ty, trashTextPaint)
                canvas.drawText("卸载/隐藏", quickRemoveRect.centerX(), ty, trashTextPaint)
            }
        }
        if (isEditMode && quickActionAppIndex !in orderedApps.indices) {
            val dw = 92f * fMin
            val dh = 32f * fMin
            val dy = 28f * fMin
            doneEditRect.set(cx0 - dw * 0.5f, dy - dh * 0.5f, cx0 + dw * 0.5f, dy + dh * 0.5f)
            trashBgPaint.color = Color.argb(232, 42, 108, 255)
            canvas.drawRoundRect(doneEditRect, dh * 0.5f, dh * 0.5f, trashBgPaint)
            trashTextPaint.textSize = 13.5f * fMin
            val fm = trashTextPaint.fontMetrics
            canvas.drawText("完成", cx0, dy - (fm.ascent + fm.descent) * 0.5f, trashTextPaint)
        } else {
            doneEditRect.setEmpty()
        }
    }

    private fun triggerLongPressEdit() {
        if (isDragging || pressedIndex < 0 || pressedIndex == HIT_AGGREGATE || pressedIndex !in orderedApps.indices) return
        val entry = orderedApps[pressedIndex]
        if (entry.id == EMPTY_SLOT_ID) return
        if (effectiveLayout == KeyMap.LauncherLayout.LIST) {
            pressedIndex = -1
            performLongPressHaptic()
            val pkg = entry.packageName
            if (!pkg.isNullOrBlank() && pkg in hiddenAppPackages) {
                onRestoreAppToDesktop?.invoke(entry)
            } else {
                android.widget.Toast.makeText(context, "「${entry.label}」已在桌面", android.widget.Toast.LENGTH_SHORT).show()
            }
            invalidate()
            return
        }
        isEditMode = true
        draggingAppIndex = pressedIndex
        dragFingerX = downX
        dragFingerY = downY
        dragMovedSinceLongPress = false
        dragHoverTrash = false
        pressedIndex = -1
        performLongPressHaptic()
        startPhysicsLoop()
        invalidate()
    }

    private fun performLongPressHaptic() {
        val vib = vibrator
        if (vib != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) {
                    vib.vibrate(VibrationEffect.createOneShot(32L, 210))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(32L)
                }
            }
        } else {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    /**
     * 全应用无缝连续 1-2-1-2 交错三列 6+1 圆环桌面：
     * 所有应用连贯向下滑动，表圈边缘柔和缩放收敛；滑到最底部时在 6 点钟位自然浮现 7 彩点聚合图标。
     */
    private fun drawRadialHub(
        canvas: Canvas,
        cx0: Float,
        cy0: Float,
        fMin: Float,
        entryScale: Float,
        entryAlpha: Float,
        withLabels: Boolean
    ) {
        val n = orderedApps.size
        // 缩小 1/8 环距后的紧凑 6+1 星环，图标饱满不重叠
        val baseIconR = if (withLabels) 35.5f else 39.5f
        gridLabelPaint.textSize = 13.0f * fMin
        val fm = gridLabelPaint.fontMetrics
        val labelOffsetFromBottom = -fm.ascent + 2.5f * fMin

        for (i in 0 until n) {
            if (orderedApps[i].id == EMPTY_SLOT_ID) continue
            val dy = cellY[i] - scrollY
            var dx = cellX[i]
            if (abs(dy) > 224f) continue
            val rawDist = hypot(dx, dy)
            val fade = (1f - smoothstep((rawDist - 146f) / 64f)).coerceIn(0f, 1f) * entryAlpha
            if (fade < 0.03f) continue

            val edgeScale = 0.72f + 0.28f * (1f - smoothstep((rawDist - 114f) / 86f))
            val centerBoost = 1f + 0.05f * exp(-((rawDist / 56f) * (rawDist / 56f)).toDouble()).toFloat()
            val scale = edgeScale * centerBoost * entryScale

            var py = dy
            val maxR = (195f - baseIconR * scale).coerceAtLeast(16f)
            if (rawDist > maxR && rawDist > 0.001f) {
                val k = maxR / rawDist
                dx *= k
                py *= k
            }

            val sx = cx0 + dx * fMin * entryScale
            val bounceDy = if (isEditMode && i != draggingAppIndex) (sin(editAnimPhase * 12f + i * 0.85f) * 2.1f * fMin) else 0f
            val sy = cy0 + py * fMin * entryScale + bounceDy
            val pressMul = if (i == pressedIndex) 0.90f else 1f
            val r = baseIconR * fMin * scale * pressMul
            if (r < 6f) continue

            val alphaInt = (fade * 255f).toInt().coerceIn(0, 255)
            if (i == draggingAppIndex) {
                // 原厂虚线落点占位圈（消除拖起时的原位重影）
                dashedSlotPaint.strokeWidth = 2.2f * fMin
                dashedSlotPaint.alpha = (alphaInt * 0.65f).toInt()
                canvas.drawCircle(sx, sy, r * 0.94f, dashedSlotPaint)
            } else {
                val app = orderedApps[i]
                val bmp = resolveCachedBitmap(app)

                iconShadowPaint.alpha = (alphaInt * 0.28f).toInt()
                canvas.drawCircle(sx, sy + 2.4f * fMin, r * 0.98f, iconShadowPaint)

                bitmapPaint.alpha = alphaInt
                drawDstRect.set((sx - r).toInt(), (sy - r).toInt(), (sx + r).toInt(), (sy + r).toInt())
                if (isEditMode) {
                    val deg = sin(editAnimPhase * 14f + i * 1.15f) * 2.2f
                    canvas.save()
                    canvas.rotate(deg, sx, sy)
                    canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)
                    canvas.restore()
                } else {
                    canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)
                }

                if (i == pressedIndex) {
                    pressRingPaint.strokeWidth = 2.6f * fMin
                    pressRingPaint.alpha = (alphaInt * 0.82f).toInt()
                    canvas.drawCircle(sx, sy, r + 2.2f * fMin, pressRingPaint)
                }

                drawEditCornerBadge(canvas, sx, sy, r, fMin, i, alphaInt)

                if (withLabels && scale > 0.55f) {
                    val labelAlpha = (alphaInt * smoothstep((scale - 0.55f) / 0.30f)).toInt().coerceIn(0, 255)
                    if (labelAlpha > 14) {
                        gridLabelPaint.alpha = labelAlpha
                        canvas.drawText(app.cachedGridLabel, sx, sy + r + labelOffsetFromBottom, gridLabelPaint)
                    }
                }
            }

            if (hitCount < hitIdx.size) {
                val hi = hitCount++
                hitIdx[hi] = i
                hitCx[hi] = sx
                hitCy[hi] = sy
                hitR[hi] = max(r * 1.12f, 26f * fMin)
            }
        }

        // 7 彩点聚合图标混排在普通网格最底部（滑到底部即可点击直达大弧度列表）
        if (n > 0) {
            val aggDy = aggCellY - scrollY
            if (abs(aggDy) <= 224f) {
                var adx = aggCellX
                var ady = aggDy
                val aggDist = hypot(adx, ady)
                val aggFade = (1f - smoothstep((aggDist - 146f) / 64f)).coerceIn(0f, 1f) * entryAlpha
                if (aggFade >= 0.04f) {
                    val aggCenterBoost = 1f + 0.05f * exp(-((aggDist / 56f) * (aggDist / 56f)).toDouble()).toFloat()
                    val aggScale = (0.72f + 0.28f * (1f - smoothstep((aggDist - 114f) / 86f))) * aggCenterBoost * entryScale
                    val maxR = (195f - baseIconR * aggScale).coerceAtLeast(16f)
                    if (aggDist > maxR && aggDist > 0.001f) {
                        val k = maxR / aggDist
                        adx *= k
                        ady *= k
                    }
                    val aggSx = cx0 + adx * fMin * entryScale
                    val aggSy = cy0 + ady * fMin * entryScale
                    val aggR = baseIconR * fMin * aggScale
                    drawAggregateButton(canvas, aggSx, aggSy, aggR, fMin, aggFade)
                    if (withLabels && aggScale > 0.55f) {
                        val labelAlpha = ((aggFade * 255f) * smoothstep((aggScale - 0.55f) / 0.30f)).toInt().coerceIn(0, 255)
                        if (labelAlpha > 14) {
                            gridLabelPaint.alpha = labelAlpha
                            canvas.drawText("应用列表", aggSx, aggSy + aggR + labelOffsetFromBottom, gridLabelPaint)
                        }
                    }
                }
            }
        }
    }

    /**
     * 底部 7 彩点聚合按钮（1:1 复刻参考图 6 点钟暗灰圆盘 + 中心蓝点 + 外圈 6 彩点花簇）：
     * 出现在除「大弧度列表」外的每一种桌面布局下方，点击直达大弧度列表，按返回键回到主布局！
     */
    private fun drawAggregateButton(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        fMin: Float,
        entryAlpha: Float
    ) {
        if (radius < 10f || entryAlpha < 0.05f) return
        val pressMul = if (pressedIndex == HIT_AGGREGATE) 0.90f else 1f
        val r = radius * pressMul
        val alphaInt = (entryAlpha * 255f).toInt().coerceIn(0, 255)

        iconShadowPaint.alpha = (alphaInt * 0.42f).toInt()
        canvas.drawCircle(cx, cy + 2.5f * fMin, r * 1.02f, iconShadowPaint)

        aggregateBgPaint.alpha = (alphaInt * 0.92f).toInt()
        canvas.drawCircle(cx, cy, r, aggregateBgPaint)

        aggregateStrokePaint.strokeWidth = 1.4f * fMin
        aggregateStrokePaint.alpha = (alphaInt * 0.24f).toInt()
        canvas.drawCircle(cx, cy, r - 0.7f * fMin, aggregateStrokePaint)

        // 7 枚彩色小圆点（中心 1 枚天蓝 + 外圈 6 枚：红/橙/紫/白/绿/黄绿，严格对齐参考图）
        val dotR = r * 0.165f
        val orbitR = r * 0.485f
        aggregateDotPaint.color = Color.argb(alphaInt, 90, 162, 255)
        canvas.drawCircle(cx, cy, dotR, aggregateDotPaint)

        val ringColors = intArrayOf(
            Color.rgb(240, 70, 93),   // 12 点 珊瑚红
            Color.rgb(247, 148, 59),  // 2 点 暖橙
            Color.rgb(157, 124, 247), // 4 点 薰衣草紫
            Color.rgb(255, 255, 255), // 6 点 纯白
            Color.rgb(91, 214, 116),  // 8 点 翡翠绿
            Color.rgb(197, 235, 69)   // 10 点 柠黄绿
        )
        for (k in 0 until 6) {
            val rad = (-90.0 + k * 60.0) * PI / 180.0
            val dx = (cos(rad) * orbitR).toFloat()
            val dy = (sin(rad) * orbitR).toFloat()
            val c = ringColors[k]
            aggregateDotPaint.color = Color.argb(alphaInt, Color.red(c), Color.green(c), Color.blue(c))
            canvas.drawCircle(cx + dx, cy + dy, dotR, aggregateDotPaint)
        }

        if (pressedIndex == HIT_AGGREGATE) {
            pressRingPaint.strokeWidth = 2.4f * fMin
            pressRingPaint.alpha = (alphaInt * 0.85f).toInt()
            canvas.drawCircle(cx, cy, r + 2f * fMin, pressRingPaint)
        }

        // 嵌入星环/蜂窝网格后，聚合图标与周边应用使用同等命中半径参与最近中心竞争，绝不抢占邻近图标点击
        if (hitCount < hitIdx.size) {
            val hi = hitCount++
            hitIdx[hi] = HIT_AGGREGATE
            hitCx[hi] = cx
            hitCy[hi] = cy
            hitR[hi] = max(r * 1.04f, 24f * fMin)
        }
    }

    private fun drawCurvedHoneycomb(
        canvas: Canvas,
        cx0: Float,
        cy0: Float,
        fMin: Float,
        entryScale: Float,
        entryAlpha: Float,
        withLabels: Boolean
    ) {
        val n = orderedApps.size
        val pitchY = if (withLabels) 113f else 104f
        val maxOuterX = if (withLabels) 160.08f else 174f
        val iconScaleFactor = if (withLabels) 0.85f else 1.0f
        // 恢复经典紧凑三四蜂窝饱满图标尺寸
        val baseIconRadius = 33.5f * fMin

        gridLabelPaint.textSize = 13.0f * fMin
        val fm = gridLabelPaint.fontMetrics
        val labelOffsetFromBottom = -fm.ascent + 2.5f * fMin

        for (i in 0 until n) {
            if (orderedApps[i].id == EMPTY_SLOT_ID) continue
            projectHoneycomb(cellX[i], cellY[i], scrollY, pitchY, maxOuterX, projTmp)
            val s = projTmp[2]
            val a = projTmp[3] * entryAlpha
            if (s < 0.08f || a < 0.02f) continue

            val sx = cx0 + projTmp[0] * fMin * entryScale
            val bounceDy = if (isEditMode && i != draggingAppIndex) (sin(editAnimPhase * 12f + i * 0.85f) * 2.0f * fMin) else 0f
            val sy = cy0 + projTmp[1] * fMin * entryScale + bounceDy
            val pressMul = if (i == pressedIndex) 0.90f else 1f
            val r = baseIconRadius * s * iconScaleFactor * entryScale * pressMul
            if (r < 4f) continue

            val alphaInt = (a * 255f).toInt().coerceIn(0, 255)
            if (i == draggingAppIndex) {
                dashedSlotPaint.strokeWidth = 2.2f * fMin
                dashedSlotPaint.alpha = (alphaInt * 0.65f).toInt()
                canvas.drawCircle(sx, sy, r * 0.94f, dashedSlotPaint)
            } else {
                val app = orderedApps[i]
                val bmp = resolveCachedBitmap(app)

                iconShadowPaint.alpha = (alphaInt * 0.28f).toInt()
                canvas.drawCircle(sx, sy + 2.4f * fMin, r * 0.98f, iconShadowPaint)

                bitmapPaint.alpha = alphaInt
                drawDstRect.set(
                    (sx - r).toInt(),
                    (sy - r).toInt(),
                    (sx + r).toInt(),
                    (sy + r).toInt()
                )
                if (isEditMode) {
                    val deg = sin(editAnimPhase * 14f + i * 1.15f) * 2.2f
                    canvas.save()
                    canvas.rotate(deg, sx, sy)
                    canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)
                    canvas.restore()
                } else {
                    canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)
                }

                if (i == pressedIndex) {
                    pressRingPaint.strokeWidth = 2.6f * fMin
                    pressRingPaint.alpha = (alphaInt * 0.78f).toInt()
                    canvas.drawCircle(sx, sy, r + 2f * fMin, pressRingPaint)
                }

                drawEditCornerBadge(canvas, sx, sy, r, fMin, i, alphaInt)

                if (withLabels && s > 0.42f) {
                    val labelAlpha = (alphaInt * smoothstep((s - 0.42f) / 0.35f)).toInt().coerceIn(0, 255)
                    if (labelAlpha > 14) {
                        gridLabelPaint.alpha = labelAlpha
                        canvas.drawText(app.cachedGridLabel, sx, sy + r + labelOffsetFromBottom, gridLabelPaint)
                    }
                }
            }

            val hi = hitCount++
            hitIdx[hi] = i
            hitCx[hi] = sx
            hitCy[hi] = sy
            hitR[hi] = max(r * 1.18f, 24f * fMin)
        }

        // 7 彩点聚合按钮作为列表最底部的一项随滚动自然出现，滑到底即可点击切入大弧度列表
        if (n > 0) {
            projectHoneycomb(aggCellX, aggCellY, scrollY, pitchY, maxOuterX, projTmp)
            val s = projTmp[2]
            val a = projTmp[3] * entryAlpha
            if (s >= 0.08f && a >= 0.03f) {
                val sx = cx0 + projTmp[0] * fMin * entryScale
                val sy = cy0 + projTmp[1] * fMin * entryScale
                val r = baseIconRadius * s * iconScaleFactor * entryScale
                if (r >= 8f) {
                    drawAggregateButton(canvas, sx, sy, r, fMin, a)
                    if (withLabels && s > 0.42f) {
                        val labelAlpha = ((a * 255f) * smoothstep((s - 0.42f) / 0.35f)).toInt().coerceIn(0, 255)
                        if (labelAlpha > 14) {
                            gridLabelPaint.alpha = labelAlpha
                            canvas.drawText("应用列表", sx, sy + r + labelOffsetFromBottom, gridLabelPaint)
                        }
                    }
                }
            }
        }
    }

    /**
     * 1:1 复刻 MeoWear `s4.h.M` 大幅度圆弧列表（无任何顶部/底部横栏，实时毛玻璃背景）：
     * - `x = (|dy| / 160)^1.7 * 54 - 134`
     * - `scale = 1.28`（中心特大圆标，上下边缘丝滑渐变淡出）
     * - 右侧大号应用名严格随圆标大弧度右弯排布。
     */
    private fun drawCurvedList(
        canvas: Canvas,
        cx0: Float,
        cy0: Float,
        fMin: Float,
        entryScale: Float,
        entryAlpha: Float
    ) {
        val n = orderedApps.size
        val baseIconRadius = 35f * fMin
        listLabelPaint.textSize = 21.5f * fMin
        val fm = listLabelPaint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) * 0.5f

        for (i in 0 until n) {
            if (orderedApps[i].id == EMPTY_SLOT_ID) continue
            val dy = cellY[i] - scrollY
            val absY = abs(dy)
            if (absY > 248f) continue

            // MeoWear 精确大弧度曲线：(absY / 160)^1.7 * 54 - 134
            val curveX = (absY / 160f).pow(1.7f) * 54f - 134f
            val edgeTaper = 1f - 0.16f * (absY / 245f).pow(2.2f)
            val scale = 1.28f * edgeTaper
            val alpha = (1f - smoothstep((absY - 165f) / 78f)).coerceIn(0f, 1f) * entryAlpha
            if (alpha < 0.02f) continue

            val sx = cx0 + curveX * fMin * entryScale
            val sy = cy0 + dy * fMin * entryScale
            val pressMul = if (i == pressedIndex) 0.92f else 1f
            val r = baseIconRadius * scale * entryScale * pressMul

            val app = orderedApps[i]
            val bmp = resolveCachedBitmap(app)
            val alphaInt = (alpha * 255f).toInt().coerceIn(0, 255)

            iconShadowPaint.alpha = (alphaInt * 0.30f).toInt()
            canvas.drawCircle(sx, sy + 2.6f * fMin, r * 0.98f, iconShadowPaint)

            bitmapPaint.alpha = alphaInt
            drawDstRect.set(
                (sx - r).toInt(),
                (sy - r).toInt(),
                (sx + r).toInt(),
                (sy + r).toInt()
            )
            canvas.drawBitmap(bmp, null, drawDstRect, bitmapPaint)

            if (i == pressedIndex) {
                pressRingPaint.strokeWidth = 2.6f * fMin
                pressRingPaint.alpha = (alphaInt * 0.80f).toInt()
                canvas.drawCircle(sx, sy, r + 2.2f * fMin, pressRingPaint)
            }

            // 右侧文字与大弧度圆标严格对齐
            val textX = sx + r + 18f * fMin
            listLabelPaint.alpha = alphaInt
            canvas.drawText(app.cachedListLabel.ifEmpty { app.label }, textX, sy + baselineOffset, listLabelPaint)

            val hi = hitCount++
            hitIdx[hi] = i
            hitCx[hi] = sx
            hitCy[hi] = sy
            hitR[hi] = r
            hitRowLeft[hi] = sx - r - 12f * fMin
            hitRowRight[hi] = cx0 + 185f * fMin
            hitRowTop[hi] = sy - 52f * fMin
            hitRowBottom[hi] = sy + 52f * fMin
        }
    }

    private fun resolveCachedBitmap(app: AppEntry): Bitmap {
        val gen = OrbitIconPack.getCacheGeneration()
        val cached = app.cachedBitmap
        if (cached != null && !cached.isRecycled && app.cachedBitmapGen == gen) {
            return cached
        }
        val bmp = OrbitIconPack.getIconBitmap(
            ctx = context,
            packageName = app.packageName,
            componentKey = app.componentKey,
            label = app.label,
            fallbackDrawable = app.iconDrawable,
            useOrbitPack = activePackId != WatchThemeIcons.PACK_NATIVE,
            packIdOverride = activePackId
        )
        app.cachedBitmap = bmp
        app.cachedBitmapGen = gen
        return bmp
    }

    private fun ensureLabelCaches(fMin: Float) {
        val dim = min(width, height)
        if (dim <= 0 || dim == lastLabelLayoutDim) return
        lastLabelLayoutDim = dim
        gridLabelPaint.textSize = 13.2f * fMin
        listLabelPaint.textSize = 21.5f * fMin
        val maxGridW = 92f * fMin
        val maxListW = 205f * fMin
        for (a in allListApps) {
            a.cachedGridLabel = TextUtils.ellipsize(a.label, gridLabelPaint, maxGridW, TextUtils.TruncateAt.END).toString()
            a.cachedListLabel = TextUtils.ellipsize(a.label, listLabelPaint, maxListW, TextUtils.TruncateAt.END).toString()
        }
        for (a in orderedApps) {
            if (a.cachedGridLabel.isEmpty() && a.label.isNotEmpty()) {
                a.cachedGridLabel = TextUtils.ellipsize(a.label, gridLabelPaint, maxGridW, TextUtils.TruncateAt.END).toString()
            }
            if (a.cachedListLabel.isEmpty() && a.label.isNotEmpty()) {
                a.cachedListLabel = TextUtils.ellipsize(a.label, listLabelPaint, maxListW, TextUtils.TruncateAt.END).toString()
            }
        }
    }

    // ---------- 严格 1D 垂直触摸与惯性回弹物理 ----------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (visibility != VISIBLE || entryProgress < 0.15f) {
            parent?.requestDisallowInterceptTouchEvent(false)
            return false
        }
        val fMin = (min(width, height).coerceAtLeast(1)) / 400f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelIdleAutoSnap()
                parent?.requestDisallowInterceptTouchEvent(true)
                removeCallbacks(longPressRunnable)
                if (quickActionAppIndex in orderedApps.indices) {
                    val target = orderedApps[quickActionAppIndex]
                    when {
                        quickChangeIconRect.contains(event.x, event.y) -> {
                            quickActionAppIndex = -1
                            performTapHaptic()
                            invalidate()
                            onCustomizeIcon?.invoke(target)
                        }
                        !quickRemoveRect.isEmpty && quickRemoveRect.contains(event.x, event.y) -> {
                            quickActionAppIndex = -1
                            performTapHaptic()
                            invalidate()
                            if (target.packageName != RECENT_APP_PKG) {
                                onDeleteOrHideApp?.invoke(target)
                            }
                        }
                        else -> {
                            quickActionAppIndex = -1
                            invalidate()
                        }
                    }
                    return true
                }
                downX = event.x
                downY = event.y
                lastTouchY = event.y
                isDragging = false
                isHorizontalSwipe = false
                startedAtTopEdge = height > 0 && downY <= height * 0.24f
                targetScrollY = null
                velY = 0f
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }

                if (isEditMode) {
                    if (!doneEditRect.isEmpty && doneEditRect.contains(event.x, event.y)) {
                        performTapHaptic()
                        exitEditModeAndSave()
                        return true
                    }
                    val badgeAppIdx = hitTestEditBadge(event.x, event.y)
                    if (badgeAppIdx in orderedApps.indices) {
                        val target = orderedApps[badgeAppIdx]
                        if (target.packageName != RECENT_APP_PKG) {
                            performLongPressHaptic()
                            onDeleteOrHideApp?.invoke(target)
                        }
                        return true
                    }
                }

                pressedIndex = hitTest(event.x, event.y)
                if (pressedIndex >= 0 && pressedIndex != HIT_AGGREGATE) {
                    // 编辑态长按 150ms 即可再次抓起换位，普通态 420ms 进入编辑态
                    postDelayed(longPressRunnable, if (isEditMode) 150L else 420L)
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (draggingAppIndex in orderedApps.indices) {
                    dragFingerX = event.x
                    dragFingerY = event.y
                    if (hypot(event.x - downX, event.y - downY) > 16f * fMin) {
                        dragMovedSinceLongPress = true
                    }
                    val isProtectedRecent = orderedApps[draggingAppIndex].packageName == RECENT_APP_PKG
                    dragHoverTrash = !isProtectedRecent && (trashRect.contains(event.x, event.y) || event.y < 68f * fMin)
                    if (!dragHoverTrash) {
                        val nowMs = SystemClock.uptimeMillis()
                        if (nowMs - lastSwapAtMs >= 170L) {
                            val overIdx = hitTest(event.x, event.y)
                            if (overIdx >= 0 && overIdx != HIT_AGGREGATE && overIdx != draggingAppIndex && overIdx in orderedApps.indices) {
                                val mutable = orderedApps.toMutableList()
                                val moved = mutable.removeAt(draggingAppIndex)
                                mutable.add(overIdx, moved)
                                orderedApps = mutable
                                draggingAppIndex = overIdx
                                dragOrderMutated = true
                                lastSwapAtMs = nowMs
                                performTapHaptic()
                                rebuildCellCoordinates()
                            }
                        }
                    }
                    startPhysicsLoop()
                    invalidate()
                    return true
                }

                velocityTracker?.addMovement(event)
                val dx = event.x - downX
                val dyTotal = event.y - downY
                if (!isDragging && hypot(dx, dyTotal) > touchSlop) {
                    removeCallbacks(longPressRunnable)
                    isDragging = true
                    isHorizontalSwipe = abs(dx) > abs(dyTotal) * 1.35f
                    pressedIndex = -1
                }
                if (isDragging && !isHorizontalSwipe) {
                    val stepY = (event.y - lastTouchY) / fMin
                    // 仅单向垂直滚动；越界时采用 MeoWear 0.28f 阻尼橡皮筋手感（上限 ±65 单位）
                    val damping = if (scrollY < 0f || scrollY > maxScrollY) 0.28f else 1.0f
                    scrollY = (scrollY - stepY * damping).coerceIn(-65f, maxScrollY + 65f)
                    triggerScrollHaptic(scrollY)
                    invalidate()
                }
                lastTouchY = event.y
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                parent?.requestDisallowInterceptTouchEvent(false)
                val canceled = event.actionMasked == MotionEvent.ACTION_CANCEL

                if (draggingAppIndex in orderedApps.indices) {
                    val idx = draggingAppIndex
                    val entry = orderedApps[idx]
                    val dropTrash = dragHoverTrash && !canceled
                    val moved = dragMovedSinceLongPress
                    val mutated = dragOrderMutated
                    draggingAppIndex = -1
                    dragHoverTrash = false
                    dragMovedSinceLongPress = false
                    dragOrderMutated = false
                    velocityTracker?.recycle()
                    velocityTracker = null

                    if (dropTrash) {
                        performLongPressHaptic()
                        invalidate()
                        onDeleteOrHideApp?.invoke(entry)
                    } else if (!moved && !canceled) {
                        // 长按原地松手 -> 打开快捷换图标 / 卸载隐藏浮层
                        quickActionAppIndex = idx
                        invalidate()
                    } else {
                        if (mutated) {
                            val pkgs = orderedApps.mapNotNull { it.packageName }
                            topAppPackages = pkgs
                            onOrderChanged?.invoke(pkgs)
                        }
                        invalidate()
                    }
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }

                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000, 5200f)
                val vPxX = velocityTracker?.xVelocity ?: 0f
                val vPx = velocityTracker?.yVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                val totalDx = event.x - downX
                val totalDy = event.y - downY

                if (!canceled && !isDragging) {
                    val hit = hitTest(event.x, event.y)
                    pressedIndex = -1
                    if (isEditMode) {
                        if (hit in orderedApps.indices) {
                            performTapHaptic()
                            quickActionAppIndex = hit
                            invalidate()
                        } else {
                            performTapHaptic()
                            exitEditModeAndSave()
                        }
                        parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    if (hit == HIT_AGGREGATE) {
                        openAggregateListOverlay()
                    } else {
                        val entry = orderedApps.getOrNull(hit)
                        invalidate()
                        if (entry != null) {
                            performTapHaptic()
                            val bounds = computeHitBounds(hit)
                            onLaunchApp?.invoke(entry, bounds)
                        }
                    }
                } else {
                    pressedIndex = -1
                    val horizontalBack = !canceled && (
                        (abs(totalDx) > 48f * fMin && abs(totalDx) > abs(totalDy) * 1.35f) ||
                            (abs(vPxX) > 650f && abs(vPxX) > abs(vPx) * 1.4f)
                        )
                    // 从表盘上边缘下滑退出，或在星环/主桌面顶部刻意大幅下滑也优雅退出回表盘
                    val topEdgePullClose = !canceled && !isHorizontalSwipe && (
                        (startedAtTopEdge && (totalDy > 68f * fMin || (totalDy > 36f * fMin && vPx > 780f))) ||
                            (!temporaryListOverlay && scrollY <= 4f && totalDy > 72f * fMin)
                        )
                    // 大弧度列表顶部轻下滑即优雅返回星环/主桌面
                    val listTopSwipeBack = temporaryListOverlay && !canceled && !isHorizontalSwipe &&
                        scrollY <= 12f && (totalDy > 32f * fMin || (totalDy > 20f * fMin && vPx > 500f))

                    if (horizontalBack) {
                        // 左滑/右滑：若当前在聚合打开的大弧度列表则返回上一布局，否则直接退出桌面回表盘
                        performTapHaptic()
                        if (!handleBackPress()) {
                            onCloseRequested?.invoke()
                        }
                        velY = 0f
                    } else if (listTopSwipeBack) {
                        performTapHaptic()
                        handleBackPress()
                        velY = 0f
                        invalidate()
                    } else if (topEdgePullClose) {
                        performTapHaptic()
                        if (!handleBackPress()) {
                            onCloseRequested?.invoke()
                        }
                        scrollY = 0f
                        velY = 0f
                    } else if (radialBottomSwipeListEnabled &&
                        effectiveLayout == KeyMap.LauncherLayout.RADIAL &&
                        !temporaryListOverlay &&
                        !canceled &&
                        !isHorizontalSwipe &&
                        scrollY >= maxScrollY + 26f &&
                        totalDy < -40f * fMin
                    ) {
                        openAggregateListOverlay()
                    } else {
                        velY = if (isHorizontalSwipe) 0f else (-vPx / fMin).coerceIn(-2800f, 2800f)
                        startPhysicsLoop()
                    }
                    invalidate()
                }
                isDragging = false
                isHorizontalSwipe = false
                startedAtTopEdge = false
                parent?.requestDisallowInterceptTouchEvent(false)
                scheduleIdleAutoSnap()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        ) {
            val delta = event.getAxisValue(MotionEvent.AXIS_SCROLL)
            if (onRotaryScroll(delta)) return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun openAggregateListOverlay() {
        performTapHaptic()
        savedScrollYBeforeList = scrollY
        temporaryListOverlay = true
        scrollY = 0f
        targetScrollY = null
        velY = 0f
        morphProgress = 0.08f
        syncActiveOrderedApps()
        rebuildCellCoordinates()
        startPhysicsLoop()
        invalidate()
    }

    private fun hitTest(x: Float, y: Float): Int {
        if (effectiveLayout == KeyMap.LauncherLayout.LIST) {
            for (k in hitCount - 1 downTo 0) {
                if (x >= hitRowLeft[k] && x <= hitRowRight[k] &&
                    y >= hitRowTop[k] && y <= hitRowBottom[k]
                ) {
                    return hitIdx[k]
                }
            }
            return -1
        }
        var best = -1
        var bestD = Float.MAX_VALUE
        for (k in 0 until hitCount) {
            val d = hypot(x - hitCx[k], y - hitCy[k])
            if (d <= hitR[k] && (d < bestD || (d == bestD && hitIdx[k] == HIT_AGGREGATE))) {
                bestD = d
                best = hitIdx[k]
            }
        }
        return best
    }

    companion object {
        private const val HIT_AGGREGATE = -999
        private const val RECENT_APP_PKG = "com.samsung.android.apps.wearable.recent"
        private const val EMPTY_SLOT_ID = "__EMPTY_SLOT__"
    }

    private fun computeHitBounds(appIndex: Int): Rect {
        for (k in 0 until hitCount) {
            if (hitIdx[k] == appIndex) {
                val cx = hitCx[k].toInt()
                val cy = hitCy[k].toInt()
                val r = hitR[k].toInt().coerceAtLeast(24)
                return Rect(cx - r, cy - r, cx + r, cy + r)
            }
        }
        return Rect(width / 2 - 40, height / 2 - 40, width / 2 + 40, height / 2 + 40)
    }

    // ---------- 平滑惯性 & 越界弹簧回弹 ----------

    private val frameTick = Runnable { stepPhysics() }

    private fun startPhysicsLoop() {
        if (animRunning) return
        animRunning = true
        lastFrameMs = SystemClock.uptimeMillis()
        postOnAnimation(frameTick)
    }

    private fun stepPhysics() {
        if (!animRunning) return
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 34L)) / 1000f
        lastFrameMs = now

        var active = false
        if (isEditMode) {
            editAnimPhase += dt
            active = true
            // 拖拽图标贴近屏幕上下 18% 边缘时自动平滑滚屏，支持跨页换位
            if (draggingAppIndex in orderedApps.indices && height > 0) {
                val topZone = height * 0.20f
                val botZone = height * 0.80f
                if (dragFingerY > botZone && scrollY < maxScrollY) {
                    val ratio = ((dragFingerY - botZone) / (height * 0.20f)).coerceIn(0f, 1f)
                    scrollY = (scrollY + 220f * ratio * dt).coerceAtMost(maxScrollY)
                } else if (dragFingerY < topZone && dragFingerY > height * 0.12f && scrollY > 0f) {
                    val ratio = ((topZone - dragFingerY) / (height * 0.12f)).coerceIn(0f, 1f)
                    scrollY = (scrollY - 220f * ratio * dt).coerceAtLeast(0f)
                }
            }
        }
        if (morphProgress < 0.995f) {
            morphProgress = (morphProgress + dt * 5.2f).coerceAtMost(1f)
            active = true
        } else {
            morphProgress = 1f
        }
        val tgt = targetScrollY
        if (tgt != null) {
            val diff = tgt - scrollY
            if (abs(diff) < 0.6f) {
                scrollY = tgt
                targetScrollY = null
            } else {
                scrollY += diff * (1f - exp((-14f * dt).toDouble()).toFloat())
                active = true
            }
        } else {
            if (abs(velY) > 10f) {
                scrollY += velY * dt
                val decay = if (scrollY < 0f || scrollY > maxScrollY) 12f else 3.4f
                velY *= exp((-decay * dt).toDouble()).toFloat()
                scrollY = scrollY.coerceIn(-65f, maxScrollY + 65f)
                active = true
            } else {
                velY = 0f
            }

            // 越界丝滑弹簧回弹至 [0, maxScrollY]
            if (scrollY < 0f) {
                scrollY += (0f - scrollY) * (1f - exp((-15f * dt).toDouble()).toFloat())
                if (abs(scrollY) < 0.5f) scrollY = 0f else active = true
            } else if (scrollY > maxScrollY) {
                scrollY += (maxScrollY - scrollY) * (1f - exp((-15f * dt).toDouble()).toFloat())
                if (abs(scrollY - maxScrollY) < 0.5f) scrollY = maxScrollY else active = true
            }
        }

        invalidate()
        if (active) {
            postOnAnimation(frameTick)
        } else {
            animRunning = false
            if (!isDragging && draggingAppIndex !in orderedApps.indices) {
                scheduleIdleAutoSnap()
            }
        }
    }

    // ---------- 5 档震动触觉反馈 ----------

    private fun triggerScrollHaptic(curY: Float) {
        if (rotaryHaptic == KeyMap.RotaryHaptic.OFF) return
        val pitch = when (effectiveLayout) {
            KeyMap.LauncherLayout.RADIAL -> if (showLabels) 126f else 108f
            KeyMap.LauncherLayout.HONEYCOMB -> if (showLabels) 113f else 104f
            KeyMap.LauncherLayout.LIST -> 112f
        }
        val bucket = (curY / pitch).toInt()
        if (bucket == lastHapticRowBucket) return
        lastHapticRowBucket = bucket

        if (rotaryHaptic == KeyMap.RotaryHaptic.SYSTEM) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            return
        }
        val vib = vibrator ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                vib.vibrate(VibrationEffect.createOneShot(rotaryHaptic.durationMs, rotaryHaptic.amplitude))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(rotaryHaptic.durationMs)
            }
        }
    }

    private fun performTapHaptic() {
        if (rotaryHaptic == KeyMap.RotaryHaptic.OFF) return
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }
}
