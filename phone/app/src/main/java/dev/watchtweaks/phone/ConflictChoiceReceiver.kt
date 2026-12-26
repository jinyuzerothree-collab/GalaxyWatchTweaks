package dev.watchtweaks.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 处理手机高优先级通知栏里直接点击的「交给系统 / 执行自定义」按钮，
 * 无需打开 App 即可毫秒级将冲突决策通过蓝牙回传给手表执行！
 */
class ConflictChoiceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CONFLICT_CHOICE) return
        val reqId = intent.getStringExtra(EXTRA_REQUEST_ID).orEmpty()
        val choice = intent.getStringExtra(EXTRA_CHOICE).orEmpty()
        if (reqId.isNotBlank() && choice.isNotBlank()) {
            PhoneLinkHub.resolveConflict(reqId, choice)
        }
        PhoneLinkService.cancelConflictNotification(context.applicationContext)
    }

    companion object {
        const val ACTION_CONFLICT_CHOICE = "dev.watchtweaks.phone.ACTION_CONFLICT_CHOICE"
        const val EXTRA_REQUEST_ID = "request_id"
        const val EXTRA_CHOICE = "choice"
    }
}
