package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.time.YearMonth
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BudgetEditorTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private fun waitText(label: String)=ui.waitUntil(20000){ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()}
    private fun click(label: String)=ui.onNodeWithText(label).performScrollTo().performClick()
    private fun input(label: String,value: String)=ui.onNode(hasSetTextAction() and (hasText(label) or hasContentDescription(label))).performScrollTo().performTextReplacement(value)

    @Test fun customCycleIsExplicitAndHistoricalMonthlyLimitCanBeEdited() {
        waitText("资金账户")
        ui.onNodeWithContentDescription("账本管理").performClick()
        input("新账本名称","同名行程")
        ui.onNodeWithText("创建账本").assertIsDisplayed().performClick(); waitText("同名行程  ⌄")
        ui.openHomePage("预算")
        click("设置总预算")
        input("总预算（元）","90")
        ui.onNodeWithText("自然月").assertIsNotSelected()
        ui.onNodeWithText("指定起止日").assertIsNotSelected()
        click("自然月")
        val previous=YearMonth.now().minusMonths(1).toString()
        input("预算月份（YYYY-MM）",previous)
        input("餐饮限额","100"); ui.onNodeWithText("保存预算").performClick()
        waitText("操作未完成"); ui.onNodeWithText("知道了").performClick()
        input("餐饮限额","30"); ui.onNodeWithText("保存预算").performClick()
        waitText(previous+" · 已结束")
        click("查看预算期间"); ui.onNodeWithText("回到本期").performClick()
        waitText("尚未设置预算"); click("设置总预算")
        input("总预算（元）","200"); click("指定起止日")
        val start=YearMonth.now().atDay(1)
        input("开始日期（YYYY-MM-DD）",start.toString())
        input("结束日期（YYYY-MM-DD）",start.plusMonths(1).plusDays(4).toString())
        ui.onNodeWithText("保存预算").performClick(); waitText("¥200.00")
        click("查看预算期间"); ui.onNodeWithText(previous).performClick()
        waitText(previous+" · 已结束")
        click("编辑预算"); input("总预算（元）","95"); ui.onNodeWithText("保存预算").performClick()
        waitText("¥95.00"); click("查看预算期间"); ui.onNodeWithText("回到本期").performClick()
        waitText("¥200.00")
        click("本期预算 · 同名行程  ⌄"); click("日常账本")
        waitText("尚未设置预算")
    }
}
