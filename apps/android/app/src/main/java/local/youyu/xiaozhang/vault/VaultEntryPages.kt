package local.youyu.xiaozhang.vault

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.util.UUID
import local.youyu.xiaozhang.R

internal class VaultInput(context: Context) : EditText(context) {
    // Native copy/cut/share would bypass the vault's sensitive clip marker and deadline.
    override fun onTextContextMenuItem(id: Int): Boolean = when (id) {
        android.R.id.copy, android.R.id.cut, android.R.id.shareText -> true
        else -> super.onTextContextMenuItem(id)
    }
}

internal fun VaultActivity.textField(
    name: String,
    value: String = "",
    multiLine: Boolean = false,
    parent: LinearLayout = page,
): EditText = VaultInput(this).apply {
    contentDescription = name
    hint = name
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
        (if (multiLine) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
    isSingleLine = !multiLine
    isSaveEnabled = false
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
    imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    isLongClickable = false
    styleVaultInput(this)
    setText(value)
    parent.addView(this)
}

internal fun wipeChildren(group: ViewGroup) {
    for (i in 0 until group.childCount) {
        val child = group.getChildAt(i)
        if (child is ViewGroup) wipeChildren(child)
        if (child is TextView) child.text = ""
        child.setOnClickListener(null)
    }
    group.removeAllViews()
}

private val badgeSwatches = intArrayOf(
    0xFF2563EB.toInt(),
    0xFF8B5CF6.toInt(),
    0xFF10B981.toInt(),
    0xFFF59E0B.toInt(),
    0xFFE11D48.toInt(),
    0xFF06B6D4.toInt(),
)

internal fun VaultActivity.entryList(current: VaultSession) {
    val pal = palette

    // 30 秒剪贴板自动清理反馈横幅（默认隐藏，行内一键复制后展示）
    val clipBanner = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedDrawable(pal.incomeSoft, 16f, Color.argb(90, Color.red(pal.income), Color.green(pal.income), Color.blue(pal.income)), 1f)
        setPadding(dp(12f), dp(9f), dp(10f), dp(9f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        visibility = View.GONE
    }
    clipBanner.addView(ImageView(this).apply {
        val ic = dp(16f)
        layoutParams = LinearLayout.LayoutParams(ic, ic).apply { marginEnd = dp(8f) }
        setImageResource(R.drawable.ic_fn_check)
        setColorFilter(pal.income)
    })
    val clipText = TextView(this).apply {
        text = "已复制密码。30 秒后清理，若已切到后台，将在返回本应用时清理。"
        textSize = 12.5f
        setTextColor(pal.income)
        setTypeface(null, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    clipBanner.addView(clipText)
    clipBanner.addView(TextView(this).apply {
        text = "收起"
        textSize = 11.5f
        setTextColor(pal.income)
        setTypeface(null, Typeface.BOLD)
        background = roundedDrawable(pal.glassStrong, 99f)
        setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
        setOnClickListener { clipBanner.visibility = View.GONE }
    })
    page.addView(clipBanner)

    // 顶部单行搜索框 + 紧凑新增按钮（对齐 .fn-vault-search-row）
    val searchRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val search = textField("搜索密码条目", parent = searchRow).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
    }
    action("新增密码条目", searchRow, primary = true) { editEntry(current, null) }.apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        textSize = 13f
        minHeight = dp(46f)
        minimumHeight = dp(46f)
        setPadding(dp(13f), dp(8f), dp(13f), dp(8f))
    }
    page.addView(searchRow)

    // 分组筛选胶囊条（仅当存在分组时展示）
    val activeEntries = current.entries.filter { it.deletedAt == null }
    val groups = listOf(null) + activeEntries.map { it.group.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    var selectedGroup: String? = null
    val chipsScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val chipsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }
    chipsScroll.addView(chipsRow)
    if (groups.size > 1) page.addView(chipsScroll)

    val rows = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        dividerDrawable = getDrawable(R.drawable.vault_gap)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        page.addView(this)
    }

    lateinit var renderList: () -> Unit

    fun renderChips() {
        wipeChildren(chipsRow)
        groups.forEachIndexed { idx, grp ->
            val active = grp == selectedGroup
            val chip = TextView(this).apply {
                text = if (grp == "全部") "分组：全部" else grp ?: "全部"
                isSelected = active
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (active) Color.WHITE else pal.ink2)
                background = if (active) gradientDrawable(pal.accent, pal.accent2, 99f)
                else roundedDrawable(pal.glassStrong, 99f, pal.border, 1f)
                setPadding(dp(13f), dp(7f), dp(13f), dp(7f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dp(7f)
                }
                attachPressScale(pal.reduceMotion)
                setOnClickListener {
                    selectedGroup = grp
                    renderChips()
                    renderList()
                }
            }
            chipsRow.addView(chip)
        }
    }

    renderList = {
        if (!current.closed) {
            wipeChildren(rows)
            val query = search.text.toString().trim()
            val found = current.entries.filter { e ->
                e.deletedAt == null &&
                    (selectedGroup == null || e.group.trim() == selectedGroup) &&
                    (query.isEmpty() ||
                        listOf(e.title, e.username, e.group, e.notes, e.domain, e.packageName).any { it.contains(query, ignoreCase = true) })
            }
            found.forEachIndexed { idx, entry ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = roundedDrawable(pal.glassStrong, 20f, pal.border, 1f)
                    setPadding(dp(13f), dp(12f), dp(13f), dp(11f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val swatch = badgeSwatches[idx % badgeSwatches.size]
                val monogram = FrameLayout(this).apply {
                    val sz = dp(40f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(11f) }
                    background = roundedDrawable(Color.argb(38, Color.red(swatch), Color.green(swatch), Color.blue(swatch)), 13f)
                    addView(TextView(this@entryList).apply {
                        text = entry.title.trim().take(1).uppercase().ifEmpty { "密" }
                        textSize = 16f
                        setTextColor(swatch)
                        setTypeface(null, Typeface.BOLD)
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
                    })
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                // 保持标题为 Button 且 text == entry.title，确保现有测试与无障碍点击语义一致
                val titleBtn = action(entry.title, col) { detail(entry) }
                titleBtn.background = null
                titleBtn.setTextColor(pal.ink)
                titleBtn.textSize = 15f
                titleBtn.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                titleBtn.minHeight = dp(24f)
                titleBtn.minimumHeight = dp(24f)
                titleBtn.setPadding(0, 0, 0, 0)
                if (entry.username.isNotEmpty()) {
                    col.addView(TextView(this).apply {
                        text = entry.username
                        textSize = 12f
                        setTextColor(pal.ink3)
                        setPadding(0, dp(2f), 0, 0)
                    })
                }
                if (entry.group.isNotEmpty() || entry.domain.isNotEmpty()) {
                    col.addView(TextView(this).apply {
                        text = listOfNotNull(
                            entry.group.takeIf { it.isNotEmpty() },
                            entry.domain.takeIf { it.isNotEmpty() },
                        ).joinToString(" · ")
                        textSize = 11f
                        setTextColor(pal.accent)
                        setPadding(0, dp(2f), 0, 0)
                    })
                }
                topRow.addView(monogram)
                topRow.addView(col)
                topRow.addView(ImageView(this).apply {
                    val ic = dp(16f)
                    layoutParams = LinearLayout.LayoutParams(ic, ic)
                    setImageResource(R.drawable.ic_fn_chev_right)
                    setColorFilter(pal.ink3)
                })
                topRow.setOnClickListener { titleBtn.performClick() }
                card.addView(topRow)

                // 行内密文显示与一键复制条（对齐 .fn-vault-card 底部条）
                val secretRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = roundedDrawable(pal.glassSubtle, 12f, pal.border, 1f)
                    setPadding(dp(11f), dp(6f), dp(6f), dp(6f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(10f)
                    }
                }
                val maskedDots = "••••••••••••"
                val secretTv = TextView(this).apply {
                    text = maskedDots
                    textSize = 13f
                    setTextColor(pal.ink2)
                    isSaveEnabled = false
                    setTextIsSelectable(false)
                    maxLines = 1
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                secretRow.addView(secretTv)

                var revealed = false
                val eyeIcon = ImageView(this).apply {
                    val ic = dp(16f)
                    layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
                    setImageResource(R.drawable.ic_fn_eye)
                    setColorFilter(pal.ink3)
                }
                val eyeBtn = FrameLayout(this).apply {
                    val sz = dp(32f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = dp(4f) }
                    background = roundedDrawable(pal.glassStrong, 10f, pal.border, 1f)
                    contentDescription = "显示密码"
                    isClickable = true
                    isFocusable = true
                    attachPressScale(pal.reduceMotion)
                    addView(eyeIcon)
                    setOnClickListener {
                        if (current.closed) return@setOnClickListener
                        revealed = !revealed
                        secretTv.text = if (revealed) entry.password else maskedDots
                        secretTv.setTextColor(if (revealed) pal.ink else pal.ink2)
                        secretTv.vaultFadePop(pal.reduceMotion)
                        eyeIcon.setColorFilter(if (revealed) pal.accent else pal.ink3)
                        contentDescription = if (revealed) "隐藏密码" else "显示密码"
                    }
                }
                secretRow.addView(eyeBtn)

                val copyIcon = ImageView(this).apply {
                    val ic = dp(15f)
                    layoutParams = FrameLayout.LayoutParams(ic, ic, Gravity.CENTER)
                    setImageResource(R.drawable.ic_fn_copy)
                    setColorFilter(pal.accent)
                }
                val copyBtn = FrameLayout(this).apply {
                    val sz = dp(32f)
                    layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginStart = dp(6f) }
                    background = roundedDrawable(pal.accentSoft, 10f)
                    contentDescription = "复制密码"
                    isClickable = true
                    isFocusable = true
                    attachPressScale(pal.reduceMotion)
                    addView(copyIcon)
                    setOnClickListener {
                        if (current.closed) return@setOnClickListener
                        val ok = clipboard.copy(entry.password)
                        clipBanner.visibility = View.VISIBLE
                        clipText.text = if (ok) "已复制「${entry.title}」密码。30 秒后清理，若已切到后台，将在返回本应用时清理。" else "系统未确认复制，请重试"
                        clipText.setTextColor(if (ok) pal.income else pal.expense)
                        clipBanner.vaultFadePop(pal.reduceMotion)
                        if (ok) {
                            copyIcon.setImageResource(R.drawable.ic_fn_check)
                            copyIcon.setColorFilter(pal.income)
                            postDelayed({
                                copyIcon.setImageResource(R.drawable.ic_fn_copy)
                                copyIcon.setColorFilter(pal.accent)
                            }, 1600L)
                        }
                    }
                }
                secretRow.addView(copyBtn)
                card.addView(secretRow)

                card.attachPressScale(pal.reduceMotion)
                rows.addView(card)
                card.vaultStaggerIn(idx, pal.reduceMotion)
            }
            if (query.isNotEmpty() && found.isEmpty()) {
                val empty = vaultGlassCard(rows, strong = false)
                label("没有匹配的条目", 13.5f, empty, muted = true)
            } else if (found.isEmpty()) {
                val empty = vaultGlassCard(rows, strong = false)
                label("暂无密码条目", 14f, empty, bold = true)
                label("点击上方「新增密码条目」保存网站账号、应用密码与离线备注。", 12f, empty, muted = true)
            }
        }
    }

    val watcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { renderList() }
        override fun afterTextChanged(s: Editable?) {}
    }
    search.addTextChangedListener(watcher)
    onPageCleared = { search.removeTextChangedListener(watcher) }
    if (groups.size > 1) renderChips()
    renderList()
}

internal fun VaultActivity.editEntry(current: VaultSession, original: VaultEntry?) {
    clearPage()
    val pal = palette
    vaultTopBar(if (original == null) "新增密码条目" else "编辑条目", "独立加密") {
        if (original == null) showOpen() else detail(original)
    }

    val id = original?.id ?: UUID.randomUUID().toString()

    // 1. 顶部实时身份识别微卡（随输入条目名/用户名/分组实时更新）
    val idCard = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = roundedDrawable(pal.glassStrong, 20f, pal.border, 1f)
        setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val monoChar = TextView(this).apply {
        text = original?.title?.trim()?.take(1)?.uppercase()?.ifEmpty { "密" } ?: "密"
        textSize = 18f
        setTextColor(Color.WHITE)
        setTypeface(null, Typeface.BOLD)
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
    }
    val monoOrb = FrameLayout(this).apply {
        val sz = dp(44f)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dp(12f) }
        background = gradientDrawable(pal.accent, pal.accent2, 14f)
        addView(monoChar)
    }
    val idCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
    }
    val idTitle = label(original?.title?.ifBlank { "未命名条目" } ?: "未命名条目", 15f, idCol, bold = true)
    val idSub = label(
        listOfNotNull(
            original?.username?.takeIf { it.isNotBlank() } ?: "输入账号 / 手机号 / 邮箱",
            original?.group?.takeIf { it.isNotBlank() },
        ).joinToString(" · "),
        11.5f, idCol, muted = true,
    )
    idCard.addView(monoOrb)
    idCard.addView(idCol)
    idCard.addView(vaultPill("防截屏", pal.income, pal.incomeSoft))
    page.addView(idCard)
    idCard.vaultStaggerIn(0, pal.reduceMotion)

    // 2. 账号与口令核心玻璃卡（密码框内联显隐 + 随机强密 + 四段强度条）
    val credCard = vaultGlassCard(strong = true)
    credCard.vaultStaggerIn(1, pal.reduceMotion)
    label("账号与口令", 12f, credCard, muted = true, bold = true)
    val title = textField("条目名称", original?.title.orEmpty(), parent = credCard)
    val username = textField("用户名", original?.username.orEmpty(), parent = credCard)

    val pwBox = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(pal.glassSubtle, 16f, pal.border, 1f)
        setPadding(dp(12f), dp(10f), dp(12f), dp(12f))
        dividerDrawable = getDrawable(R.drawable.vault_gap)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val pwHead = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    label("密码", 11.5f, pwHead, muted = true, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    var visible = false
    lateinit var visibility: Button
    lateinit var password: EditText
    fun display(show: Boolean) {
        visible = show
        password.transformationMethod = if (show) null else PasswordTransformationMethod.getInstance()
        password.setSelection(password.length())
        password.vaultFadePop(pal.reduceMotion)
        visibility.text = if (show) "隐藏输入密码" else "显示输入密码"
    }
    visibility = action("显示输入密码", pwHead) { display(!visible) }.apply {
        textSize = 11f
        minHeight = dp(28f)
        minimumHeight = dp(28f)
        setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginEnd = dp(6f)
        }
    }
    action("生成随机密码", pwHead, tonal = true) {
        val generated = VaultPasswords.generate()
        try { password.setText(generated, 0, generated.size) } finally { generated.fill('\u0000') }
        display(false)
    }.apply {
        textSize = 11f
        minHeight = dp(28f)
        minimumHeight = dp(28f)
        setPadding(dp(9f), dp(3f), dp(9f), dp(3f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    pwBox.addView(pwHead)

    password = secret("密码", pwBox).apply {
        setText(original?.password.orEmpty())
        background = roundedDrawable(pal.glassStrong, 12f, pal.border, 1f)
    }
    val updateStrength = createStrengthMeter(pwBox)
    updateStrength(original?.password.orEmpty())
    credCard.addView(pwBox)

    // 3. 分组快捷胶囊与网站域名卡片
    val metaCard = vaultGlassCard(strong = true)
    metaCard.vaultStaggerIn(2, pal.reduceMotion)
    label("分组与网站", 12f, metaCard, muted = true, bold = true)
    val quickGroups = listOf("金融", "常用", "开发", "社交", "购物")
    val grpScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    val grpRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    grpScroll.addView(grpRow)
    metaCard.addView(grpScroll)

    val group = textField("分组", original?.group.orEmpty(), parent = metaCard)
    val domain = textField("网站域名", original?.domain.orEmpty(), parent = metaCard)

    fun renderGroupPills() {
        wipeChildren(grpRow)
        val cur = group.text.toString().trim()
        quickGroups.forEachIndexed { idx, g ->
            val act = cur == g
            grpRow.addView(TextView(this).apply {
                text = g
                textSize = 11.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (act) Color.WHITE else pal.ink2)
                background = if (act) gradientDrawable(pal.accent, pal.accent2, 99f)
                else roundedDrawable(pal.glassSubtle, 99f, pal.border, 1f)
                setPadding(dp(11f), dp(5f), dp(11f), dp(5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dp(6f)
                }
                attachPressScale(pal.reduceMotion)
                setOnClickListener {
                    group.setText(g)
                    group.setSelection(g.length)
                    renderGroupPills()
                }
            })
        }
    }
    renderGroupPills()

    // 4. 可折叠：自动填充应用绑定（SHA-256 校验）与离线备注
    val bindCard = vaultGlassCard(strong = true)
    bindCard.vaultStaggerIn(3, pal.reduceMotion)
    var bindExpanded = !original?.packageName.isNullOrEmpty() || !original?.notes.isNullOrEmpty()
    val bindHead = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    label("自动填充应用绑定与备注", 13f, bindHead, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }
    val bindToggleText = TextView(this).apply {
        text = if (bindExpanded) "收起 ▴" else "展开 ▾"
        textSize = 11.5f
        setTextColor(pal.accent)
        setTypeface(null, Typeface.BOLD)
    }
    bindHead.addView(bindToggleText)
    bindCard.addView(bindHead)

    val bindBody = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        dividerDrawable = getDrawable(R.drawable.vault_gap)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        this.visibility = if (bindExpanded) View.VISIBLE else View.GONE
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    bindHead.setOnClickListener {
        bindExpanded = !bindExpanded
        bindBody.visibility = if (bindExpanded) View.VISIBLE else View.GONE
        bindToggleText.text = if (bindExpanded) "收起 ▴" else "展开 ▾"
        if (bindExpanded) bindBody.vaultFadePop(pal.reduceMotion)
    }

    var target = original?.takeIf { it.packageName.isNotEmpty() }?.let { VaultTarget(it.packageName, it.certificate, it.packageName) }
    var selected = false
    val bound = label("", 12f, bindBody, muted = true)
    val status = label("", 12f, bindBody, muted = true)
    val choices = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        dividerDrawable = getDrawable(R.drawable.vault_gap)
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        bindBody.addView(this)
    }
    lateinit var remove: Button
    fun refreshBinding() {
        val pinned = target
        bound.text = if (pinned == null) "尚未绑定应用（SHA-256 签名校验）" else "已绑定应用 " + pinned.packageName + "\n签名 SHA-256 " + pinned.certificate
        remove.visibility = if (pinned == null) View.GONE else View.VISIBLE
    }
    action("选择绑定应用", bindBody, tonal = true) {
        entryWork(status, { VaultTargets.installed(packageManager) }) { apps ->
            wipeChildren(choices)
            for (app in apps) {
                action(app.label + "\n" + app.packageName, choices) {
                    entryWork(status, { VaultTargets.resolve(packageManager, app.packageName) ?: throw VaultFault(VaultError.TARGET) }) {
                        target = it
                        selected = true
                        wipeChildren(choices)
                        refreshBinding()
                    }
                }.contentDescription = "绑定应用：" + app.packageName
            }
            if (apps.isEmpty()) status.text = "没有可选择的已安装应用"
        }
    }
    remove = action("移除应用绑定", bindBody, danger = true) {
        target = null
        selected = true
        wipeChildren(choices)
        refreshBinding()
    }
    refreshBinding()
    val notes = textField("备注", original?.notes.orEmpty(), multiLine = true, parent = bindBody)
    bindCard.addView(bindBody)

    // 实时同步顶部身份微卡与强度条
    fun refreshIdentity() {
        val t = title.text.toString().trim()
        val u = username.text.toString().trim()
        val g = group.text.toString().trim()
        monoChar.text = t.take(1).uppercase().ifEmpty { "密" }
        idTitle.text = t.ifEmpty { "未命名条目" }
        idSub.text = listOfNotNull(u.ifEmpty { "输入账号 / 手机号 / 邮箱" }, g.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }
    val idWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refreshIdentity() }
        override fun afterTextChanged(s: Editable?) {}
    }
    val grpWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { refreshIdentity(); renderGroupPills() }
        override fun afterTextChanged(s: Editable?) {}
    }
    val pwWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            updateStrength(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: Editable?) {}
    }
    title.addTextChangedListener(idWatcher)
    username.addTextChangedListener(idWatcher)
    group.addTextChangedListener(grpWatcher)
    password.addTextChangedListener(pwWatcher)
    onPageCleared = {
        title.removeTextChangedListener(idWatcher)
        username.removeTextChangedListener(idWatcher)
        group.removeTextChangedListener(grpWatcher)
        password.removeTextChangedListener(pwWatcher)
    }

    // 5. 底部双栏保存栏
    val footRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    action("取消", footRow) { if (original == null) showOpen() else detail(original) }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
    }
    action("保存条目", footRow, primary = true) {
        val pinned = target
        val draft = VaultEntry(
            id, title.text.toString(), username.text.toString(), password.text.toString(),
            pinned?.packageName.orEmpty(), pinned?.certificate.orEmpty(), domain.text.toString(), notes.text.toString(), group.text.toString(),
        )
        entryWork(status, {
            if (selected && pinned != null && VaultTargets.resolve(packageManager, pinned.packageName)?.certificate != pinned.certificate)
                throw VaultFault(VaultError.TARGET)
            val saved = draft.copy(domain = VaultTargets.normalizeDomain(draft.domain))
            store.saveEntry(current, original, saved)
            saved
        }) { detail(it) }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f)
    }
    page.addView(footRow)
    footRow.vaultStaggerIn(4, pal.reduceMotion)
}
