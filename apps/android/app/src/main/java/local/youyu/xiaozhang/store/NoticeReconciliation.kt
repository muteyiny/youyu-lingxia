package local.youyu.xiaozhang.store

import local.youyu.xiaozhang.store.LedgerDb.*

internal val Observation.direction: Direction? get() = when (stage) {
    "PAYMENT", "PAYMENT_PENDING" -> Direction.EXPENSE
    "INCOME" -> Direction.INCOME
    "REFUND", "REFUND_PENDING" -> Direction.REFUND
    "REPAYMENT", "REPAYMENT_PENDING" -> Direction.REPAYMENT
    else -> null
}

internal fun Observation.difference(type: Direction, amount: Long, payee: String): String? = when {
    direction != type -> "资金用途不同"
    conflictingEvidence -> "同一交易号的通知线索不一致"
    status !in setOf("PAID", "RECEIVED", "REFUNDED", "REPAID") -> "通知未明确交易成功"
    amountIssue != null || replayCurrencyIssue != null || unverifiedLegacyAmount || needsCurrencyConfirmation -> "通知金额或币种待核对"
    cents == null -> "通知缺少可确认的金额"
    cents != amount -> "通知与账单金额不同"
    merchant != null && payee.isNotBlank() && merchant != payee -> "商家名称不同"
    else -> null
}

// Weak evidence selects candidates for a person to compare. Only a scoped business number can link automatically.
internal fun plausibleBill(bill: Revision, type: Direction?, cents: Long?, at: Long, merchant: String?, day: String = businessDay(at).toString()) =
    bill.deletedAt == null && bill.type == type && bill.cents == cents && bill.day == day &&
        matchingTimeOrMerchant(bill.occurredAt,bill.merchant,at,merchant)

internal fun matchingTimeOrMerchant(firstAt: Long, firstMerchant: String?, at: Long, merchant: String?) =
    firstAt / 1000 == at / 1000 || !merchant.isNullOrBlank() && merchant == firstMerchant

internal val Observation.paymentAt get() = eventTime.takeIf { it > 0 } ?: firstPost

internal fun LedgerView.numberedTicket(row: Observation, stage: String? = row.reviewStage): String? {
    val key = row.businessKey ?: return null
    if (stage == "REFUND") {
        links.find { it.evidenceKey == key.refundKey() }?.let { return it.ticketId }
    }
    val ticket = links.find { it.evidenceKey == key }?.ticketId ?: return null
    return ticket.takeUnless { stage == "REFUND" && entries.any { it.ticketId == ticket && it.type == Direction.EXPENSE } }
}

internal fun LedgerView.noticeCandidates(row: Observation, at: Long = row.paymentAt, type: Direction? = row.direction,
                                         cents: Long? = row.cents, merchant: String? = row.merchant,
                                         includeChangedBookings: Boolean = false): List<Revision> {
    val key = row.businessKey
    val exact = numberedTicket(row,type?.reviewStage())
    val otherNumbers = if (key == null) emptySet() else notices.filter {
        it.source == row.source && it.businessKey != null && it.businessKey != key
    }.mapTo(hashSetOf()) { it.id }
    val claimed = reviews.filter { it.observationId in otherNumbers && it.stage == type?.reviewStage() }.mapNotNullTo(hashSetOf()) { it.ticketId }
    if (exact != null) return entries.filter { it.ticketId == exact && it.ticketId !in claimed && it.type == type && it.deletedAt == null }
    val prefix = row.source + ":id:"
    val unavailable = if (key == null) emptySet() else links.filter {
        (it.evidenceKey?.startsWith(prefix) == true || it.evidenceKey?.startsWith(row.source+":refund:") == true) && it.evidenceKey != key
    }.mapTo(hashSetOf()) { it.ticketId }
    val crossChannel = bankPaymentCandidates(row, at, type, cents)
    return entries.filter { it.ticketId !in unavailable && it.ticketId !in claimed &&
        (it.ticketId in crossChannel && (includeChangedBookings || it.deletedAt == null && it.type == type && it.cents == cents) ||
            plausibleBill(it,type,cents,at,merchant)) }
}

