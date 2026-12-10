package local.youyu.xiaozhang.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import local.youyu.xiaozhang.platform.PlanReminders
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.PlanDao
import local.youyu.xiaozhang.store.Plans

private data class PlanDayAgenda(
    val day: LocalDate,
    val items: List<PlanDao.Item>,
    val activeRuleIds: Set<Long>,
)

@Composable internal fun <T: Any> PlanData(
    source: Flow<T>,
    lastResult: MutableState<T?> = remember(source) { mutableStateOf(null) },
    content: @Composable (T) -> Unit,
) {
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember(source) { mutableStateOf(false) }
    LaunchedEffect(source, retry) {
        failed = false
        try {
            source.collect { lastResult.value = it }
        } catch (_: SQLiteException) {
            failed = true
        }
    }
    val shown = lastResult.value
    when {
        failed -> Action("计划读取失败，重试") { retry++ }
        shown != null -> content(shown)
        else -> PaperProgressLine()
    }
}

@Composable internal fun PlanCalendar(model: LedgerModel,today: LocalDate,widgetAdd: Boolean,consumedWidgetAdd: () -> Unit,openTrash: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val day=selected?.let(LocalDate::ofEpochDay) ?: today
    var editor by rememberSaveable { mutableStateOf<PlanEditor?>(null) }
    var target by rememberSaveable { mutableLongStateOf(0L) }
    var targetDay by rememberSaveable { mutableLongStateOf(0L) }
    var initialTitle by rememberSaveable { mutableStateOf("") }
    var initialMinute by rememberSaveable { mutableStateOf<Int?>(null) }
    fun openEditor(mode:PlanEditor,id:Long,date:Long,title:String,minute:Int?) {
        target=id; targetDay=date; initialTitle=title; initialMinute=minute; editor=mode
    }
    var rules by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(widgetAdd) {
        if(widgetAdd) {
            selected=null; rules=false
            openEditor(PlanEditor.NEW,0,today.toEpochDay(),"",null)
            consumedWidgetAdd()
        }
    }
    BackHandler(editor!=null || rules) { if (!model.busy) { if(editor!=null) editor=null else rules=false } }
    editor?.let { mode ->
        key(mode,target,targetDay) { PlanForm(model,mode,LocalDate.ofEpochDay(targetDay),initialTitle,initialMinute,{title,daily,time ->
            when(mode) {
                PlanEditor.NEW -> model.plans.add(LocalDate.ofEpochDay(targetDay),title,daily,time)
                PlanEditor.ONCE -> model.plans.editItem(target,title,time)
                PlanEditor.RULE -> model.plans.editRule(target,today,title,time)
            }
        }) {editor=null} }
        return
    }
    if (rules) {
        Page {
            Heading("计划管理","每日计划","停止后不再生成新的待办，已有日期保持原状。")
            PlanData(remember(model) { model.plans.rules() }) { rows ->
                if (rows.isEmpty()) Note("没有进行中的每日计划")
                rows.forEach { rule -> Panel { Text(rule.title); Note("开始于 ${LocalDate.ofEpochDay(rule.startDay)}")
                    GhostButton({openEditor(PlanEditor.RULE,rule.id,rule.startDay,rule.title,rule.reminderMinute)}) {Text("修改每日规则")}
                    GhostButton({model.launchWork({model.plans.stop(rule.id)})},enabled=!model.busy) {Text("停止每日计划")}
                } }
            }
            Action("关闭") { rules=false }
        }
        return
    }
    val uiPrefs = LocalUiPreferences.current
    val viewMode = uiPrefs?.planViewMode ?: PlanViewMode.Calendar
    val upIsPrev = uiPrefs?.calendarUpIsPrev ?: true
    val storedMarks = model.data?.calendarMarks.orEmpty()
    val marks = remember(storedMarks) { storedMarks.associate { mark ->
        LocalDate.ofEpochDay(mark.day).toString() to DayMark(mark.title, DayMarkIcon.valueOf(mark.icon.name))
    } }
    val selMark = marks[day.toString()]
    var showMarkDialog by rememberSaveable { mutableStateOf(false) }

    val f = fusionColors
    val p = paperColors
    Page {
        FusionPageHeader("计划") {
            val markPress = remember { MutableInteractionSource() }
            Row(
                Modifier.fusionPressScale(markPress, 0.95f)
                    .clip(PaperShape.pill)
                    .background(f.glass)
                    .border(1.dp, f.glassBorder, PaperShape.pill)
                    .clickable(markPress, null, role = Role.Button) { showMarkDialog = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_fn_cake), null, Modifier.size(13.dp), tint = p.ink2)
                Text("标注此日", color = p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            val addPress = remember { MutableInteractionSource() }
            Row(
                Modifier.fusionPressScale(addPress, 0.95f)
                    .clip(PaperShape.pill)
                    .background(Brush.linearGradient(listOf(f.accent, f.accent2)))
                    .clickable(addPress, null, role = Role.Button) { openEditor(PlanEditor.NEW, 0, day.toEpochDay(), "", null) }
                    .padding(horizontal = 11.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_fn_plus), null, Modifier.size(13.dp), tint = Color.White)
                Text("新增", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }
        val reminderError by PlanReminders.lastError.collectAsState()
        val context = LocalContext.current
        reminderError?.let { Note(it); Action("重新同步计划提醒") { PlanReminders.refresh(context) } }

        if (viewMode == PlanViewMode.Simple) {
            PlanGearDateWheel(today, day, marks, model.plans) { selected = if (it == today) null else it.toEpochDay() }
        } else {
            MonthGrid(today, day, marks, upIsPrev, model.plans) { selected = if (it == today) null else it.toEpochDay() }
        }

        val selectedTerm = remember(day) { SolarTermDays.on(day) }
        if (selectedTerm != null) {
            val label = remember(day) { LunarCalendar.labelOf(day).text }
            if (selectedTerm != label) Note("$day · $label · $selectedTerm")
        }

        val source = remember(model, day, today) {
            flow {
                withContext(Dispatchers.IO) {
                    model.plans.catchUp(today)
                    if (day != today) model.plans.ensure(day)
                }
                val dates = if (day == today) model.plans.agenda(today) else model.plans.items(day)
                emitAll(dates.combine(model.plans.rules()) { items, rules ->
                    PlanDayAgenda(day, items, rules.map { it.id }.toSet())
                })
            }
        }
        val lastAgenda = remember(model) { mutableStateOf<PlanDayAgenda?>(null) }
        PlanData(source, lastAgenda) { agenda ->
            val isCurrentDay = agenda.day == day
            marks[agenda.day.toString()]?.let { mark ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Brush.linearGradient(listOf(f.accentSoft, f.glassStrong)))
                        .border(1.dp, f.accent, RoundedCornerShape(20.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(mark.icon.color.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(mark.icon.iconRes), null, Modifier.size(19.dp), tint = mark.icon.color)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("${agenda.day} · 特别日子备注", color = f.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(mark.title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    val editPress = remember { MutableInteractionSource() }
                    Box(
                        Modifier.fusionPressScale(editPress, 0.94f).clip(PaperShape.pill)
                            .background(f.glassStrong).border(1.dp, f.glassBorder, PaperShape.pill)
                            .clickable(editPress, null, enabled = isCurrentDay, role = Role.Button) { showMarkDialog = true }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("编辑", color = p.ink2, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            val (past, chosen) = agenda.items.partition { it.day < agenda.day.toEpochDay() }
            val card: @Composable (PlanDao.Item) -> Unit = { item -> key(item.id) {
                PlanCard(model, item, item.day != agenda.day.toEpochDay(), item.ruleId in agenda.activeRuleIds, isCurrentDay, {
                    openEditor(PlanEditor.ONCE, item.id, item.day, item.title, item.reminderMinute)
                }, { ruleId ->
                    model.launchWork({ model.plans.activeRule(ruleId) }) { rule ->
                        openEditor(PlanEditor.RULE, rule.id, rule.startDay, rule.title, rule.reminderMinute)
                    }
                })
            } }
            if (past.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("往日未完成 · 持续保留", color = f.warn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("${past.size} 项", color = f.warn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { past.forEach { card(it) } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (agenda.day == today) "今日任务栏" else "${agenda.day} 任务", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("${chosen.size} 项", color = p.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            if (chosen.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { chosen.forEach { card(it) } }
            } else {
                FusionCard(padding = PaddingValues(20.dp)) {
                    Text("这一天暂无计划，点右上角可新增或标注纪念日", color = p.ink3, fontSize = 13.sp)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperButton("管理每日计划", { rules = true }, tone = ButtonTone.Ghost, small = true, icon = R.drawable.ic_fn_layers)
            PaperButton("最近删除", { openTrash() }, tone = ButtonTone.Ghost, small = true, icon = R.drawable.ic_fn_trash)
        }
    }

    if (showMarkDialog) {
        var markTitle by remember(day, selMark) { mutableStateOf(selMark?.title ?: "") }
        var markIcon by remember(day, selMark) { mutableStateOf(selMark?.icon ?: DayMarkIcon.Gift) }
        FusionBottomSheet("标注特别日子 · $day", { showMarkDialog = false }) {
            PaperField("日子备注名称", markTitle, { markTitle = it }, placeholder = "例如：妈妈生日、发薪日、纪念日")
            Text("选择日历外部矢量图标", color = paperColors.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            DayMarkIcon.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { opt ->
                        val active = markIcon == opt
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(if (active) Brush.linearGradient(listOf(f.accent, f.accent2)) else Brush.linearGradient(listOf(f.glassSubtle, f.glassSubtle)))
                                .border(1.dp, if (active) Color.Transparent else paperColors.line, RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) { markIcon = opt }
                                .padding(vertical = 8.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(painterResource(opt.iconRes), null, Modifier.size(18.dp), tint = if (active) Color.White else opt.color)
                            Text(opt.title, color = if (active) Color.White else paperColors.ink2, fontSize = 10.sp, maxLines = 1)
                        }
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selMark != null) {
                    PaperButton("清除标注", { model.run({ model.store.db.plans().deleteMark(day.toEpochDay()) }) { showMarkDialog = false } }, tone = ButtonTone.Danger, small = true)
                }
                PaperButton("保存日子标注", {
                    model.run({
                        model.store.db.plans().saveMark(PlanDao.Mark().also {
                            it.day = day.toEpochDay(); it.title = markTitle.trim(); it.icon = PlanDao.MarkIcon.valueOf(markIcon.name)
                        })
                    }) { showMarkDialog = false }
                }, Modifier.weight(1f), tone = ButtonTone.Primary, enabled = markTitle.isNotBlank() && !model.busy)
            }
        }
    }
}

/** 完整农历月历：公历、离线农历/节气、纪念日图标与上下滑动翻月。 */
@Composable internal fun calendarPlanDays(plans: Plans, month: YearMonth): Set<Long> {
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember(plans, month, retry) { mutableStateOf(false) }
    val days by produceState(emptySet<Long>(), plans, month, retry) {
        try {
            plans.markedDays(month).collect { value = it }
        } catch (_: SQLiteException) {
            value = emptySet()
            failed = true
        }
    }
    if (failed) Action("计划日期读取失败，重试") { retry++ }
    return days
}

@Composable private fun MonthGrid(
    today: LocalDate,
    day: LocalDate,
    marks: Map<String, DayMark>,
    upIsPrev: Boolean,
    plans: Plans,
    select: (LocalDate) -> Unit,
) {
    val p = paperColors
    val origin = YearMonth.of(2000, 1)
    fun index(date: LocalDate) = (date.year - 2000) * 12 + date.monthValue - 1
    var targetMonth by rememberSaveable { mutableIntStateOf(index(day)) }
    var position by remember { mutableFloatStateOf(targetMonth.toFloat()) }
    var dragStart by remember { mutableFloatStateOf(position) }
    var dragDistance by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val scope = rememberCoroutineScope()
    val instant = reducedMotion()
    val duration = paperTween<Float>(240, easing = PaperMotion.Ease)
    val direction = if (upIsPrev) -1 else 1
    val pageHeight = 315.dp
    val heightPx = with(androidx.compose.ui.platform.LocalDensity.current) { pageHeight.toPx() }
    val month = origin.plusMonths(position.roundToInt().toLong())
    val dayPop = remember { Animatable(1f) }
    val dayPopSpec = paperKeyframes<Float> {
        durationMillis = 240
        0.88f at 0 using PaperMotion.Pop
        1.06f at 140 using PaperMotion.Ease
        1.0f at 240
    }
    LaunchedEffect(day, instant) {
        if (!instant) {
            dayPop.snapTo(0.88f)
            dayPop.animateTo(1f, dayPopSpec)
        } else {
            dayPop.snapTo(1f)
        }
    }

    fun turn(to: Int) {
        settling?.cancel()
        targetMonth = to
        if (instant || kotlin.math.abs(position - to) > 2f) position = to.toFloat()
        else settling = scope.launch {
            androidx.compose.animation.core.animate(position, to.toFloat(), animationSpec = duration) { value, _ -> position = value }
            settling = null
        }
    }
    LaunchedEffect(instant) {
        if (instant) { settling?.cancel(); position = targetMonth.toFloat() }
    }

    FusionCard(modifier = Modifier.fusionStagger(0), padding = PaddingValues(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            MonthArrow(R.drawable.ic_fn_chev_left, "上个月") { turn(targetMonth - 1) }
            Text("${month.year}年 ${month.monthValue}月", Modifier.clip(PaperShape.small)
                .clickable(role = Role.Button, onClickLabel = "回到今天") { turn(index(today)); select(today) }
                .padding(horizontal = 8.dp, vertical = 8.dp),
                color = p.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            MonthArrow(R.drawable.ic_fn_chev_right, "下个月") { turn(targetMonth + 1) }
        }
        Row(Modifier.padding(top = 2.dp)) {
            "一二三四五六日".forEach {
                Box(Modifier.weight(1f).padding(vertical = 3.dp), contentAlignment = Alignment.Center) {
                    Text(it.toString(), color = p.ink3, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        val drag = rememberDraggableState { pixels ->
            dragDistance -= pixels * direction / heightPx
            if (!instant) position = dragStart + dragDistance.coerceIn(-1f, 1f)
        }
        Box(Modifier.fillMaxWidth().height(pageHeight).clipToBounds()
            .draggable(drag, Orientation.Vertical,
                onDragStarted = {
                    settling?.cancel()
                    dragStart = position
                    dragDistance = 0f
                },
                onDragStopped = {
                    val destination = when {
                        dragDistance >= 0.22f -> kotlin.math.floor(dragStart + 0.0001f).toInt() + 1
                        dragDistance <= -0.22f -> kotlin.math.ceil(dragStart - 0.0001f).toInt() - 1
                        else -> targetMonth
                    }
                    turn(destination)
                })) {
            val first = kotlin.math.floor(position).toInt()
            val last = kotlin.math.ceil(position).toInt()
            for (page in first..last) key(page) {
                val shown = origin.plusMonths(page.toLong())
                val delta = (page - position) * direction
                Column(Modifier.fillMaxSize().graphicsLayer {
                    translationY = delta * size.height
                    rotationX = -delta * 9f
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, if (delta > 0f) 0f else 1f)
                }.drawWithContent {
                    drawContent()
                    if (delta != 0f) drawRect(Brush.verticalGradient(listOf(Color.Transparent,
                        Color(0xFF526F85).copy(alpha = 0.14f * kotlin.math.abs(delta)))))
                }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    MonthCells(shown, day, today, plans, marks, { dayPop.value }) { date ->
                        if (index(date) != targetMonth) turn(index(date))
                        select(date)
                    }
                }
            }
        }
    }
}

@Composable private fun MonthCells(
    shown: YearMonth, day: LocalDate, today: LocalDate, plans: Plans,
    marks: Map<String, DayMark>, selectionScale: () -> Float, select: (LocalDate) -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val planDays = calendarPlanDays(plans, shown)
    val firstDay = shown.atDay(1)
    val offset = firstDay.dayOfWeek.value - 1
    val gridStart = firstDay.minusDays(offset.toLong())
    repeat(6) { week ->
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            repeat(7) { column ->
                val date = gridStart.plusDays((week * 7 + column).toLong())
                val otherMonth = YearMonth.from(date) != shown
                val chosen = date == day
                val isToday = date == today
                val lunar = remember(date) { LunarCalendar.labelOf(date) }
                val mark = marks[date.toString()]
                val hasPlan = date.toEpochDay() in planDays
                Box(
                    Modifier.weight(1f).height(50.dp)
                        .alpha(if (otherMonth && !chosen) 0.34f else 1f)
                        .graphicsLayer {
                            val scale = if (chosen) selectionScale() else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        .clip(RoundedCornerShape(13.dp))
                        .background(
                            when {
                                chosen -> Brush.linearGradient(listOf(f.accent, f.accent2))
                                isToday -> Brush.linearGradient(listOf(f.accentSoft, f.accentSoft))
                                else -> Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                            }
                        )
                        .selectable(chosen) { select(date) }
                        .semantics { contentDescription = date.toString() }
                        .padding(2.dp),
                ) {
                    if (mark != null) {
                        Icon(
                            painterResource(mark.icon.iconRes), null,
                            Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp).size(11.dp),
                            tint = if (chosen) Color.White else mark.icon.color,
                        )
                    }
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            date.dayOfMonth.toString(),
                            fontSize = 13.5.sp,
                            color = when { chosen -> Color.White; isToday -> f.accent; else -> p.ink },
                            fontWeight = if (chosen || isToday) FontWeight.Bold else FontWeight.SemiBold,
                        )
                        Text(
                            lunar.text,
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                            color = when {
                                chosen -> Color.White.copy(alpha = 0.88f)
                                lunar.accent -> f.accent
                                else -> p.ink3
                            },
                            fontWeight = if (lunar.accent) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                        )
                        if (hasPlan) {
                            Spacer(Modifier.height(2.dp))
                            Box(
                                Modifier.size(4.dp).clip(CircleShape)
                                    .background(if (chosen) Color.White else f.accent)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun MonthArrow(icon: Int, label: String, action: () -> Unit) {
    val surface = if (fusionColors.dark) Color(0xFF293B49) else Color(0xFFEEF3F6)
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(surface)
        .clickable(role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), label, Modifier.size(18.dp), tint = paperColors.ink)
    }
}

@Composable private fun PlansHead(title: String, meta: String) {
    val p=paperColors
    Column(Modifier.fillMaxWidth().padding(top=6.dp)) {
        Row(Modifier.fillMaxWidth().padding(bottom=6.dp),verticalAlignment=Alignment.Bottom,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(title,Modifier.weight(1f),color=p.ink,style=PaperType.dayHead.copy(fontSize=16.sp,lineHeight=22.sp))
            Text(meta,color=p.ink3,style=PaperType.caption)
        }
        HorizontalDivider(color=p.lineStrong)
    }
}

@Composable private fun PlanGroupLabel(text: String, carry: Boolean = false) {
    val p=paperColors
    Row(Modifier.fillMaxWidth().padding(top=14.dp,bottom=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(text,color=if(carry) p.amber else p.ink3,fontSize=11.5.sp,letterSpacing=0.1.em)
        HorizontalDivider(Modifier.weight(1f),color=p.line)
    }
}

@Composable private fun AddPlanButton(text: String, onClick: () -> Unit) {
    val p=paperColors
    Row(Modifier.fillMaxWidth().padding(top=4.dp).heightIn(min=PaperSpace.tap).clip(PaperShape.medium)
        .drawBehind {
            val w=1.dp.toPx()
            drawRoundRect(p.lineStrong,Offset(w/2,w/2),Size(size.width-w,size.height-w),CornerRadius(14.dp.toPx()),
                style=Stroke(w,pathEffect=PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx()))))
        }.clickable(role=Role.Button,onClick=onClick).padding(horizontal=14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Icon(painterResource(R.drawable.ic_fn_plus),null,Modifier.size(18.dp),tint=p.ink2)
        Text(text,color=p.ink2,fontSize=13.5.sp)
    }
}

private enum class PlanEditor(val label:String) { NEW("新增计划"), ONCE("仅这一次"), RULE("修改每日规则") }

@Composable private fun PlanForm(model: LedgerModel,mode:PlanEditor,day: LocalDate,initialTitle:String,initialMinute:Int?,
    save:(String,Boolean,LocalTime?)->Unit,close: () -> Unit) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var daily by rememberSaveable { mutableStateOf(false) }
    var timed by rememberSaveable { mutableStateOf(initialMinute!=null) }
    var timeText by rememberSaveable { mutableStateOf(initialMinute?.let {LocalTime.of(it/60,it%60).toString()} ?: "09:00") }
    val validTime=timeText.matches(Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]"))
    Page {
        Heading("日程手记",mode.label)
        Panel {
            if(mode==PlanEditor.NEW) Segments(listOf("单日","每日"),if (daily) 1 else 0) { daily=it==1 }
            Note((if(daily || mode==PlanEditor.RULE) "开始日期" else "计划日期")+" · $day")
            if(mode==PlanEditor.RULE) Note("只更新今天和以后的待办，保留过去及已完成计划。")
            PaperField("计划标题",title,{title=it})
            var choosing by rememberSaveable { mutableStateOf(false) }
            Action(if(timed) "提醒 · 指定时间" else "提醒 · 不提醒") { choosing=!choosing }
            if (choosing) Row {
                GhostButton({timed=false; choosing=false}) { Text("不提醒") }
                GhostButton({timed=true; choosing=false}) { Text("指定时间") }
            }
            if(timed) {
                PaperField("提醒时间（HH:mm）",timeText,{timeText=it},error=if(validTime) null else "请按 24 小时制 HH:mm 填写")
                PlanReminderPermission()
            }
        }
        PrimaryButton({val name=title; val repeating=daily; val time=if(timed) LocalTime.parse(timeText) else null
            model.launchWork({save(name,repeating,time)}) {close()}},enabled=title.isNotBlank() && (!timed || validTime) && !model.busy,modifier=Modifier.fillMaxWidth()) {Text("保存计划")}
        GhostButton(close,enabled=!model.busy) {Text("返回")}
    }
}

@Composable private fun PlanReminderPermission() {
    val context=LocalContext.current
    var allowed by remember { mutableStateOf(PlanReminders.allowed(context)) }
    val ask=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed=PlanReminders.allowed(context)
        PlanReminders.refresh(context)
    }
    LifecycleResumeEffect(context) {
        allowed=PlanReminders.allowed(context)
        onPauseOrDispose {}
    }
    Note(if(allowed) "按设备当地时间提醒，声音遵循系统设置。省电模式下可能延迟。" else "系统通知未开启，仍可保存计划和提醒时间。")
    if(!allowed) {
        if(Build.VERSION.SDK_INT>=33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            Action("请求通知权限") { ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
        Action("打开系统通知设置") {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun PlanCard(
    model: LedgerModel,
    item: PlanDao.Item,
    past: Boolean,
    ruleActive: Boolean,
    isCurrentDay: Boolean,
    once: () -> Unit,
    rule: (Long) -> Unit,
) {
    val actionsEnabled = isCurrentDay && !model.busy
    val p=paperColors
    val done=item.state==PlanDao.State.DONE
    val reminder=item.reminderMinute?.let { LocalTime.of(it/60,it%60).toString() }
    var expandedOps by remember(item.id) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Boolean?>(null) }
    val f = fusionColors
    val reduced = reducedMotion()
    val fill by animateColorAsState(if(done) f.accent else Color.Transparent,paperTween(PaperMotion.TOGGLE,easing=PaperMotion.Standard),label="check")
    val edge by animateColorAsState(if(done) f.accent else if (past) f.warn else f.accent,paperTween(PaperMotion.TOGGLE,easing=PaperMotion.Standard),label="checkEdge")
    val titleAlpha by animateFloatAsState(if(done) 0.48f else 1f, paperTween(PaperMotion.TOGGLE), label="planTitleAlpha")
    val checkPop = remember(item.id) { Animatable(1f) }
    val spark = remember(item.id) { Animatable(0f) }
    val checkKeys = paperKeyframes<Float> {
        durationMillis = 360
        0.76f at 0 using PaperMotion.Pop
        1.22f at 195 using PaperMotion.Ease
        1.0f at 360
    }
    val sparkSpec = paperTween<Float>(420, easing = PaperMotion.Ease)
    var prevDone by remember(item.id) { mutableStateOf(done) }
    LaunchedEffect(item.id, done, reduced) {
        if (done && !prevDone && !reduced) {
            launch { checkPop.snapTo(0.76f); checkPop.animateTo(1f, checkKeys) }
            launch { spark.snapTo(0.01f); spark.animateTo(1f, sparkSpec); spark.snapTo(0f) }
        } else {
            checkPop.snapTo(1f)
            spark.snapTo(0f)
        }
        prevDone = done
    }
    Column(
        modifier = Modifier.fillMaxWidth()
            .testTag("plan-item-"+item.id)
            .animateContentSize(paperTween(PaperMotion.ENTER))
            .clip(RoundedCornerShape(20.dp))
            .background(
                if (past && !done) Brush.linearGradient(listOf(f.warnSoft, f.glassStrong))
                else Brush.linearGradient(listOf(f.glassStrong, f.glassStrong))
            )
            .border(1.dp, if (past && !done) f.warn.copy(alpha = 0.45f) else p.line, RoundedCornerShape(20.dp))
            .clickable(enabled = isCurrentDay, role = Role.Button) { expandedOps = !expandedOps }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                val sv = if (done && !reduced) spark.value else 0f
                if (sv > 0f && sv < 1f) {
                    Box(
                        Modifier.size(24.dp).graphicsLayer {
                            val r = 0.7f + sv * 0.95f
                            scaleX = r; scaleY = r
                            alpha = (1f - sv) * 0.9f
                        }.border(2.dp, f.accent, CircleShape)
                    )
                }
                Box(
                    Modifier.size(24.dp).graphicsLayer { scaleX = if (done && !reduced) checkPop.value else 1f; scaleY = scaleX }.clip(CircleShape).background(fill)
                        .border(2.dp, edge, CircleShape)
                        .semantics { contentDescription = (if (done) "撤回完成：" else "完成：") + item.title }
                        .toggleable(done, enabled = actionsEnabled, role = Role.Checkbox) { value -> model.launchWork({ model.plans.complete(item.id, value) }) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (done) Icon(painterResource(R.drawable.ic_fn_check), null, Modifier.size(13.dp), tint = Color.White)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    item.title,
                    Modifier.alpha(titleAlpha),
                    color = if (done) p.ink3 else p.ink,
                    style = PaperType.row.copy(fontWeight = FontWeight.Bold),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                )
                if (past) {
                    val d = LocalDate.ofEpochDay(item.day)
                    Text(
                        "原日期 ${d.monthValue}-${d.dayOfMonth} · ${if (item.ruleId == null) "单日计划" else "每日重复"}",
                        color = f.warn, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.clip(PaperShape.pill).background(f.accentSoft).padding(horizontal = 7.dp, vertical = 2.dp)) {
                            Text(if (item.ruleId == null) "单日" else "每日", color = f.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        if (reminder != null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(painterResource(R.drawable.ic_fn_bell), null, Modifier.size(11.dp), tint = p.ink3)
                                Text(reminder, color = p.ink3, fontSize = 11.sp)
                            }
                        } else {
                            Text("不提醒", color = p.ink3, fontSize = 11.sp)
                        }
                    }
                }
            }
            PaperIconButton(
                R.drawable.ic_fn_trash, "删除：${item.title}", { deleting = true },
                size = 30.dp, iconSize = 15.dp, tint = p.ink3, enabled = actionsEnabled,
            )
        }
        AnimatedVisibility(
            visible = expandedOps,
            enter = expandVertically(paperTween(180)) + fadeIn(paperTween(160)),
            exit = shrinkVertically(paperTween(150)) + fadeOut(paperTween(120)),
        ) {
            FlowRow(Modifier.padding(start = 41.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                TextLink("仅这一次", once, enabled = actionsEnabled)
                item.ruleId?.let { id ->
                    if (ruleActive) TextLink("修改每日规则", { rule(id) }, enabled = actionsEnabled)
                    else Text("每日规则已停用", Modifier.align(Alignment.CenterVertically), color = p.ink4, fontSize = 12.sp)
                }
                if (!done) TextLink("取消当天待办", { deleting = false }, enabled = actionsEnabled)
            }
        }
        deleting?.let { remove ->
            Column(Modifier.padding(start = 41.dp, top = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                NoteBox(if (remove) "仅删除这一天的计划，30 天内可恢复。" else "取消后这一天不会再次生成，其他日期不受影响。")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperButton(
                        "确认",
                        { model.launchWork({ if (remove) model.plans.delete(item.id) else model.plans.cancel(item.id) }) { deleting = null } },
                        tone = if (remove) ButtonTone.Danger else ButtonTone.Primary, small = true, enabled = actionsEnabled,
                    )
                    PaperButton("返回", { deleting = null }, small = true, enabled = isCurrentDay)
                }
            }
        }
    }
}

@Composable internal fun PlanTrash(model: LedgerModel,today: LocalDate) {
    Text("计划回收站", color = paperColors.ink3, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
    PlanData(remember(model,today) { model.plans.deletedPlans() }) { rows ->
        val app = LocalContext.current.applicationContext as local.youyu.xiaozhang.YouyuApplication
        val now = binClock(rows.map { requireNotNull(it.deletedAt) }) { app.clock.millis() }
        val (live,expired) = rows.partition { requireNotNull(it.deletedAt)>=now-local.youyu.xiaozhang.store.RECYCLE_MS }
        if (live.isEmpty()) {
            FusionCard { Text("没有可恢复的计划", color = paperColors.ink3, fontSize = 13.sp) }
        }
        live.forEach { item -> key(item.id) {
            FusionCard(strong = true, padding = PaddingValues(13.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(item.title, color = paperColors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                        Text("${LocalDate.ofEpochDay(item.day)} · ${if (item.state == PlanDao.State.DONE) "已完成" else "待办"} · ${retentionLabel(requireNotNull(item.deletedAt), now)}", color = paperColors.ink3, fontSize = 11.5.sp)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperButton("恢复计划", { model.launchWork({ model.plans.restore(item) }) }, Modifier.weight(1f), tone = ButtonTone.Primary, small = true, enabled = !model.busy)
                    Box(Modifier.weight(1f)) {
                        DeleteConfirmation("彻底删除", "删除“${item.title}”后无法恢复。每日计划的这一天会保持取消。", !model.busy) {
                            model.launchWork({ model.plans.purge(listOf(item), false) })
                        }
                    }
                }
            }
        } }
        if (expired.isNotEmpty()) DeleteConfirmation("清理过期计划（${expired.size}）", "清理这 ${expired.size} 项超过 30 天的计划，已删除的日期不会重新生成。", !model.busy) {
            model.launchWork({ model.plans.purge(expired, true) })
        }
    }
}

@Composable private fun TextLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val p=paperColors
    Box(modifier.heightIn(min=32.dp).clip(PaperShape.small).clickable(enabled=enabled,role=Role.Button,onClick=onClick)
        .alpha(if(enabled) 1f else 0.45f),contentAlignment=Alignment.CenterStart) {
        Text(text,color=p.ink2,fontSize=12.5.sp,lineHeight=18.sp)
    }
}
