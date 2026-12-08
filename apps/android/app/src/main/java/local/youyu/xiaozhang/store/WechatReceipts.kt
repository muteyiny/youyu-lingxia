package local.youyu.xiaozhang.store

import local.youyu.xiaozhang.store.LedgerDb.WechatReceipt

internal const val PAGE_TICKET_PREFIX = "wx-receipt-"

// Without a transaction number each opening is an independent observation, never a new income by itself.
internal fun Ledger.receiveWechatReceipt(opening: String, page: ReceivedTransfer, seen: Long): Boolean = atomic {
    var created = false
    dao.expireWechatReceipts(seen-OBSERVATION_AGE)
    val key = page.businessKey
    val id = key ?: opening
    val previous = dao.wechatReceipt(id)
    if (previous != null && previous.state in setOf("DISMISSED","CONFLICT")) return@atomic false
    val row = previous ?: WechatReceipt().apply {
        this.id = id
        businessKey = key
        cents = page.cents
        receivedAt = page.at
        seenAt = seen
    }
    if (previous == null) dao.insertWechatReceipt(row)
    if (row.cents != page.cents || row.receivedAt != null && page.at != null && row.receivedAt != page.at) {
        row.state = "CONFLICT"
    } else {
        if (previous?.state == "LINKED") return@atomic false
        row.receivedAt = row.receivedAt ?: page.at
        row.seenAt = seen
        val at = row.receivedAt
        val linked = key?.let(dao::byEvidence)
        if (linked != null) {
            val original = dao.revision(linked.ticketId,1)
            val current = dao.latest(linked.ticketId)
            row.ticketId = linked.ticketId
            row.state = if (current == null || current.deletedAt != null ||
                listOfNotNull(original,current).any { it.type == Direction.INCOME && it.cents == row.cents }) "LINKED" else "CONFLICT"
        } else if (key != null && dao.noticesByBusiness("com.tencent.mm",key).any {
                it.conflictingEvidence || it.status in setOf("PAID","REPAID","REFUNDED")
            }) {
            row.state = "CONFLICT"
        } else if (key != null && page.explicitYuan && at != null && at <= seen && !dao.hasUnnumberedReceipt(id,row.cents,at)) {
            if (dao.profile() == null) initialize()
            val data = view()
            if (data.receiptCandidates(row,at).isEmpty()) {
                createReceiptIncome(row,at,data.profile.defaultBookId,null)
                created = true
            }
        }
    }
    dao.updateWechatReceipt(row)
    created
}

internal fun LedgerView.receiptCandidates(row: WechatReceipt, at: Long) = entries.filter { bill ->
    bill.deletedAt == null && bill.type == Direction.INCOME && bill.cents == row.cents &&
        bill.day == businessDay(at).toString() && (row.businessKey == null || links.none {
            it.ticketId == bill.ticketId && it.evidenceKey?.startsWith("WECHAT:id:") == true && it.evidenceKey != row.businessKey
        })
}

private fun Ledger.createReceiptIncome(row: WechatReceipt, at: Long, book: String, account: String?) {
    val category = pendingCategory(book,Direction.INCOME)
    ensurePendingCategory(book,Direction.INCOME,category)
    val ticket = PAGE_TICKET_PREFIX + fileHash(row.id.toByteArray())
    save(ticket,0,Draft(book,Direction.INCOME,category,account,row.cents,at),sourceKey=row.businessKey)
    row.ticketId = ticket
    row.state = "LINKED"
}

internal fun Ledger.confirmWechatReceipt(id: String, at: Long, book: String, account: String?,
                                        existing: String?, reviewedCandidates: Set<String>) = atomic {
    val row = requireNotNull(dao.wechatReceipt(id)) { "收款记录已过保留期" }
    if (row.state == "LINKED") return@atomic
    require(row.state == "PENDING") { "这条收款记录已处理或信息有分歧" }
    require(at <= now() && businessDay(at).year in 1900..9999) { "请核对实际到账时间" }
    require(row.receivedAt == null || row.receivedAt > row.seenAt || row.receivedAt == at) { "页面到账时间已更新，请重新核对" }
    val data = view()
    val matches = data.receiptCandidates(row,at).mapTo(mutableSetOf()) { it.ticketId }
    val linked = row.businessKey?.let(dao::byEvidence)
    if (linked != null) {
        val bill = dao.latest(linked.ticketId)
        require(bill != null && bill.type == Direction.INCOME && bill.cents == row.cents && bill.deletedAt == null) {
            "该交易号已有不同金额、方向或已删除的账单，请先核对原账单"
        }
        row.ticketId = linked.ticketId
        row.state = "LINKED"
    } else if (existing != null) {
        require(existing in matches) { "候选账单已更改，请重新核对" }
        row.businessKey?.let { attachSource(existing,it) }
        row.ticketId = existing
        row.state = "LINKED"
    } else {
        require(matches == reviewedCandidates) { "同日收入已更新，请重新核对" }
        require(data.books.any { it.id == book }) { "请选择有效账本" }
        createReceiptIncome(row,at,book,account)
    }
    row.receivedAt = at
    dao.updateWechatReceipt(row)
}

internal fun Ledger.dismissWechatReceipt(id: String) = atomic {
    val row = requireNotNull(dao.wechatReceipt(id)) { "收款记录已过保留期" }
    if (row.state == "PENDING" || row.state == "CONFLICT") {
        row.state = "DISMISSED"
        dao.updateWechatReceipt(row)
    }
}
