package local.youyu.xiaozhang

import android.Manifest
import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import java.io.File
import java.time.*
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch

class InstallmentFileApplication:YouyuApplication() {
    override fun getDatabasePath(name:String)=File(requireNotNull(System.getProperty("youyu.installment.dir")),name)
}
@RunWith(RobolectricTestRunner::class)
@Config(application=InstallmentFileApplication::class,sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InstallmentRestartTest {
    @get:Rule val ui=createEmptyComposeRule()
    private fun waitText(s:String)=ui.waitUntil(15000){ui.onAllNodesWithText(s).fetchSemanticsNodes().isNotEmpty()}
    private fun click(s:String){waitText(s);val node=ui.onNodeWithText(s)
        if(s!="关闭") node.performScrollTo()
        node.performClick()}
    private fun input(s:String,v:String)=ui.onNode((hasText(s) or hasContentDescription(s)) and hasSetTextAction()).performScrollTo().performTextReplacement(v)
    private fun tab(s:String)=ui.onNode(hasText(s) and isSelectable()).performClick()
    private fun pay(amount:String,last:Boolean) {
        ui.onNode(hasText("记一笔还款") and hasAnyAncestor(isDialog())).performScrollTo().performClick()
        input("实际支付（元）",amount);click("付款账户 · 请选择")
        ui.onNodeWithText("测试钱包 · 现金").performClick()
        if(!last) {waitText("本金 ¥100.00 · 费用 ¥0.00");waitText("本金 ¥20.00 · 费用 ¥0.00")}
        if(last) {click("费用、账本、日期与备注");input("商家或来源","末笔结清")}
        ui.onNodeWithText("保存还本金").performClick()
        ui.openAccountCards("信用账户")
        waitText(if(last) "欠款 ¥0.00" else "欠款 ¥1,080.00")
    }
    private fun plan(text:String) {ui.openAccountCards("信用账户");click("分期卡");click(text)}
    @Test fun purchaseAndPayThenReopenUndo() {
        val folder=File(requireNotNull(System.getProperty("youyu.installment.dir")))
        val phase=System.getProperty("youyu.installment.phase")
        val writer=File(folder,"writer.txt")
        val pid=ManagementFactory.getRuntimeMXBean().name
        if(phase=="create") assertTrue(folder.mkdirs()) else {assertTrue(File(folder,"personal-ledger.db").length()>0);assertNotEquals(writer.readText(),pid)}
        Shadows.shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ActivityScenario.launch(MainActivity::class.java).use {scene->
            lateinit var model:LedgerModel
            scene.onActivity {model=ViewModelProvider(it)[LedgerModel::class.java]}
            ui.waitUntil(20000){ui.waitForIdle();model.data!=null && !model.busy}
            if(phase=="create") {
                val ready=CountDownLatch(1)
                scene.onActivity {model.run({
                    val store=model.store
                    store.saveAccount(null,"测试钱包","现金","",400000)
                    store.saveAccount(null,"分期卡","信用卡","",0)
                    val month=YearMonth.now()
                    store.saveBudget(BudgetPeriod("this-month",DAILY,BudgetCycle.MONTH,month.atDay(1),month.atEndOfMonth(),200000,emptyMap()),null)
                }){ready.countDown()}}
                ui.waitUntil(20000){ui.waitForIdle();assertNull(model.error);ready.count==0L}
                ui.openAccountCards("信用账户");click("分期卡");click("登记分期购买");input("购买金额（元）","1200");input("商家或来源","分期样品")
                input("纠正首个账期（YYYY-MM，可留空）",YearMonth.now().plusMonths(1).toString());ui.onNodeWithText("保存分期").assertIsDisplayed().performClick()
                waitText("未还本金");waitText("¥1,200.00");click("关闭")
                ui.openAccountCards("信用账户");waitText("欠款 ¥1,200.00");ui.openHomePage("预算");waitText("¥800.00");ui.openHomePage("资金")
                plan("分期样品 · 12 期 · 剩余 ¥1,200.00");pay("120",false)
                plan("分期样品 · 12 期 · 剩余 ¥1,080.00");waitText("剩余 ¥80.00");pay("1080",true)
                plan("分期样品 · 12 期 · 剩余 ¥0.00");waitText("已结清 · 无待提醒")
                writer.writeText(pid)
            } else {
                ui.openAccountCards("信用账户");waitText("欠款 ¥0.00");plan("分期样品 · 12 期 · 剩余 ¥0.00")
                assertEquals(12,ui.onAllNodesWithText("已结清").fetchSemanticsNodes().size)
                waitText("已结清 · 无待提醒");click("关闭")
                tab("账单");ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("末笔结清"))
                ui.onNodeWithText("末笔结清").performClick();click("撤销新增")
                tab("首页");ui.openAccountCards("信用账户");waitText("欠款 ¥1,080.00");ui.openAccountCards("资金账户");waitText("¥3,880.00")
                plan("分期样品 · 12 期 · 剩余 ¥1,080.00");waitText("剩余 ¥80.00")
                val state=model.data!!
                assertEquals(33,state.reminderSlots(ZoneId.systemDefault(),state.delivered).size)
                ui.onNodeWithText("下次计划提醒",substring=true).performScrollTo().assertIsDisplayed()
                click("关闭");ui.openHomePage("预算");waitText("¥800.00")
                File(folder,"reader.txt").writeText(pid)
            }
            val data=model.data!!
            val card=data.accounts.single {it.isCredit}
            val wallet=data.accounts.single {!it.isCredit}
            val manager=RuntimeEnvironment.getApplication().getSystemService(android.app.AlarmManager::class.java)
            val alarm=Shadows.shadowOf(manager)
            ui.waitUntil(15000){alarm.scheduledAlarms.size==(if(phase=="create") 0 else 1)}
            val result=org.json.JSONObject().put("phase",phase).put("pid",pid).put("creditDebtCents",data.balances[card.id])
                .put("assetCents",data.balances[wallet.id]).put("budgetRemainingCents",data.budgetAmounts(data.budgets.single(),LocalDate.now()).remaining)
                .put("futureSlots",data.reminderSlots(ZoneId.systemDefault(),data.delivered).count {it.at>=Instant.now()})
                .put("systemAlarms",alarm.scheduledAlarms.size)
            val rows=org.json.JSONArray()
            data.dues().forEach {d->rows.put(org.json.JSONObject().put("number",d.term.number).put("due",d.term.dueDate)
                .put("principal",d.term.principal).put("paid",d.paid).put("remaining",d.remaining))}
            File(folder,phase+"-state.json").writeText(result.put("terms",rows).toString(2))
        }
    }
}
