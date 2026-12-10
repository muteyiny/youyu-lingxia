package local.youyu.xiaozhang

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.DraftExpenseChoices
import local.youyu.xiaozhang.ui.evalAbacusCents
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
            ui.waitUntil(20_000) { ui.waitForIdle(); model.data != null && !model.busy }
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
                val role = if (it == "更多") hasClickAction() else isSelectable()
                ui.onNode(hasText(it) and role).fetchSemanticsNode().boundsInRoot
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

    @Test fun unfinishedSumCannotPostAndTrailingDecimalUsesDisplayedAmount() {
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            lateinit var model: LedgerModel
            scene.onActivity { model = ViewModelProvider(it)[LedgerModel::class.java] }
            ui.waitUntil(20_000) { ui.waitForIdle(); model.data != null && !model.busy }
            scene.onActivity {
                model.run({
                    model.store.saveAccount(null, "日常卡", "储蓄卡", "1234", null)
                    model.store.saveAccount(null, "日常卡", "储蓄卡", "5678", null)
                })
            }
            ui.waitUntil(20_000) { ui.waitForIdle(); model.data!!.accounts.size == 2 && !model.busy }
            ui.onNodeWithContentDescription("新增一笔").performClick()
            ui.onNodeWithText("账户待确认").performClick()
            ui.onNodeWithText("日常卡 · 尾号 5678").performClick()
            ui.onNodeWithText("日常卡 · 尾号 5678").assertIsDisplayed()
            fun press(key: String) = ui.onNodeWithContentDescription(key).performClick()
            press("1"); press("2"); press("+"); press("入账")
            ui.onNodeWithText("操作未完成").assertExists()
            assertTrue(onDisk { model.store.view().entries.isEmpty() })
            ui.onNodeWithText("知道了").performClick()
            press("退格"); press(".")
            ui.onNodeWithText("¥12.00").assertExists()
            press("入账")
            ui.waitUntil(20_000) { ui.waitForIdle(); model.data?.entries?.size == 1 && !model.busy }
            val view = onDisk { model.store.view() }
            assertEquals(1200L, view.entries.single().cents)
            assertEquals("5678", view.account(view.entries.single().accountId)?.tail)
        }
    }

    @Test fun amountExpressionsUseCentPrecisionAndEnforcePostingLimits() {
        assertEquals(30L, evalAbacusCents("0.10+0.20"))
        assertEquals(1250L, evalAbacusCents("12.+0.50"))
        assertEquals(200L, evalAbacusCents("1-2+3"))
        assertEquals(MAX_CENTS, evalAbacusCents("999999999.99"))
        for (input in listOf("12+", "1++2", "1.234", "0", "1-1", "1-2", "999999999.99+0.01")) {
            assertNull(input, evalAbacusCents(input))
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
