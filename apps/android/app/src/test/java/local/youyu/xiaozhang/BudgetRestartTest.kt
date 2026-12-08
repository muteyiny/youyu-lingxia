package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*
import java.io.File
import java.time.LocalDate
import java.lang.management.ManagementFactory

// Only the test application redirects its SQLite file into the same directory for both workers.
class BudgetHostApplication : YouyuApplication() {
    override fun getDatabasePath(name: String) = File(requireNotNull(System.getProperty("youyu.budget.dir")), name)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="zh-rCN-w390dp-h844dp-mdpi",application=BudgetHostApplication::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BudgetRestartTest {
    @get:Rule val ui=createEmptyComposeRule()
    private fun waitText(value: String) = ui.waitUntil(20000) {
        ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty()
    }
    private fun click(value: String) { ui.onNodeWithText(value).performScrollTo().performClick() }
    private fun amount(remaining: String, daily: String) {
        waitText(daily)
        ui.onNodeWithText(daily).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(remaining).performScrollTo().assertIsDisplayed()
    }
    private fun selectTrip() {
        waitText("资金账户")
        ui.onNodeWithContentDescription("账本管理").performClick()
        click("旅行账本")
        waitText("旅行账本  ⌄")
        ui.openHomePage("预算")
    }
    private fun bills() {
        ui.onNode(hasText("账单") and isSelectable()).performClick()
        ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("预算复核午餐"))
        ui.onNodeWithText("预算复核午餐").performClick()
    }
    private fun home() {
        ui.onNode(hasText("首页") and isSelectable()).performClick()
        ui.openHomePage("预算")
    }
    private fun shot(root: android.view.View, dir: File, name: String) {
        val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        File(dir,name+".png").outputStream().use {assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        bitmap.recycle()
    }

    @Test fun qa13HomeAndEntryAcrossRealWorkers() {
        val dir=File(requireNotNull(System.getProperty("youyu.budget.dir")))
        val phase=System.getProperty("youyu.budget.phase")
        val pid=ManagementFactory.getRuntimeMXBean().name
        val marker=File(dir,"writer.txt")
        if(phase=="create") assertTrue(dir.mkdirs()) else {
            assertEquals("reopen",phase); assertTrue(File(dir,"personal-ledger.db").length()>0)
            assertNotEquals(marker.readText(),pid)
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            selectTrip()
            if(phase=="create") {
                click("设置总预算")
                ui.onNodeWithContentDescription("总预算（元）").performTextInput("2000")
                ui.onNodeWithContentDescription("结束日期（YYYY-MM-DD）").performScrollTo().performTextInput(LocalDate.now().plusDays(9).toString())
                ui.onNodeWithContentDescription("餐饮限额").performScrollTo().performTextInput("300")
                ui.onNodeWithText("保存预算").performClick()
                amount("¥2,000.00","¥200.00")
                ui.onNodeWithContentDescription("新增一笔").performClick()
                ui.onNodeWithText("金额（元）").performTextInput("50")
                ui.onNodeWithText("商家或来源").performScrollTo().performTextInput("预算复核午餐")
                ui.onNodeWithText("保存账单").assertIsDisplayed().performClick()
                amount("¥1,950.00","¥150.00")
                it.onActivity { activity -> shot(activity.window.decorView,dir,"home-spent") }
                click("编辑预算")
                waitText("预算设置")
                it.onActivity {
                    val dialog = requireNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog())
                    shot(requireNotNull(dialog.window).decorView,dir,"budget-editor")
                }
                ui.onNodeWithText("取消").performClick()
                marker.writeText(pid)
            } else {
                amount("¥1,950.00","¥150.00")
                bills(); ui.onNodeWithText("更正账单").assertIsDisplayed().performClick()
                ui.onNodeWithText("金额（元）").performTextReplacement("60")
                ui.onNodeWithText("保存账单").assertIsDisplayed().performClick(); waitText("− ¥60.00")
                home(); amount("¥1,940.00","¥140.00")
                bills(); click("撤销上次修改"); waitText("− ¥50.00")
                home(); amount("¥1,950.00","¥150.00")
                bills(); click("撤销新增"); waitText("没有匹配的账单")
                home(); amount("¥2,000.00","¥200.00")
                File(dir,"reader.txt").writeText(pid)
            }
        }
    }
}
