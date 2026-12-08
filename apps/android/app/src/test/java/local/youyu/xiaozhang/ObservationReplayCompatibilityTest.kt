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
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ObservationReplayCompatibilityTest {
    private val source = PaymentSource.ALIPAY
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private fun send(row: LedgerDb.Observation, body: String) = NoticeDelivery(source, "com.eg.android.AlipayGphone",
        row.slot, row.firstPost, row.eventTime, requireNotNull(PaymentParser.parse(source, "支付宝", body)))

    private fun <T> reopened(file: File, block: (Ledger) -> T): T {
        val work = FutureTask(Callable {
            val ledger = Ledger(Ledger.open(app, file.name))
            try { block(ledger) } finally { ledger.db.close() }
        })
        Thread(work).start()
        return work.get()
    }

    private fun fixture(path: String): File {
        val output = app.getDatabasePath("compat.db")
        output.parentFile!!.mkdirs()
        File("../../../tests/fixtures/qa-unit/android-p5-observations/" + path).copyTo(output)
        return output
    }

    private fun archive(db: File, name: String) {
        val folder = File("build/reports/p5-repair-r04").apply { mkdirs() }
        db.copyTo(File(folder, name), overwrite = true)
    }

    private fun receipts(ledger: Ledger) = ledger.db.openHelper.readableDatabase
        .query("select count(*) from observation_receipts").use { it.moveToFirst(); it.getInt(0) }

    @Test fun version14WrappedReplayKeepsEveryOldRecipient() {
        val file = fixture("review-r04/boundaries/page.db")
        val original = reopened(file) { it.dao.observations(20).associateBy { row -> row.numberTail } }
        repeat(2) {
            for ((i, text) in listOf("人民币，美元", "人民币，\n美元", "人民币/\n美元").withIndex()) {
                val row = original.getValue("510" + i)
                val input = send(row, "支付成功；支付金额：28.00；币种：" + text + "；商家：分行商店" + i + "；交易号：UI-WRAP-510" + i)
                assertEquals(row.id, reopened(file) { it.observeNotice(input) })
            }
        }
        reopened(file) { assertEquals(5, it.dao.observations(20).size); assertEquals(7, receipts(it)) }
        archive(file, "wrapped-v14.db")
    }

    @Test fun differentBodyAtSameCoordinatesSurvivesAnExactLegacyReplay() {
        val file = app.getDatabasePath("stable-replay.db")
        val stamp = System.currentTimeMillis()
        fun callback(value: String, currency: String): NoticeDelivery {
            val body = "支付成功；支付金额：" + value + "；currency: " + currency + "；交易号：TEST-CURRENCY-3101"
            return NoticeDelivery(source, "com.eg.android.AlipayGphone", "slot-3101", stamp, stamp,
                requireNotNull(PaymentParser.parse(source, "支付宝", body)))
        }
        val original = callback("28.00", "USD")
        val changed = callback("29.00", "USD")
        val otherCurrency = callback("28.00", "EUR")
        // Seed a single receipt in the published v13 format, inside the current retention window.
        val originalId = reopened(file) { ledger ->
            val id = ledger.observeNotice(original)
            val values = listOf("slot-3101", stamp.toString(), stamp.toString(), original.payment.businessKey,
                "PAID", null, null, null, null, "NON_CNY")
            val encoded = values.joinToString("") { v -> v?.let { "${it.length}:$it" } ?: "-:" } + ":PAYMENT"
            ledger.db.openHelper.writableDatabase.execSQL("update observation_receipts set digest=? where observationId=?",
                arrayOf(fileHash(encoded.toByteArray()), id))
            id
        }
        assertEquals(originalId, reopened(file) { it.observeNotice(original) })
        assertEquals(1, reopened(file, ::receipts))
        for (input in listOf(changed, otherCurrency, changed, original, otherCurrency)) {
            assertEquals(originalId, reopened(file) { it.observeNotice(input) })
        }
        reopened(file) { assertEquals(1, it.dao.observations(20).size); assertEquals(3, receipts(it)) }
        val cny = callback("29.00", "CNY")
        val conflict = reopened(file) { it.observeNotice(cny) }
        assertNotEquals(originalId, conflict)
        assertEquals(conflict, reopened(file) { it.observeNotice(cny) })
        reopened(file) {
            val sameOrder = it.dao.observations(20).filter { row -> row.numberTail == "3101" }
            assertEquals(setOf(null, 2900L), sameOrder.map { row -> row.cents }.toSet())
            assertTrue(sameOrder.all { row -> row.conflictingEvidence })
            assertEquals(4, receipts(it))
        }
        archive(file, "different-input.db")
    }

    @Test fun wrappedListsEndAtNamedFieldsOrStatus() {
        fun parse(text: String) = requireNotNull(PaymentParser.parse(source, "支付宝", text))
        for (value in listOf("人民币，\r\n美元", "USD\n /人民币", "CNY、\n\nUSD", "CNY,\nUSD",
                "人民币\n美元", "CNY/\n\tCNY，\nUSD")) {
            val row = parse("支付金额：28；币种：" + value + "\n商家：虚构商户\n支付成功")
            assertNull(row.cents)
            assertEquals(AmountIssue.CURRENCY_CONFLICT, row.amountIssue)
            assertEquals("虚构商户", row.merchant)
            assertEquals(PaymentState.PAID, row.state)
        }
        val cny = parse("币种：\r\n人民币/\nCNY\n商户：虚构书店\n支付成功 ￥28")
        assertEquals(2800L, cny.cents)
        assertNull(cny.amountIssue)
        assertEquals("虚构书店", cny.merchant)
        assertEquals(AmountIssue.NON_CNY, parse("支付成功；金额：28；Currency:\nUSD").amountIssue)
    }
}
