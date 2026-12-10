package local.youyu.xiaozhang.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.*
import java.time.format.DateTimeParseException
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.*

@Composable internal fun Field(label: String,value: String,set: (String)->Unit,keyboard: KeyboardType=KeyboardType.Text) =
    PaperField(label,value,set,keyboardOptions=KeyboardOptions(keyboardType=keyboard))

/** 下拉选择框（无障碍按「字段名 · 当前值」识别）。 */
@Composable internal fun <T> Pick(title: String,options: List<Pair<T,String>>,selected: T,set: (T)->Unit) {
    val p = paperColors
    val f = fusionColors
    var menu by remember { mutableStateOf(false) }
    val value = options.find { it.first == selected }?.second ?: "请选择"
    Column(Modifier.fillMaxWidth()) {
        FieldLabel(title)
        Box {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    .clip(PaperShape.field)
                    .background(f.glassStrong)
                    .border(1.dp, f.glassBorder, PaperShape.field)
                    .clickable(role = Role.Button) { menu = true }
                    .clearAndSetSemantics { text = AnnotatedString("$title · $value"); role = Role.Button; onClick { menu = true; true } }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(value, Modifier.weight(1f), color = if (options.any { it.first == selected }) p.ink else p.ink4, fontSize = 14.sp, lineHeight = 20.sp)
                Icon(painterResource(R.drawable.ic_fn_chev_down), null, Modifier.size(18.dp), tint = p.ink3)
            }
            DropdownMenu(menu, { menu = false }, containerColor = p.paper) {
                options.forEach { (itemValue, label) ->
                    DropdownMenuItem(text = { Text(label, color = p.ink, fontSize = 14.sp) }, onClick = { menu = false; set(itemValue) })
                }
            }
        }
    }
}

@Composable internal fun Save(model: LedgerModel,label: String="保存",action: ()->Unit) =
    PaperButton(label,action,Modifier.fillMaxWidth(),tone=ButtonTone.Primary,enabled=!model.busy)

@Composable internal fun CloseButton(close: ()->Unit,enabled: Boolean=true) =
    PaperButton("关闭",close,tone=ButtonTone.Ghost,small=true,enabled=enabled,icon=R.drawable.ic_fn_close)

@Composable internal fun ColumnScope.EditorSheet(title: String, close: ()->Unit, closeEnabled: Boolean, footer: @Composable ()->Unit,
    content: @Composable ColumnScope.()->Unit) {
    val p = paperColors
    val f = fusionColors
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = p.ink, fontSize = 17.5.sp, fontWeight = FontWeight.ExtraBold)
        val closePress = remember { MutableInteractionSource() }
        Box(
            Modifier.size(32.dp)
                .fusionPressScale(closePress, 0.92f)
                .clip(CircleShape)
                .background(f.glassStrong)
                .border(1.dp, f.glassBorder, CircleShape)
                .clickable(closePress, null, enabled = closeEnabled, role = Role.Button, onClick = close)
                .semantics { contentDescription = "关闭" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_fn_close), null, Modifier.size(14.dp), tint = p.ink2)
        }
    }
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) { footer() }
}

@Composable internal fun LocalPicture(model: LedgerModel,id: String?) {
    if(id==null) return
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null,id,model.data) {
        value=withContext(Dispatchers.IO) {
            model.store.dao.media(id)?.jpeg?.let { BitmapFactory.decodeByteArray(it,0,it.size)?.asImageBitmap() }
        }
    }
    image?.let {Image(it,"已保存的图片",Modifier.fillMaxWidth().heightIn(max=200.dp))}
}
@Composable private fun PicturePicker(model: LedgerModel,label: String,change: (ByteArray)->Unit) {
    val resolver=LocalContext.current.contentResolver
    val chooser=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri!=null) model.run({resolver.openInputStream(uri)?.use(Images::import) ?: throw IOException()},change)
    }
    PaperButton(label,{chooser.launch("image/*")},tone=ButtonTone.Ghost,small=true,enabled=!model.busy,icon=local.youyu.xiaozhang.R.drawable.ic_fn_crop)
}
/** 纯整数分加减表达式求值（禁止浮点误差，校验上限）。 */
internal fun evalAbacusCents(expr: String): Long? {
    val clean = expr.trim()
    if (clean.isEmpty() || clean.last() in "+-") return null
    var total = 0L
    var start = 0
    var subtract = false
    while (start < clean.length) {
        val end = clean.indexOfAny(charArrayOf('+', '-'), start).let { if (it < 0) clean.length else it }
        val cents = Money.preview(clean.substring(start, end).removeSuffix(".")) ?: return null
        total = try {
            if (subtract) Math.subtractExact(total, cents) else Math.addExact(total, cents)
        } catch (_: ArithmeticException) {
            return null
        }
        if (end == clean.length) break
        subtract = clean[end] == '-'
        start = end + 1
    }
    return total.takeIf { it in 1L..MAX_CENTS }
}

private fun formatCentsCompact(cents: Long): String {
    val raw = Money.decimal(cents)
    return if (raw.endsWith(".00")) raw.dropLast(3) else raw.trimEnd('0').trimEnd('.')
}

private fun appendAbacusKey(current: String, key: String): String {
    if (key == "BS") return current.dropLast(1)
    if (key == "=") {
        val evaluated = evalAbacusCents(current) ?: return current
        return formatCentsCompact(evaluated)
    }
    if (key == "+" || key == "-") {
        if (current.isEmpty()) return current
        val last = current.last()
        return if (last == '+' || last == '-') current.dropLast(1) + key else current + key
    }
    val seg = current.substringAfterLast('+').substringAfterLast('-')
    if (key == ".") {
        if ('.' in seg) return current
        return if (seg.isEmpty()) current + "0." else current + "."
    }
    // 限制小数位最多 2 位、单段整数最多 9 位
    if ('.' in seg) {
        val frac = seg.substringAfter('.')
        if (frac.length >= 2) return current
    } else if (seg.length >= 9) {
        return current
    }
    if (seg == "0" && key == "0") return current
    return current + key
}

