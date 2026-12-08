package local.youyu.xiaozhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import java.time.*
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.*

@Composable internal fun ColumnScope.CreditSheet(title:String,close:()->Unit,busy:Boolean,repay:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(title,Modifier.weight(1f),style=PaperType.sheetTitle)
        CloseButton(close,!busy)
    }
    HorizontalDivider(color=colors.outlineVariant)
    Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    if(repay!=null) {
        HorizontalDivider(color=colors.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            LineButton(close,Modifier.weight(1f)){Text("返回")}
            PrimaryButton(repay,Modifier.weight(1f)){Text("记一笔还款")}
        }
    }
}
@Composable internal fun CreditDetail(data:LedgerView,a:Account,create:()->Unit,plan:(String)->Unit,settings:()->Unit,edit:()->Unit) {
    DetailRow("类型","信用账户 · "+a.kind)
    if(a.tail.isNotBlank()) DetailRow("尾号",a.tail)
    DetailRow("当前欠款",data.creditCaption(a).removePrefix("欠款 "))
    val rule=data.billing(a.id)
    DetailRow("账期","每月 ${rule.statementNumber} 日出账 · ${if(rule.monthOffset==1) "次月" else "当月"} ${rule.dueNumber} 日到期")
    DetailRow("还款提醒",if(rule.reminders) rule.leads().joinToString(" / "){if(it==0) "当天" else "提前 ${it} 天"}+" "+rule.localTime else "已关闭")
    Note("购买时一次计入支出，偿还本金抵减欠款，实付费用单列。")
    Action("登记分期购买",create)
    Action("账期与还款提醒",settings)
    val contracts=data.dues().filter {it.purchase.accountId==a.id}.groupBy {it.purchase.ticketId}
    Label("分期明细")
    if(contracts.isEmpty()) Note("暂无分期。已有信用消费可从账单详情建立分期。")
    for((id,rows) in contracts) Action(data.billName(rows.first().purchase)+" · "+rows.size+" 期 · 剩余 "+Money.display(rows.sumOf {it.remaining})) {plan(id)}
    Note("没有期次依据的欠款与还款待核对。")
    Action("编辑账户资料",edit)
}
@Composable internal fun PlanDetail(data:LedgerView,purchase:Revision,edit:()->Unit,repay:()->Unit,settings:()->Unit) {
    val rows=data.dues().filter {it.purchase.ticketId==purchase.ticketId}.sortedBy {it.term.number}
    Note(data.accountCaption(requireNotNull(data.account(purchase.accountId)))+" · "+rows.size+" 期")
    AmountLine("购买本金",Money.display(purchase.cents))
    AmountLine("未还本金",Money.display(rows.sumOf {it.principalLeft}))
    AmountLine("未付费用",Money.display(rows.sumOf {it.feeLeft}))
    val account=requireNotNull(purchase.accountId)
    val rule=data.billing(account)
    val cycles=rows.filter {it.remaining>0}.map {it.term.statementDate.take(7)}.toSet()
    val zone=ZoneId.systemDefault()
    val slots=data.reminderSlots(zone,data.delivered).filter {it.account==account && it.cycle in cycles && it.at>=Instant.now()}
    when {
        rows.all {it.remaining==0L} -> Note("已结清 · 无待提醒")
        !rule.reminders -> Note("本账户已关闭还款提醒")
        slots.isEmpty() -> Note("本合同没有未来提醒")
        else -> Note("下次计划提醒 · "+slots.first().at.atZone(zone).toLocalDateTime().toString().replace('T',' '))
    }
    if(rows.any {it.remaining>0} && rule.reminders && !local.youyu.xiaozhang.platform.CreditReminders.allowed(androidx.compose.ui.platform.LocalContext.current)) {
        Note("系统通知未允许，计划提醒尚不能投递。")
        Action("查看通知权限",settings)
    }
    Action("记一笔还款",repay)
    Action("更正分期与归期",edit)
    for(d in rows) Panel {
        AmountLine("第 ${d.term.number} 期",if(d.remaining==0L) "已结清" else "剩余 "+Money.display(d.remaining))
        Note("出账 ${d.term.statementDate} · 到期 ${d.term.dueDate}")
        Note("应还本金 "+Money.display(d.term.principal)+" · 费用 "+Money.display(d.term.fee))
        Note("已还本金 "+Money.display(d.paid)+" · 已付费用 "+Money.display(d.feesPaid))
        if(d.refunded>0) Note("已确认冲减 "+Money.display(d.refunded))
    }
}
@Composable internal fun ColumnScope.PlanForm(model:LedgerModel,data:LedgerView,id:String,old:Revision?,account:String,defaultBook:String,close:()->Unit,done:()->Unit) {
    val rule=data.billing(account)
    val existing=data.terms.filter {it.ticketId==id}.sortedBy {it.number}
    val version=rememberSaveable {old?.version ?: 0}
    var amount by rememberSaveable {mutableStateOf(old?.let {Money.decimal(it.cents)}.orEmpty())}
    var day by rememberSaveable {mutableStateOf(old?.day ?: LocalDate.now().toString())}
    var book by rememberSaveable {mutableStateOf(old?.bookId ?: defaultBook)}
    val cats=data.categoryChoices(book,Direction.EXPENSE,old?.categoryId)
    var category by rememberSaveable(book) {mutableStateOf(old?.categoryId?.takeIf {x->cats.any {it.id==x}} ?: cats.firstOrNull()?.id)}
    var merchant by rememberSaveable {mutableStateOf(old?.merchant.orEmpty())}
    var count by rememberSaveable {mutableStateOf(existing.size.takeIf {it>0}?.toString() ?: "12")}
    var fee by rememberSaveable {mutableStateOf(existing.takeIf {it.isNotEmpty()}?.let {Money.decimal(it.sumOf {row->row.fee})}.orEmpty())}
    var cycle by rememberSaveable {mutableStateOf(existing.firstOrNull()?.statementDate?.take(7).orEmpty())}
    EditorSheet(if(old==null) "登记分期购买" else "消费分期", close, !model.busy, footer = {
        Save(model,"保存分期"){model.run({
            val date=budgetDay(day)
            val first=if(cycle.isBlank()) rule.firstCycle(date) else parseCycle(cycle)
            val cents=Money.parse(amount)
            val schedule=scheduleTerms(cents,count.toIntOrNull() ?: 0,fee.takeIf {it.isNotBlank()}?.let {Money.parse(it,true)} ?: 0,first,rule)
            val at=if(old?.day==day) old.occurredAt else date.atTime(LocalTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val draft=Draft(book,Direction.EXPENSE,requireNotNull(category) { "请先添加消费分类" },account,cents,at,date,merchant,old?.memo.orEmpty(),old?.mediaId)
            val paid=data.dues().filter {it.purchase.ticketId==id && (it.paid+it.feesPaid+it.refunded)>0}
            for(d in paid) {
                val next=schedule.find {it.number==d.term.number}
                require(next!=null && next.principal==d.term.principal && next.fee==d.term.fee) {"已还期次金额不可改动"}
                next.statementDate=d.term.statementDate;next.dueDate=d.term.dueDate
            }
            model.store.save(id,version,draft,schedule=schedule)
        }){done()}}
    }) {
        Note(data.accountCaption(requireNotNull(data.account(account))))
        if(old==null || existing.isNotEmpty()) {
            Field("购买金额（元）",amount,{amount=it},KeyboardType.Decimal)
            Field("购买日期（YYYY-MM-DD）",day,{day=it})
            Field("商家或来源",merchant,{merchant=it})
            Pick("账本",data.books.map {it.id to it.name},book){book=it}
            Pick("消费分类",cats.map {it.id to it.name},category){category=it}
        } else Note("关联原消费 · "+old.day+" · "+Money.display(old.cents))
        Field("分期期数",count,{count=it},KeyboardType.Number)
        Field("合同总费用（元，可留空）",fee,{fee=it},KeyboardType.Decimal)
        val inferred=runCatching {rule.firstCycle(LocalDate.parse(day))}.getOrNull()
        Note("首期默认归入 "+(inferred?.toString() ?: "购买日期所在账期")+"；账单日当天计入本期。")
        Field("纠正首个账期（YYYY-MM，可留空）",cycle,{cycle=it})
        Note("购买时计入整笔支出。本金尾差归最后一期，费用在实际支付时计支出。")
    }
}
