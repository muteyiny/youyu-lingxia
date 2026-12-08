package local.youyu.xiaozhang

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ObservationCurrencyReplayTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private fun parsed(body: String) = requireNotNull(PaymentParser.parse(PaymentSource.ALIPAY, "支付宝", body))
    private fun message(row: LedgerDb.Observation, body: String) =
        NoticeDelivery(PaymentSource.ALIPAY, "com.eg.android.AlipayGphone", row.slot, row.lastPost, row.eventTime, parsed(body))

    private fun fixture(name: String, source: String): File {
        val file = app.getDatabasePath(name + ".db")
        file.parentFile!!.mkdirs()
        File("../../../tests/fixtures/qa-unit/android-p5-observations/" + source).copyTo(file)
        return file
    }

    private fun <T> opened(file: File, block: (Ledger) -> T): T {
        val task = FutureTask(Callable {
            val ledger = Ledger(Ledger.open(app, file.name))
            try { block(ledger) } finally { ledger.db.close() }
        })
        Thread(task).start()
        return task.get()
    }

    private fun save(file: File) {
        val folder = File("build/reports/p5-repair-r05").apply { mkdirs() }
        file.copyTo(File(folder, file.name), overwrite = true)
    }

    @Test fun wrappedAmountKeepsItsRoleAndCurrency() {
        for ((event, label) in listOf("支付成功" to "支付金额", "退款到账" to "退款到账金额",
                "还款成功" to "还款金额", "消费成功" to "交易金额")) {
            for (value in listOf("28.00\r\n美元", "USD\n28.00", "\n28.00\n\nUSD")) {
                val p = parsed("$event；$label：$value，商家：虚构书店")
                assertNull(p.cents)
                assertEquals(AmountIssue.NON_CNY, p.amountIssue)
                assertEquals("虚构书店", p.merchant)
            }
        }
        assertEquals(AmountIssue.CURRENCY_CONFLICT, parsed("支付成功 ￥28\nUSD").amountIssue)
        assertEquals(2800L, parsed("支付成功；金额：28.00\n人民币\n商户：虚构商家").cents)
        assertEquals(3000L, parsed("退款到账；退款金额：30\n付款金额：28\nUSD").cents)
    }

    @Test fun loneHistoricalReadingExposesBothInputsInEitherOrder() {
        val key = "；交易号：TEST-CURRENCY-3100"
        val old = "支付成功；支付金额：28.00；币种：人民币" + key
        val foreign = "支付成功；支付金额：28.00；Currency: USD" + key
        for ((name, sequence) in listOf("single-new" to listOf(foreign, old), "single-old" to listOf(old, foreign))) {
            val file = fixture(name, "review-r03/labels.db")
            val row = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "3100" } }
            for (body in sequence + sequence) assertEquals(row.id, opened(file) { it.observeNotice(message(row, body)) })
            val visible = opened(file) { it.recentObservations(20, row.lastPost).single { o -> o.id == row.id } }
            assertEquals(2800L, visible.cents)
            assertEquals("NON_CNY", visible.replayCurrencyIssue)
            save(file)
        }
    }

    @Test fun replayRepairsAlreadyMisboundVersion15FileInEitherOrder() {
        val original = "支付成功 ￥28；付款方式：虚构银行 尾号 1234；交易号：TEST-PAY-4002"
        val foreign = "支付成功；支付金额：28.00；Currency: USD；付款方式：虚构银行 尾号 1234；交易号：TEST-PAY-4002"
        for ((name, sequence) in listOf("v15-new" to listOf(foreign, original), "v15-old" to listOf(original, foreign))) {
            val file = fixture(name, "review-r05/boundaries/new-first-4.db")
            val row = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "4002" } }
            val ids = (sequence + sequence).map { body -> opened(file) { it.observeNotice(message(row, body)) } }
            assertEquals(2, ids.distinct().size)
            assertEquals(ids.take(2), ids.drop(2))
            assertEquals(row.id, ids[sequence.indexOf(original)])
            save(file)
        }
    }

    @Test fun replayOfMisparsedVersion15SuffixRetainsTheOldNumberForReview() {
        val file = fixture("v15-suffix", "review-r05/boundaries/suffix.db")
        val row = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "6101" } }
        val body = "支付成功；支付金额：28.00\nUSD；商家：后缀商店1；交易号：TEST-SUFFIX-6101"
        repeat(2) { assertEquals(row.id, opened(file) { it.observeNotice(message(row, body)) }) }
        val visible = opened(file) { it.recentObservations(20, row.lastPost).single { o -> o.id == row.id } }
        assertEquals(2800L, visible.cents)
        assertEquals("NON_CNY", visible.replayCurrencyIssue)
        save(file)
    }

    @Test fun statusAliasesKeepTheSameCurrencyAndFieldsAcrossVisualLineBreaks() {
        val words = """支付成功 付款成功 消费成功 退款已到账 退款到账 已收到退款 还款成功 支付失败 付款失败
            交易关闭 订单已关闭 退款申请已提交 退款处理中 退款待到账 退款尚未到账 退款待入账 支付处理中
            支付状态待确认 退款申请已受理 支付结果待确认 交易处理中 还款处理中""".trim().split(Regex("\\s+"))
        val amounts = listOf(Triple("￥28", "USD", AmountIssue.CURRENCY_CONFLICT),
            Triple("28.00", "美元", AmountIssue.NON_CNY), Triple("USD", "28.00", AmountIssue.NON_CNY),
            Triple("28.00", "CNY", null))
        val details = "\n商家：虚构书店\n交易号：TEST-STATUS-6201"
        for (word in words) for (label in listOf("", "交易状态：", "交易状态: ")) {
            for ((start, end, issue) in amounts) {
                val inline = parsed("$label$word $start $end$details").copy(content = null)
                assertTrue(inline.hasState)
                assertEquals("虚构书店", inline.merchant)
                assertEquals("6201", inline.numberTail)
                assertEquals(issue, inline.amountIssue)
                assertEquals(if (issue == null) 2800L else null, inline.cents)
                for (breakAt in listOf("\n", "\r\n")) {
                    val wrapped = "$label$word $start$breakAt$end$details"
                    assertEquals(wrapped, inline, parsed(wrapped).copy(content = null))
                }
            }
        }
    }

    private val original4002 = "支付成功 ￥28；付款方式：虚构银行 尾号 1234；交易号：TEST-PAY-4002"

    @Test fun standaloneAmountSegmentsPreserveAllCurrencyEvidenceWhenWrapped() {
        for (head in listOf("交易状态：支付成功 ￥28", "退款到账 ￥28", "还款成功 ￥28")) {
            for ((start, end) in listOf("28" to "USD", "USD" to "28", "￥" to "28 USD")) {
                val inline = parsed("$head；$start $end；商家：虚构商店").copy(content = null)
                assertEquals(AmountIssue.CURRENCY_CONFLICT, inline.amountIssue)
                assertNull(inline.cents)
                for (newline in listOf("\n", "\r\n")) {
                    assertEquals(inline, parsed("$head；$start$newline$end；商家：虚构商店").copy(content = null))
                }
            }
        }
        val cny = parsed("支付成功；CNY\n28")
        assertEquals(2800L, cny.cents)
        assertNull(cny.amountIssue)
        assertEquals(2800L, parsed("支付成功 ￥28；商家：USD\n28").cents)
    }
    private val foreign4002 = "支付成功；支付金额：28.00；Currency: USD；付款方式：虚构银行 尾号 1234；交易号：TEST-PAY-4002"
    private val archive get() = File("build/reports/p5-repair-r06").apply { mkdirs() }

    @Test fun bothOrdersConvergeFromInterruptedVersion15And16Files() {
        val fixtures = mapOf("v15-first" to "review-r05/boundaries/new-first-1.db",
            "v15-both" to "review-r05/boundaries/new-first-2.db",
            "v16-first" to "review-r06/boundaries/partial-old-1.db",
            "v16-nine" to "review-r06/boundaries/partial-old-2.db",
            "v16-released" to "review-r06/boundaries/partial-new-1.db",
            "v16-settled" to "review-r06/boundaries/partial-new-2.db")
        for ((stop, path) in fixtures) for (foreignFirst in listOf(false, true)) {
            val file = fixture("$stop-$foreignFirst", path)
            val row = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "4002" && o.cents == 2800L } }
            val sequence = if (foreignFirst) listOf(foreign4002, original4002) else listOf(original4002, foreign4002)
            fun deliver(body: String) = opened(file) { it.observeNotice(message(row, body)) }
            val owners = sequence.map(::deliver)
            file.copyTo(File(archive, file.name), overwrite = true)
            assertEquals(row.id, owners[sequence.indexOf(original4002)])
            assertEquals(2, owners.distinct().size)
            assertEquals(owners.reversed(), sequence.reversed().map(::deliver))
            file.copyTo(File(archive, "repeat-" + file.name), overwrite = true)
        }
    }

    @Test fun interruptedTransferRollsBackAndRetryConverges() {
        val file = fixture("rollback", "review-r05/boundaries/new-first-1.db")
        val row = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "4002" } }
        assertEquals(row.id, opened(file) { it.observeNotice(message(row, original4002)) })
        file.copyTo(File(archive, "rollback-before.db"), overwrite = true)
        opened(file) { ledger ->
            ledger.db.openHelper.writableDatabase.execSQL(
                "CREATE TEMP TRIGGER stop_new_observation BEFORE INSERT ON observations BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertThrows(android.database.sqlite.SQLiteException::class.java) {
                ledger.observeNotice(message(row, foreign4002))
            }
        }
        file.copyTo(File(archive, "rollback-after.db"), overwrite = true)
        assertNotEquals(row.id, opened(file) { it.observeNotice(message(row, foreign4002)) })
        file.copyTo(File(archive, "rollback-retry.db"), overwrite = true)
    }

    @Test fun reobservedVersion16StatusConflictRetainsItsHistoricAmountAndOwner() {
        val file = fixture("v16-status", "review-r06/boundaries/status.db")
        val row = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "6201" } }
        val body = "交易状态：支付成功 ￥28\nUSD；商家：状态商店1；交易号：TEST-STATUS-6201"
        repeat(2) { assertEquals(row.id, opened(file) { it.observeNotice(message(row, body)) }) }
        val visible = opened(file) { it.recentObservations(20, row.lastPost).single { o -> o.id == row.id } }
        assertEquals(2800L, visible.cents)
        assertEquals("CURRENCY_CONFLICT", visible.replayCurrencyIssue)
        file.copyTo(File(archive, file.name), overwrite = true)
    }

    private val oldPayment = "交易状态：支付成功 ￥28\nUSD；商家：状态商店1；交易号：TEST-STATUS-6201"
    private val refund = "退款到账；退款金额：3.00 CNY；商家：状态商店1；退款到账账户：余额；交易号：TEST-STATUS-6201"
    private val stageOutput get() = File("build/reports/p5-repair-r07").apply { mkdirs() }

    @Test fun paymentHistorySurvivesUpgradeInEitherDeliveryOrder() {
        for ((source, path) in mapOf("v16" to "review-r06/boundaries/status.db",
            "v17-payment" to "review-r07/refund/replayed-payment.db", "v17-refund" to "review-r07/refund/refund.db")) {
            for (refundFirst in listOf(false, true)) {
                val name = "$source-$refundFirst"
                val file = fixture(name, path)
                fun view() = opened(file) { it.recentObservations(20).single { o -> o.numberTail == "6201" } }
                val initial = view()
                file.copyTo(File(stageOutput, "$name-upgrade.db"), true)
                if (source == "v17-payment") {
                    assertEquals("CURRENCY_CONFLICT", initial.replayCurrencyIssue)
                    assertEquals(2800L, initial.currencyHistory.single().readingCents)
                }
                if (source == "v17-refund") {
                    assertTrue(initial.unverifiedLegacyAmount)
                    assertNull(initial.currencyHistory.single().readingCents)
                    assertNull(initial.currencyHistory.single().readingStage)
                }
                val pay = message(initial, oldPayment).copy(posted = initial.firstPost, eventTime = initial.firstPost)
                val returned = pay.copy(payment = parsed(refund), slot = "refund-6201",
                    posted = initial.firstPost + 60000, eventTime = initial.firstPost + 60000)
                val sequence = if (refundFirst) listOf(returned, pay) else listOf(pay, returned)
                for ((i, delivery) in (sequence + sequence.reversed()).withIndex()) {
                    assertEquals(initial.id, opened(file) { it.observeNotice(delivery) })
                    val current = view()
                    if (source == "v17-refund" && refundFirst && i == 0) {
                        assertFalse(current.unverifiedLegacyAmount)
                        assertNull(current.currencyHistory.single().readingCents)
                    }
                    if (i >= 1) {
                        assertEquals("REFUND", current.stage)
                        assertEquals(300L, current.cents)
                        assertNull(current.replayCurrencyIssue)
                        assertFalse(current.unverifiedLegacyAmount)
                        val history = current.currencyHistory.single()
                        assertEquals("PAYMENT", history.readingStage)
                        assertEquals(2800L, history.readingCents)
                    }
                    if (i == 1 || i == 3) file.copyTo(File(stageOutput, "$name-$i.db"), true)
                }
            }
        }
    }

    @Test fun refundPendingMissingForeignAndEqualAmountsKeepTheirOwnEvidence() {
        for ((label, amount, expected) in listOf(Triple("unknown", "", null),
            Triple("foreign", "；退款金额：3 USD", null), Triple("equal", "；退款金额：28 CNY", 2800L))) {
            val file = fixture(label, "review-r07/refund/replayed-payment.db")
            val old = opened(file) { it.dao.observations(20).single { o -> o.numberTail == "6201" } }
            val suffix = "；商家：状态商店1；交易号：TEST-STATUS-6201"
            for ((i, event) in listOf("退款待到账", "退款到账$amount").withIndex()) {
                val d = message(old, event + suffix).copy(slot = "refund-$label", posted = old.lastPost + i + 1,
                    eventTime = old.eventTime + i + 1)
                assertEquals(old.id, opened(file) { it.observeNotice(d) })
                val current = opened(file) { it.recentObservations(20).single { o -> o.id == old.id } }
                assertEquals(if (i == 0) "REFUND_PENDING" else "REFUND", current.stage)
                assertNull(current.replayCurrencyIssue)
                assertEquals(if (i == 0) null else expected, current.cents)
                assertEquals(if (i == 1 && label == "foreign") "NON_CNY" else null, current.amountIssue)
                assertEquals(2800L, current.currencyHistory.single().readingCents)
            }
            file.copyTo(File(stageOutput, "$label.db"), true)
        }
    }
}
