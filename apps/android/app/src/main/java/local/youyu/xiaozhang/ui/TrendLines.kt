package local.youyu.xiaozhang.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.launch
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.Money
import java.math.BigDecimal
import kotlin.math.*

private const val LineDescription = "收支折线图，支持点按与左右滑动查看"
private val markerInset = 7.dp

private class AmountAxis(points: List<TrendPoint>) {
    private val low = min(0.0, points.minOf { it.net }.toDouble())
    private val high = max(0.0, points.maxOf { max(it.net, it.income) }.toDouble())
    private val rough = max(1.0, (high - low) / 4)
    private val base = 10.0.pow(floor(log10(rough)))
    private val step = ceil(listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * base >= rough } * base)
    private val bottom = floor(low / step) * step
    private val top = max(bottom + step, ceil(high / step) * step)
    val ticks = (0..((top - bottom) / step).roundToInt()).map { bottom + it * step }
    private val unitPower = when {
        max(abs(bottom), top) >= 1e10 -> 10
        max(abs(bottom), top) >= 1e6 -> 6
        else -> 2
    }
    val unit = when (unitPower) { 10 -> "亿元"; 6 -> "万元"; else -> "元" }
    fun label(cents: Double): String = BigDecimal.valueOf(cents).movePointLeft(unitPower).stripTrailingZeros().toPlainString()
    fun fraction(cents: Double): Float = ((top - cents) / (top - bottom)).toFloat()
}

@Composable internal fun TrendLines(points: List<TrendPoint>, selected: Int, select: (Int) -> Unit) {
    val p = paperColors
    val f = fusionColors
    val netColor = if (f.dark) Color(0xFF87B3FF) else Color(0xFF245DD5)
    val incomeColor = if (f.dark) Color(0xFF60DFB2) else Color(0xFF087C5D)
    val latest = remember(points) { points.indexOfLast { it.net != 0L || it.income != 0L || it.refunded != 0L } }
    FusionCard {
        Text("收支趋势（点）折线图", color = p.ink2, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        if (latest < 0) {
            PaperEmpty("该期间暂无趋势数据", "记入收支或退款后，折线图将自动绘制。")
            return@FusionCard
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            LineKey("净支出", netColor, false)
            LineKey("收入", incomeColor, true)
        }
        val index = if (selected < 0) latest else selected.coerceAtMost(points.lastIndex)
        val reduced = reducedMotion()
        val scope = rememberCoroutineScope()
        var entered by remember { mutableStateOf(false) }
        var interacted by remember(points) { mutableStateOf(false) }
        var dragging by remember { mutableStateOf(false) }
        var tap by remember { mutableIntStateOf(0) }
        val revealNet = remember(points) { Animatable(if (reduced) 1f else 0f) }
        val revealInc = remember(points) { Animatable(if (reduced) 1f else 0f) }
        val cursor = remember(points) { Animatable(index.toFloat()) }
        val pulse = remember { Animatable(1f) }
        val netDrawSpec = paperTween<Float>(420, easing = PaperMotion.Ease)
        val incDrawSpec = paperTween<Float>(380, delayMillis = 50, easing = PaperMotion.Ease)
        val cursorSpring = paperSpring<Float>(0.80f, 640f)
        val pulseSpec = paperTween<Float>(280, easing = PaperMotion.Ease)
        LaunchedEffect(points, entered, reduced, interacted) {
            if (reduced || interacted) {
                revealNet.snapTo(1f)
                revealInc.snapTo(1f)
            } else if (entered) {
                launch { revealNet.animateTo(1f, netDrawSpec) }
                launch { revealInc.animateTo(1f, incDrawSpec) }
            }
        }
        LaunchedEffect(index, reduced, dragging) {
            if (!dragging) {
                if (reduced) cursor.snapTo(index.toFloat())
                else cursor.animateTo(index.toFloat(), cursorSpring)
            }
        }
        LaunchedEffect(tap, reduced) {
            if (tap > 0 && !reduced) {
                pulse.snapTo(0f)
                pulse.animateTo(1f, pulseSpec)
            } else if (reduced) {
                pulse.snapTo(1f)
            }
        }
        fun choose(next: Int, animate: Boolean) {
            interacted = true
            dragging = false
            if (animate) tap++
            select(next.coerceIn(points.indices))
        }
        fun scrub(fracIdx: Float) {
            interacted = true
            dragging = true
            val clamped = fracIdx.coerceIn(0f, points.lastIndex.toFloat())
            scope.launch { cursor.snapTo(clamped) }
            val nearest = clamped.roundToInt().coerceIn(points.indices)
            if (nearest != index) select(nearest)
        }
        fun endScrub() {
            dragging = false
        }
        AmountPlot(
            points = points,
            selected = index,
            netColor = netColor,
            incomeColor = incomeColor,
            revealNet = { if (reduced || interacted) 1f else revealNet.value },
            revealInc = { if (reduced || interacted) 1f else revealInc.value },
            cursorPos = { if (reduced) index.toFloat() else cursor.value },
            pulse = { if (reduced) 1f else pulse.value },
            onVisible = { entered = true },
            onSelect = ::choose,
            onScrub = ::scrub,
            onScrubEnd = ::endScrub,
        )
        LineReadout(points, index, netColor, incomeColor)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("点按或左右拖动查看金额", Modifier.weight(1f), color = p.ink2, fontSize = 12.sp)
            PaperIconButton(R.drawable.ic_fn_chev_left, "上一个数据点", { choose(index - 1, true) }, size = 44.dp, iconSize = 16.dp, enabled = index > 0)
            PaperIconButton(R.drawable.ic_fn_chev_right, "下一个数据点", { choose(index + 1, true) }, size = 44.dp, iconSize = 16.dp, enabled = index < points.lastIndex)
        }
    }
}

