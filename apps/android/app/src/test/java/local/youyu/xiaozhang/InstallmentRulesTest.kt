package local.youyu.xiaozhang

import local.youyu.xiaozhang.store.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class InstallmentRulesTest {
    @Test fun shortMonthTailAndInstitutionCycle() {
        val r=defaultBilling("credit").apply {statementNumber=31}
        val feb=YearMonth.of(2027,2)
        val rows=scheduleTerms(10000,3,101,feb,r)
        assertEquals(listOf(3333L,3333L,3334L),rows.map {it.principal})
        assertEquals(listOf(33L,33L,35L),rows.map {it.fee})
        assertEquals("2027-02-28",rows[0].statementDate);assertEquals("2027-03-10",rows[0].dueDate)
        assertEquals("2027-03-31",rows[1].statementDate)
        r.statementNumber=20;r.monthOffset=0;r.dueNumber=28
        assertEquals(feb,r.firstCycle(feb.atDay(20)));assertEquals(feb.plusMonths(1),r.firstCycle(feb.atDay(21)))
        assertEquals("2027-02-28",scheduleTerms(120000,12,0,feb,r).first().dueDate)
        assertEquals(120000L,scheduleTerms(120000,12,0,feb,r).sumOf {it.principal})
    }
}
