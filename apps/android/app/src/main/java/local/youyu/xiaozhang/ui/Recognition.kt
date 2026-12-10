package local.youyu.xiaozhang.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import local.youyu.xiaozhang.YouyuApplication
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Observation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable internal fun ToggleRow(title: String, on: Boolean, change: (Boolean) -> Unit) =
    SwitchRow(title, on, change, divider = false)
@Composable internal fun RecognitionSettings(openQueue:()->Unit) {
    val context=LocalContext.current
    val capture=(context.applicationContext as YouyuApplication).recognition
    val options by capture.options.collectAsState()
    val access by capture.access.collectAsState()
    val connected by capture.connected.collectAsState()
    val error by capture.error.collectAsState()
    val revoked by capture.lastRevoked.collectAsState()
    var feedback by remember {mutableStateOf("")}
    val settings=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){capture.refreshAccess()}
    Title("支付识别设置")
    Panel {
        ToggleRow("启用支付识别",options.enabled,capture::enable)
        Note("系统通知授权后，可读取已选来源的支付通知。观察保存在本机 30 天。可核实的支付会记入默认账本，信息不足时留待核对。关闭开关可停止接收。")
    }
    Label("系统通知使用权")
    if(revoked!=0L) Note("最近撤回授权 · "+time(revoked))
    Note(if(!access) "未授权" else if(connected) "已授权 · 监听已连接" else "已授权 · 等待系统连接")
    Action("打开系统通知使用权设置"){
        try {settings.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))}
        catch(e:ActivityNotFoundException){feedback="请在系统设置中查找通知使用权。"}
    }
    Label("无障碍页面采集")
    val pages by capture.receiptPages.collectAsState()
    val pageAccess by capture.pageAccess.collectAsState()
    val pageConnected by capture.pageConnected.collectAsState()
    ToggleRow("自动记录支付页面",pages,capture::enableReceiptPages)
    if (pages) {
        Note("打开已支持的支付或收款详情页时，可读取金额、到账时间和交易号摘要。信息齐全时自动入账，其余可在支付观察中确认。")
        Note(when {
            !options.enabled -> "请先开启支付识别"
            WechatReceiptPage.source !in options.sources -> "请启用${WechatReceiptPage.source.title}来源"
            !pageAccess -> "请在无障碍设置中开启「有余灵匣」"
            !pageConnected -> "已授权 · 等待系统连接"
            else -> "无障碍页面采集已连接"
        })
        Action("打开无障碍设置") {
            try { settings.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            catch (_: ActivityNotFoundException) { feedback = "请在系统设置中查找无障碍服务。" }
        }
    }
    Label("启用来源")
    Panel {
        FORMAL_PAYMENT_SOURCES.forEach {source->
            ToggleRow(source.title,source in options.sources){capture.allow(source,it)}
        }
    }
    Note("仅保存识别状态、时间和通知明确给出的金额、商家、付款线索等。业务号仅留摘要和尾号。关闭来源即停止接收该范围的新观察，手工记账可照常使用。")
    Action("查看支付观察",openQueue)
    if(error.isNotEmpty()) Note(error,colors.error)
    if(feedback.isNotEmpty()) Note(feedback)
}
private fun time(at:Long)=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))
private fun Observation.amountLabel() = when {
    stage == null -> "金额待核对"
    replayCurrencyIssue != null || needsCurrencyConfirmation -> "金额待确认"
    unverifiedLegacyAmount -> "记录数值 "+Money.decimal(requireNotNull(cents))
    else -> cents?.let(Money::display) ?: "金额待确认"
}

private fun Observation.stateLabel() = when (stage) {
    NoticeStage.PAYMENT_PENDING.name -> "支付处理中"
    NoticeStage.REFUND_PENDING.name -> "退款待到账"
    NoticeStage.REPAYMENT_PENDING.name -> "还款处理中"
    else -> PaymentState.valueOf(status).title
}

private fun reasons(row:Observation, confirmed: Boolean)=buildList {
    row.replayCurrencyIssue?.let { add("重投通知：" + AmountIssue.valueOf(it).title + "，请核对原凭证") }
    if (row.currencyHistory.any { it.readingStage == null }) add("早期回执的币种待核对，当时的资金用途未保存")
    if (row.stage == null) add("旧版观察缺少币种和资金线索用途，请对照原凭证")
    if(row.status==PaymentState.UNKNOWN.name) add("通知未明确最终状态")
    if(row.needsCurrencyConfirmation) add("通知未明确人民币金额，请核对原凭证")
    if(row.conflictingEvidence) add("同一交易号的通知线索不一致，请对照核实")
    if(row.cents==null) add(row.amountIssue?.let { AmountIssue.valueOf(it).title } ?: "通知没有可确认的金额")
    if(row.businessKey==null) add("缺少可靠交易号")
    if(row.merchant==null) add("商家待确认")
    if(!confirmed) add(if(row.fundingHint==null) "通知未给出资金账户 · 账户待确认" else "资金账户待确认")
}

