package local.youyu.xiaozhang

import android.content.ComponentName
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import local.youyu.xiaozhang.platform.WechatReceiptService
import local.youyu.xiaozhang.store.PaymentSource
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.*
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class WechatReceiptServiceTest {
    @Test fun opensOnlyOptedInWechatDetailAndCancelsInFlightOnDisable() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val controller = Robolectric.buildService(WechatReceiptService::class.java).create()
        val service = controller.get()
        val capture = app.recognition
        val component = ComponentName(app,WechatReceiptService::class.java)
        Settings.Secure.putString(app.contentResolver,Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,component.flattenToString())
        ReflectionHelpers.callInstanceMethod<Unit>(service,"onServiceConnected")
        val window = AccessibilityWindowInfo.obtain()
        Shadows.shadowOf(window).setId(29)
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = "com.tencent.mm"
            isVisibleToUser = true
            text = "微信转账\n你已收款，资金已存入零钱\n￥12.30\n收款时间\n2025-12-01 09:10:11\n交易单号\nTEST-0001"
        }
        Shadows.shadowOf(root).setAccessibilityWindowInfo(window)
        Shadow.extract<ShadowAccessibilityService>(service).setRootInActiveWindow(root)
        fun enter(type: String, pkg: String = "com.tencent.mm") {
            val e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            e.packageName=pkg
            e.className=type
            Shadow.extract<ShadowAccessibilityRecord>(e).setWindowId(29)
            service.onAccessibilityEvent(e)
        }
        fun settle() = Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        val detail = "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI"
        capture.enable(true)
        capture.allow(PaymentSource.WECHAT,true)
        assertNull(capture.receiptPermission())
        enter(detail); settle()
        capture.enableReceiptPages(true)
        assertNotNull(capture.receiptPermission())
        enter(detail,"unrelated.application"); enter("com.tencent.mm.ui.LauncherUI"); settle()
        enter(detail); capture.allow(PaymentSource.WECHAT,false); settle()
        assertEquals(0L,capture.changes.value)
        capture.allow(PaymentSource.WECHAT,true)
        enter(detail); settle()
        runBlocking { withTimeout(10000) { capture.changes.first { it > 0 } } }
        val check = java.util.concurrent.FutureTask {
            val view = app.ledger.view()
            assertEquals(1230L,view.entries.single().cents)
            assertEquals("2025-12-01",view.entries.single().day)
        }
        Thread(check).start(); check.get()
        controller.destroy()
    }
}
