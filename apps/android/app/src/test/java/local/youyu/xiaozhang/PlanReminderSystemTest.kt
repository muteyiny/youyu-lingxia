package local.youyu.xiaozhang

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import java.io.File
import java.time.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import local.youyu.xiaozhang.platform.PlanReminders
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*

class PlanReminderApp : YouyuApplication() {
    @Volatile var instant: Instant = Instant.parse("2026-11-16T00:00:00Z")
    var zone = ZoneId.of("Asia/Shanghai")
    override val clock get() = Clock.fixed(instant,zone)
    override fun getDatabasePath(name:String)=File(filesDir,name)
}
private val output get() = File("build/reports/p6-reminders-implementation").apply {mkdirs()}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=PlanReminderApp::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PlanReminderSystemTest {
    @Test fun systemAlarmDrivesDatesAndRevalidatesOriginalIds() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        val alarms=app.getSystemService(AlarmManager::class.java)
        val notices=app.getSystemService(NotificationManager::class.java)
        val trace=JSONArray()
        val day=LocalDate.of(2026,11,16)
        fun instant(s:String)=Instant.parse(s)
        fun alarm()=shadowOf(alarms).scheduledAlarms.filter {shadowOf(it.operation).savedIntent.action==PlanReminders.ACTION}.singleOrNull()
        fun next()=alarm()?.let {Instant.ofEpochMilli(it.triggerAtTime)}
        fun consume():Intent {
            val a=requireNotNull(alarm())
            val intent=Intent(shadowOf(a.operation).savedIntent)
            alarms.cancel(requireNotNull(a.operation))
            return intent
        }
        fun receive(intent:Intent) {
            val latch=CountDownLatch(1)
            PlanReminders.receive(app,intent,latch::countDown)
            assertTrue(latch.await(15,TimeUnit.SECONDS))
            assertNull(PlanReminders.lastError.value)
        }
        fun receiptCount()=onDisk {app.ledger.db.openHelper.readableDatabase.query("select count(*) from plan_reminder_receipts").use {it.moveToFirst();it.getInt(0)}}
        fun mark(label:String) {
            val tags=notices.activeNotifications.map {it.tag}.sorted()
            trace.put(JSONObject().put("stage",label).put("now",app.clock.instant().toString())
                .put("next",next()?.toString() ?: JSONObject.NULL).put("notices",JSONArray(tags))
                .put("receipts",receiptCount()))
        }
        val p=app.plans
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        onDisk {
            p.add(day,"勿在锁屏显示的晨读",true,LocalTime.of(8,5))
            p.add(day,"同刻单日",false,LocalTime.of(8,5))
            p.add(day,"不提醒",false)
        }
        assertNull(next());mark("拒权仍可保存")
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        onDisk {PlanReminders.sync(app)}
        assertEquals(instant("2026-11-16T00:05:00Z"),next())
        val initial=consume()
        receive(Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(instant("2026-11-16T00:05:00Z"),next());mark("开机后重新注册")
        app.instant=instant("2026-11-16T00:05:50Z")
        receive(consume())
        assertEquals(setOf("plan:1:485","plan:2:485"),notices.activeNotifications.map {it.tag}.toSet())
        for(a in notices.activeNotifications) {
            assertEquals(Notification.VISIBILITY_PRIVATE,a.notification.visibility)
            assertEquals("计划提醒",a.notification.publicVersion.extras.getString(Notification.EXTRA_TITLE))
            assertNull(a.notification.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
        }
        assertEquals(instant("2026-11-16T16:00:00Z"),next());mark("同刻两条、延迟50秒")
        notices.cancelAll();receive(initial)
        assertEquals(2,receiptCount());assertEquals(0,notices.activeNotifications.size);mark("清通知后重复回调")
        val oldMidnight=consume()
        app.zone=ZoneId.of("Asia/Tokyo")
        receive(Intent(Intent.ACTION_TIMEZONE_CHANGED))
        assertEquals(instant("2026-11-16T15:00:00Z"),next())
        receive(oldMidnight)
        assertEquals(instant("2026-11-16T15:00:00Z"),next())
        app.instant=instant("2026-11-16T15:00:01Z")
        receive(consume())
        assertEquals(instant("2026-11-16T23:05:00Z"),next())
        val tomorrow=onDisk {app.ledger.db.plans().onDay(day.plusDays(1).toEpochDay()).single()}
        assertEquals(1L,tomorrow.ruleId);mark("按东京本地日补出原日期并登记")
        val old=consume()
        onDisk {p.editItem(tomorrow.id,"改过的单次",LocalTime.of(8,8))}
        assertEquals(instant("2026-11-16T23:08:00Z"),next())
        app.instant=instant("2026-11-16T23:05:04Z");receive(old)
        assertEquals(2,receiptCount())
        onDisk {p.complete(tomorrow.id,true)}
        assertEquals(instant("2026-11-17T15:00:00Z"),next())
        onDisk {p.complete(tomorrow.id,false)}
        assertEquals(instant("2026-11-16T23:08:00Z"),next())
        val revoked=consume()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.instant=instant("2026-11-16T23:08:02Z");receive(revoked)
        assertNull(next());assertEquals(2,receiptCount());mark("已撤权的旧回调")
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        onDisk {
            p.editRule(1,day.plusDays(1),"改为八点十分",LocalTime.of(8,10))
            p.add(day.plusDays(1),"独立单日",false,LocalTime.of(8,12))
            p.delete(5)
        }
        assertEquals(instant("2026-11-16T23:10:00Z"),next())
        val beforeStop=consume();onDisk {p.stop(1)}
        assertNull(next());receive(beforeStop);assertEquals(2,receiptCount())
        onDisk {p.restore(5)}
        assertEquals(instant("2026-11-16T23:12:00Z"),next())
        onDisk {p.cancel(5)}
        assertNull(next());mark("已停用规则、恢复后取消单日")
        onDisk {
            val db=app.ledger.db;val file=File(requireNotNull(db.openHelper.writableDatabase.path))
            db.close();file.copyTo(File(output,"system.db"),true)
        }
        File(output,"system.json").writeText(trace.toString(2))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=PlanReminderApp::class,qualifiers="zh-rCN-w390dp-h844dp-mdpi")
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanReminderPageTest : FileUiActions() {
    @Test fun timedPlanCanBeSavedWhileDenied() {
        val app=RuntimeEnvironment.getApplication() as PlanReminderApp
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        fun tap(label:String){waitFor(label);ui.onNodeWithText(label).performScrollTo().performClick()}
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("你好，");tab("计划");tap("在这一天新增计划");input("计划标题","权限测试")
            tap("提醒 · 不提醒");tap("指定时间");input("提醒时间（HH:mm）","09:12")
            waitFor("系统通知未开启");ui.onNodeWithText("请求通知权限").assertExists()
            File(output,"denied-ui.txt").writeText(ui.onAllNodes(isRoot()).printToString(maxDepth=70))
            tap("保存计划");waitFor("当日计划");waitFor("单日 · 09:12 · 待办")
        }
        onDisk {
            val db=app.ledger.db
            val file=File(requireNotNull(db.openHelper.writableDatabase.path))
            db.close();file.copyTo(File(output,"denied.db"),true)
        }
    }
}