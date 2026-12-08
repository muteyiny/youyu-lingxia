package local.youyu.xiaozhang

import java.io.File
import android.database.sqlite.SQLiteDatabase
import java.util.concurrent.CountDownLatch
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
@Config(application=YouyuApplication::class,sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RetryIdentityReviewTest {
    private val app get()=RuntimeEnvironment.getApplication() as YouyuApplication
    private val archive get()=File("build/reports/p5-diag-review").apply { mkdirs() }
    private fun disk(name:String, fixture:File?=null, work:(Ledger)->Unit) = onDisk {
        val path=app.getDatabasePath("$name.db"); path.parentFile!!.mkdirs();fixture?.copyTo(path,true)
        val ledger=Ledger(Ledger.open(app,path.name))
        try { ledger.initialize();work(ledger) } finally { ledger.db.close() }
        path.copyTo(File(archive,path.name),true);Unit
    }
    private fun old(name:String)=File("../../../tests/fixtures/qa-unit/android-p5-diagnostics/review-r01/independent/$name.db")
    @Test fun migrateContaminatedPendingBeforeClaimAndInspectTerminalStates() {
        disk("clean-pending",old("ascii-comma")) { ledger ->
            val job=ledger.dao.nextWork();assertEquals(1,job.attempts)
            assertFalse(job.payload.contains("TEST-REVIEW-5842"));assertTrue(job.payload.contains("云禾书店"))
            assertEquals(job.posted+5000,job.due)
        }
        for(cancel in listOf(false,true)) disk(if(cancel) "clean-cancelled" else "clean-booked", File(archive,"clean-pending.db")) { ledger ->
            val job=ledger.dao.nextWork()
            if(cancel) ledger.dao.stopWork("CANCELLED",null,job.id)
            ledger.attemptNotice(job.id,requireNotNull(job.due))
            assertNull(ledger.dao.work(job.id).payload)
            assertEquals(if(cancel) "CANCELLED" else "BOOKED",ledger.dao.work(job.id).state)
            assertEquals(if(cancel) 0 else 1,ledger.dao.history().size)
        }
    }
    @Test fun overBudgetVersion23GroupCannotRestart() = disk("upgraded-four",old("reposts")) { ledger ->
        val parent=ledger.dao.recentWork(0,10).single()
        assertEquals("EXHAUSTED",parent.state);assertEquals(4,parent.attempts);assertNull(parent.payload)
        assertEquals(3,ledger.dao.repostTimes(parent.id).size)
        val now=System.currentTimeMillis()
        assertEquals(parent.id,ledger.acceptNotice(fixturePayment(parent.posted).copy(posted=now),now))
        ledger.attemptNotice(parent.id,now+35000);assertNull(ledger.dao.nextWork());assertTrue(ledger.dao.history().isEmpty())
    }
    @Test fun twoPreviouslyIndependentFailuresConsumeTwoOfThreeAttempts() {
        val path=app.getDatabasePath("upgraded-two.db")
        onDisk {
            path.parentFile!!.mkdirs();old("reposts").copyTo(path,true)
            SQLiteDatabase.openDatabase(path.path,null,SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("DELETE FROM notice_work WHERE posted>(SELECT MIN(posted)+1000 FROM notice_work)")
            }
        }
        disk("upgraded-two") { ledger ->
            val work=ledger.dao.nextWork()
            assertEquals(2,work.attempts);assertEquals(work.posted+31000,work.due)
            ledger.attemptNotice(work.id,work.posted+30999);assertEquals(2,ledger.dao.work(work.id).attempts)
            ledger.attemptNotice(work.id,work.posted+31000)
            assertEquals(3,ledger.dao.work(work.id).attempts);assertEquals(731L,periodTotals(ledger.view().entries).net)
        }
    }
    @Test fun currentFreeTextAndBankTailCannotReintroduceSuppliedNumbers() = disk("masked") { ledger ->
        val now=System.currentTimeMillis()
        for((offset,body) in listOf(
            "交易号：FIRST-6100；交易单号：SECOND-6200；商家：FIRST-6100",
            "交易号：9731；付款方式：虚构银行 尾号 9731",
            "商家：云禾书店 交易号：EMBEDDED-6300"
        ).withIndex()) {
            val input=delivery("支付成功 ¥7.31；"+body,"mask-$offset",now+offset,now)
            val id=requireNotNull(ledger.acceptNotice(input,now+offset))
            val data=org.json.JSONArray(ledger.dao.work(id).payload).getJSONArray(6)
            assertTrue(data.isNull(2));assertTrue(data.isNull(3));assertTrue(data.isNull(5))
        }
    }
    @Test fun reopenAliasedBudgetAndRaceAnotherPostAgainstDueRetry() {
        val now=System.currentTimeMillis();val input=fixturePayment(now);val id=input.inputDigest()
        disk("holding") { ledger ->
            ledger.acceptNotice(input,now);ledger.attemptNotice(id,now,Ledger::failLocked)
            for(offset in 1L..3L) {
                val received=now+offset*1000
                assertEquals(id,ledger.acceptNotice(input.copy(posted=received),received))
                ledger.attemptNotice(id,received,Ledger::failLocked)
            }
            assertEquals(now+5000,ledger.dao.nextWork().due)
        }
        disk("race-alias",File(archive,"holding.db")) { ledger ->
            val gate=CountDownLatch(1)
            val jobs=listOf(false,true).map { deliver -> FutureTask {
                gate.await()
                if(deliver) assertEquals(id,ledger.acceptNotice(input.copy(posted=now+5000),now+5000))
                ledger.attemptNotice(id,now+5000)
            }.also { Thread(it).start() } }
            gate.countDown(); jobs.forEach {it.get()}
            val work=ledger.dao.recentWork(0,10).single()
            assertEquals(2,work.attempts);assertEquals(4,ledger.dao.repostTimes(id).size)
            assertEquals(731L,periodTotals(ledger.view().entries).net)
        }
        disk("exhaust-alias",File(archive,"holding.db")) { ledger ->
            ledger.attemptNotice(id,now+5000,Ledger::failLocked)
            val later=input.copy(posted=now+34000)
            assertEquals(id,ledger.acceptNotice(later,later.posted));ledger.attemptNotice(id,later.posted)
            assertEquals(now+35000,ledger.dao.nextWork().due)
            ledger.attemptNotice(id,now+35000,Ledger::failLocked)
            assertEquals(id,ledger.acceptNotice(input.copy(posted=now+40000),now+40000))
            assertEquals(3,ledger.dao.work(id).attempts);assertNull(ledger.dao.nextWork())
        }
    }
    @Test fun changedEvidenceRefundAndOtherNumberKeepSeparateWork() = disk("separate") { ledger ->
        val now=System.currentTimeMillis(); val original=fixturePayment(now)
        val parent=requireNotNull(ledger.acceptNotice(original,now));ledger.attemptNotice(parent,now,Ledger::failLocked)
        fun accept(body:String,offset:Long) {
            val input=delivery(body,original.slot,now+offset,now+offset)
            val id=requireNotNull(ledger.acceptNotice(input,now+offset))
            assertNotEquals(parent,id);ledger.attemptNotice(id,now+offset)
        }
        val supplement=delivery("支付成功 ¥7.31；交易号：FICTION-DIAG-9731；付款方式：零钱",original.slot,now+1,now)
        val changed=requireNotNull(ledger.acceptNotice(supplement,now+1));assertNotEquals(parent,changed)
        ledger.attemptNotice(changed,now+1)
        accept("退款到账 ¥1.00；交易号：FICTION-DIAG-9731",2)
        accept("支付成功 ¥2.50；交易号：OTHER-9732",3)
        ledger.attemptNotice(parent,now+5000)
        assertEquals(4,ledger.dao.recentWork(0,10).size);assertEquals(3,ledger.dao.current().size)
        assertEquals(881L,periodTotals(ledger.view().entries).net)
    }
}
