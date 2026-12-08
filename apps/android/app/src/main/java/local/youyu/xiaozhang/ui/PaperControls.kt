package local.youyu.xiaozhang.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationScope
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.launch
import local.youyu.xiaozhang.R

val PaperShadow = Color(0xff0f172a)

enum class ButtonTone { Line, Primary, Ghost, Sage, Danger }

@Composable fun PaperButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ButtonTone = ButtonTone.Line,
    small: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val press = remember { MutableInteractionSource() }
    if (tone == ButtonTone.Primary) {
        Box(
            modifier.fusionPressScale(press, 0.968f)
                .alpha(if (enabled) 1f else 0.45f)
                .clip(PaperShape.pill)
                .background(Brush.linearGradient(listOf(f.accent, f.accent2)))
                .clickable(press, null, enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            ProvideTextStyle(PaperType.body.copy(fontSize = if (small) 12.5.sp else 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)) {
                Row(
                    Modifier.heightIn(min = if (small) 34.dp else PaperSpace.tap).padding(horizontal = if (small) 13.dp else 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
        return
    }
    val (container, text, line) = when (tone) {
        ButtonTone.Line -> Triple(f.glassStrong, p.ink, f.glassBorder)
        ButtonTone.Ghost -> Triple(Color.Transparent, p.ink2, Color.Transparent)
        ButtonTone.Sage -> Triple(f.income, Color.White, f.income)
        ButtonTone.Danger -> Triple(f.expense.copy(alpha = 0.08f), f.expense, f.expense.copy(alpha = 0.35f))
        ButtonTone.Primary -> Triple(f.accent, Color.White, f.accent)
    }
    Surface(
        onClick = onClick,
        modifier = modifier.fusionPressScale(press, 0.968f).semantics { role = Role.Button }.alpha(if (enabled) 1f else 0.45f),
        enabled = enabled,
        shape = PaperShape.pill,
        color = container,
        contentColor = text,
        border = BorderStroke(1.dp, line),
        interactionSource = press,
    ) {
        ProvideTextStyle(PaperType.body.copy(fontSize = if (small) 12.5.sp else 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = text)) {
            Row(
                Modifier.heightIn(min = if (small) 34.dp else PaperSpace.tap).padding(horizontal = if (small) 12.dp else 18.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

@Composable fun PaperButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tone: ButtonTone = ButtonTone.Line,
    small: Boolean = false,
    enabled: Boolean = true,
    icon: Int? = null,
) = PaperButton(onClick, modifier, tone, small, enabled) {
    if (icon != null) Icon(painterResource(icon), null, Modifier.size(18.dp))
    Text(text)
}

@Composable fun PaperIconButton(
    icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = PaperSpace.tap,
    iconSize: Dp = 22.dp,
    tint: Color = paperColors.ink2,
    enabled: Boolean = true,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        modifier.size(size).fusionPressScale(press, 0.90f).clip(CircleShape)
            .clickable(press, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }.alpha(if (enabled) 1f else 0.45f),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(iconSize), tint = tint)
    }
}

@Composable fun PaperChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    soft: Boolean = false,
    icon: Int? = null,
) {
    val p = paperColors
    val f = fusionColors
    val press = remember { MutableInteractionSource() }
    val content by animateColorAsState(if (selected) Color.White else p.ink2, paperTween(PaperMotion.QUICK, easing = PaperMotion.Standard), label = "chipText")
    val bgMod = if (selected) Modifier.background(Brush.linearGradient(listOf(f.accent, f.accent2)))
        else Modifier.background(f.glassStrong)
    val edge = if (selected) Color.Transparent else f.glassBorder
    Row(
        modifier.fusionPressScale(press, 0.96f).heightIn(min = if (small) 32.dp else 34.dp).clip(PaperShape.pill).then(bgMod)
            .drawBehind {
                if (!selected) {
                    val stroke = 1.dp.toPx()
                    drawRoundRect(
                        edge,
                        Offset(stroke / 2, stroke / 2),
                        Size(size.width - stroke, size.height - stroke),
                        CornerRadius(size.height / 2),
                        style = Stroke(stroke, pathEffect = if (soft) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null),
                    )
                }
            }
            .selectable(selected, interactionSource = press, indication = null, role = Role.Tab, onClick = onClick)
            .padding(horizontal = if (small) 11.dp else 13.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), null, Modifier.size(16.dp), tint = content)
        Text(text, color = content, fontSize = if (small) 12.5.sp else 13.sp, lineHeight = 18.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable fun SegSwitch(
    items: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    type: Boolean = false,
    position: Float? = null,
    toolbarStyle: Boolean = false,
    compactThumb: Boolean = false,
    prominent: Boolean = false,
    weights: List<Float>? = null,
) {
    val p = paperColors
    val f = fusionColors
    val slide by animateFloatAsState(selected.toFloat(), paperTween(280, easing = PaperMotion.Overshoot), label = "segSlide")
    val at = position ?: slide
    val wList = remember(weights, items.size) {
        if (weights != null && weights.size == items.size) weights else List(items.size) { 1f }
    }
    val trackBg = when {
        prominent && !f.dark -> Color(0x160F172A)
        prominent && f.dark -> Color(0x70060A14)
        toolbarStyle && !f.dark -> Color.White.copy(alpha = 0.44f)
        toolbarStyle && f.dark -> f.glassSubtle
        type -> f.glass
        else -> f.glassSubtle
    }
    val trackBorder = when {
        prominent && !f.dark -> Color(0x1F0F172A)
        prominent && f.dark -> f.glassBorder
        toolbarStyle && !f.dark -> Color.White.copy(alpha = 0.30f)
        toolbarStyle && f.dark -> f.glassBorder
        else -> f.glassBorder
    }
    val thumbFill = if (toolbarStyle && !f.dark) Color.White else f.glassStrong

    Row(
        modifier.fillMaxWidth().clip(PaperShape.pill).background(trackBg)
            .border(if (toolbarStyle) 0.75.dp else 1.dp, trackBorder, PaperShape.pill).padding(3.dp)
            .drawBehind {
                if (selected !in items.indices) return@drawBehind
                val gap = 2.dp.toPx()
                val usableW = (size.width - gap * (items.size - 1)).coerceAtLeast(1f)
                val totalW = wList.sum().coerceAtLeast(1f)
                val segWidths = wList.map { usableW * (it / totalW) }
                val segLefts = buildList(items.size) {
                    var cur = 0f
                    segWidths.forEach { w -> add(cur); cur += w + gap }
                }
                val lastIdx = items.lastIndex.coerceAtLeast(0)
                val lo = at.toInt().coerceIn(0, lastIdx)
                val hi = (lo + 1).coerceAtMost(lastIdx)
                val frac = (at - lo).coerceIn(-0.18f, 1.18f)
                val x = (segLefts[lo] + (segLefts[hi] - segLefts[lo]) * frac).coerceIn(0f, (size.width - segWidths[lo]).coerceAtLeast(0f))
                val thumbW = (segWidths[lo] + (segWidths[hi] - segWidths[lo]) * frac.coerceIn(0f, 1f)).coerceAtLeast(1f)
                val r = CornerRadius(size.height / 2)
                if (prominent) {
                    drawRoundRect(f.accent.copy(alpha = if (f.dark) 0.34f else 0.24f), Offset(x, 1.5.dp.toPx()), Size(thumbW, size.height), r)
                    drawRoundRect(
                        Brush.linearGradient(listOf(f.accent, f.accent2), Offset(x, 0f), Offset(x + thumbW, size.height)),
                        Offset(x, 0f),
                        Size(thumbW, size.height),
                        r,
                    )
                } else {
                    val inset = if (compactThumb) 2.dp.toPx() else 0f
                    val thumbSize = Size((thumbW - 2 * inset).coerceAtLeast(1f), size.height - 2 * inset)
                    drawRoundRect(PaperShadow.copy(alpha = if (f.dark) 0.24f else if (toolbarStyle) 0.06f else 0.08f), Offset(x + inset, inset + 1.dp.toPx()), thumbSize, r)
                    drawRoundRect(thumbFill, Offset(x + inset, inset), thumbSize, r)
                }
            }
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEachIndexed { index, title ->
            val active = selected == index
            val targetInk = when {
                prominent && active -> Color.White
                prominent -> p.ink2
                active -> p.ink
                else -> p.ink3
            }
            val ink by animateColorAsState(targetInk, paperTween(PaperMotion.QUICK, easing = PaperMotion.Standard), label = "segText")
            val press = remember(index) { MutableInteractionSource() }
            Box(
                Modifier.weight(wList[index]).clip(PaperShape.pill)
                    .selectable(active, interactionSource = press, indication = null, role = Role.Tab) { onSelect(index) }
                    .heightIn(min = if (type) 38.dp else if (toolbarStyle) 30.dp else 32.dp)
                    .padding(horizontal = if (toolbarStyle) 2.dp else 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    title, color = ink, fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = if (type) 14.sp else if (toolbarStyle) 11.5.sp else 12.sp,
                    lineHeight = 16.sp, textAlign = TextAlign.Center, maxLines = 1,
                )
            }
        }
    }
}

@Composable fun SearchBox(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = paperColors
    val f = fusionColors
    Row(
        modifier.fillMaxWidth().heightIn(min = PaperSpace.tap).clip(PaperShape.field).background(f.glassStrong)
            .border(1.dp, f.glassBorder, PaperShape.field).padding(start = 12.dp, end = if (trailing == null) 12.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_fn_search), null, Modifier.size(18.dp), tint = p.ink3)
        BasicTextField(
            value, onValueChange, Modifier.weight(1f).semantics { contentDescription = placeholder }, singleLine = true,
            textStyle = PaperType.body.copy(fontSize = 14.sp, color = p.ink), cursorBrush = SolidColor(f.accent),
            decorationBox = { inner ->
                Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, color = p.ink4, fontSize = 14.sp, maxLines = 1)
                    inner()
                }
            },
        )
        trailing?.invoke()
    }
}

@Composable fun FieldLabel(text: String, hint: String? = null) {
    val p = paperColors
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        Text(text, color = p.ink3, fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.06.em, fontWeight = FontWeight.SemiBold)
        if (hint != null) Text(hint, color = p.ink4, fontSize = 11.sp, lineHeight = 16.sp)
    }
}

@Composable fun PaperField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String? = null,
    placeholder: String? = null,
    error: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
) {
    val p = paperColors
    val f = fusionColors
    var focused by remember { mutableStateOf(false) }
    val edge by animateColorAsState(if (focused) f.accent else f.glassBorder, paperTween(PaperMotion.QUICK, easing = PaperMotion.Standard), label = "fieldEdge")
    Column(modifier.fillMaxWidth()) {
        BasicTextField(
            value, onValueChange, Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
            enabled = enabled, singleLine = singleLine, minLines = if (singleLine) 1 else maxOf(minLines, 3),
            keyboardOptions = keyboardOptions, textStyle = PaperType.body.copy(color = p.ink), cursorBrush = SolidColor(f.accent),
            decorationBox = { inner ->
                Column {
                    FieldLabel(label, hint)
                    Box(
                        Modifier.fillMaxWidth()
                            .drawBehind {
                                if (focused) {
                                    val ring = 3.dp.toPx()
                                    drawRoundRect(f.accent.copy(alpha = 0.16f), Offset(-ring, -ring), Size(size.width + ring * 2, size.height + ring * 2), CornerRadius(17.dp.toPx()))
                                }
                            }
                            .heightIn(min = PaperSpace.tap).clip(PaperShape.field).background(f.glassStrong)
                            .border(1.dp, edge, PaperShape.field).padding(horizontal = 12.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (value.isEmpty() && placeholder != null) Text(placeholder, color = p.ink4, fontSize = 15.sp)
                        inner()
                    }
                }
            },
        )
        if (error != null) Text(error, color = f.expense, fontSize = 11.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable fun AmountField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "金额（元）",
    placeholder: String = "0.00",
) {
    val p = paperColors
    val f = fusionColors
    BasicTextField(
        value, onValueChange, modifier.fillMaxWidth(),
        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = PaperType.amountInput.copy(color = p.ink), cursorBrush = SolidColor(f.accent),
        decorationBox = { inner ->
            Column {
                FieldLabel(label)
                Row(
                    Modifier.fillMaxWidth().drawBehind {
                        val line = 2.dp.toPx()
                        drawRect(f.accent, Offset(0f, size.height - line), Size(size.width, line))
                    }.padding(start = 2.dp, end = 2.dp, top = 4.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text("¥", color = p.ink2, fontSize = 22.sp, modifier = Modifier.alignByBaseline())
                    Box(Modifier.weight(1f).alignByBaseline()) {
                        if (value.isEmpty()) Text(placeholder, style = PaperType.amountInput, color = p.ink4)
                        inner()
                    }
                }
            }
        },
    )
}

/**
 * 弹性流光开关：支持外部透传 interactionSource，使整行点击同样触发按压滑块横向拉伸与过冲滑移。
 */
@Composable fun PaperSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null,
) {
    val p = paperColors
    val f = fusionColors
    val press = interactionSource ?: remember { MutableInteractionSource() }
    val down by press.collectIsPressedAsState()
    val trackOff = if (f.dark) Color(0x4D94A3B8) else Color(0x4764748B)
    val track by animateColorAsState(if (checked) f.income else trackOff, paperTween(220, easing = PaperMotion.Standard), label = "track")
    val thumbW by animateDpAsState(if (down) 25.dp else 20.dp, paperTween(140, easing = PaperMotion.Standard), label = "thumbW")
    val targetShift = if (checked) (40.dp - thumbW) else 0.dp
    val shift by animateDpAsState(targetShift, paperTween(240, easing = PaperMotion.SwitchEase), label = "thumbShift")
    val toggle = if (onCheckedChange != null) Modifier.toggleable(checked, interactionSource = press, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange) else Modifier
    Box(
        modifier.then(toggle).alpha(if (enabled) 1f else 0.45f).size(46.dp, 26.dp).clip(PaperShape.pill)
            .background(track).padding(3.dp),
    ) {
        Box(
            Modifier.offset(x = shift).size(thumbW, 20.dp)
                .shadow(2.dp, PaperShape.pill, ambientColor = PaperShadow, spotColor = PaperShadow)
                .background(Color.White, PaperShape.pill)
        )
    }
}

@Composable fun PaperFab(
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int = R.drawable.ic_fn_plus,
    open: Boolean = false,
) {
    val f = fusionColors
    val press = remember { MutableInteractionSource() }
    val down by press.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.90f else 1f, paperTween(200, easing = PaperMotion.Pop), label = "fabScale")
    val rot by animateFloatAsState(if (down || open) 45f else 0f, paperTween(220, easing = PaperMotion.Pop), label = "fabRot")
    Box(
        modifier.size(58.dp).graphicsLayer { scaleX = scale; scaleY = scale; rotationZ = rot }
            .shadow(10.dp, CircleShape, ambientColor = f.accent, spotColor = f.accent)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(f.accent, f.accent2)))
            .clickable(press, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = Color.White)
    }
}

private class DockTrail(initialTab: Float) {
    private data class Sample(val time: Long, val tab: Float)
    private val samples = ArrayDeque<Sample>()
    var tab by mutableFloatStateOf(initialTab)
        private set

    fun record(now: Long, body: Float, lagNanos: Long) {
        val cutoff = now - lagNanos
        samples.addLast(Sample(now, body))
        while (samples.size > 1 && samples[1].time <= cutoff) samples.removeFirst()
        val first = samples.first()
        val next = samples.getOrNull(1)
        tab = if (next == null || cutoff <= first.time) first.tab else {
            val fraction = (cutoff - first.time).toFloat() / (next.time - first.time)
            first.tab + (next.tab - first.tab) * fraction
        }
    }

    fun settle(body: Float) {
        samples.clear()
        tab = body
    }
}

/** 一条闭合轮廓从当前水滴延伸到稍早的实际位置。 */
@Composable fun <T> PaperTabBar(
    items: List<T>,
    selected: T,
    title: (T) -> String,
    icon: (T) -> Int,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    badge: (T) -> Int? = { null },
) {
    val p = paperColors
    val f = fusionColors
    val reduced = reducedMotion()
    val index = items.indexOf(selected).coerceAtLeast(0)
    val position = remember(reduced) { AnimationState(index.toFloat()) }
    val trail = remember(position) { DockTrail(index.toFloat()) }
    var tabVelocity by remember(position) { mutableFloatStateOf(0f) }
    var rippleProgress by remember(position, index) { mutableFloatStateOf(1f) }
    val leadIn = paperSpring<Float>(dampingRatio = 1f, stiffness = 81f, visibilityThreshold = 0.001f)
    val travel = paperSpring<Float>(dampingRatio = 1f, stiffness = 441f, visibilityThreshold = 0.001f)
    val spread = paperTween<Float>(240, easing = LinearEasing)
    LaunchedEffect(position, index) {
        if (reduced) return@LaunchedEffect
        val target = index.toFloat()
        val crossing = abs(target - position.value) > 1.45f
        val lagNanos = if (crossing) 96_000_000L else 72_000_000L
        val durationScale = coroutineContext[MotionDurationScale]
        fun AnimationScope<Float, AnimationVector1D>.track() {
            tabVelocity = velocity
            trail.record(lastFrameTimeNanos, value, (lagNanos * (durationScale?.scaleFactor ?: 1f)).toLong())
        }

        if (crossing) {
            var firstFrame: Long? = null
            position.animateTo(target, leadIn) {
                track()
                val start = firstFrame ?: lastFrameTimeNanos.also { firstFrame = it }
                if (lastFrameTimeNanos - start >= 46_000_000L * (durationScale?.scaleFactor ?: 1f)) {
                    cancelAnimation()
                }
            }
        }
        var arrived = false
        position.animateTo(target, travel, sequentialAnimation = crossing) {
            track()
            if (crossing && !arrived && abs(target - value) < 0.13f) {
                arrived = true
                launch {
                    animate(0f, 1f, animationSpec = spread) { value, _ -> rippleProgress = value }
                }
            }
        }
        tabVelocity = 0f
        trail.settle(position.value)
    }
    val deformation by remember(position) { derivedStateOf { tabVelocity / (16f + abs(tabVelocity)) } }
    val drop = remember { Path() }

    val dockShape = RoundedCornerShape(31.dp)
    Box(
        modifier.fillMaxWidth().height(PaperSpace.nav)
            .clip(dockShape)
            .background(f.dockBg)
            .border(1.dp, f.dockBorder, dockShape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (items.isEmpty() || size.isEmpty()) return@Canvas
            val cell = size.width / items.size
            val radius = minOf(cell, size.height) * 0.48f
            val tab = if (reduced) index.toFloat() else position.value.coerceIn(0f, items.lastIndex.toFloat())
            val tabX = (tab + 0.5f) * cell
            val rtl = layoutDirection == LayoutDirection.Rtl
            val cx = if (rtl) size.width - tabX else tabX
            val cy = size.height / 2f
            val flow = if (rtl) -deformation else deformation

            val progress = rippleProgress
            if (!reduced && progress < 1f) {
                val targetX = (index + 0.5f) * cell
                val centerX = if (rtl) size.width - targetX else targetX
                val ringX = radius * (0.86f + 0.60f * progress)
                val ringY = radius * (0.78f + 0.38f * progress)
                val remaining = 1f - progress
                drawOval(
                    color = f.accent.copy(alpha = 0.42f * remaining * sqrt(remaining)),
                    topLeft = Offset(centerX - ringX, cy - ringY),
                    size = Size(ringX * 2f, ringY * 2f),
                    style = Stroke(1.3.dp.toPx()),
                )
            }

            // Ease the extension into the available space without pinning either tip to the edge.
            val room = minOf(cx, size.width - cx) - radius
            val wanted = radius * 1.2f * abs(flow)
            val extra = wanted * room / (wanted + room)
            val rx = radius + extra
            val ry = radius * radius / rx
            val lag = if (reduced) 0f else (tab - trail.tab) * cell * (if (rtl) -1f else 1f)
            val wakeX = cx - 0.9f * lag
            val left = minOf(cx - rx, wakeX - radius)
            val right = maxOf(cx + rx, wakeX + radius)
            val top = cy - ry
            val bottom = cy + ry
            val crest = cx + flow * extra * 0.55f
            val taper = lag / (radius + abs(lag))
            val leftTaper = maxOf(0f, taper)
            val rightTaper = maxOf(0f, -taper)

            // The rear curves narrow toward the recorded track; the front retains its rounded nose.
            val kappa = 0.5522848f
            val leftHandle = (crest - left) * kappa * (1f - 0.58f * leftTaper)
            val rightHandle = (right - crest) * kappa * (1f - 0.58f * rightTaper)
            val leftTip = ry * kappa * (1f - leftTaper)
            val rightTip = ry * kappa * (1f - rightTaper)
            drop.reset()
            drop.moveTo(crest, top)
            drop.cubicTo(crest + rightHandle, top, right, cy - rightTip, right, cy)
            drop.cubicTo(right, cy + rightTip, crest + rightHandle, bottom, crest, bottom)
            drop.cubicTo(crest - leftHandle, bottom, left, cy + leftTip, left, cy)
            drop.cubicTo(left, cy - leftTip, crest - leftHandle, top, crest, top)
            drop.close()

            drawPath(drop, Brush.linearGradient(
                listOf(f.accent.copy(alpha = (if (f.dark) 0.32f else 0.22f) * (1f - 0.55f * leftTaper)),
                    f.accent2.copy(alpha = (if (f.dark) 0.24f else 0.16f) * (1f - 0.55f * rightTaper))),
                Offset(left, top), Offset(right, bottom),
            ))
            drawPath(drop, Brush.verticalGradient(
                listOf(Color.White.copy(alpha = if (f.dark) 0.32f else 0.68f), Color.Transparent),
                startY = top, endY = cy - ry * 0.12f,
            ))
            drawPath(drop, f.accent.copy(alpha = if (f.dark) 0.42f else 0.32f), style = Stroke(1.15.dp.toPx()))
        }
        Row(Modifier.fillMaxSize().selectableGroup()) {
            items.forEach { item ->
                val active = item == selected
                val targetTint = if (active) f.accent else p.ink3
                val tint = if (reduced) targetTint else
                    animateColorAsState(targetTint, paperTween(180, easing = PaperMotion.Standard), label = "tab").value
                val interaction = remember(item) { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val pressScale by animateFloatAsState(if (pressed) 0.90f else 1f, paperTween(120, easing = PaperMotion.Standard), label = "tabPress")
                val focused by interaction.collectIsFocusedAsState()
                val keyboardFocus = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
                val focusOutline = if (keyboardFocus) Modifier.border(2.dp, f.accent, PaperShape.small) else Modifier
                Box(
                    Modifier.weight(1f).fillMaxHeight().then(focusOutline)
                        .selectable(active, interactionSource = interaction, indication = null, role = Role.Tab) { onSelect(item) }
                ) {
                    Column(
                        Modifier.align(Alignment.Center).graphicsLayer { scaleX = if (reduced) 1f else pressScale; scaleY = scaleX },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            painterResource(icon(item)), null,
                            Modifier.size(20.dp).graphicsLayer {
                                val stretch = if (active && !reduced) abs(deformation) else 0f
                                scaleX = 1f + 0.10f * stretch
                                scaleY = scaleX
                                translationY = -2.5.dp.toPx() * stretch
                            },
                            tint = tint,
                        )
                        Text(
                            title(item),
                            color = tint,
                            style = PaperType.tab.copy(fontSize = 10.5.sp, lineHeight = 14.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                    badge(item)?.let { count ->
                        Box(
                            Modifier.align(Alignment.TopCenter).offset(x = 14.dp, y = 4.dp)
                                .heightIn(min = 15.dp).widthIn(min = 15.dp)
                                .clip(PaperShape.pill).background(f.expense).padding(horizontal = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(count.toString(), color = Color.White, fontSize = 9.5.sp, lineHeight = 14.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable fun PrimaryButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    PaperButton(onClick, modifier, ButtonTone.Primary, false, enabled, content)
@Composable fun LineButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    PaperButton(onClick, modifier, ButtonTone.Line, false, enabled, content)
@Composable fun GhostButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    PaperButton(onClick, modifier, ButtonTone.Ghost, true, enabled, content)
