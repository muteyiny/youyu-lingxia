package local.youyu.xiaozhang.ui

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.UUID
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Account

@Composable internal fun BalanceCheckPanel(model: LedgerModel, data: LedgerView, account: Account) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    Action(if (editing) "取消校准" else "校准余额") { editing = !editing }
    if (editing) {
        val request = rememberSaveable { UUID.randomUUID().toString() }
        var day by rememberSaveable { mutableStateOf(businessDay(model.store.now()).toString()) }
        var amount by rememberSaveable { mutableStateOf("") }
        var negative by rememberSaveable { mutableStateOf(false) }
        Field("校准日期（YYYY-MM-DD）", day, { day = it })
        Segments(if (account.isCredit) listOf("欠款", "溢缴款") else listOf("余额", "负余额"),
            if (negative) 1 else 0) { negative = it == 1 }
        Field("核对金额（元）", amount, { amount = it }, KeyboardType.Decimal)
        Note("选择今天请填当前金额，过去日期请填当日结束时的金额。之后的账单会继续计入余额。")
        Save(model, "确认校准") {
            model.run({
                val date = try { LocalDate.parse(day.trim()) }
                    catch (e: DateTimeParseException) { throw IllegalArgumentException("日期格式应为 YYYY-MM-DD") }
                val cents = Money.parse(amount, true)
                model.store.calibrateBalance(request, account.id, date, if (negative) -cents else cents)
            }) { editing = false; showHistory = true }
        }
    }
    val rows = data.balanceChecks.filter { it.accountId == account.id }
    if (rows.isNotEmpty()) {
        Action(if (showHistory) "收起校准记录" else "查看校准记录（${rows.size}）") { showHistory = !showHistory }
        if (showHistory) {
            val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
            for (row in rows.asReversed()) {
                Label("校准日期 " + row.day)
                DetailRow("校准前", balanceCaption(account, row.beforeCents))
                DetailRow("核对后", balanceCaption(account, row.actualCents))
                Note("生效时刻 " + format.format(Instant.ofEpochMilli(row.effectiveAt)) + "（本机时区）")
                Note("记录于 " + format.format(Instant.ofEpochMilli(row.recordedAt)))
            }
        }
    }
}

private fun balanceCaption(account: Account, cents: Long): String {
    if (!account.isCredit) return Money.display(cents)
    return if (cents < 0) "溢缴款 " + Money.magnitude(cents) else "欠款 " + Money.display(cents)
}
