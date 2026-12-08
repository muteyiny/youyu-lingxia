package local.youyu.xiaozhang

import android.Manifest
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.time.LocalDate
import java.time.LocalTime
import local.youyu.xiaozhang.platform.PlanReminders
import local.youyu.xiaozhang.platform.PlanWidgetProvider
import local.youyu.xiaozhang.store.LedgerBackup
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = PlanReminderApp::class, qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanPrivacyTest : FileUiActions() {
    @Test fun restoringSameIdsAndMinutesInvalidatesThePreviousAlarm() {
        val app = RuntimeEnvironment.getApplication() as PlanReminderApp
        val manager = app.getSystemService(NotificationManager::class.java)
        val alarms = app.getSystemService(AlarmManager::class.java)
        val day = LocalDate.now(app.clock)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        fun currentAlarm() = shadowOf(alarms).scheduledAlarms.map { shadowOf(it.operation).savedIntent }
            .single { it.action == PlanReminders.ACTION }.let { Intent(it) }
        fun deliver(intent: Intent) {
            val finished = CountDownLatch(1)
            PlanReminders.receive(app, intent, finished::countDown)
            assertTrue(finished.await(15, TimeUnit.SECONDS))
            assertNull(PlanReminders.lastError.value)
        }
        onDisk {
            app.ledger.initialize()
            app.plans.add(day, "旧第一条", false, LocalTime.of(8, 2))
            app.plans.add(day, "旧第二条", false, LocalTime.of(8, 5))
        }
        val first = currentAlarm()
        app.instant = app.instant.plusSeconds(120)
        deliver(first)
        val original = currentAlarm()
        assertEquals("plan:1:482", manager.activeNotifications.single().tag)
        onDisk {
            val snapshot = LedgerBackup.manifest(app.ledger)
            snapshot.getJSONArray("planItems").getJSONObject(1).put("title", "同号新第二条")
            LedgerBackup.restore(app.ledger, snapshot)
            PlanReminders.afterRestore(app)
            assertNull(PlanReminders.lastError.value)
        }
        assertTrue(manager.activeNotifications.isEmpty())
        val replacement = currentAlarm()
        assertEquals(original.getLongExtra(PlanReminders.EXTRA_AT, -1), replacement.getLongExtra(PlanReminders.EXTRA_AT, -2))
        app.instant = app.instant.plusSeconds(180)
        deliver(original)
        assertTrue(manager.activeNotifications.isEmpty())
        deliver(replacement)
        assertEquals("plan:2:485", manager.activeNotifications.single().tag)
        onDisk {
            val db = app.ledger.db
            val file = File(requireNotNull(db.openHelper.writableDatabase.path))
            db.close()
            val output = File("build/reports/p6-privacy-implementation").apply { mkdirs() }
            file.copyTo(File(output, "restored-alarm.db"), overwrite = true)
        }
    }

    @Test fun fullVisibilityAndRelockKeepOnlyTypeAndClickOpensLedger() {
        val app = RuntimeEnvironment.getApplication() as PlanReminderApp
        val manager = app.getSystemService(NotificationManager::class.java)
        val guard = app.getSystemService(KeyguardManager::class.java)
        val title = "松岚诊所复查 · 虚构费用 432.19"
        val trace = JSONArray()
        val output = File("build/reports/p6-privacy-implementation").apply { mkdirs() }
        Settings.Secure.putInt(app.contentResolver, "lock_screen_show_notifications", 1)
        Settings.Secure.putInt(app.contentResolver, "lock_screen_allow_private_notifications", 1)
        shadowOf(guard).setKeyguardLocked(false)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val day = LocalDate.now(app.clock)
        onDisk {
            app.plans.add(day, title, false, LocalTime.of(8, 5))
            app.instant = app.instant.plusSeconds(300)
            PlanReminders.fire(app, app.instant.toEpochMilli())
        }

        fun read(stage: String): Notification {
            val notice = manager.activeNotifications.single { it.tag == "plan:1:485" }.notification
            for (version in listOf(notice, notice.publicVersion)) {
                assertEquals("计划提醒", version.extras.getCharSequence(Notification.EXTRA_TITLE))
                assertNull(version.extras.getCharSequence(Notification.EXTRA_TEXT))
                assertNull(version.tickerText)
                assertNull(version.contentView)
                assertNull(version.bigContentView)
                val strings = version.extras.keySet().mapNotNull { version.extras.get(it) as? CharSequence }
                assertEquals(listOf("计划提醒"), strings.map { it.toString() })
                val open = shadowOf(version.contentIntent).savedIntent
                assertEquals(MainActivity::class.java.name, open.component?.className)
                assertNull(open.data)
                assertNull(open.extras)
            }
            trace.put(JSONObject().put("stage", stage).put("locked", guard.isKeyguardLocked)
                .put("ordinaryTitle", notice.extras.getString(Notification.EXTRA_TITLE))
                .put("publicTitle", notice.publicVersion.extras.getString(Notification.EXTRA_TITLE))
                .put("ordinaryText", notice.extras.getCharSequence(Notification.EXTRA_TEXT) ?: JSONObject.NULL)
                .put("publicText", notice.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT) ?: JSONObject.NULL))
            return notice
        }
        read("允许锁屏显示全部，解锁时发布")
        shadowOf(guard).setKeyguardLocked(true)
        read("同一条系统通知随后锁屏")
        val old = Notification.Builder(app, PlanReminders.CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("计划提醒").setContentText(title).setOnlyAlertOnce(true).build()
        manager.notify("plan:1:485", 1, old)
        onDisk { PlanReminders.sync(app) }
        val redacted = read("协调仍在栏中的旧版通知")
        val open = shadowOf(redacted.contentIntent).savedIntent
        shadowOf(guard).setKeyguardLocked(false)
        redacted.contentIntent.send()
        assertEquals(open.component, shadowOf(app).nextStartedActivity.component)
        ActivityScenario.launch<MainActivity>(Intent(open).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
            waitFor("日常账本")
            tab("计划")
            waitFor(title)
            File(output, "after-open.txt").writeText(ui.onAllNodes(isRoot()).printToString(maxDepth = 75))
        }
        val receiver = app.packageManager.getReceiverInfo(ComponentName(app, PlanWidgetProvider::class.java),
            PackageManager.GET_META_DATA)
        app.resources.getXml(receiver.metaData.getInt("android.appwidget.provider")).use { parser ->
            while (parser.next() != XmlPullParser.START_TAG) { /* Find appwidget-provider. */ }
            assertEquals(AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
                parser.getAttributeIntValue("http://schemas.android.com/apk/res/android", "widgetCategory", 0))
        }
        onDisk {
            val db = app.ledger.db
            db.openHelper.readableDatabase.query("SELECT itemId, minute FROM plan_reminder_receipts").use {
                assertTrue(it.moveToFirst()); assertEquals(1L, it.getLong(0)); assertEquals(485, it.getInt(1))
                assertFalse(it.moveToNext())
            }
            val file = File(requireNotNull(db.openHelper.writableDatabase.path))
            db.close()
            file.copyTo(File(output, "privacy.db"), overwrite = true)
        }
        File(output, "notifications.json").writeText(trace.toString(2))
    }
}