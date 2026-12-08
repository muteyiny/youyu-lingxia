package local.youyu.xiaozhang.vault

import android.animation.ObjectAnimator
import android.app.Activity
import androidx.compose.ui.graphics.toArgb
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.LightStyle
import local.youyu.xiaozhang.store.PortableSettings

internal data class VaultPalette(
    val dark: Boolean,
    val bgTop: Int,
    val bgBottom: Int,
    val glass: Int,
    val glassStrong: Int,
    val glassSubtle: Int,
    val border: Int,
    val ink: Int,
    val ink2: Int,
    val ink3: Int,
    val accent: Int,
    val accent2: Int,
    val accentSoft: Int,
    val income: Int,
    val incomeSoft: Int,
    val expense: Int,
    val expenseSoft: Int,
    val warn: Int,
    val warnSoft: Int,
    val reduceMotion: Boolean = false,
)

private fun accentPair(context: Context, dark: Boolean): Triple<Int, Int, Int> {
    val theme = local.youyu.xiaozhang.ui.readFusionAccent(context)
    val accent = if (dark) theme.darkAccent else theme.lightAccent
    val second = if (dark) theme.darkAccent2 else theme.lightAccent2
    return Triple(accent.toArgb(), second.toArgb(), accent.copy(alpha = if (dark) 0.18f else 0.12f).toArgb())
}

internal fun resolveVaultPalette(context: Context, settings: PortableSettings): VaultPalette {
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val dark = settings.usesDark(night)
    val (accent, accent2, accentSoft) = accentPair(context, dark)
    val systemReduced = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val reduced = settings.reduceMotion || systemReduced
    return if (dark) {
        VaultPalette(
            dark = true,
            bgTop = 0xFF070B14.toInt(),
            bgBottom = 0xFF0D1426.toInt(),
            glass = 0xCC131C30.toInt(),
            glassStrong = 0xEB172138.toInt(),
            glassSubtle = 0x9911192B.toInt(),
            border = 0x2694A3B8,
            ink = 0xFFF1F5F9.toInt(),
            ink2 = 0xFFCBD5E1.toInt(),
            ink3 = 0xFF94A3B8.toInt(),
            accent = accent,
            accent2 = accent2,
            accentSoft = accentSoft,
            income = 0xFF34D399.toInt(),
            incomeSoft = 0x2934D399,
            expense = 0xFFFB7185.toInt(),
            expenseSoft = 0x29FB7185,
            warn = 0xFFFBBF24.toInt(),
            warnSoft = 0x29FBBF24,
            reduceMotion = reduced,
        )
    } else {
        val pureWhite = settings.lightStyle == LightStyle.White
        VaultPalette(
            dark = false,
            bgTop = if (pureWhite) 0xFFFFFFFF.toInt() else 0xFFF1F5FC.toInt(),
            bgBottom = if (pureWhite) 0xFFF8FAFC.toInt() else 0xFFE8F0FA.toInt(),
            glass = if (pureWhite) 0xF5FFFFFF.toInt() else 0xDEFFFFFF.toInt(),
            glassStrong = 0xFAFFFFFF.toInt(),
            glassSubtle = 0x99FFFFFF.toInt(),
            border = 0x1F0F172A,
            ink = 0xFF0F172A.toInt(),
            ink2 = 0xFF334155.toInt(),
            ink3 = 0xFF64748B.toInt(),
            accent = accent,
            accent2 = accent2,
            accentSoft = accentSoft,
            income = 0xFF059669.toInt(),
            incomeSoft = 0x1F059669,
            expense = 0xFFE11D48.toInt(),
            expenseSoft = 0x1FE11D48,
            warn = 0xFFD97706.toInt(),
            warnSoft = 0x1FD97706,
            reduceMotion = reduced,
        )
    }
}

@Suppress("DEPRECATION")
internal fun Activity.applyVaultAppearance(settings: PortableSettings): VaultPalette {
    val palette = resolveVaultPalette(this, settings)
    theme.applyStyle(R.style.Theme_Youyu_Vault, true)
    if (palette.dark) theme.applyStyle(R.style.VaultDark, true)
    else if (settings.lightStyle == LightStyle.White) theme.applyStyle(R.style.VaultWhite, true)

    val base = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(palette.bgTop, palette.bgBottom),
    )
    val glow = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        gradientRadius = 900f
        setGradientCenter(0.18f, 0.08f)
        colors = intArrayOf(
            Color.argb(if (palette.dark) 44 else 32, Color.red(palette.accent), Color.green(palette.accent), Color.blue(palette.accent)),
            Color.TRANSPARENT,
        )
    }
    window.setBackgroundDrawable(LayerDrawable(arrayOf(base, glow)))
    window.statusBarColor = palette.bgTop
    window.navigationBarColor = palette.bgBottom
    val icons = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    val decor = window.decorView
    decor.systemUiVisibility = if (palette.dark) decor.systemUiVisibility and icons.inv() else decor.systemUiVisibility or icons
    return palette
}

