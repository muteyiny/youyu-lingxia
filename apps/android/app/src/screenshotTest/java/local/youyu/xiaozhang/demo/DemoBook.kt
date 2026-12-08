package local.youyu.xiaozhang.demo

import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

fun yuan(cents: Long): String = "¥" + NumberFormat.getNumberInstance(Locale.US).apply {
    minimumFractionDigits = 2
    maximumFractionDigits = 2
}.format(BigDecimal.valueOf(cents, 2))

fun parseAmount(text: String): Long? {
    if (!Regex("""\d{1,9}(\.\d{1,2})?""").matches(text)) return null
    return text.toBigDecimal().movePointRight(2).longValueExact().takeIf { it > 0 }
}

data class Account(val name: String, val kind: String, val tail: String?, val cents: Long?)
data class Credit(val name: String, val kind: String, val owed: Long, val limit: Long)
enum class EntryType(val title: String) { Expense("支出"), Income("收入"), Refund("退款") }
data class Entry(val merchant: String, val category: String, val account: String, val cents: Long,
                 val type: EntryType, val date: LocalDate, val book: String = "日常账本")

class DemoBook(val today: LocalDate) {
    val accounts = listOf(
        Account("微信零钱", "零钱", null, 268050),
        Account("青禾银行储蓄卡", "储蓄卡", "1234", 1820000),
        Account("远山银行生活卡", "储蓄卡", "5678", null)
    )
    val credits = listOf(Credit("京东白条", "先付后还", 128000, 300000),
        Credit("月付账户", "消费信用", 32000, 200000))
    val assets = accounts.mapNotNull { it.cents }.sum()
    val debt = credits.sumOf { it.owed }
    val budget = 300000L
    private fun dayBack(days: Long) = maxOf(today.withDayOfMonth(1), today.minusDays(days))
    val entries = listOf(
        Entry("巷口面馆", "餐饮", "微信零钱", 2800, EntryType.Expense, today),
        Entry("城市书房", "文化", "青禾银行", 6800, EntryType.Expense, dayBack(1)),
        Entry("春野集市", "日用", "账户待确认", 10900, EntryType.Expense, dayBack(2)),
        Entry("春野集市", "日用", "青禾银行", 3000, EntryType.Refund, dayBack(2)),
        Entry("本月工资", "工资", "青禾银行", 680000, EntryType.Income, dayBack(4)),
        Entry("山间小宿", "住宿", "月付账户", 32000, EntryType.Expense, dayBack(3), "旅行账本")
    )
    val daily = entries.filter { it.book == "日常账本" }
    val plans = listOf(today.minusDays(2) to "整理上周的小票", today to "核对本月订阅", today.plusDays(1) to "准备出行清单")
}
fun List<Entry>.total(type: EntryType) = filter { it.type == type }.sumOf { it.cents }
fun List<Entry>.net() = total(EntryType.Expense) - total(EntryType.Refund)
