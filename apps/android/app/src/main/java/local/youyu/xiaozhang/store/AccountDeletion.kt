package local.youyu.xiaozhang.store

internal data class RemovalBill(
    val id: String,
    val version: Int,
    val day: String,
    val title: String,
    val type: Direction,
    val cents: Long,
    val fee: Long,
    val terms: Int,
    val direct: Boolean,
    val inTrash: Boolean,
) {
    val blocksKeeping get() = direct && (type !in Direction.ordinary || terms > 0)
}

internal data class RemovalBalance(val caption: String, val credit: Boolean, val before: Long?, val after: Long?)

internal data class AccountDeletion(
    val id: String,
    val caption: String,
    val balance: Long?,
    val bills: List<RemovalBill>,
    val otherBalances: Map<String, RemovalBalance>,
    val checks: Int,
)

internal fun Ledger.previewAccountDeletion(id: String): AccountDeletion = atomic {
    val data = view()
    val account = requireNotNull(data.account(id)) { "账户已删除或不存在" }
    val rows = data.entries.filterNot { it.ticketId in data.purgedTickets }
    val direct = rows.filter { it.accountId == id || it.otherAccountId == id }.mapTo(mutableSetOf()) { it.ticketId }
    // 退款和分配记录依赖原消费；删除退款或还款本身不需要删除原消费。
    val dependents = mutableMapOf<String, MutableSet<String>>()
    for (row in rows) row.originalId?.let { dependents.getOrPut(it) { mutableSetOf() }.add(row.ticketId) }
    for (share in data.allocations) dependents.getOrPut(share.purchaseId) { mutableSetOf() }.add(share.ticketId)
    val selected = direct.toMutableSet()
    val pending = ArrayDeque(direct)
    while (pending.isNotEmpty()) {
        for (child in dependents[pending.removeFirst()].orEmpty()) if (selected.add(child)) pending.addLast(child)
    }
    val terms = data.terms.groupingBy { it.ticketId }.eachCount()
    val bills = rows.filter { it.ticketId in selected }.map { row ->
        RemovalBill(row.ticketId, row.version, row.day, data.billName(row), row.type, row.cents,
            row.feeCents, terms[row.ticketId] ?: 0, row.ticketId in direct, row.deletedAt != null)
    }
    val balances = mutableMapOf<String, RemovalBalance>()
    for ((otherId, impacts) in dao.impacts().groupBy { it.accountId }) {
        if (otherId == id || impacts.none { it.ticketId in selected }) continue
        val other = requireNotNull(data.account(otherId))
        val after = other.balanceAt(data.latestChecks[otherId], impacts.filterNot { it.ticketId in selected })
        balances[otherId] = RemovalBalance(data.accountCaption(other), other.isCredit, data.balances[otherId], after)
    }
    AccountDeletion(id, data.accountCaption(account), data.balances[id], bills, balances, data.balanceChecks.count { it.accountId == id })
}

internal fun Ledger.deleteAccount(shown: AccountDeletion, keepBills: Boolean) = atomic {
    require(shown == previewAccountDeletion(shown.id)) { "账户或关联账单已变化，请重新查看删除范围" }
    if (keepBills) {
        require(shown.bills.none { it.blocksKeeping }) { "请先处理需要原账户的账单" }
        for (bill in shown.bills.filter { it.direct }) unlinkOrdinaryAccount(dao.latest(bill.id))
    } else {
        // 先撤下分配方，避免删除分期购买时留下仍然生效的分配。
        val selection = shown.bills.sortedBy { it.terms > 0 }.map { bill ->
            if (!bill.inTrash) recycle(bill.id, bill.version, false)
            DeletedBill(dao.latest(bill.id))
        }
        purgeBills(selection, expiredOnly = false)
    }
    val key = arrayOf(shown.id)
    val sql = db.openHelper.writableDatabase
    sql.execSQL("DELETE FROM balance_checks WHERE accountId=?", key)
    sql.execSQL("DELETE FROM sent_reminders WHERE accountId=?", key)
    sql.execSQL("DELETE FROM credit_rules WHERE accountId=?", key)
    sql.execSQL("UPDATE notice_reviews SET accountId=NULL WHERE accountId=?", key)
    val referenced = sql.query("SELECT 1 FROM revisions WHERE accountId=? OR otherAccountId=? LIMIT 1",
        arrayOf(shown.id, shown.id)).use { it.moveToFirst() }
    if (referenced) {
        // 历史版本仍需要外键及资金/信用类型。清除个人账户资料，仅留下历史占位。
        val account = requireNotNull(dao.account(shown.id))
        account.kind = if (account.isCredit) "其他信用" else "其他"
        account.name = "已删除账户"
        account.tail = ""
        account.institution = ""
        account.note = ""
        account.anchorCents = null
        account.anchorAt = 0
        account.removed = true
        dao.updateAccount(account)
    } else {
        sql.execSQL("DELETE FROM accounts WHERE id=?", key)
    }
}
