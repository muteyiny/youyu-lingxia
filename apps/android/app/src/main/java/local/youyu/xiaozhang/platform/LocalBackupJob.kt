package local.youyu.xiaozhang.platform

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.Handler
import android.os.Looper
import local.youyu.xiaozhang.MainActivity
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.YouyuApplication
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

internal object WeeklyExportReminder {
    private const val CHANNEL = "weekly_export"
    private const val NOTIFICATION = 8402
    private val week = Duration.ofDays(7).toMillis()
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("local-backup-status",Context.MODE_PRIVATE)
    private fun now(ctx: Context) = (ctx.applicationContext as YouyuApplication).clock.millis()

    @Synchronized fun initialize(ctx: Context) {
        val p = prefs(ctx)
        if (!p.contains("start")) p.edit().putLong("start",now(ctx)).apply()
    }

    fun due(ctx: Context): Boolean {
        val p = prefs(ctx)
        return now(ctx) - p.getLong("export",p.getLong("start",now(ctx))) >= week
    }

    @Synchronized fun exported(ctx: Context) {
        prefs(ctx).edit().putLong("export",now(ctx)).apply()
        ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }

    fun allowed(ctx: Context): Boolean {
        val manager = ctx.getSystemService(NotificationManager::class.java)
        return (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
            && manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    @Synchronized fun check(ctx: Context) {
        val p = prefs(ctx)
        val time = now(ctx)
        if (!due(ctx) || (p.contains("reminded") && time - p.getLong("reminded",0) < week)) return
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"每周备份提醒",NotificationManager.IMPORTANCE_DEFAULT))
        if (!allowed(ctx)) return
        val open = PendingIntent.getActivity(ctx,NOTIFICATION,Intent(ctx,MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(NOTIFICATION,Notification.Builder(ctx,CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("每周备份提醒").setContentText("可在「我的 → ${ctx.getString(R.string.backup_page_title)}」导出加密副本。")
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(open).build())
        p.edit().putLong("reminded",time).apply()
    }
}

class LocalBackupJob : JobService() {
    companion object {
        internal const val ID = 8401
        private val worker = Executors.newSingleThreadExecutor()
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("local-backup-status",Context.MODE_PRIVATE)
        internal fun failure(ctx: Context): String? = prefs(ctx).getString("failure",null)
        internal fun scheduled(ctx: Context): Boolean = ctx.getSystemService(JobScheduler::class.java).getPendingJob(ID) != null

        internal fun schedule(ctx: Context) {
            WeeklyExportReminder.initialize(ctx)
            val scheduler = ctx.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID) != null) return
            // OS-coalesced daily work. Persisting the registration keeps the daily job across reboots.
            scheduler.schedule(JobInfo.Builder(ID,ComponentName(ctx,LocalBackupJob::class.java))
                .setPeriodic(Duration.ofDays(1).toMillis()).setPersisted(true).build())
        }

        internal fun runDaily(app: YouyuApplication,stopped: () -> Boolean = { false }) {
            val failure = try {
                app.ledger.initialize()
                app.backupHistory.createAutomatic(stopped)
                null
            } catch (e: CancellationException) { return }
              catch (e: GeneralSecurityException) { "设备密钥不可用" }
              catch (e: ProviderException) { "设备密钥服务暂不可用" }
              catch (e: IOException) { "本机备份未完整写入" }
              catch (e: SQLiteException) { "读取或保存失败，请检查设备空间" }
              catch (e: IllegalArgumentException) { "数据容量或备份条件不满足" }
            prefs(app).edit().putString("failure",failure).apply()
            WeeklyExportReminder.check(app)
        }
    }

    private var active: JobParameters? = null
    private var cancel: AtomicBoolean? = null
    override fun onStartJob(params: JobParameters): Boolean {
        active = params
        val stopped = AtomicBoolean(false)
        cancel = stopped
        worker.execute {
            runDaily(application as YouyuApplication,stopped::get)
            Handler(Looper.getMainLooper()).post {
                if (active === params) {
                    active = null
                    cancel = null
                    jobFinished(params,false)
                }
            }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        cancel?.set(true)
        cancel = null
        active = null
        // A stopped write rolls back before publishing. A completed day remains idempotent.
        return false
    }
}
