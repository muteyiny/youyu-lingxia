package local.youyu.xiaozhang

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PaperButtonSemanticsTest : FileUiActions() {
    private val buttonRole = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test fun buttonTonesExposeTheirRoleAndRespectDisabledClicks() {
        val clicks = mutableListOf<String>()
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                activity.setContent {
                    PaperTheme(false) {
                        Column {
                            Action("存入") { clicks += "存入" }
                            for (enabled in listOf(true, false)) {
                                val state = if (enabled) "启用" else "停用"
                                PrimaryButton({ clicks += "主" }, enabled = enabled) { Text("主$state") }
                                LineButton({ clicks += "描边" }, enabled = enabled) { Text("描边$state") }
                                GhostButton({ clicks += "文字" }, enabled = enabled) { Text("文字$state") }
                            }
                        }
                    }
                }
            }
            ui.onNodeWithText("存入").assert(buttonRole).assertHasClickAction().performClick()
            for (tone in listOf("主", "描边", "文字")) {
                ui.onNodeWithText(tone + "启用").assert(buttonRole).assertIsEnabled().assertHasClickAction().performClick()
                ui.onNodeWithText(tone + "停用").assert(buttonRole).assertIsNotEnabled().performTouchInput { click() }
            }
            ui.runOnIdle { assertEquals(listOf("存入", "主", "描边", "文字"), clicks) }
        }
    }

    @Test fun entryFormExposesSaveAndCloseAsButtons() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("净资产")
            ui.onNodeWithContentDescription("新增一笔").performClick()
            waitFor("金额（元）")
            ui.onNodeWithText("关闭").assert(buttonRole).assertIsEnabled().assertIsDisplayed().performClick()
            ui.waitUntil(15000) { ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
            ui.onNodeWithContentDescription("新增一笔").performClick()
            input("金额（元）", "1.23")
            input("商家或来源", "虚构文具铺")
            ui.onNodeWithText("保存账单").assert(buttonRole).assertHasClickAction().assertIsEnabled().assertIsDisplayed().performClick()
            ui.waitUntil(15000) { ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }
            tab("账单")
            waitFor("虚构文具铺")
            waitFor("¥1.23")
        }
    }
}
