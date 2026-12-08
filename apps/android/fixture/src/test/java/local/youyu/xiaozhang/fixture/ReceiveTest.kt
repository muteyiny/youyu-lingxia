package local.youyu.xiaozhang.fixture

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Looper
import android.view.autofill.AutofillValue
import android.widget.EditText
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
class ReceiveTest {
    private fun sample() = UUID.randomUUID().toString()
    private fun hash(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun receipt(a: Activity) = JSONObject(File(a.noBackupFilesDir,"p7-fill-result.json").readText())

    @Test fun classifiesActualFieldsIndependentlyAndDropsThemOnRecreation() {
        val firstUser = sample()
        val firstPass = sample()
        val secondUser = sample()
        val secondPass = sample()
        val launch = Intent().putExtra("u1", hash(firstUser)).putExtra("p1", hash(firstPass))
            .putExtra("u2", hash(secondUser)).putExtra("p2", hash(secondPass))
        val c = Robolectric.buildActivity(FormActivity::class.java, launch).setup()
        try {
            val a = c.get()
            val username = a.findViewById<EditText>(R.id.fictional_user)
            val password = a.findViewById<EditText>(R.id.fictional_password)
            val before = receipt(a)
            assertEquals("空",before.getString("username"))
            assertEquals("空",before.getString("password"))
            assertEquals(0,before.getInt("usernameCallbacks"))
            assertEquals(0,before.getInt("passwordCallbacks"))
            username.autofill(AutofillValue.forText(secondUser))
            password.autofill(AutofillValue.forText(firstPass))
            val mixed = receipt(a)
            assertEquals("账号 2",mixed.getString("username"))
            assertEquals("账号 1",mixed.getString("password"))
            password.autofill(AutofillValue.forText(secondPass))
            val correct = receipt(a)
            assertTrue(username.text.toString() == secondUser)
            assertTrue(password.text.toString() == secondPass)
            assertEquals("账号 2",correct.getString("username"))
            assertEquals("账号 2",correct.getString("password"))
            assertEquals(1,correct.getInt("usernameCallbacks"))
            assertEquals(2,correct.getInt("passwordCallbacks"))
            assertTrue(listOf(firstUser,firstPass,secondUser,secondPass).none(correct.toString()::contains))
            c.recreate()
            val fresh = receipt(c.get())
            assertEquals(0,fresh.getInt("usernameCallbacks"))
            assertEquals(0,fresh.getInt("passwordCallbacks"))
            assertTrue(c.get().findViewById<EditText>(R.id.fictional_user).length() == 0)
            assertTrue(c.get().findViewById<EditText>(R.id.fictional_password).length() == 0)
        } finally { c.pause().stop().destroy() }
    }

    @Test fun capturesTheActualParentOriginAndBothVisibleFieldIdentities() {
        for ((scenario,expectedHost) in listOf("native" to null, "https" to "login.youyu-fixture.invalid",
                "wrong-domain" to "other.youyu-fixture.invalid")) {
            val c = Robolectric.buildActivity(FormActivity::class.java,Intent().putExtra("scenario",scenario)).setup().visible()
            try {
                val a = c.get()
                shadowOf(Looper.getMainLooper()).idle()
                // Robolectric API 35 executes the framework's own Autofill structure collection.
                val ctor = AssistStructure::class.java.getConstructor(Activity::class.java,Boolean::class.javaPrimitiveType,Int::class.javaPrimitiveType)
                val structure = ctor.newInstance(a,true,0)
                var matches = 0
                fun visit(node: AssistStructure.ViewNode) {
                    val children = (0 until node.childCount).map(node::getChildAt)
                    val user = children.singleOrNull { it.idEntry == "fictional_user" }
                    val pass = children.singleOrNull { it.idEntry == "fictional_password" }
                    if (user != null && pass != null) {
                        matches++
                        assertEquals(expectedHost,node.webDomain)
                        assertEquals(if (expectedHost != null) "https" else null,node.webScheme)
                        assertTrue(user.autofillHints?.contains("username") == true)
                        assertTrue(pass.autofillHints?.contains("password") == true)
                        assertTrue(user.autofillId != pass.autofillId)
                    }
                    children.forEach(::visit)
                }
                for (i in 0 until structure.windowNodeCount) visit(structure.getWindowNodeAt(i).rootViewNode)
                assertEquals("Expected the two real fields under one parent",1,matches)
            } finally { c.pause().stop().destroy() }
        }
    }
}
