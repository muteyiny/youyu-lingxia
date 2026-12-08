package local.youyu.xiaozhang.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.launch
import java.time.*
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Revision

@Composable private fun MovementAccount(label: String, options: List<Pair<String, String>>, selected: String?, set: (String) -> Unit) =
    Pick<String?>(label, options, selected) { it?.let(set) }

@Composable private fun FlowAccountTile(
    label: String,
    accountName: String,
    subText: String,
    subColor: Color,
    previewText: String?,
    previewColor: Color,
    options: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = paperColors
    val f = fusionColors
    var open by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth()
                .fusionPressScale(press, 0.96f)
                .clip(RoundedCornerShape(16.dp))
                .background(f.glassStrong)
                .border(1.dp, f.glassBorder, RoundedCornerShape(16.dp))
                .clickable(press, null, enabled = options.isNotEmpty(), role = Role.DropdownList) { open = true }
                .semantics { contentDescription = label }
                .padding(horizontal = 11.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = p.ink3, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                Icon(painterResource(R.drawable.ic_fn_chev_down), null, Modifier.size(11.dp), tint = p.ink3)
            }
            Text(accountName, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subText, color = subColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (previewText != null) {
                Box(
                    Modifier.padding(top = 3.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(f.glassSubtle)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(previewText, color = previewColor, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        DropdownMenu(open, { open = false }, containerColor = p.paper) {
            options.forEach { (id, text) ->
                DropdownMenuItem(
                    text = { Text(text, color = p.ink, fontSize = 13.5.sp) },
                    onClick = { onSelect(id); open = false },
                )
            }
        }
    }
}

@Composable internal fun ColumnScope.MovementForm(
    model: LedgerModel,
    data: LedgerView,
    id: String,
    old: Revision?,
    type: Direction,
    originalId: String?,
    defaultBook: String,
    embeddedHeader: Boolean = false,
    close: () -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val scope = rememberCoroutineScope()
    val reduced = reducedMotion()
    val source = data.entries.find { type == Direction.REFUND && it.ticketId == originalId }
    val expected = rememberSaveable { old?.version ?: 0 }
    var book by rememberSaveable { mutableStateOf(old?.bookId ?: source?.bookId ?: defaultBook) }
    var original by rememberSaveable { mutableStateOf(old?.originalId ?: originalId.takeIf { type == Direction.REFUND }) }
    var category by rememberSaveable { mutableStateOf(old?.categoryId ?: source?.categoryId) }
    var first by rememberSaveable { mutableStateOf(old?.accountId ?: source?.accountId) }
    var other by rememberSaveable { mutableStateOf(old?.otherAccountId ?: originalId.takeIf { type == Direction.REPAYMENT }) }
    var amount by rememberSaveable { mutableStateOf(old?.let { Money.decimal(it.cents) }.orEmpty()) }
    var fee by rememberSaveable { mutableStateOf(old?.feeCents?.takeIf { it > 0 }?.let(Money::decimal).orEmpty()) }
    var day by rememberSaveable { mutableStateOf(old?.day ?: LocalDate.now().toString()) }
    var merchant by rememberSaveable { mutableStateOf(old?.merchant ?: source?.merchant.orEmpty()) }
    var memo by rememberSaveable { mutableStateOf(old?.memo.orEmpty()) }
    var origPickerOpen by rememberSaveable { mutableStateOf(false) }
    var detailsOpen by rememberSaveable { mutableStateOf(old != null) }
    var duesExpanded by rememberSaveable { mutableStateOf(old != null) }
    var refundAccMenu by remember { mutableStateOf(false) }
    val bridgeSpin = remember { Animatable(0f) }
    val spinSpec = paperTween<Float>(280, easing = PaperMotion.Overshoot)

    val refund = type == Direction.REFUND
    val repay = type == Direction.REPAYMENT
    val previous = data.allocations.filter { it.ticketId == id }
    val dues = data.dues(excluding = id).filter {
        it.remaining > 0 && (
            repay && other != null && it.purchase.accountId == other ||
                refund && original != null && it.purchase.ticketId == original
            )
    }
    val sameReceipt = old != null && old.originalId == original && old.accountId == first && Money.preview(amount) == old.cents
    var assign by rememberSaveable(other, original, if (refund) first else null, if (refund) amount else null) {
        mutableStateOf(if (refund) sameReceipt && previous.isNotEmpty() else if (old != null) previous.isNotEmpty() else repay)
    }
    var explicitAmounts by rememberSaveable(other) { mutableStateOf(old != null) }
    val totalMode = repay && dues.isNotEmpty() && !explicitAmounts
    var manual by rememberSaveable(other, original) { mutableStateOf(false) }
    var edits by rememberSaveable(other, original, amount, fee, totalMode) { mutableStateOf(hashMapOf<String, String>()) }
    val cents = Money.preview(amount) ?: 0L
    val feesPreview = Money.preview(fee) ?: 0L
    val seed = if (old != null && old.cents == cents && old.feeCents == feesPreview && old.otherAccountId == other && old.originalId == original && previous.isNotEmpty()) previous
    else if (totalMode) distributePayment(dues, cents) else distribute(dues, cents, feesPreview)
    val suggested = seed.associateBy { it.key }
    fun value(d: DueTerm, fees: Boolean): String {
        val row = suggested[d.term.key]
        val fallback = if (fees) row?.fee else row?.principal
        return edits[d.term.ticketId + "/" + d.term.number + "/" + fees] ?: Money.decimal(fallback ?: 0L)
    }
    fun update(d: DueTerm, fees: Boolean, v: String) {
        edits = HashMap(edits).apply { put(d.term.ticketId + "/" + d.term.number + "/" + fees, v) }
    }

    val assetAccounts = remember(data.accounts) { data.accounts.filterNot { it.isCredit } }
    val creditAccounts = remember(data.accounts) { data.accounts.filter { it.isCredit } }
    val firstOptions = data.accounts.filter { refund || !it.isCredit }.map { it.id to data.accountCaption(it) }
    val secondOptions = data.accounts.filter { it.isCredit == repay }.map { it.id to data.accountCaption(it) }

    // 退款新建时自动补选默认支出分类（避免用户只填金额与账户就保存时被卡住）
    val refundCategories = remember(data.categories, book, old?.categoryId, original) {
        val inherited = if (refund) data.entries.find { it.ticketId == original }?.categoryId else null
        data.categoryChoices(book, Direction.EXPENSE, old?.categoryId, inherited)
    }
    LaunchedEffect(refund, book, original, refundCategories) {
        if (refund && (category == null || refundCategories.none { it.id == category })) {
            category = refundCategories.firstOrNull()?.id
        }
    }

    // 新建还款时仅预选唯一的资金账户或信用账户（多卡绝不猜测）
    LaunchedEffect(repay, assetAccounts, creditAccounts) {
        if (repay && old == null) {
            if (first == null && assetAccounts.size == 1) first = assetAccounts.first().id
            if (other == null && creditAccounts.size == 1) other = creditAccounts.first().id
        }
    }

    val purchases = remember(data.entries, original) {
        if (!refund) emptyList()
        else data.entries
            .filter { (it.type == Direction.EXPENSE && it.deletedAt == null) || it.ticketId == original }
            .sortedByDescending { it.occurredAt }
    }
    val linkedPurchase = purchases.find { it.ticketId == original }
    val refundableRest = linkedPurchase?.let { data.refundableCents(it, id) }
    val overRefund = refund && linkedPurchase != null && linkedPurchase.deletedAt == null &&
        linkedPurchase.type == Direction.EXPENSE && refundableRest != null && cents > refundableRest

    val title = if (old != null) "更正" + type.title else when (type) {
        Direction.REFUND -> "登记退款"
        Direction.TRANSFER -> "自有账户转账"
        else -> "偿还本金"
    }

    fun submitMovement() {
        model.run({
            val date = budgetDay(day)
            val at = if (old?.day == day) old.occurredAt else date.atTime(LocalTime.now()).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val splits = if (!assign) emptyList() else dues.mapNotNull { d ->
                val pr = Money.parse(value(d, false).ifBlank { "0" }, true)
                val fe = if (repay) Money.parse(value(d, true).ifBlank { "0" }, true) else 0L
                if (pr + fe == 0L) null else share(d.term.key, pr, fe)
            }
            val fees = if (totalMode) splits.sumOf { it.fee } else if (repay && fee.isNotBlank()) Money.parse(fee, true) else 0L
            val paid = Money.parse(amount, repay && fees > 0)
            val principal = if (totalMode) paid - fees else paid
            model.store.save(
                id, expected,
                Draft(
                    book, type,
                    if (refund || fees > 0) requireNotNull(category) { "请选择分类" } else null,
                    first, principal, at, date, merchant, memo, old?.mediaId, original, other, fees,
                ),
                shares = splits,
            )
        }) { close() }
    }

    fun triggerBridgeSpin() {
        if (reduced) return
        scope.launch {
            bridgeSpin.snapTo(0f)
            bridgeSpin.animateTo(360f, spinSpec)
        }
    }

    if (!embeddedHeader) {
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(title, color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                if (repay) {
                    Box(Modifier.clip(PaperShape.pill).background(f.accentSoft).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("不重复计支出", color = f.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
            PaperButton(
                if (repay) "确认还款" else "保存" + type.title,
                ::submitMovement,
                tone = ButtonTone.Primary,
                small = true,
                enabled = !model.busy && !overRefund,
            )
            CloseButton(close, !model.busy)
        }
    }

    Column(
        Modifier.fillMaxWidth()
            .weight(1f, fill = !embeddedHeader)
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = if (embeddedHeader) 6.dp else 0.dp, bottom = if (embeddedHeader) 12.dp else 28.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        // ==================== 1. 全新「退款」前端 ====================
        if (refund) {
            val accObj = data.account(first)
            val accBal = accObj?.let { data.balances[it.id] }
            val refundAmountLabel = "金额（元）"
            // 1.1 大字退款金额玻璃卡 + 一键全额退款 + 到账账户胶囊
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(f.glassStrong)
                    .border(1.dp, if (overRefund) f.expense.copy(alpha = 0.7f) else f.glassBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("实际退款金额", color = p.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        if (linkedPurchase != null && refundableRest != null && refundableRest > 0L && linkedPurchase.deletedAt == null) {
                            val fullPress = remember { MutableInteractionSource() }
                            Box(
                                Modifier.fusionPressScale(fullPress, 0.94f)
                                    .clip(PaperShape.pill)
                                    .background(f.income.copy(alpha = 0.13f))
                                    .clickable(fullPress, null, role = Role.Button) { amount = Money.decimal(refundableRest) }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            ) {
                                Text("一键全退 ${Money.display(refundableRest)}", color = f.income, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Box {
                        val accPress = remember { MutableInteractionSource() }
                        Row(
                            Modifier.fusionPressScale(accPress, 0.95f)
                                .clip(PaperShape.pill)
                                .background(if (accObj != null) f.accentSoft else f.glassSubtle)
                                .border(1.dp, if (accObj != null) f.accent.copy(alpha = 0.28f) else f.glassBorder, PaperShape.pill)
                                .clickable(accPress, null, enabled = firstOptions.isNotEmpty(), role = Role.DropdownList) { refundAccMenu = true }
                                .semantics { contentDescription = "实际到账账户" }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(accObj?.name ?: "选到账账户", color = if (accObj != null) f.accent else p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Icon(painterResource(R.drawable.ic_fn_chev_down), null, Modifier.size(12.dp), tint = if (accObj != null) f.accent else p.ink3)
                        }
                        DropdownMenu(refundAccMenu, { refundAccMenu = false }, containerColor = p.paper) {
                            firstOptions.forEach { (accId, caption) ->
                                DropdownMenuItem(
                                    text = { Text(caption, color = p.ink, fontSize = 13.5.sp) },
                                    onClick = { first = accId; refundAccMenu = false },
                                )
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("+¥", color = if (overRefund) f.expense else f.income, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                    Box(Modifier.weight(1f)) {
                        if (amount.isEmpty()) Text("0.00", color = p.ink4, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                        BasicTextField(
                            value = amount,
                            onValueChange = { amount = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = TextStyle(
                                color = if (overRefund) f.expense else f.income,
                                fontSize = 27.sp,
                                fontWeight = FontWeight.ExtraBold,
                            ),
                            cursorBrush = SolidColor(f.accent),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = refundAmountLabel },
                        )
                    }
                }
            }

            // 1.2 可视化「关联原支出」卡片选择器
            FusionCard(strong = true, padding = PaddingValues(13.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("关联原支出（精准冲减净支出与预算）", color = p.ink2, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    val togglePress = remember { MutableInteractionSource() }
                    Box(
                        Modifier.fusionPressScale(togglePress, 0.94f)
                            .clip(PaperShape.pill)
                            .background(f.glassSubtle)
                            .border(1.dp, f.glassBorder, PaperShape.pill)
                            .clickable(togglePress, null, role = Role.Button) { origPickerOpen = !origPickerOpen }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                    ) {
                        Text(
                            if (origPickerOpen) "收起列表" else if (linkedPurchase != null) "更换原单" else "选择原单",
                            color = f.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (linkedPurchase != null) {
                    val catObj = linkedPurchase.categoryId?.let(data::category)
                    val rest = refundableRest ?: 0L
                    val ratio by animateFloatAsState(
                        targetValue = if (rest > 0L) (cents.toFloat() / rest.toFloat()).coerceIn(0f, 1f) else 0f,
                        animationSpec = paperTween(220),
                        label = "refundProgress",
                    )
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FusionIconBadge(
                            icon = if (catObj != null) categoryIcon(catObj) else R.drawable.ic_fn_expense_other,
                            tint = if (catObj != null) categoryColor(catObj) else f.accent,
                            boxSize = 34.dp, iconSize = 17.dp, radius = 11.dp,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${data.billName(linkedPurchase)} · ${linkedPurchase.day}",
                                color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "原付 ${Money.display(linkedPurchase.cents)} · 剩余可退 ${Money.display(rest)}",
                                color = if (overRefund) f.expense else p.ink3,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (old == null) {
                            Text(
                                "解绑",
                                color = p.ink3, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(PaperShape.pill).clickable(role = Role.Button) { original = null }.padding(horizontal = 7.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(5.dp).clip(PaperShape.pill).background(p.line)) {
                        Box(
                            Modifier.fillMaxHeight().fillMaxWidth(if (overRefund) 1f else ratio)
                                .clip(PaperShape.pill)
                                .background(
                                    if (overRefund) Brush.horizontalGradient(listOf(f.expense, Color(0xFFFB7185)))
                                    else Brush.horizontalGradient(listOf(f.income, Color(0xFF34D399)))
                                )
                        )
                    }
                    if (linkedPurchase.deletedAt != null || linkedPurchase.type != Direction.EXPENSE) {
                        Note("原支出已失效，保留实际到账及关联供核对。")
                    } else if (overRefund) {
                        Text("累计退款超过原单可退金额，请修改金额或取消原单关联。", color = f.expense, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    val emptyPress = remember { MutableInteractionSource() }
                    Row(
                        Modifier.fillMaxWidth()
                            .fusionPressScale(emptyPress, 0.98f)
                            .clip(RoundedCornerShape(13.dp))
                            .background(f.glassSubtle)
                            .border(1.dp, p.line, RoundedCornerShape(13.dp))
                            .clickable(emptyPress, null, role = Role.Button) { origPickerOpen = !origPickerOpen }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            if (purchases.isEmpty()) "暂无可关联的支出记录，将登记为独立退款" else "当前为独立退款 · 点此关联原支出账单",
                            color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
                        )
                        if (purchases.isNotEmpty()) {
                            Icon(painterResource(R.drawable.ic_fn_chev_right), null, Modifier.size(14.dp), tint = p.ink3)
                        }
                    }
                }

                AnimatedVisibility(
                    visible = origPickerOpen,
                    enter = expandVertically(paperTween(220)) + fadeIn(paperTween(180)),
                    exit = shrinkVertically(paperTween(180)) + fadeOut(paperTween(140)),
                ) {
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HorizontalDivider(color = p.line)
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (original == null) f.accentSoft else f.glassSubtle)
                                .border(1.dp, if (original == null) f.accent.copy(alpha = 0.35f) else p.line, RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button) { original = null; origPickerOpen = false }
                                .padding(horizontal = 11.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("待关联（独立退款）", color = if (original == null) f.accent else p.ink2, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                            if (original == null) Text("已选", color = f.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                        purchases.take(15).forEach { item ->
                            val itemCat = item.categoryId?.let(data::category)
                            val itemRest = data.refundableCents(item, id)
                            val active = item.ticketId == original
                            Row(
                                Modifier.fillMaxWidth()
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(if (active) f.accentSoft else f.glassSubtle)
                                    .border(1.dp, if (active) f.accent.copy(alpha = 0.45f) else p.line, RoundedCornerShape(13.dp))
                                    .clickable(role = Role.Button) {
                                        original = item.ticketId
                                        if (old == null) {
                                            book = item.bookId
                                            category = item.categoryId
                                            if (merchant.isBlank()) merchant = item.merchant
                                            if (first == null && item.accountId != null) first = item.accountId
                                            if (amount.isBlank() && itemRest > 0L) amount = Money.decimal(itemRest)
                                        }
                                        origPickerOpen = false
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(9.dp),
                            ) {
                                FusionIconBadge(
                                    icon = if (itemCat != null) categoryIcon(itemCat) else R.drawable.ic_fn_expense_other,
                                    tint = if (itemCat != null) categoryColor(itemCat) else f.accent,
                                    boxSize = 30.dp, iconSize = 15.dp, radius = 9.dp,
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(data.billName(item), color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${item.day} · ${data.book(item.bookId).name}", color = p.ink3, fontSize = 10.5.sp)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(Money.display(item.cents), color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
                                    Text("可退 ${Money.display(itemRest)}", color = f.income, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }

            // 1.3 到账余额变动预告条 + 折叠详情开关
            val previewCopy = when {
                accObj == null -> "请选择实际到账账户以更新余额"
                cents <= 0L -> "到账账户：${accObj.name} · 请输入退款金额"
                accBal == null -> "${accObj.name} · 余额待完善"
                accObj.isCredit -> "${accObj.name} · 退后欠款预计 ${if (accBal - cents > 0L) Money.display(accBal - cents) else "已结清/溢缴"}"
                else -> "${accObj.name} · 到账后预计余 ${Money.display(accBal + cents)}"
            }
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(f.glassSubtle)
                    .border(1.dp, p.line, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(previewCopy, color = p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detPress = remember { MutableInteractionSource() }
                Text(
                    if (detailsOpen) "收起详情 ▴" else "账本/分类/备注 ▾",
                    color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fusionPressScale(detPress, 0.94f)
                        .clickable(detPress, null, role = Role.Button) { detailsOpen = !detailsOpen }
                        .padding(start = 8.dp),
                )
            }
        }

        // ==================== 2. 全新「还款」前端 ====================
        if (repay) {
            val fromAcc = data.account(first)
            val toAcc = data.account(other)
            val fromBal = fromAcc?.let { data.balances[it.id] }
            val toDebt = toAcc?.let { data.balances[it.id] }
            val fromPreview = when {
                fromAcc == null || cents <= 0L -> null
                fromBal == null -> "余额待完善"
                else -> "还后余 ${Money.display(fromBal - cents)}"
            }
            val toPreview = when {
                toAcc == null || cents <= 0L -> null
                toDebt == null -> "欠款待完善"
                toDebt - cents == 0L -> "✓ 本次已结清"
                toDebt - cents > 0L -> "还后欠 ${Money.display(toDebt - cents)}"
                else -> "溢缴 ${Money.display(cents - toDebt)}"
            }
            val toPreviewColor = if (toDebt != null && cents > 0L && toDebt - cents <= 0L) f.income else p.ink2

            // 2.1 双卡资金流向桥接（含还后实时试算）
            FusionCard(strong = true, padding = PaddingValues(11.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowAccountTile(
                        label = "付款账户",
                        accountName = fromAcc?.name ?: "点此选择",
                        subText = when {
                            fromAcc == null -> if (firstOptions.isEmpty()) "请先添资金卡" else "选择扣款账户"
                            fromBal == null -> "余额待完善"
                            else -> "余 ${Money.display(fromBal)}"
                        },
                        subColor = if (fromBal != null) f.income else p.ink3,
                        previewText = fromPreview,
                        previewColor = p.ink2,
                        options = firstOptions,
                        onSelect = { first = it; triggerBridgeSpin() },
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.size(30.dp)
                            .graphicsLayer { rotationZ = bridgeSpin.value }
                            .clip(CircleShape)
                            .background(Brush.linearGradient(listOf(f.accent, f.accent2))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_fn_transfer), null, Modifier.size(14.dp), tint = Color.White)
                    }
                    FlowAccountTile(
                        label = "待还信用账户",
                        accountName = toAcc?.name ?: "点此选择",
                        subText = when {
                            toAcc == null -> if (secondOptions.isEmpty()) "请先添信用卡" else "选择还款账户"
                            toDebt == null -> "欠款待完善"
                            toDebt <= 0L -> "无欠款"
                            else -> "欠 ${Money.display(toDebt)}"
                        },
                        subColor = if (toDebt != null && toDebt > 0L) f.expense else p.ink3,
                        previewText = toPreview,
                        previewColor = toPreviewColor,
                        options = secondOptions,
                        onSelect = { other = it; triggerBridgeSpin() },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // 2.2 偿还本金大字号录入卡 + 本期应还 / 一键还清双快捷胶囊
            val amountLabel = if (totalMode) "实际支付（元）" else "还款本金（元）"
            val earliestDue = dues.firstOrNull()?.remaining?.takeIf { it > 0L }
            FusionCard(strong = true, padding = PaddingValues(14.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(amountLabel, color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        if (embeddedHeader) {
                            Box(Modifier.clip(PaperShape.pill).background(f.accentSoft).padding(horizontal = 7.dp, vertical = 2.dp)) {
                                Text("不重复计支出", color = f.accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (earliestDue != null && earliestDue != toDebt) {
                            val duePress = remember { MutableInteractionSource() }
                            Box(
                                Modifier.fusionPressScale(duePress, 0.94f)
                                    .clip(PaperShape.pill)
                                    .background(f.glassSubtle)
                                    .border(1.dp, f.glassBorder, PaperShape.pill)
                                    .clickable(duePress, null, role = Role.Button) { amount = Money.decimal(earliestDue) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("本期 ${Money.display(earliestDue)}", color = p.ink2, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (toDebt != null && toDebt > 0L) {
                            val fullPress = remember { MutableInteractionSource() }
                            Box(
                                Modifier.fusionPressScale(fullPress, 0.94f)
                                    .clip(PaperShape.pill)
                                    .background(f.accentSoft)
                                    .clickable(fullPress, null, role = Role.Button) { amount = Money.decimal(toDebt) }
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            ) {
                                Text("一键还清 ${Money.display(toDebt)}", color = f.accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("¥", color = p.ink2, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Box(Modifier.weight(1f)) {
                        if (amount.isEmpty()) Text("0.00", color = p.ink4, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                        BasicTextField(
                            value = amount,
                            onValueChange = { amount = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = TextStyle(color = p.ink, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold),
                            cursorBrush = SolidColor(f.accent),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = amountLabel },
                        )
                    }
                }
                HorizontalDivider(color = f.accent.copy(alpha = 0.45f), thickness = 1.5.dp)
                Text("本金同时减少付款余额和信用欠款，超出欠款的部分计入溢缴款。", color = p.ink3, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }

        // ==================== 3. 自有账户转账 ====================
        if (!refund && !repay) {
            val amountLabel = "金额（元）"
            FusionCard(strong = true, padding = PaddingValues(14.dp)) {
                Text(amountLabel, color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                PaperInput(amountLabel, amount, "0.00", { amount = it }, KeyboardType.Decimal)
                MovementAccount("转出账户", firstOptions, first) { first = it }
                MovementAccount("转入账户", secondOptions, other) { other = it }
            }
        }

        if (firstOptions.isEmpty() || (!refund && secondOptions.isEmpty())) {
            Note("请先到首页总览卡右上角添加所需的资金或信用账户。")
        }

        // ==================== 4. 分期期次分配（紧凑折叠） ====================
        if (dues.isNotEmpty()) {
            val firstDue = dues.first()
            FusionCard(strong = true, padding = PaddingValues(13.dp)) {
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { duesExpanded = !duesExpanded },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (refund) "分期本金冲减 · ${if (assign) "已确认冲减" else "待核对"}"
                        else "分期分配 · ${if (assign) "先还最早到期（第 ${firstDue.term.number} 期）" else "暂不分配"}",
                        color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                    )
                    Text(if (duesExpanded) "收起 ▴" else "调整 ▾", color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
                AnimatedVisibility(
                    visible = duesExpanded,
                    enter = expandVertically(paperTween(200)) + fadeIn(paperTween(160)),
                    exit = shrinkVertically(paperTween(180)) + fadeOut(paperTween(140)),
                ) {
                    Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (repay) {
                            Text(
                                if (totalMode) "切换为：分别填本金与费用" else "切换为：按实付总额分配",
                                color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable(role = Role.Button) { explicitAmounts = !explicitAmounts; amount = ""; fee = "" },
                            )
                        }
                        if (totalMode && assign && dues.any { (Money.preview(value(it, true)) ?: 0) > 0 }) {
                            Pick("费用分类", data.categoryChoices(book, Direction.EXPENSE, old?.categoryId).map { it.id to it.name }, category) { category = it }
                        }
                        PaperButton(
                            if (refund) (if (assign) "已确认机构冲减 · 取消确认" else "机构已确认冲减本金")
                            else if (assign) "先还最早到期 · 改为待核对" else "待核对 · 分配到期次",
                            { assign = !assign },
                            tone = ButtonTone.Ghost,
                            small = true,
                        )
                        if (assign) {
                            GhostButton({ manual = !manual }) { Text(if (manual) "收起逐期调整" else "按实际账单调整") }
                            for (d in dues) {
                                val row = suggested[d.term.key]
                                if (!manual && row == null && edits.isEmpty()) continue
                                Note(data.billName(d.purchase) + " · 第 ${d.term.number} 期 · 到期 " + d.term.dueDate)
                                if (manual) {
                                    Field("第 ${d.term.number} 期本金", value(d, false), { update(d, false, it) }, KeyboardType.Decimal)
                                    if (repay && d.feeLeft > 0) Field("第 ${d.term.number} 期费用", value(d, true), { update(d, true, it) }, KeyboardType.Decimal)
                                } else {
                                    Text("本金 ¥" + value(d, false) + " · 费用 ¥" + value(d, true), color = p.ink2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            val allocatedPrincipal = dues.sumOf { Money.preview(value(it, false)) ?: 0L }
                            val allocatedFees = if (repay) dues.sumOf { Money.preview(value(it, true)) ?: 0L } else 0L
                            val unassigned = cents + (if (totalMode) 0L else feesPreview) - allocatedPrincipal - allocatedFees
                            Note("分配合计 · 本金 " + Money.display(allocatedPrincipal) + " · 费用 " + Money.display(allocatedFees))
                            if (unassigned > 0) Note("未分配 · 待核对 " + Money.display(unassigned))
                            if (unassigned < 0) Text("期次分配超过本笔金额", color = f.expense, fontSize = 12.5.sp)
                        } else {
                            Note("保留实际资金变动，分期归属待核对。")
                        }
                    }
                }
            }
        }

        // ==================== 5. 手续费 / 账本 / 分类 / 日期 / 备注折叠卡 ====================
        if (repay) {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(f.glassSubtle)
                    .border(1.dp, p.line, RoundedCornerShape(14.dp))
                    .clickable(role = Role.Button) { detailsOpen = !detailsOpen }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("手续费 / 利息、账本、日期与备注（选填）", color = p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Text(if (detailsOpen) "收起 ▴" else "展开 ▾", color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }

        AnimatedVisibility(
            visible = detailsOpen || (!refund && !repay),
            enter = expandVertically(paperTween(220)) + fadeIn(paperTween(180)),
            exit = shrinkVertically(paperTween(180)) + fadeOut(paperTween(140)),
        ) {
            FusionCard(strong = true, padding = PaddingValues(14.dp)) {
                Text(if (repay) "费用、账本、日期与备注" else "账本、日期与备注", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (repay && !totalMode) Field("手续费或利息（元，可选）", fee, { fee = it }, KeyboardType.Decimal)
                Pick("账本", data.books.map { it.id to it.name }, book) { book = it; category = null }
                val needsCategory = refund || (repay && fee.isNotBlank() && fee.toBigDecimalOrNull()?.signum() != 0)
                if (needsCategory) {
                    Pick(if (refund) "退款分类" else "费用分类", refundCategories.map { it.id to it.name }, category) { category = it }
                }
                Field("日期（YYYY-MM-DD）", day, { day = it })
                Field("商家或来源", merchant, { merchant = it })
                Field("备注", memo, { memo = it })
            }
        }
    }

    if (embeddedHeader) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
            val btnLabel = when {
                overRefund -> "超出可退额度 · 请调整金额"
                repay -> if (cents > 0L) "确认还款 ${Money.display(cents)}" else "确认还款"
                refund -> if (cents > 0L) "保存退款 ${Money.display(cents)}" else "保存退款"
                else -> "保存" + type.title
            }
            PaperButton(
                btnLabel,
                ::submitMovement,
                Modifier.fillMaxWidth(),
                tone = ButtonTone.Primary,
                enabled = !model.busy && !overRefund,
            )
        }
    }
}
