package local.youyu.xiaozhang

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import java.util.concurrent.CountDownLatch
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w430dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class V62RepaymentUiTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun commonFormRequiresChoiceOfCreditAccount() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            lateinit var model: LedgerModel
            lateinit var chosenCredit: String
            scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
            ui.waitUntil(20000) { ui.waitForIdle(); model.data != null && !model.busy }
            val seeded = CountDownLatch(1)
            scene.onActivity {
                model.run({
                    model.store.saveAccount(null, "测试现金", "现金", "", 20000)
                    model.store.saveAccount(null, "虚构甲卡", "信用卡", "", 10000)
                    model.store.saveAccount(null, "虚构乙卡", "信用卡", "", 20000)
                }) { seeded.countDown() }
            }
            ui.waitUntil(20000) { ui.waitForIdle(); seeded.count == 0L }
            val saved = CountDownLatch(1)
            scene.onActivity { activity ->
                val data = requireNotNull(model.data)
                chosenCredit = data.accounts.single { it.name == "虚构乙卡" }.id
                activity.setContent {
                    PaperTheme(false) {
                        Column(Modifier.fillMaxSize()) {
                            MovementForm(model, data, "review-repayment", null, Direction.REPAYMENT, null, DAILY) { saved.countDown() }
                        }
                    }
                }
            }
            ui.onNode(hasSetTextAction() and hasContentDescription("还款本金（元）")).performTextReplacement("1.00")
            ui.onNodeWithText("确认还款").performClick()
            ui.waitUntil(20000) { ui.waitForIdle(); model.error == "请选择两个账户" }
            assertEquals(1L, saved.count)
            assertEquals(0, requireNotNull(model.data).entries.size)
            ui.onNodeWithContentDescription("待还信用账户").performClick()
            ui.onNodeWithText("虚构乙卡 · 信用卡").performClick()
            ui.onNodeWithText("确认还款").performClick()
            ui.waitUntil(20000) { ui.waitForIdle(); saved.count == 0L }
            val bill = requireNotNull(model.data).entries.single { it.ticketId == "review-repayment" }
            assertEquals(100L, bill.cents)
            assertEquals(chosenCredit, bill.otherAccountId)
        }
    }
}
