package local.youyu.xiaozhang.platform

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import local.youyu.xiaozhang.MainActivity
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.*
import java.time.*
import java.util.concurrent.Executors

object CreditReminders {
    const val CHANNEL_ID="credit_due"
    const val ACTION="local.youyu.xiaozhang.CREDIT_DUE"
    private const val TAG="due:"
    private val executor=Executors.newSingleThreadExecutor()

    fun allowed(ctx:Context):Boolean {
        val manager=ctx.getSystemService(NotificationManager::class.java)
        return (Build.VERSION.SDK_INT<33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED) &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL_ID)?.importance!=NotificationManager.IMPORTANCE_NONE
    }
    private val syncError=kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val lastError:kotlinx.coroutines.flow.StateFlow<String?> get()=syncError
    private fun runSystemWork(finished:()->Unit, action:()->Unit) {
        executor.execute {
            try {action();syncError.value=null}
            catch(e:android.database.sqlite.SQLiteException){syncError.value="账本暂时无法读取，系统提醒尚未同步。"}
            catch(e:SecurityException){syncError.value="系统拒绝更新还款提醒，请检查通知设置。"}
            finally {finished()}
        }
    }
    fun refresh(ctx:Context) {
        val app=ctx.applicationContext as YouyuApplication
        runSystemWork({}) {app.ledger.initialize();sync(app,app.ledger)}
    }
    private fun pending(ctx:Context,account:String,token:String,flags:Int):PendingIntent? {
        val intent=Intent(ctx,CreditAlarmReceiver::class.java).setAction(ACTION)
            .setData(Uri.Builder().scheme("youyu").authority("credit").appendPath(account).build()).putExtra("slot",token)
        return PendingIntent.getBroadcast(ctx,0,intent,flags or PendingIntent.FLAG_IMMUTABLE)
    }
    private fun registrations(ctx: Context) =
        ctx.getSharedPreferences("credit-reminder-registration", Context.MODE_PRIVATE)

    // Version 5 also stored the instant as the final field of its per-slot token.
    private fun registeredMillis(token: String) = token.substringAfterLast('|').toLong()

    // Keep only the next alarm per account. A delayed callback remains valid on its scheduled local day.
    @Synchronized fun sync(ctx:Context,store:Ledger,now:Instant=Instant.now(),zone:ZoneId=ZoneId.systemDefault()) {
        val manager=ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID,"还款提醒",NotificationManager.IMPORTANCE_DEFAULT).apply {
            lockscreenVisibility=Notification.VISIBILITY_PRIVATE
        })
        val alarms=ctx.getSystemService(AlarmManager::class.java)
        val prefs=registrations(ctx)
        val registered=prefs.all.mapValues { registeredMillis(it.value as String) }
        val view=store.view()
        val enabled=allowed(ctx)
        val slots=if(enabled) view.reminderSlots(zone,store.dao.sentReminders()) else emptyList()
        val next=slots.filter {slot->slot.at>=now || registered[slot.account]==slot.at.toEpochMilli() &&
            slot.at.atZone(zone).toLocalDate()==now.atZone(zone).toLocalDate()}.groupBy {it.account}.mapValues {it.value.first()}
        val edit=prefs.edit()
        for(account in registered.keys-next.keys) {
            pending(ctx,account,"",PendingIntent.FLAG_NO_CREATE)?.let {alarms.cancel(it);it.cancel()}
            edit.remove(account)
        }
        for((account,slot) in next) {
            // Re-registering also repairs alarms lost on boot or package replacement.
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,maxOf(now.toEpochMilli(),slot.at.toEpochMilli()),
                requireNotNull(pending(ctx,account,slot.token,PendingIntent.FLAG_UPDATE_CURRENT)))
            edit.putString(account,slot.token)
        }
        edit.commit()
        val active=view.dues().filter {it.remaining>0 && enabled && view.billing(requireNotNull(it.purchase.accountId)).reminders}
            .mapTo(hashSetOf()){TAG+it.purchase.accountId+"|"+it.term.statementDate.take(7)}
        manager.activeNotifications.filter {it.tag?.startsWith(TAG)==true && it.tag !in active}.forEach {manager.cancel(it.tag,it.id)}
    }
    @Synchronized fun fire(ctx:Context,store:Ledger,token:String,now:Instant=Instant.now(),zone:ZoneId=ZoneId.systemDefault()) {
        val account = registrations(ctx).all.entries.firstOrNull { it.value == token }?.key
        val claimed = store.atomic {
            if (account == null || !allowed(ctx)) return@atomic emptyList<ReminderSlot>()
            val at = Instant.ofEpochMilli(registeredMillis(token))
            if (at > now || at.atZone(zone).toLocalDate() != now.atZone(zone).toLocalDate()) {
                return@atomic emptyList<ReminderSlot>()
            }
            store.view().reminderSlots(zone, store.dao.sentReminders())
                .filter { it.account == account && it.at == at }
                .filter { store.dao.markSent(it.receipt()) != -1L }
        }
        if (claimed.isNotEmpty() && allowed(ctx)) {
            val manager=ctx.getSystemService(NotificationManager::class.java)
            val open=PendingIntent.getActivity(ctx,0,Intent(ctx,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            fun builder()=Notification.Builder(ctx,CHANNEL_ID).setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("还款提醒").setAutoCancel(true).setContentIntent(open)
            val notice=builder().setContentText("本期仍有待还款项，打开账本查看。").setOnlyAlertOnce(false)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(builder().build()).build()
            try {
                for (slot in claimed.distinctBy { it.cycle }) {
                    manager.notify(TAG + slot.account + "|" + slot.cycle, 1, notice)
                }
            }
            catch(e:SecurityException) {if(allowed(ctx)) throw e}
        }
        sync(ctx,store,now,zone)
    }
    fun receive(ctx:Context,intent:Intent,finish:()->Unit) {
        val app=ctx.applicationContext as YouyuApplication
        runSystemWork(finish) {
            app.ledger.initialize()
            if(intent.action==ACTION) fire(app,app.ledger,intent.getStringExtra("slot").orEmpty()) else sync(app,app.ledger)
        }
    }
}
class CreditAlarmReceiver:BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        val result=goAsync()
        CreditReminders.receive(context,intent){result.finish()}
    }
}
