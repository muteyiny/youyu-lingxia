package local.youyu.xiaozhang.store

import java.util.UUID
import local.youyu.xiaozhang.store.LedgerDb.Observation

enum class PaymentSource(val title:String, val packages:Set<String>, val titles:Set<String>) {
    WECHAT("微信支付",setOf("com.tencent.mm"),setOf("微信支付","微信支付凭证","微信收款助手")),
    ALIPAY("支付宝",setOf("com.eg.android.AlipayGphone"),setOf("支付宝","支付助手","支付宝支付助手","交易提醒")),
    BAITIAO("京东白条",setOf("com.jd.jrapp","com.jingdong.app.mall"),setOf("京东白条","白条还款","白条交易提醒")),
    DOUYIN("抖音月付",setOf("com.ss.android.ugc.aweme"),setOf("抖音月付","月付账单","月付还款")),
    BANK_SMS("银行动账短信",setOf("sms.bank.local"),setOf("银行动账短信")),
    SAMPLE("虚构测试来源",setOf("youyu.lingxia","local.youyu.xiaozhang"),setOf("有余灵匣 · 虚构支付","有余小账 · 虚构支付"));
}

enum class PaymentState(val title:String) {
    PAID("支付成功"), RECEIVED("入账成功"), REFUNDED("退款到账"), REPAID("还款成功"), FAILED("支付失败"), CLOSED("交易关闭"), UNKNOWN("状态待核对")
}

enum class AmountIssue(val title: String) {
    INVALID("通知中的金额格式或范围无效"), DIFFERENT("通知中的金额数值不一致"),
    NON_CNY("币种未确认为人民币，人民币金额待确认"), CURRENCY_CONFLICT("通知中的币种线索不一致，人民币金额待确认")
}

enum class NoticeStage { PAYMENT, PAYMENT_PENDING, INCOME, REFUND, REFUND_PENDING, REPAYMENT, REPAYMENT_PENDING, UNSPECIFIED }

internal class NoticeContent(val hash: String, val explicitCny: Boolean, val previousAmount: Long?, val legacyReadings: () -> List<ParsedPayment>)

internal data class ParsedPayment(val state:PaymentState, val cents:Long?, val merchant:String?, val fundingHint:String?,
                         val businessKey:String?, val numberTail:String?, val channel:String?, val amountIssue:AmountIssue? = null,
                         val hasState: Boolean = true, val stage: NoticeStage, internal val content: NoticeContent? = null)