internal fun Context.dp(value: Float): Int = (value * resources.displayMetrics.density).toInt()
internal fun Context.dpf(value: Float): Float = value * resources.displayMetrics.density

internal fun Context.roundedDrawable(fill: Int, radiusDp: Float, strokeColor: Int = Color.TRANSPARENT, strokeDp: Float = 1f) =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dpf(radiusDp)
        if (strokeColor != Color.TRANSPARENT) setStroke(dp(strokeDp).coerceAtLeast(1), strokeColor)
    }

internal fun Context.gradientDrawable(start: Int, end: Int, radiusDp: Float, strokeColor: Int = Color.TRANSPARENT) =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(start, end)).apply {
        cornerRadius = dpf(radiusDp)
        if (strokeColor != Color.TRANSPARENT) setStroke(dp(1f).coerceAtLeast(1), strokeColor)
    }

internal fun View.attachPressScale(reduceMotion: Boolean = false) {
    if (reduceMotion) return
    setOnTouchListener { v, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.975f).scaleY(0.975f).setDuration(90).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }
        false
    }
}

internal fun View.vaultShake(reduceMotion: Boolean) {
    if (reduceMotion) return
    val d = context.dpf(8f)
    ObjectAnimator.ofFloat(this, View.TRANSLATION_X, 0f, -d, d, -d * 0.7f, d * 0.7f, -d * 0.35f, 0f).apply {
        duration = 280L
        start()
    }
}

internal fun View.vaultStaggerIn(index: Int, reduceMotion: Boolean) {
    if (reduceMotion) return
    alpha = 0f
    translationY = context.dpf(12f)
    animate()
        .alpha(1f)
        .translationY(0f)
        .setDuration(240L)
        .setStartDelay(index.coerceIn(0, 8) * 28L)
        .setInterpolator(DecelerateInterpolator(1.6f))
        .start()
}

internal fun View.vaultFadePop(reduceMotion: Boolean) {
    if (reduceMotion) return
    alpha = 0.35f
    scaleX = 0.96f
    scaleY = 0.96f
    animate()
        .alpha(1f)
        .scaleX(1f)
        .scaleY(1f)
        .setDuration(180L)
        .setInterpolator(DecelerateInterpolator(1.5f))
        .start()
}

internal fun VaultActivity.vaultTopBar(
    title: String,
    badge: String? = null,
    rightActionLabel: String? = null,
    rightActionIcon: Int? = null,
    onRightAction: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
): LinearLayout {
    val pal = palette
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedDrawable(pal.glass, 18f, pal.border, 1f)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
    }
    if (onBack != null) {
        val backArrow = ImageView(this@vaultTopBar).apply {
            val ic = dp(17f)
            layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
            setImageResource(R.drawable.ic_fn_arrow_left)
            setColorFilter(pal.ink)
        }
        val backBtn = FrameLayout(this).apply {
            val sz = dp(34f)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(8f) }
            background = roundedDrawable(pal.glassStrong, 12f, pal.border, 1f)
            contentDescription = "返回"
            isClickable = true
            isFocusable = true
            if (!pal.reduceMotion) {
                setOnTouchListener { v, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            v.animate().scaleX(0.91f).scaleY(0.91f).setDuration(90).start()
                            backArrow.animate().translationX(-dpf(3f)).setDuration(110).start()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
                            backArrow.animate().translationX(0f).setDuration(150).start()
                        }
                    }
                    false
                }
            }
            setOnClickListener { onBack() }
            addView(backArrow)
        }
        bar.addView(backBtn)
    }
    if (!pal.reduceMotion) {
        page.alpha = 0.58f
        page.translationX = dpf(18f)
        page.animate().alpha(1f).translationX(0f).setDuration(220L)
            .setInterpolator(DecelerateInterpolator(1.6f)).start()
    }
    bar.addView(TextView(this).apply {
        text = title
        textSize = 16f
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(pal.ink)
        setTypeface(null, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    })
    if (rightActionLabel != null && onRightAction != null) {
        val rightBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedDrawable(
                pal.accentSoft,
                12f,
                Color.argb(64, Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)),
                1f,
            )
            setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
            contentDescription = rightActionLabel
            isClickable = true
            isFocusable = true
            attachPressScale(pal.reduceMotion)
            setOnClickListener { onRightAction() }
        }
        if (rightActionIcon != null) {
            rightBtn.addView(ImageView(this).apply {
                val ic = dp(14f)
                layoutParams = LinearLayout.LayoutParams(ic, ic).apply { marginEnd = dp(4f) }
                setImageResource(rightActionIcon)
                setColorFilter(pal.accent)
            })
        }
        rightBtn.addView(TextView(this).apply {
            text = rightActionLabel
            textSize = 12f
            setTextColor(pal.accent)
            setTypeface(null, Typeface.BOLD)
        })
        bar.addView(rightBtn)
    } else if (badge != null) {
        bar.addView(vaultPill(badge, pal.accent, pal.accentSoft))
    } else if (onBack != null) {
        bar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(1f)).apply { marginStart = dp(8f) }
        })
    }
    page.addView(bar)
    return bar
}

