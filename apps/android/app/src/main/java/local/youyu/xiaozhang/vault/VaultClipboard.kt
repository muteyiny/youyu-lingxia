package local.youyu.xiaozhang.vault

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import java.lang.ref.WeakReference
import java.util.UUID

class VaultClipboard(context: Context,private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val clipboard = context.getSystemService(ClipboardManager::class.java)
    private val metadata = context.getSharedPreferences("vault-clipboard",Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private var focused: WeakReference<Activity>? = null
    private val timer = Runnable { if (focused?.get()?.hasWindowFocus() == true) expireIfDue() }

    companion object {
        const val TTL = 30_000L
        private const val OWNER = "local.youyu.xiaozhang.clip.token"
        private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }

    private data class Pending(val token: String,val issued: Long,val timestamp: Long)
    private fun pending(): Pending? = metadata.getString("token",null)?.let {
        Pending(it,metadata.getLong("issued",0),metadata.getLong("timestamp",-1))
    }

    private fun write(pending: Pending?): Boolean = metadata.edit().apply {
        if (pending == null) clear()
        else putString("token",pending.token).putLong("issued",pending.issued).putLong("timestamp",pending.timestamp)
    }.commit()

    fun copy(value: String): Boolean {
        val previous = pending()
        val next = Pending(UUID.randomUUID().toString(),now(),-1)
        val clip = ClipData.newPlainText("密码管理器",value)
        clip.description.extras = PersistableBundle().apply { putString(OWNER,next.token); putBoolean(SENSITIVE,true) }
        // Commit the marker before the platform write so a process restart can still find it.
        if (!write(next)) return false
        try {
            clipboard.setPrimaryClip(clip)
        } catch (e: SecurityException) {
            write(previous)
            return false
        }
        val seen = try { clipboard.primaryClipDescription } catch (e: SecurityException) { null }
        if (seen?.extras?.getString(OWNER) != next.token) {
            if (previous != null && seen?.extras?.getString(OWNER) == previous.token) write(previous)
            return false
        }
        write(next.copy(timestamp = seen.timestamp))
        handler.removeCallbacks(timer)
        handler.postDelayed(timer,TTL)
        return true
    }

    fun focus(activity: Activity,hasFocus: Boolean) {
        if (hasFocus) {
            focused = WeakReference(activity)
            expireIfDue()
        } else if (focused?.get() === activity) {
            focused = null
            handler.removeCallbacks(timer)
        }
    }

    // Called by the focused activity or its foreground timeout. No clipboard text is read here.
    fun expireIfDue() {
        val mark = pending() ?: return
        val age = now() - mark.issued
        if (age in 0 until TTL) {
            handler.removeCallbacks(timer)
            handler.postDelayed(timer, TTL - age)
            return
        }
        try {
            val description = clipboard.primaryClipDescription ?: return
            if (description.extras?.getString(OWNER) == mark.token &&
                (mark.timestamp < 0 || mark.timestamp == description.timestamp)) {
                if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
                else clipboard.setPrimaryClip(ClipData.newPlainText("",""))
            }
            write(null)
        } catch (e: SecurityException) {
            // Android can revoke clipboard access as the app loses focus. Retry on the next focus event.
        }
    }
}