// Read only the named notification fields. Ordinary chat and promotion titles are excluded by the caller.
internal object PaymentParser {
    private val separator = Regex("[；;。]+")
    private val version13Separator = Regex("[；;，。\\n\\r]+")
    private const val listMarks = "，,、/"
    private val comma = Regex("""，|,(?=\s*[\p{L}]+\s*[:：])""")
    private val states = mapOf(
        "支付成功" to PaymentState.PAID, "付款成功" to PaymentState.PAID, "消费成功" to PaymentState.PAID,
        "退款已到账" to PaymentState.REFUNDED, "退款到账" to PaymentState.REFUNDED, "已收到退款" to PaymentState.REFUNDED,
        "还款成功" to PaymentState.REPAID, "支付失败" to PaymentState.FAILED, "付款失败" to PaymentState.FAILED,
        "交易关闭" to PaymentState.CLOSED, "订单已关闭" to PaymentState.CLOSED,
        "退款申请已提交" to PaymentState.UNKNOWN, "退款处理中" to PaymentState.UNKNOWN,
        "退款待到账" to PaymentState.UNKNOWN, "退款尚未到账" to PaymentState.UNKNOWN, "退款待入账" to PaymentState.UNKNOWN,
        "支付处理中" to PaymentState.UNKNOWN, "支付状态待确认" to PaymentState.UNKNOWN,
        "退款申请已受理" to PaymentState.UNKNOWN, "支付结果待确认" to PaymentState.UNKNOWN,
        "交易处理中" to PaymentState.UNKNOWN, "还款处理中" to PaymentState.UNKNOWN
    )
    // A completed or pending event is asserted by the clause itself. A mention of a payment service is insufficient.
    private val token = NoticeAmounts.currencyToken
    private val amountText = """(?:$token\s*[+\-]?[0-9.]+(?:\s*$token)?|[+\-]?[0-9.]+\s*$token|[¥￥][¥￥+\-0-9a-zA-Z.,元\s]*|[+\-0-9.][¥￥+\-0-9.,元\s]*元)"""
    private val bareAmount = Regex(amountText)
    private val eventStart = Regex("^(?:交易状态[：:]\\s*)?(" + states.keys.joinToString("|") + ")")
    private val event = Regex(eventStart.pattern + "(?:[\\s：:]*(" + amountText + "))?$")
    private val betweenAmounts = Regex("(?<=[元0-9])\\s+(?=[¥￥]|[+\\-]?[0-9.]+\\s*元)")
    private val order=Regex("[A-Za-z0-9][A-Za-z0-9_-]{3,95}")
    private val embeddedNumber=Regex("""(?:交易号|交易单号|交易订单号)\s*[:：]""")
    internal fun merchantWithoutNumberLabel(text: String?)=text?.takeUnless(embeddedNumber::containsMatchIn)
    private val bank=Regex("([\\p{IsHan}]{2,12}(?:银行|信用卡|储蓄卡))\\s*[(（]?尾号\\s*([0-9]{4})[)）]?")
    private val paymentAmounts = setOf("支付金额","付款金额","消费金额")
    private val refundAmounts = setOf("退款金额","退款到账金额")
    private val repaymentAmounts = setOf("还款金额")
    private val paymentAccounts = setOf("付款方式","付款账户","支付账户")
    private val refundAccounts = setOf("退款账户","退款到账账户","到账账户")
    private val repaymentAccounts = setOf("还款账户")
    private val commonCurrencies = setOf("币种","货币","货币种类","交易币种","币种代码","currency")
    private val currencyLabels = commonCurrencies + setOf("支付币种", "退款币种", "还款币种")
    private val commonAmounts = setOf("金额","交易金额")
    private val amountLabels = commonAmounts + paymentAmounts + refundAmounts + repaymentAmounts
    private val numericPart = Regex("""[+\-]?[0-9]+(?:\.[0-9]+)?""")
    private val paymentFields = paymentAmounts + paymentAccounts + "支付币种"
    private val refundFields = refundAmounts + refundAccounts + "退款币种"
    private val repaymentFields = repaymentAmounts + repaymentAccounts + "还款币种"
    private val evidenceFields = paymentFields + refundFields + repaymentFields + commonAmounts + commonCurrencies +
        setOf("交易号","交易单号","交易订单号","微信支付交易单号","商家","商户","商户名称","支付渠道","付款渠道")

    private fun eventStage(word: String): NoticeStage = when (states.getValue(word)) {
        PaymentState.PAID, PaymentState.CLOSED, PaymentState.FAILED -> NoticeStage.PAYMENT
        PaymentState.RECEIVED -> NoticeStage.INCOME
        PaymentState.REFUNDED -> NoticeStage.REFUND
        PaymentState.REPAID -> NoticeStage.REPAYMENT
        PaymentState.UNKNOWN -> when {
            word.startsWith("退款") -> NoticeStage.REFUND_PENDING
            word.startsWith("还款") -> NoticeStage.REPAYMENT_PENDING
            word.startsWith("支付") -> NoticeStage.PAYMENT_PENDING
            else -> NoticeStage.UNSPECIFIED
        }
    }

    private fun field(clause: String, keepCase: Boolean = false): Pair<String, String>? {
        val colon = clause.indexOfFirst { it == '：' || it == ':' }
        if (colon < 1) return null
        val label = clause.take(colon).trim()
        return (if (keepCase) label else label.lowercase()) to clause.substring(colon + 1).trim()
    }

