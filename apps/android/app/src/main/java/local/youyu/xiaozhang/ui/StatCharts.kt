package local.youyu.xiaozhang.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import local.youyu.xiaozhang.store.*
import java.time.YearMonth
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal val FusionChartPalette = listOf(
    Color(0xFF2563EB), Color(0xFF06B6D4), Color(0xFF10B981), Color(0xFFF59E0B),
    Color(0xFFE11D48), Color(0xFF8B5CF6), Color(0xFFEC4899), Color(0xFF14B8A6),
    Color(0xFFF97316), Color(0xFF3B82F6), Color(0xFF6366F1), Color(0xFF0EA5E9),
)

internal data class TrendPoint(val label: String, val shortLabel: String, val net: Long, val income: Long, val refunded: Long = 0L)

private fun darkenColor(c: Color, factor: Float): Color =
    Color(
        red = (c.red * (1f - factor)).coerceIn(0f, 1f),
        green = (c.green * (1f - factor)).coerceIn(0f, 1f),
        blue = (c.blue * (1f - factor)).coerceIn(0f, 1f),
        alpha = c.alpha,
    )

private fun lightenColor(c: Color, factor: Float): Color =
    Color(
        red = (c.red + (1f - c.red) * factor).coerceIn(0f, 1f),
        green = (c.green + (1f - c.green) * factor).coerceIn(0f, 1f),
        blue = (c.blue + (1f - c.blue) * factor).coerceIn(0f, 1f),
        alpha = c.alpha,
    )

private fun donutWedgePath(cx: Float, cy: Float, rIn: Float, rOut: Float, start: Float, sweep: Float): Path {
    val outer = Rect(cx - rOut, cy - rOut, cx + rOut, cy + rOut)
    val inner = Rect(cx - rIn, cy - rIn, cx + rIn, cy + rIn)
    return Path().apply {
        if (sweep >= 360f) {
            fillType = PathFillType.EvenOdd
            addOval(outer)
            addOval(inner)
        } else {
            arcTo(outer, start, sweep, true)
            arcTo(inner, start + sweep, -sweep, false)
            close()
        }
    }
}

private data class PaintedSector(
    val category: String, val color: Color, val pop: Float,
    val cx: Float, val topCy: Float, val baseCy: Float,
    val innerRadius: Float, val outerRadius: Float,
    val startAngle: Float, val sweepAngle: Float,
    val depth: Float,
    val top: Path, val base: Path,
)

private fun Density.donutSectors(
    entries: List<Map.Entry<String, Long>>, total: Long, center: Float, outer: Float, inner: Float,
    progress: Float, pops: List<Float>,
): List<PaintedSector> {
    val limit = 360.0 * progress - 90.0
    var cumulative = 0L
    val staticDepth = 2.2.dp.toPx()
    val liftMax = 7.6.dp.toPx()
    return buildList {
        entries.forEachIndexed { index, entry ->
            val start = 360.0 * cumulative / total - 90.0
            cumulative += entry.value
            val end = 360.0 * cumulative / total - 90.0
            val gap = if (entries.size == 1) 0.0 else minOf((end - start) * 0.15, 2.8)
            val first = start + gap / 2
            val sweep = (minOf(end - gap / 2, limit) - first).toFloat()
            if (sweep <= 0f) return@forEachIndexed
            val angle = first.toFloat()
            val pop = pops[index].coerceIn(0f, 1.08f)
            // 方案 1（底座钉死原位 · 原地垂直拔起）：零径向偏移，底座始终锚定于 center，顶面沿 -Y 垂直拔起。
            val extraLift = liftMax * pop
            val topCy = center - extraLift
            val depth = staticDepth + extraLift
            add(
                PaintedSector(
                    category = entry.key,
                    color = FusionChartPalette[index % FusionChartPalette.size],
                    pop = pop,
                    cx = center,
                    topCy = topCy,
                    baseCy = center + staticDepth,
                    innerRadius = inner,
                    outerRadius = outer,
                    startAngle = angle,
                    sweepAngle = sweep,
                    depth = depth,
                    top = donutWedgePath(center, topCy, inner, outer, angle, sweep),
                    base = donutWedgePath(center, center, inner, outer, angle, sweep),
                )
            )
        }
    }
}

