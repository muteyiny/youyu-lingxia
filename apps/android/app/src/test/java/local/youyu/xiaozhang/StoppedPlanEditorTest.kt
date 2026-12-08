package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.time.Instant
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=PlanReminderApp::class,qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StoppedPlanEditorTest : FileUiActions() {
    @Test fun warmManagementStopKeepsOnlyOriginalDateEditing() {
        val app = RuntimeEnvironment.getApplication() as PlanReminderApp
        onDisk { app.plans.add(LocalDate.now(app.clock), "停用前阅读", true) }
        fun tap(label: String) { waitFor(label); ui.onNodeWithText(label).performScrollTo().performClick() }
        val original = hasAnyAncestor(hasTestTag("plan-item-1"))
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            waitFor("你好，"); tab("计划"); waitFor("停用前阅读")
            ui.onNode(original and hasText("修改每日规则")).performScrollTo().performClick()
            waitFor("只更新今天和以后的待办"); tap("返回")
            tap("管理每日计划"); waitFor("停止每日计划")
            scene.moveToState(Lifecycle.State.CREATED)
            app.instant = Instant.parse("2026-11-20T04:00:00Z")
            scene.moveToState(Lifecycle.State.RESUMED)
            val stop=hasText("停止每日计划") and hasClickAction() and isEnabled()
            ui.waitUntil(14000){ ui.onAllNodes(stop).fetchSemanticsNodes().size==1 }
            ui.onNode(stop).performScrollTo().performTouchInput { click() }
            waitFor("没有进行中的每日计划"); tap("关闭")
            waitFor("11 月 20 日 · 当日计划"); waitFor("每日规则已停用")
            ui.onNode(original and hasText("每日规则已停用")).assertExists()
            ui.onAllNodes(original and hasText("修改每日规则")).assertCountEquals(0)
            val folder = File("build/reports/p6-privacy-implementation").apply { mkdirs() }
            File(folder,"stopped-card.txt").writeText(ui.onNodeWithTag("plan-item-1").printToString(maxDepth=30))
            ui.onNode(original and hasText("仅这一次")).performScrollTo().performClick()
            waitFor("计划日期 · 2026-11-16")
            input("计划标题","仅修改16日"); tap("保存计划")
            waitFor("11 月 20 日 · 当日计划")
            waitFor("仅修改16日")
            ui.onNode(original and hasText("仅修改16日"), useUnmergedTree = true).assertExists()
            scene.recreate()
            waitFor("11 月 20 日 · 当日计划"); waitFor("仅修改16日")
            ui.onNodeWithContentDescription("2026-11-17").performScrollTo().performClick()
            waitFor("11 月 17 日 · 当日计划")
            val nextDayId=onDisk { app.ledger.db.plans().onDay(LocalDate.of(2026,11,17).toEpochDay()).single().id }
            val nextDay=hasAnyAncestor(hasTestTag("plan-item-"+nextDayId))
            ui.waitUntil(14000){ui.onAllNodes(nextDay and hasText("停用前阅读")).fetchSemanticsNodes().size==1}
            ui.onNode(nextDay and hasText("每日规则已停用")).assertExists()
        }
        onDisk {
            val db = app.ledger.db
            val file = File(requireNotNull(db.openHelper.writableDatabase.path))
            db.close()
            val reopened=local.youyu.xiaozhang.store.Ledger.open(app)
            try {
                val plans=reopened.plans()
                assertEquals("仅修改16日", plans.onDay(LocalDate.of(2026,11,16).toEpochDay()).single().title)
                assertEquals("停用前阅读", plans.onDay(LocalDate.of(2026,11,17).toEpochDay()).single().title)
                assertEquals(0, plans.activeRules().size)
            } finally { reopened.close() }
            file.copyTo(File("build/reports/p6-privacy-implementation/stopped-card.db"), overwrite = true)
        }
    }
}
