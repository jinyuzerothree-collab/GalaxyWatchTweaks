package dev.watchtweaks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 接收 system_server 广播的「系统手势冲突询问」事件：
 * 1) 同步通过独立蓝牙通道实时推送给手机伴侣 WatchTweaksPhone，让用户在手机通知栏或 App 内直接选择；
 * 2) 同时在手表端弹出精简半透决策页 GestureConflictPromptActivity，手表/手机任意一端点击即刻生效并关闭另一端！
 */
class ConflictPromptReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != KeyMap.ACTION_CONFLICT_PROMPT) return
        val appCtx = context.applicationContext
        val reqId = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_ID).orEmpty()
        if (reqId.isBlank()) return
        val gestureCode = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_GESTURE).orEmpty()
        val gestureLabel = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_GESTURE_LABEL).orEmpty().ifBlank { "手腕手势" }
        val reason = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_REASON).orEmpty().ifBlank { "系统场景冲突" }
        val actionId = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_ACTION_ID).orEmpty()
        val actionLabel = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_ACTION_LABEL).orEmpty().ifBlank { "自定义动作" }

        // 1) 立即推送给手机伴侣端（若链路休眠则自动唤醒）
        WatchTweaksLinkService.pushConflictPrompt(
            context = appCtx,
            requestId = reqId,
            gestureCode = gestureCode,
            gestureLabel = gestureLabel,
            conflictReason = reason,
            actionId = actionId,
            actionLabel = actionLabel
        )

        // 2) 兜底尝试拉起手表端决策页（主路径已由 system_server uid=1000 直拉，不受 Android 16 BAL 拦截）
        runCatching {
            val actIntent = Intent(appCtx, GestureConflictPromptActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(KeyMap.EXTRA_CONFLICT_ID, reqId)
                putExtra(KeyMap.EXTRA_CONFLICT_GESTURE_LABEL, gestureLabel)
                putExtra(KeyMap.EXTRA_CONFLICT_REASON, reason)
                putExtra(KeyMap.EXTRA_CONFLICT_ACTION_LABEL, actionLabel)
                putExtra("phone_linked", WatchTweaksLinkService.isConnected)
            }
            appCtx.startActivity(actIntent)
        }
    }
}
