package local.youyu.xiaozhang.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Revision
import java.time.LocalDate
import java.time.YearMonth

/** 数值行（表单与账务明细共用）。 */
@Composable internal fun AmountLine(label: String, amount: String) {
    val p = paperColors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, Modifier.weight(1f), color = p.ink, style = PaperType.row)
        Text(amount, color = p.ink2, style = PaperType.amount.copy(fontSize = 13.5.sp))
    }
}

/** 虚线下划的待完善状态。 */
@Composable internal fun DashedNote(text: String, fontSize: TextUnit = 12.sp) {
    val p = paperColors
    Text(
        text, color = p.ink3, fontSize = fontSize, lineHeight = 18.sp,
        modifier = Modifier.drawBehind {
            val y = size.height - 1.dp.toPx()
            drawLine(p.lineStrong, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())))
        },
    )
}

/** 分类双列面板（从首页进入分类总览时使用）。 */
@Composable internal fun CategoryPane(data: LedgerView, book: LedgerDb.Book, month: List<Revision>, manage: () -> Unit, show: (String) -> Unit) {
    val p = paperColors
    val f = fusionColors
    val categories = periodTotals(month).categories.entries.sortedByDescending { it.value }
    RuleTitle(book.name + " · 本月分类支出", Modifier.padding(top = 8.dp), note = "净额")
    if (categories.isEmpty()) PaperEmpty("本月还没有分类支出", "记一笔之后，这里按金额排序显示。")
    else {
        categories.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { (id, net) ->
                    val category = data.category(id)
                    val count = month.count { it.categoryId == id }
                    Column(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 92.dp).clip(PaperShape.card).background(f.glass)
                            .border(1.dp, f.glassBorder, PaperShape.card).clickable(role = Role.Button) { show(id) }
                            .clearAndSetSemantics {
                                text = AnnotatedString(category.name + "，" + book.name + "，" + Money.display(net) + "，" + count + " 笔")
                                role = Role.Button; onClick { show(id); true }
                            }.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Icon(painterResource(categoryIcon(category)), null, Modifier.size(18.dp), tint = categoryColor(category))
                            Spacer(Modifier.weight(1f))
                            Text("$count 笔", color = p.ink3, fontSize = 11.5.sp)
                        }
                        Text(category.name, color = p.ink2, fontSize = 13.sp, lineHeight = 18.sp)
                        Text(Money.display(net), color = p.ink, style = PaperType.statNum.copy(fontSize = 18.sp, lineHeight = 24.sp))
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        InlineNote("点按分类可跳到「账单」并只显示这一类；退款已按分类冲减。")
    }
    Action("管理分类", manage)
}

/* ============================ 账单 ============================ */

private enum class BillSort(val title: String) {
    TimeDesc("时间从新到旧（默认）"),
    TimeAsc("时间从旧到新"),
    AmtDesc("金额从大到小"),
    AmtAsc("金额从小到大"),
}

