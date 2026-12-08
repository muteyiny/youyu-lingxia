package local.youyu.xiaozhang.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Revision

@Composable
internal fun HomeMonthReceipt(month: List<Revision>) {
    val totals = remember(month) { periodTotals(month) }
    RuleTitle("本月快照")
    Panel(color = paperColors.paper2) { MonthReceipt(totals) }
}

@Composable
private fun MonthReceipt(totals: PeriodTotals) {
    val p = paperColors
    val net = Money.display(totals.net)
    val spent = Money.display(Math.addExact(totals.net, totals.refunded))
    val refund = Money.display(totals.refunded)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val netWidth = measurer.measure(net, PaperType.netNum, softWrap = false).size.width
        val netTitleWidth = measurer.measure("本月净支出", PaperType.note, softWrap = false).size.width
        val detailLabelWidth = measurer.measure("退款", PaperType.note, softWrap = false).size.width
        val detailAmountWidth = maxOf(
            measurer.measure(spent, PaperType.amount, softWrap = false).size.width,
            measurer.measure("− $refund", PaperType.amount, softWrap = false).size.width
        )
        val detailWidth = detailLabelWidth + detailAmountWidth + with(density) { 12.dp.roundToPx() }
        val split = maxWidth >= 300.dp && density.fontScale < 1.3f &&
            maxOf(netWidth, netTitleWidth) + with(density) { 16.dp.roundToPx() } + detailWidth <= constraints.maxWidth
        val netStyle = if (netWidth <= constraints.maxWidth) PaperType.netNum else PaperType.statNum
        val netBlock: @Composable () -> Unit = {
            Column(Modifier.fillMaxWidth()) {
                Text("本月净支出", style = PaperType.note, color = p.ink2)
                Text(net, Modifier.fillMaxWidth(), style = netStyle, color = p.ink)
            }
        }
        val breakdown: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                ReceiptLine("支出", spent, p.ink)
                ReceiptLine("退款", refund, p.sageDeep, subtract = true)
            }
        }
        if (split) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) { netBlock() }
                Box(Modifier.width(with(density) { detailWidth.toDp() })) { breakdown() }
            }
        } else {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                netBlock()
                breakdown()
            }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 5.dp), color = p.lineStrong)
    ReceiptLine("收入", Money.display(totals.income), p.sageDeep, alignEnd = false)
}

@Composable
private fun ReceiptLine(label: String, amount: String, color: Color, subtract: Boolean = false, alignEnd: Boolean = true) {
    val value = if (subtract) "− $amount" else amount
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val gap = if (alignEnd) 8.dp else 12.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val labelWidth = measurer.measure(label, PaperType.note, softWrap = false).size.width
        val amountWidth = measurer.measure(value, PaperType.amount, softWrap = false).size.width
        if (labelWidth + with(density) { gap.roundToPx() } + amountWidth <= constraints.maxWidth) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Text(label, style = PaperType.note, color = paperColors.ink2)
                Text(value, Modifier.weight(1f), style = PaperType.amount, color = color,
                    textAlign = if (alignEnd) TextAlign.End else TextAlign.Start)
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = PaperType.note, color = paperColors.ink2)
                Text(value, Modifier.fillMaxWidth(), style = PaperType.amount, color = color)
            }
        }
    }
}
