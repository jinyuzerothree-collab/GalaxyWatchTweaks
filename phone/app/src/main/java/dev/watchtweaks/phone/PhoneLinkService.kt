package dev.watchtweaks.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * 手机端独立蓝牙直连前台守护服务（不依赖 WatchBetter / 第三方中继），
 * 并负责将手表推送的「系统手势冲突询问」以高优先级交互通知弹出，支持直接在通知栏一键决策。
 */
class PhoneLinkService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForegroundSafe()
        PhoneLinkHub.onConflictPrompt = { prompt ->
            showConflictNotification(applicationContext, prompt)
        }
        PhoneLinkHub.onConflictCleared = {
            cancelConflictNotification(applicationContext)
        }
        PhoneLinkHub.startServer(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            PhoneLinkHub.stopServer()
            stopSelf()
            return START_NOT_STICKY
        }
        PhoneLinkHub.startServer(this)
        return START_STICKY
    }

    override fun onDestroy() {
        PhoneLinkHub.onConflictPrompt = null
        PhoneLinkHub.onConflictCleared = null
        PhoneLinkHub.stopServer()
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                nm?.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Galaxy WatchTweaks 蓝牙直连", NotificationManager.IMPORTANCE_LOW)
                )
                nm?.createNotificationChannel(
                    NotificationChannel(CHANNEL_CONFLICT_ID, "手表手势冲突即时决策", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "手表触发系统手势冲突时推送至手机即时选择"
                    }
                )
            }
            val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
            val n = nb.setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Galaxy WatchTweaks 运行中")
                .setContentText("正在等待/保持与 Galaxy Watch 直连")
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val CHANNEL_ID = "watchtweaks_phone_link"
        private const val CHANNEL_CONFLICT_ID = "watchtweaks_conflict_prompt"
        private const val NOTIF_ID = 7201
        private const val NOTIF_CONFLICT_ID = 7209
        const val ACTION_STOP = "dev.watchtweaks.phone.STOP"

        fun start(context: Context) {
            val i = Intent(context, PhoneLinkService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i)
                else context.startService(i)
            }
        }

        fun showConflictNotification(context: Context, prompt: PendingPhoneConflict) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (Build.VERSION.SDK_INT >= 26) {
                    nm.createNotificationChannel(
                        NotificationChannel(CHANNEL_CONFLICT_ID, "手表手势冲突即时决策", NotificationManager.IMPORTANCE_HIGH)
                    )
                }
                fun choicePi(reqCode: Int, choice: String): PendingIntent {
                    val i = Intent(context, ConflictChoiceReceiver::class.java).apply {
                        action = ConflictChoiceReceiver.ACTION_CONFLICT_CHOICE
                        putExtra(ConflictChoiceReceiver.EXTRA_REQUEST_ID, prompt.requestId)
                        putExtra(ConflictChoiceReceiver.EXTRA_CHOICE, choice)
                    }
                    return PendingIntent.getBroadcast(
                        context,
                        reqCode,
                        i,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                }
                val openPi = PendingIntent.getActivity(
                    context,
                    7210,
                    Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val shortAct = prompt.actionLabel.take(8)
                val nb = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(context, CHANNEL_CONFLICT_ID)
                else @Suppress("DEPRECATION") Notification.Builder(context)
                val notif = nb
                    .setSmallIcon(R.drawable.ic_launcher)
                    .setContentTitle("手表手势冲突 · ${prompt.gestureLabel}")
                    .setContentText("${prompt.conflictReason} · 直接在下方选择「交给系统」或「$shortAct」")
                    .setContentIntent(openPi)
                    .setAutoCancel(true)
                    .setTimeoutAfter(prompt.timeoutSec * 1000L)
                    .addAction(
                        Notification.Action.Builder(null, "交给系统", choicePi(7211, "system")).build()
                    )
                    .addAction(
                        Notification.Action.Builder(null, "执行：$shortAct", choicePi(7212, "custom")).build()
                    )
                    .build()
                nm.notify(NOTIF_CONFLICT_ID, notif)
            }
        }

        fun cancelConflictNotification(context: Context) {
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java)
                nm?.cancel(NOTIF_CONFLICT_ID)
            }
        }
    }
}
