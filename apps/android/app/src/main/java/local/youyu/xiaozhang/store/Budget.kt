package local.youyu.xiaozhang.store

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import local.youyu.xiaozhang.store.LedgerDb.*

const val TRAVEL = "travel"

enum class BudgetCycle(val title: String) { MONTH("自然月"), DATES("指定起止日") }

data class BudgetPeriod(
    val id: String, val bookId: String, val cycle: BudgetCycle, val start: LocalDate, val end: LocalDate,
    val total: Long, val limits: Map<String, Long>
)

fun BudgetPeriod.usedPercent(net: Long): Int = (net.coerceIn(0L, total) * 100 / total).toInt()

fun budgetDay(text: String): LocalDate {
    val day = try { LocalDate.parse(text) } catch (e: DateTimeParseException) {
        throw IllegalArgumentException("请按 YYYY-MM-DD 填写日期")
    }
    require(day.year in 1900..9999) { "日期超出支持范围" }
    return day
}

internal fun StoreDao.budgetPeriods(): List<BudgetPeriod> {
    val byBudget = limits().groupBy { it.budgetId }
    return budgets().map { row ->
        BudgetPeriod(row.id, row.bookId, BudgetCycle.valueOf(row.cycle), budgetDay(row.startDay),
            budgetDay(row.endDay), row.totalCents, byBudget[row.id].orEmpty().associate { it.categoryId to it.cents })
    }
}

internal fun validateBudgetSet(periods: List<BudgetPeriod>, categories: List<Category>) {
    val byId = categories.associateBy { it.id }
    for ((book, list) in periods.groupBy { it.bookId }) {
        var previousEnd: LocalDate? = null
        for (p in list.sortedBy { it.start }) {
            require(p.start.year in 1900..9999 && p.end.year in 1900..9999 && p.end >= p.start) { "请核对预算起止日" }
            require(previousEnd == null || p.start > previousEnd) { "与这个账本已有的预算期间重叠" }
            previousEnd = p.end
            require(book != DAILY || p.cycle == BudgetCycle.MONTH) { "日常账本按自然月设置" }
            require(book != TRAVEL || p.cycle == BudgetCycle.DATES) { "旅行预算需要行程起止日" }
            if (p.cycle == BudgetCycle.MONTH) {
                require(p.start.dayOfMonth == 1 && p.end == p.start.withDayOfMonth(p.start.lengthOfMonth())) { "自然月需要覆盖整个月" }
            }
            require(p.total in 1..MAX_CENTS) { "总预算超出范围" }
            var allocated = 0L
            for ((id, cents) in p.limits) {
                val category = byId[id]
                require(category != null && category.bookId == book && category.direction == Direction.EXPENSE.name) { "限额只能绑定本账本的支出分类" }
                require(cents in 1..p.total - allocated) { "分类限额合计不能超过总预算，未设限额可留空" }
                allocated += cents
            }
        }
    }
}

fun Ledger.saveBudget(period: BudgetPeriod, previous: BudgetPeriod?) = atomic {
    val periods = dao.budgetPeriods()
    require(periods.find { it.id == period.id } == previous &&
        (previous == null || previous.bookId == period.bookId && previous.id == period.id)) { "预算已变更，请重新打开" }
    val categories = dao.categories()
    require(categories.none { it.archived && it.id in period.limits && it.id !in previous?.limits.orEmpty() }) {
        "不能给已移除的分类新增限额"
    }
    validateBudgetSet(periods.filter { it.bookId == period.bookId && it.id != period.id } + period, categories)
    val row = BudgetRow().apply {
        id = period.id; bookId = period.bookId; cycle = period.cycle.name
        startDay = period.start.toString(); endDay = period.end.toString(); totalCents = period.total
    }
    if (previous == null) dao.insertBudget(row) else {
        dao.updateBudget(row)
        dao.clearLimits(row.id)
    }
    for ((category, amount) in period.limits) {
        dao.insertLimit(LimitRow().apply { budgetId = row.id; categoryId = category; cents = amount })
    }
}

// The current natural month starts unset. A dated trip remains visible before departure and after return.
fun currentBudget(periods: List<BudgetPeriod>, today: LocalDate): BudgetPeriod? {
    periods.firstOrNull { today in it.start..it.end }?.let { return it }
    val previous = periods.filter { it.end < today }.maxByOrNull { it.end }
    val upcoming = periods.filter { it.start > today }.minByOrNull { it.start }
    return previous?.takeIf { it.cycle == BudgetCycle.DATES } ?: upcoming?.takeIf { it.cycle == BudgetCycle.DATES }
}

data class NetSpend(val day: LocalDate, val category: String, val cents: Long)
enum class BudgetStatus(val title: String) { UPCOMING("未开始"), ACTIVE("进行中"), ENDED("已结束"), OVER("已超支") }
data class BudgetAmounts(val net: Long, val remaining: Long, val daily: Long?, val daysLeft: Long,
    val status: BudgetStatus, val categoryNet: Map<String, Long>, val expense: Long, val refunds: Long)

fun BudgetPeriod.calculate(today: LocalDate, spending: Sequence<NetSpend>): BudgetAmounts {
    var expense = 0L
    var refunds = 0L
    var before = 0L
    var todayNet = 0L
    val categories = mutableMapOf<String, Long>()
    for (entry in spending) {
        if (entry.day !in start..end) continue
        if (entry.cents < 0) refunds = Math.subtractExact(refunds, entry.cents)
        else expense = Math.addExact(expense, entry.cents)
        categories[entry.category] = Math.addExact(categories.getOrDefault(entry.category, 0L), entry.cents)
        if (entry.day < today) before = Math.addExact(before, entry.cents)
        if (entry.day == today) todayNet = Math.addExact(todayNet, entry.cents)
    }
    val net = Math.subtractExact(expense, refunds)
    val remaining = Math.subtractExact(total, net)
    val days = if (today > end) 0L else ChronoUnit.DAYS.between(maxOf(today, start), end) + 1L
    val status = when {
        today < start -> BudgetStatus.UPCOMING
        today > end -> BudgetStatus.ENDED
        remaining < 0 -> BudgetStatus.OVER
        else -> BudgetStatus.ACTIVE
    }
    val daily = if (today in start..end) {
        val opening = BigDecimal.valueOf(Math.subtractExact(total, before))
        val reference = opening.divide(BigDecimal.valueOf(days), 0, RoundingMode.HALF_UP).longValueExact()
        Math.subtractExact(reference, todayNet)
    } else null
    return BudgetAmounts(net, remaining, daily, days, status, categories, expense, refunds)
}

fun LedgerView.budgetAmounts(period: BudgetPeriod, today: LocalDate): BudgetAmounts =
    period.calculate(today, entries.asSequence()
        .filter { it.bookId == period.bookId }
        .mapNotNull { it.netSpend() })