@Composable internal fun BillCard(
    data: LedgerView,
    r: Revision,
    expenseFilter: Boolean = false,
    batchMode: Boolean = false,
    selected: Boolean = false,
    open: () -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val feeOnly = expenseFilter && r.type == Direction.REPAYMENT
    val label = if (feeOnly) "还款手续费或利息" else data.billName(r)
    val prefix = when {
        feeOnly || r.type == Direction.EXPENSE -> "− "
        r.type == Direction.INCOME || r.type == Direction.REFUND -> "+ "
        else -> r.type.title + " "
    }
    val amount = prefix + Money.display(if (feeOnly) r.feeCents else r.cents)
    val pending = r.accountId == null
    val icon = r.categoryId?.let { categoryIcon(data.category(it)) } ?: directionIcon(r.type)
    val checkScale by animateFloatAsState(
        targetValue = if (selected) 1.06f else 1f,
        animationSpec = paperSpring(0.55f, 520f),
        label = "billCheckScale",
    )
    val checkFill by animateColorAsState(
        targetValue = if (selected) f.accent else Color.Transparent,
        animationSpec = paperTween(PaperMotion.TOGGLE),
        label = "billCheckFill",
    )
    val checkEdge by animateColorAsState(
        targetValue = if (selected) f.accent else p.ink3,
        animationSpec = paperTween(PaperMotion.TOGGLE),
        label = "billCheckEdge",
    )

    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AnimatedVisibility(
            visible = batchMode,
            enter = expandHorizontally(paperTween(200)) + fadeIn(paperTween(180)) + scaleIn(paperTween(200), initialScale = 0.72f),
            exit = shrinkHorizontally(paperTween(160)) + fadeOut(paperTween(140)) + scaleOut(paperTween(140), targetScale = 0.75f),
        ) {
            Box(
                Modifier.size(22.dp)
                    .graphicsLayer { scaleX = checkScale; scaleY = checkScale }
                    .clip(CircleShape)
                    .background(checkFill)
                    .border(2.dp, checkEdge, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Icon(painterResource(R.drawable.ic_fn_check), null, Modifier.size(13.dp), tint = Color.White)
            }
        }
        val catTint = r.categoryId?.let { categoryColor(data.category(it)) } ?: when (r.type) {
            Direction.INCOME, Direction.REFUND -> f.income
            else -> f.accent
        }
        FusionIconBadge(icon, catTint, boxSize = 38.dp, iconSize = 18.dp, radius = 13.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(label, Modifier.weight(1f, fill = false), color = p.ink, style = PaperType.row.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!feeOnly && (r.type == Direction.TRANSFER || r.type == Direction.REPAYMENT)) Pill(r.type.title, PillTone.Transfer)
                if (pending) Pill("待确认", PillTone.Pending)
            }
            Text(
                listOfNotNull(
                    r.categoryId?.let { data.category(it).name },
                    data.account(r.accountId)?.let(data::accountCaption) ?: "账户待确认",
                    if (r.type == Direction.REFUND) "退款抵扣" else if (feeOnly) "费用计入支出" else if (r.type == Direction.REPAYMENT) "本金不计支出" else null,
                ).joinToString(" · "),
                color = p.ink3, fontSize = 11.5.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (r.feeCents > 0 && !feeOnly) Text("另计手续费/利息 − ${Money.display(r.feeCents)}", color = p.ink3, fontSize = 11.sp)
        }
        val tone = when {
            r.type == Direction.INCOME || r.type == Direction.REFUND -> f.income
            r.type == Direction.EXPENSE || feeOnly -> f.expense
            else -> f.accent
        }
        Text(amount, color = tone, style = PaperType.amount.copy(fontWeight = FontWeight.Bold))
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable internal fun BillList(
    data: LedgerView,
    rows: List<Revision>,
    all: Boolean,
    book: LedgerDb.Book,
    set: (Boolean) -> Unit,
    pick: () -> Unit,
    detail: (String) -> Unit,
    category: String?,
    clearCategory: () -> Unit,
    model: LedgerModel? = null,
    today: LocalDate = LocalDate.now(),
    initialRange: Pair<String,String>? = null,
) {
    val p = paperColors
    val f = fusionColors
    var range by rememberSaveable { mutableStateOf(initialRange) }
    var ymStr by rememberSaveable { mutableStateOf(initialRange?.first?.take(7) ?: YearMonth.from(today).toString()) }
    var allDates by rememberSaveable { mutableStateOf(false) }
    var tri by rememberSaveable { mutableIntStateOf(0) } // 0=全部 1=支出 2=收入
    var sort by rememberSaveable { mutableStateOf(BillSort.TimeDesc) }
    var query by rememberSaveable { mutableStateOf("") }
    var filterAccountId by rememberSaveable { mutableStateOf<String?>(null) }
    val accountLabels = remember(data.accounts) {
        val nameCounts = data.accounts.groupingBy { it.name }.eachCount()
        data.accounts.associate { it.id to if (nameCounts.getValue(it.name) == 1) it.name else data.accountCaption(it) }
    }
    val filterAcc = filterAccountId?.takeIf(accountLabels::containsKey)
    var localFilterCat by rememberSaveable { mutableStateOf<String?>(null) }
    val filterCats = remember(data, rows, book.id, all) {
        val used = rows.mapNotNullTo(mutableSetOf()) { it.categoryId }
        data.categories.filter { (all || it.bookId == book.id) && (!it.archived || it.id in used) }
    }
    val effectiveCat = (localFilterCat ?: category)?.takeIf { id -> filterCats.any { it.id == id } }

    var showMonthDialog by rememberSaveable { mutableStateOf(false) }
    var showSortDialog by rememberSaveable { mutableStateOf(false) }
    var showFilterDialog by rememberSaveable { mutableStateOf(false) }
    var showBatchCatSheet by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var batchMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var clearTargets by remember { mutableStateOf<List<Revision>?>(null) }

    val ym = YearMonth.parse(ymStr)
    val summaryPeriod = when {
        allDates || range != null -> "筛选"
        ym == YearMonth.from(today) -> "本月"
        else -> "${ym.monthValue}月"
    }
    val expenseOnly = tri == 1
    val incomeOnly = tri == 2

    val filtered = remember(rows, ymStr, allDates, range, tri, sort, query, effectiveCat, filterAcc, data) {
        val base = rows.filter { r ->
            (range?.let { r.day in it.first..it.second } ?: (allDates || r.day.startsWith(ymStr))) &&
                (effectiveCat == null || r.categoryId == effectiveCat) &&
                (filterAcc == null || r.accountId == filterAcc || r.otherAccountId == filterAcc) &&
                when {
                    expenseOnly -> r.type == Direction.EXPENSE || r.type == Direction.REFUND || r.feeCents > 0
                    incomeOnly -> r.type == Direction.INCOME
                    else -> true
                } &&
                (query.isBlank() || listOf(
                    r.day, r.merchant, r.memo,
                    r.categoryId?.let { data.category(it).name }.orEmpty(),
                    r.type.title,
                    data.account(r.accountId)?.let(data::accountCaption) ?: "账户待确认",
                ).any { it.contains(query.trim(), ignoreCase = true) })
        }
        when (sort) {
            BillSort.TimeDesc -> base.sortedByDescending { it.occurredAt }
            BillSort.TimeAsc -> base.sortedBy { it.occurredAt }
            BillSort.AmtDesc -> base.sortedByDescending { if (expenseOnly && it.type == Direction.REPAYMENT) it.feeCents else it.cents }
            BillSort.AmtAsc -> base.sortedBy { if (expenseOnly && it.type == Direction.REPAYMENT) it.feeCents else it.cents }
        }
    }

    val visibleIds = remember(filtered) { filtered.mapTo(mutableSetOf()) { it.ticketId } }
    val checkedIds = remember(selectedIds, visibleIds) { selectedIds.intersect(visibleIds) }
    LaunchedEffect(visibleIds) {
        selectedIds = ArrayList(selectedIds.filter { it in visibleIds })
    }
    val totals = remember(filtered) { periodTotals(filtered) }
    val hasFilter = range != null || effectiveCat != null || filterAcc != null || query.isNotBlank() || all
    val toasts = LocalToasts.current
    val instant = reducedMotion()
    var ymStepDir by remember { mutableIntStateOf(1) }
    val summaryPop = remember { Animatable(1f) }
    val summaryPopSpec = paperTween<Float>(220, easing = PaperMotion.Pop)
    LaunchedEffect(totals.net, totals.income) {
        if (!instant) {
            summaryPop.snapTo(0.95f)
            summaryPop.animateTo(1f, summaryPopSpec)
        } else {
            summaryPop.snapTo(1f)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 15.dp, end = 15.dp, top = 4.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            FusionPageHeader("账单") {
                val bookPress = remember { MutableInteractionSource() }
                Row(
                    Modifier.fusionPressScale(bookPress, 0.96f)
                        .clip(PaperShape.pill)
                        .background(f.glass)
                        .border(1.dp, f.glassBorder, PaperShape.pill)
                        .clickable(interactionSource = bookPress, indication = null, role = Role.Button, onClick = pick)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_fn_book), null, Modifier.size(13.dp), tint = p.ink2)
                    Text(if (all) "全部账本" else book.name, color = p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    Icon(painterResource(R.drawable.ic_fn_chev_down), null, Modifier.size(11.dp), tint = p.ink3)
                }
            }
        }

        // 一体式无框通透账单控制栏（对照参考图比例 + 右侧预留竖向三点位置）
        item {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val fontScale = LocalDensity.current.fontScale
                val stacked = maxWidth < 184.dp + 118.dp * fontScale
                val filterButton: @Composable () -> Unit = {
                    PaperIconButton(
                        R.drawable.ic_fn_filter, "高级筛选", { showFilterDialog = true },
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (hasFilter) f.accentSoft else Color.Transparent),
                        size = 28.dp, iconSize = 15.dp, tint = if (hasFilter) f.accent else p.ink2,
                    )
                }
                val directionSwitch: @Composable () -> Unit = {
                    SegSwitch(listOf("全部", "支出", "收入"), tri, { tri = it }, toolbarStyle = true, compactThumb = true)
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PaperIconButton(R.drawable.ic_fn_chev_left, "上个月", { ymStepDir = -1; range = null; allDates = false; ymStr = ym.minusMonths(1).toString() }, size = 24.dp, iconSize = 15.dp, tint = p.ink2)
                            Column(
                                Modifier.clip(PaperShape.small).clickable(role = Role.Button) { showMonthDialog = true }.padding(horizontal = 4.dp, vertical = 1.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                val ymText = if (range != null) "统计区间" else if (allDates) "全部" else "${ym.year}.${ym.monthValue.toString().padStart(2, '0')}"
                                val rollSpec = paperTween<IntOffset>(220)
                                val rollFade = paperTween<Float>(180)
                                AnimatedContent(
                                    targetState = ymText,
                                    transitionSpec = {
                                        if (instant) fadeIn(rollFade) togetherWith fadeOut(rollFade)
                                        else (slideInVertically(rollSpec) { (it / 2) * ymStepDir } + fadeIn(rollFade)) togetherWith
                                            (slideOutVertically(rollSpec) { -(it / 2) * ymStepDir } + fadeOut(rollFade))
                                    },
                                    label = "billYmLabel",
                                ) { labelText ->
                                    Text(labelText, color = p.ink, fontSize = 15.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                                }
                                Text(if (range != null) "RANGE" else if (allDates) "ALL" else "MONTH", color = p.ink3, fontSize = 8.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.08.em)
                            }
                            PaperIconButton(R.drawable.ic_fn_chev_right, "下个月", { ymStepDir = 1; range = null; allDates = false; ymStr = ym.plusMonths(1).toString() }, size = 24.dp, iconSize = 15.dp, tint = p.ink2)
                        }

                        Spacer(Modifier.width(2.dp))
                        val sortActive = sort != BillSort.TimeDesc
                        PaperIconButton(
                            R.drawable.ic_fn_sort, "排序设置", { showSortDialog = true },
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (sortActive) f.accentSoft else Color.Transparent),
                            size = 28.dp, iconSize = 16.dp, tint = if (sortActive) f.accent else p.ink2,
                        )
                        if (!stacked) {
                            filterButton()
                            Box(Modifier.weight(1f)) { directionSwitch() }
                        } else Spacer(Modifier.weight(1f))

                        Box {
                            val moreActive = menuOpen || batchMode
                            PaperIconButton(
                                R.drawable.ic_fn_more_vert, "批量管理与更多", { menuOpen = true },
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (moreActive) f.accentSoft else Color.Transparent),
                                size = 26.dp, iconSize = 17.dp, tint = if (moreActive) f.accent else p.ink2,
                            )
                            DropdownMenu(menuOpen, { menuOpen = false }, containerColor = p.paper) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_fn_check_box), null, Modifier.size(16.dp), tint = p.ink) },
                                    text = { Text(if (batchMode) "退出批量管理" else "批量管理账单", fontWeight = FontWeight.SemiBold) },
                                    onClick = { menuOpen = false; batchMode = !batchMode; selectedIds = arrayListOf() },
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_fn_trash), null, Modifier.size(16.dp), tint = f.expense) },
                                    text = { Text("删除当前筛选记录", color = f.expense, fontWeight = FontWeight.SemiBold) },
                                    enabled = filtered.isNotEmpty(),
                                    onClick = { menuOpen = false; clearTargets = filtered.toList() },
                                )
                            }
                        }
                    }
                    if (stacked) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        filterButton()
                        Box(Modifier.weight(1f)) { directionSwitch() }
                    }
                }
            }
        }

        item {
            AnimatedVisibility(
                visible = hasFilter,
                enter = expandVertically(paperTween(200)) + fadeIn(paperTween(180)),
                exit = shrinkVertically(paperTween(160)) + fadeOut(paperTween(140)),
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    range?.let { PaperChip("${it.first} 至 ${it.second} ×", true, { range = null }, small = true) }
                    if (all) PaperChip("全部账本 ×", true, { set(false) }, small = true)
                    if (effectiveCat != null) PaperChip("分类：${data.category(effectiveCat).name} ×", true, { localFilterCat = null; clearCategory() }, small = true)
                    if (filterAcc != null) PaperChip("账户：${accountLabels.getValue(filterAcc)} ×", true, { filterAccountId = null }, small = true)
                    if (query.isNotBlank()) PaperChip("搜索：$query ×", true, { query = "" }, small = true)
                }
            }
        }

        item {
            AnimatedVisibility(
                visible = batchMode,
                enter = expandVertically(paperTween(220)) + fadeIn(paperTween(200)) + scaleIn(paperTween(220), initialScale = 0.97f),
                exit = shrinkVertically(paperTween(180)) + fadeOut(paperTween(150)),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(f.accentSoft, f.glassStrong)))
                        .border(1.dp, f.accent, RoundedCornerShape(18.dp))
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("已选 ${checkedIds.size} 笔", color = f.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(11.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("全选", color = f.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                            selectedIds = if (checkedIds.size == visibleIds.size) arrayListOf() else ArrayList(visibleIds)
                        })
                        Text("改分类", color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                            if (checkedIds.isEmpty()) toasts.show("请先勾选要改分类的账单")
                            else showBatchCatSheet = true
                        })
                        Text("删除", color = f.expense, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable {
                            if (checkedIds.isEmpty()) { toasts.show("请先勾选要删除的账单"); return@clickable }
                            val targets = filtered.filter { it.ticketId in checkedIds }
                            model?.run({
                                model.store.recycleBills(targets)
                            }) {
                                toasts.show("已将 ${targets.size} 笔账单移入 30 天回收站")
                                batchMode = false; selectedIds = arrayListOf()
                            }
                        })
                        Text("完成", color = p.ink3, fontSize = 12.5.sp, modifier = Modifier.clickable { batchMode = false; selectedIds = arrayListOf() })
                    }
                }
            }
        }

        // 双格净支出与收入摘要卡
        item {
            Row(Modifier.fillMaxWidth().fusionStagger(1, ymStr), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FusionCard(Modifier.weight(1f), padding = PaddingValues(12.dp)) {
                    Text("${summaryPeriod}净支出 · ${filtered.size} 笔", color = p.ink3, fontSize = 11.5.sp)
                    Text(
                        Money.display(totals.net),
                        Modifier.graphicsLayer { scaleX = summaryPop.value; scaleY = summaryPop.value },
                        color = f.expense, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                FusionCard(Modifier.weight(1f), padding = PaddingValues(12.dp)) {
                    Text("${summaryPeriod}收入", color = p.ink3, fontSize = 11.5.sp)
                    Text(
                        Money.display(totals.income),
                        Modifier.graphicsLayer { scaleX = summaryPop.value; scaleY = summaryPop.value },
                        color = f.income, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item { FusionCard(Modifier.fusionStagger(2, ymStr)) { PaperEmpty("没有匹配的账单", "点右下角加号记一笔，或更换年月与筛选条件。") } }
        } else if (sort == BillSort.AmtAsc || sort == BillSort.AmtDesc) {
            items(filtered.size, key = { filtered[it].ticketId }) { index ->
                val row = filtered[index]
                val checked = row.ticketId in checkedIds
                FusionCard(padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    Text(row.day, color = p.ink3, fontSize = 11.sp)
                    BillCard(data, row, expenseOnly, batchMode, checked) {
                        if (batchMode) selectedIds = ArrayList(if (checked) checkedIds - row.ticketId else checkedIds + row.ticketId)
                        else detail(row.ticketId)
                    }
                }
            }
        } else {
            val grouped = if (sort == BillSort.TimeAsc) filtered.groupBy { it.day }.toSortedMap()
            else filtered.groupBy { it.day }.toSortedMap(reverseOrder())
            var dayIndex = 0
            grouped.forEach { (day, group) ->
                val idxOrder = (dayIndex++ + 2).coerceAtMost(7)
                item(key = "dayCard:$day") {
                    val dayNet = periodTotals(group).net
                    FusionCard(Modifier.fusionStagger(idxOrder, "$ymStr:$tri"), padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(if (day == today.toString()) "今天 · $day" else day, color = p.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            Text("净支 ${Money.display(dayNet)}", color = p.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        group.forEachIndexed { idx, rev ->
                            if (idx > 0) HorizontalDivider(color = p.line)
                            val checked = rev.ticketId in checkedIds
                            BillCard(data, rev, expenseOnly, batchMode, checked) {
                                if (batchMode) {
                                    val next = ArrayList(checkedIds)
                                    if (checked) next.remove(rev.ticketId) else next.add(rev.ticketId)
                                    selectedIds = next
                                } else detail(rev.ticketId)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMonthDialog) {
        var pickYear by remember { mutableIntStateOf(ym.year) }
        FusionBottomSheet("选择年份与月份", { showMonthDialog = false }) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                PaperIconButton(R.drawable.ic_fn_chev_left, "上一年", { pickYear-- }, size = 34.dp, iconSize = 16.dp)
                Text("${pickYear} 年", color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                PaperIconButton(R.drawable.ic_fn_chev_right, "下一年", { pickYear++ }, size = 34.dp, iconSize = 16.dp)
            }
            (1..12).chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { m ->
                        val active = !allDates && ym.year == pickYear && ym.monthValue == m
                        PaperChip("${m}月", active, {
                            range = null
                            allDates = false
                            ymStr = YearMonth.of(pickYear, m).toString()
                            showMonthDialog = false
                        }, Modifier.weight(1f), small = true)
                    }
                }
            }
            PaperButton(if (allDates) "当前已选：全部日期" else "查看全部日期账单", { range = null; allDates = true; showMonthDialog = false }, Modifier.fillMaxWidth(), small = true)
        }
    }

    if (showSortDialog) {
        FusionBottomSheet("排序方式", { showSortDialog = false }) {
            FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                BillSort.entries.forEach { opt ->
                    RowButton(opt.title, value = if (sort == opt) "✓ 当前" else null, divider = opt != BillSort.entries.last()) {
                        sort = opt; showSortDialog = false
                    }
                }
            }
        }
    }

    if (showFilterDialog) {
        val nameCounts = remember(filterCats) { filterCats.groupingBy { it.name }.eachCount() }
        FusionBottomSheet("账单高级筛选", { showFilterDialog = false }) {
            SearchBox(query, { query = it }, "搜索商家、分类或备注")
            Text("账本范围", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PaperChip("当前账本", !all, { set(false) }, small = true)
                PaperChip("全部账本", all, { set(true) }, small = true)
            }
            Text("按分类筛选", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PaperChip("全部分类", effectiveCat == null, { localFilterCat = null; clearCategory() }, small = true)
                filterCats.forEach { c ->
                    val label = if (nameCounts.getValue(c.name) == 1) c.name else
                        listOfNotNull(c.name, data.book(c.bookId).name.takeIf { all }, Direction.valueOf(c.direction).title).joinToString(" · ")
                    PaperChip(label, effectiveCat == c.id, { localFilterCat = c.id }, small = true)
                }
            }
            Text("按账户筛选", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PaperChip("全部账户", filterAcc == null, { filterAccountId = null }, small = true)
                data.accounts.forEach { acc ->
                    PaperChip(accountLabels.getValue(acc.id), filterAcc == acc.id, { filterAccountId = acc.id }, small = true)
                }
            }
            PaperButton("应用筛选", { showFilterDialog = false }, Modifier.fillMaxWidth(), tone = ButtonTone.Primary)
        }
    }

    if (showBatchCatSheet) {
        val selectedBills = filtered.filter { it.ticketId in checkedIds && it.type in Direction.ordinary }
        val firstBookId = selectedBills.firstOrNull()?.bookId ?: data.books.first().id
        val targetDir = selectedBills.firstOrNull()?.type ?: Direction.EXPENSE
        val choices = data.categoryChoices(firstBookId, targetDir)
        FusionBottomSheet("批量修改分类（已选 ${checkedIds.size} 笔）", { showBatchCatSheet = false }) {
            if (selectedBills.isEmpty()) {
                Note("所选记录均不含普通收支账单（转账/还款不计入消费分类）。")
            } else {
                Note("将同账本、同收支类型的所选账单统一更新为所选分类。")
                choices.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { cat ->
                            PaperChip(cat.name, false, {
                                val targets = selectedBills.filter { it.bookId == cat.bookId && it.type == targetDir }
                                showBatchCatSheet = false
                                if (targets.isNotEmpty()) {
                                    model?.run({
                                        model.store.atomic {
                                            targets.forEach { t ->
                                                val draft = Draft(
                                                    t.bookId, t.type, cat.id, t.accountId, t.cents, t.occurredAt,
                                                    LocalDate.parse(t.day), t.merchant, t.memo, t.mediaId,
                                                )
                                                model.store.save(t.ticketId, t.version, draft, null)
                                            }
                                        }
                                    }) {
                                        toasts.show("已将 ${targets.size} 笔账单归类至「${cat.name}」")
                                        batchMode = false; selectedIds = arrayListOf()
                                    }
                                }
                            }, Modifier.weight(1f), small = true, icon = categoryIcon(cat))
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }

    clearTargets?.let { targets ->
        PaperDialog(
            title = "移入 30 天回收站？",
            text = "将把选定的 ${targets.size} 条记录移入「最近删除」，30 天内可随时恢复。",
            confirm = "确认移入回收站",
            onConfirm = {
                model?.run({
                    model.store.recycleBills(targets)
                }) {
                    clearTargets = null
                    toasts.show("已将 ${targets.size} 条记录移入回收站")
                }
            },
            onDismiss = { clearTargets = null },
            dismiss = "取消",
        )
    }
}

/* ============================ 统计 ============================ */

internal fun statRangeLabel(start: LocalDate, end: LocalDate): String = when {
    start.year != end.year || start.month != end.month -> "${start.monthValue}.${start.dayOfMonth}–${end.monthValue}.${end.dayOfMonth}"
    else -> "${start.monthValue}.${start.dayOfMonth}–${end.dayOfMonth}"
}

internal fun rangeTrend(period: List<Revision>, start: LocalDate, end: LocalDate): List<TrendPoint> {
    val days = end.toEpochDay() - start.toEpochDay() + 1
    val width = (days + 30) / 31
    val grouped = period.groupBy { (LocalDate.parse(it.day).toEpochDay() - start.toEpochDay()) / width }
    return (0L..(days - 1) / width).map { index ->
        val from = start.plusDays(index * width)
        val through = LocalDate.ofEpochDay(minOf(from.toEpochDay() + width - 1, end.toEpochDay()))
        val totals = periodTotals(grouped[index].orEmpty())
        val label = if (from == through) from.toString() else "$from 至 $through"
        TrendPoint(label, "${from.monthValue}/${from.dayOfMonth}", totals.net, totals.income, totals.refunded)
    }
}

private enum class StatGranularity(val title: String, val tag: String) {
    Day("日", "DAY"),
    Range("区间", "RANGE"),
    Month("月", "MONTH"),
    Year("年", "YEAR"),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun LedgerStats(
    data: LedgerView,
    rows: List<Revision>,
    all: Boolean,
    book: String,
    set: (Boolean) -> Unit,
    pick: () -> Unit,
    showCategory: (String) -> Unit,
    today: LocalDate = LocalDate.now(),
    showPeriodCategory: (String, LocalDate, LocalDate) -> Unit = { id, _, _ -> showCategory(id) },
) {
    val p = paperColors
    val f = fusionColors
    var gran by rememberSaveable { mutableStateOf(StatGranularity.Month) }
    var focusDayStr by rememberSaveable { mutableStateOf(today.toString()) }
    var rangeStartStr by rememberSaveable { mutableStateOf(today.withDayOfMonth(1).toString()) }
    var rangeEndStr by rememberSaveable { mutableStateOf(today.toString()) }
    var monthStr by rememberSaveable { mutableStateOf(YearMonth.from(today).toString()) }
    var statYear by rememberSaveable { mutableIntStateOf(today.year) }
    var showDateDialog by rememberSaveable { mutableStateOf(false) }

    val focusDay = LocalDate.parse(focusDayStr)
    val rangeStart = LocalDate.parse(rangeStartStr)
    val rangeEnd = LocalDate.parse(rangeEndStr)
    val ym = YearMonth.parse(monthStr)

    val period = remember(rows, gran, focusDayStr, rangeStartStr, rangeEndStr, monthStr, statYear) {
        when (gran) {
            StatGranularity.Day -> rows.filter { it.day == focusDayStr }
            StatGranularity.Range -> rows.filter { it.day in rangeStartStr..rangeEndStr }
            StatGranularity.Month -> rows.filter { it.day.startsWith(monthStr) }
            StatGranularity.Year -> rows.filter { it.day.startsWith(statYear.toString()) }
        }
    }

    val centerLabel = when (gran) {
        StatGranularity.Day -> "${focusDay.monthValue}.${focusDay.dayOfMonth}"
        StatGranularity.Range -> statRangeLabel(rangeStart, rangeEnd)
        StatGranularity.Month -> "${ym.year}.${ym.monthValue.toString().padStart(2, '0')}"
        StatGranularity.Year -> statYear.toString()
    }

    val series = remember(period, gran, focusDayStr, rangeStartStr, rangeEndStr, monthStr, statYear) {
        when (gran) {
            StatGranularity.Day -> emptyList()
            StatGranularity.Range -> {
                rangeTrend(period, rangeStart, rangeEnd)
            }
            StatGranularity.Month -> monthTrend(ym, period)
            StatGranularity.Year -> {
                (1..12).map { m ->
                    val prefix = YearMonth.of(statYear, m).toString()
                    val t = periodTotals(period.filter { it.day.startsWith(prefix) })
                    TrendPoint("${statYear}年${m}月", "${m}月", t.net, t.income, t.refunded)
                }
            }
        }
    }

    val monthPoint = rememberSaveable(monthStr, all, book) { mutableIntStateOf(-1) }
    val yearPoint = rememberSaveable(statYear, all, book) { mutableIntStateOf(-1) }
    var stepDir by remember { mutableIntStateOf(1) }
    fun step(delta: Int) {
        stepDir = if (delta >= 0) 1 else -1
        when (gran) {
            StatGranularity.Day -> focusDayStr = focusDay.plusDays(delta.toLong()).toString()
            StatGranularity.Range -> {
                rangeStartStr = rangeStart.plusDays((delta * 7).toLong()).toString()
                rangeEndStr = rangeEnd.plusDays((delta * 7).toLong()).toString()
            }
            StatGranularity.Month -> monthStr = ym.plusMonths(delta.toLong()).toString()
            StatGranularity.Year -> statYear += delta
        }
    }

    val totals = remember(period) { periodTotals(period) }
    val instant = reducedMotion()
    val statPop = remember { Animatable(1f) }
    val statPopSpec = paperTween<Float>(220, easing = PaperMotion.Pop)
    LaunchedEffect(totals.net, totals.income) {
        if (!instant) {
            statPop.snapTo(0.95f)
            statPop.animateTo(1f, statPopSpec)
        } else {
            statPop.snapTo(1f)
        }
    }

    var selectedCat by rememberSaveable(totals) { mutableStateOf<String?>(null) }
    val pageBlankTap = remember { MutableInteractionSource() }

    Box(
        Modifier.fillMaxSize()
            .clickable(interactionSource = pageBlankTap, indication = null) {
                if (selectedCat != null) selectedCat = null
            }
    ) {
        Page {
            FusionPageHeader("统计") {
                val bookPress = remember { MutableInteractionSource() }
                Row(
                    Modifier.fusionPressScale(bookPress, 0.96f)
                        .clip(PaperShape.pill)
                        .background(if (all) f.accent else f.glass)
                        .border(1.dp, if (all) Color.Transparent else f.glassBorder, PaperShape.pill)
                        .combinedClickable(
                            interactionSource = bookPress,
                            indication = null,
                            role = Role.Button,
                            onClickLabel = if (all) "切换到当前账本" else "切换到全部账本",
                            onLongClickLabel = "选择当前账本",
                            onLongClick = pick,
                            onClick = { set(!all) },
                        )
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_fn_layers), null, Modifier.size(13.dp), tint = if (all) Color.White else p.ink2)
                    Text(if (all) "全部账本" else book, color = if (all) Color.White else p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 统计无框通透筛选控制栏（与账单参考图同源家族风格，按字宽精配四维胶囊）
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PaperIconButton(R.drawable.ic_fn_chev_left, "上一周期", { step(-1); selectedCat = null }, size = 24.dp, iconSize = 15.dp, tint = p.ink2)
                    Column(
                        Modifier.clip(PaperShape.small).clickable(role = Role.Button) { showDateDialog = true }.padding(horizontal = 4.dp, vertical = 1.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val rollSpec = paperTween<IntOffset>(220)
                        val rollFade = paperTween<Float>(180)
                        AnimatedContent(
                            targetState = centerLabel to gran.tag,
                            transitionSpec = {
                                if (instant) fadeIn(rollFade) togetherWith fadeOut(rollFade)
                                else (slideInVertically(rollSpec) { (it / 2) * stepDir } + fadeIn(rollFade)) togetherWith
                                    (slideOutVertically(rollSpec) { -(it / 2) * stepDir } + fadeOut(rollFade))
                            },
                            label = "statPeriodLabel",
                        ) { (lbl, tag) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(lbl, color = p.ink, fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                                Text(tag, color = p.ink3, fontSize = 8.5.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.08.em)
                            }
                        }
                    }
                    PaperIconButton(R.drawable.ic_fn_chev_right, "下一周期", { step(1); selectedCat = null }, size = 24.dp, iconSize = 15.dp, tint = p.ink2)
                }

                val calActive = gran == StatGranularity.Day || gran == StatGranularity.Range
                PaperIconButton(
                    R.drawable.ic_fn_calendar, "选择统计日期范围", { showDateDialog = true },
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (calActive) f.accentSoft else Color.Transparent),
                    size = 28.dp, iconSize = 16.dp, tint = if (calActive) f.accent else p.ink2,
                )

                Box(Modifier.weight(1f)) {
                    SegSwitch(
                        items = StatGranularity.entries.map { it.title },
                        selected = gran.ordinal,
                        onSelect = { gran = StatGranularity.entries[it]; selectedCat = null },
                        toolbarStyle = true,
                        weights = listOf(0.86f, 1.38f, 0.86f, 0.86f),
                    )
                }
            }

            if (gran == StatGranularity.Range) Note("$rangeStart 至 $rangeEnd")

            CategoryChart(data, totals, { id ->
                val (from, through) = when (gran) {
                    StatGranularity.Day -> focusDay to focusDay
                    StatGranularity.Range -> rangeStart to rangeEnd
                    StatGranularity.Month -> ym.atDay(1) to ym.atEndOfMonth()
                    StatGranularity.Year -> LocalDate.of(statYear,1,1) to LocalDate.of(statYear,12,31)
                }
                showPeriodCategory(id, from, through)
            }, selectedCat = selectedCat, onSelectCat = { selectedCat = it })
            val trendPeriod = if (gran == StatGranularity.Range) "$rangeStart/$rangeEnd" else centerLabel
            val trendScope = "${gran.name}:$trendPeriod:${if (all) "ALL" else book}"
            if (gran == StatGranularity.Month || gran == StatGranularity.Year) {
                val point = if (gran == StatGranularity.Month) monthPoint else yearPoint
                key(trendScope) { TrendLines(series, point.intValue, { point.intValue = it }) }
            } else if (gran == StatGranularity.Range) {
                TrendBars(trendScope, series)
            } else {
                FusionCard {
                    Text("当日收支", color = p.ink, fontWeight = FontWeight.Bold)
                    for ((label, amount) in listOf("收入" to totals.income, "支出" to totals.net + totals.refunded,
                        "退款" to totals.refunded, "净支出" to totals.net)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, color = p.ink2)
                            Text(Money.display(amount), color = p.ink, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }

    if (showDateDialog) {
        var dayInput by remember { mutableStateOf(focusDayStr) }
        var startInput by remember { mutableStateOf(rangeStartStr) }
        var endInput by remember { mutableStateOf(rangeEndStr) }
        var err by remember { mutableStateOf<String?>(null) }
        FusionBottomSheet("统计时间范围选择", { showDateDialog = false }) {
            when (gran) {
                StatGranularity.Day -> {
                    PaperField("单选日期（YYYY-MM-DD）", dayInput, { dayInput = it; err = null }, error = err)
                    PaperButton("应用时间范围", {
                        try {
                            focusDayStr = budgetDay(dayInput.trim()).toString()
                            showDateDialog = false
                        } catch (ex: IllegalArgumentException) { err = ex.message }
                    }, Modifier.fillMaxWidth(), tone = ButtonTone.Primary)
                }
                StatGranularity.Range -> {
                    PaperField("开始日期（YYYY-MM-DD）", startInput, { startInput = it; err = null })
                    PaperField("结束日期（YYYY-MM-DD）", endInput, { endInput = it; err = null }, error = err)
                    PaperButton("应用时间范围", {
                        try {
                            val s = budgetDay(startInput.trim())
                            val e = budgetDay(endInput.trim())
                            require(!e.isBefore(s)) { "结束日期不能早于开始日期" }
                            rangeStartStr = s.toString()
                            rangeEndStr = e.toString()
                            showDateDialog = false
                        } catch (ex: IllegalArgumentException) { err = ex.message }
                    }, Modifier.fillMaxWidth(), tone = ButtonTone.Primary)
                }
                StatGranularity.Month -> {
                    var py by remember { mutableIntStateOf(ym.year) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        PaperIconButton(R.drawable.ic_fn_chev_left, "上一年", { py-- }, size = 32.dp, iconSize = 15.dp)
                        Text("${py} 年", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        PaperIconButton(R.drawable.ic_fn_chev_right, "下一年", { py++ }, size = 32.dp, iconSize = 15.dp)
                    }
                    (1..12).chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { m ->
                                PaperChip("${m}月", ym.year == py && ym.monthValue == m, {
                                    monthStr = YearMonth.of(py, m).toString(); showDateDialog = false
                                }, Modifier.weight(1f), small = true)
                            }
                        }
                    }
                }
                StatGranularity.Year -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        listOf(statYear - 1, statYear, statYear + 1).forEach { y ->
                            PaperChip("${y}年", statYear == y, { statYear = y; showDateDialog = false }, small = true)
                        }
                    }
                }
            }
        }
    }
}
