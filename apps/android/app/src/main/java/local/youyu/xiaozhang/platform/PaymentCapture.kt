package local.youyu.xiaozhang.platform

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.*
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

internal enum class ListenerReconnect(val pending: Boolean = false) {
    Idle, Requested(true), Refreshing(true), TimedOut, Refused
}

data class RecognitionOptions(val enabled:Boolean,val sources:Set<PaymentSource>)
private const val SAMPLE_CHANNEL="p5_fictional_observation"

class PaymentCapture(private val app:YouyuApplication) {
    private val prefs=app.getSharedPreferences("payment-recognition",Context.MODE_PRIVATE)
    internal val diagnostics = RecognitionDiagnostics(app.getSharedPreferences("recognition-diagnostics", Context.MODE_PRIVATE))
    val options=MutableStateFlow(RecognitionOptions(prefs.getBoolean("enabled",false),
        PaymentSource.entries.filter {prefs.getBoolean(it.name,false)}.toSet()))
    val receiptPages = MutableStateFlow(prefs.getBoolean("wechatReceiptPages",false))
    val pageConnected = MutableStateFlow(false)
    val pageAccess = MutableStateFlow(hasPageAccess())
    private var pageGeneration = 0L
    private val uiPrefs get() = app.getSharedPreferences("youyu-ui-prefs", Context.MODE_PRIVATE)
    val smsAccess = MutableStateFlow(hasSmsAccess())
    val smsEnabled = MutableStateFlow(isSmsEnabled())

    fun hasSmsAccess(): Boolean =
        app.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    fun isSmsEnabled(): Boolean = uiPrefs.getBoolean("ecoSmsEnabled", false)

    @Synchronized fun enableSms(on: Boolean) {
        uiPrefs.edit().putBoolean("ecoSmsEnabled", on).apply()
        invalidate(listOf(PaymentSource.BANK_SMS))
        smsEnabled.value = on
        if (!on) stop(WorkState.CANCELLED, PaymentSource.BANK_SMS)
    }

    @Synchronized private fun permitSms(): Long? {
        if (!options.value.enabled || !isSmsEnabled() || !hasSmsAccess()) return null
        return epochs.getValue(PaymentSource.BANK_SMS)
    }

    internal fun canReceiveSms(): Boolean = permitSms() != null

    internal fun receivedSms(inputs: List<NoticeDelivery>, finished: () -> Unit) {
        val epoch = permitSms()
        if (epoch == null || inputs.isEmpty()) {
            finished()
            return
        }
        callbacks.update { it + (PaymentSource.BANK_SMS to (it.getOrDefault(PaymentSource.BANK_SMS, 0) + inputs.size)) }
        dispatch {
            try {
                if (permitSms() != epoch) return@dispatch
                app.ledger.atomic {
                    for (input in inputs) app.ledger.acceptNotice(input, System.currentTimeMillis())
                }
            } finally {
                finished()
            }
            drain(false)
            error.value = ""
            changed()
        }
    }

    private fun hasPageAccess(): Boolean {
        val service = ComponentName(app,WechatReceiptService::class.java)
        return Settings.Secure.getString(app.contentResolver,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == service }
    }

    @Synchronized fun enableReceiptPages(on: Boolean) {
        pageGeneration++
        prefs.edit().putBoolean("wechatReceiptPages",on).apply()
        receiptPages.value = on
    }

    @Synchronized fun pageConnection(on: Boolean) {
        pageGeneration++
        if (pageConnected.value != on) diagnostics.event(DiagnosticService.ACCESSIBILITY,
            if (on) "服务已连接" else "服务已断开，原因未知")
        pageConnected.value = on
        pageAccess.value = hasPageAccess()
        diagnostics.authorization(DiagnosticService.ACCESSIBILITY, pageAccess.value)
    }

    @Synchronized internal fun receiptPermission(): Long? =
        pageGeneration.takeIf { pageConnected.value && receiptPages.value && options.value.enabled &&
            WechatReceiptPage.source in options.value.sources && hasPageAccess() }