    private fun continuesAmount(previous: String, next: String): Boolean {
        val named = field(previous)
        val preceding = if (named?.first in amountLabels) named!!.second else {
            val head = eventStart.find(previous)
            when {
                head != null -> previous.substring(head.range.last + 1).trimStart { it.isWhitespace() || it == '：' || it == ':' }
                bareAmount.matches(previous) -> previous
                else -> return bareAmount.matches("$previous $next")
            }
        }
        if (NoticeAmounts.isCurrencyList(next)) return true
        return (preceding.isEmpty() || NoticeAmounts.isCurrencyList(preceding)) &&
            (numericPart.matches(next) || bareAmount.matches(next))
    }

    private fun clauses(body: String, keepWrappedCurrencies: Boolean, keepWrappedAmounts: Boolean = false): List<String> = buildList {
        for (section in body.split(separator)) {
            val sectionStart = size
            var inCurrency = false
            var continued = false
            var hasPreviousLine = false
            for (raw in section.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val pieces = line.split(comma)
                inCurrency = inCurrency && keepWrappedCurrencies && (continued || line.first() in listMarks ||
                    NoticeAmounts.isCurrencyList(pieces.first().trim()))
                for ((index, piece) in pieces.withIndex()) {
                    val text = piece.trim()
                    if (text.isEmpty()) continue
                    val label = field(text)?.first
                    if (keepWrappedAmounts && hasPreviousLine && index == 0 && label == null && continuesAmount(last(), text)) {
                        this[lastIndex] = last() + " " + text
                    } else if (inCurrency && label == null && !event.matches(text) && !bareAmount.matches(text)) {
                        this[lastIndex] = last() + "，" + text
                    } else {
                        add(text)
                        inCurrency = label in currencyLabels
                    }
                }
                continued = line.last() in listMarks || line.last() == ':' || line.last() == '：'
                hasPreviousLine = size > sectionStart
            }
        }
    }

    fun parse(source:PaymentSource,title:String,body:String):ParsedPayment? {
        if (title !in source.titles || body.length > 2048) return null
        val current = clauses(body, keepWrappedCurrencies = true, keepWrappedAmounts = true)
        var explicitCny = false
        val parsed = readFields(source, current, onCurrency = { explicitCny = it }) ?: return null
        // Only a digest goes to disk. Historical projections are needed if an old receipt still exists.
        val previousAmount = if (parsed.amountIssue != null && ('\n' in body || '\r' in body))
            readFields(source, clauses(body, keepWrappedCurrencies = true))?.cents else null
        val content = NoticeContent(fileHash(("${title.length}:$title$body").toByteArray()), explicitCny, previousAmount) {
            val v14 = clauses(body, keepWrappedCurrencies = false)
            val v13 = body.split(version13Separator).map(String::trim).filter(String::isNotEmpty)
            listOfNotNull(if (v14 == current) parsed else readFields(source, v14),
                readFields(source, v13, version13 = true)).distinct()
        }
        return parsed.copy(content = content)
    }

