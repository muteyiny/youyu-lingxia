package local.youyu.xiaozhang

import android.app.Notification
import android.content.ComponentName
import android.content.Intent
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AutoBookingUiTest : FileUiActions() {
    private val app get()=RuntimeEnvironment.getApplication() as FilePickerApplication
    private val posted=System.currentTimeMillis()
    private val at=LocalDateTime.of(2026,11,19,12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val trace=StringBuilder()
    private fun <T> io(work:()->T): T {
        val task=FutureTask(Callable(work));Thread(task).start();return task.get()
    }
    private fun tap(label: String) {
        try { ui.waitUntil(20000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: ComposeTimeoutException) { throw AssertionError(label+"\n"+ui.onAllNodes(isRoot()).printToString(),e) }
        val node=ui.onNodeWithText(label)
        node.performScrollTo();trace.appendLine(node.printToString());node.performClick()
    }
    private fun idle(scene: ActivityScenario<MainActivity>) {
        lateinit var m: LedgerModel
        scene.onActivity { m=ViewModelProvider(it)[LedgerModel::class.java] }
        ui.waitUntil(20000) {ui.waitForIdle();assertNull(m.error);!m.busy && m.data!=null}
    }
    private fun post(n: Int, tail: Boolean=false): StatusBarNotification {
        val body="支付成功 ¥12.30；商家：云禾书店；交易号：BOOK-"+n+if(tail) "；付款方式：青溪银行 尾号 4321" else ""
        val notice=Notification.Builder(app,"fiction").setContentTitle("微信支付").setContentText(body).setWhen(at).build()
        val pkg="com.tencent.mm"
        val sbn=StatusBarNotification(pkg,pkg,n,null,10000,1,0,notice,Process.myUserHandle(),posted+if(tail) 1 else 0)
        val capture=app.recognition
        val before=capture.changes.value
        capture.posted(sbn)
        ui.waitUntil(20000) {capture.changes.value>before}
        return sbn
    }
    private fun prompt(category: String) {
        val text="已记账 ¥12.30 · "+category
        waitFor(text);trace.appendLine(ui.onNodeWithText(text).printToString())
    }
    private fun setup() {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners",
            ComponentName(app,DemoNotificationListener::class.java).flattenToString())
        app.recognition.allow(PaymentSource.WECHAT,true);app.recognition.enable(true)
    }
    private fun readFile(scene: ActivityScenario<MainActivity>) {
        importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"two-orders")
        waitFor("新增 0 · 已匹配 2");button("确认导入");waitFor("已确认导入");button("关闭");idle(scene)
    }
    @Test fun editFromHintThenApplyTwoBookRulesAndUndoAfterSwitchingDefault() {
        setup()
        val day=businessDay(at)
        val acct=io {
            val s=Ledger(app.ledger.db){at-1}
            s.initialize()
            s.saveBudget(BudgetPeriod("nov",DAILY,BudgetCycle.MONTH,day.withDayOfMonth(1),day.withDayOfMonth(30),10000,emptyMap()),null)
            s.saveAccount(null,"青溪","现金","",10000)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，");idle(scene);tab("我的")
            tap("账本管理");tap("旅行账本")
            post(7101);prompt("待分类");button("修改")
            tap("账本 · 日常账本");tap("旅行账本")
            tap("分类 · 餐饮");tap("购物")
            tap("资金账户 · 账户待确认");tap("青溪 · 现金")
            input("备注","只改这笔");ui.onNodeWithText("保存账单").assertIsDisplayed().performClick();idle(scene)
            assertTrue(io {app.ledger.dao.merchantRules().isEmpty()})
            post(7101,true)
            post(7102);prompt("待分类");button("修改")
            tap("分类 · 待分类");tap("交通");tap("以后该商家也用此分类")
            ui.onNodeWithText("保存账单").assertIsDisplayed().performClick();idle(scene)
            post(7103);prompt("交通")
            readFile(scene);readFile(scene)
            tap("自动记账默认账本 · 日常账本");tap("旅行账本");idle(scene)
            post(7104);prompt("待分类");button("修改")
            tap("分类 · 待分类");tap("餐饮");tap("以后该商家也用此分类")
            ui.onNodeWithText("保存账单").assertIsDisplayed().performClick();idle(scene)
            post(7105);prompt("餐饮");idle(scene);button("撤销");idle(scene)
            post(7105);idle(scene)
            tab("统计");waitFor("净支出")
        }
        io {
            app.ledger.db.close()
            val s=Ledger(Ledger.open(app))
            try {
                fun bill(n: Int)=s.dao.latest(s.dao.byEvidence(externalKey(StatementSource.WECHAT,"BOOK-"+n)).ticketId)
                val v=s.view()
                assertEquals(TRAVEL,v.profile.defaultBookId);assertEquals(2,v.merchantRules.size)
                assertEquals(TRAVEL,bill(7101).bookId);assertEquals(acct,bill(7101).accountId)
                assertEquals("购物",v.category(bill(7101).categoryId).name);assertEquals("只改这笔",bill(7101).memo)
                assertEquals("交通",v.category(bill(7103).categoryId).name);assertEquals(1,bill(7103).version)
                assertEquals("餐饮",v.category(bill(7105).categoryId).name)
                assertNotNull(bill(7105).deletedAt);assertEquals(2,bill(7105).version)
                assertEquals(5,v.entries.size);assertEquals(4,v.importItems.size)
                assertEquals(4920L,periodTotals(v.entries).net)
                assertEquals(7540L,v.budgetAmounts(v.budgets.single(),day).remaining)
                assertEquals(8770L,v.balances[acct])
                val n=7105
                val raw=delivery("支付成功 ¥12.30；商家：云禾书店；交易号：BOOK-7105",
                    s.dao.observations(10).single {it.numberTail=="7105"}.slot,posted,at)
                assertNull(s.receivePayment(raw).newTicket);assertEquals(2,bill(n).version)
                val doc=LedgerBackup.manifest(s);LedgerBackup.restore(s,doc)
                assertEquals(2,s.dao.merchantRules().size)
            } finally {s.db.close()}
            app.getDatabasePath("personal-ledger.db").copyTo(File(autoResults,"ui.db"),true)
            File(autoResults,"ui.txt").writeText(trace.toString())
        }
    }
}