@Composable private fun LineReadout(points: List<TrendPoint>, selected: Int, netColor: Color, incomeColor: Color) {
    val p = paperColors
    val measurer = rememberTextMeasurer()
    val amounts = remember(points) { points.map { Money.display(it.net) to Money.display(it.income) } }
    val details = remember(points) { points.map {
        "支出 ${Money.display(Math.addExact(it.net, it.refunded))}　·　退款 ${Money.display(it.refunded)}"
    } }
    val numberStyle = PaperType.statNum.copy(fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
    val detailStyle = PaperType.caption.copy(fontSize = 12.sp, color = p.ink2)
    BoxWithConstraints(Modifier.fillMaxWidth().background(fusionColors.glassSubtle, PaperShape.small).padding(12.dp)) {
        val available = constraints.maxWidth
        val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
        val stacked = remember(amounts, available, gap, measurer, numberStyle) {
            amounts.any { (net, income) ->
                max(measurer.measure(net, numberStyle, softWrap = false).size.width,
                    measurer.measure(income, numberStyle, softWrap = false).size.width) * 2 + gap > available
            }
        }
        val detailLines = remember(details, available, measurer, detailStyle) {
            details.maxOf { measurer.measure(it, detailStyle, constraints = Constraints(maxWidth = available)).lineCount }
        }
        val (net, income) = amounts[selected]
        val reduced = reducedMotion()
        val bump = remember(selected) { Animatable(if (reduced) 1f else 0.96f) }
        val bumpSpec = paperTween<Float>(170, easing = PaperMotion.Pop)
        LaunchedEffect(selected, reduced) {
            if (reduced) bump.snapTo(1f) else bump.animateTo(1f, bumpSpec)
        }
        val numMod = Modifier.graphicsLayer {
            val s = bump.value
            scaleX = s
            scaleY = s
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(points[selected].label, color = p.ink2, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            if (stacked) {
                LineAmount("净支出", net, netColor, numberStyle, numMod)
                LineAmount("收入", income, incomeColor, numberStyle, numMod)
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LineAmount("净支出", net, netColor, numberStyle, Modifier.weight(1f).then(numMod))
                LineAmount("收入", income, incomeColor, numberStyle, Modifier.weight(1f).then(numMod))
            }
            Text(details[selected], style = detailStyle, minLines = detailLines)
        }
    }
}

@Composable private fun LineAmount(label: String, value: String, color: Color, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = paperColors.ink2, fontSize = 12.sp)
        Text(value, style = style, color = color)
    }
}

