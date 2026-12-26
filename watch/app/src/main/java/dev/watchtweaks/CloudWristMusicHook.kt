package dev.watchtweaks

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 为「云腕音乐」（`com.cloudwrist.music`）注入 Galaxy Watch 触摸表圈 / 旋转表冠调节音量能力。
 * 兼容 Watch 7 触摸表圈（`SOURCE_ROTARY_ENCODER` + `AXIS_SCROLL`），带累加防抖与柔和刻度震感。
 */
object CloudWristMusicHook {

    const val TARGET_PKG = "com.cloudwrist.music"
    private const val TAG = "WatchTweaks/CloudWristMusic"
    private val armed = AtomicBoolean(false)

    @Volatile private var rotaryAccum = 0f
    @Volatile private var lastRotaryMs = 0L

    fun handle(lpparam: LoadPackageParam) {
        if (!armed.compareAndSet(false, true)) return
        val hookTarget = Activity::class.java

        val count = XposedBridge.hookAllMethods(
            hookTarget,
            "dispatchGenericMotionEvent",
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    if (act.packageName != TARGET_PKG) return
                    val event = param.args.firstOrNull() as? MotionEvent ?: return
                    if (event.action != MotionEvent.ACTION_SCROLL) return
                    if (!event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) return
                    if (!KeyMap.isCloudWristBezelVolumeEnabledHook()) return

                    val rawScroll = event.getAxisValue(MotionEvent.AXIS_SCROLL)
                    if (abs(rawScroll) < 0.001f) return

                    // Watch 7 右侧表圈向上滑（逆时针）AXIS_SCROLL > 0 -> 音量 +；向下滑（顺时针）< 0 -> 音量 -
                    val delta = rawScroll
                    val now = SystemClock.uptimeMillis()
                    if (now - lastRotaryMs > 360L) {
                        rotaryAccum = 0f
                    }
                    lastRotaryMs = now
                    rotaryAccum += delta

                    val stepThreshold = 0.55f
                    if (abs(rotaryAccum) < stepThreshold) {
                        param.result = true
                        return
                    }

                    val steps = (rotaryAccum / stepThreshold).toInt().coerceIn(-3, 3)
                    rotaryAccum -= steps * stepThreshold
                    val dir = if (steps > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER

                    val am = act.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
                    repeat(abs(steps)) {
                        runCatching {
                            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
                        }
                    }
                    runCatching {
                        act.window?.decorView?.performHapticFeedback(
                            HapticFeedbackConstants.CLOCK_TICK,
                            HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                        )
                    }
                    param.result = true
                }
            }
        ).size

        XposedBridge.log("$TAG armed rotary bezel volume on Activity.dispatchGenericMotionEvent (hooks=$count, up=RAISE)")
    }
}
