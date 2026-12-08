package local.youyu.xiaozhang.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.math.roundToLong
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Book

private fun BudgetPeriod.caption() = if (cycle == BudgetCycle.MONTH) YearMonth.from(start).toString() else "$start 至 $end"

@Composable internal fun BudgetPane(data: LedgerView, book: Book, today: LocalDate,
    viewed: String?, view: (String?) -> Unit, edit: (String?) -> Unit, pickBook: () -> Unit) {
    val p = paperColors
    val f = fusionColors
    val periods = data.budgets.filter { it.bookId == book.id }
    val current = currentBudget(periods, today)
    val period = periods.find { it.id == viewed } ?: current
    if (period == null) {
        FusionCard(Modifier.fusionStagger(0), strong = true) {
            PaperEmpty("尚未设置预算", "为「${book.name}」设置总预算后，可以查看本期剩余和今日可花。")
            PaperButton("设置总预算", { edit(null) }, Modifier.fillMaxWidth(), tone = ButtonTone.Primary)
        }
    } else {
        val amounts = remember(data, period, today) { data.budgetAmounts(period, today) }
        val caption = when {
            book.id == TRAVEL -> "旅行整段预算"
            period.cycle == BudgetCycle.MONTH -> "自然月预算"
            else -> "本期预算"
        }
        val used = (100.0 * amounts.net / period.total).roundToLong()
        val status = if (book.id == TRAVEL && amounts.status == BudgetStatus.ENDED) "行程已结束" else amounts.status.title

        FusionCard(Modifier.fusionStagger(0), strong = true) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                ChevronText("$caption · ${book.name}", Modifier.clickable(onClick = pickBook).padding(vertical = 2.dp), color = p.ink3, fontSize = 12.sp)
                Box(Modifier.clip(PaperShape.pill).background(if (amounts.remaining < 0) f.expense.copy(alpha = 0.14f) else f.accentSoft).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(status, color = if (amounts.remaining < 0) f.expense else f.accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                }
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(Money.display(amounts.net), style = PaperType.budgetNum, color = p.ink, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                Text("/ ${Money.display(period.total)}", color = p.ink3, fontSize = 13.sp, modifier = Modifier.alignByBaseline())
            }
            PaperBar((amounts.net.toDouble() / period.total).toFloat(), over = amounts.net > period.total, shimmer = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((label, value) in listOf("本期剩余" to Money.display(amounts.remaining), "已用" to "$used%", "剩余天数" to "${amounts.daysLeft} 天")) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(label, color = p.ink3, fontSize = 11.5.sp)
                        Text(value, style = PaperType.amount.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold), color = if (label == "本期剩余" && amounts.remaining < 0) f.expense else p.ink)
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().fusionStagger(1)
                .clip(PaperShape.large)
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(f.accentSoft, f.glassStrong)))
                .border(1.dp, f.accent.copy(alpha = 0.28f), PaperShape.large)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("今日还可花", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = f.accent)
                Text(
                    if (amounts.daily == null) status else "日初剩余 ÷ 剩余天数 − 今日净支出（不重复扣除）",
                    fontSize = 11.5.sp, lineHeight = 16.sp, color = p.ink3,
                )
            }
            Text(
                amounts.daily?.let(Money::display) ?: "—",
                style = PaperType.quotaNum.copy(fontWeight = FontWeight.Bold),
                color = if ((amounts.daily ?: 0L) < 0L) f.expense else f.accent,
            )
        }

        FusionCard(Modifier.fusionStagger(2)) {
            Text("退款与口径 · ${period.caption()}", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            AmountLine("支出", Money.display(amounts.expense))
            HorizontalDivider(color = p.line)
            AmountLine("退款（冲减本期）", "− ${Money.display(amounts.refunds)}")
            HorizontalDivider(color = p.line)
            AmountLine("净支出", Money.display(amounts.net))
        }

        FusionCard(Modifier.fusionStagger(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("分类预算（含在总预算内）", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("${period.limits.size} 项", color = p.ink3, fontSize = 11.5.sp)
            }
            if (period.limits.isEmpty()) {
                Note("未设分类限额，各分类共用总预算。")
            } else {
                period.limits.entries.forEachIndexed { idx, (id, limit) ->
                    val usedCat = amounts.categoryNet.getOrDefault(id, 0L)
                    val category = data.category(id)
                    val tint = categoryColor(category)
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FusionIconBadge(categoryIcon(category), tint, boxSize = 28.dp, iconSize = 14.dp, radius = 8.dp)
                            Text(category.name, Modifier.weight(1f), color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("${Money.display(usedCat)} / ${Money.display(limit)}", color = p.ink2, style = PaperType.amount.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold))
                        }
                        PaperBar((usedCat.toDouble() / limit).toFloat(), kind = BarKind.Thin, over = usedCat > limit, color = tint, shimmer = true)
                    }
                    if (idx < period.limits.size - 1) HorizontalDivider(color = p.line)
                }
            }
        }

        PaperButton("编辑预算", { edit(period.id) }, Modifier.fillMaxWidth(), tone = ButtonTone.Primary)
    }
    if (periods.isNotEmpty()) {
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                PaperButton("切换预算期间", { menu = true }, Modifier.fillMaxWidth(), small = true)
                DropdownMenu(menu, { menu = false }, containerColor = p.paper) {
                    DropdownMenuItem(text = { Text("回到本期") }, onClick = { menu = false; view(null) })
                    periods.sortedByDescending { it.start }.forEach {
                        DropdownMenuItem(text = { Text(it.caption()) }, onClick = { menu = false; view(it.id) })
                    }
                }
            }
            if (period != null) {
                PaperButton("设置其他期间", { edit(null) }, Modifier.weight(1f), tone = ButtonTone.Ghost, small = true)
            }
        }
    }
}