private fun diamond(r: Float) = Path().apply {
    moveTo(0f, -r); lineTo(r, 0f); lineTo(0f, r); lineTo(-r, 0f); close()
}

@Composable private fun LineKey(label: String, tint: Color, income: Boolean) {
    val surface = paperColors.paper
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.size(25.dp, 14.dp)) {
            val dash = if (income) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
            drawLine(tint, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(), pathEffect = dash)
            if (income) translate(center.x, center.y) {
                val mark = diamond(3.dp.toPx())
                drawPath(mark, surface)
                drawPath(mark, tint, style = Stroke(1.5.dp.toPx()))
            } else drawCircle(tint, 2.5.dp.toPx())
        }
        Text(label, color = paperColors.ink2, fontSize = 12.sp)
    }
}

@Composable private fun AmountPlot(
    points: List<TrendPoint>,
    selected: Int,
    netColor: Color,
    incomeColor: Color,
    revealNet: () -> Float,
    revealInc: () -> Float,
    cursorPos: () -> Float,
    pulse: () -> Float,
    onVisible: () -> Unit,
    onSelect: (Int, Boolean) -> Unit,
    onScrub: (Float) -> Unit,
    onScrubEnd: () -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val axis = remember(points) { AmountAxis(points) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val tickStyle = PaperType.caption.copy(color = p.ink2, fontSize = 10.sp)
    val labels = remember(axis, measurer, tickStyle) { axis.ticks.map { measurer.measure(axis.label(it), tickStyle, softWrap = false) } }
    val unit = measurer.measure(axis.unit, tickStyle, softWrap = false)
    val dates = remember(points, measurer, tickStyle) {
        (0..4).map { (points.lastIndex * it / 4f).roundToInt() }.distinct().associateWith {
            measurer.measure(points[it].shortLabel, tickStyle, softWrap = false)
        }
    }
    val top = with(density) { (unit.size.height * 1.5f + 6.dp.toPx()) }
    val foot = with(density) { unit.size.height + 10.dp.toPx() }
    val axisWidth = with(density) { max(unit.size.width, labels.maxOf { it.size.width }).toDp() + 5.dp }
    val selectedNow by rememberUpdatedState(selected)
    val pick by rememberUpdatedState(onSelect)
    val scrubNow by rememberUpdatedState(onScrub)
    val scrubEndNow by rememberUpdatedState(onScrubEnd)
    val active = points[selected]
    Row(Modifier.fillMaxWidth().height(196.dp)) {
        Canvas(Modifier.width(axisWidth).fillMaxHeight()) {
            drawText(unit, topLeft = Offset.Zero)
            axis.ticks.forEachIndexed { i, cents ->
                val y = top + axis.fraction(cents) * (size.height - foot - top)
                drawText(labels[i], topLeft = Offset(size.width - 4.dp.toPx() - labels[i].size.width, y - labels[i].size.height / 2f))
            }
        }
        fun hitFrac(x: Float, width: Int): Float {
            val inset = with(density) { markerInset.toPx() }
            return ((x - inset) / (width - inset * 2).coerceAtLeast(1f)).coerceIn(0f, 1f) * points.lastIndex
        }
        fun hit(x: Float, width: Int): Int = hitFrac(x, width).roundToInt()
        Spacer(Modifier.weight(1f).fillMaxHeight()
            .onGloballyPositioned { if (it.boundsInWindow().height >= it.size.height / 3f) onVisible() }
            .semantics {
                contentDescription = LineDescription
                stateDescription = "${active.label}，净支出 ${Money.display(active.net)}，收入 ${Money.display(active.income)}"
                progressBarRangeInfo = ProgressBarRangeInfo(selected.toFloat(), 0f..points.lastIndex.toFloat(), points.size - 2)
                setProgress { pick(it.roundToInt().coerceIn(points.indices), true); true }
            }
            .onKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onKeyEvent false
                val next = when (it.key) {
                    Key.DirectionLeft -> selectedNow - 1
                    Key.DirectionRight -> selectedNow + 1
                    Key.MoveHome -> 0
                    Key.MoveEnd -> points.lastIndex
                    else -> return@onKeyEvent false
                }
                pick(next, true); true
            }.focusable()
            .pointerInput(points.size, density) { detectTapGestures { pick(hit(it.x, size.width), true) } }
            .pointerInput(points.size, density) {
                detectHorizontalDragGestures(
                    onDragStart = { scrubNow(hitFrac(it.x, size.width)) },
                    onDragEnd = { scrubEndNow() },
                    onDragCancel = { scrubEndNow() },
                ) { change, _ ->
                    change.consume()
                    scrubNow(hitFrac(change.position.x, size.width))
                }
            }
            .drawWithCache {
                val inset = markerInset.toPx()
                val plotWidth = size.width - 2 * inset
                val base = size.height - foot
                val zeroY = top + (base - top) * axis.fraction(0.0)
                fun x(fracIdx: Float) = inset + plotWidth * (fracIdx / points.lastIndex.coerceAtLeast(1))
                fun y(cents: Double) = top + (base - top) * axis.fraction(cents)
                fun sampleY(fracIdx: Float, getter: (TrendPoint) -> Long): Float {
                    val clamped = fracIdx.coerceIn(0f, points.lastIndex.toFloat())
                    val lo = floor(clamped).toInt().coerceIn(0, points.lastIndex)
                    val hi = (lo + 1).coerceAtMost(points.lastIndex)
                    val t = clamped - lo
                    val v = getter(points[lo]).toDouble() * (1.0 - t) + getter(points[hi]).toDouble() * t
                    return y(v)
                }
                fun pathFor(value: (TrendPoint) -> Long) = Path().apply {
                    points.forEachIndexed { i, point ->
                        val yy = y(value(point).toDouble())
                        if (i == 0) moveTo(x(i.toFloat()), yy) else lineTo(x(i.toFloat()), yy)
                    }
                }
                val netPath = pathFor { it.net }
                val netAreaPath = Path().apply {
                    moveTo(x(0f), zeroY)
                    points.forEachIndexed { i, point -> lineTo(x(i.toFloat()), y(point.net.toDouble())) }
                    lineTo(x(points.lastIndex.toFloat()), zeroY)
                    close()
                }
                val incomePath = pathFor { it.income }
                val zeroStop = ((zeroY - top) / (base - top).coerceAtLeast(1f)).coerceIn(0.06f, 0.94f)
                val areaBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to netColor.copy(alpha = if (f.dark) 0.22f else 0.16f),
                        zeroStop to netColor.copy(alpha = 0.015f),
                        1.0f to f.expense.copy(alpha = if (f.dark) 0.18f else 0.12f),
                    ),
                    startY = top,
                    endY = base,
                )
                val beamBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.18f to p.ink3.copy(alpha = 0.42f),
                        0.82f to p.ink3.copy(alpha = 0.42f),
                        1.0f to Color.Transparent,
                    ),
                    startY = top,
                    endY = base,
                )
                val guide = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))
                val solid = Stroke(2.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val dashed = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())))
                val markerBaseRadius = 4.4.dp.toPx()
                val rim = Stroke(1.8.dp.toPx())
                val sparkRadius = 11.dp.toPx()
                val haloRadius = 13.dp.toPx()
                onDrawBehind {
                    for (tick in axis.ticks) {
                        drawLine(if (tick == 0.0) p.lineStrong else p.line, Offset(inset, y(tick)), Offset(size.width - inset, y(tick)),
                            if (tick == 0.0) 1.4.dp.toPx() else 1.dp.toPx(), pathEffect = if (tick == 0.0) null else guide)
                    }
                    dates.forEach { (i, label) ->
                        val left = (x(i.toFloat()) - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                        drawText(label, topLeft = Offset(left, size.height - label.size.height))
                    }
                    val pNet = revealNet().coerceIn(0f, 1f)
                    val pInc = revealInc().coerceIn(0f, 1f)
                    if (pNet <= 0f) return@onDrawBehind

                    val cutNet = inset + plotWidth * pNet
                    val cutInc = inset + plotWidth * pInc
                    val curIdx = cursorPos().coerceIn(0f, points.lastIndex.toFloat())
                    val xx = x(curIdx)

                    if (xx <= cutNet + 0.01f) {
                        drawLine(beamBrush, Offset(xx, top), Offset(xx, base), 1.4.dp.toPx())
                    }
                    // 1. 净支出零线贴合渐变面积雾带 + 实线
                    clipRect(right = if (pNet >= 1f) size.width else cutNet) {
                        drawPath(netAreaPath, areaBrush)
                        drawPath(netPath, netColor, style = solid)
                    }
                    // 2. 收入虚线错峰绘入
                    if (pInc > 0f) {
                        clipRect(right = if (pInc >= 1f) size.width else cutInc) {
                            drawPath(incomePath, incomeColor, style = dashed)
                        }
                    }
                    // 3. 绘入笔尖光点（仅绘入中可见，绘毕隐退，保证终态与减弱动画完全一致）
                    if (pNet > 0.02f && pNet < 0.992f) {
                        val leadIdx = pNet * points.lastIndex
                        val leadCenter = Offset(x(leadIdx), sampleY(leadIdx) { it.net })
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to Color.White,
                                0.35f to netColor,
                                1f to Color.Transparent,
                                center = leadCenter,
                                radius = sparkRadius,
                            ),
                            radius = sparkRadius,
                            center = leadCenter,
                        )
                    }
                    // 4. 磁吸双标记 + 柔光外晕 + 双层水波涟漪
                    if (xx <= cutNet + 0.01f) {
                        val netCenter = Offset(xx, sampleY(curIdx) { it.net })
                        val t = pulse().coerceIn(0f, 1f)
                        val popScale = if (t < 1f) 1f + 0.24f * sin(t * PI).toFloat() else 1f
                        if (t < 1f) {
                            drawCircle(netColor.copy(alpha = (1f - t) * 0.38f), (6f + 10f * t).dp.toPx(), netCenter, style = Stroke(1.6.dp.toPx()))
                            drawCircle(netColor.copy(alpha = (1f - t) * 0.18f), (4f + 16f * t).dp.toPx(), netCenter, style = Stroke(1.1.dp.toPx()))
                        }
                        drawCircle(
                            brush = Brush.radialGradient(
                                0f to netColor.copy(alpha = if (f.dark) 0.32f else 0.20f),
                                1f to Color.Transparent,
                                center = netCenter,
                                radius = haloRadius,
                            ),
                            radius = haloRadius,
                            center = netCenter,
                        )
                        drawCircle(p.paper, 5.4.dp.toPx() * popScale, netCenter)
                        drawCircle(netColor, 5.4.dp.toPx() * popScale, netCenter, style = rim)
                        drawCircle(netColor, 2.dp.toPx() * popScale, netCenter)
                        if (xx <= cutInc + 0.01f) {
                            val marker = diamond(markerBaseRadius * popScale)
                            translate(xx, sampleY(curIdx) { it.income }) {
                                drawPath(marker, p.paper)
                                drawPath(marker, incomeColor, style = rim)
                            }
                        }
                    }
                }
            })
    }
}