internal fun VaultActivity.vaultSettingRow(
    parent: LinearLayout,
    title: String,
    subtitle: String,
    valueText: String,
    valueColor: Int,
    iconRes: Int,
    iconTint: Int,
    onClick: () -> Unit,
): LinearLayout {
    val pal = palette
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2f), dp(6f), dp(2f), dp(6f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        attachPressScale(pal.reduceMotion)
    }
    row.addView(vaultBadgeIcon(iconRes, iconTint, 36f, 18f).apply {
        (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(11f)
    })
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
    }
    val titleBtn = action(title, col) { onClick() }.apply {
        background = null
        setTextColor(pal.ink)
        textSize = 14.5f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minHeight = dp(22f)
        minimumHeight = dp(22f)
        setPadding(0, 0, 0, 0)
    }
    col.addView(TextView(this).apply {
        text = subtitle
        textSize = 11.5f
        setTextColor(pal.ink3)
        setPadding(0, dp(2f), 0, 0)
    })
    row.addView(col)
    row.addView(TextView(this).apply {
        text = valueText
        textSize = 12f
        setTextColor(valueColor)
        setTypeface(null, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(4f)
        }
    })
    val chev = ImageView(this).apply {
        val ic = dp(15f)
        layoutParams = LinearLayout.LayoutParams(ic, ic)
        setImageResource(R.drawable.ic_fn_chev_right)
        setColorFilter(pal.ink3)
    }
    row.addView(chev)
    if (!pal.reduceMotion) {
        row.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.976f).scaleY(0.976f).setDuration(90).start()
                    chev.animate().translationX(dpf(3.5f)).setDuration(120).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
                    chev.animate().translationX(0f).setDuration(160).start()
                }
            }
            false
        }
    }
    row.setOnClickListener { titleBtn.performClick() }
    parent.addView(row)
    return row
}

internal fun VaultActivity.vaultPill(text: String, fg: Int, bg: Int): TextView = TextView(this).apply {
    this.text = text
    textSize = 11f
    setTextColor(fg)
    setTypeface(null, Typeface.BOLD)
    background = roundedDrawable(bg, 99f)
    setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
}

internal fun VaultActivity.vaultBadgeIcon(drawableRes: Int, tint: Int, sizeDp: Float = 38f, iconDp: Float = 19f): FrameLayout =
    FrameLayout(this).apply {
        val sz = dp(sizeDp)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        val bg = Color.argb(38, Color.red(tint), Color.green(tint), Color.blue(tint))
        background = roundedDrawable(bg, 12f)
        addView(ImageView(this@vaultBadgeIcon).apply {
            val ic = dp(iconDp)
            layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
            setImageResource(drawableRes)
            setColorFilter(tint)
        })
    }

internal fun VaultActivity.vaultHeroCard(
    title: String,
    subtitle: String,
    iconRes: Int = R.drawable.ic_fn_shield,
    pills: List<String> = emptyList(),
): LinearLayout {
    val pal = palette
    val hero = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = gradientDrawable(0xFF0F172A.toInt(), 0xFF1E293B.toInt(), 24f, 0x2EFFFFFF)
        setPadding(dp(18f), dp(18f), dp(18f), dp(16f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val top = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val orb = FrameLayout(this).apply {
        val sz = dp(48f)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(13f) }
        background = gradientDrawable(pal.accent, pal.accent2, 16f, 0x44FFFFFF)
        addView(ImageView(this@vaultHeroCard).apply {
            val ic = dp(24f)
            layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
            setImageResource(iconRes)
            setColorFilter(Color.WHITE)
        })
    }
    val textCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    textCol.addView(TextView(this).apply {
        text = title
        textSize = 17f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
    })
    textCol.addView(TextView(this).apply {
        text = subtitle
        textSize = 12f
        setTextColor(0xC2FFFFFF.toInt())
        setPadding(0, dp(3f), 0, 0)
    })
    top.addView(orb)
    top.addView(textCol)
    hero.addView(top)

    if (pills.isNotEmpty()) {
        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12f), 0, 0)
        }
        pills.forEachIndexed { idx, p ->
            pillRow.addView(TextView(this).apply {
                text = p
                textSize = 10.5f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = roundedDrawable(0x24FFFFFF, 99f)
                setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dp(6f)
                }
            })
        }
        hero.addView(pillRow)
    }
    page.addView(hero)
    return hero
}

