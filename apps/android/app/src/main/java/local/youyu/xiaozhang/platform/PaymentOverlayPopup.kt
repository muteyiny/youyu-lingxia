package local.youyu.xiaozhang.platform

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import local.youyu.xiaozhang.MainActivity
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.Money
import local.youyu.xiaozhang.store.PortableSettings
import java.util.concurrent.Executors

/**
 * 原生跨应用悬浮窗确认入账卡片：
 * - 仅在已授予 SYSTEM_ALERT_WINDOW 且用户开启「显示悬浮确认卡」时由真实支付捕获触发；
 * - 严格遵守账务安全边界：不猜测未知账户，已自动入账支持一键可逆撤销，待核对一键直达队列页。
 */
class PaymentOverlayPopup(private val app: YouyuApplication) {
    companion object {
        const val ACTION_OPEN_OBSERVATIONS = "local.youyu.xiaozhang.OPEN_OBSERVATIONS"
        private const val AUTO_DISMISS_MS = 9_000L
    }

    data class Payload(
        val sourceLabel: String,
        val title: String,
        val amountCents: Long,
        val isIncome: Boolean,
        val statusBadge: String,
        val booked: Boolean,
        val detailLine: String,
        val ticketId: String? = null,
        val ticketVersion: Int = 0,
        val isPreview: Boolean = false,
    )

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val wm get() = app.getSystemService(WindowManager::class.java)
    private var currentView: View? = null
    private var appReducesMotion = false
    private fun reducedMotion() = appReducesMotion ||
        Settings.Global.getFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    private val autoHide = Runnable { dismiss(animated = true) }

