package local.youyu.xiaozhang

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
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
class AutoFileFirstUiTest : FileUiActions() {
    private val app get()=RuntimeEnvironment.getApplication() as FilePickerApplication
    private fun <T> io(work:()->T):T {
        val job=FutureTask(Callable(work));Thread(job).start();return job.get()
    }
    private fun tap(label: String) { waitFor(label);ui.onNodeWithText(label).performScrollTo().performClick() }

    @Test fun fileFirstAndManualFundingOnAnAutomaticallyPostedBill() {
        val file=StatementReader.read(File("../../../tests/fixtures/p5/双单核对.csv").readBytes())
        val at=file.entries.first().date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val posted=System.currentTimeMillis()
        val account=io {
            val store=Ledger(app.ledger.db){at-100}
            store.initialize();store.saveAccount(null,"桐山","现金","",10000)
        }
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        ActivityScenario.launch(MainActivity::class.java).use {scene->
            waitFor("你好，");importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"two-orders")
            waitFor("新增 2 · 已匹配 0");button("确认导入");waitFor("已确认导入");button("关闭")
            lateinit var model: LedgerModel
            scene.onActivity {model=ViewModelProvider(it)[LedgerModel::class.java]}
            val results=io {
                (7101..7103).map {n->app.ledger.receivePayment(delivery("支付成功 ¥12.30；商家：云禾书店；交易号：BOOK-"+n,"file-"+n,posted,at))}
            }
            assertNull(results[0].newTicket);assertNull(results[1].newTicket);assertNotNull(results[2].newTicket)
            scene.onActivity {model.run({Unit})}
            waitFor("已记账 ¥12.30 · 待分类")
            tap("支付观察");tap("交易号尾号 7103")
            tap("确认资金账户");tap("桐山 · 现金");tap("保存账户确认")
            tap("将已确认账户补到账单");waitFor("账单资金账户 · 桐山 · 现金")
            File(autoResults,"file-first-ui.txt").writeText(ui.onAllNodes(isRoot()).printToString())
            button("关闭");importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"two-orders")
            waitFor("新增 0 · 已匹配 2");button("确认导入");waitFor("已确认导入")
        }
        io {
            app.ledger.db.close()
            val store=Ledger(Ledger.open(app))
            try {
                val state=store.view()
                assertEquals(3,state.entries.size);assertEquals(3690L,periodTotals(state.entries).net)
                for (e in file.entries) assertEquals(e.proposedId,store.dao.byEvidence(e.key).ticketId)
                val key=externalKey(StatementSource.WECHAT,"BOOK-7103")
                val row=store.dao.latest(store.dao.byEvidence(key).ticketId)
                assertEquals(account,row.accountId);assertEquals(2,row.version);assertEquals(8770L,state.balances[account])
            } finally {store.db.close()}
            app.getDatabasePath("personal-ledger.db").copyTo(File(autoResults,"file-first-ui.db"),true)
        }
    }
}
