package dev.watchtweaks.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.view.animation.PathInterpolator
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import dev.watchtweaks.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 华为鸿蒙手表原版「豆荚弧形快捷栏（Pea Pod QuickBar）」原生 Canvas 实现。
 *
 * 所有核心几何参数、贝塞尔裁剪路径、极坐标弧度、旋转光环坐标、边缘缩放透明度曲线与弹簧入场曲线，
 * 均直接提取自华为官方 HarmonyOS Wearable 系统包 `SceneBoard.hap`（`QuickBarPage` / `QuickBarConstants` / `PeaViewData`）：
 * - 画布基准：466×466 px（`SCREEN_RADIUS = 233`），自适应缩放到 Galaxy Watch 7（480×480）及任意圆形表盘；
 * - 背景压暗：`QUICK_BAR_BG_OPACITY = 0.66f` 纯黑半透遮罩，点按豆荚外或横滑丝滑关闭；
 * - 弧形豆荚容器：贴合 4 点钟至 6 点钟右下表圈，精确复刻 `quickbar_three_app_bg.svg`（3+ 项）与 `quickbar_two_app_bg.svg`（2 项）三次贝塞尔曲线并严格 `clipPath` 裁剪；
 * - 极坐标轨道：`PEA_POD_RADIUS = 170`，`PEA_ICON_SIZE = 80`，相邻间隔 `PEA_RADIAN_UNIT = 33°`，槽位基准角 `24° / 57° / 90°`，可见窗口 `[-10°, 120°]`，超出两端线性缩放至 `0.5` 且 `opacity = scale * 2 - 1`；
 * - 官方旋转选中光环：直接加载 `SceneBoard.hap` 原版 `quickbar_ic_marquee.png`（92×92）定位在 `(342.22, 256.1)`，静止时持续平滑旋转，滑动或旋转表圈时淡出、吸附后淡入，按下缩放至 `0.9f`；
 * - 物理动效：入场/退场采用官方 `springCurve(v0=1, stiffness=584, damping=38)` 自右下 `(41, 41)` 弹入 `(0, 0)`；支持沿弧线 1:1 极角拖拽、指数衰减惯性飞滑、Galaxy Watch 7 旋转表圈控制、每 `0.3 rad` 轻振触觉与 `33°` 磁吸对齐。
 */
class HarmonyQuickBarView(context: Context) : View(context) {

    data class QuickBarItem(
        val id: String,
        val label: String,
        val packageName: String? = null,
        val activityClassName: String? = null,
        val actionId: String? = null,
        val iconBitmap: Bitmap? = null
    )

    private data class RenderedSlot(
        val itemIndex: Int,
        val virtualIndex: Int,
        val radian: Float,
        val cx466: Float,
        val cy466: Float,
        val scale: Float,
        val alpha: Float
    )

    var onItemClick: ((QuickBarItem) -> Unit)? = null
    var onOpenEditor: (() -> Unit)? = null
    var onDismissed: (() -> Unit)? = null

    private var items: List<QuickBarItem> = emptyList()
    private var useOrbitPack: Boolean = true
    private var iconBitmaps: Map<String, Bitmap> = emptyMap()
    private val marqueeBitmap: Bitmap? = loadMarqueeBitmap(context)

    // 官方 466×466 空间下的豆荚路径（缓存避免每帧重建）
    private val pod3Path = buildBgQuickBar3Path()
    private val pod2Path = buildBgQuickBar2Path()

    // 视图缩放映射：466 -> 实际屏幕像素
    private var scaleFactor = 1f
    private var originX = 0f
    private var originY = 0f

    // 轨道与轮盘状态（弧度）
    private var currentRadianOffset = 0f
    private var targetRadianOffset = 0f
    private var lastHapticRadian = 0f
    private var isDraggingPod = false
    private var isScrollingFling = false
    private var isSnapping = false
    private var flingStartRadian = 0f
    private var flingStartMs = 0L
    private var flingDurationMs = 0L
    private var flingTotalDelta = 0f

    // 选中旋转光环（quickbar_ic_marquee.png）状态
    private var marqueeAngleDeg = 0f
    private var marqueeAlpha = 0f
    private var marqueeTargetAlpha = 1f
    private var marqueeScale = 1f
    private var marqueeTargetScale = 1f
    private var marqueeVisibleByMotion = true

    // 入场 / 退场官方弹簧动画（stiffness = 584, damping = 38）
    private var isEntering = false
    private var isExiting = false
    private var transitionStartMs = 0L
    private var enterProgress = 0f // 0 = 隐藏在 (+46,+16), 1 = 就位 (0,0)
    private var podTranslateX = ENTER_OFFSET_X
    private var podTranslateY = ENTER_OFFSET_Y
    private var exitCallbackFired = false
    private var pendingExitAction: (() -> Unit)? = null

    // 触摸与按压反馈
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastEventMs = 0L
    private var touchStartedInPod = false
    private var touchMoved = false
    private var pressedSlotVirtualIdx = -1
    private var angularVelocity = 0f

    // 当前帧已绘制的槽位（供精确命中检测）
    private val renderedSlots = ArrayList<RenderedSlot>(10)

