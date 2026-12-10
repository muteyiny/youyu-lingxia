package local.youyu.xiaozhang

import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class LedgerCoreAuditTest {
    private val date = LocalDate.of(2026, 12, 7)
    private fun database(block: Ledger.() -> Unit) = onDisk {
        val db = Ledger.open(RuntimeEnvironment.getApplication(), "core-audit.db")
        try {
            val ledger = Ledger(db) { 1000L }
            ledger.initialize()
            ledger.block()
        } finally { db.close() }
    }
    private fun Ledger.expenseCategory(book: String = DAILY) =
        dao.categories().first { it.bookId == book && it.direction == "EXPENSE" }.id

    private fun statement(principal: String = "20.00", fee: String = "1.00", day: String = "2026-12-07"): StatementFile {
        val header = "交易时间,交易类型,交易对方,收/支,金额(元),支付方式,当前状态,交易单号,手续费(元)"
        return StatementReader.read(("$header\n$day 12:00:00,信用卡还款,银行,支出,$principal,现金,还款成功,A44-TEST,$fee").toByteArray())
    }

    @Test fun restoredRefundCannotSpendCapacityTakenByAnotherRefund() = database {
        val account = saveAccount(null, "现金", "现金", "", 50000)
        val expense = Draft(DAILY, Direction.EXPENSE, expenseCategory(), account, 10000, 1500, date)
        save("purchase", 0, expense)
        val refund = expense.copy(direction = Direction.REFUND, original = "purchase", cents = 7000)
        save("first", 0, refund)
        recycle("first", 1, false)
        save("second", 0, refund.copy(cents = 6000))
        assertThrows(IllegalArgumentException::class.java) { recycle("first", 2, true) }
        assertEquals(2, dao.latest("first").version)
        assertEquals(listOf("second"), view().refundsFor("purchase").map { it.ticketId })
        assertEquals(46000L, view().balances[account])
        recycle("second", 1, false)
        recycle("first", 2, true)
        assertEquals(47000L, view().balances[account])
    }

    @Test fun undoOfRefundEditCannotIncreaseTotalBeyondThePurchase() = database {
        val a = saveAccount(null, "现金", "现金", "", 50000)
        val buy = Draft(DAILY, Direction.EXPENSE, expenseCategory(), a, 10000, 1500, date)
        save("purchase", 0, buy)
        val refund = buy.copy(direction = Direction.REFUND, original = "purchase", cents = 8000)
        save("first", 0, refund)
        save("first", 1, refund.copy(cents = 2000))
        save("second", 0, refund.copy(cents = 7000))
        assertThrows(IllegalArgumentException::class.java) { undo("first", 2) }
        assertEquals(2, dao.latest("first").version)
        assertEquals(9000L, periodTotals(view().entries).refunded)
        assertEquals(49000L, view().balances[a])
    }

    @Test fun deletingBothSidesOfAnInstallmentIsIndependentOfSelectionOrder() = database {
        val cash = saveAccount(null, "现金", "现金", "", 20000)
        val credit = saveAccount(null, "信用卡", "信用卡", "", 0)
        val buy = Draft(DAILY, Direction.EXPENSE, expenseCategory(), credit, 10000, 1500, date)
        save("purchase", 0, buy, schedule = scheduleTerms(10000, 2, 200, YearMonth.from(date), defaultBilling(credit)))
        save("payment", 0, Draft(DAILY, Direction.REPAYMENT, expenseCategory(), cash, 5000, 1600, date,
            otherAccount = credit, fee = 100), shares = listOf(share(TermId("purchase", 1), 5000, 100)))
        assertThrows(IllegalArgumentException::class.java) { recycleBills(listOf(dao.latest("purchase"))) }
        assertEquals(1, dao.latest("purchase").version)
        recycleBills(listOf(dao.latest("purchase"), dao.latest("payment")))
        val after = view()
        assertEquals(0L, periodTotals(after.entries).net)
        assertEquals(20000L, after.balances[cash])
        assertEquals(0L, after.balances[credit])
        assertTrue(after.dues().isEmpty())
        recycleBills(listOf(dao.latest("payment"), dao.latest("purchase")), restore = true)
        val restored = view()
        assertEquals(14900L, restored.balances[cash])
        assertEquals(5000L, restored.balances[credit])
        assertEquals(10100L, periodTotals(restored.entries).net)
    }

    @Test fun aFeeOnlyStatementPostsOnlyTheFee() = database {
        val f = statement("0.00", "2.50")
        assertTrue(f.issues.toString(), f.issues.isEmpty())
        val cash = saveAccount(null, "现金", "现金", "", 20000)
        val credit = saveAccount(null, "信用卡", "信用卡", "", 8000)
        val choices = mapOf(f.entries.single().line to ImportChoice(cash, credit))
        confirmImport("fees", f, choices, view().previewImport(f, DAILY, choices))
        val state = view()
        assertEquals(19750L, state.balances[cash])
        assertEquals(8000L, state.balances[credit])
        assertEquals(250L, periodTotals(state.entries).net)
        assertTrue(statement("0", "0").entries.isEmpty())
    }

    @Test fun matchingANumberChecksFeeAndBusinessDateAcrossFiles() = database {
        val first = statement()
        val choices = emptyMap<Int, ImportChoice>()
        confirmImport("first", first, choices, view().previewImport(first, DAILY, choices))
        for (changed in listOf(statement(fee = "3.00"), statement(day = "2027-01-01"))) {
            val preview = view().previewImport(changed, DAILY, choices)
            assertEquals(ImportDisposition.REVIEW, preview.rows.single().action)
            val detail = preview.rows.single().observationNote
            if (changed.entries.single().fee == 300L) {
                assertTrue(detail.contains("已有 ¥1.00，文件 ¥3.00"))
            } else {
                assertTrue(detail.contains("已有 2026-12-07，文件 2027-01-01"))
            }
            assertThrows(IllegalArgumentException::class.java) { confirmImport("conflict", changed, choices, preview) }
            val accepted = mapOf(changed.entries.single().line to ImportChoice(acceptDifference = true))
            val resolved = view().previewImport(changed, DAILY, accepted)
            assertEquals(ImportDisposition.MATCH, resolved.rows.single().action)
            confirmImport("accepted-" + changed.hash.take(5), changed, accepted, resolved)
        }
        assertEquals(1, view().entries.size)
        assertEquals(100L, periodTotals(view().entries).net)
        assertEquals(1, view().entries.single().version)
    }

    @Test fun acceptingOneFeeDifferenceCannotConfirmAChangedPreview() = database {
        val initial = statement()
        val line = initial.entries.single().line
        confirmImport("first", initial, emptyMap(), view().previewImport(initial, DAILY, emptyMap()))
        val changed = statement(fee = "3.00")
        val accepted = mapOf(line to ImportChoice(acceptDifference = true))
        val snapshot = view().previewImport(changed, DAILY, accepted)
        val row = view().entries.single()
        save(row.ticketId, row.version, Draft(DAILY, Direction.REPAYMENT, row.categoryId, null,
            row.cents, row.occurredAt, LocalDate.parse(row.day), fee = 200))
        assertThrows(IllegalArgumentException::class.java) { confirmImport("later", changed, accepted, snapshot) }
        assertEquals(1, dao.batches().size)
        assertEquals(200L, periodTotals(view().entries).net)
    }

    @Test fun missingSelectedAccountsAreNotSilentlyTreatedAsUnassigned() = database {
        val f = statement()
        val choices = mapOf(f.entries.single().line to ImportChoice("former-asset", "former-credit"))
        val plan = view().previewImport(f, DAILY, choices)
        assertEquals(ImportDisposition.INVALID, plan.rows.single().action)
        assertThrows(IllegalArgumentException::class.java) { confirmImport("missing", f, choices, plan) }
        assertTrue(view().entries.isEmpty())
        assertEquals(ImportDisposition.NEW, view().previewImport(f, DAILY, emptyMap()).rows.single().action)
    }

    @Test fun aBookingCannotStoreADayOutsideTheRestorableRange() = database {
        val expense = Draft(DAILY, Direction.EXPENSE, expenseCategory(), null, 100, 2000, date)
        for (day in listOf(LocalDate.of(1899, 12, 31), LocalDate.of(10000, 1, 1))) {
            assertThrows(IllegalArgumentException::class.java) { save("invalid", 0, expense.copy(day = day)) }
            assertNull(dao.latest("invalid"))
        }
        save("valid", 0, expense.copy(day = LocalDate.of(1900, 1, 1)))
        assertEquals("1900-01-01", dao.latest("valid").day)
    }

    @Test fun restoringARefundAndItsPurchaseTogetherIsAtomic() = database {
        val cash = saveAccount(null, "现金", "现金", "", 50000)
        val buy = Draft(DAILY, Direction.EXPENSE, expenseCategory(), cash, 10000, 2000, date)
        save("purchase", 0, buy)
        save("refund", 0, buy.copy(direction = Direction.REFUND, original = "purchase", cents = 6000))
        recycleBills(listOf(dao.latest("purchase"), dao.latest("refund")))
        val stale = dao.latest("refund").apply { version-- }
        assertThrows(IllegalArgumentException::class.java) { recycleBills(listOf(stale, dao.latest("purchase")), restore = true) }
        assertNotNull(dao.latest("purchase").deletedAt)
        assertEquals(50000L, view().balances[cash])
        recycleBills(listOf(dao.latest("refund"), dao.latest("purchase")), restore = true)
        assertEquals(46000L, view().balances[cash])
        assertEquals(6000L, periodTotals(view().entries).refunded)
    }

    @Test fun anExistingConflictCanBeReducedWithoutDroppingRealRefunds() = database {
        val cash = saveAccount(null, "现金", "现金", "", 50000)
        val buy = Draft(DAILY, Direction.EXPENSE, expenseCategory(), cash, 10000, 2000, date)
        save("purchase", 0, buy)
        val refund = buy.copy(direction = Direction.REFUND, original = "purchase", cents = 6000)
        save("a", 0, refund)
        save("b", 0, refund.copy(cents = 4000))
        save("purchase", 1, buy.copy(cents = 8000))
        save("a", 1, refund.copy(cents = 5500))
        assertEquals(9500L, periodTotals(view().entries).refunded)
        assertTrue(view().refundStatus(dao.latest("a")).contains("15.00"))
        assertThrows(IllegalArgumentException::class.java) { undo("a", 2) }
        save("a", 2, refund.copy(cents = 4000))
        assertEquals(50000L, view().balances[cash])
        assertEquals("已关联原支出", view().refundStatus(dao.latest("a")))
    }

    @Test fun mixedBooksAndMonthsReconcileToIndependentlyCalculatedBalancesAndBudgets() = database {
        val cash = saveAccount(null, "现金", "现金", "", 100000)
        val bank = saveAccount(null, "储蓄", "储蓄卡", "", 50000)
        val card = saveAccount(null, "信用", "信用卡", "", 5000)
        val unknown = saveAccount(null, "余额待完善", "现金", "", null)
        val nov = LocalDate.of(2026, 11, 30)
        val dec = nov.plusDays(1)
        val at = nov.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val nextAt = dec.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val income = dao.categories().first { it.bookId == DAILY && it.direction == "INCOME" }.id
        val daily = expenseCategory()
        val travel = expenseCategory(TRAVEL)
        save("salary", 0, Draft(DAILY, Direction.INCOME, income, bank, 30000, at, nov))
        save("trip", 0, Draft(TRAVEL, Direction.EXPENSE, travel, card, 18000, at, nov))
        save("move", 0, Draft(DAILY, Direction.TRANSFER, null, cash, 10000, at, nov, otherAccount = bank))
        save("return", 0, Draft(TRAVEL, Direction.REFUND, travel, bank, 6000, nextAt, dec, original = "trip"))
        save("pay", 0, Draft(DAILY, Direction.REPAYMENT, daily, cash, 12000, nextAt, dec, otherAccount = card, fee = 600))
        save("no-account", 0, Draft(DAILY, Direction.EXPENSE, daily, null, 1200, nextAt, dec))
        save("unknown-balance", 0, Draft(DAILY, Direction.EXPENSE, daily, unknown, 500, nextAt, dec))
        val state = view()
        assertEquals(77400L, state.balances[cash])
        assertEquals(96000L, state.balances[bank])
        assertEquals(11000L, state.balances[card])
        assertNull(state.balances[unknown])
        assertEquals(162400L, state.funds().net)
        fun totals(book: String, day: LocalDate) = periodTotals(state.entries.filter { it.bookId == book && it.day == day.toString() })
        assertEquals(30000L, totals(DAILY, nov).income)
        assertEquals(0L, totals(DAILY, nov).net)
        assertEquals(18000L, totals(TRAVEL, nov).net)
        assertEquals(-6000L, totals(TRAVEL, dec).net)
        assertEquals(2300L, totals(DAILY, dec).net)
        val month = BudgetPeriod("monthly", DAILY, BudgetCycle.MONTH, dec, dec.withDayOfMonth(31), 10000, emptyMap())
        val trip = BudgetPeriod("trip", TRAVEL, BudgetCycle.DATES, nov, dec, 20000, emptyMap())
        assertEquals(7700L, state.budgetAmounts(month, dec).remaining)
        assertEquals(8000L, state.budgetAmounts(trip, dec).remaining)
    }

    @Test fun interleavedEditsAndRecyclingMatchAnIndependentRunningLedgerAfterEveryWrite() = database {
        data class Expected(val cents: Long, val kind: Int, val book: String, val active: Boolean, val version: Int)
        val cash = saveAccount(null, "现金", "现金", "", 100000)
        val credit = saveAccount(null, "信用", "信用卡", "", 8000)
        val expected = mutableMapOf<String, Expected>()
        val random = java.util.Random(44L)
        repeat(80) { step ->
            val id = "entry-" + random.nextInt(7)
            val old = expected[id]
            if (old != null && (!old.active || random.nextInt(4) == 0)) {
                recycle(id, old.version, restore = !old.active)
                expected[id] = old.copy(active = !old.active, version = old.version + 1)
            } else {
                // 0 = cash income, 1 = cash expense, 2 = credit purchase.
                val kind = random.nextInt(3)
                val amount = 1L + random.nextInt(10000)
                val book = if (random.nextBoolean()) DAILY else TRAVEL
                val direction = if (kind == 0) Direction.INCOME else Direction.EXPENSE
                val category = dao.categories().first { it.bookId == book && it.direction == direction.name }
                val version = old?.version ?: 0
                val draft = Draft(book, direction, category.id, if (kind == 2) credit else cash,
                    amount, 2000L + step, date)
                save(id, version, draft)
                if (old != null) assertThrows(IllegalArgumentException::class.java) { save(id, version, draft) }
                expected[id] = Expected(amount, kind, book, true, version + 1)
            }
            val state = view()
            val live = expected.values.filter { it.active }
            val label = "step $step"
            val cashIn = live.filter { it.kind == 0 }.sumOf { it.cents }
            val cashOut = live.filter { it.kind == 1 }.sumOf { it.cents }
            assertEquals(label, 100000L + cashIn - cashOut, state.balances[cash])
            assertEquals(label, 8000L + live.filter { it.kind == 2 }.sumOf { it.cents }, state.balances[credit])
            assertEquals(label, live.size, dao.impacts().size)
            for (book in listOf(DAILY, TRAVEL)) {
                val totals = periodTotals(state.entries.filter { it.bookId == book })
                val inBook = live.filter { it.book == book }
                assertEquals(label, inBook.filter { it.kind == 0 }.sumOf { it.cents }, totals.income)
                assertEquals(label, inBook.filter { it.kind != 0 }.sumOf { it.cents }, totals.net)
            }
        }
    }

    @Test fun racingEditsFromTwoConnectionsCommitExactlyOneRevisionAndOneImpact() = database {
        val account = saveAccount(null, "现金", "现金", "", 10000)
        val buy = Draft(DAILY, Direction.EXPENSE, expenseCategory(), account, 1000, 2000, date)
        save("race", 0, buy)
        val second = Ledger.open(RuntimeEnvironment.getApplication(), "core-audit.db")
        try {
            val other = Ledger(second) { 1000L }
            other.initialize()
            val start = CountDownLatch(1)
            val workers = Executors.newFixedThreadPool(2)
            try {
                val futures = listOf(this to 2000L, other to 3000L).map { (store, cents) ->
                    workers.submit(Callable {
                        start.await()
                        try { store.save("race", 1, buy.copy(cents = cents)); true }
                        catch (stale: IllegalArgumentException) {
                            assertTrue(stale.message.orEmpty().contains("账单已变更"))
                            false
                        }
                    })
                }
                start.countDown()
                assertEquals(1, futures.count { it.get() })
            } finally { workers.shutdownNow() }
            val latest = dao.latest("race")
            assertEquals(2, latest.version)
            assertEquals(10000L - latest.cents, other.view().balances[account])
            assertEquals(1, dao.impacts().size)
            assertEquals(latest.cents, periodTotals(view().entries).net)
        } finally { second.close() }
    }
}
