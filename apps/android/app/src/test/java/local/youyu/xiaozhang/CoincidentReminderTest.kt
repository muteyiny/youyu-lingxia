package local.youyu.xiaozhang

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import java.io.File
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import local.youyu.xiaozhang.platform.CreditReminders
import local.youyu.xiaozhang.store.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CoincidentReminderTest {
    private class Scenario(val app: Application, val name: String) {
        val zone = ZoneId.of("Asia/Shanghai")
        val at = Instant.parse("2027-02-20T01:00:00Z")
        val march = Instant.parse("2027-03-20T01:00:00Z")
        val late = at.plusSeconds(60)
        private fun open() = Ledger(Ledger.open(app, "$name.db")) { 1000L }
        var store = open()
        private val alarms = app.getSystemService(AlarmManager::class.java)
        val notices = app.getSystemService(NotificationManager::class.java)
        private val trace = JSONArray()
        val a: String
        val b: String
        val cash: String

        init {
            store.initialize()
            cash = store.saveAccount(null, "钱包", "现金", "", 40000)
            a = purchase("A", 2, "28,0")
            b = purchase("B", 1, "0")
            sync(at.minusSeconds(60))
            assertTrue(app.getDatabasePath("$name.db").length() > 0)
            assertEquals(at, next(a))
            assertEquals(at, next(b))
            record("08:59 注册")
        }

        private fun purchase(label: String, count: Int, leads: String): String {
            val card = store.saveAccount(null, label, "信用卡", "", 0)
            val rule = defaultBilling(card).apply {
                statementNumber = 1
                dueNumber = 20
                monthOffset = 0
                leadDays = leads
            }
            store.saveBilling(rule)
            val month = YearMonth.of(2027, 2)
            val category = store.dao.categories().first { it.bookId == DAILY && it.direction == "EXPENSE" }.id
            val cents = count * 10000L
            val draft = Draft(DAILY, Direction.EXPENSE, category, card, cents, 2000, month.atDay(1))
            store.save("purchase-$label", 0, draft, schedule = scheduleTerms(cents, count, 0, month, rule))
            return card
        }

        fun settle(number: Int) {
            val repayment = Draft(DAILY, Direction.REPAYMENT, null, cash, 10000, 3000,
                at.atZone(zone).toLocalDate(), otherAccount = a)
            store.save("settle", 0, repayment, shares = listOf(share(TermId("purchase-A", number), 10000, 0)))
        }

        fun sync(now: Instant) = CreditReminders.sync(app, store, now, zone)

        private fun alarm(card: String) = shadowOf(alarms).scheduledAlarms.filter {
            shadowOf(it.operation).savedIntent.data?.lastPathSegment == card
        }.also { assertTrue("Only one registered alarm per account", it.size <= 1) }.singleOrNull()

        fun next(card: String): Instant? = alarm(card)?.let { Instant.ofEpochMilli(it.triggerAtTime) }

        fun takeAlarm(card: String): String {
            val operation = requireNotNull(requireNotNull(alarm(card)).operation)
            val token = requireNotNull(shadowOf(operation).savedIntent.getStringExtra("slot"))
            alarms.cancel(operation) // The framework removes a one-shot alarm when it dispatches the intent.
            return token
        }

        fun fire(token: String, now: Instant) = CreditReminders.fire(app, store, token, now, zone)

        fun receipts() = store.dao.sentReminders().map {
            (if (it.accountId == a) "A" else "B") + "/" + it.cycle + "/" + it.lead
        }.sorted()

        fun checkNotices(vararg cycles: String) {
            val active = notices.activeNotifications
            assertEquals(cycles.map { "due:" + a + "|" + it }.sorted(), active.map { it.tag }.sorted())
            for (item in active) {
                val notice = item.notification
                assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
                assertEquals("还款提醒", notice.publicVersion.extras.getString(Notification.EXTRA_TITLE))
                assertNull(notice.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
            }
        }

        fun record(stage: String) {
            val objects = JSONArray()
            for (item in notices.activeNotifications.sortedBy { it.tag }) {
                val notice = item.notification
                objects.put(JSONObject().put("cycleTag", item.tag.replace(a, "A").replace(b, "B"))
                    .put("id", item.id).put("visibility", notice.visibility)
                    .put("text", notice.extras.getCharSequence(Notification.EXTRA_TEXT))
                    .put("publicTitle", notice.publicVersion.extras.getCharSequence(Notification.EXTRA_TITLE))
                    .put("publicText", notice.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT) ?: JSONObject.NULL))
            }
            trace.put(JSONObject().put("stage", stage).put("receipts", JSONArray(receipts())).put("notifications", objects)
                .put("nextA", next(a)?.atZone(zone)?.toString() ?: JSONObject.NULL)
                .put("nextB", next(b)?.atZone(zone)?.toString() ?: JSONObject.NULL))
        }

        fun saveTrace() {
            val folder = File("build/reports/r06-overlap").apply { mkdirs() }
            File(folder, "$name.json").writeText(trace.toString(2))
        }

        fun reopen() {
            store.db.close()
            store = open()
        }

        fun replaceRegistrationWithV5Token(): String {
            val legacyToken = a + "|2027-02|0|" + at.toEpochMilli()
            app.getSharedPreferences("credit-reminder-registration", Context.MODE_PRIVATE)
                .edit().putString(a, legacyToken).commit()
            return legacyToken
        }

        fun checkBoth(now: Instant) {
            assertEquals(listOf("A/2027-02/0", "A/2027-03/28"), receipts())
            checkNotices("2027-02", "2027-03")
            assertEquals(march, next(a))
            assertEquals(now, next(b))
        }
    }

    private fun scenario(name: String, work: Scenario.() -> Unit) {
        val app: Application = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val task = FutureTask {
            val test = Scenario(app, name)
            try {
                test.work()
                test.saveTrace()
            } finally {
                test.store.db.close()
            }
        }
        Thread(task).start()
        try { task.get() } catch (error: ExecutionException) { throw error.cause!! }
    }

    @Test fun onTime() = scenario("on-time") {
        fire(takeAlarm(a), at)
        checkBoth(at)
        record("09:00 回调")
    }

    @Test fun lateDuplicateThenReopen() = scenario("delayed") {
        val callback = takeAlarm(a)
        fire(callback, late)
        checkBoth(late)
        record("09:01 回调")
        notices.cancelAll() // A repeated notification would now become visible again.
        fire(callback, late)
        assertEquals(2, receipts().size)
        checkNotices()
        record("用户清掉通知后重复回调")
        reopen()
        sync(late)
        fire(callback, late)
        checkNotices()
        assertEquals(listOf("A/2027-02/0", "A/2027-03/28"), receipts())
        assertEquals(march, next(a))
        assertEquals(late, next(b))
        record("重开文件后再次回调")
        fire(takeAlarm(b), late)
        assertEquals(listOf("A/2027-02/0", "A/2027-03/28", "B/2027-02/0"), receipts())
        assertEquals(march, next(a))
        assertNull(next(b))
        record("B 单独收到回调")
    }

    @Test fun firstCycleSettledWhileDispatchIsPending() = scenario("settled-feb") {
        val pending = takeAlarm(a)
        settle(1)
        sync(at.plusSeconds(30))
        assertEquals(at.plusSeconds(30), next(a))
        fire(pending, late)
        assertEquals(listOf("A/2027-03/28"), receipts())
        checkNotices("2027-03")
        assertEquals(march, next(a))
        assertEquals(late, next(b))
        record("2 月结清且重新登记后，处理原回调")
    }

    @Test fun laterCycleSettledWithoutPriorResync() = scenario("settled-mar") {
        val token = takeAlarm(a)
        settle(2)
        fire(token, late)
        assertEquals(listOf("A/2027-02/0"), receipts())
        checkNotices("2027-02")
        assertNull(next(a))
        assertEquals(late, next(b))
        record("3 月已结清，回调直接读取文件")
    }

    @Test fun disabledAfterRegistration() = scenario("disabled") {
        val token = takeAlarm(a)
        store.saveBilling(store.view().billing(a).apply { reminders = false })
        fire(token, late)
        assertTrue(receipts().isEmpty())
        checkNotices()
        assertNull(next(a))
        assertEquals(late, next(b))
        record("回调前关闭 A")
    }

    @Test fun permissionRevokedAfterRegistration() = scenario("revoked") {
        val token = takeAlarm(a)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        fire(token, late)
        assertTrue(receipts().isEmpty())
        checkNotices()
        assertNull(next(a))
        assertNull(next(b))
        record("回调前撤回系统权限")
    }

    @Test fun resumePendingMarchSlotAfterUpgrade() = scenario("v5-partial") {
        takeAlarm(a)
        val oldToken = replaceRegistrationWithV5Token()
        val february = store.view().reminderSlots(zone, emptyList()).single {
            it.account == a && it.cycle == "2027-02" && it.lead == 0
        }
        assertTrue(store.dao.markSent(february.receipt()) != -1L)
        reopen() // Version 5 persisted February's receipt before advancing the registration.
        sync(late)
        assertEquals(late, next(a))
        val current = takeAlarm(a)
        fire(oldToken, late)
        assertEquals(listOf("A/2027-02/0"), receipts())
        checkNotices()
        fire(current, late)
        assertEquals(listOf("A/2027-02/0", "A/2027-03/28"), receipts())
        checkNotices("2027-03")
        assertEquals(march, next(a))
        assertEquals(late, next(b))
        record("覆盖升级并重开：已有 2 月回执，仅补同刻的 3 月档")
    }

    @Test fun pendingVersionFiveRegistration() = scenario("v5-pending") {
        takeAlarm(a)
        val legacy = replaceRegistrationWithV5Token()
        reopen()
        fire(legacy, late)
        checkBoth(late)
        record("沿用版本 5 的登记与在途 token")
    }
}