internal fun VaultActivity.vaultCenteredHeroCard(
    title: String,
    subtitle: String,
    iconRes: Int = R.drawable.ic_fn_shield,
    pills: List<String> = emptyList(),
    biometricLabel: String? = null,
    onBiometric: (() -> Unit)? = null,
): LinearLayout {
    val pal = palette
    val heroBg = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(0xFF0F172A.toInt(), 0xFF1E293B.toInt(), 0xFF1E3A8A.toInt()),
    ).apply {
        cornerRadius = dpf(24f)
        setStroke(dp(1f).coerceAtLeast(1), 0x33FFFFFF)
    }
    val hero = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = heroBg
        setPadding(dp(20f), dp(22f), dp(20f), dp(20f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val orb = FrameLayout(this).apply {
        val sz = dp(60f)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { bottomMargin = dp(12f) }
        background = gradientDrawable(pal.accent, pal.accent2, 20f, 0x55FFFFFF)
        addView(ImageView(this@vaultCenteredHeroCard).apply {
            val ic = dp(28f)
            layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
            setImageResource(iconRes)
            setColorFilter(Color.WHITE)
        })
    }
    hero.addView(orb)
    hero.addView(TextView(this).apply {
        text = title
        textSize = 18.5f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
    })
    hero.addView(TextView(this).apply {
        text = subtitle
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(0xC2FFFFFF.toInt())
        setPadding(dp(6f), dp(5f), dp(6f), 0)
    })
    if (pills.isNotEmpty()) {
        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(12f), 0, 0)
        }
        pills.forEachIndexed { idx, p ->
            pillRow.addView(TextView(this).apply {
                text = p
                textSize = 10.5f
                setTextColor(Color.WHITE)
                setTypeface(null, Typeface.BOLD)
                background = roundedDrawable(0x26FFFFFF, 99f)
                setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dp(6f)
                }
            })
        }
        hero.addView(pillRow)
    }
    if (biometricLabel != null && onBiometric != null) {
        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                topMargin = dp(16f)
                bottomMargin = dp(14f)
            }
            setBackgroundColor(0x24FFFFFF)
        }
        hero.addView(divider)
        val fpRing = FrameLayout(this).apply {
            val sz = dp(56f)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { bottomMargin = dp(10f) }
            background = roundedDrawable(0x28FFFFFF, 28f, pal.accent2, 1.5f)
            contentDescription = biometricLabel
            isClickable = true
            isFocusable = true
            attachPressScale(pal.reduceMotion)
            addView(ImageView(this@vaultCenteredHeroCard).apply {
                val ic = dp(28f)
                layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
                setImageResource(R.drawable.ic_fn_fingerprint)
                setColorFilter(Color.WHITE)
            })
        }
        hero.addView(fpRing)
        val bioBtn = action(biometricLabel, hero, primary = true) { onBiometric() }.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            minHeight = dp(38f)
            minimumHeight = dp(38f)
            textSize = 13f
            setPadding(dp(20f), dp(7f), dp(20f), dp(7f))
        }
        fpRing.setOnClickListener { bioBtn.performClick() }
    }
    page.addView(hero)
    return hero
}

internal fun VaultActivity.vaultGlassCard(parent: LinearLayout = page, strong: Boolean = true): LinearLayout {
    val pal = palette
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(if (strong) pal.glassStrong else pal.glass, 22f, pal.border, 1f)
        setPadding(dp(15f), dp(14f), dp(15f), dp(14f))
        dividerDrawable = getDrawable(R.drawable.vault_gap)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        parent.addView(this)
    }
}

internal fun VaultActivity.vaultSectionTitle(text: String, parent: LinearLayout = page): TextView =
    TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(palette.ink3)
        setTypeface(null, Typeface.BOLD)
        setPadding(dp(4f), dp(4f), 0, 0)
        parent.addView(this)
    }

