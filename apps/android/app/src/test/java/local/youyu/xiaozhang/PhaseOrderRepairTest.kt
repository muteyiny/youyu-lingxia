package local.youyu.xiaozhang

import android.database.sqlite.SQLiteConstraintException
import java.io.File
import java.util.concurrent.ExecutionException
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
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PhaseOrderRepairTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val now = System.currentTimeMillis()
    private val pay = delivery("支付成功 ¥12.30；商家：云禾书店；交易号：ORDER-8317","late-pay",now,now-60000)
    private val refund = delivery("退款到账 ¥3.00；商家：云禾书店；交易号：ORDER-8317","earlier-post",now-1000,now-30000)
    private val key = requireNotNull(pay.evidence.businessKey)
    private val paymentId = autoTicketId(key)
    private val refundId = autoTicketId(key.refundKey())

    private fun oldDatabase(name: String, input: String) {
        val dest = app.getDatabasePath(name+".db")
        dest.parentFile!!.mkdirs()
        File("../../../tests/fixtures/qa-unit/android-p5-auto/review-r01/independent",input+".db").copyTo(dest)
    }

    private fun open(name: String, work: (Ledger)->Unit) {
        val job = FutureTask {
            val store = Ledger(Ledger.open(app,name+".db"))
            try { work(store) } finally { store.db.close() }
        }
        Thread(job).start()
        try { job.get() } catch (error: ExecutionException) { throw error.cause!! }
        val evidence = File("build/reports/p5-phase-repair").apply { mkdirs() }
        app.getDatabasePath(name+".db").copyTo(File(evidence,name+".db"),true)
    }

    @Test fun archivedV21RefundRecoversWithoutReplayAndKeepsBothIds() {
        val name = "upgraded-8317"
        oldDatabase(name,"refund-first")
        open(name) { s ->
            assertNull(s.dao.latest(paymentId))
            val old = s.dao.latest(refundId)
            assertEquals(1,old.version)
            val owner = s.dao.observations(10).single().id
            s.initialize()
            val linked = s.dao.latest(refundId)
            assertEquals(listOf(old.occurredAt,old.day,2,paymentId),listOf(linked.occurredAt,linked.day,linked.version,linked.originalId))
            assertEquals(paymentId,s.dao.review(owner,"PAYMENT").ticketId)
            assertEquals(refundId,s.dao.review(owner,"REFUND").ticketId)
        }
        open(name) { s ->
            s.initialize()
            assertEquals(1,s.dao.latest(paymentId).version)
            assertEquals(2,s.dao.latest(refundId).version)
            assertEquals(930L,periodTotals(s.view().entries).net)
        }
    }

    @Test fun archivedCompletedImportsKeepHistoricalChoices() {
        val name = "upgraded-classifications"
        oldDatabase(name,"rule-preview")
        open(name) { s ->
            val before = s.dao.current().associate { it.ticketId to it.categoryId }
            assertEquals(2,before.size)
            assertTrue(before.values.all { s.dao.category(it).name=="交通" })
            s.initialize()
            val file = StatementReader.read(File("../../../tests/fixtures/p5/双单核对.csv").readBytes())
            val preview = s.view().previewImport(file,DAILY,emptyMap())
            assertEquals(2,preview.count(ImportDisposition.MATCH))
            s.confirmImport("reimport-v22",file,emptyMap(),preview)
            assertEquals(before,s.dao.current().associate { it.ticketId to it.categoryId })
            assertTrue(s.dao.current().all { it.version==1 })
        }
    }

    @Test fun laterPostedPurchasePreservesEditedRefundAndRespectsWithdrawalOnReopen() {
        val name = "edited-refund"
        lateinit var owner: String
        open(name) { s ->
            s.initialize()
            owner = s.receivePayment(refund).observationId
            val initial = s.dao.latest(refundId)
            val category = s.dao.categories().single { it.bookId==TRAVEL && it.name=="购物" }.id
            val account = s.saveAccount(null,"云禾现金","现金","",10000)
            val edited = initial.draft().copy(book=TRAVEL,category=category,account=account,memo="退款核实")
            s.save(refundId,1,edited)
            assertEquals(BookingResult(owner,paymentId),s.receivePayment(pay))
            val linked = s.dao.latest(refundId)
            assertEquals(edited.copy(original=paymentId),linked.draft())
            assertEquals(3,linked.version)
            assertEquals(refund.eventTime,s.dao.receiptOwner(owner).eventTime)
            s.undo(refundId,3)
            s.undo(paymentId,1)
        }
        open(name) { s ->
            s.initialize()
            listOf(pay,refund).forEach { assertEquals(BookingResult(owner,null),s.receivePayment(it)) }
            assertNotNull(s.dao.latest(paymentId).deletedAt)
            assertEquals(paymentId,s.dao.review(owner,"PAYMENT").ticketId)
            val latest = s.dao.latest(refundId)
            assertEquals(4,latest.version)
            assertEquals(TRAVEL,latest.bookId)
            assertNull(latest.originalId)
            assertEquals("退款核实",latest.memo)
        }
    }

    @Test fun failedRelationshipRollsBackReceiptPurchaseAndRefundRevisionTogether() {
        val name = "phase-rollback"
        open(name) { s ->
            s.initialize()
            val owner = s.receivePayment(refund).observationId
            val db = s.db.openHelper.writableDatabase
            db.execSQL("CREATE TRIGGER fail_refund_link BEFORE INSERT ON links WHEN NEW.relation='refund' BEGIN SELECT RAISE(ABORT,'fixture'); END")
            assertThrows(SQLiteConstraintException::class.java) { s.receivePayment(pay) }
            assertNull(s.dao.latest(paymentId))
            assertEquals(1,s.dao.latest(refundId).version)
            assertNull(s.dao.review(owner,"PAYMENT"))
            db.query("SELECT COUNT(*) FROM observation_receipts").use { it.moveToFirst(); assertEquals(1,it.getInt(0)) }
            db.execSQL("DROP TRIGGER fail_refund_link")
            assertEquals(BookingResult(owner,paymentId),s.receivePayment(pay))
        }
        open(name) { s ->
            s.initialize()
            assertEquals(paymentId,s.dao.latest(refundId).originalId)
            assertEquals(2,s.dao.latest(refundId).version)
            assertNull(s.receivePayment(pay).newTicket)
        }
    }
}
