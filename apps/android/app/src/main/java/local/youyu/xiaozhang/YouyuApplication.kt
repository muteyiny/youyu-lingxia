package local.youyu.xiaozhang

import android.app.Application
import local.youyu.xiaozhang.store.Ledger

open class YouyuApplication : Application() {
    private var mainOpened = false

    /** Called on the main thread, including restored and widget launches. */
    internal fun takeFirstMainLaunch(): Boolean {
        val first = !mainOpened
        mainOpened = true
        return first
    }

    override fun onCreate() {
        super.onCreate()
        local.youyu.xiaozhang.platform.LocalBackupJob.schedule(this)
    }
    internal open val backupHistory by lazy { local.youyu.xiaozhang.store.LocalBackupHistory(this,ledger,{ clock }) }
    open val fillElapsedMillis: () -> Long get() = android.os.SystemClock::elapsedRealtime
    internal val fillRequests by lazy { local.youyu.xiaozhang.platform.VaultFillRequests(this,fillElapsedMillis).also { requests -> ledger.vaultAccess.onReplacement.add(requests::clear) } }
    open fun vaultBiometrics(activity: android.app.Activity): local.youyu.xiaozhang.vault.VaultBiometrics = local.youyu.xiaozhang.vault.PlatformVaultBiometrics(activity)
    open val vaultClipboard by lazy { local.youyu.xiaozhang.vault.VaultClipboard(this) }
    open val clock: java.time.Clock get() = java.time.Clock.systemDefaultZone()
    val plans by lazy { local.youyu.xiaozhang.store.Plans(ledger.db, { java.time.LocalDate.now(clock) },
        {
            local.youyu.xiaozhang.platform.PlanReminders.afterChange(this)
            local.youyu.xiaozhang.platform.PlanWidgets.afterChange(this)
        }) { clock.millis() } }
    val recognition by lazy {local.youyu.xiaozhang.platform.PaymentCapture(this)}
    val overlayPopup by lazy {local.youyu.xiaozhang.platform.PaymentOverlayPopup(this)}
    val ledger: Ledger by lazy {
        val prefs = getSharedPreferences("youyu-ui-prefs", MODE_PRIVATE)
        Ledger(Ledger.open(this)).apply {
            autoRecordNotifications = { prefs.getBoolean("ecoAutoRecordNotice", true) }
            showBookingHint = { type -> prefs.getBoolean("ecoBookingBanner", true) &&
                (type != local.youyu.xiaozhang.store.Direction.REFUND || prefs.getBoolean("ecoRefundRemind", true)) }
        }
    }
}
