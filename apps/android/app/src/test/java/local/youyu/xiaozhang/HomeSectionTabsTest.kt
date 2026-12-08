package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.time.LocalDate
import local.youyu.xiaozhang.store.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(application=P75ScreensApplication::class,sdk=[35],qualifiers="zh-rCN-w320dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class HomeSectionTabsTest:FileUiActions() {
    @Test fun receiptAndOverviewLinksFollowTheSelectedBook() {
        onDisk {
            val store=(RuntimeEnvironment.getApplication() as YouyuApplication).ledger
            store.initialize()
            val today=LocalDate.now()
            val at=System.currentTimeMillis()
            val wallet=store.saveAccount(null,"虚构零钱","现金","",10_000)
            val categories=store.dao.categories()
            fun category(book:String,name:String)=categories.single {it.bookId==book && it.name==name}.id
            val meal=category(DAILY,"餐饮")
            store.save("lunch",0,Draft(DAILY,Direction.EXPENSE,meal,wallet,1100,at,today,"虚构午餐"))
            store.save("book",0,Draft(DAILY,Direction.EXPENSE,category(DAILY,"购物"),wallet,200,at,today,"虚构书店"))
            store.save("refund",0,Draft(DAILY,Direction.REFUND,meal,wallet,300,at,today,"虚构退款",original="lunch"))
            store.save("wage",0,Draft(DAILY,Direction.INCOME,category(DAILY,"工资"),wallet,4500,at,today,"虚构工资"))
            store.save("travel",0,Draft(TRAVEL,Direction.EXPENSE,category(TRAVEL,"餐饮"),null,9900,at,today,"虚构旅行"))
            store.saveBudget(BudgetPeriod("daily-month",DAILY,BudgetCycle.MONTH,today.withDayOfMonth(1),
                today.withDayOfMonth(today.lengthOfMonth()),900,emptyMap()),null)
        }
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            fun categoryBills() {
                ui.onNode(hasText("餐饮，日常账本",substring=true) and hasClickAction()).performScrollTo().performClick()
                waitFor("筛选合计 · 2 笔")
                ui.onNode(hasText("账单") and isSelectable()).assertIsSelected()
            }
            waitFor("净资产")
            val month = LocalDate.now().monthValue
            fun switch(page: String) = ui.onNodeWithText("${month}月 / $page")
            val header = switch("资金").fetchSemanticsNode().boundsInWindow
            org.junit.Assert.assertTrue("page control sits in the upper right", header.left > 160 && header.top < 90)
            ui.onNodeWithText("本月分类支出", substring=true).assertDoesNotExist()
            ui.onNodeWithText("本期剩余").assertDoesNotExist()
            for (amount in listOf("¥10.00","¥13.00","− ¥3.00","¥45.00"))
                ui.onNodeWithText(amount).performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("¥99.00").assertDoesNotExist()
            switch("资金").performClick()
            switch("分类").assertIsDisplayed()
            ui.onNodeWithText("资金账户").assertDoesNotExist()
            ui.onNode(hasText("餐饮，日常账本，¥8.00",substring=true)).assertExists()
            switch("分类").performClick()
            waitFor("自然月预算 · 日常账本")
            ui.onNodeWithText("¥-1.00").assertExists()
            ui.onNodeWithText("资金账户").assertDoesNotExist()
            scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            switch("资金").performClick()
            waitFor("本月分类支出")
            categoryBills()
            scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            waitFor("本月分类支出")
            categoryBills()
            ui.onNodeWithText("分类：餐饮 ×").performScrollTo().performTouchInput {click()}
            waitFor("筛选合计 · 4 笔")
            tab("首页")
            ui.onNodeWithContentDescription("账本管理").performClick()
            btn("旅行账本").performScrollTo().performClick()
            waitFor("旅行账本  ⌄")
            ui.onNodeWithText("− ¥0.00").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("¥13.00").assertDoesNotExist()
            switch("资金").performClick()
            ui.onNode(hasText("餐饮，旅行账本，¥99.00",substring=true)).assertExists()
            switch("分类").performClick()
            waitFor("尚未设置预算")
            switch("预算").performClick()
            switch("资金").assertIsDisplayed()

            tab("统计")
            waitFor("净支出（支出 − 退款）")
            ui.onNode(hasText("全部账本") and isSelectable()).assertDoesNotExist()
            fun expectNet(amount: String) {
                val matcher = hasText(amount) and hasText("净支出（支出 − 退款）")
                ui.waitUntil(15_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
                ui.onNode(matcher).assertIsDisplayed()
            }
            expectNet("¥99.00")
            btn("旅行账本").performClick()
            expectNet("¥109.00")
            ui.onNodeWithContentDescription("上个月").performClick()
            expectNet("¥0.00")
            btn("全部账本").performClick()
            expectNet("¥0.00")
            ui.onNodeWithContentDescription("下个月").performClick()
            expectNet("¥99.00")
            btn("旅行账本").performTouchInput { longClick() }
            btn("日常账本").performScrollTo().performClick()
            waitFor("¥10.00")
            expectNet("¥10.00")
            File("build/reports/p75-home").apply {mkdirs()}.resolve("home-pages-v58.txt").writeText(
                "widthDp=320\ndailyGrossCents=1300 refundCents=300 netCents=1000 incomeCents=4500\n"+
                "dailyBudgetOverCents=100 categoryNetCents=800\ncategoryFiltered=2 cleared=4\n"+
                "travelNetCents=9900 travelBudget=unset systemBackToCategory=true\n"+
                "statsTravel=9900 statsAll=10900 previousMonth=0 statsDaily=1000")
        }
    }
}
