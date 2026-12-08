package local.youyu.xiaozhang.store

/**
 * 纯离线中国主流银行动账短信解析器。
 *
 * 安全与准确性护栏：
 * - 零网络依赖，原始短信正文绝不落盘，仅保留不可逆摘要用于去重；
 * - 强力拦截验证码、营销推广、账单提醒与交易失败短信；
 * - 剥离余额和日期，只从货币标记或交易动词读取金额；
 * - 外币交易、多金额歧义或缺少银行/卡特征的普通短信一律拒绝，绝不猜测。
 */
internal object SmsReceiptParser {
    private const val MAX_SMS_LENGTH = 1024

    private val otpReject = Regex(
        "验证码|校验码|动态码|动态密码|确认码|授权码|短信口令|登录密码|支付密码|请勿告知|切勿泄露|转发无效"
    )
    private val noiseReject = Regex(
        "退订|回T|回复TD|邀您|最高可借|额度提升|账单日|本期账单|应还金额|最低还款|最后还款日|到期还款|预授权|预约成功|交易失败|付款失败|扣款失败|余额不足|密码错误|审核通过|申请已受理|请按时还款|免息期"
    )
    private val foreignCurrency = Regex(
        "(?i)(?:\\b(?:USD|EUR|GBP|JPY|HKD|AUD|CAD|SGD|KRW|MOP|TWD|THB|CHF|NZD)\\b|美元|美金|欧元|英镑|日元|港币|港元|澳元|加元|新加坡元|新币|韩元|澳门元|台币|泰铢)"
    )

    private val senderBanks = mapOf(
        "95588" to "工商银行",
        "95533" to "建设银行",
        "95599" to "农业银行",
        "95566" to "中国银行",
        "95555" to "招商银行",
        "95559" to "交通银行",
        "95580" to "邮储银行",
        "95528" to "浦发银行",
        "95558" to "中信银行",
        "95508" to "广发银行",
        "95561" to "兴业银行",
        "95595" to "光大银行",
        "95568" to "民生银行",
        "95511" to "平安银行",
        "95577" to "华夏银行",
        "95526" to "北京银行",
        "95594" to "上海银行",
        "95319" to "江苏银行",
        "95574" to "宁波银行",
        "95398" to "杭州银行",
        "95302" to "南京银行",
        "95384" to "微众银行",
        "95188" to "网商银行",
    )

    private val bankAliases = listOf(
        "中国工商银行" to "工商银行",
        "工商银行" to "工商银行",
        "工行" to "工商银行",
        "中国建设银行" to "建设银行",
        "建设银行" to "建设银行",
        "建行" to "建设银行",
        "中国农业银行" to "农业银行",
        "农业银行" to "农业银行",
        "农行" to "农业银行",
        "中国银行" to "中国银行",
        "中行" to "中国银行",
        "招商银行" to "招商银行",
        "招行" to "招商银行",
        "交通银行" to "交通银行",
        "交行" to "交通银行",
        "中国邮政储蓄银行" to "邮储银行",
        "邮政储蓄银行" to "邮储银行",
        "邮储银行" to "邮储银行",
        "邮储" to "邮储银行",
        "上海浦东发展银行" to "浦发银行",
        "浦发银行" to "浦发银行",
        "浦发" to "浦发银行",
        "中信银行" to "中信银行",
        "广发银行" to "广发银行",
        "兴业银行" to "兴业银行",
        "中国光大银行" to "光大银行",
        "光大银行" to "光大银行",
        "中国民生银行" to "民生银行",
        "民生银行" to "民生银行",
        "平安银行" to "平安银行",
        "华夏银行" to "华夏银行",
        "北京银行" to "北京银行",
        "上海银行" to "上海银行",
        "江苏银行" to "江苏银行",
        "宁波银行" to "宁波银行",
        "杭州银行" to "杭州银行",
        "南京银行" to "南京银行",
        "微众银行" to "微众银行",
        "网商银行" to "网商银行",
        "渤海银行" to "渤海银行",
        "浙商银行" to "浙商银行",
        "恒丰银行" to "恒丰银行",
    )

    private val bracketSig = Regex("[【\\[]([^】\\]]{2,20})[】\\]]")
    private val genericBank = Regex("([\\p{IsHan}]{2,10}(?:银行|农信|农商行|信用社))")
    private val cardTailPatterns = listOf(
        Regex("""(?:尾号|账户|账号|卡号|储蓄卡|借记卡|信用卡|一卡通|借记账户)[\s:：为（(*＊]{0,12}([0-9]{12,19}|[0-9]{4})(?![0-9.年月元])"""),
        Regex("""[*＊]+([0-9]{4})(?![0-9])"""),
    )