// A bank debit and a wallet receipt can describe the same purchase using different payee names.
// Only offer a candidate for manual confirmation. Distinct numbers from the same source stay separate.
private fun LedgerView.bankPaymentCandidates(row: Observation, at: Long, type: Direction?, cents: Long?): Set<String> {
    if (cents == null || type == null || row.source == PaymentSource.SAMPLE.name) return emptySet()
    val bank = PaymentSource.BANK_SMS.name
    val fromBank = row.source == bank
    fun related(source: String, otherAt: Long, merchant: String?): Boolean {
        if (source == PaymentSource.SAMPLE.name || (source == bank) == fromBank) return false
        val bankMerchant = if (fromBank) row.merchant else merchant
        val wallet = when (bankMerchant) {
            "微信支付", "财付通" -> PaymentSource.WECHAT.name
            "支付宝" -> PaymentSource.ALIPAY.name
            else -> null
        }
        val near = java.time.Duration.between(java.time.Instant.ofEpochMilli(otherAt),
            java.time.Instant.ofEpochMilli(at)).abs() <= java.time.Duration.ofMinutes(5)
        return when {
            wallet == null -> near
            wallet != (if (fromBank) source else row.source) -> false
            else -> near || businessDay(otherAt) == businessDay(at)
        }
    }
    val candidates = mutableSetOf<String>()
    val byId = entries.associateBy { it.ticketId }
    for (link in links) {
        val source = link.evidenceKey?.substringBefore(':') ?: continue
        val bill = byId[link.ticketId] ?: continue
        if (bill.cents == cents && bill.type == type && related(source,bill.occurredAt,bill.merchant)) candidates += bill.ticketId
    }
    // A later receipt must not recreate a booking the user edited or recycled.
    val booked = reviews.filter { it.stage == type.reviewStage() && it.ticketId != null }.associateBy { it.observationId }
    for (receipt in notices) {
        val ticket = booked[receipt.id]?.ticketId ?: continue
        if (receipt.cents == cents && receipt.direction == type && related(receipt.source,receipt.paymentAt,receipt.merchant)) candidates += ticket
    }
    return candidates
}

internal val Observation.reviewStage get() = stage?.removeSuffix("_PENDING")
internal fun LedgerView.reviewOf(row: Observation) = reviews.find { it.observationId == row.id && it.stage == row.reviewStage }
internal fun Direction.reviewStage() = when (this) {
    Direction.EXPENSE -> "PAYMENT"
    Direction.INCOME -> "INCOME"
    Direction.REFUND -> "REFUND"
    Direction.REPAYMENT -> "REPAYMENT"
    else -> null
}

// Preserve a completed earlier phase even when the statement is delivered after a later refund.
internal fun Ledger.rememberEarlierPhase(owner: Observation, evidence: ParsedPayment) {
    val amount = evidence.cents ?: return
    val stage = evidence.stage.name
    if (stage == owner.reviewStage || evidence.amountIssue != null ||
        evidence.state !in setOf(PaymentState.PAID, PaymentState.RECEIVED, PaymentState.REFUNDED, PaymentState.REPAID)) return
    val prior = dao.review(owner.id,stage) ?: NoticeReview().apply { observationId=owner.id; this.stage=stage }
    if (!dao.disputedReading(owner.id,stage,amount)) {
        prior.historicalCents = amount
        prior.historicalMerchant = evidence.merchant
        dao.saveReview(prior)
    }
}


private fun Observation.newReview() = NoticeReview().also {
    it.observationId = id
    it.stage = requireNotNull(reviewStage) { "资金用途待核对" }
}

internal fun String.refundKey() = replace(":id:",":refund:")

