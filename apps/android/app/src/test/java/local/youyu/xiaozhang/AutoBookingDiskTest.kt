package local.youyu.xiaozhang

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

internal fun delivery(body: String, slot: String, posted: Long, at: Long, source: PaymentSource = PaymentSource.WECHAT) =
    NoticeDelivery(source,source.packages.first(),slot,posted,at,requireNotNull(PaymentParser.parse(source,source.titles.first(),body)))

internal val autoResults get() = File("build/reports/p5-auto").apply { mkdirs() }

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class AutoBookingDiskTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val file = StatementReader.read(File("../../../tests/fixtures/p5/双单核对.csv").readBytes())
    private val now = System.currentTimeMillis()
    private val at = file.entries.first().date.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun disk(name: String, work: (Ledger)->Unit) {
        val job = java.util.concurrent.FutureTask {
            val store = Ledger(Ledger.open(app,name+".db")) { at-100 }
            try { store.initialize(); work(store) } finally { store.db.close() }
        }
        Thread(job).start()
        try { job.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause!! }
        app.getDatabasePath(name+".db").copyTo(File(autoResults,name+".db"),true)
    }
    private fun load(name: String) {
        val dest=app.getDatabasePath(name+".db")
        dest.parentFile!!.mkdirs()
        File("../../../tests/fixtures/qa-unit/android-p5-reconciliation/review-r02/db",name+".db").copyTo(dest)
    }
    private fun pay(n: Int, suffix: String="") = delivery("支付成功 ¥12.30；商家：云禾书店；交易号：BOOK-"+n+suffix,
        "book-"+n,now+if(suffix.isEmpty()) 0 else 1,at)
    private fun import(store: Ledger, id: String) {
        val preview=store.view().previewImport(file,DAILY,emptyMap())
        store.confirmImport(id,file,emptyMap(),preview)
    }

    @Test fun bothOrdersPreserveEditsPerReceiptAndAccountAfterReopen() {
        for (first in listOf(true,false)) {
            val name=if(first) "notice-first" else "file-first"
            val owners=mutableListOf<String>()
            val tickets=mutableListOf<String>()
            lateinit var account: String
            lateinit var category: String
            disk(name) { s ->
                account=s.saveAccount(null,"青溪","现金","",10000)
                if (!first) import(s,"original")
                for(n in 7101..7102) {
                    val result=s.receivePayment(pay(n))
                    assertEquals(first,result.newTicket!=null)
                    owners+=result.observationId
                    val ticket=s.dao.review(result.observationId,"PAYMENT").ticketId
                    tickets+=ticket
                    assertEquals(BookingResult(result.observationId,null),s.receivePayment(pay(n)))
                }
                assertEquals(2,tickets.distinct().size)
                assertEquals(2,owners.distinct().size)
                if(first) import(s,"original")
                val a=s.dao.latest(tickets[0])
                category=s.dao.categories().single {it.bookId==TRAVEL && it.name=="购物"}.id
                s.save(a.ticketId,a.version,a.draft().copy(book=TRAVEL,category=category,account=account,memo="只保留本笔"))
                val later=pay(7101,"；付款方式：青溪银行 尾号 4321")
                assertEquals(BookingResult(owners[0],null),s.receivePayment(later))
                import(s,"again")
            }
            disk(name) { s ->
                assertNull(s.receivePayment(pay(7101)).newTicket)
                val v=s.view()
                assertEquals(2,v.entries.size);assertEquals(4,v.importItems.size)
                assertEquals(8770L,v.balances[account]);assertEquals(2460L,periodTotals(v.entries).net)
                val a=s.dao.latest(tickets[0])
                assertEquals(2,a.version);assertEquals("只保留本笔",a.memo);assertEquals(account,a.accountId)
                assertEquals(category,a.categoryId);assertEquals(TRAVEL,a.bookId)
                assertEquals(1,s.dao.latest(tickets[1]).version)
                owners.forEachIndexed { i, id ->
                    assertEquals(tickets[i],s.dao.review(id,"PAYMENT").ticketId)
                    assertEquals(tickets[i],s.dao.byEvidence(file.entries[i].key).ticketId)
                    s.db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM observation_receipts WHERE observationId=?",arrayOf(id)).use {
                        it.moveToFirst();assertEquals(if(i==0) 2 else 1,it.getInt(0))
                    }
                }
            }
        }
    }

    @Test fun realV20DecisionsSurviveTheNewBookingPath() {
        for(name in listOf("keep-manual-pending","manual-account","number-account")) {
            load(name)
            disk(name) { s ->
                val row=s.dao.observations(5).single()
                val text="支付成功 ¥12.30；商家：云禾书店"
                for((pos,body) in listOf(text,text+"；交易号：BOOK-7101").withIndex()) {
                    assertEquals(BookingResult(row.id,null),s.receivePayment(delivery(body,row.slot,row.firstPost+pos,row.eventTime)))
                }
                val review=s.dao.review(row.id,"PAYMENT")
                assertTrue(review.manualMatch)
                assertEquals(file.entries[if(name=="number-account") 0 else 1].proposedId,review.ticketId)
                assertEquals(name=="keep-manual-pending",s.view().numberConflict(row,review)!=null)
                assertEquals(2,s.view().entries.size)
                if(name=="keep-manual-pending") assertTrue(s.dao.impacts().isEmpty())
                else assertEquals(8770L,s.view().balances[review.accountId])
            }
        }
    }

    @Test fun historical6201RefundCanPostButDisputedPaymentCannot() {
        val name="upgrade-reopened"
        load(name)
        disk(name) { s ->
            val row=s.dao.observations(20).single {it.numberTail=="6201"}
            val pay=delivery("交易状态：支付成功 ￥28\nUSD；商家：状态商店1；交易号：TEST-STATUS-6201",row.slot,row.firstPost,row.eventTime-60000,PaymentSource.ALIPAY)
            val refund=delivery("退款到账；退款金额：3.00 CNY；商家：状态商店1；退款到账账户：余额；交易号：TEST-STATUS-6201","refund-6201",row.lastPost,row.eventTime,PaymentSource.ALIPAY)
            assertEquals(BookingResult(row.id,null),s.receivePayment(pay))
            assertNotNull(s.receivePayment(refund).newTicket)
            assertEquals(BookingResult(row.id,null),s.receivePayment(refund))
        }
        disk(name) { s ->
            val row=s.recentObservations(20).single {it.numberTail=="6201"}
            val r=s.view().entries.single()
            assertNull(r.originalId);assertEquals(Direction.REFUND,r.type);assertEquals(300L,r.cents)
            assertEquals(-300L,periodTotals(listOf(r)).net)
            assertEquals(r.ticketId,s.dao.review(row.id,"REFUND").ticketId)
            assertTrue(row.currencyHistory.any {it.readingStage=="PAYMENT" && it.readingCents==2800L})
        }
    }

    @Test fun linkedRefundUsesArrivalMonthAndOriginalBookWithSeparateFunding() {
        disk("refund-period") { s ->
            val payment=pay(7101)
            val p=requireNotNull(s.receivePayment(payment).newTicket)
            s.defaultBook(TRAVEL)
            val next=LocalDateTime.of(2026,12,1,8,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val refund=delivery("退款到账 ¥3.00；商家：云禾书店；交易号：BOOK-7101","refund",now+1,next)
            val r=requireNotNull(s.receivePayment(refund).newTicket)
            assertEquals(BookingResult(s.dao.observations(1).single().id,null),s.receivePayment(refund))
            assertEquals(p,s.dao.latest(r).originalId);assertEquals(DAILY,s.dao.latest(r).bookId)
            val day=businessDay(next)
            val period=BudgetPeriod("dec",DAILY,BudgetCycle.MONTH,day,day.withDayOfMonth(31),10000,emptyMap())
            s.saveBudget(period,null)
            assertEquals(10300L,s.view().budgetAmounts(period,day).remaining)
            assertEquals(1230L,periodTotals(s.view().entries.filter {it.day<day.toString()}).net)
            assertEquals(930L,periodTotals(s.view().entries).net)
            val doc=LedgerBackup.manifest(s);assertEquals(7,doc.getInt("format"))
            LedgerBackup.restore(s,doc)
            assertEquals(r,s.dao.review(s.dao.observations(1).single().id,"REFUND").ticketId)
        }
    }

    @Test fun abortedBookingRollsBackReceiptAndConcurrentReplayChargesOnlyOnce() {
        val name="rollback"
        val initial=delivery("支付成功；付款方式：现金；交易号：ROLL-8120","roll",now,at)
        val complete=delivery("支付成功 ¥12.30；交易号：ROLL-8120","roll",now+1,at)
        lateinit var account: String
        lateinit var owner: String
        disk(name) { s ->
            owner=s.receivePayment(initial).observationId
            account=s.saveAccount(null,"湖岸","现金","",10000)
            s.confirmFunding(s.dao.receiptOwner(owner),account)
            val sql=s.db.openHelper.writableDatabase
            sql.execSQL("CREATE TEMP TRIGGER abort_hint BEFORE INSERT ON booking_hints BEGIN SELECT RAISE(ABORT,'fixture'); END")
            try {
                s.receivePayment(complete);fail("expected aborted write")
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                assertTrue(s.view().entries.isEmpty())
                assertEquals(10000L,s.view().balances[account])
                assertNull(s.dao.receiptOwner(owner).cents)
            }
            sql.execSQL("DROP TRIGGER abort_hint")
            val attempts=List(2) { java.util.concurrent.FutureTask { s.receivePayment(complete) } }
            attempts.forEach {Thread(it).start()}
            val results=attempts.map {it.get()}
            assertEquals(1,results.count {it.newTicket!=null})
            assertTrue(results.all {it.observationId==owner})
            assertEquals(8770L,s.view().balances[account])
            val id=requireNotNull(s.dao.bookingHint())
            s.recycle(id,1,false)
        }
        disk(name) { s ->
            assertEquals(BookingResult(owner,null),s.receivePayment(complete))
            assertNull(s.dao.bookingHint());assertEquals(10000L,s.view().balances[account])
            assertTrue(s.dao.impacts().isEmpty());assertEquals(0L,periodTotals(s.view().entries).net)
            assertEquals(2,s.dao.history().size)
        }
    }

    @Test fun currencySupplementNextMonthKeepsTheSuccessDate() {
        val first=LocalDateTime.of(2026,11,30,23,59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val next=first+120000L
        disk("late-currency") { s ->
            val paid=delivery("支付成功；支付金额：12.30；交易号：MONTH-7100","month",now,first)
            assertNull(s.receivePayment(paid).newTicket)
            assertTrue(s.view().notices.single().needsCurrencyConfirmation)
            val detail=delivery("支付金额：12.30 CNY；交易号：MONTH-7100","month",now+1,next)
            val t=requireNotNull(s.receivePayment(detail).newTicket)
            assertFalse(s.view().notices.single().needsCurrencyConfirmation)
            assertEquals(first,s.dao.latest(t).occurredAt)
            assertEquals("2026-11-30",s.dao.latest(t).day)
        }
    }

    @Test fun manualRefundSourceUsesNewManifestEvenWithoutAnAutomaticBill() {
        disk("manual-refund-source") { s ->
            val category=s.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}
            val account=s.saveAccount(null,"桐木","现金","",10000)
            s.save("refund",0,Draft(DAILY,Direction.REFUND,category.id,account,300,at,merchant="云禾书店"))
            val delivery=delivery("退款到账 ¥3.00；商家：云禾书店；交易号：RETURN-8888","refund",now,at)
            val result=s.receivePayment(delivery)
            assertNull(result.newTicket)
            val row=s.dao.receiptOwner(result.observationId)
            s.confirmNoticeMatch(row,"refund",1)
            assertEquals("refund",s.dao.byEvidence(row.businessKey.refundKey()).ticketId)
            val doc=LedgerBackup.manifest(s)
            assertEquals(7,doc.getInt("format"))
            LedgerBackup.restore(s,doc)
            assertEquals("refund",s.dao.review(row.id,"REFUND").ticketId)
        }
    }

    @Test fun uncertainAmountsStatesAndWeakCandidatesStayObservations() {
        disk("pending") { s ->
            val bodies=listOf("支付处理中 ¥9.00","支付成功；交易金额：9.00","支付成功；支付金额：9 USD","支付成功；交易金额：9元；支付金额：8元","交易关闭 ¥9.00")
            bodies.forEachIndexed { i, body ->
                assertNull(s.receivePayment(delivery(body+"；交易号：PEND-000"+i,"pending"+i,now,at)).newTicket)
            }
            assertNull(s.receivePayment(delivery("支付成功 ¥12.30；商家：云禾书店","anonymous",now,at)).newTicket)
            assertTrue(s.view().entries.isEmpty())
            val cat=s.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}
            s.save("manual",0,Draft(DAILY,Direction.EXPENSE,cat.id,null,1230,at,merchant="云禾书店"))
            assertNull(s.receivePayment(pay(7101)).newTicket)
            assertEquals(1,s.view().entries.size)
        }
    }
}