    private val balanceClause = Regex(
        "(?:当前|活期|账户|卡内|账面|交易后|最新)?(?:余额|可用余额|可用额度|剩余额度|当前欠款|信用额度)[为是：:\\s]*(?:人民币|RMB|CNY|[¥￥])?\\s*[+\\-]?[0-9,]+(?:\\.[0-9]{1,2})?\\s*元?",
        RegexOption.IGNORE_CASE,
    )
    private val dateTimeClause = Regex("\\d{4}年\\d{1,2}月\\d{1,2}日|\\d{1,2}月\\d{1,2}日|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d{1,2}:\\d{2}(?::\\d{2})?")
    private const val ownAccount = "(?:本人|自己|自有|名下)(?:名下)?的?(?:账户|账号|银行卡|卡)"
    private val ownTransfer = Regex(
        "(?:向|往|到|至)$ownAccount(?:转出|转入|划转|转账|汇出)|" +
        "(?:转入|转至|转到|转给|转账至|转出至|划入|汇入)$ownAccount|" +
        "$ownAccount(?:(?:之间|间)?互转|(?:之间|间)(?:转账|划转))"
    )

    private val refundWords = Regex("退款|退货|冲正|退回")
    private val repayWords = Regex("还款成功|成功还款|已还款|自动还款|信用卡还款|归还欠款")
    private val incomeWords = Regex("收入|入账|转入|存入|收款|工资|代发|薪资|报销|汇入|到账|结息|分红|贷记(?!卡|账户)")
    private val expenseWords = Regex("消费|支出|扣款|付款|支付(?!宝)|转出|汇出|取款|取现|刷卡|POS|代扣|借记(?!卡|账户)|扣划", RegexOption.IGNORE_CASE)