    private fun readFields(source: PaymentSource, clauses: List<String>, version13: Boolean = false, onCurrency: (Boolean) -> Unit = {}): ParsedPayment? {
        val events = clauses.mapNotNull(event::matchEntire)
        val state = events.map { states.getValue(it.groupValues[1]) }.distinct().singleOrNull() ?: PaymentState.UNKNOWN
        val fields = clauses.mapNotNull { field(it, keepCase = version13) }.groupBy({ it.first }, { it.second })
        fun single(vararg labels: String) = labels.flatMap { fields[it].orEmpty() }.distinct().singleOrNull()

        val scopes = listOf(NoticeStage.PAYMENT to paymentFields, NoticeStage.REFUND to refundFields,
            NoticeStage.REPAYMENT to repaymentFields).filter { (_, labels) -> labels.any(fields::containsKey) }.map { it.first }
        val eventStages = events.map { eventStage(it.groupValues[1]) }.distinct()
        val amountScopes = listOf(NoticeStage.PAYMENT to paymentAmounts, NoticeStage.REFUND to refundAmounts,
            NoticeStage.REPAYMENT to repaymentAmounts).filter { (_, labels) -> labels.any(fields::containsKey) }.map { it.first }
        if (events.isEmpty() && scopes.size > 1 && amountScopes.size != 1) return null
        val stage = if (events.isEmpty()) amountScopes.singleOrNull() ?: scopes.singleOrNull() ?: NoticeStage.UNSPECIFIED
            else eventStages.singleOrNull() ?: NoticeStage.UNSPECIFIED
        val (amountLabels, accountLabels, denomination) = when (stage) {
            NoticeStage.PAYMENT, NoticeStage.PAYMENT_PENDING -> Triple(paymentAmounts, paymentAccounts, "支付币种")
            NoticeStage.REFUND, NoticeStage.REFUND_PENDING -> Triple(refundAmounts, refundAccounts, "退款币种")
            NoticeStage.REPAYMENT, NoticeStage.REPAYMENT_PENDING -> Triple(repaymentAmounts, repaymentAccounts, "还款币种")
            NoticeStage.INCOME, NoticeStage.UNSPECIFIED -> Triple(emptySet(), emptySet(), "")
        }
        val mixed = eventStages.size > 1
        val otherRole = (paymentFields + refundFields + repaymentFields).any {
            it in fields && it !in amountLabels && it !in accountLabels && it != denomination
        }
        val genericLabels = if (otherRole || mixed) emptySet() else commonAmounts
        val inline = if (mixed) emptyList() else events.mapNotNull { it.groups[2]?.value } +
            (if (otherRole) emptyList() else clauses.filter(bareAmount::matches))
        val amounts = (amountLabels + genericLabels).flatMap { fields[it].orEmpty() } + inline.flatMap { it.split(betweenAmounts) }
        val money = NoticeAmounts.read(amounts, (commonCurrencies + denomination).flatMap { fields[it].orEmpty() },
            rejectBlankDenomination = !version13)
        onCurrency(money.explicitCny)
        val numbers=listOf("交易号","交易单号","交易订单号","微信支付交易单号").flatMap { fields[it].orEmpty() }.distinct()
        val id=numbers.singleOrNull()?.takeIf(order::matches)
        val key=id?.let {
            when(source) {
                PaymentSource.WECHAT -> externalKey(StatementSource.WECHAT,it)
                PaymentSource.ALIPAY -> externalKey(StatementSource.ALIPAY,it)
                else -> source.name+":id:"+fileHash(it.toByteArray())
            }
        }
        val merchant=merchantWithoutNumberLabel(single("商家","商户","商户名称"))?.takeIf {it.length in 1..48 && it.none(Char::isISOControl)}
        val funding=accountLabels.flatMap { fields[it].orEmpty() }.distinct().singleOrNull()
        val hint=when {
            funding in setOf("零钱","零钱通","余额","余额宝","白条","月付") -> funding
            funding!=null -> bank.matchEntire(funding)?.let {it.groupValues[1]+" 尾号 "+it.groupValues[2]}
            else -> null
        }
        val channel=single("支付渠道","付款渠道")?.takeIf {
            it in setOf("微信支付","支付宝","京东支付","抖音支付","京东白条","抖音月付") ||
                source==PaymentSource.SAMPLE && it=="测试支付"
        }
        if (events.isEmpty()) {
            val detailOnly = fields.values.sumOf { it.size } == clauses.size && fields.keys.all { it in evidenceFields }
            if (!detailOnly || id == null || (amounts.isEmpty() && money.issue == null && hint == null && merchant == null && channel == null)) return null
        }
        fun withoutNumber(value:String?)=value?.takeUnless { text -> numbers.any { order.matches(it) && it in text } }
        return ParsedPayment(state,money.cents,withoutNumber(merchant),withoutNumber(hint),key,
            id?.takeIf {it.length>4}?.takeLast(4),channel,money.issue,events.isNotEmpty(),stage)
    }
}

