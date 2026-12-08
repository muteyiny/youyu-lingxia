package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.DraftExpenseChoices
import local.youyu.xiaozhang.ui.LedgerModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuickExpenseDraftTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun fabShowsFourShortcutsAndPostsMoreCategoryOnlyOnSave() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            lateinit var model: LedgerModel
            scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
            ui.waitUntil(20_000) { model.data != null && !model.busy }
            fun open() {
                ui.onNodeWithContentDescription("新增一笔").performClick()
                ui.waitUntil(20_000) { ui.onAllNodesWithText("娱乐").fetchSemanticsNodes().size == 1 }
            }
            fun choose(text: String) {
                val role = if (text == "更多") hasClickAction() else isSelectable()
                ui.onNode(hasText(text) and role).performScrollTo().performClick()
            }
            fun medicalIds() = onDisk { model.store.dao.expenseCategoriesNamed(DAILY,"医疗").map { it.id } }
            fun awaitEntry(cents: Long) {
                try {
                    ui.waitUntil(20_000) {
                        ui.waitForIdle()
                        model.data?.entries?.any { it.cents == cents } == true && !model.busy
                    }
                } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
                    val snapshot = onDisk { model.store.view() }
                    throw AssertionError("记账后金额 ${snapshot.entries.map { it.cents }}，错误 ${model.error}，工作中 ${model.busy}\n" +
                        ui.onAllNodes(isRoot()).printToString(maxDepth=12),failure)
                }
            }
            fun pickMedical() {
                choose("更多")
                choose("医疗")
                ui.onNodeWithText("已选 · 医疗").assertExists()
            }
            open()
            val row = listOf("餐饮","交通","购物","娱乐","更多").map {
                ui.onNode(hasText(it) and hasClickAction()).fetchSemanticsNode().boundsInRoot
            }
            assertTrue(row.zipWithNext().all { (l,r) -> l.right <= r.left && l.top == r.top })
            ui.onNodeWithText("其他").assertDoesNotExist()
            writeStatsImage(scene,"quick-row",dialog=true)
            choose("更多")
            ui.onNodeWithText("其他").assertExists()
            ui.onNodeWithText("红包").assertExists()
            writeStatsImage(scene,"more-expenses",dialog=true)
            choose("医疗")
            assertTrue(medicalIds().isEmpty())
            ui.onNodeWithContentDescription("关闭").performClick()
            ui.waitUntil(20_000) { ui.onAllNodesWithContentDescription("入账").fetchSemanticsNodes().isEmpty() }
            assertTrue(medicalIds().isEmpty())
            open()
            pickMedical()
            ui.onNodeWithContentDescription("2").performClick()
            ui.onNodeWithText("¥2.00").assertExists()
            ui.onNodeWithContentDescription("入账").performClick()
            awaitEntry(200L)
            val id = medicalIds().single()
            assertEquals(id,model.data!!.entries.single { it.cents == 200L }.categoryId)
            open()
            pickMedical()
            ui.onNodeWithContentDescription("3").performClick()
            ui.onNodeWithText("¥3.00").assertExists()
            ui.onNodeWithContentDescription("入账").performClick()
            awaitEntry(300L)
            assertEquals(listOf(id),medicalIds())
            assertEquals(id,model.data!!.entries.single { it.cents == 300L }.categoryId)
        }
    }

    @Test fun presetsRespectArchiveCustomArtworkAndLedgerTransaction() = onDisk {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val ledger = Ledger(Ledger.open(app,"quick-expense-scope.db"))
        try {
            ledger.initialize()
            val archived = ledger.createCategory(DAILY,Direction.EXPENSE,"娱乐")
            ledger.archiveCategory(archived)
            val custom = ledger.createCategory(DAILY,Direction.EXPENSE,"年礼",ExpenseIcon.RedPacket)
            val choices = DraftExpenseChoices(ledger.dao.categories(),DAILY,null)
            assertTrue(choices.all.none { it.name == "娱乐" })
            assertEquals(ExpenseIcon.RedPacket,choices.more.single { it.row?.id == custom }.icon)
            assertTrue(DraftExpenseChoices(ledger.dao.categories(),DAILY,archived).more.any { it.row?.id == archived })
            assertThrows(IllegalArgumentException::class.java) { ledger.resolveExpensePreset(DAILY,ExpenseIcon.Entertainment) }
            assertEquals(TRAVEL,ledger.dao.category(ledger.resolveExpensePreset(TRAVEL,ExpenseIcon.Entertainment)).bookId)
            assertThrows(IllegalArgumentException::class.java) {
                ledger.atomic {
                    val id = ledger.resolveExpensePreset(DAILY,ExpenseIcon.Medical)
                    ledger.save("bad-amount",0,Draft(DAILY,Direction.EXPENSE,id,null,0,System.currentTimeMillis()))
                }
            }
            assertTrue(ledger.dao.expenseCategoriesNamed(DAILY,"医疗").isEmpty())
            assertNull(ledger.dao.ticket("bad-amount"))
        } finally { ledger.db.close() }
    }
}
