package local.youyu.xiaozhang

import local.youyu.xiaozhang.store.*
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BudgetRulesTest {
    private val day = LocalDate.parse("2026-11-16")
    private val month = BudgetPeriod("nov", DAILY, BudgetCycle.MONTH, day.withDayOfMonth(1),
        day.withDayOfMonth(30), 300000, emptyMap())
    @Test fun progressStaysWithinTheRingForOverspendingAndNetRefunds() {
        val cent = month.copy(total = 1)
        assertEquals(100, cent.usedPercent(30_000_000))
        assertEquals(100, cent.usedPercent(Long.MAX_VALUE))
        assertEquals(0, cent.usedPercent(Long.MIN_VALUE))
        assertEquals(0, cent.usedPercent(0))
        assertEquals(55, month.usedPercent(165000))
        assertEquals(100, month.copy(total = MAX_CENTS).usedPercent(MAX_CENTS))
    }

    @Test fun qa13NegativeNetRefundAndReferenceRounding() {
        val result = month.calculate(day, sequenceOf(
            NetSpend(day.minusDays(1), "food", 116280), NetSpend(day, "food", -3600)))
        assertEquals(15L,result.daysLeft)
        assertEquals(112680L,result.net)
        assertEquals(187320L,result.remaining)
        assertEquals(15848L,result.daily)
        val twoDays = month.copy(total=101, end=day.plusDays(1))
        assertEquals(51L,twoDays.calculate(day, emptySequence()).daily)
        assertEquals(-51L,twoDays.calculate(day, sequenceOf(NetSpend(day.minusDays(1),"food",202))).daily)
    }

    @Test fun qa14LastDayInclusiveAndNegativeRemaining() {
        val trip = month.copy(bookId=TRAVEL,cycle=BudgetCycle.DATES,start=LocalDate.parse("2026-11-20"),
            end=LocalDate.parse("2026-12-05"), total=10000)
        fun amounts(date: String) = trip.calculate(LocalDate.parse(date), sequenceOf(
            NetSpend(trip.start.minusDays(1),"food",777),NetSpend(trip.start,"food",1000),
            NetSpend(trip.end,"food",9200),NetSpend(trip.end.plusDays(1),"food",777)))
        val before=amounts("2026-11-19")
        assertEquals(BudgetStatus.UPCOMING,before.status); assertNull(before.daily)
        val last=amounts("2026-12-05")
        assertEquals(BudgetStatus.OVER,last.status); assertEquals(-200L,last.remaining)
        assertEquals(1L,last.daysLeft); assertEquals(-200L,last.daily)
        val after=amounts("2026-12-06")
        assertEquals(BudgetStatus.ENDED,after.status); assertNull(after.daily); assertEquals(0L,after.daysLeft)
        val next = trip.copy(id="winter",start=trip.end.plusDays(5),end=trip.end.plusDays(10))
        assertEquals(trip,currentBudget(listOf(trip,next),trip.end.plusDays(1)))
        assertEquals(next,currentBudget(listOf(trip,next),next.start))
        assertNull(currentBudget(listOf(month),month.end.plusDays(1)))
    }
}
