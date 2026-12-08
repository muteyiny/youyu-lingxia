package local.youyu.xiaozhang.platform

import android.app.Activity
import android.app.KeyguardManager
import android.app.assist.AssistStructure
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.view.inputmethod.EditorInfo
import android.widget.*
import java.util.concurrent.Executors
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.vault.*

@Suppress("DEPRECATION")
class VaultFillActivity : Activity() {
    private val app get() = application as YouyuApplication
    private val store by lazy { VaultStore(app.ledger) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var page: LinearLayout
    private var ticket: FillTicket? = null
    private var choices: Choices? = null
    private var busy = false
    private var ended = false
    private class Choices(val generation: Long,val envelope: ByteArray,val entries: List<VaultEntry>)

    override fun onCreate(state: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(state)
        setResult(RESULT_CANCELED,Intent().putExtras(Bundle()))
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // P7.5-04：控件之间 10dp 间距（纸页样式由 Theme.Youyu.Vault 提供）
            dividerDrawable = getDrawable(local.youyu.xiaozhang.R.drawable.vault_gap)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
            fitsSystemWindows = true
            isFocusableInTouchMode = true
            val inset = (20 * resources.displayMetrics.density).toInt()
            setPadding(inset,inset,inset,inset)
        }
        setContentView(ScrollView(this).apply {
            // 页面容器的 fitsSystemWindows 会以系统边距覆盖自身内边距，20dp 页边距设在外层滚动容器上
            (20 * resources.displayMetrics.density).toInt().let { setPadding(it, it, it, it) }
            addView(page)
        })
        val source = intent.data
        if (state != null || source?.scheme != "youyu-fill" || locked()) { cancel(); return }
        val current = app.fillRequests.claim(source.schemeSpecificPart,systemForm(),::cancel)
        if (current == null) { cancel(); return }
        ticket = current
        worker.execute {
            try {
                val preferences=local.youyu.xiaozhang.store.PortableSettings.read(app.ledger)
                runOnUiThread { if(valid(current)) {
                    applyVaultAppearance(preferences)
                    showAuthentication(current)
                } }
            } catch(e: SQLiteException) { runOnUiThread(::cancel) }
        }
    }

    private fun showAuthentication(current: FillTicket) {
        label("验证本次填充",24f)
        label("应用 · " + current.form.component.packageName)
        if (current.form.domain.isNotEmpty()) label("网站 · https://" + current.form.domain)
        val input = VaultInput(this).apply {
            hint = "主密码"
            contentDescription = "主密码"
            isSingleLine = true
            isSaveEnabled = false
            isLongClickable = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            page.addView(this)
        }
        val status = label("")
        button("验证本次填充") {
            if (!busy && valid(current)) {
                val value = CharArray(input.length()).also { input.text.getChars(0,it.size,it,0) }
                input.text.clear()
                status.text = "正在验证…"
                authenticate(current,value)
            }
        }
        button("取消",::cancel)
    }

    private fun locked() = getSystemService(KeyguardManager::class.java).isDeviceLocked
    private fun systemForm(): VaultFillForm? =
        intent.getParcelableExtra<AssistStructure>(AutofillManager.EXTRA_ASSIST_STRUCTURE)?.let { vaultFillForm(it) }

    private fun valid(owner: FillTicket): Boolean {
        if (!ended && ticket === owner && app.fillRequests.live(owner) && !locked() && systemForm() == owner.form) return true
        cancel()
        return false
    }

    private fun authenticate(owner: FillTicket,password: CharArray) {
        busy = true
        worker.execute {
            var matched: Choices? = null
            val failure = try {
                if (!store.exists()) "尚未创建密码库" else {
                    store.unlock(password).use { opened ->
                        matched = Choices(opened.generation,opened.envelope,opened.entries.filter(owner.form::accepts))
                    }
                    null
                }
            } catch (e: VaultFault) { e.reason.display }
            catch (e: SQLiteException) { "密码库读取失败，请重新请求填充" }
            finally { password.fill('\u0000') }
            runOnUiThread {
                if (!valid(owner)) return@runOnUiThread
                busy = false
                val result = matched
                if (failure != null || result == null || result.entries.isEmpty()) {
                    noCredentials(owner,failure ?: "此目标没有已绑定的条目")
                } else {
                    wipeChildren(page)
                    choices = result
                    label("选择填充账号",24f)
                    label("应用 · " + owner.form.component.packageName)
                    if (owner.form.domain.isNotEmpty()) label("网站 · https://" + owner.form.domain)
                    for (entry in result.entries) {
                        val id = entry.id
                        button(entry.title + " · " + entry.username) { if (!busy && valid(owner)) choose(owner,id) }
                            .tag = "fill:" + id
                    }
                    button("取消",::cancel)
                }
            }
        }
    }

    private fun choose(owner: FillTicket,id: String) {
        val current = choices ?: return
        val entry = current.entries.singleOrNull { it.id == id && owner.form.accepts(it) } ?: return
        busy = true
        worker.execute {
            val failure = try {
                store.requireCurrent(current.generation,current.envelope)
                null
            } catch (e: VaultFault) { e.reason.display }
            catch (e: SQLiteException) { "密码库读取失败，请重新请求填充" }
            runOnUiThread {
                if (!valid(owner)) return@runOnUiThread
                busy = false
                if (failure != null) { noCredentials(owner,failure); return@runOnUiThread }
                val form = owner.form
                // A result without a presentation cannot offer its cached values in the dropdown again.
                val builder = if (Build.VERSION.SDK_INT >= 28) Dataset.Builder() else Dataset.Builder(fillLabel("所选账号"))
                val selected = builder.setValue(form.userId,AutofillValue.forText(entry.username))
                    .setValue(form.passwordId,AutofillValue.forText(entry.password)).build()
                if (!app.fillRequests.consume(owner)) { cancel(); return@runOnUiThread }
                ended = true
                ticket = null
                clearChoices()
                val result = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT,selected)
                if (Build.VERSION.SDK_INT >= 31) result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET,true)
                setResult(RESULT_OK,result)
                finish()
            }
        }
    }

    private fun noCredentials(owner: FillTicket,message: String) {
        if (!app.fillRequests.consume(owner)) { cancel(); return }
        ticket = null
        clearChoices()
        label(message)
        button("关闭",::cancel)
    }

    private fun label(value: String,size: Float = 16f) = TextView(this).apply {
        text = value; textSize = size; isSaveEnabled = false; page.addView(this)
    }
    private fun button(value: String,action: () -> Unit) = Button(this).apply {
        text = value; isSaveEnabled = false; setOnClickListener { action() }; page.addView(this)
    }
    private fun clearChoices() {
        choices = null
        wipeChildren(page)
    }
    private fun cancel() {
        if (ended) return
        ended = true
        ticket?.let { app.fillRequests.revoke(it.token) }
        ticket = null
        clearChoices()
        finish()
    }
    override fun onPause() { cancel(); super.onPause() }
    override fun onTopResumedActivityChanged(top: Boolean) {
        super.onTopResumedActivityChanged(top)
        if (!top) cancel()
    }
    override fun onDestroy() { cancel(); worker.shutdown(); super.onDestroy() }
}
