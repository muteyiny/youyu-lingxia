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
import java.lang.management.ManagementFactory
import java.time.*
import java.util.concurrent.CountDownLatch
import org.json.*

class FileRestartApplication:YouyuApplication() {
    override fun getDatabasePath(name:String)=File(requireNotNull(System.getProperty("youyu.files.dir")),name)
}
@RunWith(RobolectricTestRunner::class)
@Config(application=FileRestartApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileRestartTest:FileUiActions() {
    private val folder=File(requireNotNull(System.getProperty("youyu.files.dir")))
    private val today=LocalDate.now()
    private lateinit var model:LedgerModel
    private fun record(label:String,net:Long,cash:Long) {
        val data=requireNotNull(model.data)
        val period=data.entries.filter {it.bookId==DAILY && it.day.startsWith(YearMonth.from(today).toString())}
        val totals=periodTotals(period)
        val balance=data.balances.getValue(data.accounts.single().id)
        val budget=data.budgetAmounts(data.budgets.single(),today)
        assertEquals(net,totals.net);assertEquals(cash,balance);assertEquals(20000-net,budget.remaining)
        val json=JSONObject().put("phase",label).put("pid",ManagementFactory.getRuntimeMXBean().name.substringBefore("@"))
            .put("netCents",net).put("assetCents",balance).put("refundCents",totals.refunded).put("budgetRemainingCents",budget.remaining)
            .put("activeDailyTickets",data.entries.count {it.bookId==DAILY && it.deletedAt==null})
        File(folder,label+".json").writeText(json.toString(2))
    }
    private fun prepare(scene:ActivityScenario<MainActivity>) {
        val gate=CountDownLatch(1)
        scene.onActivity {model.run({
            val store=model.store
            val wallet=store.saveAccount(null,"小钱包","现金","",100000)
            val a=store.dao.account(wallet);a.anchorAt=today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();store.dao.updateAccount(a)
            val month=YearMonth.from(today)
            store.saveBudget(BudgetPeriod("period",DAILY,BudgetCycle.MONTH,month.atDay(1),month.atEndOfMonth(),20000,emptyMap()),null)
            val cat=store.dao.categories().first {it.bookId==TRAVEL && it.direction=="EXPENSE"}
            store.save("trip",0,Draft(TRAVEL,Direction.EXPENSE,cat.id,null,700,1000,today,"旅行午餐"))
        }){gate.countDown()}}
        ui.waitUntil(15000){ui.waitForIdle();gate.count==0L}
        val last=today.withDayOfMonth(1).minusDays(1)
        File(folder,"flow.csv").writeText("微信支付账单明细\n交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号,商户单号,备注\n"+
            "$today 10:00:00,商户消费,青禾餐桌,餐,支出,50.00,零钱,支付成功,W1,,\n"+
            "$today 11:00:00,商户消费,测试车票,票,支出,20.00,零钱,支付成功,W2,,\n"+
            "$today 12:00:00,退款,书店退款,书,收入,30.00,零钱,退款成功,R1,,\n"+
            "$last 12:00:00,商户消费,书店原款,书,支出,100.00,零钱,支付成功,W3,,\n")
    }
    private fun configure(n:Int,merchant:String,cat:String?=null) {
        val header="第 "+n+" 行 · "+merchant
        ui.onNodeWithText(header).performScrollTo().performClick()
        ui.onNodeWithText("实际资金账户 · 待确认").performScrollTo().performClick()
        ui.onNodeWithText("小钱包 · 现金").performClick()
        if(cat!=null){
            ui.onNodeWithText("分类 · 待分类").performScrollTo().performClick()
            ui.onNodeWithText(cat).performClick()
        }
    }
    private fun pages(net:String,budget:String,wallet:String,category:String,hasRefund:Boolean) {
        tab("首页");waitFor("本月快照");waitFor(net)
        val expand="展开资金账户"
        if(ui.onAllNodesWithContentDescription(expand).fetchSemanticsNodes().isNotEmpty()) ui.onNodeWithContentDescription(expand).performScrollTo().performClick()
        ui.onNode(hasText("小钱包") and hasText(wallet)).performScrollTo().assertIsDisplayed()
        ui.openHomePage("分类");waitFor("本月分类支出");waitFor(category)
        // P7.5-03 起首页分类为卡片，读屏文本为「分类，账本，金额，笔数」
        if(hasRefund){waitFor("购物，日常账本，¥-30.00")}
        ui.openHomePage("资金");ui.openHomePage("预算");waitFor(budget)
        tab("账单")
        val bills=ui.onNode(hasScrollToIndexAction())
        bills.performScrollToIndex(0);tab("本月")
        bills.performScrollToNode(hasText("筛选合计 · "+(if(hasRefund) 3 else 1)+" 笔"))
        bills.performScrollToNode(hasText(net))
        ui.onAllNodesWithText(net).onFirst().assertIsDisplayed()
        tab("统计");waitFor(net);waitFor(category)
    }
    @Test fun importEditReopenDedupeUndo() {
        val writer=System.getProperty("youyu.files.phase")=="create"
        if(writer) assertTrue(folder.mkdirs()) else assertTrue(File(folder,"personal-ledger.db").length()>0)
        Robolectric.setupContentProvider(FictionalDocuments::class.java,"test.documents")
        ActivityScenario.launch(MainActivity::class.java).use {scene->
            scene.onActivity {model=ViewModelProvider(it)[LedgerModel::class.java]}
            waitFor("你好，")
            if(writer) {
                prepare(scene)
                importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"flow")
                waitFor("新增 4 · 已匹配 0");configure(3,"青禾餐桌");configure(5,"书店退款","购物")
                configure(6,"书店原款");waitFor("早于余额基准")
                button("确认导入");waitFor("已确认导入");button("关闭")
                pages("¥40.00","¥160.00","¥980.00","¥70.00",true);waitFor("¥-30.00")
                btn("日常账本").performScrollTo().performClick();waitFor("¥47.00");btn("全部账本").performScrollTo().performClick()
                record("imported",4000,98000)
                tab("账单");tab("本月")
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("青禾餐桌"))
                ui.onNodeWithText("青禾餐桌").performClick()
                ui.onNodeWithText("更正账单").assertIsDisplayed().performClick()
                input("金额（元）","60.00");ui.onNodeWithText("保存账单").assertIsDisplayed().performClick()
                pages("¥50.00","¥150.00","¥970.00","¥80.00",true);record("edited",5000,97000)
            } else {
                pages("¥50.00","¥150.00","¥970.00","¥80.00",true)
                record("reopened",5000,97000)
                assertNotEquals(JSONObject(File(folder,"edited.json").readText()).getString("pid"),
                    ManagementFactory.getRuntimeMXBean().name.substringBefore("@"))
                importMenu();button("选择账单文件");selectDocument(scene,Intent.ACTION_OPEN_DOCUMENT,"flow")
                waitFor("新增 0 · 已匹配 4")
                ui.onNodeWithText("取消预览").performScrollTo().performClick()
                ui.onNodeWithText("微信 · 日常账本",substring=true).performScrollTo().performClick()
                ui.onNodeWithText("查看撤销范围").performScrollTo().performClick()
                waitFor("将移入回收站 3 笔");waitFor("导入后已更正")
                button("确认撤销批次");waitFor("批次已撤销。");button("关闭")
                pages("¥60.00","¥140.00","¥940.00","¥60.00",false);record("undone",6000,94000)
                tab("账单");ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("青禾餐桌"))
                ui.onNodeWithText("青禾餐桌").performClick();waitFor("小钱包 · 现金")
            }
        }
    }
}
