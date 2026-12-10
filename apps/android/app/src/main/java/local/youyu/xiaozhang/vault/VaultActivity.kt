package local.youyu.xiaozhang.vault

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.sqlite.SQLiteException
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.PortableSettings

class VaultActivity : Activity() {
    internal lateinit var page: LinearLayout
    internal var palette: VaultPalette = VaultPalette(
        dark = false, bgTop = 0xFFF1F5FC.toInt(), bgBottom = 0xFFE8F0FA.toInt(),
        glass = 0xDEFFFFFF.toInt(), glassStrong = 0xFAFFFFFF.toInt(), glassSubtle = 0x99FFFFFF.toInt(),
        border = 0x1F0F172A, ink = 0xFF0F172A.toInt(), ink2 = 0xFF334155.toInt(), ink3 = 0xFF64748B.toInt(),
        accent = 0xFF2563EB.toInt(), accent2 = 0xFF06B6D4.toInt(), accentSoft = 0x1E2563EB,
        income = 0xFF059669.toInt(), incomeSoft = 0x1F059669,
        expense = 0xFFE11D48.toInt(), expenseSoft = 0x1FE11D48,
        warn = 0xFFD97706.toInt(), warnSoft = 0x1FD97706,
    )
    internal var onPageCleared: (() -> Unit)? = null
    private val worker = Executors.newSingleThreadExecutor()
    internal val store by lazy { VaultStore((application as YouyuApplication).ledger) }
    private val biometrics by lazy { (application as YouyuApplication).vaultBiometrics(this) }
    @Volatile private var epoch = 0L
    private var session: VaultSession? = null
    internal val clipboard get() = (application as YouyuApplication).vaultClipboard
    private var pageNumber = 0L
    private var needsGate = true
    private var resumed = false
    private var pendingRecovery: CharArray? = null
    private var shownRecovery: TextView? = null
    private var bound = false
    internal var busy = false
        private set
    internal val clock get() = (application as YouyuApplication).clock
    private var trashRoute = false
    companion object { const val OPEN_TRASH = "openVaultTrash" }
    private val inputs = mutableListOf<EditText>()

