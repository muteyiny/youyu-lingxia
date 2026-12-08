package local.youyu.xiaozhang.platform

import android.service.notification.*
import kotlinx.coroutines.flow.MutableStateFlow

const val CHANNEL = "p2_fictional_payment"
const val NOTICE = 208

object ProbeEvents {
    val observation = MutableStateFlow("尚未收到虚构通知")
}

class DemoNotificationListener : NotificationListenerService() {
    private val recognition get()=(application as local.youyu.xiaozhang.YouyuApplication).recognition
    override fun onNotificationRemoved(sbn:StatusBarNotification){recognition.removed(sbn)}
    override fun onListenerConnected() { recognition.connection(true); ProbeEvents.observation.value = "监听服务已连接，等待虚构通知" }
    override fun onListenerDisconnected() { recognition.connection(false); ProbeEvents.observation.value = "监听服务已断开" }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        recognition.posted(sbn)
        if (sbn.packageName != packageName || sbn.id != NOTICE || sbn.tag != CHANNEL || sbn.notification.channelId != CHANNEL) return
        if (sbn.notification.extras.getLong("fictionalCents") == 2800L)
            ProbeEvents.observation.value = "已收到本应用的虚构支付通知 · ¥28.00"
    }
}
