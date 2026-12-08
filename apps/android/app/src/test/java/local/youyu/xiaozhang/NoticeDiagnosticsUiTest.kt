package local.youyu.xiaozhang

import android.content.ComponentName
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import java.io.File
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NoticeDiagnosticsUiTest:FileUiActions() {
    private val app get()=RuntimeEnvironment.getApplication() as FilePickerApplication
    private fun tap(text:String){waitFor(text);ui.onNodeWithText(text).performScrollTo().performClick()}
    private fun grant(on:Boolean) {
        val component=ComponentName(app,DemoNotificationListener::class.java).flattenToString()
        Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners",if(on) component else "")
        app.recognition.refreshAccess()
    }
    private fun pending(source:PaymentSource) = onDisk {
        val store=app.ledger;val now=System.currentTimeMillis();val input=fixturePayment(now,source)
        val id=requireNotNull(store.acceptNotice(input,now-5000));store.attemptNotice(id,now-5000,Ledger::failLocked)
        store.attemptNotice(id,now,Ledger::failLocked);id
    }
    private fun archive(name:String) {
        app.ledger.db.close();app.getDatabasePath("personal-ledger.db").copyTo(File(diagFiles,"$name.db"),true)
    }
    @Test fun cancelFromDiagnosticsAndRevokeOtherPendingSource() {
        grant(true);app.recognition.enable(true);for(source in listOf(PaymentSource.WECHAT,PaymentSource.ALIPAY)) app.recognition.allow(source,true)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("你好，");val id=pending(PaymentSource.WECHAT)
            tab("我的");tap("支付观察");tap("查看处理记录");waitFor("等待重试")
            File(diagFiles,"retry-page.txt").writeText(ui.onNodeWithText("等待重试",substring=true).printToString()+ui.onNodeWithText("取消处理").printToString())
            tap("取消处理");waitFor("已取消处理");assertEquals("CANCELLED",onDisk {app.ledger.dao.work(id).state})
            val revoked=pending(PaymentSource.ALIPAY);grant(false);waitFor("通知使用权已撤回")
            assertEquals("REVOKED",onDisk {app.ledger.dao.work(revoked).state})
            File(diagFiles,"cancel-revoke-page.txt").writeText(ui.onNodeWithText("已取消处理",substring=true).printToString()+ui.onNodeWithText("已撤回",substring=true).printToString())
        };archive("cancelled")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ManualCaptureFallbackTest:FileUiActions() {
    private val app get()=RuntimeEnvironment.getApplication() as FilePickerApplication
    private fun tap(text:String){waitFor(text);ui.onNodeWithText(text).performScrollTo().performClick()}
    @Test fun manualPaymentAndPrincipalWithAccessOff() {
        onDisk {
            val store=app.ledger;store.initialize();store.saveAccount(null,"虚构零钱","零钱","",10000)
            store.saveAccount(null,"虚构白条","白条","",2000);store.saveAccount(null,"虚构月付","月付","",2000)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("你好，");assertFalse(app.recognition.hasAccess());tab("账单")
            for(label in listOf("虚构微信消费","虚构支付宝消费")) {
                ui.onNodeWithContentDescription("新增一笔").performClick();input("金额（元）","7.31");input("商家或来源",label)
                // 商家名本身就在弹层输入框里，须等弹层关闭（保存完成）后再核对列表，否则下一次点加号会落在仍未关闭的弹层遮罩上。
                tap("资金账户 · 账户待确认");tap("虚构零钱 · 零钱");ui.onNodeWithText("保存账单").assertIsDisplayed().performClick()
                ui.waitUntil(15000) {ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()};waitFor(label)
            }
            File(diagFiles,"manual-bills.txt").writeText(listOf("虚构微信消费","虚构支付宝消费").joinToString("\n") {ui.onNodeWithText(it,substring=true).printToString()})
            tab("首页")
            for(kind in listOf("白条","月付")) {
                ui.selectWalletGroup("信用账户");tap("记一笔还款");ui.onNode((hasContentDescription("还款本金（元）") or hasText("还款本金（元）")) and hasSetTextAction())
                    .performScrollTo().performTextReplacement("3.00")
                tap("付款账户 · 请选择");tap("虚构零钱 · 零钱");tap("待还信用账户 · 请选择");tap("虚构$kind · $kind")
                File(diagFiles,"manual-$kind.txt").writeText(listOf("付款账户 · 虚构零钱 · 零钱","待还信用账户 · 虚构$kind · $kind","保存还本金").joinToString("\n") { ui.onNodeWithText(it).printToString() })
                button("保存还本金");ui.waitUntil(15000) {ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()}
            }
        }
        onDisk {val view=app.ledger.view();assertEquals(4,view.entries.size);assertEquals(1462L,periodTotals(view.entries).net)}
        app.ledger.db.close();app.getDatabasePath("personal-ledger.db").copyTo(File(diagFiles,"manual.db"),true)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application=YouyuApplication::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NoticeCancelColdTest {
    @Test fun reopenCancelledAndRedeliver() = onDisk {
        val app=RuntimeEnvironment.getApplication() as YouyuApplication;val path=app.getDatabasePath("cold.db")
        path.parentFile!!.mkdirs();File(diagFiles,"cancelled.db").copyTo(path,true)
        val store=Ledger(Ledger.open(app,path.name));try {
            store.initialize()
            for(job in store.dao.recentWork(0,10)) {
                val input=fixturePayment(job.posted,PaymentSource.valueOf(job.source));val now=System.currentTimeMillis()
                assertEquals(job.id,store.acceptNotice(input,now));assertEquals(job.id,store.acceptNotice(input.copy(posted=now+1),now))
                store.attemptNotice(job.id,now+35000);assertEquals(job.state,store.dao.work(job.id).state)
                assertNull(store.dao.work(job.id).due)
            }
            assertEquals(2,store.dao.recentWork(0,10).size);assertTrue(store.dao.history().isEmpty())
        } finally {store.db.close()};path.copyTo(File(diagFiles,"cancel-cold.db"),true);Unit
    }
}
