package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.LocalDate

class MoneyRestartApplication : YouyuApplication() {
    override fun getDatabasePath(name:String):File =
        System.getProperty("youyu.money.dir")?.let {File(it,name)} ?: super.getDatabasePath(name)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoneyUiTest {
    @get:Rule val ui=createEmptyComposeRule()
    private fun launch(work: Ledger.()->Unit): ActivityScenario<MainActivity> {
        val scene=ActivityScenario.launch(MainActivity::class.java)
        lateinit var model:local.youyu.xiaozhang.ui.LedgerModel
        scene.onActivity {model=androidx.lifecycle.ViewModelProvider(it)[local.youyu.xiaozhang.ui.LedgerModel::class.java]}
        ui.waitUntil(20000){ui.waitForIdle(); model.data!=null && !model.busy}
        val ready=java.util.concurrent.CountDownLatch(1)
        scene.onActivity { activity ->
            model.run({
                // Each scenario starts with a fresh fictional ledger. Reopening within the same test keeps its file.
                val empty=androidx.room.Room.inMemoryDatabaseBuilder(activity.application, LedgerDb::class.java).build()
                try {
                    val fixture=Ledger(empty).apply { initialize() }
                    LedgerBackup.restore(model.store,LedgerBackup.manifest(fixture))
                } finally {empty.close()}
                model.store.work()
            }) {ready.countDown()}
        }
        ui.waitUntil(20000){ui.waitForIdle();assertNull(model.error);ready.count==0L}
        return scene
    }
    private fun waitText(value:String) {
        try {ui.waitUntil(12000){ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()}}
        catch(e:ComposeTimeoutException) {
            throw AssertionError("Missing "+value+"\n"+ui.onAllNodes(isRoot()).printToString(),e)
        }
    }
    private fun click(label:String)=ui.onNodeWithText(label).performScrollTo().performClick()
    private fun input(label:String,value:String)=ui.onNode((hasText(label) or hasContentDescription(label)) and hasSetTextAction()).performScrollTo().performTextReplacement(value)
    private fun tab(label:String)=ui.onNode(hasText(label) and isSelectable()).performClick()
    private fun bill(label:String) {
        ui.waitUntil(12000){ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()}
        tab("账单")
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(label) and hasClickAction() and !isSelectable())
        ui.onNode(hasText(label) and hasClickAction() and !isSelectable()).performClick()
    }
    private fun select(field:String,value:String) {
        click(field+" · 请选择");waitText(value);ui.onNodeWithText(value).performClick();ui.waitForIdle()
    }
    private fun shot(scene: ActivityScenario<MainActivity>,name:String,dialog:Boolean=false) {
        ui.waitForIdle()
        scene.onActivity {
            val root=if(dialog) requireNotNull(ShadowDialog.getShownDialogs().last { dialog -> dialog.isShowing }.window).decorView else it.window.decorView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            val canvas=Canvas(bitmap)
            if(dialog) it.window.decorView.draw(canvas)
            root.draw(canvas)
            val dir=File("build/reports/money-ui").apply {mkdirs()}
            File(dir,name+".png").outputStream().use {out->assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,out))}
            bitmap.recycle()
        }
    }

    @Test @Config(application=MoneyRestartApplication::class)
    fun repaymentSelectionReopenAndUndo() {
        val dir=System.getProperty("youyu.money.dir")?.let(::File)
        val phase=System.getProperty("youyu.money.phase")
        val pid=java.lang.management.ManagementFactory.getRuntimeMXBean().name
        if(phase=="create") assertTrue(dir!!.mkdirs())
        if(phase!="reopen") launch {
            saveAccount(null,"测试零钱","零钱","",268050)
            saveAccount(null,"另一信用账户","白条","",null)
        }.use { scene ->
            ui.selectWalletGroup("信用账户");click("添加信用账户")
            input("账户名称","测试信用卡");input("当前欠款（可留空）","1280");ui.onNodeWithText("保存").assertIsDisplayed().performClick()
            ui.selectWalletGroup("资金账户");waitText("¥1,400.50");ui.selectWalletGroup("信用账户");click("记一笔还款")
            input("还款本金（元）","100");select("付款账户","测试零钱 · 零钱")
            ui.onNodeWithText("保存还本金").performClick();waitText("请选择两个账户");ui.onNodeWithText("知道了").performClick()
            select("待还信用账户","测试信用卡 · 信用卡")
            shot(scene,"repayment-form",true)
            ui.onNodeWithText("保存还本金").performClick();ui.openAccountCards("信用账户");waitText("欠款 ¥1,180.00")
            ui.selectWalletGroup("资金账户");waitText("¥1,400.50");ui.openAccountCards("资金账户");waitText("¥2,580.50")
            ui.selectWalletGroup("信用账户");ui.onNodeWithText("记一笔还款").performScrollTo().assertIsDisplayed()
            shot(scene,"home-credit")
            tab("统计");waitText("− ¥0.00")
        }
        if(phase=="create") {
            File(dir,"writer.txt").writeText(pid)
            return
        }
        if(phase=="reopen") {
            assertTrue(File(dir,"personal-ledger.db").length()>0)
            assertNotEquals(File(dir,"writer.txt").readText(),pid)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            waitText("¥1,400.50");ui.openAccountCards("信用账户");waitText("欠款 ¥1,180.00");bill("还本金")
            waitText("付款账户");waitText("测试零钱 · 零钱");waitText("待还信用账户");waitText("测试信用卡 · 信用卡")
            click("撤销新增");waitText("没有匹配的账单");tab("首页")
            ui.openAccountCards("信用账户");waitText("欠款 ¥1,280.00");ui.openAccountCards("资金账户");waitText("¥2,680.50")
            if(phase=="reopen") File(dir,"reader.txt").writeText(pid)
        }
    }

    @Test fun attachExistingPurchaseAndConfirmRefundThenChangeReceipt() {
        launch {
            val card=saveAccount(null,"分期信用卡","信用卡","",0)
            saveAccount(null,"退款零钱","现金","",0)
            val cat=dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}
            save("origin-plan",0,Draft(DAILY,Direction.EXPENSE,cat.id,card,20000,System.currentTimeMillis(),merchant="原信用消费"))
        }.use {scene->
            waitText("资金账户");bill("原信用消费");click("从这笔消费建立分期")
            input("分期期数","2");ui.onNodeWithText("保存分期").assertIsDisplayed().performClick();waitText("未还本金")
            ui.onNode(hasText("关闭") and hasAnyAncestor(isDialog())).performClick()
            bill("原信用消费");click("登记退款");input("金额（元）","30")
            select("实际到账账户","退款零钱 · 现金");input("商家或来源","实际退款")
            ui.onNodeWithText("保存退款").performClick();waitText("实际退款")
            bill("实际退款");waitText("分期冲减待核对 ¥30.00");ui.onNodeWithText("更正账单").assertIsDisplayed().performClick()
            click("机构已确认冲减本金");waitText("本金 ¥30.00 · 费用 ¥0.00")
            ui.onNodeWithText("保存退款").performClick();waitText("实际退款")
            bill("实际退款");waitText("第 1 期 · 冲减本金 ¥30.00 · 费用 ¥0.00");ui.onNodeWithText("更正账单").assertIsDisplayed().performClick()
            input("金额（元）","20");waitText("机构已确认冲减本金")
            ui.onNodeWithText("保存退款").performClick();waitText("实际退款")
            bill("实际退款");waitText("分期冲减待核对 ¥20.00");click("撤销上次修改");ui.waitUntil(12000){ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()}
            scene.onActivity {
                val data=androidx.lifecycle.ViewModelProvider(it)[local.youyu.xiaozhang.ui.LedgerModel::class.java].data!!
                assertEquals(1,data.entries.count {r->r.type==Direction.REFUND})
                assertEquals(17000L,data.dues().sumOf {d->d.principalLeft})
            }
        }
    }

    @Test fun chooseActualPeriodAmountsBeforePostingRepayment() {
        launch {
            val card=saveAccount(null,"分期卡","信用卡","",0)
            saveAccount(null,"工资卡","现金","",400000)
            val cat=dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}
            save("camera",0,Draft(DAILY,Direction.EXPENSE,cat.id,card,20000,System.currentTimeMillis(),merchant="相机"),
                schedule=scheduleTerms(20000,2,100,java.time.YearMonth.now(),defaultBilling(card)))
        }.use {scene->
            ui.selectWalletGroup("信用账户");click("记一笔还款")
            select("付款账户","工资卡 · 现金");select("待还信用账户","分期卡 · 信用卡")
            input("实际支付（元）","120")
            waitText("本金 ¥100.00 · 费用 ¥0.50");waitText("本金 ¥19.50 · 费用 ¥0.00")
            select("费用分类","餐饮");click("按实际账单调整")
            input("第 1 期本金","20");input("第 2 期本金","99.50")
            ui.onNodeWithText("保存还本金").performClick();ui.openAccountCards("信用账户");waitText("欠款 ¥80.50")
            scene.onActivity {
                val data=androidx.lifecycle.ViewModelProvider(it)[local.youyu.xiaozhang.ui.LedgerModel::class.java].data!!
                assertEquals(listOf(2000L,9950L),data.dues().map {d->d.paid})
                assertEquals(listOf(50L,0L),data.dues().map {d->d.feesPaid})
                assertEquals(20050L,periodTotals(data.entries).net)
                assertEquals(388000L,data.balances[data.accounts.first {a->a.name=="工资卡"}.id])
            }
        }
    }

    @Test fun transferBetweenSameNameAccounts() {
        launch { saveAccount(null,"同名卡","现金","",10000);saveAccount(null,"同名卡","现金","",5000) }.use {
            waitText("资金账户");ui.onNodeWithContentDescription("新增一笔").performClick();click("自有账户转账")
            input("金额（元）","20")
            select("转出账户","同名卡 · 现金 · 账户 1");select("转入账户","同名卡 · 现金 · 账户 1")
            ui.onNodeWithText("保存转账").performClick();waitText("转出和转入不能是同一账户");ui.onNodeWithText("知道了").performClick()
            click("转入账户 · 同名卡 · 现金 · 账户 1");ui.onNodeWithText("同名卡 · 现金 · 账户 2").performClick()
            ui.onNodeWithText("保存转账").performClick();waitText("资金账户")
            ui.openAccountCards("资金账户");waitText("¥80.00");waitText("¥70.00")
            bill("转账");waitText("转入账户");waitText("同名卡 · 现金 · 账户 2");click("撤销新增")
            waitText("没有匹配的账单");tab("首页");ui.openAccountCards("资金账户");waitText("¥100.00");waitText("¥50.00")
        }
    }

    @Test fun repaymentExpenseFilterShowsOnlyTheFee() {
        launch {
            saveAccount(null,"测试零钱","现金","",268050)
            saveAccount(null,"测试信用卡","信用卡","",128000)
        }.use {
            ui.selectWalletGroup("信用账户");click("记一笔还款")
            input("还款本金（元）","100")
            select("付款账户","测试零钱 · 现金");select("待还信用账户","测试信用卡 · 信用卡")
            click("费用、账本、日期与备注");input("手续费或利息（元，可选）","1.50")
            select("费用分类","餐饮");ui.onNodeWithText("保存还本金").performClick()
            ui.openAccountCards("信用账户");waitText("欠款 ¥1,180.00")
            tab("账单");tab("支出");waitText("还款手续费或利息")
            ui.onNodeWithText("− ¥1.50").assertExists()
            ui.onNodeWithText("还本金 ¥100.00").assertDoesNotExist()
            ui.onNodeWithText("还款手续费或利息").performClick()
            waitText("¥100.00");waitText("手续费或利息");waitText("¥1.50")
            ui.onNodeWithText("关闭").assertIsDisplayed().performClick();tab("统计");waitText("¥1.50")
        }
    }

    @Test fun creditPurchaseAndRefundToCredit() {
        launch {saveAccount(null,"白条账户","白条","",0)}.use {
            waitText("资金账户");ui.onNodeWithContentDescription("新增一笔").performClick()
            input("金额（元）","100");click("资金账户 · 账户待确认");waitText("白条账户 · 白条")
            ui.onNodeWithText("白条账户 · 白条").performClick();input("商家或来源","信用购物")
            ui.onNodeWithText("保存账单").assertIsDisplayed().performClick();ui.openAccountCards("信用账户");waitText("欠款 ¥100.00")
            bill("信用购物");click("登记退款");input("金额（元）","30")
            select("实际到账账户","白条账户 · 白条");ui.onNodeWithText("保存退款").performClick()
            waitText("退款 ¥30.00");tab("首页");ui.openAccountCards("信用账户");waitText("欠款 ¥70.00")
            tab("统计");waitText("¥70.00");waitText("− ¥30.00")
        }
    }

    @Test fun originalExpenseRefundReachesHomeListStatsAndBudget() {
        val today=LocalDate.now()
        val month=today.withDayOfMonth(1)
        launch {
            val a=saveAccount(null,"测试零钱","零钱","",268050)
            val cat=dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id
            save("original",0,Draft(DAILY,Direction.EXPENSE,cat,a,10000,1L,month.minusDays(1),"上月购物"))
            saveBudget(BudgetPeriod("now",DAILY,BudgetCycle.MONTH,month,month.withDayOfMonth(month.lengthOfMonth()),200000,emptyMap()),null)
        }.use { scene ->
            waitText("资金账户");bill("上月购物");click("登记退款")
            input("金额（元）","30");select("实际到账账户","测试零钱 · 零钱")
            input("商家或来源","退货到账");ui.onNodeWithText("保存退款").performClick()
            waitText("退货到账");bill("退货到账");waitText("已关联原支出")
            ui.onNodeWithText("剩余可关联 ¥70.00").performScrollTo().assertIsDisplayed()
            shot(scene,"refund-detail",true)
            ui.onNodeWithText("关闭").assertIsDisplayed().performClick();tab("统计");waitText("¥-30.00")
            tab("首页");waitText("¥2,710.50")
            ui.onNodeWithText("退款").performScrollTo().assertIsDisplayed()
            waitText("− ¥30.00");waitText("¥-30.00")
            waitText("¥0.00")
            shot(scene,"home-refund")
            ui.openHomePage("预算");waitText("¥2,030.00")
            val days=(today.lengthOfMonth()-today.dayOfMonth+1).toLong()
            waitText(Money.display((200000L+days/2)/days+3000))
        }
    }
}
