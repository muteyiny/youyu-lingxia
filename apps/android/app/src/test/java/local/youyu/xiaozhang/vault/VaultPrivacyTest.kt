package local.youyu.xiaozhang.vault

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import org.junit.Rule
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.MainActivity
import local.youyu.xiaozhang.YouyuApplication
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.*
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowActivity

class PrivacyHostApp : YouyuApplication() {
    var tick = 1_000L
    override val vaultClipboard by lazy { VaultClipboard(this) { tick } }
}

/** Android exposes a setter but no public getter. Record the actual call made by the Activity. */
@Implements(Activity::class)
class VaultWindowShadow : ShadowActivity() {
    var sawRecentsPolicy: Boolean? = null
    @Implementation(minSdk=33) protected fun setRecentsScreenshotEnabled(enabled: Boolean) { sawRecentsPolicy = enabled }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = PrivacyHostApp::class, sdk = [35], shadows=[VaultWindowShadow::class], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VaultPrivacyTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as PrivacyHostApp
    private val clips get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private fun random()=UUID.randomUUID().toString()
    private fun <T> disk(fn:()->T):T {
        val task=FutureTask(Callable{fn()})
        Thread(task).start()
        return task.get()
    }
    private fun tree(v:View):List<View> = if (v !is ViewGroup) listOf(v) else listOf(v) + (0 until v.childCount).flatMap{ tree(v.getChildAt(it)) }
    private fun fixedSample(master:String):VaultEntry = disk {
        val e=VaultEntry(random(),"虚构登录",random(),random())
        val store=VaultStore(app.ledger)
        store.create(master.toCharArray()).use{store.save(it,listOf(e))}
        e
    }
    private inner class Page(val control:ActivityController<VaultActivity>) {
        val activity get()=control.get()
        val views get()=tree(activity.window.decorView)
        fun waitFor(label:String,has:()->Boolean) {
            val until=System.nanoTime()+25_000_000_000
            while(System.nanoTime()<until) {
                shadowOf(Looper.getMainLooper()).idle()
                if(has())return
                Thread.sleep(12)
            }
            throw AssertionError("Missing privacy state: "+label)
        }
        fun button(label:String):Button {
            waitFor(label){views.filterIsInstance<Button>().any{it.text.toString()==label}}
            return views.filterIsInstance<Button>().single{it.text.toString()==label}
        }
        fun click(label:String) { button(label).performClick() }
        fun field():EditText {
            waitFor("master field"){views.filterIsInstance<EditText>().any{it.contentDescription=="主密码"}}
            return views.filterIsInstance<EditText>().single{it.contentDescription=="主密码"}
        }
        fun open(master:String,e:VaultEntry) {
            field().setText(master)
            click("解锁密码库")
            click(e.title)
        }
        fun passwordText(): TextView {
            waitFor("detail"){views.filterIsInstance<TextView>().any{it.contentDescription=="条目密码"}}
            return views.filterIsInstance<TextView>().single{it.contentDescription=="条目密码"}
        }
        fun reveal(e:VaultEntry):TextView {
            val text=passwordText()
            assertTrue(text.text.toString() == "••••••••")
            click("显示密码")
            assertTrue(text.text.toString() == e.password)
            return text
        }
        fun locked(e:VaultEntry) {
            button("解锁密码库")
            assertFalse(views.filterIsInstance<TextView>().any{it.text.toString()==e.password || it.text.toString()==e.title})
        }
    }
    private fun page():Page=Page(Robolectric.buildActivity(VaultActivity::class.java).setup().windowFocusChanged(true))

    @Test fun backgroundScreenOffAndTopResumedLossClearRevealedViewImmediately() {
        val master=random()
        val e=fixedSample(master)
        val p=page()
        try {
            p.open(master,e)
            val shown=p.reveal(e)
            p.control.windowFocusChanged(false).pause().stop()
            assertTrue(shown.text.isNullOrEmpty())
            p.control.restart().start().resume().visible().windowFocusChanged(true)
            p.locked(e)
            p.open(master,e)
            val multi=p.reveal(e)
            p.activity.onTopResumedActivityChanged(false)
            assertTrue(multi.text.isNullOrEmpty())
            p.activity.onTopResumedActivityChanged(true)
            p.locked(e)
            p.open(master,e)
            val screen=p.reveal(e)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(screen.text.isNullOrEmpty())
            p.control.windowFocusChanged(false).pause().stop().restart().start().resume().visible().windowFocusChanged(true)
            p.locked(e)
            p.open(master,e)
            assertTrue(p.passwordText().text.toString()=="••••••••")
        } finally {p.control.pause().stop().destroy();app.ledger.db.close()}
    }

