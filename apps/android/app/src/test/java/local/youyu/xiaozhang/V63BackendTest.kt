package local.youyu.xiaozhang

import android.Manifest
import android.content.ComponentName
import android.database.sqlite.SQLiteDatabaseLockedException
import android.provider.Settings
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class V63BackendTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication

    @Test fun amountTailAndDebitCardSalaryStayIndependent() {
        fun read(text: String) = requireNotNull(SmsReceiptParser.inspect("95555",text,1))
        for (amount in listOf("95588.50", "95,588.50")) {
            val result = read("卡号1234567890123456消费人民币${amount}元，余额1800元。客服95555")
            assertEquals(9558850L,result.cents)
            assertEquals("3456",result.cardTail)
        }
        val salary = read("您尾号1234的借记卡工资入账800.00元")
        assertEquals(80000L,salary.cents)
        assertEquals(PaymentState.RECEIVED,salary.payment.state)
        assertNull(read("储蓄卡消费4567.80元").cardTail)
        for (invalid in listOf("95588.501","95,58.50","1000000000.00")) {
            assertNull(SmsReceiptParser.inspect("95555","尾号1234消费人民币${invalid}元",1))
        }
    }

    @Test fun selfTransferAndUnverifiedSourceRemainObservationsAcrossQueuePersistence() = onDisk {
        val ledger = app.ledger
        ledger.initialize()
        val now = System.currentTimeMillis()
        fun process(sender: String?, body: String, offset: Long) {
            val delivery = requireNotNull(SmsReceiptParser.parseToDelivery(sender,body,now+offset))
            val id = requireNotNull(ledger.acceptNotice(delivery,now))
            assertNull(ledger.attemptNotice(id,now))
            assertEquals(WorkState.REVIEW.name,ledger.dao.work(id).state)
        }
        process("95555","您尾号1234的储蓄卡向本人账户转出人民币200.00元",0)
        process(null,"【招商银行】尾号1234消费8.00元",1)
        process("95533","【招商银行】尾号1234消费9.00元",2)
        val old = requireNotNull(SmsReceiptParser.parseToDelivery("95555","尾号1234消费10元",now+3))
        val id = requireNotNull(ledger.acceptNotice(old,now))
        val work = ledger.dao.work(id)
        val payload = org.json.JSONArray(work.payload)
        payload.remove(8)
        work.payload = payload.toString()
        ledger.dao.updateWork(work)
        assertNull(ledger.attemptNotice(id,now))
        assertEquals(WorkState.REVIEW.name,ledger.dao.work(id).state)
        assertEquals(4,ledger.recentObservations(10).size)
        assertTrue(ledger.view().entries.isEmpty())
    }

    @Test fun crossChannelReverseOrderRequiresHumanMatchAndDistinctOrdersRemainSeparate() = onDisk {
        val ledger = app.ledger
        ledger.initialize()
        val now = System.currentTimeMillis()
        val sms = requireNotNull(SmsReceiptParser.parseToDelivery("95555","尾号1234的储蓄卡微信支付消费7.31元",now))
        val first = requireNotNull(ledger.receivePayment(sms).newTicket)
        val wallet = fixturePayment(now+3000,text="支付成功 ¥7.31；商户：虚构茶馆")
        val second = ledger.receivePayment(wallet)
        assertNull(second.newTicket)
        val row = ledger.dao.receiptOwner(second.observationId)
        val candidate = ledger.view().noticeCandidates(row).single()
        assertEquals(first,candidate.ticketId)
        assertNull(ledger.view().reviewOf(row)?.ticketId)
        ledger.confirmNoticeMatch(row,first,candidate.version)
        assertNull(ledger.receivePayment(wallet).newTicket)
        val distinct = delivery("支付成功 ¥7.31；商户：另一商家；交易号：FICTION-SECOND","another",now+4000,now+4000)
        assertNotNull(ledger.receivePayment(distinct).newTicket)
        assertEquals(1462L,periodTotals(ledger.view().entries).net)
    }

    @Test fun lateBankDebitDoesNotRecreateAnEditedOrRecycledPayment() = onDisk {
        val ledger = app.ledger
        ledger.initialize()
        val now = System.currentTimeMillis()
        val ticket = requireNotNull(ledger.receivePayment(fixturePayment(now)).newTicket)
        val bill = ledger.dao.latest(ticket)
        ledger.save(ticket,bill.version,bill.draft().copy(cents=800))
        val sms = requireNotNull(SmsReceiptParser.parseToDelivery("95555","尾号1234微信支付消费7.31元",now+3000))
        assertNull(ledger.receivePayment(sms).newTicket)
        assertEquals(800L,ledger.view().entries.single().cents)
        ledger.recycleBills(listOf(ledger.dao.latest(ticket)))
        val later = requireNotNull(SmsReceiptParser.parseToDelivery("95555","尾号1234微信支付消费7.31元",now+6000))
        assertNull(ledger.receivePayment(later).newTicket)
        assertTrue(ledger.view().entries.none { it.deletedAt == null })
    }

    @Test fun notificationRevocationAndDisconnectPreserveSmsWorkAndQueuedCallback() {
        val capture = app.recognition
        val worker = ReflectionHelpers.getField<ExecutorService>(capture,"worker")
        fun flush() { worker.submit {}.get(20,TimeUnit.SECONDS) }
        shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS)
        capture.enable(true)
        capture.enableSms(true)
        val listener = ComponentName(app,DemoNotificationListener::class.java)
        Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners",listener.flattenToString())
        capture.refreshAccess()
        flush()
        val now = System.currentTimeMillis()
        val retry = onDisk {
            val ledger = app.ledger
            ledger.initialize()
            val input = requireNotNull(SmsReceiptParser.parseToDelivery("95555","尾号1234消费7.31元",now))
            val id = requireNotNull(ledger.acceptNotice(input,now))
            ledger.attemptNotice(id,now) { throw SQLiteDatabaseLockedException() }
            id
        }
        val finished = CountDownLatch(1)
        val release = CountDownLatch(1)
        worker.execute { check(release.await(20,TimeUnit.SECONDS)) }
        try {
            val message = requireNotNull(SmsReceiptParser.parseToDelivery("95555","尾号1234消费9.45元",now+1))
            capture.receivedSms(listOf(message)) { finished.countDown() }
            assertEquals(1L, finished.count)
            Settings.Secure.putString(app.contentResolver,"enabled_notification_listeners","")
            capture.connection(false)
        } finally { release.countDown() }
        assertTrue(finished.await(20, TimeUnit.SECONDS))
        flush()
        onDisk {
            assertEquals(WorkState.RETRY.name,app.ledger.dao.work(retry).state)
            assertEquals(945L,app.ledger.view().entries.single().cents)
        }
        shadowOf(app).denyPermissions(Manifest.permission.RECEIVE_SMS)
        capture.refreshAccess()
        flush()
        onDisk { assertEquals(WorkState.REVOKED.name,app.ledger.dao.work(retry).state) }
    }

    @Test fun calendarMarkersFollowActualRowsAndRuleExceptionsWithoutCreatingItems() = onDisk {
        val day = LocalDate.of(2026,12,7)
        val dao = app.ledger.db.plans()
        val plans = Plans(app.ledger.db, { day }, now = { System.currentTimeMillis() })
        fun markers() = runBlocking { plans.markedDays(YearMonth.from(day)).first() }
        fun has(offset: Long) = day.plusDays(offset).toEpochDay() in markers()
        plans.add(day.plusDays(5),"未来单次",false)
        assertTrue(has(5))
        assertFalse(has(4))
        plans.add(day,"每日",true)
        assertFalse(has(-1))
        assertTrue(has(2))
        assertTrue(dao.onDay(day.plusDays(2).toEpochDay()).isEmpty())
        plans.ensure(day.plusDays(1))
        plans.cancel(dao.onDay(day.plusDays(1).toEpochDay()).single().id)
        assertFalse(has(1))
        plans.ensure(day.plusDays(2))
        val item = dao.onDay(day.plusDays(2).toEpochDay()).single()
        plans.delete(item.id)
        assertFalse(has(2))
        plans.restore(item.id)
        plans.complete(item.id,true)
        assertTrue(has(2))
        plans.stop(dao.activeRules().single().id)
        assertFalse(has(3))
        assertTrue(has(2))
        assertTrue(has(5))
    }
}
