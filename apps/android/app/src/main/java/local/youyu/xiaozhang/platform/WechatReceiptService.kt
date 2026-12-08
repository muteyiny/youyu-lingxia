package local.youyu.xiaozhang.platform

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.ReceivedTransfer
import local.youyu.xiaozhang.store.WechatReceiptPage
import java.util.UUID

class WechatReceiptService : AccessibilityService() {
    private val capture get() = (application as YouyuApplication).recognition
    private val handler = Handler(Looper.getMainLooper())
    private var window = -1
    private var opening = ""
    private var generation = -1L
    private var finished = false
    private var lastSample = 0L
    private var reading: ReceivedTransfer? = null
    private var previous: ReceivedTransfer? = null
    private var disagreed = false

    override fun onServiceConnected() { super.onServiceConnected(); capture.pageConnection(true) }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() != WECHAT) return
        val entering = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (window < 0 && (!entering || event.className?.toString() != DETAIL)) return
        if (!entering && (finished || event.windowId != window)) return
        val active = capture.receiptPermission()
        if (active == null) { clear(); return }
        if (entering) {
            val type = event.className?.toString().orEmpty()
            if (type == DETAIL && event.windowId >= 0) {
                if (window == event.windowId && generation == active) return
                finish()
                clear()
                window = event.windowId
                generation = active
                opening = UUID.randomUUID().toString()
                sample()
                for (delay in listOf(250L,750L,1500L,3000L)) handler.postDelayed({ sample() },delay)
                handler.postDelayed({ finish() },3200L)
            } else if (type.startsWith("com.tencent.mm.")) {
                finish()
                clear()
            }
        } else if (!finished && event.windowId == window && window >= 0 && SystemClock.uptimeMillis()-lastSample >= 150) {
            sample()
        }
    }

    private fun detailRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active?.windowId == window) return active
        active?.recycle()
        val visible = windows
        return try { visible.firstOrNull { it.id == window && (it.isActive || it.isFocused) }?.root }
        finally { visible.forEach { it.recycle() } }
    }

    private fun sample() {
        if (finished || capture.receiptPermission() != generation) return
        val root = detailRoot() ?: return
        try {
            if (root.windowId != window || root.packageName?.toString() != WECHAT) return
            lastSample = SystemClock.uptimeMillis()
            val lines = ArrayList<String>()
            var count = 0
            fun visit(node: AccessibilityNodeInfo, depth: Int): Boolean {
                if (++count > 1000 || depth > 65) return false
                if (node.isPassword || node.packageName?.toString() != WECHAT) return true
                if (node.isVisibleToUser) for (value in listOf(node.text,node.contentDescription)) {
                    if (value == null || value.length > 600) continue
                    value.toString().lineSequence().map(String::trim).filter(String::isNotEmpty).forEach {
                        if (lines.lastOrNull() != it) lines.add(it)
                    }
                }
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    try { if (!visit(child,depth+1)) return false } finally { child.recycle() }
                }
                return true
            }
            val parsed = if (visit(root,0)) WechatReceiptPage.parse(lines) else null
            reading = parsed
            if (parsed != null) {
                val old = previous
                if (old != null && (old.cents != parsed.cents ||
                        old.at != null && parsed.at != null && old.at != parsed.at ||
                        old.businessKey != null && parsed.businessKey != null && old.businessKey != parsed.businessKey)) disagreed = true
                previous = parsed.copy(at=parsed.at ?: old?.at,businessKey=parsed.businessKey ?: old?.businessKey)
            }
        } finally { root.recycle() }
    }

    private fun finish() {
        handler.removeCallbacksAndMessages(null)
        if (window < 0 || finished) return
        finished = true
        val page = reading ?: return
        if (!disagreed && capture.receiptPermission() == generation)
            capture.receivedPage(generation,opening,page,System.currentTimeMillis())
    }

    private fun clear() {
        handler.removeCallbacksAndMessages(null)
        window = -1
        reading = null
        previous = null
        disagreed = false
        finished = false
    }

    override fun onInterrupt() = clear()
    override fun onUnbind(intent: Intent?): Boolean {
        clear()
        capture.pageConnection(false)
        return super.onUnbind(intent)
    }
    override fun onDestroy() { clear(); capture.pageConnection(false); super.onDestroy() }

    private companion object {
        const val WECHAT = "com.tencent.mm"
        const val DETAIL = "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI"
    }
}
