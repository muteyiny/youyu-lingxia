package local.youyu.xiaozhang.store

import java.time.*
import local.youyu.xiaozhang.store.LedgerDb.*

fun defaultBilling(id:String) = Billing().apply {
    accountId=id; statementNumber=1; dueNumber=10; monthOffset=1; reminders=true
}
fun LedgerView.billing(id:String) = rules.find {it.accountId==id} ?: defaultBilling(id)
fun Billing.leads(): List<Int> = leadDays.split(",").map {it.trim().toIntOrNull() ?: throw IllegalArgumentException("提前天数请用逗号分隔")}
fun Billing.validate() {
    require(statementNumber in 1..31 && dueNumber in 1..31 && monthOffset in 0..1) {"账单日和到期日号须为 1 至 31"}
    require(monthOffset==1 || dueNumber>=statementNumber) {"当月到期日不能早于账单日"}
    val days=leads()
    require(days.size in 1..8 && days.toSet().size==days.size && days.all {it in 0..30}) {"提前天数须为不重复的 0 至 30"}
    require(localTime.matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]"))) {"提醒时间请用 HH:mm"}
}
fun parseCycle(input:String):YearMonth = try {YearMonth.parse(input).also {require(it.year in 1900..9999)}}
    catch(e:DateTimeException){throw IllegalArgumentException("账期格式应为 YYYY-MM")}
