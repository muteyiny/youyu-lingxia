package local.youyu.xiaozhang.store

import java.time.LocalDate
import local.youyu.xiaozhang.store.LedgerDb.*

val assetKinds = listOf("零钱","现金","储蓄卡","其他")
val creditKinds = listOf("信用卡","白条","月付","其他信用")
val Account.isCredit get() = kind in creditKinds
val Revision.type get() = Direction.valueOf(direction)

internal fun validateMovement(r: Revision, dao: StoreDao, historical: Boolean = false) {
    fun account(id: String) = if (historical) dao.historicalAccount(id) else dao.account(id)
    val type = r.type
    val first = r.accountId?.let { requireNotNull(account(it)) { "账户不存在" } }
    val second = r.otherAccountId?.let { requireNotNull(account(it)) { "对方账户不存在" } }
    val minimum = if(type==Direction.REPAYMENT && r.feeCents>0) 0L else 1L
    require(r.cents in minimum..MAX_CENTS && r.feeCents in 0..MAX_CENTS) { "金额超出范围" }
    require(type == Direction.REPAYMENT || r.feeCents == 0L) { "只有还款可以附记费用" }
    require(type == Direction.REFUND || r.originalId == null) { "原单关联只适用于退款" }
    val categoryDirection = when (type) {
        Direction.EXPENSE, Direction.REFUND -> Direction.EXPENSE
        Direction.INCOME -> Direction.INCOME
        Direction.REPAYMENT -> if (r.feeCents > 0) Direction.EXPENSE else null
        Direction.TRANSFER -> null
    }
    val category = r.categoryId?.let { dao.category(it) }
    require(if (categoryDirection == null) r.categoryId == null
        else category != null && category.bookId == r.bookId && category.direction == categoryDirection.name) { "分类与账本或收支类型不符" }
    when (type) {
        Direction.TRANSFER, Direction.REPAYMENT -> {
            if (first == null && second == null && dao.hasSource(r.ticketId)) return
            require(first != null && second != null) { "请选择两个账户" }
            require(first.id != second.id) { "转出和转入不能是同一账户" }
            require(!first.isCredit && second.isCredit == (type == Direction.REPAYMENT)) { "付款或收款账户类型不符" }
        }
        else -> {
            require(second == null) { "此类交易仅有一个账户" }
            require(type != Direction.REFUND || first != null || dao.hasSource(r.ticketId)) { "请选择实际到账账户" }
            require(type != Direction.INCOME || first?.isCredit != true) { "收入请选择资产账户" }
        }
    }
}

// Asset credit increases cash. For a credit account the same inflow reduces signed debt.
internal fun writeEffects(r: Revision, dao: StoreDao) {
    fun leg(account: String?, inflow: Long) {
        if (account == null) return
        dao.insertImpact(Impact().apply {
            ticketId=r.ticketId; accountId=account; occurredAt=r.occurredAt
            delta=if (dao.account(account).isCredit) Math.negateExact(inflow) else inflow
        })
    }
    when (r.type) {
        Direction.EXPENSE -> leg(r.accountId,-r.cents)
        Direction.INCOME, Direction.REFUND -> leg(r.accountId,r.cents)
        Direction.TRANSFER, Direction.REPAYMENT -> {
            leg(r.accountId,-Math.addExact(r.cents,r.feeCents))
            leg(r.otherAccountId,r.cents)
        }
    }
}

fun Revision.netSpend(): NetSpend? {
    if (deletedAt != null) return null
    val net = when(type) {
        Direction.EXPENSE -> cents
        Direction.REFUND -> -cents
        Direction.REPAYMENT -> feeCents
        else -> 0L
    }
    return if (net == 0L) null else NetSpend(LocalDate.parse(day),requireNotNull(categoryId),net)
}

data class PeriodTotals(val net: Long, val refunded: Long, val income: Long, val categories: Map<String,Long>)
fun periodTotals(rows: List<Revision>): PeriodTotals {
    var net=0L
    var refunded=0L
    var income=0L
    val categories=mutableMapOf<String,Long>()
    for (r in rows) {
        if (r.deletedAt != null) continue
        if (r.type == Direction.INCOME) income=Math.addExact(income,r.cents)
        val spend=r.netSpend() ?: continue
        net=Math.addExact(net,spend.cents)
        if(spend.cents<0) refunded=Math.subtractExact(refunded,spend.cents)
        categories[spend.category]=Math.addExact(categories.getOrDefault(spend.category,0),spend.cents)
    }
    return PeriodTotals(net,refunded,income,categories)
}

fun LedgerView.billName(r: Revision) = r.merchant.ifBlank {
    if(r.type==Direction.REPAYMENT || r.type==Direction.TRANSFER) r.type.title
    else r.categoryId?.let { category(it).name } ?: r.type.title
}
fun LedgerView.refundsFor(id: String) = entries.filter { it.originalId == id && it.deletedAt == null }
fun LedgerView.refundableCents(original: Revision, editingRefund: String? = null): Long {
    if (original.deletedAt != null || original.type != Direction.EXPENSE) return 0
    val refunded = refundsFor(original.ticketId).filter { it.ticketId != editingRefund }.sumOf { it.cents }
    return maxOf(0L, original.cents - refunded)
}
fun LedgerView.refundStatus(r: Revision): String {
    val id=r.originalId ?: return "待关联"
    val original=entries.first { it.ticketId==id }
    if(original.deletedAt!=null) return "原单已删除 · 待核对"
    if(original.type!=Direction.EXPENSE) return "原单已改为收入 · 待核对"
    val excess=refundsFor(id).sumOf { it.cents }-original.cents
    if(excess>0) return "关联冲突 · 累计超出 " + Money.display(excess)
    if(original.bookId!=r.bookId || original.categoryId!=r.categoryId) return "原单与退款归属不同 · 待核对"
    return "已关联原支出"
}

data class FundsSummary(val knownAssets: Long, val knownDebt: Long, val net: Long?)
fun LedgerView.funds(): FundsSummary {
    var assets=0L
    var debt=0L
    var known=false
    for(account in accounts) {
        val amount=balances.getValue(account.id) ?: continue
        known=true
        if(!account.isCredit) assets=Math.addExact(assets,amount)
        else if(amount>=0) debt=Math.addExact(debt,amount)
        else assets=Math.subtractExact(assets,amount)
    }
    return FundsSummary(assets,debt,if(known) Math.subtractExact(assets,debt) else null)
}

fun LedgerView.creditCaption(a: Account): String {
    val signed=balances.getValue(a.id) ?: return "欠款待完善 · 溢缴待核对"
    val debt=Money.display(maxOf(0,signed))
    return if(signed<0) "欠款 $debt · 溢缴款 " + Money.magnitude(signed) else "欠款 $debt"
}
