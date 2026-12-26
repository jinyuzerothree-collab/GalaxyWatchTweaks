package dev.watchtweaks

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 手表端「系统手势冲突即时决策」轻量化圆屏弹窗（15 秒自动超时放行系统，手机端已选时毫秒级自动关闭）。
 */
class GestureConflictPromptActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var currentRequestId: String = ""
    private var answered = false
    private var dismissReceiver: BroadcastReceiver? = null
    private val autoDismissRunnable = Runnable {
        if (!answered && currentRequestId.isNotBlank()) {
            submitChoice("system")
        } else {
            finishSafe()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )
        registerDismissReceiver()
        bindFromIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        bindFromIntent(intent)
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoDismissRunnable)
        dismissReceiver?.let { runCatching { unregisterReceiver(it) } }
        dismissReceiver = null
        super.onDestroy()
    }

    private fun registerDismissReceiver() {
        val rx = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != KeyMap.ACTION_CONFLICT_DISMISS) return
                val id = intent.getStringExtra(KeyMap.EXTRA_CONFLICT_ID).orEmpty()
                if (id.isBlank() || id == currentRequestId) {
                    answered = true
                    finishSafe()
                }
            }
        }
        dismissReceiver = rx
        val filter = IntentFilter(KeyMap.ACTION_CONFLICT_DISMISS)
        runCatching {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(rx, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(rx, filter)
            }
        }
    }

    private fun bindFromIntent(i: Intent) {
        currentRequestId = i.getStringExtra(KeyMap.EXTRA_CONFLICT_ID).orEmpty()
        if (currentRequestId.isBlank()) {
            finishSafe()
            return
        }
        answered = false
        val gestureLabel = i.getStringExtra(KeyMap.EXTRA_CONFLICT_GESTURE_LABEL).orEmpty().ifBlank { "手腕手势" }
        val reason = i.getStringExtra(KeyMap.EXTRA_CONFLICT_REASON).orEmpty().ifBlank { "系统手势冲突" }
        val actionLabel = i.getStringExtra(KeyMap.EXTRA_CONFLICT_ACTION_LABEL).orEmpty().ifBlank { "自定义动作" }
        val phoneLinked = i.getBooleanExtra("phone_linked", WatchTweaksLinkService.isConnected)

        setContentView(buildPromptView(gestureLabel, reason, actionLabel, phoneLinked))
        handler.removeCallbacks(autoDismissRunnable)
        handler.postDelayed(autoDismissRunnable, 15_000L)
    }

    private fun buildPromptView(
        gestureLabel: String,
        reason: String,
        actionLabel: String,
        phoneLinked: Boolean
    ): FrameLayout {
        val dp = resources.displayMetrics.density
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(232, 8, 10, 14))
        }

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((18 * dp).toInt(), (18 * dp).toInt(), (18 * dp).toInt(), (14 * dp).toInt())
        }

        col.addView(TextView(this).apply {
            text = "手势冲突 · $gestureLabel"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        col.addView(TextView(this).apply {
            text = if (phoneLinked) "$reason · 已同步推送至手机" else "$reason · 请选择执行方式"
            textSize = 10.5f
            setTextColor(Color.rgb(162, 198, 255))
            gravity = Gravity.CENTER
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (3 * dp).toInt()
                bottomMargin = (10 * dp).toInt()
            }
        })

        fun makePill(label: String, bgColor: Int, heightDp: Int, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding((12 * dp).toInt(), 0, (12 * dp).toInt(), 0)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = (heightDp * 0.5f) * dp
                    setColor(bgColor)
                }
                layoutParams = LinearLayout.LayoutParams(
                    (150 * dp).toInt(),
                    (heightDp * dp).toInt()
                ).apply {
                    bottomMargin = (6 * dp).toInt()
                }
                setOnClickListener { onClick() }
            }

        col.addView(makePill("交给系统处理", Color.rgb(59, 107, 255), 38) {
            submitChoice("system")
        })
        col.addView(makePill("执行：$actionLabel", Color.rgb(46, 134, 95), 38) {
            submitChoice("custom")
        })

        // 底部快捷记住策略行
        val subRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (2 * dp).toInt() }
        }
        fun makeSmallChip(label: String, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                textSize = 10f
                setTextColor(Color.rgb(210, 214, 224))
                gravity = Gravity.CENTER
                setPadding((9 * dp).toInt(), (5 * dp).toInt(), (9 * dp).toInt(), (5 * dp).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 12f * dp
                    setColor(Color.rgb(48, 50, 56))
                }
                setOnClickListener { onClick() }
            }
        subRow.addView(makeSmallChip("以后都系统") { submitChoice("always_system") }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = (6 * dp).toInt() }
        })
        subRow.addView(makeSmallChip("以后都自定义") { submitChoice("always_custom") })
        col.addView(subRow)

        root.addView(
            col,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )
        return root
    }

    private fun submitChoice(choice: String) {
        if (answered) return
        answered = true
        handler.removeCallbacks(autoDismissRunnable)
        val reqId = currentRequestId
        WatchTweaksLinkService.dispatchConflictDecision(applicationContext, reqId, choice, notifyPhone = true)
        finishSafe()
    }

    private fun finishSafe() {
        runCatching { finish() }
        @Suppress("DEPRECATION")
        runCatching { overridePendingTransition(0, 0) }
    }
}