fun Billing.firstCycle(day:LocalDate):YearMonth = YearMonth.from(day).plusMonths(if(day.dayOfMonth>statementNumber) 1 else 0)
private fun YearMonth.day(number:Int)=atDay(minOf(number,lengthOfMonth()))
private fun Term.dates(month:YearMonth,rule:Billing) {
    statementDate=month.day(rule.statementNumber).toString()
    dueDate=month.plusMonths(rule.monthOffset.toLong()).day(rule.dueNumber).toString()
}
fun scheduleTerms(amount:Long, count:Int, totalFee:Long, first:YearMonth, rule:Billing):List<Term> {
    rule.validate()
    require(count in 1..120 && amount in count.toLong()..MAX_CENTS && totalFee in 0..MAX_CENTS) {"期数须为 1 至 120，每期本金至少一分"}
    fun portion(total:Long,n:Int)=total/count + if(n==count) total%count else 0
    return (1..count).map { n->Term().apply {
        number=n; principal=portion(amount,n); fee=portion(totalFee,n); dates(first.plusMonths(n-1L),rule)
    }}
}
data class TermId(val purchase:String,val number:Int)
val Term.key get()=TermId(ticketId,number)
val Allocation.key get()=TermId(purchaseId,number)
fun share(key:TermId,p:Long,f:Long)=Allocation().apply {purchaseId=key.purchase; number=key.number;principal=p;fee=f}
data class DueTerm(val term:Term,val purchase:Revision,val paid:Long,val feesPaid:Long,val refunded:Long) {
    val principalLeft get()=term.principal-paid-refunded
    val feeLeft get()=term.fee-feesPaid
    val remaining get()=principalLeft+feeLeft
}
fun LedgerView.dues(excluding:String?=null):List<DueTerm> {
    val active=entries.filter {it.deletedAt==null}.associateBy {it.ticketId}
    val groups=allocations.filter { it.ticketId!=excluding && it.ticketId in active }.groupBy {it.key}
    return terms.mapNotNull {term->
        val purchase=active[term.ticketId] ?: return@mapNotNull null
        val rows=groups[term.key].orEmpty()
        val refund=rows.filter {active.getValue(it.ticketId).type==Direction.REFUND}.sumOf {it.principal}
        DueTerm(term,purchase,rows.sumOf {it.principal}-refund,rows.sumOf {it.fee},refund)
    }.sortedWith(compareBy({it.term.dueDate},{it.purchase.occurredAt},{it.term.ticketId},{it.term.number}))
}
// Within a due installment settle principal then its fee before moving to a later due date.
fun distributePayment(dues:List<DueTerm>,paid:Long):List<Allocation> {
    var remaining=paid
    return dues.mapNotNull {d->
        val principal=minOf(remaining,d.principalLeft)
        remaining-=principal
        val fee=minOf(remaining,d.feeLeft)
        remaining-=fee
        if(principal+fee==0L) null else share(d.term.key,principal,fee)
    }
}
fun distribute(dues:List<DueTerm>,principal:Long,fee:Long):List<Allocation> {
    var p=principal; var f=fee
    return dues.mapNotNull {
        val part=minOf(p,it.principalLeft);val charge=minOf(f,it.feeLeft)
        p-=part; f-=charge
        if(part+charge==0L) null else share(it.term.key,part,charge)
    }
}
private fun validateTerms(r:Revision,terms:List<Term>,dao:StoreDao,historical:Boolean=false) {
    if(terms.isEmpty()) return
    require(r.type==Direction.EXPENSE && r.accountId?.let { (if (historical) dao.historicalAccount(it) else dao.account(it))?.isCredit }==true) {"分期须绑定信用账户消费"}
    val sorted=terms.sortedBy {it.number}
    require(sorted.size in 1..120 && sorted.map {it.number}==(1..sorted.size).toList()) {"分期期次不连续"}
    require(sorted.all {it.principal in 1..MAX_CENTS && it.fee in 0..MAX_CENTS} &&
        sorted.sumOf {it.principal}==r.cents && sorted.sumOf {it.fee}<=MAX_CENTS) {"各期本金须等于消费金额，费用须在范围内"}
    val cycles=sorted.map {
        val bill=budgetDay(it.statementDate);val due=budgetDay(it.dueDate)
        require(due>=bill && YearMonth.from(due)<=YearMonth.from(bill).plusMonths(1)) {"分期到期日无效"}
        YearMonth.from(bill)
    }
    require(cycles.zipWithNext().all { (a,b)->b>a }) {"分期账期必须递增"}
}
private fun validateShares(r:Revision,rows:List<Allocation>) {
    if(rows.isEmpty()) return
    require(r.type==Direction.REPAYMENT || r.type==Direction.REFUND) {"只有实际还款或退款可以分配"}
    require(rows.all {it.principal in 0..MAX_CENTS && it.fee in 0..MAX_CENTS && it.principal+it.fee>0} &&
        rows.sumOf {it.principal}<=r.cents && rows.sumOf {it.fee}<=r.feeCents) {"分配超过实付本金或费用"}
    if(r.type==Direction.REFUND) require(rows.all {it.purchaseId==r.originalId}) {"确认冲减须属于同一原单"}
}
private fun LedgerView.validateActive() {
    val active=entries.filter {it.deletedAt==null}.associateBy {it.ticketId}
    val due=dues().associateBy {it.term.key}
    for(row in allocations) {
        val source=active[row.ticketId] ?: continue
        val target=requireNotNull(due[row.key]) {"已有分配，请先在原还款或退款中调整分配"}
        if(source.type==Direction.REPAYMENT) require(target.purchase.accountId==source.otherAccountId) {"分期不属于待还账户"}
        require(target.principalLeft>=0 && target.feeLeft>=0) {"分配超过该期可还金额，请重新核对"}
    }
}
internal fun Ledger.writeScheduleVersion(r:Revision,source:Int,terms:List<Term>?,allocations:List<Allocation>?) {
    val schedule=terms ?: dao.terms(r.ticketId,source)
    val splits=allocations ?: dao.allocations(r.ticketId,source)
    if(terms==null && schedule.isNotEmpty()) require(schedule.sumOf {it.principal}==r.cents) {"请在分期明细中更正购买金额和期次"}
    validateTerms(r,schedule,dao);validateShares(r,splits)
    dao.addTerms(schedule.map {sourceTerm-> Term().apply {
        ticketId=r.ticketId;version=r.version;number=sourceTerm.number
        statementDate=sourceTerm.statementDate;dueDate=sourceTerm.dueDate
        principal=sourceTerm.principal;fee=sourceTerm.fee
    }})
    dao.addAllocations(splits.map {share(it.key,it.principal,it.fee).apply {ticketId=r.ticketId;version=r.version}})
    if(schedule.isNotEmpty() || splits.isNotEmpty() || dao.latestAllocations().any {it.purchaseId==r.ticketId}) view().validateActive()
}
internal fun Ledger.validateInstallmentBackup(history:List<Revision>) {
    dao.billing().forEach {require(dao.account(it.accountId)?.isCredit==true) {"账期账户无效"};it.validate()}
    val versions=history.associateBy {it.ticketId to it.version}
    val targets=mutableMapOf<TermId,MutableList<Pair<String,Term>>>()
    val accountCycles=mutableSetOf<Pair<String,String>>()
    val historicalShares=mutableListOf<Pair<Revision,Allocation>>()
    for((key,terms) in dao.allTerms().groupBy {it.ticketId to it.version}) {
        val revision=versions.getValue(key)
        validateTerms(revision,terms,dao,historical=true)
        val account=requireNotNull(revision.accountId)
        for(term in terms) {
            targets.getOrPut(term.key){mutableListOf()}.add(account to term)
            accountCycles+=account to term.statementDate.take(7)
        }
    }
    for((key,shares) in dao.allAllocations().groupBy {it.ticketId to it.version}) {
        val revision=versions.getValue(key)
        validateShares(revision,shares)
        historicalShares+=shares.map {revision to it}
    }
    require(historicalShares.all { (r,part)->targets[part.key].orEmpty().any { (card,term)->
        (r.type!=Direction.REPAYMENT || card==r.otherAccountId) && part.principal<=term.principal && part.fee<=term.fee
    }}) {"历史分配与信用账户或期次不符"}
    dao.sentReminders().forEach {require(it.accountId to it.cycle in accountCycles && it.lead in 0..30) {"提醒历史缺少对应账期"}}
    view().validateActive()
}
fun Revision.draft()=Draft(bookId,type,categoryId,accountId,cents,occurredAt,LocalDate.parse(day),merchant,memo,mediaId,originalId,otherAccountId,feeCents)
fun Ledger.saveBilling(rule:Billing)=atomic {
    rule.validate()
    require(dao.account(rule.accountId)?.isCredit==true) {"请选择信用账户"}
    val data=view()
    val old=data.billing(rule.accountId)
    dao.saveBilling(rule)
    if(old.statementNumber!=rule.statementNumber || old.dueNumber!=rule.dueNumber || old.monthOffset!=rule.monthOffset) {
        val purchases=data.dues().filter {it.purchase.accountId==rule.accountId}.groupBy {it.purchase.ticketId}
        for(group in purchases.values) {
            var changed=false
            val schedule=group.sortedBy {it.term.number}.map { d->
                val t=d.term
                if(d.remaining>0) {
                    val previous=t.statementDate to t.dueDate
                    t.dates(YearMonth.from(LocalDate.parse(t.statementDate)),rule)
                    if(previous!=(t.statementDate to t.dueDate)) changed=true
                }
                t
            }
            if(changed) group.first().purchase.let {save(it.ticketId,it.version,it.draft(),schedule=schedule)}
        }
    }
}