internal data class NoticeDelivery(val source:PaymentSource,val packageName:String,val slot:String,val posted:Long,
                          val eventTime:Long,val payment:ParsedPayment,val verifiedSmsSender:Boolean=false) {
    internal val evidence = payment.copy(content = null)
}

internal const val OBSERVATION_AGE=30L*24*60*60*1000
fun Ledger.recentObservations(limit:Int,now:Long=System.currentTimeMillis())=atomic {
    cleanNoticeHistory(now)
    dao.recentNotices(now-OBSERVATION_AGE,limit).also { decorateCurrency(it) }
}

internal fun Ledger.cleanNoticeHistory(now: Long) = atomic {
    dao.expireWechatReceipts(now-OBSERVATION_AGE)
    dao.expireWork(now-OBSERVATION_AGE)
    dao.expireNotices(now-OBSERVATION_AGE)
}

internal fun Ledger.decorateCurrency(rows: List<Observation>) {
    val byId = rows.associateBy { it.id }
    for (ids in byId.keys.chunked(500)) {
        for (id in dao.pendingCurrencies(ids)) byId.getValue(id).needsCurrencyConfirmation = true
        for ((owner, receipts) in dao.currencyNotes(ids).groupBy { it.observationId }) {
            val row = byId.getValue(owner)
            row.currencyHistory = receipts
            val current = receipts.filter { it.readingStage != null && it.readingStage == row.stage &&
                (it.readingCents == null || it.readingCents == row.cents) }
            val issues = current.map { it.digest.substringAfter('!') }
            row.replayCurrencyIssue = issues.firstOrNull { it == AmountIssue.CURRENCY_CONFLICT.name } ?: issues.firstOrNull()
            val cents = row.cents
            row.unverifiedLegacyAmount = cents != null && receipts.any { it.readingStage == null } &&
                !dao.hasConfirmedReading(owner, row.stage, cents)
        }
    }
}

private fun Observation.evidence() = ParsedPayment(
    PaymentState.valueOf(status), cents, merchant, fundingHint, businessKey, numberTail, channel,
    amountIssue?.let(AmountIssue::valueOf), hasState = status != PaymentState.UNKNOWN.name ||
        stage in setOf("PAYMENT_PENDING", "REFUND_PENDING", "REPAYMENT_PENDING"),
    stage = NoticeStage.valueOf(requireNotNull(stage))
)

private fun <T> differs(first: T?, second: T?) = first != null && second != null && first != second

private fun ParsedPayment.advancesFrom(previous: ParsedPayment): Boolean {
    if (!hasState || businessKey == null || businessKey != previous.businessKey ||
        differs(merchant, previous.merchant)) return false
    return when (stage) {
        NoticeStage.REFUND -> state == PaymentState.REFUNDED && previous.stage in setOf(
            NoticeStage.PAYMENT, NoticeStage.PAYMENT_PENDING, NoticeStage.REFUND_PENDING, NoticeStage.UNSPECIFIED)
        NoticeStage.REFUND_PENDING -> previous.stage in setOf(NoticeStage.PAYMENT, NoticeStage.PAYMENT_PENDING)
        NoticeStage.PAYMENT -> state == PaymentState.PAID && previous.stage == NoticeStage.PAYMENT_PENDING
        NoticeStage.REPAYMENT -> state == PaymentState.REPAID && previous.stage == NoticeStage.REPAYMENT_PENDING
        else -> false
    }
}

