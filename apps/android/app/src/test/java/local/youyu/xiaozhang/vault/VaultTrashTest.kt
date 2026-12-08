package local.youyu.xiaozhang.vault

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.YouyuApplication
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.*

class TrashClockApp : YouyuApplication() {
    @Volatile var nowMs = 1_900_000_000_000L
    override val clock: Clock get() = Clock.fixed(Instant.ofEpochMilli(nowMs),ZoneOffset.UTC)
}

@RunWith(RobolectricTestRunner::class)
@Config(application=TrashClockApp::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class VaultTrashTest {
    private val app get()=RuntimeEnvironment.getApplication() as TrashClockApp
    private val store get()=VaultStore(app.ledger)
    private val window=30L*24*60*60*1000
    private fun random()=UUID.randomUUID().toString()
    private fun sample(title:String, deleted:Long?=null)=VaultEntry(
        random(),title,random(),random(),"com.example.fixture","ab".repeat(32),"example.invalid",random(),random(),deleted)
    private fun <T> disk(action:()->T):T {
        val future=FutureTask(Callable {action()})
        Thread(future).start()
        return future.get()
    }
    private fun seed(master:String,entries:List<VaultEntry>) = disk {
        store.create(master.toCharArray()).use{store.save(it,entries)}
    }
    private fun rows(master:String)=disk{store.unlock(master.toCharArray()).use{it.entries}}
    private fun viewTree(view:View):List<View> = if(view !is ViewGroup) listOf(view) else listOf(view)+(0 until view.childCount).flatMap{viewTree(view.getChildAt(it))}
    private inner class Page(val controller:ActivityController<VaultActivity>){
        val views get()=viewTree(controller.get().window.decorView)
        val buttons get()=views.filterIsInstance<Button>()
        fun waitFor(condition:()->Boolean){
            val stop=System.nanoTime()+22_000_000_000
            while(System.nanoTime()<stop){
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if(condition())return
                Thread.sleep(10)
            }
            throw AssertionError("Expected trash page state missing")
        }
        fun text(fragment:String)=waitFor{views.filterIsInstance<TextView>().any{it.text.toString().contains(fragment)}}
        fun click(label:String,i:Int=0){
            waitFor{buttons.count{it.text.toString()==label}>i}
            buttons.filter{it.text.toString()==label}[i].performClick()
        }
        fun tag(key:String):Button {
            waitFor{buttons.any{it.tag==key}}
            return buttons.single{it.tag==key}
        }
        fun openTrashFromVaultSettings() {
            waitFor { views.any { it.contentDescription == "设置" && it.isClickable } }
            views.single { it.contentDescription == "设置" && it.isClickable }.performClick()
            click("密码回收站")
        }
        fun enterTrash(master:String){
            openTrashFromVaultSettings()
            authenticate(master)
        }
        fun authenticate(master:String){
            input("主密码",master)
            click("验证并打开回收站")
        }
        fun input(label:String,value:String){
            waitFor{views.filterIsInstance<EditText>().any{it.contentDescription==label}}
            views.filterIsInstance<EditText>().single{it.contentDescription==label}.setText(value)
        }
        fun unlock(master:String){input("主密码",master);click("解锁密码库")}
    }
    private fun withPage(block:Page.()->Unit){
        val controller=Robolectric.buildActivity(VaultActivity::class.java).setup().windowFocusChanged(true)
        try{Page(controller).block()}finally{controller.pause().stop().destroy();app.ledger.db.close()}
    }

    @Test fun deleteOnlySecondOfTwoNamesThenAuthenticateAgainAndRestoreEveryField() {
        val master=random()
        val a=sample("同名条目")
        val b=sample(a.title)
        seed(master,listOf(a,b))
        withPage {
            unlock(master)
            click(a.title,1)
            assertTrue(views.filterIsInstance<TextView>().any{it.contentDescription=="条目用户名" && it.text.toString()==b.username})
            click("移入回收站")
            click("取消")
            assertTrue(rows(master)==listOf(a,b))
            click("移入回收站")
            click("确认移入回收站")
            text("密码库已解锁")
            assertTrue(rows(master)==listOf(a,b.copy(deletedAt=app.nowMs)))
            openTrashFromVaultSettings()
            assertFalse(buttons.any{it.tag=="restore:"+b.id})
            authenticate(random())
            text(VaultError.CREDENTIAL.display)
            assertFalse(buttons.any{it.tag=="restore:"+b.id})
            authenticate(master)
            tag("restore:"+b.id)
            controller.windowFocusChanged(false).pause().stop().restart().start().resume().visible().windowFocusChanged(true)
            waitFor{buttons.any{it.text.toString()=="解锁密码库" || it.text.toString()=="验证并打开回收站"}}
            assertFalse(buttons.any{it.tag=="restore:"+b.id})
            if(buttons.any{it.text.toString()=="解锁密码库"}){
                unlock(master)
                openTrashFromVaultSettings()
            }
            authenticate(master)
            tag("restore:"+b.id).performClick()
            waitFor{buttons.none{it.tag=="restore:"+b.id} && buttons.any{it.text.toString()=="返回密码库"}}
            assertTrue(rows(master)==listOf(a,b))
            click("返回密码库")
            openTrashFromVaultSettings()
            waitFor{buttons.any{it.text.toString()=="验证并打开回收站"}}
        }
    }

    @Test fun exactThirtyDaysSamePageExpiryAndOnlyConfirmedExpiredCleanup() {
        val master=random()
        val now=app.nowMs
        val edge=sample("同名删除",now-window)
        val nextDeadline = now + 60_000L
        val late=sample(edge.title,nextDeadline-window)
        val live=sample(edge.title,nextDeadline-window+60_000L)
        val unrelated=sample(edge.title)
        seed(master,listOf(edge,late,live,unrelated))
        app.nowMs = now - 60_000L
        withPage {
            unlock(master)
            enterTrash(master)
            val edgeButton = tag("restore:"+edge.id)
            app.nowMs = now
            edgeButton.performClick()
            waitFor{buttons.none{it.tag=="restore:"+edge.id} && buttons.any{it.tag=="restore:"+late.id}}
            assertTrue(rows(master)==listOf(edge.copy(deletedAt=null),late,live,unrelated))
            val cached=tag("restore:"+late.id)
            app.nowMs = nextDeadline + 1
            cached.performClick()
            waitFor{buttons.none{it.tag=="restore:"+late.id} && buttons.any{it.tag=="restore:"+live.id}}
            assertTrue(rows(master)==listOf(edge.copy(deletedAt=null),late,live,unrelated))
            click("清理过期条目")
            click("取消")
            assertTrue(rows(master).contains(late))
            click("清理过期条目")
            click("确认清理过期条目")
            waitFor{buttons.none{it.tag=="purge:"+late.id} && buttons.any{it.tag=="restore:"+live.id}}
            assertTrue(rows(master)==listOf(edge.copy(deletedAt=null),live,unrelated))
        }
    }

    @Test fun purgeCancellationAndFailedWriteKeepPreviousCiphertextThenPurgeOnlyRequestedId() {
        val master=random()
        val a=sample("同名待删除",app.nowMs)
        val b=sample(a.title,app.nowMs)
        seed(master,listOf(a,b))
        withPage {
            unlock(master)
            enterTrash(master)
            tag("purge:"+b.id).performClick()
            text("备份")
            click("取消")
            tag("purge:"+b.id)
            assertTrue(rows(master)==listOf(a,b))
            val bytes=disk{store.snapshot().second}
            disk{app.ledger.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER deny_purge BEFORE UPDATE ON vault_state BEGIN SELECT RAISE(ABORT,'fixture interrupted'); END")}
            tag("purge:"+b.id).performClick()
            click("确认彻底删除")
            text("失败")
            assertTrue(bytes.contentEquals(disk{store.snapshot().second}))
            assertTrue(rows(master)==listOf(a,b))
            disk{app.ledger.db.openHelper.writableDatabase.execSQL("DROP TRIGGER deny_purge")}
            if(buttons.none{it.text.toString()=="确认彻底删除"})tag("purge:"+b.id).performClick()
            click("确认彻底删除")
            waitFor{buttons.none{it.tag=="purge:"+b.id} && buttons.any{it.tag=="purge:"+a.id}}
            assertTrue(rows(master)==listOf(a))
        }
    }
}
