package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import java.time.LocalDate
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P312CategoryTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val app get()=RuntimeEnvironment.getApplication() as YouyuApplication
    private val day=LocalDate.of(2026,11,20)
    private val at=1_795_132_800_000L

    @Test fun officialManagerCancelsThenRemovesAndNewBillMenuOmitsOldCategory() {
        val removed=onDisk {
            val ledger=app.ledger
            ledger.initialize()
            val cat=ledger.createCategory(DAILY,Direction.EXPENSE,"旧运动分类")
            ledger.save("ui-expense",0,Draft(DAILY,Direction.EXPENSE,cat,null,1200,at,day,merchant="虚构球馆"))
            cat
        }
        fun button(label:String, scroll:Boolean=false) {
            val matcher=hasText(label) and hasClickAction() and isEnabled()
            ui.waitUntil(label,30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().size==1 }
            val node=ui.onNode(matcher)
            if (scroll) node.performScrollTo()
            node.performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            button("管理",true)
            button("分类 · 新增分类",true)
            button("旧运动分类")
            button("移除分类",true)
            button("取消")
            assertFalse(onDisk { app.ledger.dao.category(removed).archived })
            button("移除分类",true)
            button("确认移除")
            ui.waitUntil(30_000) {onDisk {app.ledger.dao.category(removed).archived}}
            ui.waitUntil(30_000) {ui.onAllNodesWithText("移除分类").fetchSemanticsNodes().isEmpty()}
            ui.onNodeWithContentDescription("新增一笔").performClick()
            val transport=hasText("交通") and hasClickAction()
            ui.waitUntil(30_000) {ui.onAllNodes(transport).fetchSemanticsNodes().size==1}
            ui.onNode(transport).performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("旧运动分类").assertDoesNotExist()
            onDisk {
                assertEquals(1200L,app.ledger.dao.latest("ui-expense").cents)
                assertEquals(removed,app.ledger.dao.latest("ui-expense").categoryId)
            }
        }
    }

    @Test fun historyRefundBudgetAndBackupKeepOriginalCategoryIdentity(): Unit = onDisk {
        val s=Ledger(Ledger.open(app,"category-origin.db")) {at}
        val target=Ledger(Ledger.open(app,"category-target.db")) {at}
        try {
            s.initialize();target.initialize()
            val cat=s.createCategory(DAILY,Direction.EXPENSE,"旧运动分类")
            val cash=s.saveAccount(null,"虚构现金","现金","",10_000)
            val purchase=Draft(DAILY,Direction.EXPENSE,cat,cash,1_200,at,day,merchant="虚构球馆")
            s.save("purchase",0,purchase)
            val budget=BudgetPeriod("nov",DAILY,BudgetCycle.MONTH,day.withDayOfMonth(1),day.withDayOfMonth(30),5000,mapOf(cat to 2000L))
            s.saveBudget(budget,null)
            s.archiveCategory(cat)
            assertThrows(IllegalArgumentException::class.java) {s.save("incorrect",0,purchase)}
            assertNull(s.dao.ticket("incorrect"))
            s.save("purchase",1,purchase.copy(memo="更正旧单备注"))
            s.recycle("purchase",2,false)
            s.recycle("purchase",3,true)
            s.save("refund",0,purchase.copy(direction=Direction.REFUND,cents=300,original="purchase"))
            val duplicateName=s.createCategory(DAILY,Direction.EXPENSE,"旧运动分类")
            assertNotEquals(cat,duplicateName)
            val nextBudget=budget.copy(id="dec",start=day.plusMonths(1).withDayOfMonth(1),end=day.plusMonths(1).withDayOfMonth(31))
            assertThrows(IllegalArgumentException::class.java) {s.saveBudget(nextBudget,null)}
            val modules=setOf(BackupModule.LEDGER)
            val incoming=LedgerBackup.open(LedgerBackup.export(s,modules))
            assertEquals(10,incoming.format)
            val trial=LedgerBackup.trial(app,incoming,modules,target=target)
            val key=KeyGenerator.getInstance("AES").apply {init(256)}.generateKey()
            assertTrue(LedgerBackup.confirmedRestore(target,trial,RecoveryCopy(app,target){key}))
            val view=target.view()
            assertTrue(view.category(cat).archived)
            assertEquals("旧运动分类",view.category(cat).name)
            assertEquals(setOf(cat),view.entries.map {it.categoryId}.toSet())
            assertEquals(900L,periodTotals(view.entries).categories[cat])
            assertEquals(2000L,view.budgets.single().limits[cat])
            assertEquals(9100L,view.balances[cash])
            assertEquals(listOf(duplicateName),view.categoryChoices(DAILY,Direction.EXPENSE)
                .filter {it.name=="旧运动分类"}.map {it.id})
        } finally { s.db.close();target.db.close() }
    }

    @Test fun pickedIconsSurviveRenameArchiveAndModularRestore(): Unit = onDisk {
        val source = Ledger(Ledger.open(app,"icons-source.db")) { at }
        val target = Ledger(Ledger.open(app,"icons-target.db")) { at }
        try {
            source.initialize()
            target.initialize()
            val modules = setOf(BackupModule.LEDGER)
            val oldArchive = LedgerBackup.open(LedgerBackup.export(source,modules))
            assertEquals(10,oldArchive.format)
            val first = source.view().categoryChoices(DAILY,Direction.EXPENSE)
            assertEquals(setOf("餐饮","购物","交通","其他"),first.map { it.name }.toSet())
            val id = first.single { it.name == "餐饮" }.id
            val second = source.view().categoryChoices(TRAVEL,Direction.EXPENSE).single { it.name == "餐饮" }.id
            val cash = source.saveAccount(null,"虚构现金","现金","",2_000)
            val purchase = Draft(DAILY,Direction.EXPENSE,id,cash,750,at,day)
            source.save("tea",0,purchase)
            source.save("tea-refund",0,purchase.copy(direction=Direction.REFUND,cents=250,original="tea"))
            source.updateCategory(id,"聚会茶点",ExpenseIcon.Drinks)
            source.renameCategory(id,"小聚")
            assertNull(source.dao.category(second).expenseIcon)
            source.archiveCategory(id)
            val income = source.view().categoryChoices(DAILY,Direction.INCOME).first()
            assertThrows(IllegalArgumentException::class.java) { source.updateCategory(income.id,"薪水",ExpenseIcon.Gifts) }
            val custom = source.createCategory(DAILY,Direction.EXPENSE,"礼金",ExpenseIcon.RedPacket)
            val doc = LedgerBackup.export(source,modules)
            val archive = LedgerBackup.open(doc)
            assertEquals(13,archive.format)
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val recovery = RecoveryCopy(app,target) { key }
            assertTrue(LedgerBackup.confirmedRestore(target,LedgerBackup.trial(app,archive,modules,target=target),recovery))
            assertTrue(target.dao.category(id).archived)
            assertEquals("小聚",target.dao.category(id).name)
            assertEquals(ExpenseIcon.Drinks,target.dao.category(id).expenseIcon)
            assertEquals(ExpenseIcon.RedPacket,target.dao.category(custom).expenseIcon)
            assertEquals(500L,periodTotals(target.view().entries).categories[id])
            val rows = doc.getJSONObject("modules").getJSONObject("ledger").getJSONArray("categories")
            val invalid = (0 until rows.length()).map(rows::getJSONObject).single { it.getString("id")==id }
            invalid.put("expenseIcon","unknown")
            assertThrows(IllegalArgumentException::class.java) { LedgerBackup.trial(app,LedgerBackup.open(doc),modules,target=target) }
            assertEquals(ExpenseIcon.Drinks,target.dao.category(id).expenseIcon)
            target.updateCategory(custom,"奶茶",null)
            assertNull(target.dao.category(custom).expenseIcon)
            assertEquals(ExpenseIcon.Drinks,ExpenseIcon.forName(target.dao.category(custom).name))
            assertTrue(LedgerBackup.confirmedRestore(target,LedgerBackup.trial(app,oldArchive,modules,target=target),recovery))
            assertEquals("餐饮",target.dao.category(id).name)
            assertNull(target.dao.category(id).expenseIcon)
        } finally { source.db.close(); target.db.close() }
    }

    @Test fun newAndExistingExpenseCategoryCanPickAndResetIcon() {
        fun click(text: String, scroll: Boolean = true) {
            val matcher = hasText(text) and hasClickAction()
            ui.waitUntil(text,20_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
            val node = ui.onNode(matcher)
            if (scroll) node.performScrollTo()
            node.performClick()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            click("管理")
            ui.onNode(hasSetTextAction()).performTextReplacement("周末小聚")
            ui.onNode(hasSetTextAction()).assertTextContains("周末小聚")
            click("跟随分类名称 · 其他")
            ui.onNodeWithText("红包").performScrollTo()
            writeStatsImage(scene,"expense-icon-picker", dialog = true)
            click("红包")
            ui.onNodeWithText("跟随分类名称").assertDoesNotExist()
            ui.onNode(hasSetTextAction()).assertTextContains("周末小聚")
            click("保存", scroll = false)
            fun waitForEditorToClose() = ui.waitUntil(20_000) {
                ui.onAllNodesWithText("管理分类").fetchSemanticsNodes().isEmpty()
            }
            waitForEditorToClose()
            click("管理")
            click("分类 · 新增分类")
            val entry = ui.onNodeWithText("周末小聚")
            entry.performClick()
            click("红包")
            click("跟随分类名称")
            ui.onNode(hasSetTextAction()).performTextReplacement("奶茶")
            click("保存", scroll = false)
            waitForEditorToClose()
            scene.recreate()
            click("管理")
            click("分类 · 新增分类")
            ui.onNodeWithText("奶茶").performClick()
            ui.onNodeWithText("跟随分类名称 · 饮品").assertExists()
        }
    }

    @Test fun removingCategoryInvalidatesStaleImportAndClearsMerchantRule(): Unit = onDisk {
        val s=Ledger(Ledger.open(app,"category-import.db")) {at}
        try {
            s.initialize()
            val category=s.createCategory(DAILY,Direction.EXPENSE,"运动")
            s.dao.saveMerchantRule(LedgerDb.MerchantRule().apply { bookId=DAILY; merchant="虚构球馆"; categoryId=category })
            val entry=FileEntry(1,"WECHAT:id:"+"e".repeat(64),Direction.EXPENSE,day.atTime(12,0),
                500,"虚构球馆","","虚构渠道",0,"支付成功","支出")
            val file=StatementFile(StatementSource.WECHAT,"d".repeat(64),"CSV","测试",listOf(entry),emptyList())
            val choice=mapOf(1 to ImportChoice(category=category))
            val accepted=s.view().previewImport(file,DAILY,choice)
            assertEquals(category,accepted.rows.single().draft?.category)
            s.archiveCategory(category)
            assertThrows(IllegalArgumentException::class.java) {s.confirmImport("stale-batch",file,choice,accepted)}
            assertTrue(s.dao.batches().isEmpty());assertTrue(s.dao.current().isEmpty())
            val state=s.view()
            assertNull(state.merchantCategory(DAILY,entry.merchant))
            assertEquals(ImportDisposition.REVIEW,state.previewImport(file,DAILY,choice).rows.single().action)
            val fresh=state.previewImport(file,DAILY,emptyMap())
            s.confirmImport("fresh-batch",file,emptyMap(),fresh)
            val pending=pendingCategory(DAILY,Direction.EXPENSE)
            assertEquals(pending,s.dao.latest(entry.proposedId).categoryId)
            val posted=System.currentTimeMillis()
            val notice=delivery("支付成功 ¥6.70；商家：虚构球馆；交易号：BOOK-7395","category-7395",posted,posted)
            val auto=requireNotNull(s.receivePayment(notice).newTicket)
            assertEquals(pending,s.dao.latest(auto).categoryId)
            assertEquals(670L,s.dao.latest(auto).cents)
            assertThrows(IllegalArgumentException::class.java) {s.archiveCategory(pending)}
            assertFalse(s.dao.category(pending).archived)
        } finally {s.db.close()}
    }
}
