package local.youyu.xiaozhang

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class GestureAuditTest {
    @get:Rule val ui = createEmptyComposeRule()

    private fun seeded(scene: ActivityScenario<MainActivity>): LedgerModel {
        lateinit var model: LedgerModel
        scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
        ui.waitUntil(20_000) {
            ui.waitForIdle()
            model.data != null && !model.busy
        }
        scene.onActivity {
            model.run({
                val accounts = model.store.dao.accounts()
                if (accounts.none { it.name == "核验现金" }) {
                    model.store.saveAccount(null, "核验现金", "现金", "", 10_000)
                }
                if (accounts.none { it.name == "核验信用" }) {
                    model.store.saveAccount(null, "核验信用", "信用卡", "", 5_000)
                }
            })
        }
        ui.waitUntil(20_000) {
            ui.waitForIdle()
            !model.busy && model.data!!.accounts.any { it.name == "核验信用" }
        }
        return model
    }

    @Test fun swipeGroupThenExpandDuringExit() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            val view = seeded(scene).data!!
            scene.onActivity { a -> a.setContent { PaperTheme(false) {
                var credit by remember { mutableStateOf(false) }
                var expanded by remember { mutableStateOf(false) }
                HomeWalletDeck(view, credit, { credit = it }, expanded, { expanded = it }, {}, {}, {})
            } } }
            ui.waitForIdle()
            val root = ui.onRoot()
            val start = Offset(170f, 90f)
            ui.mainClock.autoAdvance = false
            try {
                root.performTouchInput {
                    down(start)
                    moveTo(start.copy(x = 66f), 48)
                    up()
                }
                repeat(2) { ui.mainClock.advanceTimeByFrame() }
                root.performTouchInput {
                    down(start)
                    moveTo(start.copy(y = 165f), 48)
                    up()
                }
                repeat(45) { ui.mainClock.advanceTimeByFrame() }
                ui.onNodeWithText("核验信用", useUnmergedTree = true).assertIsDisplayed()
                ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)).assertExists()
            } finally { ui.mainClock.autoAdvance = true }
        }
    }

    @Test fun cardPressKeepsRoundedCorners() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            val view = seeded(scene).data!!
            scene.onActivity { a -> a.setContent { PaperTheme(false) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    HomeWalletDeck(view, false, {}, false, {}, {}, {}, {})
                }
            } } }
            ui.waitForIdle()
            val card = ui.onNode(hasText("已知净资产") and hasClickAction())
            val bounds = card.fetchSemanticsNode().boundsInWindow
            fun pixels(): List<Int> {
                var result = emptyList<Int>()
                scene.onActivity { activity ->
                    val view = activity.window.decorView
                    val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                    try {
                        view.draw(Canvas(image))
                        val top = bounds.top.toInt()
                        result = listOf(
                            image.getPixel(bounds.left.toInt() + 2, top + 2),
                            image.getPixel(bounds.right.toInt() - 3, top + 2),
                            image.getPixel(bounds.center.x.toInt(), top + 12),
                        )
                    } finally {
                        image.recycle()
                    }
                }
                return result
            }
            val initial = pixels()
            assertNotEquals("The sample includes the painted card", initial[0], initial[2])
            card.performTouchInput { down(center); advanceEventTime(650) }
            ui.mainClock.advanceTimeBy(650)
            val held = pixels()
            card.performTouchInput { up() }
            println("card corners before=${initial.take(2)} pressed=${held.take(2)}")
            assertEquals(initial.take(2), held.take(2))
        }
    }

    private fun traceFling(label: String, header: SemanticsNodeInteraction, startsExpanded: Boolean = false) {
        ui.waitForIdle()
        fun y() = header.fetchSemanticsNode().positionInWindow.y
        val before = y()
        ui.mainClock.autoAdvance = false
        try {
            val samples = mutableListOf<Float>()
            header.performTouchInput {
                down(center)
                if (startsExpanded) {
                    moveBy(Offset(0f, 138f), 150)
                    moveBy(Offset(0f, -40f), 12)
                    moveBy(Offset(0f, -42f), 12)
                } else {
                    moveBy(Offset(0f, -64f), 20)
                    moveBy(Offset(0f, -90f), 16)
                }
                up()
            }
            repeat(40) {
                ui.mainClock.advanceTimeByFrame()
                ui.waitForIdle()
                samples += y()
            }
            println("$label start=$before frames=$samples")
            if (startsExpanded) {
                assertEquals("Restored the expanded position", before, samples.last(), 1f)
            } else {
                assertTrue("Reached full height", before - samples.last() > 120f)
            }
            assertTrue("$label overshot the top: $samples", samples.min() >= samples.last() - 1f)
            assertTrue("$label moved back down: $samples", samples.zipWithNext().all { (a, b) -> b - a <= 1f })
            assertTrue("$label did not settle", samples.takeLast(8).distinct().size == 1)
        } finally { ui.mainClock.autoAdvance = true }
    }

    @Test fun addingAccountKeepsItsScrollPositionAfterFlickingUpAtTheBottom() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val title = "添加资金账户"
            ui.waitUntil(20_000) { ui.onAllNodesWithContentDescription(title).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription(title).performScrollTo().performClick()
            val root = ui.onNode(isRoot() and hasAnyDescendant(hasText(title)), useUnmergedTree = true)
            val header = ui.onNodeWithText(title, useUnmergedTree = true)
            val body = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
                and hasAnyDescendant(hasContentDescription("账户名称")), useUnmergedTree = true)
            fun range() = body.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            ui.waitForIdle()
            val h = root.fetchSemanticsNode().size.height.toFloat()
            val x = root.fetchSemanticsNode().size.width * 0.27f
            fun drag(from: Float, to: Float, steps: Int) {
                root.performTouchInput { advanceEventTime(640); down(Offset(x, from)) }
                for (step in 1..steps) {
                    root.performTouchInput { moveTo(Offset(x, from + (to - from) * step / steps), 10) }
                    ui.mainClock.advanceTimeByFrame()
                }
                root.performTouchInput { up() }
            }
            ui.mainClock.autoAdvance = false
            try {
                val start = header.fetchSemanticsNode().boundsInRoot.center.y + h * 0.17f
                drag(start, start - h * 0.21f, 2)
                ui.mainClock.advanceTimeBy(640)
                drag(h * 0.77f, h * 0.16f, 4)
                val bottom = range().maxValue()
                assertTrue(bottom > 0f)
                repeat(40) {
                    ui.mainClock.advanceTimeByFrame()
                    assertEquals("Unexpected reverse scroll at frame $it", bottom, range().value(), 1f)
                }
                drag(h * 0.38f, h * 0.51f, 5)
                ui.mainClock.advanceTimeBy(640)
                assertTrue("Dragging down intentionally must scroll back", range().value() < bottom - 10f)
            } finally { ui.mainClock.autoAdvance = true }
            ui.onNodeWithText("关闭").performClick()
        }
    }

    @Test fun accountFastFling() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seeded(scene)
            ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)).performSemanticsAction(SemanticsActions.Expand)
            ui.onAllNodes(hasText("核验现金") and hasClickAction()).onFirst().performClick()
            val header = ui.onNodeWithText("账户详情")
            ui.waitUntil(20_000) { ui.onAllNodesWithText("账户详情").fetchSemanticsNodes().size == 1 }
            traceFling("account", header)
        }
    }

    @Test fun expandedExpenseFastFling() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seeded(scene)
            ui.onNodeWithContentDescription("新增一笔").performClick()
            ui.onNode(hasText("更多") and hasClickAction()).performScrollTo().performClick()
            ui.onNodeWithText("红包").assertExists()
            traceFling("expense", ui.onNodeWithContentDescription("关闭"), startsExpanded = true)
        }
    }

    @Test fun advancedFilterFlingAndClose() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seeded(scene)
            ui.onNode(hasText("账单") and isSelectable()).performClick()
            ui.onNodeWithContentDescription("高级筛选").performClick()
            traceFling("filter", ui.onNodeWithText("账单高级筛选"), startsExpanded = true)
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.onNodeWithText("账单高级筛选").assertDoesNotExist()
        }
    }

    @Test fun headerSwitchThenPullBothGroups() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seeded(scene)
            fun switchAndPull(label: String, account: String) {
                val deck = ui.onNode(
                    SemanticsMatcher.keyIsDefined(SemanticsActions.Expand) or
                        SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)
                )
                val bounds = deck.fetchSemanticsNode().boundsInRoot
                val start = Offset(bounds.center.x, bounds.top + 90f)
                ui.onNode(hasText(label) and hasClickAction()).performTouchInput { click(center) }
                ui.mainClock.advanceTimeByFrame()
                ui.onRoot().performTouchInput {
                    down(start)
                    moveBy(Offset(0f, 21f), 12)
                    moveBy(Offset(0f, 63f), 36)
                    up()
                }
                ui.mainClock.advanceTimeBy(720)
                ui.onNode(hasText("$label ", substring = true) and hasClickAction()).assertExists()
                ui.onAllNodesWithText(account, useUnmergedTree = true).onFirst().assertIsDisplayed()
                ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)).assertExists()
            }
            ui.mainClock.autoAdvance = false
            try {
                switchAndPull("信用", "核验信用")
                switchAndPull("资金", "核验现金")
            } finally {
                ui.mainClock.autoAdvance = true
            }
        }
    }

    @Config(qualifiers = "zh-rCN-w390dp-h620dp-mdpi")
    @Test fun shortProfileCanReachLastControl() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seeded(scene)
            val tab = ui.onNode(hasText("我的") and isSelectable())
            tab.performClick()
            val scroll = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertTrue(range.maxValue() > 0f)
            scroll.performTouchInput { swipeUp() }
            val last = ui.onNodeWithText(FusionAccent.entries.last().title)
            last.assertIsDisplayed()
            assertTrue(last.fetchSemanticsNode().boundsInWindow.bottom <= tab.fetchSemanticsNode().boundsInWindow.top)
            println("short profile max=${range.maxValue()} after swipe=${range.value()}")
        }
    }

    @Config(qualifiers = "zh-rCN-w390dp-h770dp-mdpi")
    @Test fun profileFitsWithoutScrollableTail() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            seeded(scene)
            ui.onNode(hasText("我的") and isSelectable()).performClick()
            val scroll = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            val range = scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val last = ui.onNodeWithText("流光主题色").fetchSemanticsNode().boundsInRoot
            println("profile max=${range.maxValue()} last=$last")
            assertEquals(0f, range.maxValue(), 0.1f)
            scroll.performTouchInput { swipeDown() }
            assertEquals(0f, range.value(), 0.1f)
            assertEquals(last, ui.onNodeWithText("流光主题色").fetchSemanticsNode().boundsInRoot)
        }
    }
}
