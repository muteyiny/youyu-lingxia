package local.youyu.xiaozhang

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(application=FilePickerApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
abstract class ReconcileUiActions : FileUiActions() {
    protected val app get() = RuntimeEnvironment.getApplication() as FilePickerApplication
    private val out = File("build/reports/p5-reconciliation").apply { mkdirs() }
    private val posted = System.currentTimeMillis()
    private val at = LocalDateTime.of(2026,11,19,12,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val trace = StringBuilder()
    protected fun <T> io(call: () -> T): T {
        val task = FutureTask(Callable(call))
        Thread(task).start()
        return task.get()
    }
    protected fun tap(s: String) { waitFor(s); ui.onNodeWithText(s).performScrollTo().performClick() }
    protected fun seen(s: String) {
        waitFor(s)
        val node = ui.onNodeWithText(s)
        node.performScrollTo().assertIsDisplayed()
        trace.appendLine(node.printToString())
    }
    protected fun change(scene: ActivityScenario<MainActivity>, action: (Ledger) -> Unit) {
        lateinit var model: LedgerModel
        scene.onActivity { model=ViewModelProvider(it)[LedgerModel::class.java] }
        ui.waitUntil(20000) { ui.waitForIdle(); model.data != null && !model.busy }
        var done=false
        scene.onActivity { model.run({action(model.store)}) {done=true} }
        ui.waitUntil(20000) { ui.waitForIdle(); assertNull(model.error); done }
    }
    internal fun notice(n: Int, suffix: String, seq: Int): NoticeDelivery {
        val text="支付成功 ¥12.30；商家：云禾书店；支付渠道：微信支付；交易号：BOOK-"+n+suffix
        return NoticeDelivery(PaymentSource.WECHAT,"com.tencent.mm","book-"+n,posted+seq,at,
            requireNotNull(PaymentParser.parse(PaymentSource.WECHAT,"微信支付",text)))
    }
    protected fun openList() { tab("我的"); tap("支付观察"); waitFor("最近 30 天") }
    protected fun openRow(n: Int) {
        tap("交易号尾号 "+n)
        seen("业务交易号 · 尾号 "+n)
    }
    private fun importFile(scene: ActivityScenario<MainActivity>, repeat: Boolean) {
        importMenu(); button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"two-orders")
        waitFor(if(repeat) "新增 0 · 已匹配 2" else "新增 2 · 已匹配 0")
        button("确认导入");waitFor("已确认导入");button("关闭")
    }
    protected fun runOrder(noticesFirst: Boolean) {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        val name=if(noticesFirst) "notice-first" else "file-first"
        lateinit var accountA: String
        lateinit var otherBank: String
        lateinit var ownerA: String
        lateinit var ownerB: String
        lateinit var category: String
        val early=notice(7101,"；付款方式：蓝杉银行",0)
        val late=notice(7101,"；付款方式：蓝杉银行 尾号 4321",1)
        val second=notice(7102,"；付款方式：山茶银行 尾号 4321",0)
        val file=StatementReader.read(File("../../../tests/fixtures/p5/双单核对.csv").readBytes())
        val billA=file.entries[0].proposedId
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，")
            change(scene) { store ->
                val ledger=Ledger(store.db) { at-1000 }
                accountA=ledger.saveAccount(null,"蓝杉银行","储蓄卡","4321",10000)
                otherBank=ledger.saveAccount(null,"海棠银行","储蓄卡","4321",5000)
                category=ledger.dao.categories().single { it.bookId==DAILY && it.name=="购物" }.id
            }
            if(!noticesFirst) importFile(scene,false)
            change(scene) { ownerA=it.observeNotice(early) }
            openList();openRow(7101)
            seen("支付渠道 · 微信支付");seen("商家 · 云禾书店");seen("资金账户 · 待确认")
            tap("确认资金账户");tap("海棠银行 · 尾号 4321");tap("取消账户选择")
            seen("资金账户 · 待确认")
            change(scene) { store ->
                assertNull(store.dao.review(ownerA,"PAYMENT")?.accountId)
                assertEquals(2,store.dao.accounts().size)
                assertEquals(10000L,store.view().balances[accountA])
                assertEquals(ownerA,store.observeNotice(late))
                ownerB=store.observeNotice(second)
                assertNotEquals(ownerA,ownerB)
            }
            seen("付款线索 · 蓝杉银行 尾号 4321")
            tap("确认资金账户");tap("蓝杉银行 · 尾号 4321");tap("保存账户确认")
            seen("资金账户 · 蓝杉银行 · 尾号 4321")
            if(!noticesFirst) {
                tap("将已确认账户补到账单")
                seen("账单资金账户 · 蓝杉银行 · 尾号 4321")
            }
            tap("返回观察列表");openRow(7102);tap("确认资金账户")
            tap("添加或复用 山茶银行 · 尾号 4321");tap("卡片类型 · 请选择");tap("储蓄卡")
            tap("取消账户选择")
            change(scene) { assertEquals(2,it.dao.accounts().size) }
            tap("确认资金账户");tap("添加或复用 山茶银行 · 尾号 4321");tap("卡片类型 · 请选择");tap("储蓄卡")
            tap("保存账户确认");seen("资金账户 · 山茶银行 · 尾号 4321")
            tap("更换观察账户");tap("添加或复用 山茶银行 · 尾号 4321");tap("卡片类型 · 请选择");tap("储蓄卡")
            tap("保存账户确认");seen("资金账户 · 山茶银行 · 尾号 4321")
            if(!noticesFirst) {
                tap("将已确认账户补到账单");seen("账单资金账户 · 山茶银行 · 尾号 4321")
            }
            button("关闭")
            if(noticesFirst) importFile(scene,false)
            change(scene) { store ->
                val bill=store.dao.latest(billA)
                assertEquals(accountA,bill.accountId)
                assertEquals(8770L,store.view().balances[accountA])
                store.save(billA,bill.version,bill.draft().copy(category=category,memo="手工保留的备注",account=otherBank))
                assertEquals(ownerA,store.observeNotice(late))
                assertEquals(ownerB,store.observeNotice(second))
            }
            importFile(scene,true)
            openList();openRow(7101)
            seen("账单标识 · "+billA);seen("账单资金账户 · 海棠银行 · 尾号 4321")
        }
        io {
            app.ledger.db.close()
            val reopened=Ledger(Ledger.open(app))
            try {
                val view=reopened.view()
                assertEquals(2,view.entries.size)
                assertEquals(3,view.accounts.size)
                assertEquals(2,view.notices.size)
                assertEquals(4,view.importItems.size)
                assertEquals(2,view.links.count { it.relation=="source" })
                assertEquals(10000L,view.balances[accountA]);assertEquals(3770L,view.balances[otherBank])
                assertNull(view.balances[view.accounts.single { it.name=="山茶银行" }.id])
                assertEquals("手工保留的备注",reopened.dao.latest(billA).memo)
                assertEquals(category,reopened.dao.latest(billA).categoryId)
                for((index,owner) in listOf(ownerA,ownerB).withIndex()) {
                    val line=file.entries[index]
                    assertEquals(line.proposedId,reopened.dao.review(owner,"PAYMENT").ticketId)
                    assertEquals(line.proposedId,reopened.dao.byEvidence(line.key).ticketId)
                    reopened.db.openHelper.readableDatabase.query("SELECT count(*) FROM observation_receipts WHERE observationId=?",arrayOf(owner)).use {
                        it.moveToFirst();assertEquals(if(index==0) 2 else 1,it.getInt(0))
                    }
                }
            } finally {reopened.db.close()}
            app.getDatabasePath("personal-ledger.db").copyTo(File(out,name+".db"),true)
            File(out,name+"-ui.txt").writeText(trace.toString())
        }
    }

    protected fun checkConflicts() {
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        val file=StatementReader.read(File("../../../tests/fixtures/p5/双单核对.csv").readBytes())
        val first=file.entries[0].proposedId
        val second=file.entries[1].proposedId
        lateinit var conflict: String
        lateinit var anonymous: String
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，");importFile(scene,false)
            change(scene) { store ->
                val different=requireNotNull(PaymentParser.parse(PaymentSource.WECHAT,"微信支付",
                    "支付成功 ¥13.30；商家：云禾书店；交易号：BOOK-7101"))
                conflict=store.observeNotice(notice(7101,"",0).copy(payment=different))
                val partial=requireNotNull(PaymentParser.parse(PaymentSource.WECHAT,"微信支付","支付成功 ¥12.30；商家：云禾书店"))
                anonymous=store.observeNotice(notice(0,"",1).copy(payment=partial))
                assertTrue(store.dao.reviews().isEmpty())
            }
            openList();openRow(7101);seen("待核对 · 通知与账单金额不同")
            tap("核对 云禾书店 · ¥12.30 · "+first.takeLast(6));tap("取消账单核对")
            change(scene) { assertNull(it.dao.review(conflict,"PAYMENT")) }
            tap("核对 云禾书店 · ¥12.30 · "+first.takeLast(6));tap("确认是同一笔");seen("账单标识 · "+first)
            tap("返回观察列表");tap("¥12.30");seen("待核对 · 缺少可靠交易号")
            tap("核对 云禾书店 · ¥12.30 · "+second.takeLast(6));tap("确认是同一笔");seen("账单标识 · "+second)
            button("关闭")
            importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"two-orders")
            waitFor("同号通知待核对");btn("确认导入").assertIsNotEnabled()
            tap("第 2 行 · 云禾书店");tap("已核对分歧，按文件预览")
            button("确认导入");waitFor("已确认导入")
        }
        io {
            app.ledger.db.close()
            val store=Ledger(Ledger.open(app))
            try {
                assertEquals(first,store.dao.review(conflict,"PAYMENT").ticketId)
                assertEquals(second,store.dao.review(anonymous,"PAYMENT").ticketId)
                assertTrue(store.dao.reviews().all { it.manualMatch })
                assertEquals(2,store.view().entries.size)
                assertTrue(store.view().balances.isEmpty())
            } finally {store.db.close()}
            app.getDatabasePath("personal-ledger.db").copyTo(File(out,"conflicts.db"),true)
            File(out,"conflicts-ui.txt").writeText(trace.toString())
        }
    }

    protected fun checkRefundUpgrade() {
        val path=app.getDatabasePath("personal-ledger.db")
        path.parentFile!!.mkdirs()
        File("../../../tests/fixtures/qa-unit/android-p5-observations/review-r08/refund/refund.db").copyTo(path)
        val owner="32a3104f-3900-4e60-b60f-debaa74965f2"
        io {
            val store=Ledger(Ledger.open(app))
            try {
                assertEquals(EXPECTED_LEDGER_VERSION,store.db.openHelper.readableDatabase.version)
                assertEquals(300L,store.dao.receiptOwner(owner).cents)
            } finally {store.db.close()}
            path.copyTo(File(out,"upgrade-only.db"),true)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("你好，");openList()
            waitFor("交易号尾号 6201")
            ui.onNodeWithText("交易号尾号 6201").performScrollTo().assert(hasText("¥3.00")).performClick()
            seen("历史支付 · 28.00（币种待核对）");seen("¥3.00");seen("退款到账账户线索 · 余额");seen("观察标识 · "+owner)
        }
        io {app.ledger.db.close();path.copyTo(File(out,"upgrade-reopened.db"),true)}
        File(out,"upgrade-ui.txt").writeText(trace.toString())
    }
}

