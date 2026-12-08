package local.youyu.xiaozhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import local.youyu.xiaozhang.store.*

@Composable internal fun DeleteAccountButton(model: LedgerModel, id: String, close: () -> Unit) {
    var preview by remember(id) { mutableStateOf<AccountDeletion?>(null) }
    var choosing by remember(id) { mutableStateOf(false) }
    val prefs = LocalUiPreferences.current
    PaperButton("删除账户", {
        model.launchWork({ model.store.previewAccountDeletion(id) }) {
            choosing = false
            preview = it
        }
    }, Modifier.fillMaxWidth(), tone = ButtonTone.Danger, enabled = !model.busy)

    val shown = preview ?: return
    val count = shown.bills.size
    if (!choosing) {
        PaperDialog("删除账户", "确定删除「${shown.caption}」？共涉及 ${count} 笔账单。",
            "继续", { choosing = true }, { preview = null }, dismiss = "取消")
        return
    }
    fun confirm(keep: Boolean) {
        preview = null
        model.run({ model.store.deleteAccount(shown, keep) }) {
            prefs?.saveAccountCardColor(id, null)
            prefs?.saveAccountCardMaterial(id, null)
            close()
        }
    }
    val blockers = shown.bills.count { it.blocksKeeping }
    AlertDialog(
        onDismissRequest = { preview = null },
        shape = RoundedCornerShape(26.dp),
        containerColor = paperColors.paper,
        title = { Text(if (count == 0) "确认删除账户" else "如何处理关联账单？", style = PaperType.sheetTitle) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Text(shown.caption, style = PaperType.body)
                    if (count == 0) Note("此账户没有关联账单。")
                    else if (blockers == 0) Note("保留时，本账户的普通收支会显示为「账户待确认」，可在账单中重新选择。")
                    else Note("有 ${blockers} 笔账单仍需要原账户。要保留账单，请先处理下方标记的记录。")
                    if (shown.checks > 0) Note("此账户的 ${shown.checks} 条余额校准记录将一并移除。")
                    if (count > 0) Note("永久删除将移除下列全部账单，含最近删除中的记录，无法恢复。")
                }
                items(shown.otherBalances.values.toList()) { account ->
                    fun amount(value: Long?) = when {
                        value == null -> "待完善"
                        !account.credit -> Money.display(value)
                        value < 0 -> "溢缴 " + Money.magnitude(value)
                        else -> "欠款 " + Money.display(value)
                    }
                    val before = amount(account.before)
                    val after = amount(account.after)
                    Note("同时删除后 · ${account.caption}　$before → $after")
                }
                items(shown.bills, key = { it.id }) { bill ->
                    Text(buildString {
                        append("${bill.day} · ${bill.title} · ${bill.type.title} ${Money.display(bill.cents)}")
                        if (bill.terms > 0) append(" · 分期 ${bill.terms} 期")
                        if (bill.fee > 0) append(" · 费用 ${Money.display(bill.fee)}")
                        if (!bill.direct) append(" · 连带账单")
                        if (bill.inTrash) append(" · 最近删除")
                        if (bill.blocksKeeping) append(" · 需先处理")
                    }, style = PaperType.body)
                }
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (count > 0) PaperButton("保留账单并删除账户", { confirm(true) }, Modifier.fillMaxWidth(), enabled = blockers == 0 && !model.busy)
                PaperButton(if (count == 0) "确认删除" else "同时永久删除 $count 笔账单", { confirm(false) },
                    Modifier.fillMaxWidth(), tone = ButtonTone.Danger, enabled = !model.busy)
                PaperButton("取消", { preview = null }, Modifier.fillMaxWidth(), tone = ButtonTone.Ghost)
            }
        },
    )
}
