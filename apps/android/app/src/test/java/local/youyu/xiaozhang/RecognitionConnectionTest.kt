package local.youyu.xiaozhang

import android.content.ComponentName
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import local.youyu.xiaozhang.platform.DemoNotificationListener
import local.youyu.xiaozhang.store.DAILY
import local.youyu.xiaozhang.store.PaymentSource
import local.youyu.xiaozhang.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.*

@Implements(NotificationListenerService::class)
class RebindProbe {
    companion object {
        var requested: ComponentName? = null
        @Implementation @JvmStatic fun requestRebind(name: ComponentName) { requested = name }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w360dp-h800dp-mdpi", shadows = [RebindProbe::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RecognitionConnectionTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun foregroundStartsOneRecoveryForAPreviouslyGrantedListenerWithoutAFirstCallback() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val listener = ComponentName(app, DemoNotificationListener::class.java)
        app.getSharedPreferences("payment-recognition", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", true).putBoolean(PaymentSource.ALIPAY.name, true).commit()
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners", listener.flattenToString())
        val capture = app.recognition
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        RebindProbe.requested = null
        capture.foreground()
        assertEquals(listener, RebindProbe.requested)
        assertFalse(capture.connected.value)
        RebindProbe.requested = null
        capture.foreground()
        assertNull(RebindProbe.requested)
        looper.idleFor(3, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(listener, RebindProbe.requested)
        looper.idleFor(8, java.util.concurrent.TimeUnit.SECONDS)
        RebindProbe.requested = null
        capture.foreground()
        assertNull(RebindProbe.requested)
        assertTrue(capture.requestNotificationReconnect())
        capture.connection(true)
        assertTrue(capture.connected.value)
    }

    @Test fun grantingInSettingsAndChoosingSourcesRespectTheUsersSwitches() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val capture = app.recognition
        val listener = ComponentName(app, DemoNotificationListener::class.java)
        val grant = "enabled_notification_listeners"
        RebindProbe.requested = null
        capture.enable(true)
        capture.allow(PaymentSource.ALIPAY, true)
        capture.foreground()
        assertNull(RebindProbe.requested)
        Settings.Secure.putString(app.contentResolver, grant, listener.flattenToString())
        capture.foreground()
        assertEquals(listener, RebindProbe.requested)
        capture.allow(PaymentSource.ALIPAY, false)
        capture.allow(PaymentSource.BANK_SMS, true)
        RebindProbe.requested = null
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(12, java.util.concurrent.TimeUnit.SECONDS)
        capture.foreground()
        assertNull(RebindProbe.requested)
        capture.allow(PaymentSource.WECHAT, true)
        assertEquals(listener, RebindProbe.requested)
        capture.enable(false)
        RebindProbe.requested = null
        capture.foreground()
        assertNull(RebindProbe.requested)
    }

    @Test fun aFreshAccessibilityCallbackIsRequiredAfterRevocationAndRegrant() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val capture = app.recognition
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val service = ComponentName(app, local.youyu.xiaozhang.platform.WechatReceiptService::class.java)
        Settings.Secure.putString(app.contentResolver, key, service.flattenToString())
        capture.pageConnection(true)
        assertTrue(capture.pageConnected.value)
        Settings.Secure.putString(app.contentResolver, key, "")
        capture.foreground()
        assertFalse(capture.pageConnected.value)
        Settings.Secure.putString(app.contentResolver, key, service.flattenToString())
        capture.foreground()
        assertTrue(capture.pageAccess.value)
        assertFalse(capture.pageConnected.value)
        capture.pageConnection(true)
        assertTrue(capture.pageConnected.value)
    }