    fun isEnabledByUser(): Boolean {
        val uiPrefs = app.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE)
        return uiPrefs.getBoolean("ecoOverlayEnabled", false)
    }

    fun canShow(): Boolean = Settings.canDrawOverlays(app)

    fun showIfAllowed(payload: Payload, onDisplayed: ((Boolean) -> Unit)? = null): Boolean {
        if (!canShow() || (!payload.isPreview && !isEnabledByUser())) {
            onDisplayed?.invoke(false)
            return false
        }
        io.execute {
            val settings = runCatching { PortableSettings.read(app.ledger) }.getOrDefault(PortableSettings())
            main.post {
                val shown = showOnMain(payload, settings)
                onDisplayed?.invoke(shown)
            }
        }
        return true
    }

    /** Returns whether the preview was queued. The callback reports window attachment. */
    fun showPreview(onDisplayed: ((Boolean) -> Unit)? = null): Boolean =
        showIfAllowed(
            Payload(
                sourceLabel = "悬浮窗预览",
                title = "示例 · 星巴克咖啡",
                amountCents = 2800L,
                isIncome = false,
                statusBadge = "预览示例",
                booked = false,
                detailLine = "仅演示悬浮确认卡片样式，不会写入任何账单记录",
                isPreview = true,
            ),
            onDisplayed,
        )

    private fun showOnMain(payload: Payload, settings: PortableSettings): Boolean {
        if (!canShow()) return false
        val manager = wm ?: return false
        removeImmediate()

        val night = (app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val dark = settings.usesDark(night)
        appReducesMotion = settings.reduceMotion

        val (accent, accent2, accentSoft) = resolveAccent(dark)
        val bgColor = if (dark) 0xF2141E33.toInt() else 0xF7FFFFFF.toInt()
        val subtleBg = if (dark) 0x2494A3B8 else 0x120F172A
        val borderColor = if (dark) 0x3894A3B8 else 0x220F172A
        val ink = if (dark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt()
        val ink2 = if (dark) 0xFFCBD5E1.toInt() else 0xFF334155.toInt()
        val ink3 = if (dark) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
        val incomeCol = if (dark) 0xFF34D399.toInt() else 0xFF059669.toInt()
        val expenseCol = if (dark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
        val warnCol = if (dark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()

        fun dp(v: Float): Int = (v * app.resources.displayMetrics.density).toInt()
        fun dpf(v: Float): Float = v * app.resources.displayMetrics.density
        fun pillBg(fill: Int, radius: Float = 99f, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dpf(radius)
            if (stroke != Color.TRANSPARENT) setStroke(dp(1f).coerceAtLeast(1), stroke)
        }
        fun gradBg(c1: Int, c2: Int, radius: Float = 99f) = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(c1, c2),
        ).apply { cornerRadius = dpf(radius) }

        val root = FrameLayout(app).apply {
            setPadding(dp(14f), dp(6f), dp(14f), dp(8f))
        }

        val card = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            background = pillBg(bgColor, 24f, borderColor)
            elevation = dpf(14f)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        // 顶部状态与关闭栏
        val header = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val statusColor = when {
            payload.isPreview -> accent
            payload.booked -> incomeCol
            else -> warnCol
        }
        val statusSoft = Color.argb(38, Color.red(statusColor), Color.green(statusColor), Color.blue(statusColor))

        header.addView(TextView(app).apply {
            text = payload.sourceLabel
            textSize = 11f
            setTextColor(accent)
            setTypeface(null, Typeface.BOLD)
            background = pillBg(accentSoft, 99f)
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6f)
            }
        })
        header.addView(TextView(app).apply {
            text = payload.statusBadge
            textSize = 11f
            setTextColor(statusColor)
            setTypeface(null, Typeface.BOLD)
            background = pillBg(statusSoft, 99f)
            setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
        })
        header.addView(View(app).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1f), 1f)
        })
        val closeBtn = FrameLayout(app).apply {
            val sz = dp(28f)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = pillBg(subtleBg, 14f)
            contentDescription = "关闭悬浮卡片"
            addView(ImageView(app).apply {
                val ic = dp(13f)
                layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
                setImageResource(R.drawable.ic_fn_close)
                setColorFilter(ink2)
            })
            setOnClickListener { dismiss(animated = true) }
        }
        header.addView(closeBtn)
        card.addView(header)

        // 中部商户 + 金额主行
        val mainRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, dp(6f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val titleCol = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) }
        }
        titleCol.addView(TextView(app).apply {
            text = payload.title
            textSize = 15.5f
            setTextColor(ink)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        })
        val subTv = TextView(app).apply {
            text = payload.detailLine
            textSize = 11.5f
            setTextColor(ink3)
            setPadding(0, dp(2f), 0, 0)
            maxLines = 2
        }
        titleCol.addView(subTv)
        mainRow.addView(titleCol)
        mainRow.addView(TextView(app).apply {
            val prefix = if (payload.isIncome) "+" else "−"
            text = prefix + Money.display(payload.amountCents)
            textSize = 20f
            setTextColor(if (payload.isIncome) incomeCol else expenseCol)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        })
        card.addView(mainRow)

        // 底部操作按钮行
        val actionRow = LinearLayout(app).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        fun makeActionBtn(label: String, primary: Boolean = false, danger: Boolean = false, weight: Float = 1f, onClick: () -> Unit): TextView =
            TextView(app).apply {
                text = label
                textSize = 12.5f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(
                    when {
                        primary -> Color.WHITE
                        danger -> expenseCol
                        else -> ink2
                    }
                )
                background = when {
                    primary -> gradBg(accent, accent2, 14f)
                    danger -> pillBg(Color.argb(32, Color.red(expenseCol), Color.green(expenseCol), Color.blue(expenseCol)), 14f)
                    else -> pillBg(subtleBg, 14f, borderColor)
                }
                setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
                setOnClickListener {
                    main.removeCallbacks(autoHide)
                    onClick()
                }
            }

        if (payload.isPreview) {
            actionRow.addView(makeActionBtn("预览效果正常，关闭", primary = true, weight = 1f) {
                dismiss(animated = true)
            })
        } else if (payload.booked && payload.ticketId != null && payload.ticketVersion > 0) {
            actionRow.addView(makeActionBtn("撤销入账", danger = true, weight = 1f) {
                io.execute {
                    val ok = runCatching {
                        app.ledger.recycle(payload.ticketId, payload.ticketVersion, false)
                        app.recognition.notifyExternalChange()
                        true
                    }.getOrDefault(false)
                    main.post {
                        if (currentView !== root) return@post
                        subTv.text = if (ok) "已撤销并移入 30 天回收站" else "撤销未完成，请在应用内查看"
                        subTv.setTextColor(if (ok) incomeCol else expenseCol)
                        main.removeCallbacks(autoHide)
                        main.postDelayed(autoHide, 900L)
                    }
                }
            }.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f) })
            actionRow.addView(makeActionBtn("查看核对", primary = true, weight = 1.2f) {
                openObservationsPage()
                dismiss(animated = false)
            }.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f) })
            actionRow.addView(makeActionBtn("知道了", weight = 0.8f) {
                dismiss(animated = true)
            })
        } else {
            actionRow.addView(makeActionBtn("稍后处理", weight = 0.9f) {
                dismiss(animated = true)
            }.apply { (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(8f) })
            actionRow.addView(makeActionBtn("去核对入账", primary = true, weight = 1.5f) {
                openObservationsPage()
                dismiss(animated = false)
            })
        }
        card.addView(actionRow)
        root.addView(card)

        // 上滑手势快速关闭
        var downY = 0f
        card.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    downY = ev.rawY
                    main.removeCallbacks(autoHide)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val offset = (ev.rawY - downY).coerceAtMost(0f)
                    v.translationY = offset
                    v.alpha = (1f + offset / dpf(140f)).coerceIn(0.25f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = ev.rawY - downY
                    if (ev.actionMasked == MotionEvent.ACTION_UP && dy < -dpf(42f)) {
                        dismiss(animated = true)
                        true
                    } else {
                        if (reducedMotion()) {
                            v.translationY = 0f
                            v.alpha = 1f
                        } else {
                            v.animate().translationY(0f).alpha(1f).setDuration(180L).start()
                        }
                        main.postDelayed(autoHide, AUTO_DISMISS_MS)
                        true
                    }
                }
                else -> false
            }
        }

        val statusBarH = runCatching {
            val resId = app.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) app.resources.getDimensionPixelSize(resId) else dp(28f)
        }.getOrDefault(dp(28f))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarH + dp(8f)
        }

        return try {
            manager.addView(root, lp)
            currentView = root
            if (!reducedMotion()) {
                card.alpha = 0f
                card.translationY = -dpf(36f)
                card.animate().alpha(1f).translationY(0f).setDuration(240L)
                    .setInterpolator(DecelerateInterpolator(1.6f)).start()
            }
            main.removeCallbacks(autoHide)
            main.postDelayed(autoHide, AUTO_DISMISS_MS)
            true
        } catch (_: WindowManager.BadTokenException) {
            false
        } catch (_: WindowManager.InvalidDisplayException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun openObservationsPage() {
        val intent = Intent(app, MainActivity::class.java).apply {
            action = ACTION_OPEN_OBSERVATIONS
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            app.startActivity(intent)
        } catch (_: RuntimeException) {
            // ignore
        }
    }

    fun dismiss(animated: Boolean = true) {
        main.removeCallbacks(autoHide)
        val v = currentView ?: return
        if (!animated || reducedMotion()) {
            removeImmediate()
            return
        }
        v.animate().alpha(0f).translationY(-v.height.toFloat().coerceAtLeast(80f)).setDuration(170L)
            .withEndAction { if (currentView === v) removeImmediate() }
            .start()
    }

    private fun removeImmediate() {
        val v = currentView ?: return
        currentView = null
        main.removeCallbacks(autoHide)
        v.animate().cancel()
        try {
            wm?.removeViewImmediate(v)
        } catch (_: RuntimeException) {
            // already detached
        }
    }

    private fun resolveAccent(dark: Boolean): Triple<Int, Int, Int> {
        val name = runCatching {
            app.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE).getString("accent", "Ice")
        }.getOrNull() ?: "Ice"
        return when (name) {
            "Jade" -> if (dark) Triple(0xFF2DD4BF.toInt(), 0xFF34D399.toInt(), 0x2E2DD4BF) else Triple(0xFF0D9488.toInt(), 0xFF10B981.toInt(), 0x1E0D9488)
            "Violet" -> if (dark) Triple(0xFFA78BFA.toInt(), 0xFFE879F9.toInt(), 0x2EA78BFA) else Triple(0xFF7C3AED.toInt(), 0xFFA855F7.toInt(), 0x1E7C3AED)
            "Amber" -> if (dark) Triple(0xFFFBBF24.toInt(), 0xFFFB923C.toInt(), 0x2EFBBF24) else Triple(0xFFD97706.toInt(), 0xFFF59E0B.toInt(), 0x1ED97706)
            "Coral" -> if (dark) Triple(0xFFFB7185.toInt(), 0xFFF472B6.toInt(), 0x2EFB7185) else Triple(0xFFE11D48.toInt(), 0xFFFB7185.toInt(), 0x1EE11D48)
            else -> if (dark) Triple(0xFF38BDF8.toInt(), 0xFF818CF8.toInt(), 0x2E38BDF8) else Triple(0xFF2563EB.toInt(), 0xFF06B6D4.toInt(), 0x1E2563EB)
        }
    }
}
