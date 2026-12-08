package local.youyu.xiaozhang.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import local.youyu.xiaozhang.platform.CreditReminders
import local.youyu.xiaozhang.store.*

@Composable internal fun ColumnScope.BillingForm(model:LedgerModel,data:LedgerView,account:String,close:()->Unit,done:()->Unit) {
    val old=data.billing(account)
    var statement by rememberSaveable {mutableStateOf(old.statementNumber.toString())}
    var due by rememberSaveable {mutableStateOf(old.dueNumber.toString())}
    var offset by rememberSaveable {mutableIntStateOf(old.monthOffset)}
    var enabled by rememberSaveable {mutableStateOf(old.reminders)}
    var leads by rememberSaveable {mutableStateOf(old.leadDays)}
    var time by rememberSaveable {mutableStateOf(old.localTime)}
    val ctx=LocalContext.current
    var allowed by remember {mutableStateOf(CreditReminders.allowed(ctx))}
    val launcher=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){allowed=CreditReminders.allowed(ctx);model.run({Unit})}
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed=CreditReminders.allowed(ctx)
        onPauseOrDispose {}
    }
    EditorSheet("账期与还款提醒", close, !model.busy, footer = {
        Save(model,"保存账期与提醒"){model.run({
            val rule=defaultBilling(account).apply {
                statementNumber=statement.toIntOrNull() ?: 0;dueNumber=due.toIntOrNull() ?: 0;monthOffset=offset
                reminders=enabled;leadDays=leads.replace('，',',').split(",").joinToString(","){it.trim()};localTime=time.trim()
            }
            model.store.saveBilling(rule)
        }){done()}}
    }) {
        Note(data.accountCaption(requireNotNull(data.account(account))))
        Field("账单日号",statement,{statement=it},KeyboardType.Number)
        Field("到期日号",due,{due=it},KeyboardType.Number)
        Segments(listOf("当月到期","次月到期"),offset){offset=it}
        val rows=data.dues().filter {it.purchase.accountId==account}
        Note("修改日期影响本账户 "+rows.count {it.remaining>0}+" 个未结期的出账日与到期日，保留原归属月。已结清期及已还记录保留。短月按月末。")
        Label("系统提醒")
        val syncError by CreditReminders.lastError.collectAsState()
        syncError?.let {message->Note(message);Action("重新同步系统提醒"){CreditReminders.refresh(ctx)}}
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text("信用还款提醒",Modifier.weight(1f))
            PaperSwitch(enabled,{enabled=it})
        }
        DetailRow("锁屏提醒","仅显示提醒类型，隐藏金额")
        if(enabled) {
            Field("提前天数（逗号分隔，0 为当天）",leads,{leads=it})
            Field("当地时间（HH:mm）",time,{time=it})
            Note(if(allowed) "系统允许通知 · 声音遵循系统设置" else "系统通知未允许，账期仍会保存。")
            if(!allowed) {
                if(Build.VERSION.SDK_INT>=33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) Action("请求通知权限"){launcher.launch(Manifest.permission.POST_NOTIFICATIONS)}
                Action("打开系统通知设置"){ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,ctx.packageName))}
            }
        }
    }
}