// The host runner forks per class so each launch has its own Application and AndroidViewModel factory.
class NoticeFirstReconcileUiTest : ReconcileUiActions() {
    @Test fun noticesThenStatement() = runOrder(true)
}
class FileFirstReconcileUiTest : ReconcileUiActions() {
    @Test fun statementThenNotices() = runOrder(false)
}
class ConflictReconcileUiTest : ReconcileUiActions() {
    @Test fun conflictAndMissingNumberRequireExplicitMatch() = checkConflicts()
}
class UpgradeReconcileUiTest : ReconcileUiActions() {
    @Test fun upgradeVersion18Refund() = checkRefundUpgrade()
}

class FundingInstitutionUiTest : ReconcileUiActions() {
    private fun startCard(choice: String, bank: String) {
        tap(choice)
        tap("添加或复用 " + bank + " · 尾号 1234")
        tap("卡片类型 · 请选择")
        tap("储蓄卡")
    }

    @Test fun confirmationUsesIssuerAndPersistsTheSelectedAccount() {
        lateinit var nickname: String
        lateinit var otherBank: String
        lateinit var credit: String
        lateinit var legacy: String
        lateinit var matchingNotice: String
        lateinit var legacyNotice: String
        lateinit var newNotice: String
        lateinit var separate: String
        lateinit var newBank: String
        lateinit var separateCaption: String
        lateinit var otherBankCaption: String
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，")
            change(scene) { ledger ->
                nickname = ledger.saveAccount(null,"工资卡","储蓄卡","1234",10000,"蓝杉银行")
                otherBank = ledger.saveAccount(null,"蓝杉银行","储蓄卡","1234",10000,"山茶银行")
                credit = ledger.saveAccount(null,"信用专用","信用卡","1234",null,"蓝杉银行")
                legacy = ledger.saveAccount(null,"海棠银行储蓄卡","储蓄卡","1234",null)
                matchingNotice = ledger.observeNotice(notice(7181,"；付款方式：蓝杉银行 尾号 1234",0))
                legacyNotice = ledger.observeNotice(notice(7182,"；付款方式：海棠银行 尾号 1234",1))
                newNotice = ledger.observeNotice(notice(7183,"；付款方式：月白银行 尾号 1234",2))
            }

            openList()
            openRow(7181)
            startCard("确认资金账户","蓝杉银行")
            seen("保存后复用 工资卡 · 尾号 1234 · 储蓄卡")
            tap("保存账户确认")
            seen("资金账户 · 工资卡 · 尾号 1234")
            change(scene) { ledger ->
                assertEquals(4,ledger.dao.accounts().size)
                assertEquals(nickname,ledger.dao.review(matchingNotice,"PAYMENT").accountId)
            }

            tap("返回观察列表")
            openRow(7182)
            startCard("确认资金账户","海棠银行")
            seen("保存后复用 海棠银行储蓄卡 · 尾号 1234 · 储蓄卡")
            tap("保存账户确认")
            seen("资金账户 · 海棠银行储蓄卡 · 尾号 1234")
            change(scene) { ledger ->
                assertEquals(4,ledger.dao.accounts().size)
                assertEquals(legacy,ledger.dao.review(legacyNotice,"PAYMENT").accountId)
            }

            tap("返回观察列表")
            openRow(7183)
            startCard("确认资金账户","月白银行")
            seen("将添加这张卡，余额待完善。")
            tap("保存账户确认")
            seen("资金账户 · 月白银行 · 尾号 1234")
            change(scene) { ledger ->
                assertEquals(5,ledger.dao.accounts().size)
                newBank = ledger.dao.review(newNotice,"PAYMENT").accountId
                assertEquals("月白银行",ledger.dao.account(newBank).institution)
            }

            tap("返回观察列表")
            openRow(7181)
            startCard("更换观察账户","蓝杉银行")
            tap("另建一张同尾号卡")
            seen("将另建一张卡，余额待完善。")
            tap("保存账户确认")
            waitFor("更换观察账户")
            change(scene) { ledger ->
                assertEquals(6,ledger.dao.accounts().size)
                separate = ledger.dao.review(matchingNotice,"PAYMENT").accountId
                assertFalse(separate in setOf(nickname,otherBank,credit,legacy,newBank))
                val view = ledger.view()
                separateCaption = view.accountCaption(ledger.dao.account(separate))
                otherBankCaption = view.accountCaption(ledger.dao.account(otherBank))
            }
            seen("资金账户 · " + separateCaption)
            startCard("更换观察账户","蓝杉银行")
            seen("有多张同银行、同类型、同尾号的卡，请选择。")
            seen("复用 " + separateCaption)
            ui.onNodeWithText("复用 " + otherBankCaption).assertDoesNotExist()
            ui.onNodeWithText("复用 信用专用 · 尾号 1234").assertDoesNotExist()
            ui.onNodeWithText("保存账户确认").assertDoesNotExist()
            tap("复用 工资卡 · 尾号 1234")
            tap("保存账户确认")
            seen("资金账户 · 工资卡 · 尾号 1234")
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("你好，")
            openList()
            openRow(7181)
            seen("资金账户 · 工资卡 · 尾号 1234")
        }
        io {
            val database = Ledger.open(app)
            try {
                val dao = database.ledger()
                assertEquals(6,dao.accounts().size)
                assertEquals(nickname,dao.review(matchingNotice,"PAYMENT").accountId)
                assertEquals(legacy,dao.review(legacyNotice,"PAYMENT").accountId)
                assertEquals(newBank,dao.review(newNotice,"PAYMENT").accountId)
                assertEquals("山茶银行",dao.account(otherBank).institution)
                assertEquals("",dao.account(legacy).institution)
                for ((id,issuer) in listOf(separate to "蓝杉银行", newBank to "月白银行")) {
                    val card = dao.account(id)
                    assertEquals(issuer,card.institution)
                    assertEquals("储蓄卡",card.kind)
                    assertEquals("1234",card.tail)
                    assertNull(card.anchorCents)
                }
            } finally { database.close() }
            app.ledger.db.close()
            val directory = File("build/reports/p3-bank-confirmation").apply { mkdirs() }
            app.getDatabasePath("personal-ledger.db").copyTo(File(directory,"confirmed.db"),overwrite=true)
        }
    }
}