private fun ParsedPayment.commonDetail() = stage == NoticeStage.UNSPECIFIED && !hasState &&
    cents == null && fundingHint == null && amountIssue == null

private fun ParsedPayment.compatibleWith(previous: ParsedPayment): Boolean {
    if (stage != previous.stage && !commonDetail() && !previous.commonDetail()) return false
    return !differs(businessKey, previous.businessKey) && !differs(merchant, previous.merchant) &&
        (state == previous.state || state == PaymentState.UNKNOWN || previous.state == PaymentState.UNKNOWN) &&
        !differs(cents, previous.cents) && !differs(fundingHint, previous.fundingHint) &&
        !differs(channel, previous.channel) && !differs(amountIssue, previous.amountIssue) &&
        !(amountIssue != null && previous.cents != null || previous.amountIssue != null && cents != null)
}

// Both inputs have already passed same-stage and field compatibility checks.
private fun ParsedPayment.supplement(previous: ParsedPayment): ParsedPayment = copy(
    state = if (state == PaymentState.UNKNOWN) previous.state else state,
    hasState = hasState || previous.hasState,
    stage = if (commonDetail()) previous.stage else stage,
    cents = cents ?: previous.cents,
    amountIssue = amountIssue ?: previous.amountIssue,
    merchant = merchant ?: previous.merchant,
    channel = channel ?: previous.channel,
    fundingHint = fundingHint ?: previous.fundingHint,
    businessKey = businessKey ?: previous.businessKey,
    numberTail = numberTail ?: previous.numberTail
)

private fun Observation.applyEvidence(p: ParsedPayment) {
    stage = p.stage.name
    status = p.state.name
    cents = p.cents
    amountIssue = p.amountIssue?.name
    merchant = p.merchant
    channel = p.channel
    fundingHint = p.fundingHint
    businessKey = p.businessKey
    numberTail = p.numberTail
}

private fun NoticeDelivery.confirmsAnonymous(row: Observation): Boolean {
    val payment = evidence
    if (!row.active || row.stage == null || row.businessKey != null || payment.businessKey == null) return false
    if (row.lastPost != posted && (eventTime <= 0 || row.eventTime != eventTime)) return false
    if (row.cents == null || row.cents != payment.cents) return false
    val corroborated = (row.merchant != null && row.merchant == payment.merchant) ||
        (row.fundingHint != null && row.fundingHint == payment.fundingHint)
    val anonymous = row.evidence()
    // Assign a business number only when its delivery independently supplies the saved evidence.
    return corroborated && payment.compatibleWith(anonymous) && payment.supplement(anonymous) == payment
}

internal fun encodeReceipt(fields: List<String?>) =
    fields.joinToString("") { value -> value?.let { "${it.length}:$it" } ?: "-:" }

internal fun NoticeDelivery.legacyReceiptFields(p: ParsedPayment): String {
    val fields = listOf(slot, posted.toString(), eventTime.toString(), p.businessKey, p.state.name, p.cents?.toString(),
        p.merchant, p.fundingHint, p.channel) + listOfNotNull(p.amountIssue?.name, "DETAIL_ONLY".takeUnless { p.hasState })
    return encodeReceipt(fields)
}

// A re-posted receipt can be new to Android while its payment predates an already received refund.
private fun NoticeDelivery.earlierEvidence(row: Observation): Boolean {
    val paymentRefund = (evidence.state == PaymentState.PAID && row.status == "REFUNDED") ||
        (evidence.state == PaymentState.REFUNDED && row.status == "PAID")
    if (paymentRefund && eventTime > 0 && row.eventTime > 0) {
        return eventTime < row.eventTime || eventTime == row.eventTime && evidence.state == PaymentState.PAID
    }
    return posted < row.lastPost
}

