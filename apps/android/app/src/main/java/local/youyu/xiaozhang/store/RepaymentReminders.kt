package local.youyu.xiaozhang.store

import java.time.*
import local.youyu.xiaozhang.store.LedgerDb.SentReminder

data class ReminderSlot(val account:String,val cycle:String,val lead:Int,val at:Instant) {
    val key get()=account+"|"+cycle+"|"+lead
    // One system wake-up serves every receipt key at this instant on this account.
    val token get()=account+"|"+at.toEpochMilli()
    fun receipt()=SentReminder().also {it.accountId=account;it.cycle=cycle;it.lead=lead}
}
fun LedgerView.reminderSlots(zone:ZoneId, delivered:List<SentReminder>):List<ReminderSlot> {
    val used=delivered.mapTo(hashSetOf()){it.accountId+"|"+it.cycle+"|"+it.lead}
    val groups=dues().filter {it.remaining>0}.groupBy {requireNotNull(it.purchase.accountId) to it.term.statementDate.take(7)}
    return groups.flatMap { (key,rows)->
        val rule=billing(key.first)
        if(!rule.reminders) emptyList() else {
            val due=LocalDate.parse(rows.minOf {it.term.dueDate})
            rule.leads().map {lead->ReminderSlot(key.first,key.second,lead,
                due.minusDays(lead.toLong()).atTime(LocalTime.parse(rule.localTime)).atZone(zone).toInstant())}
        }
    }.filter {it.key !in used}.sortedWith(compareBy({it.at},{it.key}))
}
