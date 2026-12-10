package local.youyu.xiaozhang

import android.database.sqlite.SQLiteException
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w430dp-h1200dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class V62ScreensTest {
    @get:Rule val ui = createEmptyComposeRule()
    private fun seed(scene: ActivityScenario<MainActivity>, work: (Ledger) -> Unit): LedgerModel {
        lateinit var model: LedgerModel
        scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
        ui.waitUntil(20000) { ui.waitForIdle(); model.data != null && !model.busy }
        val done = CountDownLatch(1)
        scene.onActivity { model.run({ work(model.store) }) { done.countDown() } }
        ui.waitUntil(20000) { ui.waitForIdle(); done.count == 0L }
        return model
    }

    @Test fun accountFilterIncludesBothLegsAndAmountSortCrossesDates() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            val date = LocalDate.of(2026,12,5)
            val model = seed(scene) { s ->
                val a = s.saveAccount(null,"现金甲","现金","",null)
                val b = s.saveAccount(null,"资金乙","现金","",null)
                val c = s.saveAccount(null,"信用丙","信用卡","",null)
                s.save("small",0,Draft(DAILY,Direction.TRANSFER,null,a,100,2000,date,"今天小额",otherAccount=b))
                s.save("large",0,Draft(DAILY,Direction.TRANSFER,null,a,10000,1000,date.minusDays(1),"昨天大额",otherAccount=b))
                s.save("repay",0,Draft(DAILY,Direction.REPAYMENT,null,a,500,3000,date,"还款给丙",otherAccount=c))
            }
            val view = model.data!!
            scene.onActivity { activity -> activity.setContent { PaperTheme(false) {
                CompositionLocalProvider(LocalToasts provides remember { PaperToastState() }) {
                    BillList(view, view.entries,false,view.book(DAILY),{}, {}, {}, null, {},today=date)
                }
            } } }
            val filterBounds = ui.onNodeWithContentDescription("高级筛选").fetchSemanticsNode().boundsInRoot
            val directionBounds = ui.onNode(hasText("全部") and hasClickAction()).fetchSemanticsNode().boundsInRoot
            assertTrue(directionBounds.left >= filterBounds.right)
            assertEquals(filterBounds.center.y, directionBounds.center.y, 1f)
            fun filter(name: String) {
                ui.onNodeWithContentDescription("高级筛选").performClick()
                ui.onNodeWithText(name).performClick()
                ui.onNodeWithText("应用筛选").performClick()
            }
            filter("资金乙")
            ui.onNodeWithText("昨天大额").assertExists()
            ui.onNodeWithText("还款给丙").assertDoesNotExist()
            ui.onNodeWithContentDescription("排序设置").performClick()
            ui.onNodeWithText("金额从大到小").performClick()
            val high = ui.onNodeWithText("昨天大额").fetchSemanticsNode().boundsInRoot.top
            val low = ui.onNodeWithText("今天小额").fetchSemanticsNode().boundsInRoot.top
            assertTrue(high < low)
            filter("信用丙")
            ui.onNodeWithText("还款给丙").assertExists()
            ui.onNodeWithText("今天小额").assertDoesNotExist()
        }
    }

    @Test fun planReadFailureDropsPreviousDateAndCanRetry() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            val source = mutableStateOf<Flow<String>>(flowOf("甲日任务"))
            var attempts = 0
            scene.onActivity { a -> a.setContent { PaperTheme(false) { PlanData(source.value) { Text(it) } } } }
            ui.onNodeWithText("甲日任务").assertExists()
            ui.runOnIdle { source.value = flow {
                if (++attempts == 1) throw SQLiteException("fixture")
                emit("乙日任务")
            } }
            ui.onNodeWithText("甲日任务").assertDoesNotExist()
            ui.onNodeWithText("计划读取失败，重试").performClick()
            ui.onNodeWithText("乙日任务").assertExists()
        }
    }

    @Test fun historicalStatisticsOpensBillsForThatSameMonth() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            val today = LocalDate.now()
            seed(scene) { s ->
                val cat = s.view().categoryChoices(DAILY,Direction.EXPENSE).single { it.name == "餐饮" }.id
                s.save("previous",0,Draft(DAILY,Direction.EXPENSE,cat,null,1250,1000,today.minusMonths(1),"上月专项测试"))
                s.save("current",0,Draft(DAILY,Direction.EXPENSE,cat,null,3600,2000,today,"本月专项测试"))
            }
            ui.onNode(hasText("统计") and isSelectable()).performClick()
            ui.onNodeWithContentDescription("上一周期").performClick()
            ui.onNodeWithText("餐饮").performScrollTo().performClick()
            ui.onNode(hasText("账单明细",substring=true) and hasClickAction()).performScrollTo().performClick()
            ui.onNodeWithText("上月专项测试").assertExists()
            ui.onNodeWithText("本月专项测试").assertDoesNotExist()
        }
    }

    @Test fun pendingReceiptBeyondFiveHundredShowsInQueue() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            val model = seed(scene) { s -> s.atomic {
                val now = System.currentTimeMillis()
                for (i in 0..500) s.dao.insertWechatReceipt(LedgerDb.WechatReceipt().apply {
                    id = "review-$i"; state = if(i==0) "PENDING" else "DISMISSED"; cents = 1278; seenAt = now - 501 + i
                })
            } }
            ui.onNode(hasText("我的") and isSelectable()).performClick()
            val badge = hasText("自动记账与支付观察") and hasText("1")
            ui.waitUntil(20000) {
                ui.waitForIdle()
                ui.onAllNodes(badge).fetchSemanticsNodes().isNotEmpty()
            }
            scene.onActivity { a -> a.setContent { PaperTheme(false) { RecognitionEcoHub(model, model.data!!, initialOpenQueue=true) } } }
            ui.waitUntil(20000) { ui.waitForIdle(); ui.onAllNodesWithText("待核对（1）").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("全部观察 · 30天（501）").assertExists()
            ui.onNodeWithText("暂无待核对项").assertDoesNotExist()
        }
    }
}
