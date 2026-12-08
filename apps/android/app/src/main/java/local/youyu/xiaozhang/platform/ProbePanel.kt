package local.youyu.xiaozhang.platform

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import local.youyu.xiaozhang.ui.*

@Composable fun ProbePanel() {
    val context=LocalContext.current
    val manager=context.getSystemService(NotificationManager::class.java)
    val autofill=context.getSystemService(AutofillManager::class.java)
    val listener=ComponentName(context,DemoNotificationListener::class.java)
    fun listenerAllowed() = Settings.Secure.getString(context.contentResolver,"enabled_notification_listeners")
        .orEmpty().split(':').any { ComponentName.unflattenFromString(it)==listener }
    var access by remember { mutableStateOf(listenerAllowed()) }
    var enabled by remember { mutableStateOf(autofill?.hasEnabledAutofillServices()==true) }
    var feedback by remember { mutableStateOf("") }
    val result=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        access=listenerAllowed(); enabled=autofill?.hasEnabledAutofillServices()==true
    }
    fun launch(intent: Intent) {
        try { result.launch(intent) }
        catch (_: ActivityNotFoundException) { feedback="本机没有可打开的系统入口。" }
    }
    fun post() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"虚构支付验证",NotificationManager.IMPORTANCE_LOW))
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL).importance==NotificationManager.IMPORTANCE_NONE) {
            feedback="系统已关闭测试通知"; return
        }
        val notification=Notification.Builder(context,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("虚构支付 · 测试通知").setContentText("巷口面馆 · ¥28.00")
            .setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true).build()
        notification.extras.putLong("fictionalCents",2800L)
        ProbeEvents.observation.value="已请求发送，等候监听回调"
        manager.notify(CHANNEL,NOTICE,notification)
        feedback="已调用系统通知接口"
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) post() else feedback="通知权限未授予，未发送"
    }
    Title("系统能力验证")
    Label("支付观察")
    Note("通知访问 · " + if (access) "已允许" else "未允许")
    OutlinedButton(onClick={launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}) { Text("打开通知访问设置") }
    Button(onClick={
        if (Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS) else post()
    }) { Text("发送虚构支付通知") }
    Note(ProbeEvents.observation.collectAsState().value)
    Label("跨应用填充")
    Note("本应用的填充服务 · " + if (enabled) "已启用" else "未启用")
    OutlinedButton(onClick={launch(Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,Uri.parse("package:"+context.packageName)))}) { Text("设置系统自动填充") }
    if (feedback.isNotEmpty()) Note(feedback)
}
