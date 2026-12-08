package local.youyu.xiaozhang.store

import java.util.Locale

internal object NoticeAmounts {
    const val currencyToken = """(?:人民币|美元|美金|日元|日圆|港元|港币|欧元|英镑|澳元|加元|新台币|韩元|US\$|HK\$|[A-Za-z]{3}|[¥￥$€£]|元)"""
    private val value = Regex("""($currencyToken)?\s*([+\-]?[0-9]+(?:\.[0-9]+)?)\s*($currencyToken)?""", RegexOption.IGNORE_CASE)
    private val separators = Regex("""[/、,，;；\s()（）]+""")
    private val denomination = Regex("""(?:人民币元|$currencyToken)""", RegexOption.IGNORE_CASE)

    fun isCurrencyList(text: String): Boolean {
        val words = text.split(separators).filter(String::isNotEmpty)
        return words.isNotEmpty() && words.all(denomination::matches)
    }

    private fun currency(token: String): String = when (val key = token.uppercase(Locale.ROOT)) {
        "人民币","人民币元","元","¥","￥","RMB","CNY" -> "CNY"
        "美元","美金","US$","$","USD" -> "USD"
        "日元","日圆" -> "JPY"
        "港币","港元","HK$" -> "HKD"
        "欧元","€" -> "EUR"
        "英镑","£" -> "GBP"
        "澳元" -> "AUD"
        "加元" -> "CAD"
        "新台币" -> "TWD"
        "韩元" -> "KRW"
        else -> key
    }

    data class Result(val cents: Long?, val issue: AmountIssue?, val explicitCny: Boolean)

    fun read(amounts: List<String>, denominations: List<String>, rejectBlankDenomination: Boolean = true): Result {
        val currencies = denominations.flatMap { it.trim().split(separators) }
            .filter(String::isNotEmpty).map(::currency).toMutableSet()
        val candidates = amounts.map { input ->
            val match = value.matchEntire(input.trim()) ?: return@map null
            listOf(1, 3).mapNotNull { match.groups[it]?.value }.forEach { currencies.add(currency(it)) }
            Money.preview(match.groupValues[2])?.takeIf { it in 1..MAX_CENTS }
        }.distinct()
        val issue = when {
            currencies.size > 1 -> AmountIssue.CURRENCY_CONFLICT
            currencies.any { it != "CNY" } -> AmountIssue.NON_CNY
            rejectBlankDenomination && denominations.isNotEmpty() && currencies.isEmpty() -> AmountIssue.NON_CNY
            null in candidates -> AmountIssue.INVALID
            candidates.size > 1 -> AmountIssue.DIFFERENT
            else -> null
        }
        return Result(if (issue == null) candidates.singleOrNull() else null, issue, currencies == setOf("CNY") && issue == null)
    }
}