    internal fun receivedPage(generation: Long, opening: String, page: ReceivedTransfer, seen: Long) = dispatch {
        var overlayPayload: PaymentOverlayPopup.Payload? = null
        synchronized(this) {
            if (receiptPermission() != generation) return@dispatch
            val keyId = page.businessKey ?: opening
            val prevState = app.ledger.dao.wechatReceipt(keyId)?.state
            val created = app.ledger.receiveWechatReceipt(opening, page, seen)
            val row = app.ledger.dao.wechatReceipt(keyId)
            if (row != null && (row.state != "LINKED" || created) && row.state != "DISMISSED" && (prevState == null || prevState != row.state)) {
                val linkedRev = row.ticketId?.let { app.ledger.dao.latest(it) }?.takeIf { it.deletedAt == null }
                val booked = created && linkedRev?.version == 1
                overlayPayload = PaymentOverlayPopup.Payload(
                    sourceLabel = "页面采集",
                    title = "转账收款",
                    amountCents = row.cents,
                    isIncome = true,
                    statusBadge = if (booked) "已自动入账" else "待核对归属",
                    booked = booked,
                    detailLine = if (booked) "已记入收入 · 可一键撤销或打开核对账户" else "请核对到账时间与收款账户后入账",
                    ticketId = linkedRev?.ticketId,
                    ticketVersion = linkedRev?.version ?: 0,
                )
            }
        }
        changed()
        overlayPayload?.let { app.overlayPopup.showIfAllowed(it) }
    }

    val access=MutableStateFlow(hasAccess())
    val connected=MutableStateFlow(false)
    val callbacks=MutableStateFlow(emptyMap<PaymentSource,Int>())
    val changes=MutableStateFlow(0L)
    val error=MutableStateFlow("")
    val lastRevoked=MutableStateFlow(prefs.getLong("revokedAt",0L))
    private val worker=Executors.newSingleThreadScheduledExecutor()
    private var wake: ScheduledFuture<*>?=null
    private val epochs=PaymentSource.entries.associateWith {0L}.toMutableMap()
    private val notificationSources = PaymentSource.entries.filter { it != PaymentSource.BANK_SMS }
    fun hasAccess():Boolean {
        val component=ComponentName(app,DemoNotificationListener::class.java)
        return Settings.Secure.getString(app.contentResolver,"enabled_notification_listeners").orEmpty()
            .split(':').any {ComponentName.unflattenFromString(it)==component}
    }
    private val reconnectHandler = android.os.Handler(android.os.Looper.getMainLooper())
    internal val reconnectState = MutableStateFlow(ListenerReconnect.Idle)
    private val refreshListener = Runnable { advanceReconnect() }
    private val reconnectTimeout = Runnable {
        synchronized(this) {
            if (reconnectState.value == ListenerReconnect.Refreshing && hasAccess() && !connected.value) {
                reconnectState.value = ListenerReconnect.TimedOut
                diagnostics.event(DiagnosticService.NOTIFICATIONS, "系统尚未回调连接")
            } else clearReconnect()
        }
    }

    private fun clearReconnect() {
        reconnectHandler.removeCallbacks(refreshListener)
        reconnectHandler.removeCallbacks(reconnectTimeout)
        reconnectState.value = ListenerReconnect.Idle
    }

    @Synchronized fun requestNotificationReconnect(): Boolean {
        refreshAccess()
        return startNotificationReconnect()
    }

    private fun recoverNotificationIfNeeded() {
        if (!options.value.enabled || options.value.sources.none { it in notificationSources }) {
            clearReconnect()
        } else if (reconnectState.value == ListenerReconnect.Idle) {
            startNotificationReconnect()
        }
    }

    private fun startNotificationReconnect(): Boolean {
        if (connected.value || reconnectState.value.pending || !hasAccess()) return false
        val component = ComponentName(app, DemoNotificationListener::class.java)
        try {
            NotificationListenerService.requestRebind(component)
        } catch (_: SecurityException) {
            reconnectState.value = ListenerReconnect.Refused
            diagnostics.event(DiagnosticService.NOTIFICATIONS, "系统未接受重连请求")
            return false
        }
        reconnectState.value = ListenerReconnect.Requested
        diagnostics.event(DiagnosticService.NOTIFICATIONS, "已请求系统重连")
        reconnectHandler.postDelayed(refreshListener, 3000L)
        return true
    }

