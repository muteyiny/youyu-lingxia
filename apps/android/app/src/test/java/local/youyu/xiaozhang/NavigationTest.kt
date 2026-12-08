package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun waitFor(matcher: SemanticsMatcher) = ui.waitUntil(20000) {
        ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }
    @Test fun searchCalendarAppearanceAndBack() {
        val app=ui.activity.application as YouyuApplication
        val today=java.time.LocalDate.now(app.clock)
        waitFor(hasText("资金账户")); ui.onNode(hasText("账单") and isSelectable()).performClick()
        ui.onNode(hasSetTextAction()).performTextInput("没有这样的商家")
        ui.onNodeWithText("没有匹配的账单").assertIsDisplayed()
        ui.onNode(hasText("计划") and isSelectable()).performClick()
        waitFor(hasText("在这一天新增计划"))
        ui.onNodeWithText("在这一天新增计划").performScrollTo().performClick()
        ui.onNode(hasText("计划标题") and hasSetTextAction()).performTextInput("日历导航核对")
        ui.onNodeWithText("保存计划").performScrollTo().performClick()
        waitFor(hasContentDescription("完成：日历导航核对"))
        ui.onNodeWithContentDescription("下个月").performScrollTo().performClick()
        // 计划列表在 IO 线程按所选日期加载（P6 起），Compose 空闲等待不覆盖该线程，须等到列表出现。
        waitFor(hasText("当天没有计划"))
        ui.onNodeWithText("当天没有计划").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("今天").performScrollTo().performClick()
        waitFor(hasText("${today.monthValue} 月 ${today.dayOfMonth} 日 · 当日计划"))
        ui.onNodeWithText("${today.monthValue} 月 ${today.dayOfMonth} 日 · 当日计划").performScrollTo().assertIsDisplayed()
        waitFor(hasText("日历导航核对"))
        ui.onNodeWithText("日历导航核对").performScrollTo().assertIsDisplayed()
        ui.onNode(hasText("我的") and isSelectable()).performClick()
        // 外观自 P8 起写入 portable_settings（后台事务），选中状态在写入完成后才更新。
        ui.onNodeWithText("深色").performScrollTo().performClick()
        waitFor(hasText("深色") and isSelected())
        ui.onNodeWithText("深色").assertIsSelected()
        ui.activityRule.scenario.recreate();waitFor(hasText("深色"))
        ui.onNodeWithText("深色").assertIsSelected()
        ui.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        ui.onNode(hasText("首页") and isSelected()).assertIsDisplayed()
    }
    @Test fun homeOverviewCreateExpenseReopenDetailAndUndo() {
        waitFor(hasText("资金账户"));ui.onNodeWithText("资金账户").assertIsSelected()
        ui.openHomePage("预算")
        ui.onNodeWithText("尚未设置预算").assertIsDisplayed()
        ui.openHomePage("资金")
        ui.openHomePage("分类")
        ui.onNodeWithText("日常账本 · 本月分类支出").assertExists()
        ui.openHomePage("资金")
        ui.onNodeWithText("添加资金账户").performScrollTo().performClick()
        ui.onNodeWithText("账户名称").performTextInput("虚构零钱")
        ui.onNodeWithText("当前余额（可留空）").performScrollTo().performTextInput("2680.50")
        ui.onNodeWithText("保存").assertIsDisplayed().performClick()
        waitFor(hasText("¥2,680.50"))
        ui.onNodeWithContentDescription("新增一笔").performClick()
        ui.onNodeWithText("金额（元）").performTextInput("12.34")
        ui.onNodeWithText("资金账户 · 账户待确认").performScrollTo().performClick()
        ui.onNodeWithText("虚构零钱 · ",substring=true).performClick()
        ui.onNodeWithText("商家或来源").performScrollTo().performTextInput("虚构面馆")
        ui.onNodeWithText("保存账单").assertIsDisplayed().performClick()
        waitFor(hasText("¥2,668.16"))
        ui.activityRule.scenario.recreate();waitFor(hasText("¥2,668.16"))
        ui.onNode(hasText("账单") and isSelectable()).performClick()
        ui.onNodeWithText("虚构面馆").performClick()
        ui.onNodeWithText("撤销新增").performScrollTo().performClick()
        waitFor(hasText("没有匹配的账单"))
        ui.onNode(hasText("首页") and isSelectable()).performClick()
        ui.onNodeWithText("¥2,680.50").assertIsDisplayed()
    }
}
