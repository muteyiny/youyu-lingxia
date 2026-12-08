package local.youyu.xiaozhang

import android.Manifest
import android.app.*
import android.content.Context
import local.youyu.xiaozhang.platform.CreditReminders
import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import java.time.*
import java.util.concurrent.FutureTask

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RepaymentAlarmTest {
    @Test fun registerRefuseDeliverOnceSettleUndoTimezoneAndIsolateAccounts() {
        val app=RuntimeEnvironment.getApplication() as Application
        val alarm=shadowOf(app.getSystemService(AlarmManager::class.java))
        val notifications=app.getSystemService(NotificationManager::class.java)
        val task=FutureTask {
            var ledger=Ledger(Ledger.open(app,"reminder.db")){1000}
            ledger.initialize()
            try {
                val cat=ledger.dao.categories().first {it.bookId==DAILY && it.direction=="EXPENSE"}.id
                val cash=ledger.saveAccount(null,"付款","现金","",50000)
                val a=ledger.saveAccount(null,"A","信用卡","",0)
                val b=ledger.saveAccount(null,"B","白条","",0)
                val month=YearMonth.of(2026,11)
                for(id in listOf(a,b)) {
                    val rule=defaultBilling(id).apply {statementNumber=1;dueNumber=20;monthOffset=0}
                    ledger.saveBilling(rule)
                    ledger.save("buy-"+id,0,Draft(DAILY,Direction.EXPENSE,cat,id,10000,2000,month.atDay(1)),
                        schedule=scheduleTerms(10000,1,0,month,rule))
                }
                val cn=ZoneId.of("Asia/Shanghai")
                val utc=ZoneOffset.UTC
                val before=month.atDay(16).atStartOfDay(cn).toInstant()
                fun sync(at:Instant=before,z:ZoneId=cn)=CreditReminders.sync(app,ledger,at,z)
                fun slots()=ledger.view().reminderSlots(cn,ledger.dao.sentReminders()).filter {it.account==a}
                fun count()=alarm.scheduledAlarms.size
                val trace=org.json.JSONArray()
                fun record(stage:String) {
                    val alarms=org.json.JSONArray()
                    for(item in alarm.scheduledAlarms) {
                        val target=shadowOf(item.operation).savedIntent.data!!.lastPathSegment
                        alarms.put(org.json.JSONObject().put("account",if(target==a) "A" else "B")
                            .put("utc",Instant.ofEpochMilli(item.triggerAtTime).toString()))
                    }
                    trace.put(org.json.JSONObject().put("stage",stage).put("alarms",alarms)
                        .put("deliveredReceipts",ledger.dao.sentReminders().size).put("visibleNotifications",notifications.activeNotifications.size))
                }
                assertEquals(listOf(17,19,20),slots().map {it.at.atZone(cn).dayOfMonth})
                assertTrue(slots().all {it.at.atZone(cn).hour==9})
                shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
                sync();assertEquals(0,count());record("permission-denied")
                shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
                sync();assertEquals(2,count());sync();assertEquals(2,count());record("granted-and-registered-twice")
                val first=slots().first()
                assertTrue(alarm.scheduledAlarms.all {it.triggerAtTime==first.at.toEpochMilli()})
                sync(before,utc);assertTrue(alarm.scheduledAlarms.all {it.triggerAtTime==first.at.plusSeconds(8*3600).toEpochMilli()})
                sync()
                CreditReminders.fire(app,ledger,first.token,first.at,cn)
                CreditReminders.fire(app,ledger,first.token,first.at,cn)
                assertEquals(1,ledger.dao.sentReminders().size)
                record("callback-repeated")
                ledger.db.close();ledger=Ledger(Ledger.open(app,"reminder.db")){1000}
                for(item in alarm.scheduledAlarms.toList()) app.getSystemService(AlarmManager::class.java).cancel(requireNotNull(item.operation))
                assertEquals(0,count())
                sync(first.at)
                CreditReminders.fire(app,ledger,first.token,first.at,cn)
                assertEquals(1,ledger.dao.sentReminders().size);record("database-reopened-and-alarms-rebuilt")
                val notice=notifications.activeNotifications.single().notification
                assertEquals(Notification.VISIBILITY_PRIVATE,notice.visibility)
                assertEquals("还款提醒",notice.publicVersion.extras.getString(Notification.EXTRA_TITLE))
                assertNull(notice.publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT))
                assertFalse(notifications.getNotificationChannel(CreditReminders.CHANNEL_ID).canBypassDnd())
                val after=first.at.plusSeconds(60)
                fun pay(id:String,cents:Long) {ledger.save(id,0,Draft(DAILY,Direction.REPAYMENT,null,cash,cents,3000,month.atDay(17),otherAccount=a),
                    shares=distribute(ledger.view().dues().filter {it.purchase.accountId==a},cents,0))}
                pay("part",4000);sync(after);assertEquals(2,count());assertEquals(6000L,ledger.view().dues().first {it.purchase.accountId==a}.remaining)
                pay("rest",6000);sync(after);assertTrue(slots().isEmpty());assertEquals(1,count());record("A-settled-B-remains")
                assertTrue(notifications.activeNotifications.isEmpty())
                ledger.undo("rest",1);sync(after);assertEquals(2,count());record("undo-restores-future");assertEquals(listOf(19,20),slots().map {it.at.atZone(cn).dayOfMonth})
                val rule=ledger.view().billing(a).apply {dueNumber=22;leadDays="2,0";localTime="10:30"}
                ledger.saveBilling(rule);sync(after)
                assertEquals(listOf(20,22),slots().map {it.at.atZone(cn).dayOfMonth})
                assertEquals(30,slots().first().at.atZone(cn).minute);record("corrected-due-date-and-time")
                ledger.saveBilling(rule.apply {reminders=false});sync(after);assertEquals(1,count())
                shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
                sync(after);assertEquals(0,count())
                record("permission-revoked")
                val dir=java.io.File("build/reports/installments").apply {mkdirs()}
                java.io.File(dir,"alarm-trace.json").writeText(trace.toString(2))
                val stale=ledger.view().reminderSlots(cn,emptyList()).first()
                CreditReminders.fire(app,ledger,stale.token,stale.at,cn);assertEquals(1,ledger.dao.sentReminders().size)
            } finally {ledger.db.close()}
        }
        Thread(task).start()
        try {task.get()}catch(e:java.util.concurrent.ExecutionException){throw e.cause!!}
    }
}