internal fun Ledger.observeNotice(input: NoticeDelivery): String = atomic {
    val p = input.evidence
    val content = requireNotNull(input.payment.content)
    val digest = "input-v1:" + input.inputDigest() + ":"
    fun recordBookingEvidence(owner: String) {
        val cny = content.explicitCny && p.cents != null
        val at = (input.eventTime.takeIf { it > 0 } ?: input.posted).takeIf {
            p.state == PaymentState.PAID || p.state == PaymentState.RECEIVED || p.state == PaymentState.REFUNDED
        }
        if (at != null || cny) dao.recordBookingEvidence(owner,digest,cny,at)
    }
    dao.replayOwner(input, digest)?.let {
        recordBookingEvidence(it)
        p.businessKey?.let(::syncNumber)
        return@atomic it
    }
    dao.expireNotices(System.currentTimeMillis() - OBSERVATION_AGE)

    val latest = dao.latestNotice(input.slot)
    val known = p.businessKey?.let { dao.noticesByBusiness(input.packageName, it) }.orEmpty().filter { it.stage != null }
    val compatible = known.filter { p.compatibleWith(it.evidence()) }
    val current = if (known.isEmpty()) {
        latest?.takeIf(input::confirmsAnonymous)
    } else if (compatible.isNotEmpty()) {
        val exact = compatible.filter { it.evidence() == p }
        exact.singleOrNull { (it.lastSlot ?: it.slot) == input.slot } ?: exact.singleOrNull() ?: compatible.singleOrNull()
    } else {
        known.singleOrNull {
            if (input.earlierEvidence(it)) it.evidence().advancesFrom(p) else p.advancesFrom(it.evidence())
        }
    }
    val row = current ?: Observation().apply {
        id = UUID.randomUUID().toString()
        source = input.source.name
        sourcePackage = input.packageName
        slot = input.slot
        firstPost = input.posted
        if (known.isNotEmpty()) {
            conflictingEvidence = true
            dao.flagConflictingNotices(sourcePackage, requireNotNull(p.businessKey))
        }
    }
    val before = current?.evidence()
    val older = current != null && input.earlierEvidence(row)
    val after = when {
        before == null -> p
        p.compatibleWith(before) && (!older || p.businessKey != null && p.businessKey == before.businessKey) ->
            p.supplement(before)
        older -> before
        else -> p.copy(merchant = p.merchant ?: before.merchant)
    }
    if (before != after) {
        row.applyEvidence(after)
        row.revision++
    }
    if (!older) row.eventTime = input.eventTime
    if (current != null && input.posted < row.lastPost) {
        // Keep the newest notification active. Only the bounds of the observed history can move.
        if (input.posted < row.firstPost) {
            val newestSlot = row.lastSlot ?: row.slot
            row.firstPost = input.posted
            row.slot = input.slot
            row.lastSlot = newestSlot.takeIf { it != row.slot }
        }
    } else {
        if (latest == null || input.posted >= latest.lastPost) {
            if (latest?.id != row.id || !row.active) dao.closeNotices(input.slot, input.posted)
            row.active = true
        } else row.active = false
        row.lastSlot = input.slot.takeIf { it != row.slot }
        row.lastPost = input.posted
    }
    if (current == null) dao.insertNotice(row) else dao.updateNotice(row)
    dao.rememberNewInput(input, digest, row.id)
    recordBookingEvidence(row.id)
    before?.takeIf { it.stage.name != row.stage }?.let { rememberEarlierPhase(row,it) }
    if (older && p.stage.name != row.stage) rememberEarlierPhase(row,p)
    row.businessKey?.let { key ->
        if (current != null && before?.businessKey == null && sourceKeyPattern.matches(key) && dao.byEvidence(key) == null) {
            val confirmed = dao.review(row.id,row.reviewStage)
            val ticket = confirmed?.ticketId
            if (confirmed?.manualMatch == true && ticket != null && !dao.hasSourceNumber(ticket,row.source+":id:*"))
                attachSource(ticket,key)
        }
        syncNumber(key)
    }
    row.id
}
