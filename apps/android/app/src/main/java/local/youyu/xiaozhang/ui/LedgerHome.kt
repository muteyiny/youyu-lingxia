package local.youyu.xiaozhang.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.*
import java.time.LocalDate
import java.time.YearMonth

internal enum class HomeSection(val title: String) { Overview("资金"), Categories("分类"), Budget("预算") }

@Composable internal fun LedgerHome(
    data: LedgerView,
    book: LedgerDb.Book,
    today: LocalDate,
    section: HomeSection,
    navigate: (HomeSection) -> Unit,
    walletVisit: Int,
    currentCredit: () -> Boolean,
    setCredit: (Boolean) -> Unit,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    account: (String) -> Unit,
    selectBook: () -> Unit,
    categories: () -> Unit,
    viewedBudget: String?,
    viewBudget: (String?) -> Unit,
    editBudget: (String?) -> Unit,
    addCredit: () -> Unit,
    repay: () -> Unit,
    showCategory: (String) -> Unit,
    openBills: () -> Unit = {},
    openPlans: () -> Unit = {},
    agenda: Flow<List<PlanDao.Item>>,
) {
    val month = remember(data, book.id, today) {
        val prefix = YearMonth.from(today).toString()
        data.entries.filter { it.deletedAt == null && it.bookId == book.id && it.day.startsWith(prefix) }
    }
    val totals = remember(month) { periodTotals(month) }
    val activeBudget = remember(data.budgets, book.id, today) {
        currentBudget(data.budgets.filter { it.bookId == book.id }, today)
    }
    val budgetAmounts = remember(data, activeBudget, today) {
        activeBudget?.let { data.budgetAmounts(it, today) }
    }

    val credit = currentCredit()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val p = paperColors
    val f = fusionColors
    val fadeSpec = paperTween<Float>(PaperMotion.ENTER, easing = PaperMotion.Ease)
    val fadeOutSpec = paperTween<Float>(100, easing = PaperMotion.Standard)
    val instant = reducedMotion()

    AnimatedContent(
        targetState = section,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val t = fadeIn(fadeSpec) togetherWith fadeOut(fadeOutSpec)
            if (instant) t.using(null) else t
        },
        label = "homeSection",
    ) { activeSection ->
        if (activeSection == HomeSection.Budget) {
            Page(scroll) {
                FusionPageHeader("预算") {
                    PaperButton("返回首页", { navigate(HomeSection.Overview) }, small = true)
                }
                BudgetPane(data, book, today, viewedBudget, viewBudget, editBudget, selectBook)
            }
            return@AnimatedContent
        }
        if (activeSection == HomeSection.Categories) {
            Page(scroll) {
                FusionPageHeader("分类") {
                    PaperButton("返回首页", { navigate(HomeSection.Overview) }, small = true)
                }
                CategoryPane(data, book, month, categories, showCategory)
            }
            return@AnimatedContent
        }

        key(walletVisit) {
            var fundPos by remember { mutableIntStateOf(1) }
            var fundTotal by remember { mutableIntStateOf(1) }
            var creditPos by remember { mutableIntStateOf(1) }
            var creditTotal by remember { mutableIntStateOf(1) }
            Page(scroll) {
                FusionPageHeader("首页") {
                    val bookPress = remember { MutableInteractionSource() }
                    Row(
                        Modifier.fusionPressScale(bookPress).clip(PaperShape.pill)
                            .background(f.glass).border(1.dp, f.glassBorder, PaperShape.pill)
                            .clickable(bookPress, null, role = Role.Button, onClick = selectBook)
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_fn_book), null, Modifier.size(13.dp), tint = p.ink2)
                        Text(book.name, Modifier.widthIn(max = 100.dp), color = p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(painterResource(R.drawable.ic_fn_chev_down), null, Modifier.size(11.dp), tint = p.ink3)
                    }
                    val modePress = remember { MutableInteractionSource() }
                    val arrowTurn by animateFloatAsState(if (credit) 180f else 0f, paperTween(PaperMotion.ROTATE, easing = PaperMotion.Overshoot), label = "modeArrow")
                    Row(
                        Modifier.fusionPressScale(modePress).clip(PaperShape.pill)
                            .background(f.glassSubtle).border(1.dp, f.glassBorder, PaperShape.pill)
                            .clickable(modePress, null, role = Role.Button) { setExpanded(false); setCredit(!credit) }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (!credit) "资金 $fundPos/$fundTotal" else "资金",
                            color = if (!credit) f.accent else p.ink3,
                            fontSize = 11.5.sp,
                            fontWeight = if (!credit) FontWeight.Bold else FontWeight.Medium,
                        )
                        Text("⇄", color = p.ink4, fontSize = 11.sp, modifier = Modifier.graphicsLayer { rotationZ = arrowTurn })
                        Text(
                            if (credit) "信用 $creditPos/$creditTotal" else "信用",
                            color = if (credit) f.accent else p.ink3,
                            fontSize = 11.5.sp,
                            fontWeight = if (credit) FontWeight.Bold else FontWeight.Medium,
                        )
                    }
                }

                Box(Modifier.fillMaxWidth().fusionStagger(0)) {
                    HomeWalletDeck(
                        data = data,
                        credit = credit,
                        currentCredit = currentCredit,
                        setCredit = setCredit,
                        expanded = expanded,
                        setExpanded = setExpanded,
                        account = account,
                        addCredit = addCredit,
                        repay = repay,
                        onFrontChanged = { fp, ft, cp, ct ->
                            fundPos = fp; fundTotal = ft; creditPos = cp; creditTotal = ct
                        },
                    )
                }

                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).fusionStagger(1), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val budgetPress = remember { MutableInteractionSource() }
                    // 满铺渐变磁贴：避免外层 Surface 白底与内层渐变不贴合产生白框
                    Column(
                        Modifier.weight(1.06f).fillMaxHeight()
                            .fusionPressScale(budgetPress)
                            .clip(PaperShape.large)
                            .background(Brush.linearGradient(listOf(f.accentSoft, f.glassStrong)))
                            .border(1.dp, f.glassBorder, PaperShape.large)
                            .clickable(budgetPress, null, role = Role.Button) { navigate(HomeSection.Budget) }
                            .padding(14.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("今日还可花", color = p.ink2, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Box(Modifier.clip(PaperShape.pill).background(f.accentSoft).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                Text(
                                    if (budgetAmounts != null) "剩 ${budgetAmounts.daysLeft} 天" else "未设预算",
                                    color = f.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                )
                            }
                        }

                        val pct = if (activeBudget != null && budgetAmounts != null && activeBudget.total > 0L) {
                            ((budgetAmounts.net * 100L) / activeBudget.total).toInt().coerceIn(0, 100)
                        } else 0
                        val reduced = reducedMotion()
                        val ringProgress = remember { Animatable(if (reduced) pct / 100f else 0f) }
                        val ringSpec = paperTween<Float>(540, easing = PaperMotion.Ease)
                        LaunchedEffect(pct, ringSpec) { ringProgress.animateTo(pct / 100f, ringSpec) }
                        Box(Modifier.padding(vertical = 10.dp).size(84.dp).align(Alignment.CenterHorizontally), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.fillMaxSize()) {
                                val sw = 8.dp.toPx()
                                val inset = sw / 2f
                                val arc = Size(size.width - sw, size.height - sw)
                                drawArc(p.line, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(sw))
                                drawArc(
                                    if (budgetAmounts?.status == BudgetStatus.OVER) f.expense else f.accent,
                                    -90f,
                                    360f * ringProgress.value,
                                    false,
                                    Offset(inset, inset),
                                    arc,
                                    style = Stroke(sw, cap = StrokeCap.Round),
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("$pct%", color = p.ink, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                                Text("月已用", color = p.ink3, fontSize = 9.5.sp)
                            }
                        }

                        Column {
                            val remain = budgetAmounts?.daily ?: budgetAmounts?.remaining
                            Text(
                                remain?.let(Money::display) ?: "点此设置预算",
                                color = if (remain != null && remain < 0) f.expense else f.accent,
                                fontSize = if (remain != null) 20.sp else 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                activeBudget?.let { "月总预算 ${Money.display(it.total)}" } ?: "按日动态分摊额度",
                                color = p.ink3, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Column(Modifier.weight(0.94f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val billsPress = remember { MutableInteractionSource() }
                        Column(
                            Modifier.fillMaxWidth().weight(1f)
                                .fusionPressScale(billsPress)
                                .clip(PaperShape.large)
                                .background(f.glass)
                                .border(1.dp, f.glassBorder, PaperShape.large)
                                .clickable(billsPress, null, role = Role.Button, onClick = openBills)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("${today.monthValue}月净支出", color = p.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                Money.display(totals.net),
                                color = f.expense, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (totals.refunded > 0) "退款抵扣 ${Money.display(totals.refunded)}" else "本月无退款抵扣",
                                color = f.income, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val plansPress = remember { MutableInteractionSource() }
                        Column(
                            Modifier.fillMaxWidth().weight(1f)
                                .fusionPressScale(plansPress)
                                .clip(PaperShape.large)
                                .background(f.glass)
                                .border(1.dp, f.glassBorder, PaperShape.large)
                                .clickable(plansPress, null, role = Role.Button, onClick = openPlans)
                                .padding(14.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("计划脉冲", color = p.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                Icon(painterResource(R.drawable.ic_fn_plans), null, Modifier.size(14.dp), tint = f.accent)
                            }
                            PlanData(agenda) { items ->
                                val pending = items.count { it.state == PlanDao.State.PENDING }
                                val overdue = items.count { it.day < today.toEpochDay() && it.state == PlanDao.State.PENDING }
                                Text("$pending 项待办", color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(
                                    if (overdue > 0) "$overdue 项往日遗留" else "今日节奏良好",
                                    color = if (overdue > 0) f.warn else p.ink3,
                                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                )
                            }
                        }
                    }
                }

                val sortedCats = remember(totals) { totals.categories.entries.sortedByDescending { it.value } }
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("分类热力带", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("本月收入 ${Money.display(totals.income)}", color = f.income, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "管理",
                            color = f.accent,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable(role = Role.Button, onClick = categories),
                        )
                    }
                }

                if (sortedCats.isEmpty()) {
                    FusionCard(Modifier.fusionStagger(2)) {
                        Text("本月暂无分类支出", color = p.ink2, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text("点右下角加号记一笔，分类热力带将按净支出自动排序。", color = p.ink3, fontSize = 12.sp)
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().fusionStagger(2).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        sortedCats.forEach { (catId, net) ->
                            val cat = data.category(catId)
                            val tint = categoryColor(cat)
                            val tilePress = remember(catId) { MutableInteractionSource() }
                            Column(
                                Modifier.width(108.dp)
                                    .fusionPressScale(tilePress)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(f.glass)
                                    .border(1.dp, f.glassBorder, RoundedCornerShape(20.dp))
                                    .clickable(tilePress, null, role = Role.Button) { showCategory(catId) }
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    FusionIconBadge(categoryIcon(cat), tint, boxSize = 30.dp, iconSize = 15.dp, radius = 10.dp)
                                    Text("筛选", color = p.ink3, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Text(cat.name, color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Money.display(net), color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}
