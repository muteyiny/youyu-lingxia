package local.youyu.xiaozhang

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.TimeZone
import javax.crypto.KeyGenerator
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class P311CalibrationTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val day = LocalDate.of(2026, 11, 20)
    private fun noon(day: LocalDate) = day.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun asOfDateReplaysOnlyLaterImpactsAndKeepsOriginalSnapshotAfterLateImports(): Unit = onDisk {
        val creation = day.minusDays(4)
        var now = noon(creation)
        val db = Ledger.open(app, "balance-history.db")
        val store = Ledger(db) { now }
        var id = ""
        try {
            store.initialize()
            id = store.saveAccount(null, "虚构资金", "现金", "", 10_000)
            val cat = store.dao.categories().first { it.bookId == DAILY && it.direction == Direction.EXPENSE.name }
            fun draft(at: Long, cents: Long) = Draft(DAILY, Direction.EXPENSE, cat.id, id, cents, at)
            val yesterday = day.minusDays(1)
            val cutoff = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
            now = noon(day)
            store.save("early", 0, draft(noon(yesterday), 1500))
            store.save("cutoff", 0, draft(cutoff, 400))
            store.save("later", 0, draft(cutoff + 1, 600))
            val budget = BudgetPeriod("fictional", DAILY, BudgetCycle.MONTH, day.withDayOfMonth(1),
                day.withDayOfMonth(day.lengthOfMonth()), 20_000, emptyMap())
            fun amounts() = budget.calculate(day, store.view().entries.asSequence().mapNotNull { it.netSpend() })
            val totals = periodTotals(store.view().entries)
            val spendingBefore = amounts()
            store.calibrateBalance("prior", id, yesterday, 12_000)
            val checked = store.view()
            val original = checked.balanceChecks.single()
            assertEquals(8100, original.beforeCents)
            assertEquals(cutoff, original.effectiveAt)
            assertEquals(11_400L, checked.balances.getValue(id))
            assertEquals(totals, periodTotals(checked.entries))
            assertEquals(spendingBefore, amounts())
            assertTrue(checked.impactLabel(draft(cutoff, 90)).contains("当前余额不变"))
            assertTrue(checked.impactLabel(draft(cutoff + 1, 90)).contains("−¥0.90"))
            store.save("late-import", 0, draft(cutoff - 20, 300))
            assertEquals(11_400L, store.view().balances.getValue(id))
            assertEquals(8100, store.dao.balanceChecks().single().beforeCents)
            store.calibrateBalance("prior", id, yesterday, 12_000)
            assertEquals(1, store.dao.balanceChecks().size)
            assertThrows(IllegalArgumentException::class.java) { store.calibrateBalance("prior", id, yesterday, 11_000) }
            assertThrows(IllegalArgumentException::class.java) { store.calibrateBalance("future", id, day.plusDays(1), 100) }
            assertThrows(IllegalArgumentException::class.java) { store.calibrateBalance("too-early", id, creation.minusDays(1), 100) }

            store.calibrateBalance("now", id, day, -250)
            store.save("after-now", 0, draft(now + 1, 100))
            now += 2
            store.calibrateBalance("backfill", id, yesterday, 16_000)
            val final = store.view()
            assertEquals(-350L, final.balances.getValue(id))
            assertEquals(12_000, final.balanceChecks.single { it.id == "backfill" }.beforeCents)
            assertEquals(11_400, final.balanceChecks.last().beforeCents)
            assertEquals(2900, periodTotals(final.entries).net)
        } finally { db.close() }
        val reopened = Ledger(Ledger.open(app, "balance-history.db")) { now }
        try {
            assertEquals(-350L, reopened.view().balances.getValue(id))
            assertEquals(3, reopened.dao.balanceChecks().size)
        } finally { reopened.db.close() }
    }

    @Test fun creditOverpaymentAndHistoryTravelWithEncryptedLedgerOnly(): Unit = onDisk {
        val now = noon(day)
        val source = Ledger(Ledger.open(app, "balance-export.db")) { now }
        val target = Ledger(Ledger.open(app, "balance-target.db")) { now }
        val password = UUID.randomUUID().toString().toCharArray()
        try {
            source.initialize(); target.initialize()
            val credit = source.saveAccount(null, "虚构信用", "信用卡", "", 3200)
            val unknown = source.saveAccount(null, "虚构未知", "现金", "", null)
            assertThrows(IllegalArgumentException::class.java) { source.calibrateBalance("unknown", unknown, day, 10) }
            source.calibrateBalance("credit-check", credit, day, -600)
            val selection = setOf(BackupModule.LEDGER)
            val outer = LedgerBackup.encrypt(LedgerBackup.export(source, selection), password)
            val doc = LedgerBackup.decrypt(outer, password)
            val trial = LedgerBackup.trial(app, LedgerBackup.open(doc), selection, target=target)
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val checkpoint = RecoveryCopy(app,target) { key }
            assertTrue(LedgerBackup.confirmedRestore(target, trial, checkpoint))
            val view = target.view()
            assertEquals(FundsSummary(600, 0, 600), view.funds())
            assertEquals("欠款 ¥0.00 · 溢缴款 ¥6.00", view.creditCaption(requireNotNull(view.account(credit))))
            assertEquals(3200, view.balanceChecks.single().beforeCents)
            assertEquals(-600, view.balanceChecks.single().actualCents)
            assertTrue(view.entries.isEmpty())
        } finally { password.fill('\u0000'); source.db.close(); target.db.close() }
    }

    @Test fun officialAccountScreenCancelsThenRecordsActualBalanceAndDisplaysHistory() {
        val id = onDisk {
            app.ledger.initialize()
            app.ledger.saveAccount(null, "校准用现金", "现金", "", 3000)
        }
        fun click(text: String) {
            val matcher = hasText(text) and isEnabled() and hasClickAction()
            ui.waitUntil(text,30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().size == 1 }
            ui.onNode(matcher).performScrollTo().performClick()
        }
        fun amount(value: String) = ui.onNode(hasText("核对金额（元）") and hasSetTextAction())
            .performScrollTo().performTextReplacement(value)
        ActivityScenario.launch(MainActivity::class.java).use {
            val deck = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
            ui.waitUntil(20_000) { ui.onAllNodes(deck).fetchSemanticsNodes().size == 1 }
            ui.onNode(deck).performSemanticsAction(SemanticsActions.Expand)
            click("校准用现金")
            click("校准余额")
            amount("95.00"); click("取消校准")
            assertEquals(0, onDisk { app.ledger.dao.balanceChecks().size })
            click("校准余额"); amount("45.60"); click("确认校准")
            ui.waitUntil(30_000) { ui.onAllNodesWithText("校准前").fetchSemanticsNodes().size == 1 }
            ui.onNodeWithText("核对后").assertExists()
            assertEquals(4560L, onDisk { app.ledger.view().balances.getValue(id) })
            assertEquals(3000L, onDisk { app.ledger.dao.balanceChecks().single().beforeCents })
            assertEquals(0, onDisk { app.ledger.view().entries.size })
        }
    }

    @Test fun changingZonesPreservesTheChosenBusinessDayAndConfirmationIdentity(): Unit = onDisk {
        val previous = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        var now = noon(day.minusDays(3))
        val store = Ledger(Ledger.open(app, "balance-timezone.db")) { now }
        try {
            store.initialize()
            val wallet = store.saveAccount(null, "跨区账户", "现金", "", 2000)
            now = noon(day)
            val yesterday = day.minusDays(1)
            store.calibrateBalance("zone-check", wallet, yesterday, 3500)
            val at = store.dao.balanceChecks().single().effectiveAt
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
            assertEquals(day, businessDay(at))
            store.calibrateBalance("zone-check", wallet, yesterday, 3500)
            val row = store.view().balanceChecks.single()
            assertEquals(yesterday.toString(), row.day)
            assertEquals(at, row.effectiveAt)
            assertEquals(3500L, store.view().balances.getValue(wallet))
        } finally { store.db.close(); TimeZone.setDefault(previous) }
    }
}
