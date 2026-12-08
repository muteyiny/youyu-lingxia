package local.youyu.xiaozhang.fixture

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.util.AtomicFile
import android.view.View
import android.view.ViewStructure
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

private enum class Scenario(val key: String, val label: String, val origin: String?) {
    Native("native", "原生表单", null),
    Https("https", "正确 HTTPS 域名", "https://login.youyu-fixture.invalid"),
    WrongDomain("wrong-domain", "错误 HTTPS 域名", "https://other.youyu-fixture.invalid")
}

private fun Intent.digest(name: String): String? =
    getStringExtra(name)?.takeIf { value -> value.matches(Regex("[0-9a-f]{64}")) }

private fun classify(text: CharSequence, hashes: List<String?>): String {
    if (text.isEmpty()) return "空"
    if (hashes.all { it == null }) return "未配置校验"
    val bytes = text.toString().toByteArray(Charsets.UTF_8)
    val actual = try {
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    } finally {
        bytes.fill(0)
    }
    val matched = hashes.indexOf(actual)
    return if (matched >= 0) "账号 ${matched + 1}" else "不匹配"
}

class FormActivity : Activity() {
    private lateinit var user: EditText
    private lateinit var password: EditText
    private lateinit var status: TextView
    private var userCallbacks = 0
    private var passwordCallbacks = 0
    private val scenario by lazy { Scenario.entries.firstOrNull { it.key == intent.getStringExtra("scenario") } ?: Scenario.Native }
    private val userHashes by lazy { listOf(intent.digest("u1"), intent.digest("u2")) }
    private val passwordHashes by lazy { listOf(intent.digest("p1"), intent.digest("p2")) }

    override fun onCreate(state: Bundle?) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(state)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
        }
        val scroll = ScrollView(this).apply { addView(body) }
        setContentView(scroll)
        val pad = (20 * resources.displayMetrics.density).toInt()
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            @Suppress("DEPRECATION")
            view.setPadding(pad, insets.systemWindowInsetTop + pad, pad, insets.systemWindowInsetBottom + pad)
            insets
        }
        body.addView(TextView(this).apply { text = "跨应用填充 · ${scenario.label}"; textSize = 23f })
        scenario.origin?.let { domain -> body.addView(TextView(this).apply { text = domain }) }

        // These two controlled HTTPS origins exercise Android's ViewStructure origin metadata.
        // No browser, remote request, or caller-provided URL participates in this fixture.
        val fields = object : LinearLayout(this) {
            override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
                super.onProvideAutofillStructure(structure, flags)
                scenario.origin?.let(structure::setWebDomain)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        }
        body.addView(fields)
        status = TextView(this).apply { id = R.id.fill_result }
        user = field(R.id.fictional_user, "虚构用户名", View.AUTOFILL_HINT_USERNAME, false)
        password = field(R.id.fictional_password, "虚构密码", View.AUTOFILL_HINT_PASSWORD, true)
        fields.addView(user)
        fields.addView(password)
        body.addView(Button(this).apply {
            text = "请求系统填充"
            setOnClickListener {
                user.requestFocus()
                getSystemService(AutofillManager::class.java)?.requestAutofill(user)
            }
        })
        body.addView(status)
        for (choice in Scenario.entries.filter { it != scenario }) {
            body.addView(Button(this).apply {
                text = "切换到${choice.label}"
                setOnClickListener {
                    val next = Intent(this@FormActivity, FormActivity::class.java).putExtra("scenario", choice.key)
                    for (key in listOf("u1", "p1", "u2", "p2")) {
                        intent.digest(key)?.let { next.putExtra(key, it) }
                    }
                    getSystemService(AutofillManager::class.java)?.cancel()
                    startActivity(next)
                    finish()
                }
            })
        }
        report()
    }

    private fun field(viewId: Int, label: String, hintType: String, isPassword: Boolean): EditText =
        object : EditText(this) {
            override fun autofill(value: AutofillValue) {
                super.autofill(value)
                if (isPassword) passwordCallbacks++ else userCallbacks++
                report()
            }

            override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(info)
                info.isPassword = true
                info.text = if (length() == 0) "" else "已填入"
            }
        }.apply {
            id = viewId
            hint = label
            isSingleLine = true
            isSaveEnabled = false
            isLongClickable = false
            inputType = InputType.TYPE_CLASS_TEXT or if (isPassword) InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            transformationMethod = PasswordTransformationMethod.getInstance()
            imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setAutofillHints(hintType)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        }

    private fun report() {
        val username = classify(user.text, userHashes)
        val secret = classify(password.text, passwordHashes)
        status.text = "用户名字段 · $username · 回调 $userCallbacks\n密码字段 · $secret · 回调 $passwordCallbacks"
        val receipt = JSONObject().put("client", packageName).put("scenario", scenario.key)
            .put("username", username).put("password", secret)
            .put("usernameCallbacks", userCallbacks).put("passwordCallbacks", passwordCallbacks)
        val target = AtomicFile(File(noBackupFilesDir, "p7-fill-result.json"))
        val out = target.startWrite()
        try {
            out.write(receipt.toString().toByteArray(Charsets.UTF_8))
            target.finishWrite(out)
        } finally {
            if (out.fd.valid()) target.failWrite(out)
        }
    }
}