@Composable internal fun ColumnScope.EntryForm(model: LedgerModel,data: LedgerView,id: String,old: Revision?,defaultBook: String,special: (Direction)->Unit,close: ()->Unit) {
    val p = paperColors
    val f = fusionColors
    val instant = reducedMotion()
    val expected = rememberSaveable { old?.version ?: 0 }
    var book by rememberSaveable { mutableStateOf(old?.bookId ?: defaultBook) }
    var type by rememberSaveable { mutableStateOf(old?.direction?.let(Direction::valueOf) ?: Direction.EXPENSE) }
    var category by rememberSaveable { mutableStateOf(old?.categoryId) }
    var preset by rememberSaveable(type, book) { mutableStateOf<ExpenseIcon?>(null) }
    var account by rememberSaveable { mutableStateOf(old?.accountId) }
    var amount by rememberSaveable { mutableStateOf(old?.let { formatCentsCompact(it.cents) } ?: "") }
    var day by rememberSaveable { mutableStateOf(old?.day ?: LocalDate.now().toString()) }
    var merchant by rememberSaveable { mutableStateOf(old?.merchant ?: "") }
    var memo by rememberSaveable { mutableStateOf(old?.memo ?: "") }
    var rememberCategory by rememberSaveable(book, type, merchant) { mutableStateOf(false) }
    var image by remember { mutableStateOf<ByteArray?>(null) }
    var media by rememberSaveable { mutableStateOf(old?.mediaId) }
    var moreOpen by rememberSaveable { mutableStateOf(old != null) }
    var accMenu by remember { mutableStateOf(false) }
    var keyTick by remember { mutableIntStateOf(0) }

    val categories = data.categoryChoices(book, type, old?.categoryId)
    val suggested = if (old == null && type == Direction.EXPENSE) data.merchantCategory(book, merchant) else null
    val expenseChoices = remember(data.categories, book, old?.categoryId) { DraftExpenseChoices(data.categories, book, old?.categoryId) }
    val selectedExpense = if (type != Direction.EXPENSE) null else when {
        preset != null -> expenseChoices.all.firstOrNull { it.name == preset?.title && it.row?.archived != true }
        category != null || suggested != null -> expenseChoices.all.firstOrNull { it.row?.id == (category ?: suggested) }
        else -> expenseChoices.quick.firstOrNull() ?: expenseChoices.all.firstOrNull()
    }
    val chosen = if (type == Direction.EXPENSE) selectedExpense?.row?.id
        else if (category == null) categories.firstOrNull()?.id else category?.takeIf { cid -> categories.any { it.id == cid } }
    val newPreset = selectedExpense?.takeIf { it.row == null }?.icon
    val canRemember = selectedExpense != null && selectedExpense.row?.archived != true && merchant.isNotBlank()

    val validAccounts = remember(data.accounts, type) {
        data.accounts.filter { type == Direction.EXPENSE || !it.isCredit }
    }
    val accountLabel = data.account(account)?.let { selected ->
        if (validAccounts.count { it.name == selected.name } > 1) data.accountCaption(selected) else selected.name
    } ?: "账户待确认"

    val amtPop = remember { Animatable(1f) }
    val amtPopSpec = paperTween<Float>(160, easing = PaperMotion.Pop)
    LaunchedEffect(keyTick) {
        if (keyTick > 0 && !instant) {
            amtPop.snapTo(0.95f)
            amtPop.animateTo(1f, amtPopSpec)
        } else {
            amtPop.snapTo(1f)
        }
    }

    val previewCents = remember(amount) { evalAbacusCents(amount) }
    val hasOp = '+' in amount || '-' in amount
    val amountDisplay = when {
        amount.isEmpty() -> "¥0.00"
        previewCents != null -> Money.display(previewCents)
        else -> "¥$amount"
    }

    fun submitDraft() {
        val bytes = image
        val raw = amount
        model.run({
            val cents = requireNotNull(evalAbacusCents(raw)) { "请填写完整金额，计算结果须大于 0，且整数部分最多 9 位。" }
            val date = try { LocalDate.parse(day) } catch (e: DateTimeParseException) { throw IllegalArgumentException("日期格式应为 YYYY-MM-DD") }
            require(date.year in 1900..9999) { "日期超出支持范围" }
            val zone = ZoneId.systemDefault()
            val at = if (old?.day == day) old.occurredAt else date.atTime(LocalTime.now()).atZone(zone).toInstant().toEpochMilli()
            model.store.atomic {
                val target = newPreset?.let { model.store.resolveExpensePreset(book, it) }
                    ?: requireNotNull(chosen) { "请先选择一个可用分类" }
                val draft = Draft(book, type, target, account, cents, at, date, merchant, memo, media)
                model.store.save(id, expected, draft, bytes)
                if (rememberCategory && canRemember) {
                    require(!model.store.dao.category(target).archived) { "该分类已移除，请重新选择" }
                    model.store.dao.saveMerchantRule(MerchantRule().apply {
                        bookId = book; this.merchant = merchant.trim(); categoryId = target
                    })
                }
            }
        }) { close() }
    }

    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f)) {
            if (old == null) {
                val segSelected = when (type) {
                    Direction.EXPENSE -> 0
                    Direction.INCOME -> 1
                    Direction.REFUND -> 2
                    Direction.REPAYMENT -> 3
                    else -> 0
                }
                SegSwitch(
                    items = listOf("支出", "收入", "退款", "还款"),
                    selected = segSelected,
                    onSelect = { idx ->
                        when (idx) {
                            0 -> { type = Direction.EXPENSE; category = null }
                            1 -> {
                                type = Direction.INCOME; category = null
                                if (data.account(account)?.isCredit == true) account = null
                            }
                            2 -> { type = Direction.REFUND }
                            3 -> { type = Direction.REPAYMENT }
                        }
                    },
                )
            } else {
                SegSwitch(
                    items = Direction.ordinary.map { it.title },
                    selected = type.ordinal,
                    onSelect = { idx ->
                        type = Direction.ordinary[idx]; category = null
                        if (type == Direction.INCOME && data.account(account)?.isCredit == true) account = null
                    },
                )
            }
        }
        val closePress = remember { MutableInteractionSource() }
        Box(
            Modifier.size(34.dp)
                .fusionPressScale(closePress, 0.92f)
                .clip(CircleShape)
                .background(f.glassStrong)
                .border(1.dp, f.glassBorder, CircleShape)
                .clickable(interactionSource = closePress, indication = null, enabled = !model.busy, role = Role.Button, onClick = close)
                .semantics { contentDescription = "关闭" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_fn_close), null, Modifier.size(15.dp), tint = p.ink2)
        }
    }

    val sheetMode = when {
        old != null -> 0
        type == Direction.REFUND -> 1
        type == Direction.REPAYMENT -> 2
        else -> 0
    }
    val modeSlideSpec = paperTween<IntOffset>(200, easing = PaperMotion.Ease)
    val modeFadeIn = paperTween<Float>(180, easing = PaperMotion.Ease)
    val modeFadeOut = paperTween<Float>(110, easing = PaperMotion.Standard)
    AnimatedContent(
        targetState = sheetMode,
        modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
        transitionSpec = {
            if (instant) {
                (fadeIn(modeFadeIn) togetherWith fadeOut(modeFadeOut)).using(null)
            } else {
                val dir = if (targetState >= initialState) 1 else -1
                (slideInHorizontally(modeSlideSpec) { dir * (it / 8) } + fadeIn(modeFadeIn)) togetherWith
                    (slideOutHorizontally(modeSlideSpec) { -dir * (it / 12) } + fadeOut(modeFadeOut))
            }
        },
        label = "plusSheetMode",
    ) { mode ->
        when (mode) {
            1 -> Column(Modifier.fillMaxWidth()) {
                MovementForm(model, data, id, null, Direction.REFUND, null, defaultBook, embeddedHeader = true, close = close)
            }
            2 -> Column(Modifier.fillMaxWidth()) {
                MovementForm(model, data, id, null, Direction.REPAYMENT, null, defaultBook, embeddedHeader = true, close = close)
            }
            else -> Column(Modifier.fillMaxWidth()) {
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(f.glassStrong)
                .border(1.dp, f.glassBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (hasOp) amount else if (amount.isEmpty()) "支持加减，如 32.5+15=" else if (expected == 0) "快速记一笔" else "更正账单金额",
                    color = p.ink3,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = amountDisplay,
                    modifier = Modifier.graphicsLayer { scaleX = amtPop.value; scaleY = amtPop.value },
                    color = if (type == Direction.INCOME) f.income else f.expense,
                    style = PaperType.statNum.copy(fontSize = 28.sp, lineHeight = 32.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box {
                val accPress = remember { MutableInteractionSource() }
                Row(
                    Modifier.fusionPressScale(accPress, 0.95f)
                        .clip(PaperShape.pill)
                        .background(if (account != null) f.accentSoft else f.glassSubtle)
                        .border(1.dp, if (account != null) f.accent.copy(alpha = 0.28f) else f.glassBorder, PaperShape.pill)
                        .clickable(interactionSource = accPress, indication = null, role = Role.Button) { accMenu = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    val rollSpec = paperTween<IntOffset>(180)
                    val rollFade = paperTween<Float>(160)
                    AnimatedContent(
                        targetState = accountLabel,
                        transitionSpec = {
                            if (instant) fadeIn(rollFade) togetherWith fadeOut(rollFade)
                            else (slideInVertically(rollSpec) { it / 2 } + fadeIn(rollFade)) togetherWith
                                (slideOutVertically(rollSpec) { -it / 2 } + fadeOut(rollFade))
                        },
                        label = "draftAccRoll",
                    ) { lbl ->
                        Text(
                            lbl,
                            color = if (account != null) f.accent else p.ink2,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                    Icon(painterResource(R.drawable.ic_fn_chev_down), null, Modifier.size(13.dp), tint = if (account != null) f.accent else p.ink3)
                }
                DropdownMenu(accMenu, { accMenu = false }, containerColor = p.paper) {
                    DropdownMenuItem(
                        text = { Text("账户待确认", color = p.ink, fontSize = 13.5.sp) },
                        onClick = { account = null; accMenu = false },
                    )
                    validAccounts.forEach { acc ->
                        DropdownMenuItem(
                            text = { Text(data.accountCaption(acc), color = p.ink, fontSize = 13.5.sp) },
                            onClick = { account = acc.id; accMenu = false },
                        )
                    }
                }
            }
        }

        if (type == Direction.EXPENSE) key(book) {
            ExpenseDraftPicker(expenseChoices, selectedExpense) { choice ->
                category = choice.row?.id
                preset = choice.icon.takeIf { choice.row == null }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                categories.chunked(5).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { cat ->
                            val active = cat.id == chosen
                            val catPress = remember { MutableInteractionSource() }
                            val catTint = categoryColor(cat)
                            Column(
                                Modifier.weight(1f)
                                    .fusionPressScale(catPress, 0.93f)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(
                                        if (active) Brush.linearGradient(listOf(f.accent, f.accent2))
                                        else Brush.linearGradient(listOf(f.glassSubtle, f.glassSubtle))
                                    )
                                    .border(1.dp, if (active) Color.Transparent else f.glassBorder, RoundedCornerShape(15.dp))
                                    .clickable(interactionSource = catPress, indication = null, role = Role.Button) { category = cat.id }
                                    .padding(vertical = 8.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    painterResource(categoryIcon(cat)), null,
                                    Modifier.size(18.dp),
                                    tint = if (active) Color.White else catTint,
                                )
                                Text(
                                    cat.name,
                                    color = if (active) Color.White else p.ink2,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        repeat(5 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        val moreChevRot by animateFloatAsState(if (moreOpen) 180f else 0f, paperTween(220), label = "moreChevRot")
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 38.dp)
                    .clip(PaperShape.field)
                    .background(f.glassStrong)
                    .border(1.dp, f.glassBorder, PaperShape.field)
                    .padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (merchant.isEmpty()) Text("商家名称（选填）", color = p.ink4, fontSize = 12.5.sp)
                    BasicTextField(
                        value = merchant,
                        onValueChange = { merchant = it },
                        singleLine = true,
                        textStyle = TextStyle(color = p.ink, fontSize = 13.sp),
                        cursorBrush = SolidColor(f.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (type == Direction.EXPENSE) {
                val rulePress = remember { MutableInteractionSource() }
                val ruleActive = rememberCategory && canRemember
                Row(
                    Modifier.heightIn(min = 38.dp)
                        .fusionPressScale(rulePress, 0.95f)
                        .clip(PaperShape.pill)
                        .background(
                            if (ruleActive) Brush.linearGradient(listOf(f.accent, f.accent2))
                            else Brush.linearGradient(listOf(f.glassStrong, f.glassStrong))
                        )
                        .border(1.dp, if (ruleActive) Color.Transparent else f.glassBorder, PaperShape.pill)
                        .clickable(rulePress, null, enabled = canRemember, role = Role.Checkbox) { rememberCategory = !rememberCategory }
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (ruleActive) "✓ 以后也用" else "+ 以后也用",
                        color = if (ruleActive) Color.White else if (canRemember) p.ink2 else p.ink4,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
            val morePress = remember { MutableInteractionSource() }
            Row(
                Modifier.heightIn(min = 38.dp)
                    .fusionPressScale(morePress, 0.95f)
                    .clip(PaperShape.field)
                    .background(if (moreOpen) f.accentSoft else f.glassStrong)
                    .border(1.dp, if (moreOpen) f.accent.copy(alpha = 0.3f) else f.glassBorder, PaperShape.field)
                    .clickable(interactionSource = morePress, indication = null, role = Role.Button) { moreOpen = !moreOpen }
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(if (type == Direction.EXPENSE) "详情" else "更多", color = if (moreOpen) f.accent else p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                Icon(
                    painterResource(R.drawable.ic_fn_chev_down), null,
                    Modifier.size(12.dp).graphicsLayer { rotationZ = moreChevRot },
                    tint = if (moreOpen) f.accent else p.ink3,
                )
            }
        }

        AnimatedVisibility(
            visible = moreOpen,
            enter = expandVertically(paperTween(220)) + fadeIn(paperTween(180)),
            exit = shrinkVertically(paperTween(180)) + fadeOut(paperTween(140)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Pick("账本", data.books.map { it.id to it.name }, book) { book = it; category = null }
                Field("日期（YYYY-MM-DD）", day, { day = it })
                Field("备注", memo, { memo = it })
                if (account == null) Note("未选账户时先计入账本收支，确认账户后再更新余额。")
                if (data.profile.attachments) {
                    if (image == null) LocalPicture(model, media)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PicturePicker(model, if (image == null) "选择账单图片" else "已选择图片 · 重新选择") { image = it }
                        if (image != null || media != null) PaperButton("移除图片", { image = null; media = null }, tone = ButtonTone.Ghost, small = true)
                    }
                }
                if (old == null) {
                    PaperButton("自有账户转账", { special(Direction.TRANSFER) }, Modifier.fillMaxWidth(), tone = ButtonTone.Ghost, small = true)
                }
            }
        }
    }

    // 底部固定 4×4 算盘键盘（1:1 对应 HTML .fn-pad）
    val padRows = listOf(
        listOf("7", "8", "9", "BS"),
        listOf("4", "5", "6", "+"),
        listOf("1", "2", "3", "-"),
        listOf(".", "0", "=", "SAVE"),
    )
    Column(
        Modifier.fillMaxWidth()
            .background(f.glassSubtle)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        padRows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { key ->
                    val isSave = key == "SAVE"
                    val isOp = key in setOf("BS", "+", "-", "=")
                    val press = remember { MutableInteractionSource() }
                    val saveLabel = if (expected == 0) "入账" else "保存"
                    Box(
                        Modifier.weight(1f).height(48.dp)
                            .fusionPressScale(press, 0.92f)
                            .clip(RoundedCornerShape(15.dp))
                            .background(
                                when {
                                    isSave -> Brush.linearGradient(listOf(f.accent, f.accent2))
                                    isOp -> Brush.linearGradient(listOf(f.accentSoft, f.accentSoft))
                                    else -> Brush.linearGradient(listOf(f.glassStrong, f.glassStrong))
                                }
                            )
                            .border(
                                1.dp,
                                if (isSave) Color.Transparent else f.glassBorder,
                                RoundedCornerShape(15.dp),
                            )
                            .clickable(
                                interactionSource = press,
                                indication = null,
                                enabled = !model.busy,
                                role = Role.Button,
                            ) {
                                if (isSave) submitDraft()
                                else {
                                    amount = appendAbacusKey(amount, key)
                                    keyTick++
                                }
                            }
                            .semantics {
                                contentDescription = when (key) {
                                    "BS" -> "退格"
                                    "SAVE" -> saveLabel
                                    else -> key
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        when (key) {
                            "BS" -> Icon(painterResource(R.drawable.ic_fn_backsp), null, Modifier.size(19.dp), tint = f.accent)
                            "SAVE" -> Text(saveLabel, color = Color.White, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                            else -> Text(
                                key,
                                color = if (isOp) f.accent else p.ink,
                                fontSize = if (isOp) 20.sp else 19.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
            }
        }
    }
}
}
@Composable internal fun ColumnScope.BillDetail(model: LedgerModel,data: LedgerView,r: Revision,edit: ()->Unit,refund: ()->Unit,plan: ()->Unit,close: ()->Unit) {
    EditorSheet(data.billName(r), close, !model.busy, footer = {
        if(r.deletedAt==null) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                PaperButton("移入回收站",{model.run({model.store.recycle(r.ticketId,r.version,false)}){close()}},Modifier.weight(1f),
                    tone=ButtonTone.Danger,enabled=!model.busy)
                PaperButton("更正账单",edit,Modifier.weight(1f),tone=ButtonTone.Primary,enabled=!model.busy)
            }
        } else Save(model,"恢复账单") {model.run({model.store.recycle(r.ticketId,r.version,true)}){close()}}
    }) {
        DetailRow("类型",r.type.title)
        DetailRow("金额",Money.display(r.cents))
        DetailRow("日期",r.day)
        r.categoryId?.let {DetailRow("分类",data.category(it).name)}
        DetailRow("账本",data.book(r.bookId).name)
        val first=data.account(r.accountId)?.let(data::accountCaption) ?: "账户待确认"
        val firstLabel=when(r.type) {
            Direction.REFUND -> "实际到账账户"
            Direction.TRANSFER -> "转出账户"
            Direction.REPAYMENT -> "付款账户"
            Direction.INCOME -> "收入账户"
            Direction.EXPENSE -> "支付账户"
        }
        DetailRow(firstLabel,first)
        data.account(r.otherAccountId)?.let {
            DetailRow(if(r.type==Direction.REPAYMENT) "待还信用账户" else "转入账户",data.accountCaption(it))
        }
        if(r.feeCents>0) DetailRow("手续费或利息",Money.display(r.feeCents))
        if (r.type == Direction.REFUND) {
            Note(data.refundStatus(r))
            r.originalId?.let { id ->
                val original=data.entries.first { it.ticketId==id }
                Text("原单 · "+data.billName(original)+" · "+original.day)
                RefundAmounts(data,original)
            }
        }
        if (r.type==Direction.EXPENSE || data.refundsFor(r.ticketId).isNotEmpty()) {
            RefundAmounts(data,r)
            if (r.type==Direction.EXPENSE && r.deletedAt==null) Action("登记退款",refund)
            if (data.refundsFor(r.ticketId).isNotEmpty()) Note("更正或删除原单会保留已到账退款及关联。金额或归属不符时标为待核对。")
        }
        if(r.deletedAt==null && r.type==Direction.EXPENSE && data.account(r.accountId)?.isCredit==true)
            Action(if(data.terms.any {it.ticketId==r.ticketId}) "查看分期明细" else "从这笔消费建立分期",plan)
        val splits=data.allocations.filter {it.ticketId==r.ticketId}
        splits.forEach {part -> Note("第 ${part.number} 期 · "+(if(r.type==Direction.REFUND) "冲减本金 " else "还本金 ")+Money.display(part.principal)+" · 费用 "+Money.display(part.fee))}
        if(r.type==Direction.REPAYMENT && splits.sumOf {it.principal}<r.cents) Note("未分期次本金 · 待核对 "+Money.display(r.cents-splits.sumOf {it.principal}))
        if(r.type==Direction.REFUND && r.originalId!=null && data.terms.any {it.ticketId==r.originalId} && splits.sumOf {it.principal}<r.cents)
            Note("分期冲减待核对 "+Money.display(r.cents-splits.sumOf {it.principal}))
        data.sourceChannels()[r.ticketId]?.let { DetailRow("原付款渠道",it) }
        data.reviews.filter { it.ticketId == r.ticketId }.forEach { review ->
            val notice = data.notices.find { it.id == review.observationId }
            if (notice != null) DetailRow("通知观察",PaymentSource.valueOf(notice.source).title+" · "+notice.id)
        }
        data.importItems.filter { it.ticketId == r.ticketId }.forEach {
            DetailRow("文件来源","批次 "+it.batchId+" · 第 "+it.lineNumber+" 行")
        }
        if(r.memo.isNotEmpty()) DetailRow("备注",r.memo)
        LocalPicture(model,r.mediaId)
        Note("修改记录 · 第 " + r.version + " 版")
        if(r.deletedAt==null) {
            Action(if(r.parentVersion==0) "撤销新增" else "撤销上次修改") {model.run({model.store.undo(r.ticketId,r.version)}){close()}}
        }
    }
}
@Composable internal fun DetailRow(label: String,value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(label,Modifier.width(80.dp),fontSize=13.5.sp,lineHeight=20.sp,color=paperColors.ink3)
        Text(value,Modifier.weight(1f),fontSize=13.5.sp,lineHeight=20.sp,color=paperColors.ink)
    }
}
@Composable private fun RefundAmounts(data: LedgerView, original: Revision) {
    val total=data.refundsFor(original.ticketId).sumOf {it.cents}
    Note("原金额 "+Money.display(original.cents)+" · 累计已退 "+Money.display(total))
    Note("剩余可关联 "+Money.display(data.refundableCents(original)))
    if(total>original.cents) Text("关联冲突 · 超出 "+Money.display(total-original.cents),color=paperColors.coral,fontSize=13.sp)
}
@Composable internal fun ColumnScope.AccountForm(model: LedgerModel, data: LedgerView, a: Account?, credit: Boolean, close: () -> Unit) {
    val p = paperColors
    val f = fusionColors
    val uiPrefs = LocalUiPreferences.current
    var name by rememberSaveable { mutableStateOf(a?.name ?: "") }
    var kind by rememberSaveable { mutableStateOf(a?.kind ?: if (credit) "信用卡" else "零钱") }
    var tail by rememberSaveable { mutableStateOf(a?.tail ?: "") }
    var institution by rememberSaveable { mutableStateOf(a?.institution.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(a?.note.orEmpty()) }
    var balance by rememberSaveable { mutableStateOf("") }
    var pickedColor by rememberSaveable {
        mutableStateOf(a?.id?.let { uiPrefs?.accountCardColors?.get(it) } ?: CardColorPreset.Auto)
    }
    // 0 = 跟随全局, 1 = 玻璃质感, 2 = 纯色质感
    var matChoice by rememberSaveable {
        mutableIntStateOf(
            when (a?.id?.let { uiPrefs?.accountCardMaterials?.get(it) }) {
                CardMaterial.Glass -> 1
                CardMaterial.Solid -> 2
                null -> 0
            }
        )
    }

    val presets = remember(credit) { AccountBrandPreset.entries.filter { it.isCredit == credit } }
    val detectedBrand = detectAccountBrand(name, institution, kind)
    val previewColor = when {
        pickedColor != CardColorPreset.Auto -> pickedColor
        detectedBrand != null -> detectedBrand.colorPreset
        uiPrefs != null && uiPrefs.defaultCardColor != CardColorPreset.Auto -> uiPrefs.defaultCardColor
        credit -> CardColorPreset.Violet
        else -> CardColorPreset.Glacier
    }
    val effectiveMaterial = when (matChoice) {
        1 -> CardMaterial.Glass
        2 -> CardMaterial.Solid
        else -> uiPrefs?.cardMaterial ?: CardMaterial.Glass
    }
    val materialBadge = when (matChoice) {
        1 -> "玻璃质感"
        2 -> "纯色质感"
        else -> "跟随全局（${effectiveMaterial.title}）"
    }
    val previewIcon = detectedBrand?.iconRes ?: if (credit) R.drawable.ic_fn_card else R.drawable.ic_fn_chip

    fun submitAccount() {
        val selectedColor = pickedColor
        val selectedMaterial = when (matChoice) {
            1 -> CardMaterial.Glass
            2 -> CardMaterial.Solid
            else -> null
        }
        model.run({
            val initial = balance.takeIf { it.isNotBlank() }?.let { Money.parse(it, true) }
            model.store.saveAccount(a?.id, name, kind, tail, initial, institution, note)
        }) { savedId ->
            uiPrefs?.saveAccountCardColor(savedId, selectedColor)
            uiPrefs?.saveAccountCardMaterial(savedId, selectedMaterial)
            close()
        }
    }

    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (a != null) "账户详情" else if (credit) "添加信用账户" else "添加资金账户",
            Modifier.weight(1f),
            color = p.ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        PaperButton("保存", ::submitAccount, tone = ButtonTone.Primary, small = true, enabled = !model.busy)
        CloseButton(close, !model.busy)
    }

    val formScroll = rememberScrollState()
    val bottomEdge = remember(formScroll) {
        object : NestedScrollConnection {
            private var lastDragY = 0f

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) lastDragY = available.y
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                // A fast upward drag can reach the edge with a downward release velocity.
                val reversedAtBottom = lastDragY < 0f && available.y > 0f &&
                    formScroll.value > 0 && !formScroll.canScrollForward
                lastDragY = 0f
                return if (reversedAtBottom) Velocity(0f, available.y) else Velocity.Zero
            }
        }
    }
    Column(
        Modifier.fillMaxWidth().weight(1f).nestedScroll(bottomEdge).verticalScroll(formScroll)
            .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        WalletCardSurface(
            preset = previewColor,
            material = effectiveMaterial,
            shape = RoundedCornerShape(22.dp),
            modifier = Modifier.fillMaxWidth().height(104.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(painterResource(previewIcon), null, Modifier.size(18.dp), tint = Color.White)
                    Text(
                        name.ifBlank { if (credit) "新信用账户" else "新资金账户" },
                        color = Color.White,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(Modifier.clip(PaperShape.pill).background(Color.White.copy(alpha = 0.22f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                    Text(materialBadge, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Text(
                    if (a != null) {
                        if (credit) data.creditCaption(a) else data.balances[a.id]?.let(Money::display) ?: "余额待完善"
                    } else if (balance.isNotBlank()) "¥$balance" else "¥0.00",
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                )
                Text(institution.ifBlank { kind }, color = Color.White.copy(alpha = 0.82f), fontSize = 11.5.sp, maxLines = 1)
            }
        }

        if (a == null && presets.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { preset ->
                    val active = name.trim() == preset.label && (pickedColor == preset.colorPreset || pickedColor == CardColorPreset.Auto)
                    val press = remember(preset) { MutableInteractionSource() }
                    Row(
                        Modifier.weight(1f)
                            .fusionPressScale(press, 0.96f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (active) preset.colorPreset.swatch.copy(alpha = 0.16f) else f.glassStrong)
                            .border(1.5.dp, if (active) preset.colorPreset.swatch else f.glassBorder, RoundedCornerShape(16.dp))
                            .clickable(press, null, role = Role.Button) {
                                name = preset.label
                                kind = preset.defaultKind
                                institution = preset.defaultInstitution
                                pickedColor = preset.colorPreset
                            }
                            .padding(horizontal = 11.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(RoundedCornerShape(11.dp))
                                .background(preset.colorPreset.swatch.copy(alpha = 0.18f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(preset.iconRes), null, Modifier.size(18.dp), tint = preset.colorPreset.swatch)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(preset.label, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                            Text(preset.defaultInstitution, color = p.ink3, fontSize = 10.5.sp, maxLines = 1)
                        }
                    }
                }
            }
        }

        // 双列紧凑核心输入行（半屏内直接填完账户名与初始余额/欠款即可保存）
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(f.glassStrong)
                    .border(1.dp, f.glassBorder, RoundedCornerShape(16.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("账户名称", color = p.ink3, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Box {
                    if (name.isEmpty()) Text(if (credit) "如：招商信用卡" else "如：招行储蓄", color = p.ink4, fontSize = 14.sp)
                    BasicTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        textStyle = TextStyle(color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                        cursorBrush = SolidColor(f.accent),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "账户名称" },
                    )
                }
            }
            if (a?.anchorCents == null) {
                Column(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(f.glassStrong)
                        .border(1.dp, f.glassBorder, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(if (credit) "当前欠款（选填）" else "当前余额（选填）", color = p.ink3, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Box {
                        if (balance.isEmpty()) Text("0.00", color = p.ink4, fontSize = 14.sp)
                        BasicTextField(
                            value = balance,
                            onValueChange = { balance = it },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = TextStyle(color = p.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                            cursorBrush = SolidColor(f.accent),
                            modifier = Modifier.fillMaxWidth().semantics {
                                contentDescription = if (credit) "当前欠款（可留空）" else "当前余额（可留空）"
                            },
                        )
                    }
                }
            }
        }

        FusionCard(strong = true, padding = PaddingValues(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("单卡材质", color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                Text(materialBadge, color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            SegSwitch(
                items = listOf("跟随全局", "玻璃质感", "纯色质感"),
                selected = matChoice,
                onSelect = { matChoice = it },
                prominent = true,
            )
            HorizontalDivider(color = p.line, modifier = Modifier.padding(vertical = 2.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("单卡颜色", color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                Text(if (pickedColor == CardColorPreset.Auto) "自动（优先品牌色）" else pickedColor.title, color = f.accent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CardColorPreset.entries.forEach { opt ->
                    val active = pickedColor == opt
                    val swPress = remember(opt) { MutableInteractionSource() }
                    Column(
                        Modifier.fusionPressScale(swPress, 0.92f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) f.accentSoft else Color.Transparent)
                            .border(1.dp, if (active) f.accent else Color.Transparent, RoundedCornerShape(12.dp))
                            .clickable(swPress, null, role = Role.Button) { pickedColor = opt }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            Modifier.size(26.dp).clip(CircleShape)
                                .background(Brush.linearGradient(opt.solidColors))
                                .border(if (active) 2.dp else 1.dp, if (active) Color.White else f.glassBorder, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (active) Icon(painterResource(R.drawable.ic_fn_check), null, Modifier.size(13.dp), tint = Color.White)
                        }
                        Text(opt.title, color = if (active) f.accent else p.ink3, fontSize = 9.5.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                    }
                }
            }
        }

        if (a?.anchorCents != null) BalanceCheckPanel(model, data, a)

        FusionCard(strong = true, padding = PaddingValues(14.dp)) {
            Text("扩展信息（选填）", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Pick("账户类型", (if (credit) creditKinds else assetKinds).map { it to it }, kind) { kind = it }
            Field("四位尾号（选填）", tail, { tail = it }, KeyboardType.Number)
            Field("机构名称（选填）", institution, { institution = it })
            if (a?.anchorCents == null) {
                Note("初始金额以保存时刻为基准，更早的变动保留在账单中。")
            }
            PaperField("账户备注（选填）", note, { note = it }, singleLine = false, minLines = 2)
        }
        if (a != null) DeleteAccountButton(model, a.id, close)
    }
}
@Composable internal fun ColumnScope.BookForm(
    model: LedgerModel, data: LedgerView, current: String, close: () -> Unit,
    manage: Boolean, select: (String) -> Unit,
) {
    var label by rememberSaveable { mutableStateOf("") }
    var expandedBook by rememberSaveable { mutableStateOf<String?>(null) }
    val rulesByBook = remember(manage, data.merchantRules) {
        if (manage) data.merchantRules.groupBy { it.bookId } else emptyMap()
    }
    EditorSheet(if (manage) "账本管理" else "切换账本", close, !model.busy, footer = {
        Save(model, "创建账本") { model.run({ model.store.createBook(label) }, select) }
    }) {
        FusionCard(strong = true, padding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
            data.books.forEachIndexed { idx, book ->
                val rules = rulesByBook[book.id].orEmpty()
                val expanded = expandedBook == book.id
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RowButton(
                        title = book.name, modifier = Modifier.weight(1f), icon = R.drawable.ic_fn_book,
                        iconTint = if (book.id == current) fusionColors.accent else paperColors.ink3,
                        value = if (book.id == current) "当前" else null, divider = false,
                    ) { select(book.id) }
                    if (manage) {
                        Row(Modifier.clip(PaperShape.small)
                            .clickable(role = Role.Button) { expandedBook = if (expanded) null else book.id }
                            .semantics {
                                contentDescription = "${book.name}的商户归类"
                                stateDescription = "${rules.size} 条，" + if (expanded) "已展开" else "已收起"
                            }
                            .heightIn(min = 48.dp).padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("商户归类 · ${rules.size}", color = paperColors.ink2, fontSize = 12.sp)
                            Icon(painterResource(if (expanded) R.drawable.ic_fn_chev_up else R.drawable.ic_fn_chev_down),
                                null, Modifier.size(14.dp), tint = paperColors.ink3)
                        }
                    }
                }
                if (manage && expanded) {
                    if (rules.isEmpty()) {
                        Note("暂无规则。记支出时点「以后也用」，即可保存商家和分类。")
                    } else rules.forEach { rule ->
                        val category = data.category(rule.categoryId)
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(rule.merchant, Modifier.weight(1f), color = paperColors.ink, fontSize = 13.sp)
                            Row(Modifier.widthIn(max = 120.dp).background(fusionColors.glassSubtle, PaperShape.small)
                                .padding(horizontal = 7.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(painterResource(categoryIcon(category)), null, Modifier.size(13.dp), tint = categoryColor(category))
                                Text(category.name, color = paperColors.ink2, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (idx < data.books.lastIndex) HorizontalDivider(color = paperColors.line)
            }
        }
        Field("新账本名称", label, { label = it })
    }
}
@Composable internal fun ColumnScope.CategoryForm(model: LedgerModel,data: LedgerView,book: String,close: ()->Unit) {
    var type by rememberSaveable {mutableStateOf(Direction.EXPENSE)}
    var id by rememberSaveable {mutableStateOf<String?>(null)}
    var label by rememberSaveable {mutableStateOf("")}
    var icon by rememberSaveable(book) { mutableStateOf<ExpenseIcon?>(null) }
    EditorSheet("管理分类", close, !model.busy, footer = {
        Save(model){model.run({
            val selected=id
            if(selected==null) model.store.createCategory(book,type,label,icon) else model.store.updateCategory(selected,label,icon)
        }){close()}}
    }) {
        Segments(Direction.ordinary.map {it.title},type.ordinal){type=Direction.ordinary[it];id=null;label="";icon=null}
        val list=data.categoryChoices(book,type)
        Pick("分类",listOf(null to "新增分类")+list.map {it.id to it.name},id){ choice ->
            val category = list.find { it.id == choice }
            id = choice
            label = category?.name.orEmpty()
            icon = category?.expenseIcon
        }
        Field("分类名称",label,{label=it})
        if (type == Direction.EXPENSE) key(book, id) { ExpenseIconPicker(label, icon) { icon = it } }
        val selected = list.find { it.id == id } ?: return@EditorSheet
        if (selected.id == pendingCategory(book,type)) {
            Note("此分类用于接收尚未指定分类的自动记账和导入明细。")
            return@EditorSheet
        }
        var confirming by rememberSaveable(selected.id) { mutableStateOf(false) }
        PaperButton("移除分类",{confirming=true},tone=ButtonTone.Danger,small=true,enabled=!model.busy)
        if (confirming) PaperDialog("移除“${selected.name}”？","今后记账时将隐藏此分类。已有账单、退款和预算仍保留原分类。","确认移除",{
                confirming=false
                model.run({model.store.archiveCategory(selected.id)}) {close()}
            },{confirming=false},dismiss="取消",confirmEnabled=!model.busy,confirmTone=ButtonTone.Danger)
    }
}
@Composable private fun ExpenseIconPicker(label: String, selected: ExpenseIcon?, choose: (ExpenseIcon?) -> Unit) {
    val p = paperColors
    val f = fusionColors
    val current = selected ?: ExpenseIcon.forName(label)
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel("分类图标")
        Row(Modifier.fillMaxWidth().clip(PaperShape.field).background(f.glassStrong)
            .border(1.dp, f.glassBorder, PaperShape.field)
            .clickable(role = Role.Button) { expanded = !expanded }
            .heightIn(min = 48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FusionIconBadge(current.glyph.drawable, current.glyph.tint, boxSize = 30.dp, iconSize = 19.dp)
            Text(selected?.title ?: "跟随分类名称 · ${current.title}", Modifier.weight(1f), color = p.ink, fontSize = 14.sp)
            Icon(painterResource(if (expanded) R.drawable.ic_fn_chev_up else R.drawable.ic_fn_chev_down),
                if (expanded) "收起图标" else "选择图标", Modifier.size(18.dp), tint = p.ink2)
        }
        if (expanded) Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth().selectable(selected == null, role = Role.RadioButton) {
                choose(null); expanded = false
            }.heightIn(min = 48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected == null, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text("跟随分类名称", color = p.ink, fontSize = 13.sp)
            }
            BoxWithConstraints {
                val columns = if (maxWidth < 280.dp) 3 else 4
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ExpenseIcon.entries.chunked(columns).forEach { group ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            group.forEach { icon ->
                                val active = icon == selected
                                Column(Modifier.weight(1f).clip(PaperShape.small)
                                    .background(if (active) f.accentSoft else f.glassSubtle)
                                    .border(1.dp, if (active) f.accent else f.glassBorder, PaperShape.small)
                                    .selectable(active, role = Role.RadioButton) { choose(icon); expanded = false }
                                    .heightIn(min = 56.dp).padding(4.dp), verticalArrangement = Arrangement.Center,
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    FusionIconBadge(icon.glyph.drawable, icon.glyph.tint, boxSize = 26.dp, iconSize = 18.dp)
                                    Text(icon.title, color = p.ink, fontSize = 12.sp)
                                }
                            }
                            repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun ColumnScope.ProfileForm(model: LedgerModel,data: LedgerView,close: ()->Unit) {
    var label by rememberSaveable {mutableStateOf(data.profile.nickname)}
    var enabled by rememberSaveable {mutableStateOf(data.profile.attachments)}
    var avatar by remember {mutableStateOf<ByteArray?>(null)}
    var cropSource by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val resolver = LocalContext.current.contentResolver
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) model.launchWork({ resolver.openInputStream(uri)?.use(AvatarCrop::open) ?: throw IOException() }) {
            cropSource = it
        }
    }
    cropSource?.let { image ->
        AvatarEditor(model,image,{ cropSource=null }) { avatar=it; cropSource=null }
        return
    }
    EditorSheet("本地资料", close, !model.busy, footer = {
        Save(model){model.run({model.store.profile(label,enabled,avatar)}){close()}}
    }) {
        val draft = remember(avatar) { avatar?.let { BitmapFactory.decodeByteArray(it,0,it.size).asImageBitmap() } }
        if (draft == null) LocalPicture(model,data.profile.avatarId)
        else Image(draft,"待保存的头像",Modifier.size(80.dp).clip(androidx.compose.foundation.shape.CircleShape))
        PaperButton(if(avatar==null) "选择头像" else "重新选择头像", { choose.launch("image/*") },
            tone=ButtonTone.Ghost,small=true,enabled=!model.busy,icon=local.youyu.xiaozhang.R.drawable.ic_fn_crop)
        Field("昵称",label,{label=it})
        SwitchRow("账单附件入口", enabled, { enabled = it }, sub = "关闭后仍可从账单详情查看已有图片。", divider = false)
    }
}