internal fun VaultActivity.stylePrimaryButton(btn: Button) {
    val pal = palette
    btn.isAllCaps = false
    btn.setTextColor(Color.WHITE)
    btn.textSize = 14.5f
    btn.setTypeface(null, Typeface.BOLD)
    btn.background = gradientDrawable(pal.accent, pal.accent2, 16f)
    btn.minHeight = dp(46f)
    btn.minimumHeight = dp(46f)
    btn.setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
    btn.stateListAnimator = null
    btn.attachPressScale(pal.reduceMotion)
}

internal fun VaultActivity.styleTonalButton(btn: Button) {
    val pal = palette
    btn.isAllCaps = false
    btn.setTextColor(pal.accent)
    btn.textSize = 13.5f
    btn.setTypeface(null, Typeface.BOLD)
    btn.background = roundedDrawable(pal.accentSoft, 14f, Color.argb(56, Color.red(pal.accent), Color.green(pal.accent), Color.blue(pal.accent)), 1f)
    btn.minHeight = dp(42f)
    btn.minimumHeight = dp(42f)
    btn.setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
    btn.stateListAnimator = null
    btn.attachPressScale(pal.reduceMotion)
}

internal fun VaultActivity.styleGhostButton(btn: Button, danger: Boolean = false) {
    val pal = palette
    btn.isAllCaps = false
    btn.setTextColor(if (danger) pal.expense else pal.ink2)
    btn.textSize = 13.5f
    btn.setTypeface(null, Typeface.BOLD)
    btn.background = roundedDrawable(
        if (danger) pal.expenseSoft else pal.glassSubtle,
        14f,
        if (danger) Color.argb(72, Color.red(pal.expense), Color.green(pal.expense), Color.blue(pal.expense)) else pal.border,
        1f,
    )
    btn.minHeight = dp(42f)
    btn.minimumHeight = dp(42f)
    btn.setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
    btn.stateListAnimator = null
    btn.attachPressScale(pal.reduceMotion)
}

internal fun VaultActivity.styleVaultInput(editText: EditText) {
    val pal = palette
    editText.setTextColor(pal.ink)
    editText.setHintTextColor(pal.ink3)
    editText.textSize = 14.5f
    editText.background = roundedDrawable(pal.glassSubtle, 14f, pal.border, 1f)
    editText.setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
    editText.minHeight = dp(46f)
}

internal fun computePasswordStrength(password: String): Pair<Int, String> {
    if (password.isEmpty()) return 0 to "未输入"
    var score = 0
    if (password.length >= 8) score++
    if (password.length >= 12) score++
    if (password.any { it.isUpperCase() } && password.any { it.isLowerCase() }) score++
    if (password.any { it.isDigit() } && password.any { !it.isLetterOrDigit() }) score++
    val level = score.coerceIn(1, 4)
    val label = when (level) {
        1 -> "弱"
        2 -> "中"
        3 -> "强"
        else -> "极强"
    }
    return level to label
}

internal fun VaultActivity.createStrengthMeter(parent: LinearLayout): (String) -> Unit {
    val pal = palette
    val wrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val head = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val title = TextView(this).apply {
        text = "口令强度"
        textSize = 11.5f
        setTextColor(pal.ink3)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    val badge = TextView(this).apply {
        textSize = 11.5f
        setTypeface(null, Typeface.BOLD)
    }
    head.addView(title)
    head.addView(badge)
    wrap.addView(head)

    val barsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(6f), 0, 0)
    }
    val segments = List(4) { idx ->
        View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(5f), 1f).apply {
                if (idx > 0) marginStart = dp(5f)
            }
            background = roundedDrawable(pal.border, 99f)
        }.also { barsRow.addView(it) }
    }
    wrap.addView(barsRow)
    parent.addView(wrap)

    var prevLevel = -1
    return { pw ->
        val (level, text) = computePasswordStrength(pw)
        val color = when (level) {
            0 -> pal.ink3
            1 -> pal.expense
            2 -> pal.warn
            3 -> pal.accent
            else -> pal.income
        }
        badge.text = if (pw.isEmpty()) "待输入" else "$text · ${pw.length} 位"
        badge.setTextColor(color)
        segments.forEachIndexed { idx, v ->
            v.background = roundedDrawable(if (idx < level) color else pal.border, 99f)
            if (!pal.reduceMotion && level > prevLevel && idx == level - 1) {
                v.scaleY = 1.45f
                v.animate().scaleY(1f).setDuration(160L).start()
            }
        }
        prevLevel = level
    }
}