@Composable internal fun PaperInput(label: String,value: String,placeholder: String,set: (String)->Unit,
    keyboard: KeyboardType=KeyboardType.Text) {
    val p = paperColors
    val f = fusionColors
    var focused by remember { mutableStateOf(false) }
    val shape = PaperShape.field
    BasicTextField(value, set, Modifier.fillMaxWidth().semantics { contentDescription=label }.onFocusChanged { focused=it.isFocused },
        singleLine=true, keyboardOptions=KeyboardOptions(keyboardType=keyboard),
        textStyle=MaterialTheme.typography.bodyMedium.copy(color=p.ink),cursorBrush=SolidColor(f.accent),
        decorationBox={ editor ->
            Box(Modifier.fillMaxWidth().heightIn(min=44.dp).clip(shape).background(f.glassStrong)
                .border(1.dp,if(focused) f.accent else f.glassBorder,shape).padding(horizontal=12.dp,vertical=8.dp),
                contentAlignment=Alignment.CenterStart) {
                if(value.isEmpty()) Text(placeholder,fontSize=14.sp,color=p.ink4)
                editor()
            }
        })
}

@Composable internal fun ColumnScope.BudgetForm(model: LedgerModel, data: LedgerView, book: Book, today: LocalDate,
    old: BudgetPeriod?, close: () -> Unit, saved: (BudgetPeriod) -> Unit) {
    val id = rememberSaveable { old?.id ?: UUID.randomUUID().toString() }
    val baseline = remember { old }
    var cycle by rememberSaveable { mutableStateOf(old?.cycle ?: when(book.id) {
        DAILY -> BudgetCycle.MONTH
        TRAVEL -> BudgetCycle.DATES
        else -> null
    }) }
    var amount by rememberSaveable { mutableStateOf(old?.total?.let(Money::decimal).orEmpty()) }
    var month by rememberSaveable { mutableStateOf(YearMonth.from(old?.start ?: today).toString()) }
    var start by rememberSaveable { mutableStateOf((old?.start ?: today).toString()) }
    var end by rememberSaveable { mutableStateOf(old?.end?.toString().orEmpty()) }
    var limits by rememberSaveable { mutableStateOf(HashMap(old?.limits.orEmpty().mapValues { Money.decimal(it.value) })) }
    var changeDates by rememberSaveable { mutableStateOf(old == null) }
    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp), verticalAlignment=Alignment.CenterVertically) {
        Text("预算设置",Modifier.weight(1f),style=PaperType.sheetTitleLarge)
        PaperIconButton(local.youyu.xiaozhang.R.drawable.ic_fn_close,"关闭",close,enabled=!model.busy)
    }
    HorizontalDivider(color=colors.outlineVariant)
    Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Note("账本")
        Text(book.name,fontSize=15.sp)
        Spacer(Modifier.height(2.dp))
        BudgetLine("总预算（元）","必填")
        PaperInput("总预算（元）",amount,"0.00",{amount=it},KeyboardType.Decimal)
        if (book.id != DAILY && book.id != TRAVEL) {
            Note("预算周期")
            Segments(BudgetCycle.entries.map { it.title },cycle?.ordinal ?: -1) {cycle=BudgetCycle.entries[it]; changeDates=true}
        }
        when (cycle) {
            BudgetCycle.MONTH -> {
                if (old?.cycle == BudgetCycle.MONTH) Note("自然月 · " + month)
                else {
                    Note("预算月份（YYYY-MM）")
                    PaperInput("预算月份（YYYY-MM）",month,"YYYY-MM",{month=it})
                }
            }
            BudgetCycle.DATES -> {
                Note(if (book.id==TRAVEL) "行程周期 · 包含出发日和结束日" else "指定期间 · 含首尾两天")
                if (changeDates) {
                    Note("开始日期（YYYY-MM-DD）")
                    PaperInput("开始日期（YYYY-MM-DD）",start,"YYYY-MM-DD",{start=it})
                    Note("结束日期（YYYY-MM-DD）")
                    PaperInput("结束日期（YYYY-MM-DD）",end,"YYYY-MM-DD",{end=it})
                } else GhostButton({changeDates=true}) { Text("$start 至 $end  ·  修改日期") }
            }
            null -> Note("请选择自然月或指定起止日。")
        }
        Spacer(Modifier.height(2.dp))
        BudgetLine("分类预算（元，可选）","包含在总预算内")
        data.categories.filter { it.bookId==book.id && it.direction==Direction.EXPENSE.name &&
            (!it.archived || old?.limits?.containsKey(it.id)==true) }.forEach { category ->
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(category.name,Modifier.widthIn(min=44.dp,max=90.dp),fontSize=14.sp)
                Box(Modifier.weight(1f)) {
                    PaperInput(category.name+"限额",limits[category.id].orEmpty(),"不设",{
                        limits=HashMap(limits).apply { put(category.id,it) }
                    },KeyboardType.Decimal)
                }
            }
        }
        Note("分类限额包含在总预算内，留空即共用总预算。自然月的剩余不结转。")
    }
    HorizontalDivider(color=colors.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=8.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
        LineButton(close,modifier=Modifier.weight(1f),enabled=!model.busy) { Text("取消") }
        PrimaryButton(onClick={
            model.run({
                val mode = requireNotNull(cycle) { "请选择预算周期" }
                val first = budgetDay(if(mode==BudgetCycle.MONTH) "$month-01" else start)
                val last = if(mode==BudgetCycle.MONTH) first.withDayOfMonth(first.lengthOfMonth()) else budgetDay(end)
                val period = BudgetPeriod(id, book.id, mode, first, last, Money.parse(amount),
                    limits.filterValues { it.isNotBlank() }.mapValues { Money.parse(it.value) })
                model.store.saveBudget(period, baseline)
                period
            },saved)
        },modifier=Modifier.weight(1f),enabled=!model.busy) { Text("保存预算") }
    }
}

@Composable private fun BudgetLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(label,Modifier.weight(1f),fontSize=14.sp,color=paperColors.ink)
        Text(value,fontSize=13.sp,color=paperColors.ink3)
    }
}
