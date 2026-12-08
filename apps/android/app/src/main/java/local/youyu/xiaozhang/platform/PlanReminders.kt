package local.youyu.xiaozhang.platform

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import local.youyu.xiaozhang.MainActivity
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.PlanDao

/** One inexact wake-up covers coincident dates and the next local-day rollover. */
object PlanReminders {
    const val CHANNEL = "plan_reminders"
    const val ACTION = "local.youyu.xiaozhang.PLAN_REMINDER"
    const val EXTRA_AT = "scheduled_at"
    private const val TAG = "plan:"
    private const val GENERATION = "plan_generation"
    private val worker = Executors.newSingleThreadExecutor()
    private val error = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> get() = error

    fun allowed(ctx: Context): Boolean {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        return (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun checked(action: () -> Unit) {
        try { action(); error.value = null }
        catch (e: SQLiteException) { error.value = "计划提醒暂未同步，请重试。" }
        catch (e: IOException) { error.value = "计划提醒登记未能保存，请重试。" }
        catch (e: SecurityException) { error.value = "系统拒绝更新计划提醒，请检查通知设置。" }
    }

    // Called on the writer thread after the plan transaction has committed.
    fun afterChange(app: YouyuApplication) = checked { sync(app) }

    // A plan replacement commits its device-local generation with the restored rows.
    fun afterRestore(app: YouyuApplication) = checked { sync(app) }

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext as YouyuApplication
        worker.execute { afterChange(app) }
    }

    internal fun receive(ctx: Context, intent: Intent, finish: () -> Unit) {
        val app = ctx.applicationContext as YouyuApplication
        worker.execute {
            try {
                checked {
                    if (intent.action == ACTION) fire(app,intent.getLongExtra(EXTRA_AT,Long.MIN_VALUE),intent.getLongExtra(GENERATION,0))
                    else sync(app)
                }
            } finally { finish() }
        }
    }

    private fun alarm(app: Context, at: Long, generation: Long, flags: Int): PendingIntent? =
        PendingIntent.getBroadcast(app,0,Intent(app,PlanAlarmReceiver::class.java).setAction(ACTION).putExtra(EXTRA_AT,at).putExtra(GENERATION,generation),
            flags or PendingIntent.FLAG_IMMUTABLE)

    private fun registration(app: Context) = app.getSharedPreferences("plan-alarm",Context.MODE_PRIVATE)

    private fun register(app: Context, next: Instant?, zone: ZoneId, generation: Long) {
        val alarms = app.getSystemService(AlarmManager::class.java)
        val prefs = registration(app)
        if (next == null) {
            alarm(app,0,generation,PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
            if ((prefs.contains(EXTRA_AT) || prefs.getLong(GENERATION,0) != generation) &&
                !prefs.edit().remove(EXTRA_AT).remove("zone").putLong(GENERATION,generation).commit()) throw IOException()
        } else {
            val at = next.toEpochMilli()
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,requireNotNull(alarm(app,at,generation,PendingIntent.FLAG_UPDATE_CURRENT)))
            if ((at != prefs.getLong(EXTRA_AT,Long.MIN_VALUE) || zone.id != prefs.getString("zone",null) || generation != prefs.getLong(GENERATION,0)) &&
                !prefs.edit().putLong(EXTRA_AT,at).putString("zone",zone.id).putLong(GENERATION,generation).commit()) throw IOException()
        }
    }

    private fun PlanDao.Reminder.at(zone: ZoneId): Instant =
        LocalDate.ofEpochDay(day).atTime(LocalTime.of(minute/60,minute%60)).atZone(zone).toInstant()

    private fun PlanDao.Reminder.tag() = TAG + id + ":" + minute

    private fun post(app: Context, manager: NotificationManager, tag: String) {
        val open = PendingIntent.getActivity(app,0,Intent(app,MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun base() = Notification.Builder(app,CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("计划提醒").setContentIntent(open).setAutoCancel(true)
        val notice = base().setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(base().build()).build()
        manager.notify(tag,1,notice)
    }

    @Synchronized fun fire(app: YouyuApplication, expectedAt: Long, expectedGeneration: Long = registration(app).getLong(GENERATION,0)) {
        val prefs = registration(app)
        if (!prefs.contains(EXTRA_AT) || prefs.getLong(EXTRA_AT,0) != expectedAt || prefs.getLong(GENERATION,0) != expectedGeneration) return
        sync(app)
    }

    @Synchronized fun sync(app: YouyuApplication) {
        val clock = app.clock
        val zone = clock.zone
        val now = clock.instant()
        val today = now.atZone(zone).toLocalDate()
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"计划提醒",NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        val db = app.ledger.db
        val dao = db.plans()
        val prefs = registration(app)
        val armed = if (prefs.contains(EXTRA_AT) && prefs.getString("zone",null)==zone.id)
            Instant.ofEpochMilli(prefs.getLong(EXTRA_AT,0)) else null
        var next: Instant? = null
        val eligibleTags = mutableSetOf<String>()
        val generation = db.runInTransaction(java.util.concurrent.Callable {
            val currentGeneration = dao.generation()
            val fresh = currentGeneration == prefs.getLong(GENERATION,0)
            if (!fresh) {
                manager.activeNotifications.filter { it.tag?.startsWith(TAG) == true }.forEach { manager.cancel(it.tag,it.id) }
            }
            if (!allowed(app)) return@Callable currentGeneration
            val first = dao.firstTimedRuleDay()
            if (first != null) {
                if (first <= today.toEpochDay()) dao.ensureDay(today.toEpochDay())
                val rollover = maxOf(today.plusDays(1),LocalDate.ofEpochDay(first))
                next = rollover.atStartOfDay(zone).toInstant()
            }
            for (row in dao.reminders(today.toEpochDay())) {
                eligibleTags.add(row.tag())
                if (row.delivered) continue
                val at = row.at(zone)
                if (fresh && armed != null && at >= armed && at <= now && row.day == today.toEpochDay()) {
                    val receipt = PlanDao.ReminderReceipt().also { it.itemId=row.id; it.minute=row.minute }
                    if (dao.claimReminder(receipt) != -1L) post(app,manager,row.tag())
                } else if (at >= now) {
                    next = minOf(next ?: at,at)
                }
            }
            currentGeneration
        })
        for (active in manager.activeNotifications) {
            val tag = active.tag ?: continue
            if (!tag.startsWith(TAG)) continue
            if (tag !in eligibleTags) manager.cancel(tag, active.id)
            else if (active.notification.extras.getCharSequence(Notification.EXTRA_TEXT) != null) {
                // v29/v30 may still have a posted notification containing the plan title.
                post(app, manager, tag)
            }
        }
        register(app,next,zone,generation)
    }
}

class PlanAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED &&
            intent.getStringExtra(NotificationManager.EXTRA_NOTIFICATION_CHANNEL_ID) != PlanReminders.CHANNEL) return
        val result = goAsync()
        PlanReminders.receive(context,intent,result::finish)
    }
}