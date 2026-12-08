package local.youyu.xiaozhang

import android.Manifest
import androidx.compose.ui.graphics.toArgb
import android.app.NotificationManager
import android.app.Notification
import android.content.ComponentName
import android.os.Looper
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.platform.WechatReceiptService
import local.youyu.xiaozhang.platform.sendSample
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.ui.sampleSnapshot
import local.youyu.xiaozhang.ui.sampleOutcome
import local.youyu.xiaozhang.ui.observationSummary
import local.youyu.xiaozhang.ui.latestCaptureLabel
import local.youyu.xiaozhang.ui.FusionAccent
import local.youyu.xiaozhang.ui.LunarCalendar
import local.youyu.xiaozhang.ui.UiPreferencesState
import local.youyu.xiaozhang.vault.resolveVaultPalette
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

/** Regression coverage for the V61 audit with a fresh fictional ledger per test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class V62RegressionTest {
    private val app get() = RuntimeEnvironment.getApplication() as YouyuApplication
    private val main get() = shadowOf(Looper.getMainLooper())

    private fun <T> db(block: (Ledger) -> T): T {
        val job = FutureTask(Callable { app.ledger.initialize(); block(app.ledger) })
        Thread(job).start()
        return job.get(20, TimeUnit.SECONDS)
    }

    private fun flush(owner: Any, field: String) {
        val queue = ReflectionHelpers.getField<ExecutorService>(owner, field)
        queue.submit {}.get(20, TimeUnit.SECONDS)
    }

    private fun currentPopup(): ViewGroup? = ReflectionHelpers.getField(app.overlayPopup, "currentView")
    private fun labels(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun linkedOverRefundIsRejectedAtomically() = db { shared ->
        var at = System.currentTimeMillis()
        val ledger = Ledger(shared.db) { at }
        val cash = ledger.saveAccount(null, "虚构现金", "现金", "", 10000)
        val cat = ledger.view().categoryChoices(DAILY, Direction.EXPENSE).first().id
        at += 1000
        ledger.save("sale", 0, Draft(DAILY, Direction.EXPENSE, cat, cash, 1000, at))
        at += 1000
        assertThrows(IllegalArgumentException::class.java) { ledger.save("refund", 0, Draft(DAILY, Direction.REFUND, cat, cash, 1001, at, original = "sale")) }
        val view = ledger.view()
        assertEquals(9000L, view.balances[cash])
        assertEquals(1000L, periodTotals(view.entries).net)
        assertNull(ledger.dao.latest("refund"))
    }

    @Test fun diagnosticSampleCreatesOnlyAnObservation() {
        val capture = app.recognition
        val listener = ComponentName(app, DemoNotificationListener::class.java)
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", listener.flattenToString())
        capture.enable(true)
        capture.allow(PaymentSource.SAMPLE, true)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val start = System.currentTimeMillis() - 6000
        db { it.observeNotice(fixturePayment(start)) }
        fun deliver(number: Int, offset: Long): String {
            assertTrue(sendSample(app, number == 2))
            val before = capture.diagnostics.samples.value.getValue(number)
            assertFalse(before.received)
            assertTrue(sampleOutcome(before, null).contains("等待系统回调"))
            val sample = app.getSystemService(NotificationManager::class.java).activeNotifications.single { it.id == 502 + number }
            val now = start + offset
            capture.posted(StatusBarNotification(app.packageName, app.packageName, sample.id, sample.tag,
                android.os.Process.myUid(), android.os.Process.myPid(), 0, sample.notification.apply { `when` = now },
                android.os.Process.myUserHandle(), now))
            flush(capture, "worker")
            val attempts = capture.diagnostics.samples.value
            val current = attempts.getValue(number)
            assertTrue(current.received)
            return db { sampleOutcome(current, it.sampleSnapshot(attempts).work.getValue(requireNotNull(current.workId))) }
        }
        assertEquals("已生成测试观察", deliver(1, 1000))
        assertEquals("已去重，沿用原测试观察", deliver(1, 2000))
        assertEquals("已生成测试观察", deliver(2, 3000))
        assertEquals(mapOf(1 to 2, 2 to 1), capture.diagnostics.sampleCallbacks.value)
        db { ledger ->
            val rows = ledger.dao.diagnosticObservations(0)
            assertEquals(2, rows.size)
            assertEquals(2, rows.map { it.businessKey }.distinct().size)
            assertTrue(ledger.view().entries.isEmpty())
            val business = ledger.dao.businessObservations(0, 1).single()
            assertEquals("WECHAT", business.source)
            assertTrue(ledger.dao.businessWork(0, 1).isEmpty())
            val summary = ledger.observationSummary(ledger.view())
            assertEquals(1, summary.pending)
            assertEquals(1, summary.total)
            assertEquals(latestCaptureLabel(listOf(business), emptyList()), summary.lastCapture)
        }
    }


    @Test fun receiptOverlayOffersUndoOnlyForNewIncome() {
        val at = System.currentTimeMillis() - 60000
        val key = externalKey(StatementSource.WECHAT, "TEST-V61-123456")
        val imported = db { ledger ->
            val amount = 1234L
            val row = FileEntry(2, key, Direction.INCOME, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDateTime(),
                amount, "", "", "微信", 0, "成功", "收入")
            val file = StatementFile(StatementSource.WECHAT, fileHash(key.toByteArray()), "csv", "fixture", listOf(row), emptyList())
            ledger.confirmImport("fixture-import", file, emptyMap(), ledger.view().previewImport(file, DAILY, emptyMap()))
            ledger.view().entries.single().ticketId
        }
        ShadowSettings.setCanDrawOverlays(true)
        UiPreferencesState(app).updateEcoOverlayEnabled(true)
        val component = ComponentName(app, WechatReceiptService::class.java)
        Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, component.flattenToString())
        val capture = app.recognition
        capture.enable(true)
        capture.allow(PaymentSource.WECHAT, true)
        capture.enableReceiptPages(true)
        capture.pageConnection(true)
        capture.receivedPage(requireNotNull(capture.receiptPermission()), "opening", ReceivedTransfer(1234, at, key), at + 60000)
        flush(capture, "worker")
        flush(app.overlayPopup, "io")
        main.idle()
        assertNull(currentPopup())
        db { ledger -> assertNull(ledger.dao.latest(imported).deletedAt) }
        val secondKey = externalKey(StatementSource.WECHAT, "TEST-V62-654321")
        capture.receivedPage(requireNotNull(capture.receiptPermission()), "new", ReceivedTransfer(1250, at, secondKey), at + 60001)
        flush(capture, "worker")
        flush(app.overlayPopup, "io")
        main.idle()
        val undo = labels(requireNotNull(currentPopup())).single { it.text == "撤销入账" }
        assertTrue(undo.performClick())
        flush(app.overlayPopup, "io")
        db { ledger ->
            assertNull(ledger.dao.latest(imported).deletedAt)
            assertNotNull(ledger.view().entries.single { it.cents == 1250L }.deletedAt)
        }
    }

    @Test fun touchingNonButtonAreaRestartsOverlayExpiry() {
        ShadowSettings.setCanDrawOverlays(true)
        assertTrue(app.overlayPopup.showPreview())
        flush(app.overlayPopup, "io")
        main.idle()
        val root = requireNotNull(currentPopup())
        val card = root.getChildAt(0)
        val down = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_DOWN, 1f, 1f, 0)
        try { assertTrue(card.dispatchTouchEvent(down)) } finally { down.recycle() }
        val up = MotionEvent.obtain(0L, 1L, MotionEvent.ACTION_UP, 1f, 1f, 0)
        try { card.dispatchTouchEvent(up) } finally { up.recycle() }
        main.idleFor(Duration.ofSeconds(11))
        assertNull(currentPopup())
    }

    @Test fun vaultReadsMainAccentSelection() {
        val prefs = UiPreferencesState(app)
        for (accent in FusionAccent.entries) {
            prefs.selectAccent(accent)
            assertEquals(accent, UiPreferencesState(app).accent)
            assertEquals(accent.lightAccent.toArgb(), resolveVaultPalette(app, PortableSettings(appearance="Light")).accent)
            assertEquals(accent.darkAccent.toArgb(), resolveVaultPalette(app, PortableSettings(appearance="Dark")).accent)
        }
    }

    @Test fun lunarLabelAfterLeapMonthShowsMidAutumn() {
        val actual = LunarCalendar.labelOf(LocalDate.of(2025, 10, 6)).text
        println("2025-10-06 label = $actual")
        assertEquals("中秋", actual)
        assertEquals("闰六月", LunarCalendar.labelOf(LocalDate.of(2025,7,25)).text)
        assertEquals("七月", LunarCalendar.labelOf(LocalDate.of(2025,8,23)).text)
    }

    @Test fun disabledAutoRecordingKeepsObservationWithoutPosting() {
        val prefs = UiPreferencesState(app)
        prefs.updateEcoAutoRecordNotice(false)
        prefs.updateEcoBookingBanner(false)
        val capture = app.recognition
        val source = PaymentSource.ALIPAY
        val component = ComponentName(app, DemoNotificationListener::class.java)
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", component.flattenToString())
        capture.enable(true)
        capture.allow(source, true)
        val now = System.currentTimeMillis()
        val payload = Notification.Builder(app, "fixture").setContentTitle("支付助手")
            .setContentText("支付成功 ¥12.30；商家：虚构书店；交易号：BOOK-7101").setWhen(now).build()
        val pkg = source.packages.single()
        capture.posted(StatusBarNotification(pkg, pkg, 11, null, 10000, 1, 0, payload, android.os.Process.myUserHandle(), now))
        flush(capture, "worker")
        db { ledger ->
            val state = ledger.view()
            assertTrue(state.entries.isEmpty())
            assertEquals(1230L, state.notices.single().cents)
            assertNull(state.bookingHint)
        }
        prefs.updateEcoAutoRecordNotice(true)
        val next = Notification.Builder(app, "fixture").setContentTitle("支付助手")
            .setContentText("支付成功 ¥15.20；商家：虚构书店；交易号：BOOK-7102").setWhen(now + 1000).build()
        capture.posted(StatusBarNotification(pkg, pkg, 12, null, 10000, 1, 0, next, android.os.Process.myUserHandle(), now + 1000))
        flush(capture, "worker")
        db { ledger ->
            val state = ledger.view()
            assertEquals(1520L, state.entries.single().cents)
            assertEquals(2, state.notices.size)
            assertNull(state.bookingHint)
        }
    }

    @Test fun calendarMarksRoundTripWithPlansAndSurviveLegacyRestore() {
        val day = LocalDate.now()
        val title = "审查专用纪念日"
        db { ledger ->
            val dao = ledger.db.plans()
            dao.saveMark(PlanDao.Mark().also { it.day = day.toEpochDay(); it.title = title; it.icon = PlanDao.MarkIcon.Gift })
            app.plans.add(day, "审查专用单日计划", false)
            val selected = BackupModule.entries.toSet() - BackupModule.VAULT
            val doc = LedgerBackup.export(ledger, selected)
            val bytes = LedgerBackup.encrypt(doc, "fixture-pass-123".toCharArray())
            val plain = LedgerBackup.decrypt(bytes, "fixture-pass-123".toCharArray())
            assertTrue(plain.getJSONObject("modules").getJSONObject("plans").toString().contains("审查专用单日计划"))
            val planDoc = plain.getJSONObject("modules").getJSONObject("plans")
            assertEquals(title, planDoc.getJSONArray("calendarMarks").getJSONObject(0).getString("title"))
            dao.deleteMark(day.toEpochDay())
            ledger.atomic { LedgerBackup.restoreRows(ledger, null, 12, planDoc) }
            assertEquals(PlanDao.MarkIcon.Gift, dao.marks().single().icon)
            assertEquals(title, dao.marks().single().title)
            val marks = planDoc.getJSONArray("calendarMarks")
            marks.getJSONObject(0).put("icon", "invalid")
            assertThrows(IllegalArgumentException::class.java) {
                ledger.atomic { LedgerBackup.restoreRows(ledger, null, 12, planDoc) }
            }
            assertEquals(PlanDao.MarkIcon.Gift, dao.marks().single().icon)
            planDoc.remove("calendarMarks")
            ledger.atomic { LedgerBackup.restoreRows(ledger, null, 11, planDoc) }
            assertEquals(title, dao.marks().single().title)
            planDoc.put("calendarMarks", org.json.JSONArray())
            ledger.atomic { LedgerBackup.restoreRows(ledger, null, 12, planDoc) }
            assertTrue(dao.marks().isEmpty())
        }
    }

    @Test fun schema26ImportsV61CalendarMarksExactlyOnce() {
        val name = "personal-ledger.db"
        app.getSharedPreferences("youyu-ui-prefs", 0).edit()
            .putString("dayMarks", """{"2026-12-05":{"t":"房租日","i":"Card"}}""").commit()
        val file = app.getDatabasePath(name)
        file.parentFile!!.mkdirs()
        val schema = org.json.JSONObject(java.io.File("schemas/local.youyu.xiaozhang.store.LedgerDb/26.json").readText()).getJSONObject("database")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(file,null).use { old ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                fun ddl(sql: String) = old.execSQL(sql.replace("$"+"{TABLE_NAME}",entity.getString("tableName")))
                ddl(entity.getString("createSql"))
                entity.optJSONArray("indices")?.let { indices ->
                    for (j in 0 until indices.length()) ddl(indices.getJSONObject(j).getString("createSql"))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
            old.version = 26
        }
        val check = FutureTask(Callable {
            val opened = Ledger.open(app, name)
            try {
                val mark = opened.plans().marks().single()
                assertEquals(LocalDate.parse("2026-12-05").toEpochDay(), mark.day)
                assertEquals("房租日", mark.title)
                assertEquals(PlanDao.MarkIcon.Card, mark.icon)
                opened.plans().deleteMark(mark.day)
            } finally { opened.close() }
            val reopened = Ledger.open(app, name)
            try { assertTrue(reopened.plans().marks().isEmpty()) } finally { reopened.close() }
        })
        Thread(check).start()
        check.get(20,TimeUnit.SECONDS)
    }

    @Test fun staleBatchRollsBackEarlierDeletes() = db { ledger ->
        val cat = ledger.view().categoryChoices(DAILY, Direction.EXPENSE).first().id
        val draft = Draft(DAILY, Direction.EXPENSE, cat, null, 100, System.currentTimeMillis())
        ledger.save("first", 0, draft)
        ledger.save("second", 0, draft)
        val selected = listOf(ledger.dao.latest("first"), ledger.dao.latest("second"))
        ledger.save("second", 1, draft.copy(memo="edited"))
        assertThrows(IllegalArgumentException::class.java) { ledger.recycleBills(selected) }
        assertEquals(1, ledger.dao.latest("first").version)
        assertNull(ledger.dao.latest("first").deletedAt)
    }

    @Test fun longRangeIncludesSpendingAfterDayThirtyOne() {
        val row = LedgerDb.Revision().apply { day="2026-02-01"; direction="EXPENSE"; cents=850; categoryId="test" }
        val points = local.youyu.xiaozhang.ui.rangeTrend(listOf(row), LocalDate.parse("2026-01-01"), LocalDate.parse("2026-02-15"))
        assertEquals(850L, points.sumOf { it.net })
        assertTrue(points.size <= 31)
        assertTrue(points.last().label.contains("2026-02-15"))
    }
}
