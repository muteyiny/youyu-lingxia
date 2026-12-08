package local.youyu.xiaozhang.platform

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.service.autofill.*
import android.widget.RemoteViews
import java.util.UUID
import local.youyu.xiaozhang.YouyuApplication

internal class FillTicket(val token: String,val requestId: Int,val form: VaultFillForm,val deadline: Long)

internal class VaultFillRequests(context: Context,private val elapsed: () -> Long) {
    private val handler = Handler(Looper.getMainLooper())
    private var current: FillTicket? = null
    private var dismissed: (() -> Unit)? = null
    private var expiration: Runnable? = null

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context,intent: Intent) { if (intent.action == Intent.ACTION_SCREEN_OFF) clear() }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(receiver,filter)
    }

    @Synchronized fun clear() {
        expiration?.let(handler::removeCallbacks)
        expiration = null
        current = null
        dismissed?.let { handler.post(it) }
        dismissed = null
    }

    @Synchronized fun issue(requestId: Int,form: VaultFillForm): FillTicket {
        clear()
        return FillTicket(UUID.randomUUID().toString(),requestId,form,elapsed()+60_000L).also {
            current = it
            val expireThisTicket = Runnable { revoke(it.token) }
            expiration = expireThisTicket
            handler.postDelayed(expireThisTicket,60_000L)
        }
    }

    @Synchronized fun revoke(token: String) { if (current?.token == token) clear() }

    @Synchronized fun claim(token: String?,form: VaultFillForm?,onRevoke: () -> Unit): FillTicket? {
        val ticket = current ?: return null
        if (ticket.token != token || dismissed != null) return null
        if (form != ticket.form || !live(ticket)) { clear(); return null }
        dismissed = onRevoke
        return ticket
    }

    @Synchronized fun live(ticket: FillTicket) = current === ticket && elapsed() < ticket.deadline

    @Synchronized fun consume(ticket: FillTicket): Boolean {
        if (!live(ticket) || dismissed == null) return false
        dismissed = null
        clear()
        return true
    }
}

internal fun Context.fillLabel(label: String) = RemoteViews(packageName,android.R.layout.simple_list_item_1).apply {
    setTextViewText(android.R.id.text1,label)
}

@Suppress("DEPRECATION")
class VaultAutofillService : AutofillService() {
    override fun onFillRequest(request: FillRequest,cancel: CancellationSignal,callback: FillCallback) {
        callback.onSuccess(respond(request,cancel))
    }

    internal fun respond(request: FillRequest,cancel: CancellationSignal): FillResponse? {
        val tickets = (application as YouyuApplication).fillRequests
        tickets.clear()
        if (cancel.isCanceled || getSystemService(KeyguardManager::class.java).isDeviceLocked) return null
        val latest = request.fillContexts.lastOrNull() ?: return null
        val form = vaultFillForm(latest.structure) ?: return null
        if (Build.VERSION.SDK_INT >= 29) {
            val focused = latest.focusedId
            if (focused != null && focused != form.userId && focused != form.passwordId) return null
        }
        val ticket = tickets.issue(request.id,form)
        cancel.setOnCancelListener { tickets.revoke(ticket.token) }
        if (!tickets.live(ticket)) return null
        val auth = Intent(this,VaultFillActivity::class.java).apply { data = Uri.fromParts("youyu-fill",ticket.token,null) }
        val flags = PendingIntent.FLAG_ONE_SHOT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val sender = PendingIntent.getActivity(this,request.id,auth,flags)
        val locked = Dataset.Builder(fillLabel("验证并选择密码条目")).setValue(form.userId,null)
            .setValue(form.passwordId,null).setAuthentication(sender.intentSender).build()
        return FillResponse.Builder().addDataset(locked).build()
    }

    override fun onSaveRequest(request: SaveRequest,callback: SaveCallback) { callback.onFailure("请在密码库中管理条目") }
}