private fun historicalCurrencyNotes(row: Observation): List<String> = row.currencyHistory.map { receipt ->
    val stage = receipt.readingStage
    val amount = receipt.readingCents
    val reason = AmountIssue.valueOf(receipt.digest.substringAfter('!')).title
    when {
        stage == null -> "早期回执 · $reason（当时的用途和数值待核对）"
        stage == row.stage && amount != null && amount == row.cents -> "旧版记录数值 · "+Money.decimal(amount)+"（币种待核对）"
        else -> {
            val label = when (NoticeStage.valueOf(stage)) {
                NoticeStage.PAYMENT, NoticeStage.PAYMENT_PENDING -> "历史支付"
                NoticeStage.INCOME -> "历史入账"
                NoticeStage.REFUND, NoticeStage.REFUND_PENDING -> "历史退款"
                NoticeStage.REPAYMENT, NoticeStage.REPAYMENT_PENDING -> "历史还款"
                NoticeStage.UNSPECIFIED -> "历史通知"
            }
            if (amount == null) "$label · $reason" else "$label · "+Money.decimal(amount)+"（币种待核对）"
        }
    }
}.distinct()

@Composable internal fun ObservationList(
    model: LedgerModel,
    data: LedgerView,
    settings: () -> Unit,
    pendingOnly: Boolean = false,
) {
    val app=LocalContext.current.applicationContext as YouyuApplication
    val changes by app.recognition.changes.collectAsState()
    var limit by rememberSaveable {mutableIntStateOf(25)}
    var rows by remember {mutableStateOf<List<Observation>?>(null)}
    var pages by remember { mutableStateOf(emptyList<LedgerDb.WechatReceipt>()) }
    var jobs by remember {mutableStateOf(emptyList<LedgerDb.NoticeWork>())}
    var diagnostics by rememberSaveable {mutableStateOf(false)}
    var failed by remember {mutableStateOf(false)}
    var retry by remember {mutableIntStateOf(0)}
    var selected by rememberSaveable {mutableStateOf<String?>(null)}
    val queryLimit = limit + 1
    LaunchedEffect(changes,queryLimit,pendingOnly,retry,data) {
        try {
            val result=withContext(Dispatchers.IO){app.ledger.atomic {
                val now=System.currentTimeMillis()
                if (!pendingOnly) app.ledger.cleanNoticeHistory(now)
                val cutoff = now - OBSERVATION_AGE
                val observations = app.ledger.dao.businessObservations(cutoff, if (pendingOnly) Int.MAX_VALUE else queryLimit)
                app.ledger.decorateCurrency(observations)
                val receipts = if (pendingOnly) app.ledger.dao.retainedWechatReceipts(cutoff) else app.ledger.dao.recentWechatReceipts(cutoff,queryLimit)
                Triple(observations,app.ledger.dao.businessWork(cutoff,queryLimit),receipts)
            }}
            rows=result.first; jobs=result.second; pages=result.third; failed=false
        }
        catch(e:SQLiteException){failed=true}
    }
    val shownRows = remember(rows, data, pendingOnly) {
        val raw = rows ?: return@remember null
        if (pendingOnly) pendingObservationItems(data, raw) else raw
    }
    val shownPages = remember(pages, pendingOnly) {
        if (pendingOnly) pendingWechatReceipts(pages) else pages
    }
    val row=rows?.find {it.id==selected}
    if (!pendingOnly || row != null) Title(if(row==null) "支付观察" else "观察详情")
    if(failed){Note("观察列表读取失败。",colors.error);Action("重新读取"){retry++};return}
    if(row!=null){
        Label(PaymentSource.valueOf(row.source).title)
        AmountLine(row.stateLabel(),row.amountLabel())
        if (row.stage == null) row.cents?.let { Note("旧版记录数值 · "+Money.decimal(it)+"（币种待核对）") }
        historicalCurrencyNotes(row).forEach { Note(it) }
        val fromSms = row.source == PaymentSource.BANK_SMS.name
        Note(if (fromSms) "来源 · 银行动账短信" else "通知来源 · "+row.sourcePackage)
        Note("首次投递 · "+time(row.firstPost));Note("最近投递 · "+time(row.lastPost))
        Note("支付渠道 · "+(row.channel ?: "通知未提供"))
        Note("商家 · "+(row.merchant ?: "待确认"))
        val accountLabel = when(row.stage) {
            null -> "旧版资金线索"
            NoticeStage.INCOME.name -> "入账账户线索"
            NoticeStage.REFUND.name, NoticeStage.REFUND_PENDING.name -> "退款到账账户线索"
            NoticeStage.PAYMENT.name, NoticeStage.PAYMENT_PENDING.name -> "付款线索"
            else -> "资金线索"
        }
        Note(accountLabel+" · "+(row.fundingHint ?: "待确认"))
        key(row.id,row.stage,row.revision) { NoticeActions(model,data,row) }
        if (!fromSms) {
            Note("业务交易号 · "+(row.numberTail?.let {"尾号 "+it} ?: "未提供"))
            Note("首次系统通知标识 · "+row.slot.take(12))
            row.lastSlot?.let { Note("最近系统通知标识 · "+it.take(12)) }
        }
        Note("观察标识 · "+row.id)
        Note("内容版本 · "+row.revision)
        val pending = reasons(row,data.reviewOf(row)?.accountId != null)
        if (pending.isNotEmpty()) { Label("待核对原因");Note(pending.joinToString("；")) }
        Note(if (fromSms) "金额和账户线索来自收到的银行短信。" else "金额、状态、商家和付款线索取自该来源的通知；系统提供来源应用与投递时间。")
        Action("返回观察列表"){selected=null}
    } else {
        Note(if (pendingOnly) "仅显示未入账、未忽略的待核对项，与顶部角标计数一致。" else "最近 30 天 · 查看入账结果和待核对的支付")
        Action(if(diagnostics) "收起处理记录" else "查看处理记录"){diagnostics=!diagnostics}
        if(diagnostics) {
            Note("保留最近 30 天。没有识别结果时，先查账单；消费从首页记一笔，还本金从资产页记一笔还款。")
            if(jobs.isEmpty()) Note("暂无处理记录")
            jobs.take(limit).forEach { job -> Panel {
                Note(PaymentSource.valueOf(job.source).title+" · "+time(job.posted)+" · "+job.id.take(8))
                Note(WorkState.valueOf(job.state).caption+" · 已尝试 "+job.attempts+" 次")
                job.owner?.let { owner -> if(rows.orEmpty().any { it.id==owner }) Action("查看对应观察"){selected=owner} }
                job.due?.let { due -> if(job.attempts>0) Note("下次处理 · "+time(due));Action("取消处理"){app.recognition.cancel(job.id)} }
            }}
            if(jobs.size>limit) Action("查看更多处理记录"){limit+=25}
        }
        if (shownPages.isNotEmpty()) Label("页面采集详情")
        shownPages.take(limit).forEach { page -> key(page.id) { WechatReceiptReview(model,data,page) } }
        if(shownRows==null) Note("正在读取观察")
        else if(shownRows.isEmpty() && shownPages.isEmpty()) EmptyState(
            if (pendingOnly) "暂无待核对项" else "暂无支付观察",
            if (pendingOnly) "当前没有待确认的通知账单或页面采集记录。" else "在自动记账设置中启用来源并授予系统权限后，这里会显示本地观察。",
        )
        shownRows.orEmpty().take(limit).forEach {o->Panel(Modifier.clickable {selected=o.id}){
            AmountLine(PaymentSource.valueOf(o.source).title,o.amountLabel())
            Note(time(o.lastPost)+" · "+o.stateLabel())
            o.numberTail?.let { Note((if (o.source == PaymentSource.BANK_SMS.name) "银行卡尾号 " else "交易号尾号 ") + it) }
            val decision=data.reviewOf(o)
            val status=when {
                data.numberConflict(o,decision)!=null -> "账单归属待裁决"
                decision?.ticketId!=null -> "已关联账单"
                else -> "待核对"
            }
            Note(listOfNotNull(o.merchant,status).joinToString(" · "))
            reasons(o,decision?.accountId != null).takeIf { it.isNotEmpty() }?.let { Note(it.joinToString("；")) }
        }}
        if(shownRows.orEmpty().size>limit || shownPages.size>limit) Action("查看更多观察"){limit+=25}
    }
}
