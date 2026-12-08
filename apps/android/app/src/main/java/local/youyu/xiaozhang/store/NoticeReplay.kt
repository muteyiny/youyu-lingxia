package local.youyu.xiaozhang.store

import local.youyu.xiaozhang.store.LedgerDb.ObservationReceipt

private class PriorKey(input: NoticeDelivery, reading: ParsedPayment) {
    private val fields = input.legacyReceiptFields(reading)
    val staged = fileHash((fields + ":" + reading.stage.name).toByteArray())
    val unstaged = fileHash(fields.toByteArray())
}

private fun StoreDao.rekey(old: ObservationReceipt, key: String) {
    check(bindNoticeInput(old.digest, key) == 1)
}

private fun StoreDao.link(key: String, owner: String, reading: ParsedPayment) = rememberNotice(ObservationReceipt().apply {
    digest = key
    observationId = owner
    readingStage = reading.stage.name
    readingCents = reading.cents
})

private fun StoreDao.bound(input: NoticeDelivery, hash: String) =
    boundPreviousReceipt(input.packageName, input.evidence.businessKey, input.slot, hash)

private fun ParsedPayment.currencyIssue() =
    amountIssue?.takeIf { it == AmountIssue.NON_CNY || it == AmountIssue.CURRENCY_CONFLICT }

// A direct reading may identify a legacy digest still held by another raw body.
// Record that evidence with the chosen owner on its first delivery or its replay.
private fun StoreDao.directKey(input: NoticeDelivery, prefix: String, owner: String, staged: String): String =
    if (bound(input, staged)?.observationId == owner) prefix + "?" + staged else prefix

internal fun StoreDao.rememberNewInput(input: NoticeDelivery, prefix: String, owner: String) {
    val key = if (input.evidence.currencyIssue() == null)
        directKey(input, prefix, owner, PriorKey(input, input.evidence).staged) else prefix
    link(key, owner, input.evidence)
}

private fun StoreDao.mark(old: ObservationReceipt, key: String, reading: ParsedPayment) {
    rekey(old, key)
    recordReading(key, reading.stage.name, reading.cents)
}

private fun NoticeDelivery.historicalCents(suffix: String): Long? {
    val content = requireNotNull(payment.content)
    val hash = suffix.substringBefore('!')
    if (hash.isEmpty() && content.previousAmount != null) return content.previousAmount
    return content.legacyReadings().filter { reading ->
        reading.cents != null && reading.amountIssue == null &&
            reading.copy(cents = evidence.cents, amountIssue = evidence.amountIssue) == evidence &&
            (hash.isEmpty() || PriorKey(this, reading).let { hash == it.staged || hash == it.unstaged })
    }.mapNotNull { it.cents }.distinct().singleOrNull()
}

// New keys hold the raw input prefix, an optional original digest, and (only for a
// disputed historical reading) !NON_CNY or !CURRENCY_CONFLICT. No raw text is stored.
internal fun StoreDao.replayOwner(input: NoticeDelivery, prefix: String): String? {
    val payment = input.evidence
    val current = PriorKey(input, payment)
    val exact = inputReceipt(prefix)
    val issue = payment.currencyIssue()
    if (exact != null) {
        val suffix = exact.digest.removePrefix(prefix)
        if ('!' in suffix) {
            if (exact.readingStage == null) recordReading(exact.digest, payment.stage.name, input.historicalCents(suffix))
            return exact.observationId
        }
        if (exact.readingStage == null && payment.amountIssue == null && payment.cents != null)
            recordReading(exact.digest, payment.stage.name, payment.cents)
        if (suffix.startsWith('?')) return exact.observationId
        if (suffix.isNotEmpty() && issue != null && suffix != current.staged && suffix != current.unstaged) {
            // v15 may already have bound this raw body using a lossy interpretation.
            if (!hasOtherReceipt(exact.observationId, exact.digest)) {
                mark(exact, exact.digest + "!" + issue.name, payment.copy(cents = exact.readingCents ?: input.historicalCents(suffix)))
                return exact.observationId
            }
            val confirmed = confirmedCandidates(exact.observationId, suffix).singleOrNull()
            if (confirmed == null) rekey(exact, suffix) else {
                removeReceipt(exact.digest)
                rekey(confirmed, confirmed.digest.replace(":?", ":"))
            }
            return null
        }
        if (suffix.isEmpty()) {
            val legacy = previousReceipt(input.packageName, current.staged, current.unstaged)
            if (legacy != null && legacy.observationId == exact.observationId) {
                removeReceipt(exact.digest)
                mark(legacy, prefix + legacy.digest, payment)
            } else if (issue != null && input.payment.content?.previousAmount != null) {
                val oldAmount = input.payment.content.previousAmount
                val matchesReceipt = exact.readingStage == payment.stage.name && exact.readingCents == oldAmount
                val owner = if (exact.readingStage == null) receiptOwner(exact.observationId) else null
                if (matchesReceipt || (owner?.stage == payment.stage.name && owner.cents == oldAmount))
                    mark(exact, prefix + "!" + issue.name, payment.copy(cents = oldAmount))
            } else if (issue == null) {
                val key = directKey(input, prefix, exact.observationId, current.staged)
                if (key != exact.digest) rekey(exact, key)
            }
        }
        return exact.observationId
    }

    val strong = previousReceipt(input.packageName, current.staged, current.unstaged)
    if (strong != null) {
        mark(strong, prefix + strong.digest, payment)
        return strong.observationId
    }
    // A later exact historical interpretation can resolve a tentative, single-receipt
    // association. Both raw bodies remain attributed and the real original gets its suffix.
    val pending = bound(input, current.staged)
    if (pending != null && '!' in pending.digest) {
        val marker = pending.digest.substringAfter('!')
        rekey(pending, pending.digest.substringBeforeLast(':') + ":!" + marker)
        link(prefix + current.staged, pending.observationId, payment)
        return pending.observationId
    }
    if (issue == null) return null
    for (reading in requireNotNull(input.payment.content).legacyReadings()) {
        if (reading.cents == null || reading.amountIssue != null ||
            reading.copy(cents = payment.cents, amountIssue = payment.amountIssue) != payment) continue
        val key = PriorKey(input, reading)
        val loose = previousReceipt(input.packageName, key.staged, key.unstaged)
        val prior = loose ?: bound(input, key.staged) ?: continue
        // A match obtained only by dropping currency cannot speak for other receipts.
        if (hasOtherReceipt(prior.observationId, prior.digest)) continue
        if (loose != null) mark(loose, prefix + loose.digest + "!" + issue.name, reading)
        else link(prefix + "!" + issue.name, prior.observationId, reading)
        return prior.observationId
    }
    return null
}
