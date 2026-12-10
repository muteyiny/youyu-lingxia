package local.youyu.xiaozhang.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.SmsReceiptParser

/**
 * 本地银行动账短信广播接收器：
 * - Manifest 声明 android:permission="android.permission.BROADCAST_SMS"，仅接受系统短信服务投递；
 * - 按发件人拼接长短信（多 PDU），离线解析后把匹配结果交给 PaymentCapture 持久化；
 * - 原始短信正文绝不写入磁盘或日志。
 */
class SmsReceiptReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val app = context.applicationContext as YouyuApplication
        if (!app.recognition.canReceiveSms()) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val grouped = linkedMapOf<String, Pair<StringBuilder, Long>>()
        for (sms in messages) {
            val sender = sms.displayOriginatingAddress ?: sms.originatingAddress ?: ""
            val body = sms.displayMessageBody ?: sms.messageBody ?: continue
            val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            val entry = grouped.getOrPut(sender) { StringBuilder() to ts }
            entry.first.append(body)
        }
        val deliveries = grouped.mapNotNull { (sender, payload) ->
            SmsReceiptParser.parseToDelivery(sender, payload.first.toString(), payload.second)
        }
        if (deliveries.isEmpty()) return
        val pending = goAsync()
        app.recognition.receivedSms(deliveries, pending::finish)
    }
}
