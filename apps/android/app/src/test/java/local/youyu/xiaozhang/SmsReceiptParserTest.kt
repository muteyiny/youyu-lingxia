package local.youyu.xiaozhang

import android.Manifest
import android.os.Looper
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SmsReceiptParserTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val now = System.currentTimeMillis()

    private fun <T> db(block: (Ledger) -> T): T {
        val job = FutureTask(Callable { app.ledger.initialize(); block(app.ledger) })
        Thread(job).start()
        return job.get(20, TimeUnit.SECONDS)
    }

    private fun flush(owner: Any, field: String) {
        val queue = ReflectionHelpers.getField<ExecutorService>(owner, field)
        queue.submit {}.get(20, TimeUnit.SECONDS)
    }

    @Test fun parsesMainstreamBankExpenseIncomeRefundAndRepaymentSms() {
        // 1. 招商银行消费 + 商户 + 余额剥离
        val cmb = SmsReceiptParser.inspect(
            "95555",
            "【招商银行】您账户8842于12月04日18:30在星巴克消费人民币38.50元，余额1234.50元。",
            now,
        )!!
        assertEquals("招商银行", cmb.bank)
        assertEquals("8842", cmb.cardTail)
        assertEquals(3850L, cmb.cents)
        assertEquals(PaymentState.PAID, cmb.payment.state)
        assertEquals(NoticeStage.PAYMENT, cmb.payment.stage)
        assertEquals("招商银行 尾号 8842", cmb.payment.fundingHint)
        assertEquals("星巴克", cmb.merchant)

        // 2. 工商银行快捷支付（无括号签名，仅凭发件号码 95588）
        val icbc = SmsReceiptParser.inspect(
            "95588",
            "您尾号1234卡12月4日12:05快捷支付(微信支付)支出18.80元，余额500.00元。",
            now + 1,
        )!!
        assertEquals("工商银行", icbc.bank)
        assertEquals("1234", icbc.cardTail)
        assertEquals(1880L, icbc.cents)
        assertEquals(PaymentState.PAID, icbc.payment.state)
        assertEquals("微信支付", icbc.merchant)

        // 3. 建设银行工资入账（含千分位逗号）
        val ccb = SmsReceiptParser.inspect(
            "95533",
            "您尾号5678的储蓄卡账户12月04日09:00工资入账收入人民币12,500.00元，活期余额25,000.00元。[建设银行]",
            now + 2,
        )!!
        assertEquals("建设银行", ccb.bank)
        assertEquals("5678", ccb.cardTail)
        assertEquals(1250000L, ccb.cents)
        assertEquals(PaymentState.RECEIVED, ccb.payment.state)
        assertEquals(NoticeStage.INCOME, ccb.payment.stage)
        assertEquals("建设银行 尾号 5678", ccb.payment.fundingHint)

        // 4. 农业银行网银转出（带负号无“元”）
        val abc = SmsReceiptParser.inspect(
            "1069095599",
            "【中国农业银行】您尾号4321账户于12月04日14:20完成一笔网银转出交易人民币-200.00，余额1800.00。",
            now + 3,
        )!!
        assertEquals("农业银行", abc.bank)
        assertEquals(20000L, abc.cents)
        assertEquals(PaymentState.PAID, abc.payment.state)

        // 5. 支付宝转入到银行卡（不得因“支付宝”三字含“支付”误判冲突）
        val alipayIn = SmsReceiptParser.inspect(
            "95511",
            "【平安银行】您尾号3310账户12月04日10:15支付宝转入人民币660.00元，当前余额3660.00元。",
            now + 4,
        )!!
        assertEquals("平安银行", alipayIn.bank)
        assertEquals(66000L, alipayIn.cents)
        assertEquals(PaymentState.RECEIVED, alipayIn.payment.state)
        assertEquals(NoticeStage.INCOME, alipayIn.payment.stage)

        // 6. 信用卡退货入账 -> 归类为 REFUND（不误判为普通收入）
        val refund = SmsReceiptParser.inspect(
            "95561",
            "【兴业银行】您尾号9900信用卡于12月04日退货入账人民币49.90元，可用额度12049.90元。",
            now + 5,
        )!!
        assertEquals("兴业银行", refund.bank)
        assertEquals(4990L, refund.cents)
        assertEquals(PaymentState.REFUNDED, refund.payment.state)
        assertEquals(NoticeStage.REFUND, refund.payment.stage)

        // 7. 信用卡成功还款 -> 归类为 REPAYMENT
        val repay = SmsReceiptParser.inspect(
            "95559",
            "【交通银行】您尾号6677的信用卡已于12月04日成功还款人民币1,500.00元，当前可用额度20000.00元。",
            now + 6,
        )!!
        assertEquals("交通银行", repay.bank)
        assertEquals(150000L, repay.cents)
        assertEquals(PaymentState.REPAID, repay.payment.state)
        assertEquals(NoticeStage.REPAYMENT, repay.payment.stage)

        // 8. 浦发银行 POS 消费
        val spdb = SmsReceiptParser.inspect(
            "95528",
            "【浦发银行】您尾号7788卡于12月4日19:12在盒马鲜生POS消费68.9元，当前余额931.1元。",
            now + 7,
        )!!
        assertEquals("浦发银行", spdb.bank)
        assertEquals(6890L, spdb.cents)
        assertEquals("盒马鲜生", spdb.merchant)
    }

    @Test fun strictlyRejectsOtpSpamForeignCurrencyPersonalChatAndAmbiguousSms() {
        // 验证码强拒绝
        assertNull(SmsReceiptParser.parse("95555", "【招商银行】验证码382910，您正在消费38.50元，请勿告知他人。", now))
        assertNull(SmsReceiptParser.parse("95588", "【工商银行】动态密码662109，用于尾号1234卡支付100.00元，切勿泄露。", now))
        // 营销与账单提醒强拒绝
        assertNull(SmsReceiptParser.parse("95555", "【招商银行】您尾号8842卡本期账单应还金额1200.00元，最低还款120.00元，回T退订。", now))
        assertNull(SmsReceiptParser.parse("95533", "【建设银行】邀您体验分期，最高可借200000元，消费立减20元，退订回TD。", now))
        assertNull(SmsReceiptParser.parse("95555", "【招商银行】您尾号8842卡消费50.00元交易失败，余额不足。", now))
        // 外币拒绝
        assertNull(SmsReceiptParser.parse("95566", "【中国银行】您尾号9012信用卡消费USD 19.99，可用额度10000元。", now))
        assertNull(SmsReceiptParser.parse("95555", "【招商银行】您尾号8842卡消费港币120.00元，可用额度9800元。", now))
        // 普通私人聊天拒绝
        assertNull(SmsReceiptParser.parse("13800138000", "今天在星巴克消费38.50元，一会儿转给你。", now))
        // 多交易金额歧义拒绝
        assertNull(SmsReceiptParser.parse("95555", "【招商银行】您尾号8842卡消费38.50元，另扣手续费2.00元，余额1000.00元。", now))
    }

    @Test fun endToEndSmsGatingDeduplicationAndAutoBookingWorkWithoutNotificationAccess() {
        val capture = app.recognition
        // 刻意不授予通知使用权，验证银行动账短信独立运行！
        assertFalse(capture.hasAccess())

        val expenseSms = "【招商银行】您尾号8842的储蓄卡于12月04日18:30在星巴克消费人民币38.50元，余额1234.50元。"
        val incomeSms = "【建设银行】您尾号5678的储蓄卡账户12月04日09:00工资入账收入人民币12,500.00元，活期余额25,000.00元。"

        val expense = requireNotNull(SmsReceiptParser.parseToDelivery("95555", expenseSms, now))
        val income = requireNotNull(SmsReceiptParser.parseToDelivery("95533", incomeSms, now + 5000))
        val finished = java.util.concurrent.atomic.AtomicInteger()
        // 未开启总开关 / 短信开关 / 权限时全部拦截
        capture.receivedSms(listOf(expense)) { finished.incrementAndGet() }
        flush(capture, "worker")
        db { ledger -> assertTrue(ledger.view().entries.isEmpty()) }

        // 开启总开关 + 短信开关 + RECEIVE_SMS 权限
        shadowOf(app).grantPermissions(Manifest.permission.RECEIVE_SMS)
        ShadowSettings.setCanDrawOverlays(false)
        capture.enable(true)
        capture.enableSms(true)
        capture.refreshAccess()
        assertTrue(capture.hasSmsAccess())
        assertTrue(capture.isSmsEnabled())

        // 投递同一条支出短信两次（模拟重复广播）-> 仅生成 1 笔支出，不重复入账，且账户保持待确认
        capture.receivedSms(listOf(expense)) { finished.incrementAndGet() }
        // 同批投递重复支出和另一发件人的工资收入。
        capture.receivedSms(listOf(expense, income)) { finished.incrementAndGet() }
        flush(capture, "worker")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(3, finished.get())

        db { ledger ->
            val view = ledger.view()
            assertEquals(2, view.entries.size)
            val exp = view.entries.single { it.type == Direction.EXPENSE }
            val inc = view.entries.single { it.type == Direction.INCOME }
            assertEquals(3850L, exp.cents)
            assertEquals("星巴克", exp.merchant)
            assertNull(exp.accountId) // 未知卡绝不猜测绑定
            assertEquals(1250000L, inc.cents)
            assertNull(inc.accountId)
            val obs = ledger.recentObservations(10)
            assertEquals(2, obs.size)
            assertTrue(obs.all { it.source == PaymentSource.BANK_SMS.name })
            assertTrue(obs.any { it.fundingHint == "招商银行 尾号 8842" })
            assertTrue(obs.any { it.fundingHint == "建设银行 尾号 5678" })
        }
    }
}
