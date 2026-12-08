package local.youyu.xiaozhang.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.YearMonth
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.demo.*

@Composable fun Bills(book: DemoBook, ledger: String, detail: (Entry) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableIntStateOf(0) }
    val options = listOf("全部") + EntryType.entries.map { it.title }
    val visible = book.entries.filter { it.book == ledger && (type == 0 || it.type.title == options[type]) &&
        (it.merchant.contains(query) || it.category.contains(query) || it.account.contains(query)) }
    Page {
        Heading("${book.today.monthValue} 月   ·   虚构数据", "账单", ledger)
        OutlinedTextField(query, {query=it}, Modifier.fillMaxWidth(), singleLine=true,
            leadingIcon={Glyph(R.drawable.ic_search)}, label={Text("搜商家、账户或分类")})
        Segments(options,type) { type=it }
        if (visible.isEmpty()) EmptyState("没有匹配的账单","可以更换关键词或类型。")
        visible.groupBy { it.date }.toSortedMap(reverseOrder()).forEach { (date, rows) ->
            Label("${date.monthValue} 月 ${date.dayOfMonth} 日")
            Panel {
                rows.forEach { e ->
                    Column(Modifier.fillMaxWidth().clickable { detail(e) }.padding(vertical=6.dp)) {
                        MoneyRow(e.merchant, e.cents)
                        Note("${e.type.title} · ${e.category} · ${e.account}")
                    }
                }
            }
        }
    }
}
@Composable fun Stats(book: DemoBook, ledger: String) {
    var scope by rememberSaveable { mutableIntStateOf(0) }
    val rows = book.entries.filter { scope == 1 || it.book == ledger }
    Page {
        Heading("${book.today.monthValue} 月   ·   虚构数据","统计")
        Segments(listOf("当前账本","全部账本"),scope) { scope=it }
        Panel(color=colors.secondaryContainer) {
            Note("本月净支出"); Title(yuan(rows.net()))
            MoneyRow("支出",rows.total(EntryType.Expense)); MoneyRow("退款",rows.total(EntryType.Refund)); MoneyRow("收入",rows.total(EntryType.Income))
        }
        Label("分类构成"); Categories(rows)
    }
}
@Composable fun Plans(book: DemoBook) = PlanPreview(book.today)