    @Test fun sensitiveViewsRecentsAndSavedStateProtectAgainstRestoreOfVisibleSecret() {
        val master=random()
        val e=fixedSample(master)
        val p=page()
        val saved=Bundle()
        val window=p.activity.window
        assertTrue(window.attributes.flags and FLAG_SECURE != 0)
        assertTrue(Shadow.extract<VaultWindowShadow>(p.activity).sawRecentsPolicy == false)
        val credential=p.field()
        assertFalse(credential.isSaveEnabled)
        assertTrue(credential.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        val lineage=generateSequence(credential as View?) {it.parent as? View}.toList()
        assertTrue(lineage.any{it.importantForAutofill == View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS})
        assertTrue(lineage.any{it.importantForContentCapture == View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS})
        p.open(master,e)
        val revealed=p.reveal(e)
        p.click("返回密码库")
        assertTrue(revealed.text.isNullOrEmpty())
        p.click(e.title)
        val shown=p.reveal(e)
        p.control.saveInstanceState(saved).pause().stop().destroy()
        assertTrue(shown.text.isNullOrEmpty())
        val recreated=Page(Robolectric.buildActivity(VaultActivity::class.java).create(saved).start().restoreInstanceState(saved).resume().visible().windowFocusChanged(true))
        try {
            recreated.locked(e)
            recreated.open(master,e)
            assertTrue(recreated.passwordText().text.toString()=="••••••••")
        } finally {recreated.control.pause().stop().destroy();app.ledger.db.close()}
    }

    @Test fun clipboardDeadlineAndSameTextReplacementPreserveLaterOwner() {
        val master=random()
        val e=fixedSample(master)
        val p=page()
        fun text()=clips.primaryClip?.getItemAt(0)?.text?.toString()
        try {
            p.open(master,e)
            p.click("复制密码")
            assertTrue(text()==e.password)
            assertTrue(clips.primaryClipDescription?.extras?.getBoolean("android.content.extra.IS_SENSITIVE")==true)
            app.tick+=29_999
            shadowOf(Looper.getMainLooper()).idleFor(29_999,java.util.concurrent.TimeUnit.MILLISECONDS)
            assertTrue(text()==e.password)
            app.tick+=1
            shadowOf(Looper.getMainLooper()).idleFor(1,java.util.concurrent.TimeUnit.MILLISECONDS)
            assertFalse(clips.hasPrimaryClip())
            for(later in listOf(e.password,random())) {
                p.click("复制密码")
                clips.setPrimaryClip(ClipData.newPlainText("另一来源",later))
                app.tick+=30_000
                app.vaultClipboard.expireIfDue()
                assertTrue(text()==later)
            }
            p.click("复制密码")
            app.tick+=20_000
            p.click("复制用户名")
            app.tick+=10_000
            app.vaultClipboard.expireIfDue()
            assertTrue(text()==e.username)
            app.tick+=20_000
            app.vaultClipboard.expireIfDue()
            assertFalse(clips.hasPrimaryClip())
        } finally {p.control.pause().stop().destroy();app.ledger.db.close()}
    }

    @Test fun ordinaryLedgerFocusClearsExpiredOwnedCopyAfterVaultExit() {
        val master=random()
        val e=fixedSample(master)
        val p=page()
        p.open(master,e)
        p.reveal(e)
        p.click("复制密码")
        p.control.windowFocusChanged(false).pause().stop().destroy()
        app.tick+=30_000
        try {
            assertTrue(clips.hasPrimaryClip())
            ActivityScenario.launch(MainActivity::class.java).use { home ->
                home.onActivity { it.onWindowFocusChanged(true) }
                compose.waitForIdle()
                assertFalse(clips.hasPrimaryClip())
            }
        } finally {app.ledger.db.close()}
    }
}
