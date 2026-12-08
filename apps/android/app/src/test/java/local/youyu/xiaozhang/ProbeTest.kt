package local.youyu.xiaozhang

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import local.youyu.xiaozhang.platform.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class ProbeTest {
    @Test fun manifestRequiresSystemBindPermissions() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        fun permission(type: Class<*>) = ctx.packageManager.getServiceInfo(ComponentName(ctx,type),0).permission
        assertEquals(android.Manifest.permission.BIND_AUTOFILL_SERVICE,permission(VaultAutofillService::class.java))
        assertEquals(android.Manifest.permission.BIND_NOTIFICATION_LISTENER_SERVICE,permission(DemoNotificationListener::class.java))
    }
    @Test fun listenerOnlyAcceptsItsOwnFictionalEvent() {
        val controller=Robolectric.buildService(DemoNotificationListener::class.java).create()
        val service=controller.get()
        val notification=Notification.Builder(service,CHANNEL).build().apply { extras.putLong("fictionalCents",2800L) }
        fun event(pkg: String) = StatusBarNotification(pkg,pkg,NOTICE,CHANNEL,10000,1,0,notification,Process.myUserHandle(),0L)
        service.onListenerConnected()
        service.onNotificationPosted(event("example.unrelated"))
        assertEquals("监听服务已连接，等待虚构通知",ProbeEvents.observation.value)
        service.onNotificationPosted(event(service.packageName))
        assertEquals("已收到本应用的虚构支付通知 · ¥28.00",ProbeEvents.observation.value)
        service.onListenerDisconnected()
        assertEquals("监听服务已断开",ProbeEvents.observation.value)
        controller.destroy()
    }
}