    @Test fun unansweredReconnectRefreshesEnabledListenerOnceAndStopsAfterTimeoutOrRevocation() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val listener = ComponentName(app, DemoNotificationListener::class.java)
        val capture = app.recognition
        val grant = "enabled_notification_listeners"
        val looper = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
        Settings.Secure.putString(app.contentResolver, grant, listener.flattenToString())
        assertTrue(capture.requestNotificationReconnect())
        assertFalse(capture.requestNotificationReconnect())
        looper.idleFor(3, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, app.packageManager.getComponentEnabledSetting(listener))
        assertEquals(local.youyu.xiaozhang.platform.ListenerReconnect.Refreshing, capture.reconnectState.value)
        assertEquals(listener.flattenToString(), Settings.Secure.getString(app.contentResolver, grant))
        looper.idleFor(8, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(local.youyu.xiaozhang.platform.ListenerReconnect.TimedOut, capture.reconnectState.value)
        assertFalse(capture.connected.value)
        assertTrue(capture.requestNotificationReconnect())
        Settings.Secure.putString(app.contentResolver, grant, "")
        capture.refreshAccess()
        looper.idleFor(12, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(local.youyu.xiaozhang.platform.ListenerReconnect.Idle, capture.reconnectState.value)
        assertEquals(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED, app.packageManager.getComponentEnabledSetting(listener))
    }

    @Test fun developerOptionsShowObservedHistoryAndOfflineSmsResult() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val view = onDisk { app.ledger.initialize(); app.ledger.view() }
        val capture = app.recognition
        Settings.Secure.putString(app.contentResolver, "enabled_notification_listeners",
            ComponentName(app, DemoNotificationListener::class.java).flattenToString())
        capture.refreshAccess()
        val diagnostics = capture.diagnostics
        val size = diagnostics.events.value.size
        capture.refreshAccess()
        assertEquals(size, diagnostics.events.value.size)
        assertTrue(capture.requestNotificationReconnect())
        assertFalse(capture.connected.value)
        assertTrue(diagnostics.events.value.first().description.contains("请求系统重连"))
        capture.connection(true)
        repeat(13) { capture.pageConnection(true); capture.pageConnection(false) }
        val history = diagnostics.events.value
        assertEquals(24, history.size)
        assertEquals("页面采集 · 服务已断开，原因未知", history.first().description)
        val restored = local.youyu.xiaozhang.platform.RecognitionDiagnostics(app.getSharedPreferences("recognition-diagnostics", 0))
        assertEquals(history, restored.events.value)
        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                val model = ViewModelProvider(activity)[LedgerModel::class.java]
                activity.setContent { PaperTheme(false) { RecognitionEcoHub(model, view) } }
            }
            ui.onNode(hasText("开发者选项") and hasClickAction()).performScrollTo().performClick()
            ui.onNodeWithText("系统服务").assertExists()
            ui.onNodeWithText("查看全部 24 条记录").performScrollTo().performClick()
            ui.onNodeWithText("收起记录").performScrollTo().performClick()
            ui.onNodeWithText("发送虚构样本 1").assertIsNotEnabled()
            org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            scene.onActivity { capture.enable(true); capture.allow(PaymentSource.SAMPLE, true) }
            ui.onNodeWithText("发送虚构样本 1").performScrollTo().performClick()
            ui.onNodeWithText("样本 1 · 本次运行回调 0 次 · 已请求投递，等待系统回调").assertExists()
            ui.onNodeWithText("测试短信解析").performScrollTo().performClick()
            ui.onNodeWithText("示例解析通过", substring=true).assertExists()
            assertNull(capture.callbacks.value[PaymentSource.BANK_SMS])
        }
    }

    @Test fun rebindUsesExistingGrantAndWaitsForCallbackAndSourcesHaveOneEntry() {
        val app = RuntimeEnvironment.getApplication() as YouyuApplication
        val view = onDisk { app.ledger.initialize(); app.ledger.view() }
        val capture = app.recognition
        val listener = ComponentName(app, DemoNotificationListener::class.java)
        val grant = "enabled_notification_listeners"
        RebindProbe.requested = null
        capture.enable(true)
        capture.allow(PaymentSource.ALIPAY, true)
        Settings.Secure.putString(app.contentResolver, grant, listener.flattenToString())

        ActivityScenario.launch(MainActivity::class.java).use { scene ->
            scene.onActivity { activity ->
                val model = ViewModelProvider(activity)[LedgerModel::class.java]
                activity.setContent { PaperTheme(false) { RecognitionEcoHub(model, view) } }
            }
            fun tap(s: String) { ui.onNode(hasText(s) and hasClickAction()).performScrollTo().performClick(); ui.waitForIdle() }
            fun back() { scene.onActivity { it.onBackPressedDispatcher.onBackPressed() }; ui.waitForIdle() }
            tap("权限")
            tap("通知识别等待系统连接")
            ui.onNodeWithText("选择通知来源").assertDoesNotExist()
            tap("为什么需要此权限？")
            ui.onNodeWithText("读取已选支付应用的新通知", substring = true).assertExists()
            tap("重新连接")
            assertEquals(listener, RebindProbe.requested)
            ui.onNodeWithText("已请求系统重新连接，等待服务响应。").assertExists()
            ui.onNodeWithText("服务连接 · 等待连接").assertExists()
            assertEquals(listener.flattenToString(), Settings.Secure.getString(app.contentResolver, grant))
            scene.onActivity { capture.connection(true) }
            ui.onNodeWithText("服务连接 · 已连接").assertExists()
            ui.onNodeWithText("重新连接").assertDoesNotExist()
            ui.onNodeWithText("已请求系统重新连接，等待服务响应。").assertDoesNotExist()
            RebindProbe.requested = null
            assertFalse(capture.requestNotificationReconnect())
            val help = "无障碍服务自动关闭怎么办？"
            ui.onNodeWithText(help).assertDoesNotExist()
            tap("页面采集")
            tap(help)
            ui.onNodeWithText("应用启动管理", substring = true).performScrollTo().assertIsDisplayed()
            tap("为什么需要此权限？")
            ui.onNodeWithText("通知有时缺少完整账单详情", substring = true).assertExists()
            tap(help)
            ui.onNodeWithText("应用启动管理", substring = true).assertDoesNotExist()
            ui.onNodeWithText("选择微信来源").assertDoesNotExist()
            back()
            tap("监听来源")
            tap("! 需授无障碍权限 →")
            ui.onNodeWithText("支持的页面 · 微信支付转账收款详情（来源未启用）").assertExists()
            back()
            ui.onNodeWithText("支付与收款页面（无障碍采集）").assertExists()
            back()
            tap("权限")
            ui.onNodeWithText("设置说明").assertDoesNotExist()
            Settings.Secure.putString(app.contentResolver, grant, "")
            scene.onActivity { capture.connection(false) }
            assertFalse(capture.requestNotificationReconnect())
            assertNull(RebindProbe.requested)
            tap("通知识别")
            ui.onNodeWithText("重新连接").assertDoesNotExist()
        }
    }
}