    @Synchronized private fun advanceReconnect() {
        if (reconnectState.value != ListenerReconnect.Requested || connected.value || !hasAccess()) {
            clearReconnect()
            return
        }
        val component = ComponentName(app, DemoNotificationListener::class.java)
        val pm = app.packageManager
        val setting = when (pm.getComponentEnabledSetting(component)) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            else -> { reconnectState.value = ListenerReconnect.Refused; return }
        }
        try {
            // Both states keep this manifest-enabled service available while notifying the system of a component change.
            pm.setComponentEnabledSetting(component, setting, PackageManager.DONT_KILL_APP)
            NotificationListenerService.requestRebind(component)
        } catch (_: SecurityException) {
            reconnectState.value = ListenerReconnect.Refused
            diagnostics.event(DiagnosticService.NOTIFICATIONS, "系统未接受监听组件刷新")
            return
        }
        reconnectState.value = ListenerReconnect.Refreshing
        diagnostics.event(DiagnosticService.NOTIFICATIONS, "已刷新监听组件并再次请求绑定")
        reconnectHandler.postDelayed(reconnectTimeout, 8000L)
    }

    @Synchronized fun foreground() {
        refreshAccess()
        recoverNotificationIfNeeded()
    }

    @Synchronized fun refreshAccess() {
        pageAccess.value = hasPageAccess()
        if (!pageAccess.value && pageConnected.value) {
            pageConnected.value = false
            pageGeneration++
        }
        val allowedSms = hasSmsAccess()
        if (!allowedSms && (smsAccess.value || prefs.getBoolean("lastSmsGrant",false))) {
            invalidate(listOf(PaymentSource.BANK_SMS))
            stop(WorkState.REVOKED,PaymentSource.BANK_SMS)
        }
        if (prefs.getBoolean("lastSmsGrant",false) != allowedSms) prefs.edit().putBoolean("lastSmsGrant",allowedSms).apply()
        smsAccess.value = allowedSms
        smsEnabled.value = isSmsEnabled()
        val allowed=hasAccess()
        diagnostics.authorization(DiagnosticService.NOTIFICATIONS, allowed)
        diagnostics.authorization(DiagnosticService.ACCESSIBILITY, pageAccess.value)
        val now=System.currentTimeMillis()
        if(!allowed && (access.value || prefs.getBoolean("lastGrant",false))) {
            invalidate(notificationSources)
            lastRevoked.value=now
            prefs.edit().putLong("revokedAt",now).apply()
            notificationSources.forEach { stop(WorkState.REVOKED,it) }
        } else if(lastRevoked.value!=0L && lastRevoked.value<now-OBSERVATION_AGE) {
            lastRevoked.value=0L; prefs.edit().remove("revokedAt").apply()
        }
        if(prefs.getBoolean("lastGrant",false)!=allowed) prefs.edit().putBoolean("lastGrant",allowed).apply()
        if (!allowed) {
            clearReconnect()
            connected.value = false
        }
        access.value=allowed
        dispatch { app.ledger.cleanNoticeHistory(now); drain() }
    }
    @Synchronized fun connection(value:Boolean) {
        refreshAccess()
        if (connected.value != value) diagnostics.event(DiagnosticService.NOTIFICATIONS,
            if (value) "服务已连接" else "服务已断开，原因未知")
        val wasConnected = connected.value
        connected.value = value && access.value
        if (value) clearReconnect() else {
            invalidate(notificationSources)
            if (wasConnected) recoverNotificationIfNeeded()
        }
    }
    private fun invalidate(sources:Collection<PaymentSource>) {for(s in sources) epochs[s]=epochs.getValue(s)+1}
    @Synchronized fun enable(on:Boolean) {
        pageGeneration++
        invalidate(PaymentSource.entries)
        prefs.edit().putBoolean("enabled",on).apply()
        options.value=options.value.copy(enabled=on)
        recoverNotificationIfNeeded()
        if(!on) stop(WorkState.CANCELLED)
    }
    @Synchronized fun allow(source:PaymentSource,on:Boolean) {
        if (source == PaymentSource.WECHAT) pageGeneration++
        invalidate(listOf(source))
        prefs.edit().putBoolean(source.name,on).apply()
        val sources=options.value.sources
        options.value=options.value.copy(sources=if(on) sources+source else sources-source)
        recoverNotificationIfNeeded()
        if(!on) stop(WorkState.CANCELLED,source)
    }
    @Synchronized private fun permit(source:PaymentSource):Long? {
        if(!options.value.enabled || source !in options.value.sources || !hasAccess()) return null
        return epochs.getValue(source)
    }
    private fun source(sbn:StatusBarNotification):PaymentSource? {
        val source=notificationSources.firstOrNull {sbn.packageName in it.packages} ?: return null
        if(source==PaymentSource.SAMPLE && sbn.notification.channelId!=SAMPLE_CHANNEL) return null
        return source
    }
    fun posted(sbn:StatusBarNotification) {
        val source=source(sbn) ?: return
        val sample = if (source == PaymentSource.SAMPLE && sbn.packageName == app.packageName)
            sbn.notification.extras?.getInt("diagnosticSample") else null
        val token = if (sample == 1 || sample == 2) sbn.notification.extras?.getString("diagnosticRequest") else null
        if (sample != null && token != null) diagnostics.received(sample, token)
        val epoch=permit(source) ?: run {
            if (sample != null && token != null) diagnostics.failed(sample, token, "回调已收到，测试来源未启用或授权已变更")
            return
        }
        callbacks.update {it+(source to (it.getOrDefault(source,0)+1))}
        if(sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY!=0) return
        val extras=sbn.notification.extras ?: return
        val title=extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        if(title !in source.titles) return
        val content=extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT) ?: return
        if(content.length>2048) return
        val payment=PaymentParser.parse(source,title,content.toString()) ?: return
        val input=NoticeDelivery(source,sbn.packageName,fileHash(sbn.key.toByteArray()),sbn.postTime,sbn.notification.`when`,payment)
        dispatch {
            if (permit(source) != epoch) {
                if (sample != null && token != null) diagnostics.failed(sample, token, "识别设置已变更，本次处理已取消")
                return@dispatch
            }
            if (sample != null && token != null) {
                try {
                    val owners = input.evidence.businessKey?.let { key ->
                        app.ledger.dao.noticesByBusiness(input.packageName, key).map { it.id }.toSet()
                    }.orEmpty()
                    val id = app.ledger.acceptNotice(input, System.currentTimeMillis())
                    if (id != null) diagnostics.processing(sample, token, id, owners)
                    else diagnostics.failed(sample, token, "样本已超过观察保留期")
                } catch (e: SQLiteException) {
                    diagnostics.failed(sample, token, "本机观察存储暂不可用")
                    throw e
                }
            } else app.ledger.acceptNotice(input,System.currentTimeMillis())
            drain(false)
            error.value=""
            changed()
        }
    }
    fun removed(sbn:StatusBarNotification) {
        val source=source(sbn) ?: return
        val epoch=permit(source) ?: return
        val slot=fileHash(sbn.key.toByteArray())
        val posted=sbn.postTime
        dispatch { if(permit(source)==epoch) app.ledger.dao.closeNotices(slot,posted) }
    }
    private fun changed() { changes.update {it+1} }
    internal fun notifyExternalChange() { changed() }
    fun cancel(id:String) = stop(WorkState.CANCELLED,id=id)
    private fun stop(state:WorkState,source:PaymentSource?=null,id:String?=null) = dispatch {
        if(app.ledger.dao.stopWork(state.name,source?.name,id)>0) changed()
    }
    private fun dispatch(work:()->Unit) { worker.execute { reporting(work) } }
    private fun reporting(work:()->Unit) {
        try { work() }
        catch(e:SQLiteException){ error.value="无法读写本机处理记录，请检查设备存储，并在账单中核对后补记。" }
    }
    private fun drain(signal:Boolean=true) {
        wake?.cancel(false); wake=null
        while(true) {
            val next=app.ledger.dao.nextWork() ?: return
            val source=PaymentSource.valueOf(next.source)
            val on=options.value
            val reason=when {
                source == PaymentSource.BANK_SMS -> when {
                    !hasSmsAccess() -> WorkState.REVOKED
                    !on.enabled || !isSmsEnabled() -> WorkState.CANCELLED
                    else -> null
                }
                !hasAccess() -> WorkState.REVOKED
                !on.enabled || source !in on.sources -> WorkState.CANCELLED
                else -> null
            }
            if(reason!=null) {app.ledger.dao.stopWork(reason.name,source.name,null); if(signal) changed();continue}
            val now=System.currentTimeMillis()
            val delay=requireNotNull(next.due)-now
            if(delay>0) { wake=worker.schedule({ reporting { drain() } },delay,TimeUnit.MILLISECONDS);return }
            val newTicket = app.ledger.attemptNotice(next.id,now)
            if (source != PaymentSource.SAMPLE) emitOverlayForWork(next.id, newTicket)
            if(signal) changed()
        }
    }

    private fun emitOverlayForWork(workId: String, newTicket: String?) {
        if (!app.overlayPopup.canShow() || !app.overlayPopup.isEnabledByUser()) return
        val payload = runCatching {
            app.ledger.atomic {
                val work = app.ledger.dao.work(workId) ?: return@atomic null
                if (work.state !in setOf(WorkState.BOOKED.name, WorkState.REVIEW.name)) return@atomic null
                val ownerId = work.owner ?: return@atomic null
                val obs = app.ledger.dao.receiptOwner(ownerId)
                val cents = obs.cents ?: return@atomic null
                val src = runCatching { PaymentSource.valueOf(obs.source) }.getOrNull()
                val stage = work.stage.removeSuffix("_PENDING")
                val review = app.ledger.dao.review(ownerId, stage)
                val rev = review?.ticketId?.let { app.ledger.dao.latest(it) }?.takeIf { it.deletedAt == null }
                val booked = work.state == WorkState.BOOKED.name
                if (booked && (newTicket == null || rev?.ticketId != newTicket || rev.version != 1)) return@atomic null
                val isIncome = rev?.type == Direction.INCOME || rev?.type == Direction.REFUND ||
                    obs.status == "REFUNDED" || obs.status == "RECEIVED"
                val view = app.ledger.view()
                val detailLine = if (booked && rev != null) {
                    val cat = rev.categoryId?.let { view.category(it).name } ?: rev.type.title
                    val acc = rev.accountId?.let { view.account(it)?.name } ?: "账户待确认"
                    "$cat · $acc"
                } else {
                    listOfNotNull(
                        obs.channel?.takeIf { it.isNotBlank() },
                        "请核对账户或确认归属",
                    ).joinToString(" · ")
                }
                PaymentOverlayPopup.Payload(
                    sourceLabel = src?.title ?: "支付观察",
                    title = obs.merchant?.takeIf { it.isNotBlank() } ?: obs.channel?.takeIf { it.isNotBlank() } ?: "新支付记录",
                    amountCents = rev?.cents ?: cents,
                    isIncome = isIncome,
                    statusBadge = if (booked) "已自动入账" else "待核对",
                    booked = booked,
                    detailLine = detailLine,
                    ticketId = rev?.ticketId,
                    ticketVersion = rev?.version ?: 0,
                )
            }
        }.getOrNull()
        if (payload != null) app.overlayPopup.showIfAllowed(payload)
    }
}