private fun pct(value: Long, total: Long) =
    java.lang.String.format(java.util.Locale.ROOT, "%.1f%%", 100.0 * value / total)

@Composable private fun ChartHead(title: String, note: String) {
    val p = paperColors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, Modifier.weight(1f), color = p.ink2, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(note, color = p.ink3, fontSize = 11.5.sp)
    }
}

/**
 * 统计环图：流光高对比配色、弧线绘制动画、点击扇区或 8 列色标双向弹性弹出/缩回、
 * 点击空白区域自动缩回，环图下方固定一排 8 列无金额色标（超出 8 个自动换行）。
 */
@Composable internal fun CategoryChart(
    data: LedgerView,
    totals: PeriodTotals,
    showCategory: (String) -> Unit,
    selectedCat: String? = null,
    onSelectCat: ((String?) -> Unit)? = null,
) {
    val p = paperColors
    val f = fusionColors
    val sorted = remember(totals.categories) { totals.categories.entries.sortedByDescending { it.value } }
    val positive = remember(sorted) { sorted.filter { it.value > 0L } }
    val showDonut = positive.isNotEmpty() && sorted.none { it.value < 0L }
    val posTotal = positive.sumOf { it.value }.coerceAtLeast(1L)
    var localSelectedCat by rememberSaveable(totals) { mutableStateOf<String?>(null) }
    val activeCat = if (onSelectCat != null) selectedCat else localSelectedCat
    val setSelected: (String?) -> Unit = { next ->
        if (onSelectCat != null) onSelectCat(next) else localSelectedCat = next
    }
    val blankTapSource = remember { MutableInteractionSource() }

    FusionCard(
        Modifier.fusionStagger(1)
            .clickable(interactionSource = blankTapSource, indication = null) {
                if (activeCat != null) setSelected(null)
            }
    ) {
        ChartHead(
            if (showDonut || sorted.isEmpty()) "分类占比（点）扇形图" else "分类净额",
            "${sorted.size} 个分类",
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.width(IntrinsicSize.Max).semantics(mergeDescendants = true) {}) {
                Text("本期净支出", style = PaperType.note, color = p.ink2)
                Text(Money.display(totals.net), Modifier.fillMaxWidth(), style = PaperType.statNum, color = p.ink)
            }
            Column(Modifier.width(IntrinsicSize.Max).semantics(mergeDescendants = true) {}) {
                Text("本期收入", style = PaperType.note, color = p.ink2)
                Text(Money.display(totals.income), Modifier.fillMaxWidth(), style = PaperType.statNum, color = p.sageDeep)
            }
        }
        if (sorted.isEmpty()) {
            PaperEmpty("本期没有支出或退款", "保存支出或退款后，环图与占比会按实际金额计算。")
        } else if (showDonut) {
            val reduced = reducedMotion()
            val reveal = remember(totals) { Animatable(if (reduced) 1f else 0f) }
            val revealSpec = paperTween<Float>(540, easing = PaperMotion.Ease)
            LaunchedEffect(totals, revealSpec) { reveal.animateTo(1f, revealSpec) }

            // 每个扇区独立双向动画：点选弹出（Pop 过冲），取消选中或切扇区平滑缩回（Ease）
            val popInSpec = paperTween<Float>(260, easing = PaperMotion.Pop)
            val popOutSpec = paperTween<Float>(220, easing = PaperMotion.Ease)
            val slicePops = positive.map { entry ->
                val isSel = activeCat == entry.key
                animateFloatAsState(
                    targetValue = if (isSel) 1f else 0f,
                    animationSpec = if (isSel) popInSpec else popOutSpec,
                    label = "slicePop_${entry.key}",
                )
            }
            val dimFrac by animateFloatAsState(
                targetValue = if (positive.any { it.key == activeCat }) 1f else 0f,
                animationSpec = popOutSpec,
                label = "donutDim",
            )

            // 中心金额切换轻弹（选中与缩回均柔和过渡）
            val numPop = remember(activeCat) { Animatable(if (reduced) 1f else 0.90f) }
            val numPopSpec = paperTween<Float>(220, easing = PaperMotion.Pop)
            LaunchedEffect(activeCat, numPopSpec) { numPop.animateTo(1f, numPopSpec) }

            val activeEntry = activeCat?.let { id -> sorted.find { it.key == id } }
            val centerTitle = activeEntry?.let { "${data.category(it.key).name} · ${pct(it.value, posTotal)}" } ?: "期间净支出"
            val centerAmount = Money.display(activeEntry?.value ?: totals.net)
            val amountStyle = PaperType.statNum.copy(color = p.ink, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current

            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val diameter = minOf(maxWidth, 234.dp)
                val center = with(density) { diameter.roundToPx() / 2f }
                val stroke = with(density) { 26.dp.toPx() }
                val outer = with(density) { (center - 20.dp.toPx()).coerceAtLeast(stroke + 4f) }
                val inner = with(density) { (outer - stroke).coerceAtLeast(16.dp.toPx()) }
                val sectorGeometry = remember(positive, center, density, reduced, reveal, slicePops) {
                    derivedStateOf { density.donutSectors(positive, posTotal, center, outer, inner,
                        if (reduced) 1f else reveal.value, slicePops.map { it.value }) }
                }
                val capacity = with(density) { (diameter * 0.56f).roundToPx() }
                val fits = remember(sorted, totals.net, capacity, amountStyle, measurer) {
                    (sorted.map { it.value } + totals.net).all { amount ->
                        measurer.measure(Money.display(amount), amountStyle, softWrap = false).size.width <= capacity
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
                        Canvas(
                            Modifier.fillMaxSize()
                                .semantics { contentDescription = "分类净支出占比" }
                                .pointerInput(sectorGeometry, activeCat) {
                                    val scale = 8f
                                    val matrix = android.graphics.Matrix().apply { setScale(scale, scale) }
                                    val scaledPath = android.graphics.Path()
                                    val sample = android.graphics.Region()
                                    val intersection = android.graphics.Region()
                                    fun hits(path: Path): Boolean {
                                        path.asAndroidPath().transform(matrix, scaledPath)
                                        return intersection.setPath(scaledPath, sample)
                                    }
                                    detectTapGestures { pos ->
                                        val x = (pos.x * scale).toInt()
                                        val y = (pos.y * scale).toInt()
                                        sample.set(x, y, x + 1, y + 1)
                                        val ordered = sectorGeometry.value.sortedByDescending { it.pop }
                                        val hit = ordered.firstOrNull { sector -> hits(sector.top) }
                                            ?: ordered.firstOrNull { sector -> hits(sector.base) }
                                        setSelected(hit?.category?.takeUnless { it == activeCat })
                                    }
                                },
                        ) {
                            val midR = (outer + inner) / 2f
                            drawArc(p.line, 0f, 360f, false, Offset(center - midR, center - midR),
                                Size(midR * 2f, midR * 2f), style = Stroke(stroke))
                            drawArc(
                                if (f.dark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.65f),
                                0f, 360f, false,
                                Offset(center - outer, center - outer + 1.5.dp.toPx()),
                                Size(outer * 2f, outer * 2f),
                                style = Stroke(1.2.dp.toPx()),
                            )

                            // 画家顺序：先绘静止基座扇区，最后在最高层绘垂直拔起的 3D 水晶块
                            sectorGeometry.value.sortedBy { it.pop }.forEach { s ->
                                val sp = s.pop.coerceIn(0f, 1f)
                                val alpha = (1f - 0.60f * dimFrac * (1f - sp)).coerceIn(0.36f, 1f)
                                val scx = s.cx
                                val scy = s.topCy
                                val rIn = s.innerRadius
                                val rOut = s.outerRadius
                                val topPath = s.top

                                // 1. 紧贴原底座的同心接触柔影（仅拔起时渐显）
                                if (sp > 0.01f) {
                                    val shadowTint = if (f.dark) Color.Black else darkenColor(s.color, 0.68f)
                                    val shadow1 = donutWedgePath(scx, s.baseCy + 1.4.dp.toPx() * sp, rIn, rOut, s.startAngle, s.sweepAngle)
                                    val shadow2 = donutWedgePath(scx, s.baseCy + 3.2.dp.toPx() * sp, rIn - 0.8.dp.toPx(), rOut + 0.8.dp.toPx(), s.startAngle, s.sweepAngle)
                                    drawPath(shadow2, shadowTint.copy(alpha = 0.11f * sp))
                                    drawPath(shadow1, shadowTint.copy(alpha = 0.20f * sp))
                                }

                                // 2. 多段圆柱光照 3D 挤出厚壁（严丝合缝填满顶面与原底座之间，不裁切）
                                val layers = if (sp > 0.01f) 7 else 2
                                for (l in layers downTo 1) {
                                    val frac = l.toFloat() / layers
                                    val dy = s.depth * frac
                                    val shade = if (frac > 0.80f) 0.36f else (0.54f - 0.16f * (1f - frac))
                                    val layerPath = donutWedgePath(scx, scy + dy, rIn, rOut, s.startAngle, s.sweepAngle)
                                    drawPath(layerPath, darkenColor(s.color, shade).copy(alpha = alpha))
                                }
                                if (sp > 0.02f) {
                                    // 底部外弧环境反光棱
                                    val rimArcR = rOut - 0.6.dp.toPx()
                                    val rimY = scy + s.depth * 0.86f
                                    drawArc(
                                        color = lightenColor(s.color, 0.32f).copy(alpha = alpha * 0.42f * sp),
                                        startAngle = s.startAngle,
                                        sweepAngle = s.sweepAngle,
                                        useCenter = false,
                                        topLeft = Offset(scx - rimArcR, rimY - rimArcR),
                                        size = Size(rimArcR * 2f, rimArcR * 2f),
                                        style = Stroke(1.2.dp.toPx()),
                                    )
                                }

                                // 3. 水晶顶面三段光学渐变
                                drawPath(
                                    path = topPath,
                                    brush = Brush.linearGradient(
                                        colorStops = arrayOf(
                                            0.00f to lightenColor(s.color, 0.22f + 0.34f * sp).copy(alpha = alpha),
                                            0.42f to lightenColor(s.color, 0.05f * sp).copy(alpha = alpha),
                                            1.00f to darkenColor(s.color, 0.14f + 0.16f * sp).copy(alpha = alpha),
                                        ),
                                        start = Offset(scx - rOut * 0.4f, scy - rOut),
                                        end = Offset(scx + rOut * 0.4f, scy + rOut),
                                    ),
                                )

                                // 4. 斜向镜面高光带 + 双倒角亮白浮雕内棱线
                                clipPath(topPath) {
                                    drawRect(
                                        brush = Brush.linearGradient(
                                            colorStops = arrayOf(
                                                0.00f to Color.White.copy(alpha = (0.12f + 0.42f * sp) * alpha),
                                                0.48f to Color.White.copy(alpha = (0.04f + 0.10f * sp) * alpha),
                                                1.00f to Color.Transparent,
                                            ),
                                            start = Offset(scx - rOut, scy - rOut),
                                            end = Offset(scx + rOut * 0.60f, scy + rOut * 0.50f),
                                        ),
                                        topLeft = Offset(scx - rOut, scy - rOut),
                                        size = Size(rOut * 2f, rOut * 2f),
                                    )
                                    drawPath(
                                        path = topPath,
                                        brush = Brush.verticalGradient(
                                            listOf(
                                                Color.White.copy(alpha = (0.34f + 0.62f * sp) * alpha),
                                                Color.White.copy(alpha = (0.12f + 0.16f * sp) * alpha),
                                                Color.Black.copy(alpha = (0.14f + 0.20f * sp) * alpha),
                                            ),
                                            startY = scy - rOut,
                                            endY = scy + rOut,
                                        ),
                                        style = Stroke((1.4f + 1.4f * sp).dp.toPx()),
                                    )
                                }
                            }
                        }
                        Column(
                            Modifier.graphicsLayer {
                                val scale = if (reduced) 1f else numPop.value
                                scaleX = scale; scaleY = scale
                                alpha = 0.55f + 0.45f * ((scale - 0.90f) / 0.10f).coerceIn(0f, 1f)
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(centerTitle, color = p.ink3, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (fits) Text(centerAmount, Modifier.width(diameter * 0.56f), style = amountStyle, textAlign = TextAlign.Center, maxLines = 1)
                        }
                    }
                    if (!fits) Text(centerAmount, Modifier.fillMaxWidth(), style = amountStyle, textAlign = TextAlign.Center)
                }
            }

            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                sorted.chunked(8).forEachIndexed { rowIdx, chunk ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        chunk.forEachIndexed { colIdx, entry ->
                            val idx = rowIdx * 8 + colIdx
                            val dotColor = FusionChartPalette[idx % FusionChartPalette.size]
                            val active = activeCat == entry.key
                            val name = data.category(entry.key).name
                            val lift by animateDpAsState(if (active) (-2).dp else 0.dp, paperTween(180, easing = PaperMotion.Overshoot), label = "legLift")
                            val press = remember(entry.key) { MutableInteractionSource() }
                            Column(
                                Modifier.weight(1f)
                                    .graphicsLayer { translationY = lift.toPx() }
                                    .fusionPressScale(press, 0.94f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) f.accentSoft else Color.Transparent)
                                    .clickable(press, null, role = Role.Button) {
                                        setSelected(if (activeCat == entry.key) null else entry.key)
                                    }
                                    .padding(vertical = 6.dp, horizontal = 1.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(Modifier.size(15.dp), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(15.dp).clip(CircleShape).background(dotColor.copy(alpha = if (active) 0.32f else 0.16f)))
                                    Box(Modifier.size(9.5.dp).clip(CircleShape).background(dotColor))
                                }
                                Text(name, color = if (active) f.accent else p.ink2, fontSize = 10.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(8 - chunk.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            val detail = activeEntry?.let { data.category(it.key) }
            val detailClick = if (activeEntry == null) Modifier else Modifier.clickable(role = Role.Button) { showCategory(activeEntry.key) }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(14.dp))
                .background(if (detail != null) f.accentSoft else Color.Transparent)
                .then(detailClick).heightIn(min = 44.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (detail != null) {
                    val tint = FusionChartPalette[sorted.indexOfFirst { it.key == activeEntry.key } % FusionChartPalette.size]
                    FusionIconBadge(categoryIcon(detail), tint, boxSize = 26.dp, iconSize = 14.dp, radius = 8.dp)
                    Text("查看「${detail.name}」账单明细 · ${Money.display(activeEntry.value)}", Modifier.weight(1f), color = f.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(painterResource(local.youyu.xiaozhang.R.drawable.ic_fn_chev_right), null, Modifier.size(15.dp), tint = f.accent)
                } else {
                    Text("点选分类查看账单明细", color = p.ink3, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            InlineNote("本期含退款或净额为零，分类按实际净额列示。")
            sorted.forEach { entry ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { showCategory(entry.key) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(data.category(entry.key).name, color = p.ink)
                    Text(Money.display(entry.value), color = p.ink)
                }
            }
        }
    }
}

/** 每个日历日占一个坐标，金额沿用账本的期间统计。 */
internal fun monthTrend(month: YearMonth, rows: List<LedgerDb.Revision>): List<TrendPoint> {
    val days = rows.groupBy { it.day }
    return (1..month.lengthOfMonth()).map { d ->
        val totals = periodTotals(days[month.atDay(d).toString()].orEmpty())
        TrendPoint("${month.monthValue}月${d}日", "${d}日", totals.net, totals.income, totals.refunded)
    }
}
/**
 * 单日和自定义区间沿用双极柱形，退款可落在零线下方。
 */
@Composable internal fun TrendBars(scopeKey: String, points: List<TrendPoint>) {
    val p = paperColors
    val f = fusionColors
    val reduced = reducedMotion()
    var playedKey by rememberSaveable { mutableStateOf("") }
    var entered by remember(scopeKey) { mutableStateOf(playedKey == scopeKey) }
    var selectedIdx by rememberSaveable(scopeKey) { mutableIntStateOf((points.lastIndex).coerceAtLeast(0)) }
    val safeIdx = selectedIdx.coerceIn(0, (points.lastIndex).coerceAtLeast(0))

    FusionCard {
        ChartHead("收支趋势（点）柱形图", "● 顶圆点=收入")
        if (points.isEmpty() || points.all { it.net == 0L && it.income == 0L && it.refunded == 0L }) {
            PaperEmpty("该期间暂无趋势数据", "记入收支或退款后，柱形图将自动绘制。")
            return@FusionCard
        }

        val growth = remember(scopeKey) { Animatable(if (entered || reduced) 1f else 0f) }
        val spec = paperTween<Float>(560, easing = PaperMotion.Overshoot)
        LaunchedEffect(entered, scopeKey, spec) {
            if (entered || reduced) growth.animateTo(1f, spec)
        }

        val active = points[safeIdx]
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(f.glassSubtle)
                .border(1.dp, p.line, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(active.label, color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "净支 ${Money.display(active.net)}",
                    color = if (active.net < 0) f.income else f.expense,
                    fontSize = 12.sp, fontWeight = FontWeight.Bold,
                )
                Text("收入 ${Money.display(active.income)}", color = f.income, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (active.refunded > 0) Note("支出 ${Money.display(Math.addExact(active.net, active.refunded))} · 退款 ${Money.display(active.refunded)}")

        val measurer = rememberTextMeasurer()
        val tickStyle = PaperType.caption.copy(fontSize = 10.sp, color = p.ink3)
        val posBase = if (f.dark) Color(0xFF60A5FA) else Color(0xFF3B82F6)
        val posActive = f.accent
        val negColor = f.income

        Canvas(
            Modifier.fillMaxWidth().height(176.dp)
                .onGloballyPositioned { coords ->
                    if (!entered && !coords.boundsInWindow().isEmpty) {
                        entered = true
                        playedKey = scopeKey
                    }
                }
                .semantics {
                    contentDescription = "柱形趋势图，支持点按与左右滑动查看"
                    stateDescription = "${active.label}，净支出 ${Money.display(active.net)}，收入 ${Money.display(active.income)}"
                    progressBarRangeInfo = ProgressBarRangeInfo(safeIdx.toFloat(), 0f..points.lastIndex.toFloat(), (points.size - 2).coerceAtLeast(0))
                    setProgress { v -> selectedIdx = v.roundToInt().coerceIn(0, points.lastIndex); true }
                }
                .focusable()
                .pointerInput(scopeKey, points.size) {
                    detectTapGestures { pos ->
                        val ratio = (pos.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.999f)
                        selectedIdx = (ratio * points.size).toInt().coerceIn(0, points.lastIndex)
                    }
                }
                .pointerInput(scopeKey, points.size) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val ratio = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 0.999f)
                        selectedIdx = (ratio * points.size).toInt().coerceIn(0, points.lastIndex)
                    }
                }
        ) {
            val padL = 8.dp.toPx()
            val padR = 8.dp.toPx()
            val padTop = 22.dp.toPx()
            val padBot = 24.dp.toPx()
            val plotW = (size.width - padL - padR).coerceAtLeast(1f)
            val plotH = (size.height - padTop - padBot).coerceAtLeast(1f)
            val slot = plotW / points.size
            val maxPos = maxOf(5000L, points.maxOf { maxOf(0L, it.net) })
            val maxNeg = points.maxOf { maxOf(0L, -it.net) }
            val range = (maxPos + maxNeg).coerceAtLeast(1L).toFloat()
            val zeroY = padTop + (maxPos.toFloat() / range) * plotH
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))

            drawLine(p.line, Offset(padL, padTop), Offset(size.width - padR, padTop), 1.dp.toPx(), pathEffect = dash)
            if (zeroY - padTop > 34.dp.toPx()) {
                val mid = (padTop + zeroY) / 2f
                drawLine(p.line, Offset(padL, mid), Offset(size.width - padR, mid), 1.dp.toPx(), pathEffect = dash)
            }
            if (maxNeg > 0L) {
                drawLine(p.line, Offset(padL, size.height - padBot), Offset(size.width - padR, size.height - padBot), 1.dp.toPx(), pathEffect = dash)
            }
            drawLine(p.lineStrong, Offset(padL, zeroY), Offset(size.width - padR, zeroY), 1.4.dp.toPx())

            val selX = padL + (safeIdx + 0.5f) * slot
            drawLine(posActive.copy(alpha = 0.85f), Offset(selX, 4.dp.toPx()), Offset(selX, size.height - padBot + 2.dp.toPx()), 1.5.dp.toPx(), pathEffect = dash)

            val barW = (slot * 0.72f).coerceIn(4.5.dp.toPx(), 24.dp.toPx())
            val radius = CornerRadius(minOf(6.dp.toPx(), barW / 2f))
            val master = if (reduced) 1f else growth.value
            val denom = (points.size - 1).coerceAtLeast(1).toFloat()

            points.forEachIndexed { idx, pt ->
                val cx = padL + (idx + 0.5f) * slot
                val isSel = idx == safeIdx
                // 1:1 还原 HTML .yy-bar-rect.anim-rise 逐根左→右错峰生长 + .yy-inc-dot 收入圆点弹出
                val delayFrac = (idx / denom) * 0.34f
                val localFactor = if (reduced) 1f else ((master - delayFrac) / (1f - delayFrac)).coerceIn(0f, 1.06f)
                val rawH = (kotlin.math.abs(pt.net).toFloat() / range) * plotH * localFactor
                val h = if (pt.net != 0L) maxOf(5.dp.toPx() * localFactor.coerceAtMost(1f), rawH) else 2.dp.toPx()
                val topY = if (pt.net >= 0L) zeroY - h else zeroY
                val fill = when {
                    pt.net < 0L -> negColor
                    isSel -> posActive
                    else -> posBase
                }
                val alpha = (if (pt.net == 0L) 0.2f else if (isSel) 1f else 0.78f) * (0.25f + 0.75f * localFactor.coerceIn(0f, 1f))
                drawRoundRect(fill.copy(alpha = alpha), Offset(cx - barW / 2f, topY), Size(barW, h), radius)
                if (pt.income > 0L) {
                    val dotFactor = if (reduced) 1f else ((master - delayFrac - 0.14f) / 0.4f).coerceIn(0f, 1.15f)
                    if (dotFactor > 0.02f) {
                        drawCircle(f.income, (if (isSel) 4.4.dp.toPx() else 3.dp.toPx()) * dotFactor, Offset(cx, 10.dp.toPx()))
                    }
                }
            }

            val step = when {
                points.size <= 7 -> 1
                points.size <= 14 -> 2
                points.size <= 20 -> 4
                else -> 7
            }
            points.forEachIndexed { idx, pt ->
                if (idx == 0 || idx == points.lastIndex || idx % step == 0) {
                    val cx = padL + (idx + 0.5f) * slot
                    val laid = measurer.measure(
                        pt.shortLabel,
                        tickStyle.copy(color = if (idx == safeIdx) p.ink else p.ink3, fontWeight = if (idx == safeIdx) FontWeight.Bold else FontWeight.Normal),
                        softWrap = false,
                    )
                    val tx = (cx - laid.size.width / 2f).coerceIn(0f, size.width - laid.size.width)
                    drawText(laid, topLeft = Offset(tx, size.height - laid.size.height - 2.dp.toPx()))
                }
            }
        }
    }
}