    private const val numberToken = """[0-9]+(?:[.,][0-9]+)*"""
    private val groupedAmount = Regex("""[0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]{1,2})?""")
    private val explicitAmount = Regex(
        """(?:人民币|RMB|CNY|[¥￥])\s*[+-]?($numberToken)|(?<![0-9.,])[+-]?($numberToken)\s*元""",
        RegexOption.IGNORE_CASE,
    )
    private val verbDecimalAmount = Regex(
        """(?:消费|支出|扣款|付款|支付(?!宝)|转出|汇出|取款|取现|刷卡|POS|代扣|收入|入账|转入|存入|收款|工资|代发|汇入|到账|退款|退货|冲正|还款)[为是：:\s]*[+-]?([0-9,]+\.[0-9]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val merchantPatterns = listOf(
        Regex("商户[：:\\s]*([^，。；,\\n()（）]{2,24})"),
        Regex("在([^，。；,\\n\\s]{2,24}?)(?:发生)?(?:POS|刷卡)?(?:消费|支出|支付(?!宝)|退款|退货)"),
        Regex("(?:快捷支付|网银支付|网上支付|代扣)[(（]([^)）]{2,20})[)）]"),
        Regex("代扣([\\p{IsHan}A-Za-z0-9]{2,12})(?:支出|扣款|人民币|[0-9])"),
    )
    private val knownMerchants = listOf(
        "微信支付", "支付宝", "财付通", "云闪付", "美团", "京东", "拼多多", "抖音",
        "星巴克", "滴滴", "铁路12306", "代发工资", "工资", "薪资", "报销", "利息", "结息",
    )

    data class SmsPreviewResult(
        val bank: String,
        val cardTail: String?,
        val directionLabel: String,
        val cents: Long,
        val merchant: String?,
        val payment: ParsedPayment,
    )

    fun parse(sender: String?, rawBody: String, receivedAt: Long): ParsedPayment? =
        inspect(sender, rawBody, receivedAt)?.payment

    fun inspect(sender: String?, rawBody: String, receivedAt: Long): SmsPreviewResult? {
        val body = rawBody.trim()
        if (body.isEmpty() || body.length > MAX_SMS_LENGTH) return null
        if (otpReject.containsMatchIn(body) || noiseReject.containsMatchIn(body)) return null

        val bank = resolveBank(sender, body)
        val tail = extractCardTail(body)
        // Must have a recognized bank or an explicit card tail + bank keyword to reject normal chat SMS.
        if (bank == null) return null

        val withoutBalance = balanceClause.replace(body, " ")
        if (foreignCurrency.containsMatchIn(withoutBalance)) return null

        val (state, stage, directionLabel) = classify(withoutBalance) ?: return null

        val amountSearchText = dateTimeClause.replace(withoutBalance, " ")
        val cents = extractSingleCents(amountSearchText) ?: return null

        val fundingHint = tail?.let { "$bank 尾号 $it" }
        val merchant = extractMerchant(withoutBalance)
        val normalizedSender = sender.orEmpty().trim().filter { it.isDigit() || it == '+' }
        val contentHash = fileHash(("SMS|$normalizedSender|$receivedAt|$body").toByteArray())
        val keySeed = encodeReceipt(
            listOf(normalizedSender, bank, tail ?: "", receivedAt.toString(), cents.toString(), stage.name, contentHash)
        )
        val businessKey = "${PaymentSource.BANK_SMS.name}:id:${fileHash(keySeed.toByteArray())}"
        val content = NoticeContent(contentHash, explicitCny = true, previousAmount = null) { emptyList() }
        val parsed = ParsedPayment(
            state = state,
            cents = cents,
            merchant = merchant,
            fundingHint = fundingHint,
            businessKey = businessKey,
            numberTail = tail,
            channel = bank,
            amountIssue = null,
            hasState = true,
            stage = stage,
            content = content,
        )
        return SmsPreviewResult(bank, tail, directionLabel, cents, merchant, parsed)
    }

    internal fun parseToDelivery(sender: String?, rawBody: String, receivedAt: Long): NoticeDelivery? {
        val preview = inspect(sender, rawBody, receivedAt) ?: return null
        val parsed = preview.payment
        val normalizedSender = sender.orEmpty().trim().ifEmpty { "unknown" }
        val slot = fileHash(("sms:$normalizedSender:$receivedAt:${parsed.content!!.hash}").toByteArray())
        return NoticeDelivery(
            source = PaymentSource.BANK_SMS,
            packageName = "sms.bank.local",
            slot = slot,
            posted = receivedAt,
            eventTime = receivedAt,
            payment = parsed,
            verifiedSmsSender = senderBanks[normalizedSender.removePrefix("+86")] == preview.bank,
        )
    }

    private fun resolveBank(sender: String?, body: String): String? {
        // 1. Check bracket signatures like 【招商银行】 or [建设银行]
        for (match in bracketSig.findAll(body)) {
            val sig = match.groupValues[1].trim()
            matchBankAlias(sig)?.let { return it }
            genericBank.find(sig)?.let { return it.groupValues[1] }
        }
        // 2. Check sender official bank hotline (exact or suffix match for 1069xxxx95555)
        val digits = sender.orEmpty().filter(Char::isDigit)
        if (digits.isNotEmpty()) {
            senderBanks[digits]?.let { return it }
            senderBanks.entries.firstOrNull { digits.endsWith(it.key) }?.let { return it.value }
        }
        // 3. Check explicit bank name inside body (only if a card tail is also present to avoid casual mentions)
        if (extractCardTail(body) != null) {
            matchBankAlias(body)?.let { return it }
            genericBank.find(body)?.let { return it.groupValues[1] }
        }
        return null
    }

    private fun matchBankAlias(text: String): String? =
        bankAliases.firstOrNull { (alias, _) -> alias in text }?.second

    private fun extractCardTail(body: String): String? {
        for (pattern in cardTailPatterns) {
            val hit = pattern.find(body)
            if (hit != null) return hit.groupValues[1].takeLast(4)
        }
        return null
    }

    private fun classify(text: String): Triple<PaymentState, NoticeStage, String>? {
        if (refundWords.containsMatchIn(text)) {
            return Triple(PaymentState.REFUNDED, NoticeStage.REFUND, "退款")
        }
        if (repayWords.containsMatchIn(text)) {
            return Triple(PaymentState.REPAID, NoticeStage.REPAYMENT, "还款")
        }
        if (ownTransfer.containsMatchIn(text)) {
            return Triple(PaymentState.UNKNOWN, NoticeStage.UNSPECIFIED, "本人转账待核对")
        }
        val hasIncome = incomeWords.containsMatchIn(text)
        val hasExpense = expenseWords.containsMatchIn(text)
        return when {
            hasIncome && !hasExpense -> Triple(PaymentState.RECEIVED, NoticeStage.INCOME, "收入")
            hasExpense && !hasIncome -> Triple(PaymentState.PAID, NoticeStage.PAYMENT, "支出")
            else -> null
        }
    }

    private fun extractSingleCents(text: String): Long? {
        val amounts = linkedSetOf<Long>()
        for (m in explicitAmount.findAll(text)) {
            val value = m.groupValues[1].ifEmpty { m.groupValues[2] }
            amounts.add(parsePositiveCents(value) ?: return null)
        }
        if (amounts.isEmpty()) {
            for (m in verbDecimalAmount.findAll(text)) {
                amounts.add(parsePositiveCents(m.groupValues[1]) ?: return null)
            }
        }
        return amounts.singleOrNull()
    }

    private fun parsePositiveCents(value: String): Long? {
        if (',' in value && !groupedAmount.matches(value)) return null
        return Money.preview(value.replace(",", ""))?.takeIf { it in 1..MAX_CENTS }
    }

    private fun extractMerchant(text: String): String? {
        for (pattern in merchantPatterns) {
            val candidate = pattern.find(text)?.groupValues?.getOrNull(1)?.trim()
                ?.trimEnd('(', '（', ')', '）', ':', '：')
            if (!candidate.isNullOrBlank() && candidate.length in 2..36 && candidate.none(Char::isISOControl)) {
                return candidate
            }
        }
        return knownMerchants.firstOrNull { it in text }
    }
}