    private class Challenge(val newAlias: String?) { var cancel: () -> Unit = {} }
    private var challenge: Challenge? = null
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_OFF) lock() }
    }

    private val restored: () -> Unit = {
        runOnUiThread {
            if (!isDestroyed && !isFinishing) {
                lock()
                if (resumed) loadGate("密码库已恢复，请重新验证")
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(state)
        palette = applyVaultAppearance(PortableSettings())
        trashRoute = state?.getBoolean(OPEN_TRASH) ?: intent.getBooleanExtra(OPEN_TRASH, false)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_ALWAYS
        }
        val pad = dp(16f)
        scroll.setPadding(pad, pad, pad, pad)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            scroll.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        scroll.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            dividerDrawable = getDrawable(R.drawable.vault_gap)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            fitsSystemWindows = true
            setPadding(dp(2f), dp(4f), dp(2f), dp(28f))
            isFocusableInTouchMode = true
        }
        scroll.addView(page)
        setContentView(scroll)
        store.ledger.vaultAccess.onReplacement.add(restored)
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(screen, filter)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (needsGate) loadGate()
    }

    override fun onPause() { resumed = false; lock(); super.onPause() }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (!isTopResumedActivity) lock()
        else if (resumed && needsGate) loadGate()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        clipboard.focus(this, hasFocus)
        if (hasFocus && resumed && needsGate) loadGate()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(OPEN_TRASH, trashRoute)
    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        if (!palette.reduceMotion) {
            if (Build.VERSION.SDK_INT >= 34) {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.youyu_pop_in_back, R.anim.youyu_pop_out)
            } else {
                overridePendingTransition(R.anim.youyu_pop_in_back, R.anim.youyu_pop_out)
            }
        }
    }

    override fun onDestroy() {
        store.ledger.vaultAccess.onReplacement.remove(restored)
        unregisterReceiver(screen)
        worker.shutdown()
        super.onDestroy()
    }

    internal fun clearPage() {
        onPageCleared?.invoke()
        onPageCleared = null
        pageNumber++
        pendingRecovery?.fill('\u0000')
        pendingRecovery = null
        shownRecovery?.text = ""
        shownRecovery = null
        inputs.forEach { it.text.clear() }
        inputs.clear()
        wipeChildren(page)
    }

    private fun lock() {
        epoch++
        val pending = challenge
        challenge = null
        pending?.cancel?.invoke()
        pending?.newAlias?.let(::discardKey)
        busy = false
        session?.close()
        session = null
        clearPage()
        needsGate = true
        label("密码库已锁定")
    }

    internal fun label(value: String, size: Float = 14.5f, parent: LinearLayout = page, muted: Boolean = false, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(if (muted) palette.ink3 else palette.ink)
            if (size >= 18f || bold) setTypeface(null, Typeface.BOLD)
            parent.addView(this)
        }

    internal fun action(
        title: String,
        parent: LinearLayout = page,
        primary: Boolean = false,
        tonal: Boolean = false,
        danger: Boolean = false,
        run: () -> Unit,
    ) = Button(this).apply {
        text = title
        when {
            primary -> stylePrimaryButton(this)
            tonal -> styleTonalButton(this)
            else -> styleGhostButton(this, danger)
        }
        parent.addView(this)
        val owner = pageNumber
        setOnClickListener {
            if (session?.closed == true) { lock(); loadGate() }
            else if (!busy && owner == pageNumber) run()
        }
    }

    internal fun secret(title: String, parent: LinearLayout = page): EditText = VaultInput(this).apply {
        contentDescription = title
        hint = title
        isSingleLine = true
        isSaveEnabled = false
        isLongClickable = false
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        styleVaultInput(this)
        inputs.add(this)
        parent.addView(this)
    }

    private fun read(input: EditText) = CharArray(input.length()).also { input.text.getChars(0, it.size, it, 0) }

    private fun loadGate(message: String = "") {
        needsGate = false
        val token = epoch
        clearPage()
        vaultTopBar("密码管理器", "纯本地离线") { finish() }
        vaultHeroCard("正在验证本地密钥库…", "零网络传输 · 离开即自动锁定", R.drawable.ic_fn_shield)
        busy = true
        worker.execute {
            try {
                val exists = store.exists()
                val alias = store.deviceAlias()
                val preferences = PortableSettings.read(store.ledger)
                runOnUiThread {
                    if (epoch == token) {
                        palette = applyVaultAppearance(preferences)
                        bound = alias != null
                        showGate(exists, message)
                    }
                }
            } catch (e: SQLiteException) {
                runOnUiThread {
                    if (epoch == token) {
                        busy = false
                        val card = vaultGlassCard()
                        label("密码库读取失败", 15f, card, bold = true)
                        action("重试", card, primary = true) { loadGate() }
                    }
                }
            }
        }
    }

    private fun showGate(exists: Boolean, message: String) {
        clearPage()
        busy = false
        vaultTopBar("密码管理器", if (exists) "已锁定" else "首次创建") { finish() }

        if (trashRoute && !exists) {
            vaultHeroCard("尚未创建密码库", "请先在密码管理器中创建主密码后再管理回收站", R.drawable.ic_fn_lock)
            val card = vaultGlassCard()
            label("尚未创建密码库", 15f, card, bold = true)
            action("返回", card, primary = true) { finish() }
            return
        }

        vaultCenteredHeroCard(
            title = if (trashRoute) "身份复核 · 密码回收站" else if (exists) "独立加密密码库已锁定" else "创建本地加密密码库",
            subtitle = if (trashRoute) "请重新验证身份以打开 30 天密码回收站"
            else if (exists) "与普通账本完全隔离 · 后台切出或锁屏立即清零内存"
            else "设置 12 至 256 个字符的主密码，保护此设备上的密码库。",
            iconRes = if (exists) R.drawable.ic_fn_shield else R.drawable.ic_fn_key,
            pills = listOf("防截屏保护", "离开即锁", "限时复制"),
            biometricLabel = if (bound && exists) (if (trashRoute) "生物识别验证回收站" else "生物识别解锁") else null,
            onBiometric = if (bound && exists) ({ beginBiometric(null) }) else null,
        ).vaultStaggerIn(0, palette.reduceMotion)

        val authCard = vaultGlassCard(strong = true)
        authCard.vaultStaggerIn(1, palette.reduceMotion)
        lateinit var status: TextView
        val authHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        label(if (exists) "主密码解锁" else "创建主密码", 14.5f, authHead, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        if (exists) {
            action("使用恢复码", authHead) { enterRecovery(status) }.apply {
                background = null
                setTextColor(palette.accent)
                textSize = 12.5f
                minHeight = dp(28f)
                minimumHeight = dp(28f)
                setPadding(dp(6f), dp(2f), dp(2f), dp(2f))
            }
        }
        authCard.addView(authHead)
        label(if (exists) "密码库已锁定" else "设置 12 至 256 个字符的主密码，保护此设备上的密码库。", 12.5f, authCard, muted = true)
        val password = secret("主密码", authCard)
        val confirm = if (!exists) secret("确认主密码", authCard) else null
        status = label(message, 12.5f, authCard).apply {
            setTextColor(if (message.isNotEmpty()) palette.warn else palette.ink3)
        }
        action(
            title = if (trashRoute) "验证并打开回收站" else if (exists) "解锁密码库" else "创建密码库",
            parent = authCard,
            primary = !(bound && exists),
            tonal = bound && exists,
        ) {
            val chars = read(password)
            if (confirm != null && !matches(chars, confirm)) {
                chars.fill('\u0000'); status.text = "两次主密码不一致"; status.setTextColor(palette.expense)
                authCard.vaultShake(palette.reduceMotion)
                return@action
            }
            inputs.forEach { it.text.clear() }
            status.text = "正在验证…"
            status.setTextColor(palette.accent)
            busy = true
            val token = epoch
            worker.execute {
                var result: VaultSession? = null
                val failure = try {
                    result = if (exists) store.unlock(chars) else store.create(chars)
                    null
                } catch (e: VaultFault) { e.reason.display }
                catch (e: SQLiteException) { "密码库读写失败，请重新打开" }
                finally { chars.fill('\u0000') }
                runOnUiThread {
                    if (epoch != token) result?.close()
                    else {
                        busy = false
                        if (result != null) { session = result; authenticatedPage() }
                        else {
                            status.text = failure
                            status.setTextColor(palette.expense)
                            authCard.vaultShake(palette.reduceMotion)
                        }
                    }
                }
            }
        }
    }

    private fun matches(value: CharArray, confirm: EditText): Boolean {
        val repeat = read(confirm)
        return try { value.contentEquals(repeat) } finally { repeat.fill('\u0000') }
    }

    private fun authenticatedPage() {
        if (session?.closed == true) { lock(); loadGate(); return }
        if (trashRoute) trashPage(requireNotNull(session)) else showOpen()
    }

    internal fun showOpen(message: String = "") {
        trashRoute = false
        val current = requireNotNull(session)
        if (current.closed) { lock(); loadGate(); return }
        clearPage()

        val activeCount = current.entries.count { it.deletedAt == null }
        val hasRecovery = VaultEnvelope.parse(current.envelope).hasRecovery

        vaultTopBar(
            title = "密码库已解锁",
            rightActionLabel = "设置",
            rightActionIcon = R.drawable.ic_fn_sliders,
            onRightAction = { vaultSettingsPage(current) },
        ) { finish() }

        vaultHeroCard(
            title = "共 $activeCount 条密码条目",
            subtitle = "所有条目仅保存在本机隔离密文区 · 离开页面立即锁定",
            iconRes = R.drawable.ic_fn_shield,
            pills = listOf(
                if (bound) "生物识别已绑定" else "生物识别未启用",
                if (hasRecovery) "离线恢复码已配置" else "未配置恢复码",
            ),
        ).vaultStaggerIn(0, palette.reduceMotion)

        if (message.isNotEmpty()) {
            val banner = vaultGlassCard(strong = true)
            label(message, 13f, banner, bold = true).setTextColor(palette.income)
            banner.vaultFadePop(palette.reduceMotion)
        }

        entryList(current)
    }

    internal fun vaultSettingsPage(current: VaultSession) {
        if (current.closed) { lock(); loadGate(); return }
        clearPage()

        val trashCount = current.entries.count { it.deletedAt != null }
        val hasRecovery = VaultEnvelope.parse(current.envelope).hasRecovery

        vaultTopBar("密码库设置", badge = "安全中心") { showOpen() }

        // 顶部安全状态概览卡
        val statusCard = vaultGlassCard(strong = true)
        statusCard.vaultStaggerIn(0, palette.reduceMotion)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) }
        }
        label("本机独立密文隔离区", 14.5f, statusCol, bold = true)
        label("防截屏 · 离开即锁 · 剪贴板限时清理", 11.5f, statusCol, muted = true)
        statusRow.addView(statusCol)
        statusRow.addView(vaultPill("已保护", palette.income, palette.incomeSoft))
        statusCard.addView(statusRow)

        vaultSectionTitle("认证与恢复")
        val authSecCard = vaultGlassCard(strong = true)
        authSecCard.vaultStaggerIn(1, palette.reduceMotion)
        vaultSettingRow(
            parent = authSecCard,
            title = "更改主密码",
            subtitle = "修改后需重新绑定本机生物识别",
            valueText = "修改",
            valueColor = palette.accent,
            iconRes = R.drawable.ic_fn_key,
            iconTint = palette.accent,
        ) { changeMaster(current) }
        vaultSettingRow(
            parent = authSecCard,
            title = if (hasRecovery) "更换恢复码" else "生成恢复码",
            subtitle = "离线应急重置主密码，仅本机展示一次",
            valueText = if (hasRecovery) "已配置" else "未配置",
            valueColor = if (hasRecovery) palette.income else palette.warn,
            iconRes = R.drawable.ic_fn_shield,
            iconTint = if (hasRecovery) palette.income else palette.warn,
        ) { offerRecovery(current, hasRecovery) }
        vaultSettingRow(
            parent = authSecCard,
            title = if (bound) "重新绑定生物识别" else "启用生物识别",
            subtitle = "使用 Android Keystore 硬件密钥快捷解封",
            valueText = if (bound) "已绑定" else "未启用",
            valueColor = if (bound) palette.income else palette.ink3,
            iconRes = R.drawable.ic_fn_fingerprint,
            iconTint = palette.accent,
        ) { beginBiometric(current) }

        vaultSectionTitle("系统集成与数据恢复")
        val sysSecCard = vaultGlassCard(strong = true)
        sysSecCard.vaultStaggerIn(2, palette.reduceMotion)
        vaultSettingRow(
            parent = sysSecCard,
            title = "设置系统自动填充",
            subtitle = "在其他应用登录框中离线调用有余灵匣",
            valueText = "去设置",
            valueColor = palette.accent,
            iconRes = R.drawable.ic_fn_bolt,
            iconTint = palette.accent,
        ) {
            val settings = Intent(
                android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                android.net.Uri.parse("package:" + packageName),
            )
            try { startActivity(settings) }
            catch (e: android.content.ActivityNotFoundException) { showOpen("本机没有可打开的自动填充设置入口") }
        }
        vaultSettingRow(
            parent = sysSecCard,
            title = "密码回收站",
            subtitle = "30 天内删除的凭据需重新验证身份后恢复",
            valueText = "$trashCount 条",
            valueColor = if (trashCount > 0) palette.warn else palette.ink3,
            iconRes = R.drawable.ic_fn_trash,
            iconTint = if (trashCount > 0) palette.warn else palette.ink3,
        ) {
            lock(); trashRoute = true; loadGate()
        }

        action("锁定密码库", page, danger = true) { lock(); loadGate() }.apply {
            vaultStaggerIn(3, palette.reduceMotion)
        }
    }

    internal fun detail(entry: VaultEntry) {
        clearPage()
        vaultTopBar(entry.title, entry.group.ifBlank { "密码条目" }) { showOpen() }

        // 账号与密码密文卡片
        val credCard = vaultGlassCard(strong = true)
        credCard.vaultStaggerIn(0, palette.reduceMotion)
        label("用户名", 11.5f, credCard, muted = true, bold = true)
        label(entry.username.ifBlank { "未填写用户名" }, 15.5f, credCard, bold = true).apply {
            text = entry.username
            contentDescription = "条目用户名"
        }

        label("密码", 11.5f, credCard, muted = true, bold = true)
        val masked = "••••••••"
        val value = label(masked, 18f, credCard, bold = true).apply {
            contentDescription = "条目密码"
            isSaveEnabled = false
            setTextIsSelectable(false)
            background = roundedDrawable(palette.glassSubtle, 12f, palette.border, 1f)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }

        val updateStrength = createStrengthMeter(credCard)
        updateStrength(entry.password)

        var visible = false
        lateinit var toggle: Button
        toggle = action("显示密码", credCard, tonal = true) {
            visible = !visible
            value.text = if (visible) entry.password else masked
            value.vaultFadePop(palette.reduceMotion)
            toggle.text = if (visible) "隐藏密码" else "显示密码"
        }

        val copyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val status = label("复制内容保留 30 秒以便粘贴。在后台到期时，下次回到本应用会清理仍属于本次的内容。", 11.5f, credCard, muted = true)
        fun copy(text: String) {
            val ok = clipboard.copy(text)
            status.text = if (ok) "已复制。30 秒后清理，若已切到后台，将在返回本应用时清理。" else "系统未确认复制，请重试"
            status.setTextColor(if (ok) palette.income else palette.expense)
            status.vaultFadePop(palette.reduceMotion)
        }
        action("复制用户名", copyRow) { copy(entry.username) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6f) }
        }
        action("复制密码", copyRow, primary = true) { copy(entry.password) }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6f) }
        }
        credCard.addView(copyRow)

        // 附加元信息与自动填充绑定卡
        if (entry.group.isNotEmpty() || entry.domain.isNotEmpty() || entry.packageName.isNotEmpty() || entry.notes.isNotEmpty()) {
            val metaCard = vaultGlassCard(strong = false)
            metaCard.vaultStaggerIn(1, palette.reduceMotion)
            label("网站、应用绑定与备注", 12f, metaCard, muted = true, bold = true)
            if (entry.group.isNotEmpty()) label("分组 · " + entry.group, 13.5f, metaCard)
            if (entry.domain.isNotEmpty()) label("网站 · " + entry.domain, 13.5f, metaCard)
            if (entry.packageName.isNotEmpty()) label("应用 · " + entry.packageName, 13.5f, metaCard)
            if (entry.notes.isNotEmpty()) label(entry.notes, 13.5f, metaCard)
        }

        val opsCard = vaultGlassCard(strong = true)
        opsCard.vaultStaggerIn(2, palette.reduceMotion)
        action("编辑条目", opsCard, tonal = true) { editEntry(requireNotNull(session), entry) }
        action("移入回收站", opsCard, danger = true) { confirmSoftDelete(requireNotNull(session), entry) }
        action("返回密码库", opsCard) { showOpen() }
    }

    internal fun <T> entryWork(status: TextView, work: () -> T, done: (T) -> Unit) {
        busy = true
        val owner = pageNumber
        val token = epoch
        fun fail(message: String) = runOnUiThread {
            if (epoch == token && owner == pageNumber) {
                busy = false
                status.text = message
                status.setTextColor(palette.expense)
            }
        }
        worker.execute {
            try {
                if (epoch != token) throw VaultFault(VaultError.LOCKED)
                val result = work()
                runOnUiThread { if (epoch == token && owner == pageNumber) { busy = false; done(result) } }
            } catch (e: VaultFault) { fail(e.reason.display) }
            catch (e: SQLiteException) { fail("条目保存失败，原密码库已保留") }
            catch (e: SecurityException) { fail("系统未允许读取应用身份，请重新选择") }
        }
    }

    private fun offerRecovery(current: VaultSession, replacing: Boolean) {
        clearPage()
        vaultTopBar(if (replacing) "更换恢复码" else "保存离线恢复码", "离线应急") { showOpen() }
        vaultHeroCard(
            title = if (replacing) "更换离线恢复码" else "保存离线恢复码",
            subtitle = if (replacing) "核对并保存成功后，旧恢复码将失效。" else "请在设备以外妥善保管这组恢复码。",
            iconRes = R.drawable.ic_fn_key,
        )
        val card = vaultGlassCard(strong = true)
        val generated = VaultRecovery.generate()
        pendingRecovery = generated
        shownRecovery = label(String(generated), 16.5f, card, bold = true).apply {
            contentDescription = "新恢复码"
            isSaveEnabled = false
            setTextIsSelectable(false)
            background = roundedDrawable(palette.accentSoft, 14f, palette.accent, 1f)
            setTextColor(palette.accent)
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
        }
        val confirm = secret("核对恢复码", card)
        val status = label("请重新输入已保存的恢复码以启用它。", 12.5f, card, muted = true)
        action("确认已保存恢复码", card, primary = true) {
            val verified = read(confirm)
            val code = generated.copyOf()
            confirm.text.clear()
            val token = epoch
            busy = true
            worker.execute {
                val failure = try {
                    if (epoch != token) throw VaultFault(VaultError.LOCKED)
                    store.setRecovery(current, code, verified)
                    null
                } catch (e: VaultFault) { e.reason.display }
                catch (e: SQLiteException) { "恢复码保存失败，原密码库已保留" }
                finally { code.fill('\u0000'); verified.fill('\u0000') }
                runOnUiThread {
                    if (token == epoch) {
                        busy = false
                        if (failure == null) showOpen("恢复码已启用")
                        else {
                            status.text = failure
                            status.setTextColor(palette.expense)
                            card.vaultShake(palette.reduceMotion)
                        }
                    }
                }
            }
        }
        action("取消", card) { showOpen() }
    }

    private fun enterRecovery(status: TextView) {
        val token = epoch
        busy = true
        worker.execute {
            val failure = try {
                if (VaultEnvelope.parse(store.snapshot().second).hasRecovery) null else VaultError.NO_RECOVERY.display
            } catch (e: VaultFault) { e.reason.display }
            catch (e: SQLiteException) { "密码库读取失败，请重新打开" }
            runOnUiThread {
                if (token == epoch) {
                    busy = false
                    if (failure == null) resetMaster()
                    else { status.text = failure; status.setTextColor(palette.expense) }
                }
            }
        }
    }

    private fun resetMaster() {
        clearPage()
        vaultTopBar("使用恢复码", "重设主密码") { loadGate() }
        vaultHeroCard(
            title = "通过离线恢复码重设主密码",
            subtitle = "重设成功后，这组恢复码将失效，设备上的生物识别绑定也会解除。请用新主密码解锁后重新设置。",
            iconRes = R.drawable.ic_fn_key,
        )
        val card = vaultGlassCard(strong = true)
        val codeField = secret("恢复码", card)
        val new = secret("新主密码", card)
        val confirm = secret("确认新主密码", card)
        val status = label("", 12.5f, card, muted = true)
        action("重设主密码", card, primary = true) {
            val replacement = read(new)
            if (!matches(replacement, confirm)) {
                replacement.fill('\u0000'); status.text = "两次新主密码不一致"; status.setTextColor(palette.expense)
                card.vaultShake(palette.reduceMotion)
                return@action
            }
            val code = read(codeField)
            inputs.forEach { it.text.clear() }
            val token = epoch
            busy = true
            worker.execute {
                val failure = try {
                    store.resetWithRecovery(code, replacement) { epoch == token }?.let(::discardKey)
                    null
                } catch (e: VaultFault) { e.reason.display }
                catch (e: SQLiteException) { "重设失败，原密码库已保留" }
                finally { code.fill('\u0000'); replacement.fill('\u0000') }
                runOnUiThread {
                    if (epoch == token) {
                        busy = false
                        if (failure == null) loadGate("主密码已重设，请使用新主密码解锁")
                        else {
                            status.text = failure
                            status.setTextColor(palette.expense)
                            card.vaultShake(palette.reduceMotion)
                        }
                    }
                }
            }
        }
        action("取消", card) { loadGate() }
    }

    private fun changeMaster(current: VaultSession) {
        clearPage()
        vaultTopBar("更改主密码", "安全更新") { showOpen() }
        val card = vaultGlassCard(strong = true)
        val old = secret("当前主密码", card)
        val new = secret("新主密码", card)
        val confirm = secret("确认新主密码", card)
        val status = label("改密成功后，需重新绑定生物识别。", 12.5f, card, muted = true)
        action("保存新主密码", card, primary = true) {
            val replacement = read(new)
            if (!matches(replacement, confirm)) {
                replacement.fill('\u0000'); status.text = "两次新主密码不一致"; status.setTextColor(palette.expense)
                card.vaultShake(palette.reduceMotion)
                return@action
            }
            val password = read(old)
            inputs.forEach { it.text.clear() }
            val token = epoch
            busy = true
            worker.execute {
                val error = try {
                    store.changePassword(current, password, replacement)?.let(::discardKey)
                    null
                } catch (e: VaultFault) { e.reason.display }
                catch (e: SQLiteException) { "主密码保存失败，原密码库已保留" }
                finally { password.fill('\u0000'); replacement.fill('\u0000') }
                runOnUiThread {
                    if (token == epoch) {
                        busy = false
                        if (error == null) { bound = false; showOpen("主密码已更改") }
                        else {
                            status.text = error
                            status.setTextColor(palette.expense)
                            card.vaultShake(palette.reduceMotion)
                        }
                    }
                }
            }
        }
        action("取消", card) { showOpen() }
    }

    private fun discardKey(alias: String) {
        if (!alias.startsWith(BIO_ALIAS_PREFIX)) return
        try { biometrics.delete(alias) }
        catch (e: GeneralSecurityException) { android.util.Log.w("Vault", "设备密钥清理未完成") }
        catch (e: IOException) { android.util.Log.w("Vault", "设备密钥服务读取失败") }
        catch (e: ProviderException) { android.util.Log.w("Vault", "设备密钥服务暂不可用") }
    }

    private fun beginBiometric(current: VaultSession?) {
        val token = epoch
        val newAlias = current?.let { BIO_ALIAS_PREFIX + UUID.randomUUID() }
        val generation = current?.generation
        busy = true
        worker.execute {
            var binding: DeviceBinding? = null
            var cipher: Cipher? = null
            val failure = try {
                cipher = if (newAlias != null) biometrics.encrypt(newAlias) else {
                    binding = store.deviceBinding() ?: throw VaultFault(VaultError.CONFLICT)
                    if (!binding.alias.startsWith(BIO_ALIAS_PREFIX)) throw VaultFault(VaultError.FORMAT)
                    biometrics.decrypt(binding.alias, binding.iv)
                }
                null
            } catch (e: KeyPermanentlyInvalidatedException) {
                try {
                    if (binding != null && token == epoch && store.removeInvalidBinding(binding)) discardKey(binding.alias)
                    "生物识别绑定已失效，请使用主密码"
                } catch (cleanup: SQLiteException) {
                    "生物识别绑定已失效，本机绑定未清除，请使用主密码"
                }
            } catch (e: VaultFault) { e.reason.display }
            catch (e: GeneralSecurityException) { "生物识别暂不可用，请使用主密码" }
            catch (e: ProviderException) { "生物识别暂不可用，请使用主密码" }
            catch (e: IOException) { "设备密钥读取失败，请使用主密码" }
            catch (e: SQLiteException) { "密码库读取失败，请重新打开" }
            val operation = cipher
            runOnUiThread {
                if (token != epoch || operation == null) {
                    newAlias?.let(::discardKey)
                    if (token == epoch) bioMessage(requireNotNull(failure))
                } else {
                    val owner = Challenge(newAlias)
                    challenge = owner
                    owner.cancel = biometrics.authenticate(operation) { result ->
                        if (challenge === owner && epoch == token) {
                            challenge = null
                            if (result is BioResult.Success && result.cipher === operation) {
                                finishBiometric(token, current, newAlias, generation, binding, operation)
                            } else {
                                newAlias?.let(::discardKey)
                                bioMessage(if (result == BioResult.Cancelled) "已取消生物识别，可使用主密码" else "生物识别暂不可用，请使用主密码")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun finishBiometric(token: Long, current: VaultSession?, newAlias: String?, generation: Long?, binding: DeviceBinding?, cipher: Cipher) {
        worker.execute {
            var opened: VaultSession? = null
            val error = try {
                if (token != epoch) throw VaultFault(VaultError.LOCKED)
                if (current != null) {
                    val old = store.bindDevice(current, requireNotNull(newAlias), requireNotNull(generation), cipher)
                    old?.let(::discardKey)
                } else opened = store.unlockDevice(requireNotNull(binding), cipher)
                null
            } catch (e: VaultFault) { e.reason.display }
            catch (e: GeneralSecurityException) { "生物识别验证失败，请使用主密码" }
            catch (e: ProviderException) { "生物识别暂不可用，请使用主密码" }
            catch (e: SQLiteException) { "密码库读写失败，原有绑定已保留" }
            if (error != null) newAlias?.let(::discardKey)
            runOnUiThread {
                if (token != epoch) opened?.close()
                else if (error != null) bioMessage(error)
                else {
                    busy = false
                    if (opened != null) session = opened
                    bound = true
                    if (opened != null) authenticatedPage() else showOpen("生物识别已绑定")
                }
            }
        }
    }

    private fun bioMessage(message: String) {
        busy = false
        if (session == null) loadGate(message) else showOpen(message)
    }
}
