package local.youyu.xiaozhang.store

import java.time.LocalDate
import java.time.ZoneId
import local.youyu.xiaozhang.store.LedgerDb.Account
import local.youyu.xiaozhang.store.LedgerDb.BalanceCheck
import local.youyu.xiaozhang.store.LedgerDb.Impact

internal fun Account.balanceAt(
    check: BalanceCheck?,
    impacts: List<Impact>,
    through: Long = Long.MAX_VALUE
): Long? {
    var total = check?.actualCents ?: anchorCents ?: return null
    for (impact in impacts) {
        val followsBaseline = if (check == null) impact.occurredAt >= anchorAt else impact.occurredAt > check.effectiveAt
        if (followsBaseline && impact.occurredAt <= through) total = Math.addExact(total, impact.delta)
    }
    return total
}

fun Ledger.calibrateBalance(id: String, accountId: String, day: LocalDate, actualCents: Long): Unit = atomic {
    val account = requireNotNull(dao.account(accountId)) { "账户不存在" }
    require(account.anchorCents != null) { "请先填写账户初始余额或欠款" }
    require(actualCents in -MAX_CENTS..MAX_CENTS) { "校准金额超出范围" }
    val history = dao.balanceChecks()
    val replay = history.find { it.id == id }
    if (replay != null) {
        require(replay.accountId == accountId && replay.day == day.toString() && replay.actualCents == actualCents) {
            "此次校准已提交，请重新打开校准表单"
        }
        return@atomic
    }
    val recorded = now()
    val today = businessDay(recorded)
    require(day.year in 1900..9999 && day <= today) { "校准日期须在支持范围内且不能晚于今天" }
    val effective = if (day == today) recorded else
        day.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1
    require(effective >= account.anchorAt) { "校准日期不能早于初始余额" }

    val preceding = history.lastOrNull { it.accountId == accountId && it.effectiveAt <= effective }
    require(preceding == null || preceding.effectiveAt != effective || preceding.recordedAt < recorded) {
        "同一时刻已有校准，请重新核对"
    }
    val impacts = dao.impacts().filter { it.accountId == accountId }
    val before = requireNotNull(account.balanceAt(preceding, impacts, effective))
    dao.insertBalanceCheck(BalanceCheck().also {
        it.id = id
        it.accountId = accountId
        it.day = day.toString()
        it.effectiveAt = effective
        it.recordedAt = recorded
        it.beforeCents = before
        it.actualCents = actualCents
    })
}
