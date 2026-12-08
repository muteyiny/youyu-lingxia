package local.youyu.xiaozhang.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Observation

@Composable internal fun NoticeActions(model: LedgerModel, data: LedgerView, row: Observation) {
    val review = data.reviewOf(row)
    val account = data.account(review?.accountId)
    val card = row.cardHint()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var newCard by rememberSaveable { mutableStateOf(false) }
    var kind by rememberSaveable { mutableStateOf<String?>(null) }
    var separateFrom by remember(choosing,kind,newCard) { mutableStateOf<Set<String>?>(null) }
    val cards = card?.matches(data.accounts,kind).orEmpty()
    val bill = data.entries.find { it.ticketId == review?.ticketId }
    val conflict = data.numberConflict(row,review)
    Note("资金账户 · "+(account?.let(data::accountCaption) ?: "待确认"))
    if (row.direction == null) { Note("资金用途待核对"); return }
    if (!choosing) Action(if (account == null) "确认资金账户" else "更换观察账户") {
        choosing = true
        selection = account?.id
        newCard = false
        kind = null
    } else {
        Label("选择实际资金账户")
        data.accounts.forEach { a -> Action(data.accountCaption(a)) { selection = a.id; newCard = false } }
        if (card != null) Action("添加或复用 "+card.bank+" · 尾号 "+card.tail) {
            newCard = true
            selection = null
        }
        if (newCard) {
            Pick("卡片类型",listOf("储蓄卡" to "储蓄卡","信用卡" to "信用卡"),kind) { kind = it }
            if (kind != null) {
                when {
                    separateFrom != null -> Note("将另建一张卡，余额待完善。")
                    cards.isEmpty() -> Note("将添加这张卡，余额待完善。")
                    cards.size == 1 -> Note("保存后复用 "+data.accountCaption(cards.single())+" · "+kind)
                    else -> {
                        Note("有多张同银行、同类型、同尾号的卡，请选择。")
                        cards.forEach { a -> Action("复用 "+data.accountCaption(a)) { selection=a.id;newCard=false } }
                    }
                }
                if (cards.isNotEmpty() && separateFrom == null) Action("另建一张同尾号卡") {
                    separateFrom=cards.mapTo(mutableSetOf()) { it.id }
                }
            }
        } else data.account(selection)?.let { Note("已选 · "+data.accountCaption(it)) }
        if (selection != null || newCard && kind != null && (cards.size <= 1 || separateFrom != null)) Save(model,"保存账户确认") {
            val distinctCards = separateFrom
            model.run({ model.store.confirmFunding(row,selection,kind,distinctCards) }) { choosing = false }
        }
        Action("取消账户选择") { choosing = false }
    }

    data.reviews.filter { it.observationId==row.id && it.stage!=row.reviewStage && it.ticketId!=null }.forEach {
        Note("历史账单 · "+it.ticketId)
        data.numberConflict(row,it)?.let { pending -> NumberDecision(model,data,row,pending) }
    }
    Label("账单核对")
    if (bill != null) {
        Note("已关联账单 · "+data.book(bill.bookId).name+" · "+data.billName(bill)+" · "+Money.display(bill.cents))
        Note("账单标识 · "+bill.ticketId)
        if (review?.manualMatch == true) {
            Note("已由你确认是同一笔")
            if (conflict != null) NumberDecision(model,data,row,conflict)
            else if (review.decisionNumberTicket != null) {
                Note("归属已裁决 · "+if (bill.ticketId == review.decisionOriginalTicket) "保留原人工选择" else "采用号码对应账单")
                Note("裁决时的原账单 · "+review.decisionOriginalTicket)
                Note("裁决时的号码账单 · "+review.decisionNumberTicket)
            }
            row.difference(bill.type,bill.cents,bill.merchant)?.let { Note("来源差异 · "+it) }
        }
        val alternatives = data.alternativesToNumber(row)
        if (alternatives.isNotEmpty()) {
            var editing by remember(row.id,bill.ticketId) { mutableStateOf(false) }
            var picked by remember(editing) { mutableStateOf<String?>(null) }
            if (!editing) Action("重新核对号码关联") { editing=true }
            else {
                Note("当前账单按交易号关联。请对照凭证选择实际归属；文件的交易号归属将保留。")
                alternatives.forEach { other ->
                    Action("改选 "+data.billName(other)+" · "+Money.display(other.cents)+" · "+other.ticketId.takeLast(6)) { picked=other.ticketId }
                }
                val other=alternatives.find { it.ticketId == picked }
                if (other != null) {
                    Note("所选账单 · "+data.book(other.bookId).name+" · "+other.day+" · "+other.ticketId)
                    Save(model,"确认更正观察归属") { model.run({model.store.correctNumberMatch(row,bill.ticketId,other.ticketId,other.version)}) }
                }
                Action("取消更正") { editing=false }
            }
        }
        data.importItems.filter { it.ticketId == bill.ticketId }.forEach {
            Note("文件批次 · "+it.batchId+" · 第 "+it.lineNumber+" 行")
        }
        val billAccount = data.account(bill.accountId)
        if (billAccount != null) Note("账单资金账户 · "+data.accountCaption(billAccount))
        if (conflict == null && account != null && billAccount == null && bill.deletedAt == null &&
            bill.type in listOf(Direction.EXPENSE,Direction.INCOME,Direction.REFUND)) {
            Note(data.impactLabel(bill.draft().copy(account=account.id)))
            Save(model,"将已确认账户补到账单") {
                model.run({ model.store.applyNoticeAccount(row,bill.ticketId,bill.version,account.id) })
            }
        }
    } else {
        val candidates = data.noticeCandidates(row)
        val numbered = data.numberedTicket(row)
        val sameNumber = data.entries.find { it.ticketId == numbered }
        val reason = when {
            sameNumber != null -> row.difference(sameNumber.type,sameNumber.cents,sameNumber.merchant) ?: "请核对账单状态"
            row.businessKey == null -> "缺少可靠交易号"
            candidates.isEmpty() -> "尚无相同交易号的正式账单"
            else -> "候选账单缺少相同来源交易号"
        }
        Note("待核对 · "+reason)
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        candidates.forEach { r ->
            Action("核对 "+data.billName(r)+" · "+Money.display(r.cents)+" · "+r.ticketId.takeLast(6)) { selected = r.ticketId }
        }
        val target = candidates.find { it.ticketId == selected }
        if (target != null) {
            Note(data.book(target.bookId).name+" · "+target.day+" · "+target.type.title+" · "+target.memo)
            Note("只关联来源，保留本笔账单现有分类、备注和账户。")
            Save(model,"确认是同一笔") { model.run({ model.store.confirmNoticeMatch(row,target.ticketId,target.version) }) { selected = null } }
            Action("取消账单核对") { selected = null }
        }
    }
}

@Composable private fun NumberDecision(model: LedgerModel, data: LedgerView, row: Observation, conflict: NumberConflict) {
    var deciding by remember(conflict) { mutableStateOf(false) }
    Label("账单归属待裁决")
    val original = data.entries.first { it.ticketId == conflict.original }
    val numbered = data.entries.first { it.ticketId == conflict.numbered }
    fun describe(r: local.youyu.xiaozhang.store.LedgerDb.Revision) =
        data.book(r.bookId).name+" · "+data.billName(r)+" · "+Money.display(r.cents)+" · "+r.ticketId
    Note("原人工选择 · "+describe(original))
    Note("后到号码"+(row.numberTail?.let { "（尾号 "+it+"）" } ?: "")+" · "+describe(numbered))
    if (!deciding) Action("处理归属分歧") { deciding=true }
    else {
        Save(model,"保留原人工选择") { model.run({ model.store.resolveNumberConflict(row,conflict,false) }) }
        if (numbered.deletedAt == null) Save(model,"采用号码对应账单") { model.run({ model.store.resolveNumberConflict(row,conflict,true) }) }
        Action("暂不裁决") { deciding=false }
    }
}
