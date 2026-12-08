package local.youyu.xiaozhang.store

import local.youyu.xiaozhang.store.LedgerDb.Observation

internal fun autoTicketId(key: String) = "auto-" + fileHash(key.toByteArray())
internal data class BookingResult(val observationId: String, val newTicket: String?)

private data class CompletedMovement(val type: Direction, val cents: Long, val merchant: String, val at: Long)

internal fun Ledger.receivePayment(input: NoticeDelivery): BookingResult = atomic {
    val owner = observeNotice(input)
    val row = dao.receiptOwner(owner)
    val ticket = when {
        input.source == PaymentSource.BANK_SMS && !input.verifiedSmsSender -> null
        input.source == PaymentSource.SAMPLE || !autoRecordNotifications() -> null
        row.lastPost < System.currentTimeMillis() - OBSERVATION_AGE -> null
        row.stage == input.evidence.stage.name -> currentMovement(row)?.let { bookMovement(row,it) }
        input.evidence.stage == NoticeStage.PAYMENT -> bookEarlierPayment(row)
        else -> null
    }
    BookingResult(owner,ticket)
}

private fun Ledger.currentMovement(row: Observation): CompletedMovement? {
    val amount = row.cents ?: return null
    val type = row.direction ?: return null
    val expectedStatus = when (type) {
        Direction.EXPENSE -> "PAID"
        Direction.INCOME -> "RECEIVED"
        Direction.REFUND -> "REFUNDED"
        else -> return null
    }
    if (row.status != expectedStatus || !dao.hasCny(row.id,row.stage,amount)) return null
    decorateCurrency(listOf(row))
    if (row.difference(type,amount,row.merchant.orEmpty()) != null) return null
    val at = dao.completedAt(row.id,row.stage) ?: return null
    return CompletedMovement(type,amount,row.merchant.orEmpty(),at)
}

// Use only the payment's own successful, explicitly denominated receipt and historical review.
internal fun Ledger.bookEarlierPayment(row: Observation): String? {
    // Bank SMS keys identify individual messages and cannot identify an earlier payment phase.
    if (row.source == PaymentSource.SAMPLE.name || row.source == PaymentSource.BANK_SMS.name || !autoRecordNotifications()) return null
    if (row.reviewStage != "REFUND" || row.conflictingEvidence) return null
    val paid = dao.review(row.id,"PAYMENT") ?: return null
    val amount = paid.historicalCents ?: return null
    if (dao.disputedReading(row.id,"PAYMENT",amount)) return null
    val at = dao.confirmedPaymentAt(row.id,amount) ?: return null
    return bookMovement(row,CompletedMovement(Direction.EXPENSE,amount,paid.historicalMerchant.orEmpty(),at))
}

private fun Ledger.bookMovement(row: Observation, movement: CompletedMovement): String? {
    val key = row.businessKey ?: return null
    if (!sourceKeyPattern.matches(key)) return null
    val (type,amount,merchant,at) = movement
    val review = dao.review(row.id,type.reviewStage())
    if (review?.manualMatch == true || review?.ticketId != null) return null
    val base = dao.byEvidence(key)?.let { dao.latest(it.ticketId) }
    val sourceKey = if (type == Direction.REFUND) key.refundKey() else key
    if (dao.byEvidence(sourceKey) != null || base != null && (type != Direction.REFUND || base.type != Direction.EXPENSE)) return null
    if (dao.profile() == null) initialize()
    val state = view()
    val prior = state.reviews.find { it.observationId == row.id && it.stage == "PAYMENT" }
    if (state.reviews.any { it.observationId == row.id && state.numberConflict(row,it) != null }) return null
    if (businessDay(at).year !in 1900..9999 ||
        state.noticeCandidates(row,at,type,amount,merchant,includeChangedBookings=true).isNotEmpty()) return null

    val original = if (type == Direction.REFUND) prior?.ticketId?.let { dao.latest(it) } ?: base else null
    if (original != null && (original.deletedAt != null || original.type != Direction.EXPENSE ||
            amount > state.refundableCents(original) || merchant.isNotEmpty() && original.merchant.isNotBlank() &&
            original.merchant != merchant && prior?.manualMatch != true)) return null
    val book = original?.bookId ?: state.profile.defaultBookId
    if (state.books.none { it.id == book }) return null
    val catDir = if (type == Direction.INCOME) Direction.INCOME else Direction.EXPENSE
    val category = original?.categoryId
        ?: state.merchantCategory(book,merchant)?.takeIf { state.category(it).direction == catDir.name }
        ?: pendingCategory(book,catDir)
    val ticket = autoTicketId(sourceKey)
    ensurePendingCategory(book,catDir,category)
    save(ticket,0,Draft(book,type,category,review?.accountId,amount,at,merchant=merchant,
        original=original?.ticketId),sourceKey=sourceKey)
    if (showBookingHint(type)) dao.insertHint(LedgerDb.BookingHint().apply { ticketId=ticket })
    syncNumber(key)
    return ticket
}

// An automatic refund can predate receipt of its original purchase. Append the relationship once.
internal fun Ledger.linkEarlierPayment(row: Observation, refundTicket: String) {
    val paid = dao.review(row.id,"PAYMENT") ?: return
    val purchase = paid.ticketId?.let { dao.latest(it) } ?: return
    val refund = dao.latest(refundTicket)
    if (refund.originalId != null || refund.deletedAt != null || purchase.deletedAt != null ||
        purchase.type != Direction.EXPENSE || refund.type != Direction.REFUND ||
        refund.occurredAt < purchase.occurredAt || dao.hadRefundOriginal(refundTicket)) return
    if (row.difference(Direction.REFUND,refund.cents,refund.merchant) != null) return
    val state = view()
    if (state.numberConflict(row,paid) != null || refund.cents > state.refundableCents(purchase)) return
    val draft = refund.draft().copy(original=purchase.ticketId)
    val linked = if (refund.version == 1) draft.copy(book=purchase.bookId,category=purchase.categoryId) else draft
    save(refundTicket,refund.version,linked)
}
