package local.youyu.xiaozhang

import android.database.sqlite.SQLiteDatabaseLockedException
import android.content.ComponentName
import android.provider.Settings
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.time.LocalDateTime
import java.time.ZoneId
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

internal val diagFiles get()=File("build/reports/p5-diagnostics").apply { mkdirs() }
internal fun <T> onDisk(work:()->T):T {
    val task=FutureTask(Callable(work));Thread(task).start()
    try {return task.get()} catch(error:java.util.concurrent.ExecutionException){throw requireNotNull(error.cause)}
}
internal fun fixturePayment(posted:Long, source:PaymentSource=PaymentSource.WECHAT, text:String="支付成功 ¥7.31") =
    delivery(text+"；交易号：FICTION-DIAG-9731",fileHash("fixture-slot".toByteArray()),posted,posted,source)
internal fun Ledger.failLocked(input:NoticeDelivery):BookingResult {
    receivePayment(input)
    throw SQLiteDatabaseLockedException()
}

@RunWith(RobolectricTestRunner::class)
@Config(application=YouyuApplication::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NoticeWorkTest {
    private val app get()=RuntimeEnvironment.getApplication() as YouyuApplication
    private fun disk(name:String,fixture:File?=null,work:(Ledger)->Unit) = onDisk {
        val path=app.getDatabasePath("$name.db");path.parentFile!!.mkdirs();fixture?.copyTo(path,true)
        val store=Ledger(Ledger.open(app,path.name))
        try {store.initialize();work(store)} finally {store.db.close()}
        path.copyTo(File(diagFiles,path.name),true);Unit
    }
    @Test fun rollbackBackoffThenCompetingReplay() {
        val now=System.currentTimeMillis();val input=fixturePayment(now);val id=input.inputDigest()
        disk("failed") {store->
            store.saveAccount(null,"虚构现金","现金","",10000)
            store.acceptNotice(input,now);store.attemptNotice(id,now,Ledger::failLocked)
            val job=store.dao.work(id);assertEquals("RETRY",job.state);assertEquals(now+5000,job.due)
            assertFalse(job.payload.contains("FICTION-DIAG-9731"));assertFalse(job.payload.contains("支付成功"))
            assertTrue(store.dao.history().isEmpty());assertTrue(store.dao.observations(10).isEmpty())
            store.attemptNotice(id,now+4999);assertEquals(1,store.dao.work(id).attempts)
        }
        disk("raced",File(diagFiles,"failed.db")) {store->
            val gate=CountDownLatch(1)
            val tasks=listOf(false,true).map {redeliver->FutureTask {
                gate.await();if(redeliver) assertEquals(id,store.acceptNotice(input,now+5000))
                store.attemptNotice(id,now+5000)
            }.also { Thread(it).start() }}
            gate.countDown();tasks.forEach {it.get()};assertEquals(2,store.dao.work(id).attempts)
            assertEquals("BOOKED",store.dao.work(id).state);assertNull(store.dao.work(id).payload)
            assertEquals(731L,periodTotals(store.view().entries).net)
        }
    }
    @Test fun limitAndNonRetryableConstraint() {
        val now=System.currentTimeMillis();val input=fixturePayment(now);val id=input.inputDigest()
        disk("exhausted") {store->
            store.acceptNotice(input,now);store.attemptNotice(id,now,Ledger::failLocked)
            store.attemptNotice(id,now+5000,Ledger::failLocked);assertEquals(now+35000,store.dao.work(id).due)
            store.attemptNotice(id,now+34999);assertEquals(2,store.dao.work(id).attempts)
            store.attemptNotice(id,now+35000,Ledger::failLocked);store.acceptNotice(input.copy(posted=now+36000),now+36000)
            store.attemptNotice(id,now+36000);assertEquals("EXHAUSTED",store.dao.work(id).state);assertNull(store.dao.nextWork())
        }
        disk("constraint") {store->
            store.db.openHelper.writableDatabase.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON booking_hints BEGIN SELECT RAISE(ABORT,'fixture'); END")
            store.acceptNotice(input,now);store.attemptNotice(id,now);assertEquals("STOPPED",store.dao.work(id).state)
            assertTrue(store.dao.observations(10).isEmpty());assertTrue(store.dao.history().isEmpty())
        }
    }
    @Test fun retentionCutoffAndDurableAccounting() {
        val now=System.currentTimeMillis();val input=fixturePayment(now);val id=input.inputDigest()
        disk("boundary") {store->
            store.acceptNotice(input,now);store.attemptNotice(id,now)
            store.recentObservations(10,now+OBSERVATION_AGE-1);assertNotNull(store.dao.work(id))
            assertEquals(1,store.recentObservations(10,now+OBSERVATION_AGE).size);assertNotNull(store.dao.work(id))
        }
        for(undo in listOf(false,true)) disk(if(undo) "expired-undone" else "expired-booked",File(diagFiles,"boundary.db")) {store->
            val ticket=store.dao.history().single().ticketId
            if(undo) store.recycle(ticket,1,false)
            val later=now+OBSERVATION_AGE+1
            assertTrue(store.recentObservations(10,later).isEmpty());assertNull(store.dao.work(id))
            assertNull(store.acceptNotice(input,later));assertNotNull(store.dao.byEvidence(input.evidence.businessKey))
            val redelivery=requireNotNull(store.acceptNotice(input.copy(posted=later),later));store.attemptNotice(redelivery,later)
            assertEquals(if(undo) 2 else 1,store.dao.latest(ticket).version)
            assertEquals(if(undo) 0L else 731L,periodTotals(store.view().entries).net)
        }
        val old=File("../../../tests/fixtures/qa-unit/android-p5-auto/review-r02/primary/manual-account.db")
        disk("expired-decision",old) {store->
            val manual=store.dao.reviews().single {it.decisionOriginalTicket!=null};val row=store.dao.receiptOwner(manual.observationId)
            val cutoff=store.dao.observations(100).maxOf {it.lastPost}+OBSERVATION_AGE+1
            assertTrue(store.recentObservations(100,cutoff).isEmpty());val held=store.dao.review(row.id,manual.stage)
            assertEquals(manual.ticketId,held.ticketId);assertEquals(manual.decisionNumberTicket,held.decisionNumberTicket)
            assertNull(store.view().numberConflict(row,held));assertNotNull(store.dao.latest(held.ticketId))
        }
    }
    @Test fun fourSourcesSeparatePaymentAndPrincipal() = disk("sources") {store->
        val short=PaymentParser.parse(PaymentSource.WECHAT,"微信支付","支付成功 ¥7.31；交易号：9731；商家：9731")!!
        assertNull(short.numberTail);assertNull(short.merchant);assertNotNull(short.businessKey)
        val now=System.currentTimeMillis()
        val cases=listOf(PaymentSource.WECHAT,PaymentSource.ALIPAY,PaymentSource.BAITIAO,PaymentSource.DOUYIN)
        for((index,source) in cases.withIndex()) {
            val input=fixturePayment(now-(4-index)*86_400_000L,source,if(index<2) "支付成功 ¥7.31" else "还款成功 ¥7.31")
            val id=requireNotNull(store.acceptNotice(input,now+index));store.attemptNotice(id,now+index)
            assertEquals(if(index<2) "BOOKED" else "REVIEW",store.dao.work(id).state)
        }
        assertEquals(1462L,periodTotals(store.view().entries).net)
    }

    @Test fun schedulerResumesRetainedFailureWithoutAnotherNotification() {
        Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners",ComponentName(app,DemoNotificationListener::class.java).flattenToString())
        val capture=app.recognition;capture.allow(PaymentSource.WECHAT,true);capture.enable(true)
        val now=System.currentTimeMillis();val input=fixturePayment(now);val id=input.inputDigest()
        onDisk {app.ledger.acceptNotice(input,now);app.ledger.attemptNotice(id,now,Ledger::failLocked)}
        capture.refreshAccess()
        val end=System.nanoTime()+15_000_000_000L
        while(capture.changes.value==0L && System.nanoTime()<end) Thread.sleep(25)
        onDisk {val work=app.ledger.dao.work(id);assertEquals("BOOKED",work.state);assertEquals(2,work.attempts)
            assertTrue(System.currentTimeMillis()>=now+5000);app.ledger.db.close()}
        app.getDatabasePath("personal-ledger.db").copyTo(File(diagFiles,"scheduled.db"),true)
    }

    @Test fun originalStagesThroughPendingPayloadAndRedelivery() {
        val now=System.currentTimeMillis()
        fun time(text:String)=LocalDateTime.parse(text).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val pay=delivery("支付成功 ¥12.30；商家：云禾书店；交易号：ORDER-8317","pay-slot",now-60000,time("2026-10-31T23:59"))
        val refund=delivery("退款到账 ¥3.00；商家：云禾书店；交易号：ORDER-8317","refund-slot",now,time("2026-11-01T00:00"))
        fun Ledger.process(input:NoticeDelivery) {val id=requireNotNull(acceptNotice(input,now));attemptNotice(id,now)}
        for(reverse in listOf(false,true)) disk(if(reverse) "queued-reverse" else "queued-forward") {store->
            val order=if(reverse) listOf(refund,pay) else listOf(pay,refund)
            repeat(2){order.forEach {store.process(it)}}
            assertEquals(listOf(1230L,-300L),listOf("2026-10","2026-11").map {month->periodTotals(store.view().entries.filter {it.day.startsWith(month)}).net})
        }
        disk("queued-6201",File("../../../tests/fixtures/qa-unit/android-p5-reconciliation/review-r02/db/upgrade-reopened.db")) {store->
            val row=store.dao.observations(20).single {it.numberTail=="6201"}
            val disputed=delivery("交易状态：支付成功 ￥28\nUSD；商家：状态商店1；交易号：TEST-STATUS-6201",row.slot,row.firstPost,row.eventTime-60000,PaymentSource.ALIPAY)
            val credited=delivery("退款到账；退款金额：3.00 CNY；商家：状态商店1；退款到账账户：余额；交易号：TEST-STATUS-6201","refund-6201",row.lastPost,row.eventTime,PaymentSource.ALIPAY)
            repeat(2){store.process(disputed);store.process(credited)}
            assertEquals(-300L,periodTotals(store.view().entries).net);assertEquals(1,store.dao.history().size)
            assertEquals(setOf(row.id),store.dao.recentWork(0,10).map {it.owner}.toSet())
        }
    }
}
