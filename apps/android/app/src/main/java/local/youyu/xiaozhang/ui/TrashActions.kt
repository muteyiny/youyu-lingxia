package local.youyu.xiaozhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import local.youyu.xiaozhang.store.*

@Composable internal fun binClock(deletions: List<Long>, clock: () -> Long): Long {
    var tick by remember { mutableIntStateOf(0) }
    val now = key(tick) { clock() }
    val first = deletions.filter { it >= now - RECYCLE_MS }.minOrNull()
    LaunchedEffect(first, now) {
        if (first != null && first < Long.MAX_VALUE - RECYCLE_MS) {
            delay((first + RECYCLE_MS + 1 - now).coerceAtLeast(1))
            tick++
        }
    }
    return now
}

internal fun retentionLabel(deletedAt: Long, now: Long): String {
    val millis = RECYCLE_MS - (now - deletedAt).coerceIn(0L, RECYCLE_MS)
    val day = 86_400_000L
    val days = (millis.coerceIn(0L, RECYCLE_MS) + day - 1) / day
    return if (days == 0L) "恢复期限即将结束" else "剩余 ${days} 天可恢复"
}

@Composable internal fun DeleteConfirmation(label: String, explanation: String, enabled: Boolean, confirm: () -> Unit) {
    // Keep the exact operation shown on the first tap if the list changes with the dialog open.
    var pending by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    PaperButton(label, { pending = explanation to confirm }, Modifier.fillMaxWidth(), tone = ButtonTone.Danger, small = true, enabled = enabled)
    pending?.let { (message, action) ->
        PaperDialog(
            "确认彻底删除",
            "$message 旧备份可能仍保留副本。",
            "确认删除",
            { pending = null; action() },
            { pending = null },
            dismiss = "取消",
            confirmEnabled = enabled,
            confirmTone = ButtonTone.Danger,
        )
    }
}

@Composable internal fun BillTrash(model: LedgerModel, data: LedgerView, details: (String) -> Unit) {
    val toasts = LocalToasts.current
    val rows = data.entries.filter { it.deletedAt != null && it.ticketId !in data.purgedTickets }
    val now = binClock(rows.map { requireNotNull(it.deletedAt) }, model.store.now)
    val (live, expired) = rows.partition { requireNotNull(it.deletedAt) >= now - RECYCLE_MS }

    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("账单回收站", color = paperColors.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        Text("${live.size} 条", color = if (live.isNotEmpty()) fusionColors.expense else paperColors.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }

    if (live.isEmpty()) {
        FusionCard { Text("没有最近删除的账单", color = paperColors.ink3, fontSize = 13.sp) }
    } else {
        if (live.size > 1) {
            PaperButton(
                "一键恢复全部 ${live.size} 条账单",
                {
                    val targets = live.toList()
                    model.run({
                        model.store.atomic {
                            targets.forEach { t -> model.store.recycle(t.ticketId, t.version, true) }
                        }
                    }) { toasts.show("已恢复全部 ${targets.size} 条账单") }
                },
                Modifier.fillMaxWidth(),
                tone = ButtonTone.Primary,
                enabled = !model.busy,
            )
        }
        live.forEach { row ->
            key(row.ticketId) {
                FusionCard(strong = true, padding = PaddingValues(13.dp)) {
                    BillCard(data, row) { details(row.ticketId) }
                    HorizontalDivider(color = paperColors.line)
                    Text(retentionLabel(requireNotNull(row.deletedAt), now), color = paperColors.ink3, fontSize = 11.5.sp)
                    val selected = DeletedBill(row)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PaperButton(
                            "恢复账单",
                            { model.run({ model.store.recycle(row.ticketId, row.version, true) }) { toasts.show("已恢复账单") } },
                            Modifier.weight(1f),
                            tone = ButtonTone.Primary,
                            small = true,
                            enabled = !model.busy,
                        )
                        Box(Modifier.weight(1f)) {
                            DeleteConfirmation(
                                "彻底删除",
                                "删除“${data.billName(row)}”后无法恢复。存在退款、分期或来源关联时保留核算与去重记录，移除商家、备注及附件。",
                                !model.busy,
                            ) {
                                model.run({ model.store.purgeBills(listOf(selected), false) })
                            }
                        }
                    }
                }
            }
        }
    }

    if (expired.isNotEmpty()) {
        val selected = expired.map(::DeletedBill)
        DeleteConfirmation(
            "清理过期账单（${selected.size}）",
            "清理这 ${selected.size} 笔超过 30 天的账单。存在关联时保留核算与去重记录，移除商家、备注及附件。",
            !model.busy,
        ) {
            model.run({ model.store.purgeBills(selected, true) })
        }
    }
}
