package local.youyu.xiaozhang

import android.provider.Settings
import android.view.inspector.WindowInspector
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(application = P75ScreensApplication::class, sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P75SheetMotionTest : FileUiActions() {
    private val amount = hasText("金额（元）") and hasSetTextAction()

    private fun editThenDismiss(mode: String, instant: Boolean): Int {
        val positions = mutableSetOf<Int>()
        ui.mainClock.autoAdvance = false
        try {
            ui.onNodeWithContentDescription("新增一笔").performSemanticsAction(SemanticsActions.OnClick)
            repeat(48) {
                ui.mainClock.advanceTimeByFrame()
                ui.waitForIdle()
                ui.onAllNodes(amount).fetchSemanticsNodes().singleOrNull()?.let { positions += it.positionInWindow.y.toInt() }
            }
            if (instant) assertEquals("sheet opens at its final position", 1, positions.size)
            else assertTrue("normal sheet travels before settling", positions.size > 2)

            ui.mainClock.autoAdvance = true
            val input = ui.onNode(amount)
            input.performSemanticsAction(SemanticsActions.RequestFocus)
            input.assertIsFocused()
            input.performTextReplacement("5.19")
            ui.mainClock.autoAdvance = false
            val scrimLabel = RuntimeEnvironment.getApplication().getString(androidx.compose.ui.R.string.close_sheet)
            val settledY = input.fetchSemanticsNode().positionInWindow.y.toInt()
            ui.onNodeWithContentDescription(scrimLabel).performSemanticsAction(SemanticsActions.OnClick)
            val exitFrames = mutableListOf<Pair<Int?, Int>>()
            repeat(36) {
                ui.mainClock.advanceTimeByFrame()
                ui.waitForIdle()
                val field = ui.onAllNodes(amount).fetchSemanticsNodes().singleOrNull()
                val windows = ui.runOnIdle { WindowInspector.getGlobalWindowViews().count { it.isShown } }
                exitFrames += field?.positionInWindow?.y?.toInt() to windows
            }
            val firstAbsent = exitFrames.indexOfFirst { it.first == null } + 1
            val exitY = exitFrames.mapNotNull { it.first }.distinct()
            println("$mode entryPositions=${positions.size} settledY=$settledY exitPositions=$exitY firstAbsent=$firstAbsent visibleWindowCounts=${exitFrames.map { it.second }.distinct()}")
            assertTrue("dismiss removes the field", firstAbsent > 0)
            if (instant) {
                assertTrue("no sliding frames on dismissal: $exitY", exitY.all { it == settledY })
                assertTrue("modal releases after the dismiss and disposal frames: $firstAbsent", firstAbsent <= 3)
            }
            input.assertDoesNotExist()
        } finally {
            ui.mainClock.autoAdvance = true
        }
        ui.waitUntil(15000) { ui.onAllNodes(amount).fetchSemanticsNodes().isEmpty() }
        return positions.size
    }

    @Test fun systemScaleAndAppSwitchControlEntryFocusAndDismissal() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val resolver = app.contentResolver
        val scale = Settings.Global.ANIMATOR_DURATION_SCALE
        val original = Settings.Global.getFloat(resolver, scale, 1f)
        try {
            Settings.Global.putFloat(resolver, scale, 1f)
            ActivityScenario.launch(MainActivity::class.java).use {
                waitFor("净资产")
                val before = onDisk { app.ledger.view().entries.size }
                val normal = editThenDismiss("normal", instant = false)
                Settings.Global.putFloat(resolver, scale, 0f)
                ui.waitForIdle()
                val systemOff = editThenDismiss("systemOff", instant = true)
                Settings.Global.putFloat(resolver, scale, 1f)
                ui.waitForIdle()
                val restored = editThenDismiss("restored", instant = false)

                tab("我的")
                val toggle = hasText("减少动效") and isToggleable()
                ui.onNode(toggle).performScrollTo().performClick()
                ui.waitUntil(15000) { ui.onAllNodes(toggle and isOn()).fetchSemanticsNodes().size == 1 }
                tab("首页")
                waitFor("净资产")
                val appReduced = editThenDismiss("appReduced", instant = true)
                assertEquals(before, onDisk { app.ledger.view().entries.size })
                println("sheet positions: normal=$normal systemOff=$systemOff restored=$restored appReduced=$appReduced; cancelledEntries=0")
            }
        } finally {
            Settings.Global.putFloat(resolver, scale, original)
        }
    }
}