internal fun Ledger.syncNumber(key: String) {
    val baseKey = key.replace(":refund:",":id:")
    val link = dao.byEvidence(baseKey)
    val rows = dao.observationsForKey(baseKey)
    if (rows.isEmpty()) return
    val bill = link?.let { dao.latest(it.ticketId) }
    decorateCurrency(rows)
    for (row in rows) {
        if (row.direction == null) continue
        for (earlier in dao.historicalReviews(row.id)) {
            val amount = requireNotNull(earlier.historicalCents)
            val disputed = dao.disputedReading(row.id,earlier.stage,amount) || row.conflictingEvidence
            // Auto-created tickets keep their source after the user edits or withdraws them.
            val evidence = if (bill?.ticketId == autoTicketId(baseKey)) dao.revision(bill.ticketId,1) else bill
            val target = evidence?.takeIf { !disputed && it.deletedAt == null && it.type.reviewStage()==earlier.stage &&
                it.cents==amount && (earlier.historicalMerchant==null || it.merchant.isBlank() || earlier.historicalMerchant==it.merchant) }?.ticketId
            if (disputed || !earlier.manualMatch && earlier.ticketId != target) {
                if (disputed) earlier.historicalCents = null
                if (!earlier.manualMatch) earlier.ticketId = target
                dao.saveReview(earlier)
            }
        }
        val stored = dao.review(row.id,row.reviewStage)
        if (stored?.manualMatch == true && stored.ticketId != null) continue
        val scoped = if (row.direction == Direction.REFUND) dao.byEvidence(baseKey.refundKey()) else null
        val linked = scoped?.let { dao.latest(it.ticketId) } ?: bill
        val target = linked?.takeIf {
            val initial = if (it.ticketId == autoTicketId(scoped?.evidenceKey ?: baseKey)) dao.revision(it.ticketId,1) else null
            if (initial != null) initial.type == row.direction && (stored?.ticketId == it.ticketId ||
                row.difference(initial.type,initial.cents,initial.merchant) == null)
            else it.deletedAt == null && row.difference(it.type,it.cents,it.merchant) == null
        }?.ticketId
        if (stored?.ticketId != target) {
            val review = stored ?: row.newReview()
            review.ticketId = target
            review.manualMatch = false
            dao.saveReview(review)
        }
        if (row.stage == "REFUND" && target == autoTicketId(baseKey.refundKey()))
            linkEarlierPayment(row,target)
    }
}

private fun Ledger.currentReview(shown: Observation): Pair<Observation,NoticeReview> {
    val row = requireNotNull(dao.receiptOwner(shown.id)) { "观察已过保留期" }
    require(row.stage == shown.stage && row.revision == shown.revision && row.direction != null) { "通知已更新，请重新核对资金用途" }
    return row to (dao.review(row.id,row.reviewStage) ?: row.newReview())
}

// Only remove the product suffix when an explicit bank name precedes it.
private fun bankName(label: String): String = when {
    label.endsWith("银行信用卡") -> label.removeSuffix("信用卡")
    label.endsWith("银行储蓄卡") -> label.removeSuffix("储蓄卡")
    else -> label
}

internal data class CardHint(val bank: String, val tail: String) {
    fun matches(accounts: List<Account>, kind: String?) = accounts.filter { account ->
        account.kind == kind && account.tail == tail &&
            account.institution.ifBlank { bankName(account.name) } == bank
    }
}
internal fun Observation.cardHint(): CardHint? {
    val hint = fundingHint ?: return null
    if (" 尾号 " !in hint) return null
    return CardHint(bankName(hint.substringBefore(" 尾号 ")),hint.substringAfter(" 尾号 "))
}

// The kind of a new card is also the user's choice. An initial balance is never inferred.
internal fun Ledger.confirmFunding(shown: Observation, existing: String?, cardKind: String? = null,
                                  separateFrom: Set<String>? = null) = atomic {
    val (row, review) = currentReview(shown)
    val account = if (existing != null) {
        requireNotNull(dao.account(existing)) { "所选账户已变化" }.id
    } else {
        val hint = requireNotNull(row.cardHint()) { "缺少银行或尾号，无法添加这张卡" }
        require(cardKind in listOf("储蓄卡","信用卡")) { "请选择卡片类型" }
        val matches = hint.matches(dao.accounts(),cardKind)
        val reuse = if (separateFrom == null) {
            require(matches.size <= 1) { "有多张同银行、同类型、同尾号的卡，请选择已有卡或另建" }
            matches.singleOrNull()?.id
        } else {
            val currentIds = matches.mapTo(mutableSetOf()) { it.id }
            val confirmed = review.accountId
            if (confirmed != null && confirmed !in separateFrom && currentIds == separateFrom + confirmed)
                return@atomic confirmed
            require(separateFrom.isNotEmpty() && currentIds == separateFrom) { "候选卡已变化，请重新核对" }
            null
        }
        reuse ?: saveAccount(null,hint.bank,requireNotNull(cardKind),hint.tail,null,institution=hint.bank)
    }
    if (review.accountId != account) {
        review.accountId = account
        dao.saveReview(review)
    }
    account
}