fun sendSample(context:Context,second:Boolean):Boolean {
    val manager=context.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(NotificationChannel(SAMPLE_CHANNEL,"虚构支付样本",NotificationManager.IMPORTANCE_LOW))
    val sample = if (second) 2 else 1
    val token = java.util.UUID.randomUUID().toString()
    val diagnostics = (context.applicationContext as YouyuApplication).recognition.diagnostics
    diagnostics.submitting(sample, token)
    if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(SAMPLE_CHANNEL).importance == NotificationManager.IMPORTANCE_NONE) {
        diagnostics.failed(sample, token, "通知或样本渠道已关闭，未投递")
        return false
    }
    val order=if(second) "SAMPLE-P5-0128" else "SAMPLE-P5-0028"
    val notice=Notification.Builder(context,SAMPLE_CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
        .setExtras(android.os.Bundle().apply { putInt("diagnosticSample", sample); putString("diagnosticRequest", token) })
        .setContentTitle("有余灵匣 · 虚构支付").setContentText("支付成功 ¥28.00；支付渠道：测试支付；商户：虚构面馆；交易单号："+order)
        .setVisibility(Notification.VISIBILITY_SECRET).setOnlyAlertOnce(true).build()
    try {
        manager.notify(SAMPLE_CHANNEL, 502 + sample, notice)
    } catch (_: SecurityException) {
        diagnostics.failed(sample, token, "系统未允许投递通知")
        return false
    }
    return true
}
