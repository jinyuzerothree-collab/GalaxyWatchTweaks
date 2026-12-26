package dev.watchtweaks

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * 透明全屏流光动效预览页（1:1 对齐 `流光启幕.apk` `PreviewActivity` 机制）：
 * 点击「预览流光灭屏与亮屏」后直接在当前页面之上播放完整 340ms 灭屏收敛 -> 120ms 停顿 -> 660ms 亮屏绽放，
 * 无论 SysUI 是否已完成重启，都能 100% 直观看到真实流光光晕轨迹，播完自动无痕退出。
 */
class StreamLightPreviewActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var root: FrameLayout? = null
    private var activeView: StreamingLightAnimHook.StreamLightOverlayView? = null
    private var closed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        overridePendingTransition(0, 0)
        window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            addFlags(
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            )
            if (Build.VERSION.SDK_INT >= 28) {
                attributes = attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }

        val host = FrameLayout(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        root = host
        setContentView(host)

        val mode = intent?.getStringExtra(StreamingLightAnimHook.EXTRA_PREVIEW_MODE) ?: "both"
        val posY = KeyMap.getStreamLightPosYApp(this)

        val onDur = KeyMap.getStreamLightDurationMsApp(this).toLong().coerceIn(450L, 2200L)
        val offDur = (onDur * 0.72f).toLong().coerceIn(420L, 1200L)

        when (mode) {
            "on" -> playStage(posY, reverseOff = false, durationMs = onDur, holdBlackOnEnd = false) {
                finishClean()
            }
            "off" -> playStage(posY, reverseOff = true, durationMs = offDur, holdBlackOnEnd = false) {
                finishClean()
            }
            else -> playStage(posY, reverseOff = true, durationMs = offDur, holdBlackOnEnd = true) {
                handler.postDelayed({
                    if (!closed && !isFinishing) {
                        playStage(posY, reverseOff = false, durationMs = onDur, holdBlackOnEnd = false) {
                            finishClean()
                        }
                    }
                }, 160L)
            }
        }

        // 安全兜底，确保绝不滞留阻塞界面
        handler.postDelayed({ finishClean() }, onDur + offDur + 900L)
    }

    private fun playStage(
        posY: Float,
        reverseOff: Boolean,
        durationMs: Long,
        holdBlackOnEnd: Boolean,
        onDone: () -> Unit
    ) {
        val host = root ?: return
        activeView?.cancelAnim()
        host.removeAllViews()
        val overlay = StreamingLightAnimHook.StreamLightOverlayView(
            context = this,
            powerKeyPosY = posY,
            reverseOff = reverseOff,
            durationMs = durationMs,
            holdBlackOnEnd = holdBlackOnEnd
        ) {
            handler.post {
                if (!closed && !isFinishing) onDone()
            }
        }
        activeView = overlay
        host.addView(
            overlay,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    private fun finishClean() {
        if (closed) return
        closed = true
        activeView?.cancelAnim()
        handler.removeCallbacksAndMessages(null)
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        closed = true
        activeView?.cancelAnim()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