internal fun Ledger.confirmNoticeMatch(shown: Observation, ticket: String, version: Int) = atomic {
    val (row, review) = currentReview(shown)
    require((review.ticketId == null || review.ticketId == ticket) && dao.latest(ticket)?.version == version &&
        view().noticeCandidates(row).any { it.ticketId == ticket }) {
        "候选账单已变化，请重新核对"
    }
    val key = row.businessKey
    if (key != null && sourceKeyPattern.matches(key)) {
        val source = if (row.direction == Direction.REFUND && dao.byEvidence(key)?.ticketId != ticket) key.refundKey() else key
        attachSource(ticket,source)
    }
    review.ticketId = ticket
    review.manualMatch = true
    dao.saveReview(review)
}

internal data class NumberConflict(val stage: String, val key: String, val original: String, val numbered: String,
                                   val originalVersion: Int, val numberedVersion: Int)

internal fun LedgerView.numberConflict(row: Observation, review: NoticeReview?): NumberConflict? {
    if (review?.manualMatch != true) return null
    val key = row.businessKey ?: return null
    val numbered = numberedTicket(row,review.stage) ?: return null
    val original = review.ticketId ?: return null
    if (numbered == original || (review.decisionOriginalTicket == original && review.decisionNumberTicket == numbered)) return null
    val numberedBill = entries.find { it.ticketId == numbered && it.type.reviewStage() == review.stage } ?: return null
    val originalBill = entries.first { it.ticketId == original }
    return NumberConflict(review.stage,key,original,numbered,originalBill.version,numberedBill.version)
}

// Version 19 could erase a manual selection. Only an explicit correction can supply it again.
internal fun LedgerView.alternativesToNumber(row: Observation): List<Revision> {
    val review = reviewOf(row) ?: return emptyList()
    if (review.manualMatch || row.businessKey == null ||
        links.none { it.evidenceKey == row.businessKey && it.ticketId == review.ticketId }) return emptyList()
    return entries.filter { it.ticketId != review.ticketId &&
        plausibleBill(it,row.direction,row.cents,row.paymentAt,row.merchant) }
}

internal fun Ledger.correctNumberMatch(shown: Observation, numbered: String, alternative: String, version: Int) = atomic {
    val (row, review) = currentReview(shown)
    require(review.ticketId == numbered && view().alternativesToNumber(row).any { it.ticketId == alternative && it.version == version }) {
        "来源或候选账单已变化，请重新核对"
    }
    review.ticketId = alternative
    review.manualMatch = true
    review.decisionOriginalTicket = alternative
    review.decisionNumberTicket = numbered
    dao.saveReview(review)
}

internal fun Ledger.resolveNumberConflict(shown: Observation, conflict: NumberConflict, useNumber: Boolean) = atomic {
    val (row, _) = currentReview(shown)
    val stored = requireNotNull(dao.review(row.id,conflict.stage)) { "原人工确认已变化" }
    val target = if (useNumber) conflict.numbered else conflict.original
    if (stored.manualMatch && stored.ticketId == target && stored.decisionOriginalTicket == conflict.original &&
        stored.decisionNumberTicket == conflict.numbered) return@atomic
    require(view().numberConflict(row,stored) == conflict) { "来源或账单已变化，请重新核对" }
    if (useNumber) require(dao.latest(target).deletedAt == null) { "号码对应的账单已删除" }
    stored.decisionOriginalTicket = conflict.original
    stored.decisionNumberTicket = conflict.numbered
    stored.ticketId = target
    dao.saveReview(stored)
}

internal fun Ledger.applyNoticeAccount(shown: Observation, ticket: String, version: Int, account: String) = atomic {
    val (row, review) = currentReview(shown)
    require(view().numberConflict(row,review) == null) { "请先裁决账单归属" }
    require(review.ticketId == ticket && review.accountId == account) { "核对结果已变化" }
    val bill = requireNotNull(dao.latest(ticket)) { "账单已移除" }
    if (bill.accountId == account) return@atomic
    require(bill.version == version && bill.accountId == null && bill.deletedAt == null &&
        bill.type in listOf(Direction.EXPENSE,Direction.REFUND)) { "请在账单详情核对现有账户" }
    save(ticket,version,bill.draft().copy(account=account))
}