    // 复用画笔与矩形
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val podShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 0, 0, 0)
        style = Paint.Style.FILL
    }
    private val podFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = LinearGradient(
            395f, 255f, 200f, 448f,
            intArrayOf(
                Color.argb(226, 74, 78, 86),
                Color.argb(232, 54, 57, 64),
                Color.argb(238, 38, 41, 47)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val podRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        shader = LinearGradient(
            415f, 256f, 195f, 444f,
            intArrayOf(
                Color.argb(72, 255, 255, 255),
                Color.argb(30, 255, 255, 255),
                Color.argb(48, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val marqueePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val iconShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(76, 0, 0, 0)
    }
    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(148, 42, 46, 54)
    }
    private val pillPressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(205, 76, 84, 98)
    }
    private val pillRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        color = Color.argb(56, 255, 255, 255)
    }
    private val pillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 245, 248, 252)
        textSize = 18.5f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 24.5f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(6f, 0f, 2f, Color.argb(140, 0, 0, 0))
    }
    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(175, 214, 224, 238)
        textSize = 14.5f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val dotActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 198, 238, 255)
    }
    private val dotIdlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(85, 255, 255, 255)
    }
    private val tmpRect = RectF()

    // 帧循环 & 表圈停止自动磁吸
    private var frameLoopActive = false
    private var lastFrameMs = 0L

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!frameLoopActive) return
            stepFrame()
            if (frameLoopActive) {
                postOnAnimation(this)
            }
        }
    }

    private val crownSettleRunnable = Runnable {
        if (!isDraggingPod && !isExiting) {
            snapToNearestSlot()
        }
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        // 直接走硬件加速画布，避免 LAYER_TYPE_HARDWARE 每帧 480x480 离屏拷贝造成卡顿
    }

    fun onHostResumed() {
        if (!isExiting && isAttachedToWindow) startFrameLoop()
    }

    fun onHostPaused() {
        stopFrameLoop()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        requestFocus()
        startFrameLoop()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(crownSettleRunnable)
        stopFrameLoop()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dim = min(w, h).toFloat().coerceAtLeast(1f)
        scaleFactor = dim / DESIGN_SIZE
        originX = (w - DESIGN_SIZE * scaleFactor) * 0.5f
        originY = (h - DESIGN_SIZE * scaleFactor) * 0.5f
    }

    fun setItems(newItems: List<QuickBarItem>, useOrbit: Boolean) {
        items = newItems
        useOrbitPack = useOrbit
        currentRadianOffset = 0f
        targetRadianOffset = 0f
        lastHapticRadian = 0f
        isScrollingFling = false
        isSnapping = false
        pressedSlotVirtualIdx = -1
        rebuildIconCache()
        invalidate()
    }

    fun refreshIcons() {
        rebuildIconCache()
        invalidate()
    }

    /** 响应通用手势模板/自定义手腕手势指令：顺滑步进切换下一项/上一项、确认打开光环选中项、或平滑收回 */
    fun performUniversalGestureCommand(cmd: String) {
        if (isExiting) return
        when (cmd.lowercase()) {
            "next" -> stepBySlots(1)
            "prev" -> stepBySlots(-1)
            "confirm" -> confirmSelectedItem()
            "dismiss" -> dismissWithAnimation()
        }
    }

    private fun stepBySlots(delta: Int) {
        if (items.size <= 1) return
        removeCallbacks(crownSettleRunnable)
        isDraggingPod = false
        isScrollingFling = false
        marqueeVisibleByMotion = false
        val base = round(targetRadianOffset / PEA_RADIAN_UNIT) * PEA_RADIAN_UNIT
        targetRadianOffset = base - delta * PEA_RADIAN_UNIT
        isSnapping = true
        performTickHaptic()
        startFrameLoop()
        invalidate()
    }

    private fun confirmSelectedItem() {
        val selected = getSelectedItem() ?: items.firstOrNull() ?: return
        marqueeTargetScale = PRESSED_SCALE
        performClickHaptic()
        startFrameLoop()
        postDelayed({
            marqueeTargetScale = 1f
            if (!isExiting) {
                onItemClick?.invoke(selected)
            }
        }, 95L)
    }

    private val enterInterpolator = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    private val exitInterpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    fun playEnterAnimation() {
        isEntering = false
        isExiting = false
        exitCallbackFired = false
        enterProgress = 1f
        podTranslateX = 0f
        podTranslateY = 0f
        marqueeVisibleByMotion = true
        marqueeTargetAlpha = 1f
        marqueeAlpha = 1f
        marqueeScale = 1f
        marqueeTargetScale = 1f

        val runAnim = {
            val s = scaleFactor.coerceAtLeast(0.5f)
            pivotX = width * 0.86f
            pivotY = height * 0.62f
            animate().cancel()
            setLayerType(LAYER_TYPE_HARDWARE, null)
            translationX = 96f * s
            translationY = 34f * s
            scaleX = 0.88f
            scaleY = 0.88f
            alpha = 0f
            animate()
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(220L)
                .setInterpolator(enterInterpolator)
                .setListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        setLayerType(LAYER_TYPE_NONE, null)
                        if (!isExiting && isAttachedToWindow) startFrameLoop()
                    }
                    override fun onAnimationCancel(animation: Animator) {
                        setLayerType(LAYER_TYPE_NONE, null)
                    }
                })
                .start()
        }
        if (width > 0 && height > 0) runAnim() else post(runAnim)
    }

    fun dismissWithAnimation(afterDismiss: (() -> Unit)? = null) {
        if (isExiting) return
        isExiting = true
        isEntering = false
        isDraggingPod = false
        isScrollingFling = false
        isSnapping = false
        exitCallbackFired = false
        pendingExitAction = afterDismiss
        removeCallbacks(crownSettleRunnable)
        // 退场期间立即冻结 CPU 逐帧重绘，整块豆荚由 GPU 硬件图层 60fps 顺滑收进右下表圈并淡出
        stopFrameLoop()

        val s = scaleFactor.coerceAtLeast(0.5f)
        pivotX = (width.takeIf { it > 0 } ?: 480) * 0.86f
        pivotY = (height.takeIf { it > 0 } ?: 480) * 0.62f
        animate().cancel()
        setLayerType(LAYER_TYPE_HARDWARE, null)
        animate()
            .translationX(132f * s)
            .translationY(48f * s)
            .scaleX(0.86f)
            .scaleY(0.86f)
            .alpha(0f)
            .setDuration(170L)
            .setInterpolator(exitInterpolator)
            .setListener(object : AnimatorListenerAdapter() {
                private fun finishOnce() {
                    setLayerType(LAYER_TYPE_NONE, null)
                    if (!exitCallbackFired) {
                        exitCallbackFired = true
                        val action = pendingExitAction
                        pendingExitAction = null
                        action?.invoke()
                        onDismissed?.invoke()
                    }
                }
                override fun onAnimationEnd(animation: Animator) = finishOnce()
                override fun onAnimationCancel(animation: Animator) = finishOnce()
            })
            .start()
    }

    fun isCarouselScrollable(): Boolean = items.size >= 3

    fun getSelectedItem(): QuickBarItem? {
        if (items.isEmpty()) return null
        val n = items.size
        if (n < 3) return items[0]
        val slotSteps = round(currentRadianOffset / PEA_RADIAN_UNIT).toInt()
        val idx = ((-slotSteps) % n + n) % n
        return items[idx]
    }

    private fun rebuildIconCache() {
        val map = HashMap<String, Bitmap>(items.size)
        for (item in items) {
            val bmp = item.iconBitmap ?: when (item.actionId) {
                ACTION_DRAWER -> buildDrawerBadgeBitmap()
                ACTION_EDIT -> buildEditBadgeBitmap()
                ACTION_FLASHLIGHT -> OrbitIconPack.getIconBitmap(
                    ctx = context,
                    packageName = "com.samsung.android.watch.flashlight",
                    componentKey = "quickbar:flashlight",
                    label = item.label,
                    fallbackDrawable = null,
                    useOrbitPack = useOrbitPack
                )
                else -> if (!item.activityClassName.isNullOrBlank()) {
                    OrbitIconPack.getActivityIconBitmap(
                        ctx = context,
                        packageName = item.packageName,
                        activityClassName = item.activityClassName,
                        label = item.label,
                        useOrbitPack = useOrbitPack
                    )
                } else {
                    OrbitIconPack.getIconBitmap(
                        ctx = context,
                        packageName = item.packageName,
                        componentKey = item.packageName?.takeIf { it.isNotBlank() } ?: "quickbar:${item.id}",
                        label = item.label,
                        fallbackDrawable = null,
                        useOrbitPack = useOrbitPack
                    )
                }
            }
            map[item.id] = bmp
        }
        iconBitmaps = map
    }

    // ---------- 60fps 帧循环与弹簧/惯性物理 ----------

    private fun startFrameLoop() {
        if (frameLoopActive) return
        frameLoopActive = true
        lastFrameMs = SystemClock.uptimeMillis()
        postOnAnimation(frameRunnable)
    }

    private fun stopFrameLoop() {
        frameLoopActive = false
        removeCallbacks(frameRunnable)
    }

    private fun stepFrame() {
        val now = SystemClock.uptimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(4L, 34L)) / 1000f
        lastFrameMs = now

        // 1. 入场 / 退场弹簧动画（华为官方 springCurve(velocity=1, stiffness=584, damping=38)）
        if (isEntering) {
            val t = ((now - transitionStartMs) / 1000f).coerceAtLeast(0f)
            val springVal = evaluateOfficialSpring(t)
            enterProgress = springVal
            podTranslateX = ENTER_OFFSET_X * (1f - springVal)
            podTranslateY = ENTER_OFFSET_Y * (1f - springVal)
            if (t >= 0.38f && abs(1f - springVal) < 0.002f) {
                isEntering = false
                enterProgress = 1f
                podTranslateX = 0f
                podTranslateY = 0f
            }
        } else if (isExiting) {
            val t = ((now - transitionStartMs) / 190f).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t) * (1f - t)
            enterProgress = 1f - eased
            podTranslateX = ENTER_OFFSET_X * eased
            podTranslateY = ENTER_OFFSET_Y * eased
            if (t >= 1f && !exitCallbackFired) {
                exitCallbackFired = true
                stopFrameLoop()
                val action = pendingExitAction
                pendingExitAction = null
                action?.invoke()
                onDismissed?.invoke()
                return
            }
        }

        // 2. 惯性飞滑（华为 quickSlide 指数减速曲线）
        if (isScrollingFling) {
            val elapsed = (now - flingStartMs).toFloat()
            val progress = if (flingDurationMs > 0L) (elapsed / flingDurationMs).coerceIn(0f, 1f) else 1f
            // 指数阻尼曲线，对应官方 getCurrentOffset: (1 - exp(-k * t)) / (1 - exp(-k))
            val k = 4.6f
            val factor = ((1.0 - exp((-k * progress).toDouble())) / (1.0 - exp((-k).toDouble()))).toFloat()
            currentRadianOffset = flingStartRadian + flingTotalDelta * factor
            checkScrollHaptic()
            if (progress >= 1f) {
                currentRadianOffset = targetRadianOffset
                isScrollingFling = false
                onCarouselSettled()
            }
        } else if (isSnapping) {
            // 慢滑归位吸附（华为 slowSlide）
            val diff = targetRadianOffset - currentRadianOffset
            if (abs(diff) < 0.003f) {
                currentRadianOffset = targetRadianOffset
                isSnapping = false
                onCarouselSettled()
            } else {
                currentRadianOffset += diff * min(1f, dt * 16f)
                checkScrollHaptic()
            }
        }

        // 3. 官方旋转光环（chooseIconBgRation 无限旋转 + 显隐淡入淡出 + 按压 0.9f 缩放）
        if (marqueeVisibleByMotion && !isDraggingPod && !isScrollingFling && !isSnapping && !isExiting) {
            marqueeTargetAlpha = if (enterProgress > 0.35f) 1f else 0f
            marqueeAngleDeg = (marqueeAngleDeg + 78f * dt) % 360f
        } else {
            marqueeTargetAlpha = 0f
        }
        val alphaRate = if (marqueeTargetAlpha > marqueeAlpha) 7.5f else 14f
        marqueeAlpha += (marqueeTargetAlpha - marqueeAlpha) * min(1f, dt * alphaRate)
        if (abs(marqueeTargetAlpha - marqueeAlpha) < 0.005f) marqueeAlpha = marqueeTargetAlpha

        marqueeScale += (marqueeTargetScale - marqueeScale) * min(1f, dt * 18f)
        if (abs(marqueeTargetScale - marqueeScale) < 0.004f) marqueeScale = marqueeTargetScale

        invalidate()
    }

    /**
     * 华为官方入场弹簧闭式解：`springCurve(velocity = 1, stiffness = 584, damping = 38)`。
     * omega_n = sqrt(584) ≈ 24.166, zeta = 38 / (2 * omega_n) ≈ 0.7862, omega_d ≈ 14.929。
     */
    private fun evaluateOfficialSpring(t: Float): Float {
        val decay = exp((-19.0 * t)).toFloat()
        val angle = 14.929836 * t
        val x = decay * (cos(angle).toFloat() + (18.0 / 14.929836).toFloat() * sin(angle).toFloat())
        return 1f - x
    }

    private fun checkScrollHaptic() {
        if (abs(currentRadianOffset - lastHapticRadian) >= HAPTIC_RADIAN_STEP) {
            lastHapticRadian = currentRadianOffset
            performTickHaptic()
        }
    }

    private fun onCarouselSettled() {
        marqueeVisibleByMotion = true
        marqueeTargetAlpha = 1f
        // 归一弧度避免长时间无限旋转后浮点漂移
        if (items.size >= 3) {
            val period = items.size * PEA_RADIAN_UNIT
            currentRadianOffset = ((currentRadianOffset % period) + period) % period
            targetRadianOffset = currentRadianOffset
            lastHapticRadian = currentRadianOffset
        }
    }

    private fun snapToNearestSlot() {
        if (!isCarouselScrollable()) return
        targetRadianOffset = round(currentRadianOffset / PEA_RADIAN_UNIT) * PEA_RADIAN_UNIT
        isScrollingFling = false
        isSnapping = true
        startFrameLoop()
    }

    private fun startFlingWithVelocity(angVelRadPerSec: Float) {
        if (!isCarouselScrollable()) return
        val clampedVel = angVelRadPerSec.coerceIn(-12f, 12f)
        // 按速度投影滑行距离后吸附至最近 33° 整倍槽位
        val projected = currentRadianOffset + clampedVel * 0.24f
        targetRadianOffset = round(projected / PEA_RADIAN_UNIT) * PEA_RADIAN_UNIT
        flingStartRadian = currentRadianOffset
        flingTotalDelta = targetRadianOffset - flingStartRadian
        if (abs(flingTotalDelta) < 0.02f) {
            snapToNearestSlot()
            return
        }
        flingDurationMs = (210f + abs(flingTotalDelta) * 145f).toLong().coerceIn(220L, 540L)
        flingStartMs = SystemClock.uptimeMillis()
        isScrollingFling = true
        isSnapping = false
        marqueeVisibleByMotion = false
        startFrameLoop()
    }

    // ---------- 渲染绘制 ----------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        // 纯净悬浮无全屏黑罩、无列表卡片、无编辑按钮：只绘制贴合下键上移一格的弧形豆荚本体
        canvas.save()
        canvas.translate(originX, originY)
        canvas.scale(scaleFactor, scaleFactor)

        drawPeaPod(canvas)

        canvas.restore()
    }

    private fun drawActiveItemCaption(canvas: Canvas, contentAlpha: Float) {
        val active = getSelectedItem() ?: return
        val settledAlpha = if (isDraggingPod || isScrollingFling) 0.52f else 1f
        val a = (contentAlpha * settledAlpha).coerceIn(0f, 1f)
        if (a <= 0.02f) return

        // 锚定在 4 点钟高亮旋转光环 (388, 302) 左侧的磨砂暗底胶囊中：既与高亮槽位直接呼应，又不压底层表盘时间
        val labelCx = 182f
        val labelCy = 278f

        titlePaint.textSize = 22.5f
        val ellipsized = TextUtils.ellipsize(active.label, titlePaint, 168f, TextUtils.TruncateAt.END).toString()
        val textW = titlePaint.measureText(ellipsized)
        val pillW = (textW + 46f).coerceIn(112f, 200f)
        val pillH = 44f
        val pillRight = (310f).coerceAtMost(labelCx + pillW * 0.5f + 22f)
        val pillLeft = (pillRight - pillW).coerceAtLeast(62f)
        val pillCx = (pillLeft + pillRight) * 0.5f
        tmpRect.set(pillLeft, labelCy - pillH * 0.5f, pillRight, labelCy + pillH * 0.5f)

        val oldBgA = pillBgPaint.alpha
        pillBgPaint.alpha = (186f * a).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(tmpRect, pillH * 0.5f, pillH * 0.5f, pillBgPaint)
        pillBgPaint.alpha = oldBgA

        val oldRimA = pillRimPaint.alpha
        pillRimPaint.alpha = (72f * a).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(tmpRect, pillH * 0.5f, pillH * 0.5f, pillRimPaint)
        pillRimPaint.alpha = oldRimA

        // 胶囊右侧微小青白指示圆点，视觉指向紧邻的高亮槽位
        val oldDotA = dotActivePaint.alpha
        dotActivePaint.alpha = (235f * a).toInt().coerceIn(0, 255)
        canvas.drawCircle(pillRight - 14f, labelCy, 3.6f, dotActivePaint)
        dotActivePaint.alpha = oldDotA

        val fm = titlePaint.fontMetrics
        val baseline = labelCy - (fm.ascent + fm.descent) * 0.5f
        titlePaint.alpha = (255f * a).toInt().coerceIn(0, 255)
        canvas.drawText(ellipsized, pillCx - 5f, baseline, titlePaint)

        val n = items.size
        if (n >= 3) {
            val activeIdx = items.indexOfFirst { it.id == active.id }.coerceAtLeast(0)
            val dotY = labelCy + pillH * 0.5f + 14f
            if (n <= 8) {
                val dotSpacing = 12f
                val totalW = (n - 1) * dotSpacing
                val startX = pillCx - totalW * 0.5f
                for (i in 0 until n) {
                    val p = if (i == activeIdx) dotActivePaint else dotIdlePaint
                    val oldA = p.alpha
                    p.alpha = (oldA * a).toInt().coerceIn(0, 255)
                    val r = if (i == activeIdx) 3.4f else 2.2f
                    canvas.drawCircle(startX + i * dotSpacing, dotY, r, p)
                    p.alpha = oldA
                }
            } else {
                subtitlePaint.alpha = (185f * a).toInt().coerceIn(0, 255)
                canvas.drawText("${activeIdx + 1} / $n", pillCx, dotY + 4f, subtitlePaint)
            }
        }
    }

    private fun drawPeaPod(canvas: Canvas) {
        val podPath = if (items.size <= 2) pod2Path else pod3Path

        canvas.save()
        canvas.translate(podTranslateX, podTranslateY)

        // 4.1 豆荚底部柔和投影
        canvas.save()
        canvas.translate(0f, 5f)
        canvas.drawPath(podPath, podShadowPaint)
        canvas.restore()

        // 4.2 豆荚磨砂玻璃底（华为官方 #545454 质感升级）
        canvas.drawPath(podPath, podFillPaint)

        // 4.3 严格按官方 SVG 贝塞尔路径裁剪内部内容（Stack.clip(Path)）
        canvas.save()
        canvas.clipPath(podPath)

        // 内高光玻璃描边（裁掉外半宽，仅留 1.2px 精致内棱）
        canvas.drawPath(podPath, podRimPaint)

        // 4.4 官方旋转光环（quickbar_ic_marquee.png），随豆荚上移一格（-33°）精准对齐 -9° 高亮槽位
        val halo = marqueeBitmap
        if (halo != null && marqueeAlpha > 0.01f && items.isNotEmpty()) {
            val haloCx = SCREEN_RADIUS + PEA_POD_RADIUS * cos(BASE_RADIAN.toDouble()).toFloat()
            val haloCy = SCREEN_RADIUS + PEA_POD_RADIUS * sin(BASE_RADIAN.toDouble()).toFloat()
            val half = MARQUEE_SIZE * 0.5f * marqueeScale
            canvas.save()
            canvas.rotate(marqueeAngleDeg, haloCx, haloCy)
            marqueePaint.alpha = (marqueeAlpha * 255f).toInt().coerceIn(0, 255)
            tmpRect.set(haloCx - half, haloCy - half, haloCx + half, haloCy + half)
            canvas.drawBitmap(halo, null, tmpRect, marqueePaint)
            canvas.restore()
        }

        // 4.5 按官方极坐标轨道绘制可见图标（PeaViewData 算法）
        computeVisibleSlots()
        for (slot in renderedSlots) {
            val item = items[slot.itemIndex]
            val bmp = iconBitmaps[item.id] ?: continue
            val isPressed = (slot.virtualIndex == pressedSlotVirtualIdx)
            val pressScale = if (isPressed) PRESSED_SCALE else 1f
            val halfSize = (PEA_ICON_SIZE * 0.5f) * slot.scale * pressScale

            // 轻柔图标底影
            iconShadowPaint.alpha = (72f * slot.alpha).toInt().coerceIn(0, 255)
            canvas.drawCircle(slot.cx466, slot.cy466 + 2f, halfSize * 0.96f, iconShadowPaint)

            bitmapPaint.alpha = (255f * slot.alpha).toInt().coerceIn(0, 255)
            tmpRect.set(
                slot.cx466 - halfSize,
                slot.cy466 - halfSize,
                slot.cx466 + halfSize,
                slot.cy466 + halfSize
            )
            canvas.drawBitmap(bmp, null, tmpRect, bitmapPaint)
        }

        canvas.restore() // 结束 clipPath
        canvas.restore() // 结束 translate
    }

    /**
     * 1:1 复刻华为 `PeaViewData` 极坐标与双倍列表无缝环形包装算法：
     * - `N <= 2`：固定在 24° / 57°；
     * - `N >= 3`：构造 `2 * N` 虚拟槽位，周期 `period = 2 * N * 33°`（恒 >= 198° > 130° 可见跨度），
     *   彻底消除 3 图标循环时的边界跳变；
     * - 边缘 `[ -10° .. 24° )` 与 `( 90° .. 120° ]` 线性缩放至 `0.5`，透明度 `opacity = scale * 2 - 1`。
     */
    private fun computeVisibleSlots() {
        renderedSlots.clear()
        val n = items.size
        if (n == 0) return

        if (n <= 2) {
            for (i in 0 until n) {
                val rad = BASE_RADIAN + i * PEA_RADIAN_UNIT
                val cx = SCREEN_RADIUS + PEA_POD_RADIUS * cos(rad.toDouble()).toFloat()
                val cy = SCREEN_RADIUS + PEA_POD_RADIUS * sin(rad.toDouble()).toFloat()
                renderedSlots.add(RenderedSlot(i, i, rad, cx, cy, 1f, 1f))
            }
            return
        }

        val virtualCount = n * 2
        val period = virtualCount * PEA_RADIAN_UNIT
        val minWrap = MIN_RADIAN - PEA_RADIAN_UNIT * 0.5f

        for (k in 0 until virtualCount) {
            val raw = BASE_RADIAN + k * PEA_RADIAN_UNIT + currentRadianOffset
            val rad = (((raw - minWrap) % period) + period) % period + minWrap
            if (rad < MIN_RADIAN || rad > MAX_RADIAN) continue

            val scale = when {
                rad < BASE_RADIAN -> {
                    val t = ((rad - MIN_RADIAN) / (BASE_RADIAN - MIN_RADIAN)).coerceIn(0f, 1f)
                    0.5f + 0.5f * t
                }
                rad > END_FULL_RADIAN -> {
                    val t = ((MAX_RADIAN - rad) / (MAX_RADIAN - END_FULL_RADIAN)).coerceIn(0f, 1f)
                    0.5f + 0.5f * t
                }
                else -> 1f
            }
            val alpha = (scale * 2f - 1f).coerceIn(0f, 1f)
            if (alpha <= 0.01f) continue

            val cx = SCREEN_RADIUS + PEA_POD_RADIUS * cos(rad.toDouble()).toFloat()
            val cy = SCREEN_RADIUS + PEA_POD_RADIUS * sin(rad.toDouble()).toFloat()
            renderedSlots.add(RenderedSlot(k % n, k, rad, cx, cy, scale, alpha))
        }

        // 先画边缘小图标，最后画满尺寸主槽位避免边缘遮挡
        renderedSlots.sortBy { it.scale }
    }

    // ---------- 触摸交互与旋转表圈 ----------

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (isExiting) return true
        if (event.action == MotionEvent.ACTION_SCROLL &&
            event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
        ) {
            val scroll = -event.getAxisValue(MotionEvent.AXIS_SCROLL)
            if (abs(scroll) > 0.001f && isCarouselScrollable()) {
                isScrollingFling = false
                isSnapping = false
                marqueeVisibleByMotion = false
                // 顺时针旋转表圈：图标沿弧线向下滑动（增大弧度）切换下一项
                currentRadianOffset += scroll * (PEA_RADIAN_UNIT * 0.72f)
                checkScrollHaptic()
                removeCallbacks(crownSettleRunnable)
                postDelayed(crownSettleRunnable, 155L)
                startFrameLoop()
                invalidate()
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isExiting) return true
        val x466 = (event.x - originX) / scaleFactor
        val y466 = (event.y - originY) / scaleFactor

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                lastEventMs = event.eventTime
                touchMoved = false
                angularVelocity = 0f

                removeCallbacks(crownSettleRunnable)
                isScrollingFling = false
                isSnapping = false

                // 命中豆荚图标或豆荚拖动区（无顶部编辑胶囊、无列表遮罩）
                val hitSlot = hitTestSlot(x466 - podTranslateX, y466 - podTranslateY)
                touchStartedInPod = hitSlot != null || isInsidePodTouchZone(x466, y466)
                if (hitSlot != null) {
                    pressedSlotVirtualIdx = hitSlot.virtualIndex
                    if (abs(hitSlot.radian - BASE_RADIAN) < 0.22f) {
                        marqueeTargetScale = PRESSED_SCALE
                    }
                } else {
                    pressedSlotVirtualIdx = -1
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val totalDist = hypot(event.x - downX, event.y - downY)

                if (!touchMoved && totalDist > touchSlop) {
                    touchMoved = true
                    pressedSlotVirtualIdx = -1
                    marqueeTargetScale = 1f
                    if (touchStartedInPod && isCarouselScrollable()) {
                        isDraggingPod = true
                        marqueeVisibleByMotion = false
                    }
                }

                if (isDraggingPod && isCarouselScrollable()) {
                    val prevX466 = (lastX - originX) / scaleFactor
                    val prevY466 = (lastY - originY) / scaleFactor
                    val dTheta = computeArcAngleDelta(prevX466, prevY466, x466, y466)
                    currentRadianOffset += dTheta
                    checkScrollHaptic()

                    val dtMs = (event.eventTime - lastEventMs).coerceAtLeast(4L)
                    val instVel = dTheta / (dtMs / 1000f)
                    angularVelocity = angularVelocity * 0.62f + instVel * 0.38f
                    invalidate()
                }

                lastX = event.x
                lastY = event.y
                lastEventMs = event.eventTime
                return true
            }

            MotionEvent.ACTION_UP -> {
                marqueeTargetScale = 1f

                if (isDraggingPod) {
                    isDraggingPod = false
                    if (abs(angularVelocity) > 0.65f) {
                        startFlingWithVelocity(angularVelocity)
                    } else {
                        snapToNearestSlot()
                    }
                    invalidate()
                    return true
                }

                val tappedVirtual = pressedSlotVirtualIdx
                pressedSlotVirtualIdx = -1

                if (!touchMoved) {
                    if (tappedVirtual >= 0) {
                        val slot = renderedSlots.firstOrNull { it.virtualIndex == tappedVirtual }
                        if (slot != null && slot.itemIndex in items.indices) {
                            performClickHaptic()
                            val chosen = items[slot.itemIndex]
                            onItemClick?.invoke(chosen)
                            return true
                        }
                    }
                    // 点按豆荚外任意透明区 -> 顺滑弹簧关闭
                    if (!isInsidePodTouchZone(x466, y466)) {
                        dismissWithAnimation()
                    }
                } else {
                    val totalDx = event.x - downX
                    val totalDy = event.y - downY
                    if (!touchStartedInPod && abs(totalDx) > 56f && abs(totalDx) > abs(totalDy) * 1.15f) {
                        dismissWithAnimation()
                    }
                }
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedSlotVirtualIdx = -1
                marqueeTargetScale = 1f
                if (isDraggingPod) {
                    isDraggingPod = false
                    snapToNearestSlot()
                }
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTestSlot(x466: Float, y466: Float): RenderedSlot? {
        for (i in renderedSlots.indices.reversed()) {
            val slot = renderedSlots[i]
            if (slot.alpha < 0.25f) continue
            val r = (PEA_ICON_SIZE * 0.5f) * slot.scale * 1.12f
            if (hypot(x466 - slot.cx466, y466 - slot.cy466) <= r) {
                return slot
            }
        }
        return null
    }

    private fun isInsidePodTouchZone(x466: Float, y466: Float): Boolean {
        val dx = x466 - SCREEN_RADIUS
        val dy = y466 - SCREEN_RADIUS
        val dist = hypot(dx, dy)
        val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        val maxAngle = if (items.size <= 2) 43.0 else 75.0
        return dist in 106f..235f && angleDeg in -28.0..maxAngle
    }

    /**
     * 计算沿弧线的真实极角增量，确保手指与豆荚图标 1:1 磁吸跟手；
     * 若手指靠近表盘中心，则回退为切线投影防止奇点抖动。
     */
    private fun computeArcAngleDelta(x0: Float, y0: Float, x1: Float, y1: Float): Float {
        val dx0 = x0 - SCREEN_RADIUS
        val dy0 = y0 - SCREEN_RADIUS
        val dx1 = x1 - SCREEN_RADIUS
        val dy1 = y1 - SCREEN_RADIUS
        val r = hypot(dx1, dy1)
        if (r > 72f) {
            val a0 = atan2(dy0.toDouble(), dx0.toDouble())
            val a1 = atan2(dy1.toDouble(), dx1.toDouble())
            var diff = a1 - a0
            while (diff > PI) diff -= 2.0 * PI
            while (diff < -PI) diff += 2.0 * PI
            return diff.toFloat()
        }
        // 靠近圆心时的平滑切线回退（上移一格后弧中点 24° 切线方向 (-sin24°, +cos24°)）
        val tangent = -(x1 - x0) * 0.4067f + (y1 - y0) * 0.9135f
        return tangent / PEA_POD_RADIUS
    }

    private fun performTickHaptic() {
        try {
            performHapticFeedback(
                HapticFeedbackConstants.CLOCK_TICK,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
        }
    }

    private fun performClickHaptic() {
        try {
            performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY,
                HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
            )
        } catch (_: Throwable) {
        }
    }

    // ---------- 内置极简圆形功能图标（快捷开关 / 编辑） ----------

    private fun buildDrawerBadgeBitmap(): Bitmap {
        val sz = 160
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = sz * 0.5f
        val cy = sz * 0.5f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 24f, cy - 28f, sz * 0.82f,
                intArrayOf(Color.parseColor("#3B8BFF"), Color.parseColor("#1D5FD6"), Color.parseColor("#133D96")),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(cx, cy, sz * 0.5f - 1f, bg)

        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(120, 255, 255, 255) }
        // 上排开关（开）
        c.drawRoundRect(RectF(42f, 48f, 118f, 74f), 13f, 13f, trackPaint)
        c.drawCircle(104f, 61f, 11f, pillPaint)
        // 下排开关（关）
        c.drawRoundRect(RectF(42f, 86f, 118f, 112f), 13f, 13f, trackPaint)
        c.drawCircle(56f, 99f, 11f, pillPaint)
        return bmp
    }

    private fun buildEditBadgeBitmap(): Bitmap {
        val sz = 160
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = sz * 0.5f
        val cy = sz * 0.5f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - 20f, cy - 24f, sz * 0.8f,
                intArrayOf(Color.parseColor("#47515E"), Color.parseColor("#2E3540")),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(cx, cy, sz * 0.5f - 1f, bg)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 9f
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }
        c.drawLine(50f, 80f, 110f, 80f, line)
        c.drawLine(80f, 50f, 80f, 110f, line)
        return bmp
    }

    companion object {
        const val ACTION_DRAWER = "__quickbar_drawer__"
        const val ACTION_EDIT = "__quickbar_edit__"
        const val ACTION_FLASHLIGHT = "__quickbar_flashlight__"

        // 100% 源自华为 HarmonyOS Wearable SceneBoard.hap，针对 Galaxy Watch 7 下键与底部 Now Bar 微调上移 (-39°)
        private const val DESIGN_SIZE = 466f
        private const val SCREEN_RADIUS = 233f
        private const val POD_ANGLE_SHIFT_DEG = -39f
        private const val PEA_POD_RADIUS = 170f
        private const val PEA_ICON_SIZE = 80f
        private const val DEG_TO_RAD = (PI / 180.0).toFloat()
        private const val PEA_RADIAN_UNIT = 33f * DEG_TO_RAD
        private const val BASE_RADIAN = (24f + POD_ANGLE_SHIFT_DEG) * DEG_TO_RAD      // -9°
        private const val END_FULL_RADIAN = (90f + POD_ANGLE_SHIFT_DEG) * DEG_TO_RAD  // 57°
        private const val MIN_RADIAN = (-10f + POD_ANGLE_SHIFT_DEG) * DEG_TO_RAD      // -43°
        private const val MAX_RADIAN = (120f + POD_ANGLE_SHIFT_DEG) * DEG_TO_RAD      // 87°
        private const val MARQUEE_SIZE = 92f
        private const val ENTER_OFFSET_X = 46f
        private const val ENTER_OFFSET_Y = 16f
        private const val PRESSED_SCALE = 0.9f
        private const val HAPTIC_RADIAN_STEP = 0.3f

        private fun loadMarqueeBitmap(ctx: Context): Bitmap? = try {
            BitmapFactory.decodeResource(ctx.resources, R.drawable.quickbar_ic_marquee)
        } catch (_: Throwable) {
            null
        }

        /**
         * 华为官方 `quickbar_three_app_bg.svg`（`bg_quickbar3`）原始 466×466 坐标三次贝塞尔轮廓，
         * 绕表盘中心 (233, 233) 逆时针旋转 -33° 上移一个图标位，精准贴合 Galaxy Watch 7 下键。
         */
        private fun buildBgQuickBar3Path(): Path = Path().apply {
            moveTo(346.429206f, 282.348541f)
            cubicTo(357.201043f, 259.309669f, 384.413058f, 249.811163f, 407.752482f, 260.176702f)
            cubicTo(430.768339f, 270.464085f, 441.377365f, 297.476908f, 431.026814f, 321.322941f)
            cubicTo(396.774705f, 397.921432f, 319.091118f, 449.0f, 233.194376f, 449.0f)
            cubicTo(207.564005f, 449.0f, 187.0f, 428.40169f, 187.0f, 402.754766f)
            cubicTo(187.0f, 377.583085f, 207.564005f, 356.984775f, 233.194376f, 356.509532f)
            cubicTo(282.626148f, 356.984775f, 327.279272f, 326.693051f, 346.429206f, 282.348541f)
            close()
            transform(Matrix().apply { setRotate(POD_ANGLE_SHIFT_DEG, SCREEN_RADIUS, SCREEN_RADIUS) })
        }

        /**
         * 华为官方 `quickbar_two_app_bg.svg`（`bg_quickbar2`）原始三次贝塞尔轮廓，同向旋转 -33° 对齐下键。
         */
        private fun buildBgQuickBar2Path(): Path = Path().apply {
            val ox = 277.0f
            val oy = 256.0f
            moveTo(ox + 68.0f, oy + 28.0f)
            cubicTo(ox + 78.6305793f, oy + 5.55512486f, ox + 104.566198f, oy - 6.87753831f, ox + 130.0f, oy + 4.0f)
            cubicTo(ox + 155.521246f, oy + 14.8111446f, ox + 163.874234f, oy + 43.2515553f, ox + 154.0f, oy + 66.0f)
            cubicTo(ox + 135.789757f, oy + 104.48009f, ox + 106.875476f, oy + 137.001562f, ox + 71.0f, oy + 160.0f)
            cubicTo(ox + 49.1274193f, oy + 172.928683f, ox + 20.6438356f, oy + 164.040491f, ox + 8.0f, oy + 145.0f)
            cubicTo(ox - 4.23178425f, oy + 125.461437f, ox - 0.875311986f, oy + 96.0939248f, ox + 21.0f, oy + 81.0f)
            cubicTo(ox + 41.5632882f, oy + 66.9249037f, ox + 58.0238533f, oy + 50.4809984f, ox + 68.0f, oy + 28.0f)
            close()
            transform(Matrix().apply { setRotate(POD_ANGLE_SHIFT_DEG, SCREEN_RADIUS, SCREEN_RADIUS) })
        }
    }
}
