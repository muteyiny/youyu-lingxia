package local.youyu.xiaozhang.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.demo.*

@Composable fun Home(book: DemoBook, expanded: Boolean, expand: (Boolean) -> Unit,
                     openAccount: (String) -> Unit, repay: () -> Unit,
                     ledger: String, pickLedger: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    val entries = book.entries.filter { it.book == ledger }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start=20.dp,end=20.dp,top=12.dp,bottom=5.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Heading("${book.today.year} 年 ${book.today.monthValue} 月 ${book.today.dayOfMonth} 日   ·   虚构数据",
                "你好，有余", ledger + " · 本月概览")
            Segments(listOf("资产", "预算", "分类"), pager.currentPage) { scope.launch { pager.animateScrollToPage(it) } }
        }
        HorizontalPager(pager, modifier=Modifier.weight(1f)) { page ->
          Page {
            when (page) {
                0 -> {
                    AssetStack(book, expanded, expand, openAccount)
                    CreditPanel(book, openAccount, repay)
                    OutlinedButton(onClick=pickLedger) { ChevronText(ledger) }
                    Label("本月快照")
                    Panel { MoneyRow("净支出", entries.net()); MoneyRow("其中退款", entries.total(EntryType.Refund)); MoneyRow("收入", entries.total(EntryType.Income)) }
                }
                1 -> {
                    Label("$ledger · 本期预算")
                    if (ledger == "日常账本") {
                        val spent = entries.net()
                        val todaySpent = entries.filter { it.date == book.today }.net()
                        val days = book.today.lengthOfMonth() - book.today.dayOfMonth + 1
                        val allowance = (book.budget - spent + todaySpent + days / 2) / days - todaySpent
                        Panel(color=colors.secondaryContainer) {
                            Note("本月剩余"); Title(yuan(book.budget - spent))
                            LinearProgressIndicator(progress={ (spent.toFloat() / book.budget).coerceIn(0f,1f) },
                                modifier=Modifier.fillMaxWidth(), color=colors.secondary)
                            MoneyRow("总预算", book.budget); MoneyRow("今日还可花", allowance)
                        }
                    } else EmptyState("这次旅行还未设置预算","旅行账本按整次行程统计。")
                    OutlinedButton(onClick=pickLedger) { Text("切换账本") }
                }
                2 -> { Label("$ledger · 分类净支出"); Categories(entries); OutlinedButton(onClick=pickLedger) { Text("切换账本") } }
            }
          }
        }
    }
}
@Composable fun MoneyRow(label: String, cents: Long) {
    FlowRow(Modifier.fillMaxWidth().padding(vertical=3.dp), horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Note(label); Text(yuan(cents), fontFamily=PaperSerif)
    }
}
@Composable fun Categories(entries: List<Entry>) {
    Panel {
        entries.filter { it.type != EntryType.Income }.groupBy { it.category }.entries.sortedByDescending { it.value.net() }
            .forEach { (name, group) ->
                MoneyRow(name, group.net())
                HorizontalDivider(color=colors.outlineVariant)
            }
    }
}
@Composable fun AssetStack(book: DemoBook, expanded: Boolean, expand: (Boolean) -> Unit, detail: (String) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
        Note("净资金", colors.primary)
        Spacer(Modifier.weight(1f))
        TextButton(onClick={ expand(!expanded) }) { Text(if (expanded) "收起账户  ↑" else "展开 ${book.accounts.size} 个账户  ↓") }
    }
    Box(Modifier.fillMaxWidth()) {
        if (!expanded) {
            for (index in book.accounts.size downTo 1) {
                Spacer(Modifier.matchParentSize().padding(horizontal=(index*4).dp).offset(y=(index*5).dp)
                    .background(colors.surface, shape).border(1.dp, colors.outlineVariant, shape))
            }
        }
        Column(Modifier.fillMaxWidth().clip(shape).background(Brush.verticalGradient(listOf(colors.primaryContainer, colors.surface)))
            .border(1.dp, colors.outlineVariant, shape).clickable { expand(!expanded) }.padding(16.dp),
            verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Note("净资产   ·   已知部分", colors.primary)
            Text(yuan(book.assets-book.debt), fontFamily=PaperSerif, fontSize=31.sp, lineHeight=38.sp)
            FlowRow(horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                Note("已知资产 ${yuan(book.assets)}"); Note("信用 − ${yuan(book.debt)}", colors.error)
            }
        }
    }
    if (expanded) {
        book.accounts.forEach { account ->
            Panel(Modifier.clip(shape).clickable { detail(account.name) }) {
                BoxWithConstraints {
                    val compact = maxWidth < 300.dp || LocalDensity.current.fontScale > 1.15f
                    val amount = account.cents?.let(::yuan) ?: "余额待完善"
                    Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                        Glyph(if (account.tail == null) R.drawable.ic_wallet else R.drawable.ic_bank_card)
                        Column(Modifier.weight(1f)) {
                            Text(account.name)
                            Note(account.tail?.let { "尾号 $it" } ?: account.kind)
                            if (compact) Text(amount, fontFamily=PaperSerif)
                        }
                        if (!compact) Text(amount, fontFamily=PaperSerif)
                    }
                }
            }
        }
    } else Spacer(Modifier.height(2.dp))
    Note("资金账户跨账本共用。汇总已排除余额待完善的账户。")
}
@Composable private fun CreditPanel(book: DemoBook, detail: (String) -> Unit, repay: () -> Unit) {
    Panel(color=androidx.compose.ui.graphics.lerp(colors.surface, colors.errorContainer, 0.35f)) {
        Note("信用账户", colors.error)
        Text("待还合计  ${yuan(book.debt)}", fontFamily=PaperSerif, fontSize=20.sp)
        book.credits.forEach { c ->
            Column(Modifier.fillMaxWidth().clickable { detail(c.name) }.padding(vertical=7.dp)) {
                MoneyRow(c.name, c.owed)
                Note(c.kind + " · 待还")
                LinearProgressIndicator(progress={c.owed.toFloat()/c.limit}, modifier=Modifier.fillMaxWidth().padding(top=5.dp), color=colors.error)
            }
        }
        OutlinedButton(onClick=repay, modifier=Modifier.fillMaxWidth()) { Text("记一笔还款") }
    }
}
