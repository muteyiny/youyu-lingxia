package local.youyu.xiaozhang

import android.app.Notification
import android.content.ComponentName
import android.os.Process
import android.provider.Settings
import android.service.notification.StatusBarNotification
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ObservationRepairTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val source = PaymentSource.ALIPAY
    private val start = System.currentTimeMillis()
    private fun parse(text: String) = requireNotNull(PaymentParser.parse(source, "支付宝", text))
    private fun notice(text: String, offset: Long) = NoticeDelivery(source, "com.eg.android.AlipayGphone",
        "fictional-same-slot", start + offset, start, parse(text))

    private fun <T> io(action: () -> T): T {
        val task = FutureTask(Callable(action))
        Thread(task).start()
        return try { task.get() } catch (e: ExecutionException) { throw e.cause!! }
    }

    private fun disk(action: (Ledger) -> Unit) = io {
        val ledger = Ledger(Ledger.open(app, "repair.db"))
        try { action(ledger) } finally { ledger.db.close() }
    }

    @Test fun serviceFiltersOffersButKeepsMissingAmountAndPendingRefund() {
        val service = Robolectric.buildService(DemoNotificationListener::class.java).create()
        val component = ComponentName(app, DemoNotificationListener::class.java)
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", component.flattenToString())
        app.recognition.allow(source, true)
        app.recognition.enable(true)
        val texts = listOf("支付优惠活动；本周五领券，满50元减5元", "周末使用支付宝付款享双倍积分", "支付成功 ￥28即可领下单券",
            "开通支付立领优惠；商家：虚构商家；交易号：TEST-AD-9000",
            "支付成功；商家：虚构书店", "退款待到账；退款金额：4.50元", "支付成功 ￥28；交易号：QA-P5-2001")
        try {
            texts.forEachIndexed { index, text ->
                val n = Notification.Builder(app, "fiction").setContentTitle("支付宝").setContentText(text).build()
                val pkg = "com.eg.android.AlipayGphone"
                service.get().onNotificationPosted(StatusBarNotification(pkg, pkg, index, null, 10000, 1, 0, n,
                    Process.myUserHandle(), start + index))
            }
            val deadline = System.nanoTime() + 10_000_000_000L
            while (app.recognition.changes.value < 3 && System.nanoTime() < deadline) Thread.sleep(15)
            // The last valid event is the queue barrier for all earlier notifications.
            fun rows() = io { app.ledger.recentObservations(20) }
            while (rows().none { it.cents == 2800L } && System.nanoTime() < deadline) Thread.sleep(15)
            val result = rows()
            assertEquals(3, result.size)
            assertEquals("虚构书店", result.single { it.cents == null && it.status == "PAID" }.merchant)
            assertEquals(450L, result.single { it.status == "UNKNOWN" }.cents)
        } finally { service.destroy() }
    }

    @Test fun acceptsOnlyExactPositiveAmountsAndDistinguishesMissingInvalidAndConflicting() {
        val equal = parse("支付成功 ￥ 28元；支付金额：28.00元；交易金额：28.0")
        assertEquals(2800L, equal.cents)
        assertNull(equal.amountIssue)
        assertEquals(2800L,parse("支付成功 ￥28；28.00元").cents)
        assertEquals(AmountIssue.DIFFERENT,parse("支付成功 ￥28；29.00元").amountIssue)
        val different = parse("支付成功 ￥28；支付金额：29.00元")
        assertNull(different.cents)
        assertEquals(AmountIssue.DIFFERENT, different.amountIssue)
        for (bad in listOf("", "-28", "0", "￥¥28", "1.234", "1,200", "1000000000", "无")) {
            val value = parse("支付成功 ￥28；交易金额：" + bad)
            assertNull(value.cents)
            assertEquals(AmountIssue.INVALID, value.amountIssue)
        }
        val missing = parse("支付成功；商户：虚构书店")
        assertNull(missing.cents)
        assertNull(missing.amountIssue)
        disk { db ->
            db.observeNotice(notice("支付成功 ￥28；支付金额：29元", 0))
            db.observeNotice(notice("支付成功；支付金额：-10", 1))
        }
        disk { db ->
            assertEquals(setOf("INVALID","DIFFERENT"), db.recentObservations(20).map { it.amountIssue }.toSet())
        }
    }

    @Test fun unidentifiedContradictionKeepsSeparateIdentityThroughReplayAndReopen() {
        val a = notice("支付成功 ￥28；商户：虚构甲店；交易号：TEST-1001", 0)
        val unclear = notice("支付成功 ￥66；商户：虚构乙店", 1)
        val b = notice("支付成功 ￥66；商户：虚构乙店；交易号：TEST-1002", 2)
        lateinit var idA: String
        lateinit var idB: String
        disk { db ->
            idA = db.observeNotice(a)
            idB = db.observeNotice(unclear)
            assertNotEquals(idA, idB)
            assertNull(db.recentObservations(8).single { it.id == idB }.businessKey)
        }
        disk { db -> assertEquals(idB, db.observeNotice(b)) }
        disk { db ->
            assertEquals(idB, db.observeNotice(unclear))
            assertEquals(idA, db.observeNotice(a))
            assertEquals(idB, db.observeNotice(b))
            val rows = db.recentObservations(8)
            assertEquals(2, rows.size)
            val first = rows.single { it.id == idA }
            assertEquals(listOf(2800L,"虚构甲店","1001",1),listOf(first.cents,first.merchant,first.numberTail,first.revision))
            val second = rows.single { it.id == idB }
            assertEquals(listOf(6600L,"虚构乙店","1002",2),listOf(second.cents,second.merchant,second.numberTail,second.revision))
        }
    }

    @Test fun matchingShopAndAmountDoNotAssignAnUnconfirmedFundingHint() {
        val unknown = notice("支付成功 ￥28；商户：虚构甲店；付款方式：虚构银行 尾号 1234", 0)
        val numbered = notice("支付成功 ￥28；商户：虚构甲店；交易号：TEST-4101", 1)
        lateinit var pendingId: String
        lateinit var numberedId: String
        disk { db -> pendingId = db.observeNotice(unknown) }
        disk { db ->
            numberedId = db.observeNotice(numbered)
            assertNotEquals(pendingId, numberedId)
        }
        disk { db ->
            assertEquals(pendingId, db.observeNotice(unknown))
            assertEquals(numberedId, db.observeNotice(numbered))
            val rows = db.recentObservations(8)
            assertEquals(2, rows.size)
            val pending = rows.single { it.id == pendingId }
            assertNull(pending.businessKey)
            assertEquals("虚构银行 尾号 1234", pending.fundingHint)
            assertNull(rows.single { it.id == numberedId }.fundingHint)
        }
    }

    @Test fun explicitConflictPreservesBothObservationsAndRefundCanChangeAmount() {
        val paid = notice("支付成功 ￥28；商户：虚构书店；支付渠道：支付宝；交易号：TEST-2001", 0)
        val supplement = notice("交易号：TEST-2001；付款方式：虚构银行 尾号 1234", 1).copy(slot="fictional-second-slot")
        val conflict = notice("支付成功 ￥29；交易号：TEST-2001", 2)
        disk { db ->
            val id = db.observeNotice(paid)
            assertEquals(id,db.observeNotice(supplement))
            val row = db.recentObservations(10).single()
            assertEquals(paid.slot, row.slot)
            assertEquals(supplement.slot, row.lastSlot)
            assertEquals(listOf(2800L,"虚构书店","支付宝","虚构银行 尾号 1234","PAID"),
                listOf(row.cents,row.merchant,row.channel,row.fundingHint,row.status))
            assertNotEquals(id,db.observeNotice(conflict))
        }
        disk { db ->
            db.observeNotice(conflict)
            val rows = db.recentObservations(10)
            assertEquals(setOf(2800L,2900L), rows.map { it.cents }.toSet())
            assertTrue(rows.all { it.conflictingEvidence })
            val purchase = notice("支付成功 ￥100；交易号：TEST-3000", 3)
            val refund = notice("退款到账；交易号：TEST-3000", 5)
            val id = db.observeNotice(purchase)
            assertEquals(id,db.observeNotice(refund))
            assertNull(db.recentObservations(10).single { it.id == id }.cents)
            val updated = notice("退款到账；退款金额：3元；交易号：TEST-3000", 6)
            assertEquals(id,db.observeNotice(updated))
            assertEquals(id,db.observeNotice(purchase))
            assertEquals(id,db.observeNotice(purchase.copy(posted=start+4)))
            val final = db.recentObservations(10).single { it.id == id }
            assertEquals(300L,final.cents)
            assertEquals("REFUNDED",final.status)
            val awaiting = notice("退款尚未到账；交易号：TEST-3000", 7)
            val pendingId = db.observeNotice(awaiting)
            assertNotEquals(id, pendingId)
            assertEquals("UNKNOWN",db.recentObservations(10).single { it.id == pendingId }.status)
            assertEquals("REFUNDED",db.recentObservations(10).single { it.id == id }.status)
        }
    }
}
