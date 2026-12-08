package local.youyu.xiaozhang.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberOverscrollEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.delay
import local.youyu.xiaozhang.R

private fun buildLightScheme(p: PaperColors) = lightColorScheme(
    background = p.paper, surface = p.paper2, surfaceVariant = p.paper3,
    onBackground = p.ink, onSurface = p.ink, onSurfaceVariant = p.ink2,
    primary = p.cocoa, onPrimary = Color.White, primaryContainer = p.cocoaWash,
    secondary = p.sage, secondaryContainer = p.sageWash,
    error = p.coral, errorContainer = p.coralWash, outlineVariant = p.line,
    outline = p.lineStrong, tertiary = p.amber, onSecondary = Color.White, onError = Color.White,
    surfaceBright = Color.White, surfaceDim = p.paper3, surfaceContainerLowest = Color.White,
    surfaceContainerLow = p.paper, surfaceContainer = p.paper, surfaceContainerHigh = p.paper,
    surfaceContainerHighest = p.paper3, inverseSurface = Color(0xFF0F172A), inverseOnSurface = Color(0xFFF8FAFC),
    scrim = Color(0xFF070B14),
)

private fun buildDarkScheme(p: PaperColors) = darkColorScheme(
    background = p.paper, surface = p.paper2, surfaceVariant = p.paper3,
    onBackground = p.ink, onSurface = p.ink, onSurfaceVariant = p.ink2,
    primary = p.cocoa, onPrimary = Color(0xFF070B14), primaryContainer = p.cocoaWash,
    secondary = p.sage, secondaryContainer = p.sageWash,
    error = p.coral, errorContainer = p.coralWash, outlineVariant = p.line,
    outline = p.lineStrong, tertiary = p.amber, onSecondary = Color(0xFF052E16), onError = Color(0xFF070B14),
    surfaceBright = p.paper3, surfaceDim = p.paper, surfaceContainerLowest = p.paper,
    surfaceContainerLow = p.paper, surfaceContainer = p.paper2, surfaceContainerHigh = p.paper2,
    surfaceContainerHighest = p.paper3, inverseSurface = Color(0xFFF1F5F9), inverseOnSurface = Color(0xFF0F172A),
    scrim = Color(0xFF000000),
)

val colors: ColorScheme @Composable get() = MaterialTheme.colorScheme

@Composable fun PaperTheme(
    dark: Boolean,
    white: Boolean = false,
    accent: FusionAccent = FusionAccent.Ice,
    creditMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val reduced = observeReducedMotion()
    val palette = remember(dark, white, accent) { paperPaletteFor(dark, white, accent) }
    val fusion = remember(dark, accent, creditMode) { fusionPalette(dark, accent, creditMode) }
    val scheme = remember(palette) { if (palette.dark) buildDarkScheme(palette) else buildLightScheme(palette) }
    CompositionLocalProvider(
        LocalPaperColors provides palette,
        LocalFusionPalette provides fusion,
        LocalPaperMotionReduced provides reduced,
    ) {
        MaterialTheme(colorScheme = scheme, typography = PaperTypography) {
            CompositionLocalProvider(LocalTextStyle provides MaterialTheme.typography.bodyLarge, content = content)
        }
    }
}

@Composable fun AuraBackdrop(modifier: Modifier = Modifier, creditMode: Boolean = false) {
    val f = fusionColors
    val still = reducedMotion()
    val drift = if (still) 0f else rememberInfiniteTransition(label = "auraDrift")
        .animateFloat(-1f, 1f, paperLoop(16000, PaperMotion.Standard, reverse = true), label = "auraPhase").value
    val targetA1 = if (creditMode) Color(0x52F59E0B) else f.aura1
    val targetA2 = if (creditMode) Color(0x3DE11D48) else f.aura2
    val targetA3 = if (creditMode) Color(0x38A855F7) else f.aura3
    val modeShift by animateFloatAsState(
        targetValue = if (creditMode) 1f else if (f.dark) -0.5f else 0f,
        animationSpec = paperTween(520),
        label = "auraShift",
    )
    val c1 by animateColorAsState(targetA1, paperTween(520), label = "a1")
    val c2 by animateColorAsState(targetA2, paperTween(520), label = "a2")
    val c3 by animateColorAsState(targetA3, paperTween(520), label = "a3")
    Canvas(modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val dx = (modeShift * 18.dp.toPx()) + (drift * 14.dp.toPx())
        val dy = (modeShift * 12.dp.toPx()) - (drift * 11.dp.toPx())
        val scale = 1f + (drift + 1f) * 0.02f
        drawCircle(
            brush = Brush.radialGradient(listOf(c1, Color.Transparent), Offset(w * 0.18f + dx, h * 0.12f + dy), w * 0.62f * scale),
            radius = w * 0.62f * scale,
            center = Offset(w * 0.18f + dx, h * 0.12f + dy),
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(c2, Color.Transparent), Offset(w * 0.86f - dx, h * 0.18f - dy), w * 0.56f * scale),
            radius = w * 0.56f * scale,
            center = Offset(w * 0.86f - dx, h * 0.18f - dy),
        )
        drawCircle(
            brush = Brush.radialGradient(listOf(c3, Color.Transparent), Offset(w * 0.48f + dx * 0.5f, h * 0.74f + dy * 0.6f), w * 0.66f * scale),
            radius = w * 0.66f * scale,
            center = Offset(w * 0.48f + dx * 0.5f, h * 0.74f + dy * 0.6f),
        )
    }
}

/**
 * 通用冰透玻璃卡片：无硬件阴影（彻底消除 Android HWUI 半透明白框），双层玻璃切边（外细轮廓 + 内亮白反光边）。
 */
@Composable fun FusionCard(
    modifier: Modifier = Modifier,
    strong: Boolean = false,
    padding: PaddingValues = PaddingValues(15.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val f = fusionColors
    val shape = PaperShape.large
    Column(
        modifier.fillMaxWidth()
            .clip(shape)
            .background(if (strong) f.glassStrong else f.glass)
            .drawWithContent {
                drawContent()
                val r = 24.dp.toPx()
                val inset = 1.dp.toPx()
                drawRoundRect(
                    color = f.glassHighlight,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - inset * 2f, size.height - inset * 2f),
                    cornerRadius = CornerRadius((r - inset).coerceAtLeast(0f)),
                    style = Stroke(1.dp.toPx()),
                )
            }
            .border(1.dp, f.glassBorder, shape)
            .padding(padding),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PaperBottomSheet(
    onDismissRequest: () -> Unit,
    sheetState: SheetState,
    handlePadding: Dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        modifier = Modifier.layout { measurable, constraints ->
            val sheet = measurable.measure(constraints)
            val expandedTop = (constraints.maxHeight - sheet.height).coerceAtLeast(0)
            layout(sheet.width, sheet.height) {
                // Material 的释放弹簧会越过展开位置。只限住可见卡面，保留原生拖动、档位与关闭手势。
                val overshoot = if (isLookingAhead) 0 else (expandedTop - sheetState.requireOffset().roundToInt()).coerceAtLeast(0)
                sheet.place(0, overshoot)
            }
        },
        containerColor = paperColors.paper,
        shape = PaperShape.sheet,
        scrimColor = Color(0x66060A14),
        dragHandle = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SheetGrab(Modifier.padding(bottom = handlePadding))
            }
        },
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun FusionBottomSheet(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = paperColors
    val f = fusionColors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    PaperBottomSheet(onDismiss, sheetState, handlePadding = 4.dp) {
        Column(
            Modifier.fillMaxWidth().imePadding()
                .padding(start = 18.dp, end = 18.dp, top = 2.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), color = p.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val closePress = remember { MutableInteractionSource() }
                Box(
                    Modifier.size(32.dp)
                        .fusionPressScale(closePress, 0.92f)
                        .clip(CircleShape)
                        .background(f.glassStrong)
                        .border(1.dp, f.glassBorder, CircleShape)
                        .clickable(closePress, null, role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "关闭" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_fn_close), null, Modifier.size(14.dp), tint = p.ink2)
                }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable fun FusionDialog(
    onDismissRequest: () -> Unit,
    title: String,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = paperColors
    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = p.paper,
        shape = RoundedCornerShape(26.dp),
        title = { Text(title, color = p.ink, style = PaperType.sheetTitle) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content) },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
    )
}

/**
 * 顶栏通常为一行，空间不足时将操作区换到标题下方。
 */
@Composable fun FusionPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    FlowRow(
        modifier.fillMaxWidth().heightIn(min = 40.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = paperColors.ink,
            style = PaperType.pageTitle.copy(fontSize = 24.sp, lineHeight = 28.sp),
            maxLines = 1,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = trailing,
        )
    }
}

@Composable fun Glyph(id: Int, description: String? = null, size: Dp = 22.dp) =
    Icon(painterResource(id), description, Modifier.size(size))

@Composable fun Note(text: String, color: Color = colors.onSurfaceVariant) =
    Text(text, color = color, fontSize = 13.sp, lineHeight = 19.sp)

@Composable fun Title(text: String) =
    Text(text, style = PaperType.sheetTitleLarge, color = colors.onSurface)

@Composable fun Label(text: String) = RuleTitle(text, Modifier.padding(top = 8.dp))

@Composable fun Panel(
    modifier: Modifier = Modifier,
    color: Color = fusionColors.glassStrong,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = PaperShape.card
    Column(
        modifier.fillMaxWidth()
            .clip(shape)
            .background(color)
            .border(1.dp, fusionColors.glassBorder, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable fun Segments(items: List<String>, selected: Int, onSelect: (Int) -> Unit) = SegSwitch(items, selected, onSelect)

@Composable fun FusionIconBadge(
    icon: Int,
    tint: Color = fusionColors.accent,
    boxSize: Dp = 36.dp,
    iconSize: Dp = 18.dp,
    radius: Dp = 12.dp,
    background: Color = tint.copy(alpha = 0.13f),
) {
    Box(
        Modifier.size(boxSize).clip(RoundedCornerShape(radius)).background(background),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, Modifier.size(iconSize), tint = tint)
    }
}

@Composable fun FusionPushScreen(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    scroll: ScrollState = rememberScrollState(),
    swipeEnabled: Boolean = true,
    onSwipeProgress: (Float) -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val f = fusionColors
    val p = paperColors
    val reduced = reducedMotion()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val backPress = remember { MutableInteractionSource() }
    val backDown by backPress.collectIsPressedAsState()
    val backArrowShift by animateDpAsState(if (backDown) (-3).dp else 0.dp, paperTween(150, easing = PaperMotion.Ease), label = "backArrowShift")
    val backBg by animateColorAsState(if (backDown) f.accentSoft else f.glassSubtle, paperTween(140), label = "backBg")
    val backShape = RoundedCornerShape(12.dp)

    var widthPx by remember { mutableIntStateOf(0) }
    val swipeOffset = remember { Animatable(0f) }
    val snapBackSpec = paperSpring<Float>(0.84f, 520f)
    val exitSlideSpec = paperTween<Float>(210, easing = PaperMotion.Ease)
    val onBackNow by rememberUpdatedState(onBack)
    val onSwipeNow by rememberUpdatedState(onSwipeProgress)

    DisposableEffect(Unit) {
        onDispose { onSwipeNow(0f) }
    }

    val edgeWidthPx = with(density) { 28.dp.toPx() }
    val shadowWidthPx = with(density) { 20.dp.toPx() }
    val shadowBrush = remember(f.dark) {
        Brush.horizontalGradient(
            listOf(Color.Transparent, Color.Black.copy(alpha = if (f.dark) 0.34f else 0.14f)),
        )
    }

    Box(
        modifier.fillMaxSize()
            .onSizeChanged { widthPx = it.width }
            .graphicsLayer {
                val dx = swipeOffset.value
                translationX = dx
                val frac = if (widthPx > 0) (dx / widthPx).coerceIn(0f, 1f) else 0f
                alpha = (1f - frac * 0.25f).coerceIn(0.2f, 1f)
            }
            .drawWithContent {
                if (size.width > 0f) {
                    drawRect(
                        brush = shadowBrush,
                        topLeft = Offset(-shadowWidthPx, 0f),
                        size = Size(shadowWidthPx, size.height),
                    )
                }
                drawContent()
            }
            .background(p.paper),
    ) {
        AuraBackdrop(Modifier.fillMaxSize())
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxWidth().background(f.glass).statusBarsPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier.size(34.dp).fusionPressScale(backPress, 0.90f).clip(backShape)
                            .background(backBg)
                            .border(1.dp, p.line, backShape)
                            .clickable(backPress, null, role = Role.Button, onClick = onBack)
                            .semantics { contentDescription = "返回" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_fn_arrow_left),
                            null,
                            Modifier.size(18.dp).graphicsLayer { translationX = backArrowShift.toPx() },
                            tint = p.ink,
                        )
                    }
                    val titleSlide = paperTween<IntOffset>(180, easing = PaperMotion.Ease)
                    val titleFade = paperTween<Float>(160, easing = PaperMotion.Ease)
                    AnimatedContent(
                        targetState = eyebrow to title,
                        modifier = Modifier.weight(1f),
                        transitionSpec = {
                            if (reduced) (fadeIn(titleFade) togetherWith fadeOut(titleFade)).using(null)
                            else (slideInHorizontally(titleSlide) { it / 12 } + fadeIn(titleFade)) togetherWith fadeOut(titleFade)
                        },
                        label = "pushTitle",
                    ) { (shownEyebrow, shownTitle) ->
                        if (shownEyebrow != null) {
                            Column(Modifier.fillMaxWidth().padding(start = 4.dp)) {
                                Text(
                                    shownEyebrow,
                                    color = p.ink3,
                                    fontSize = 9.5.sp,
                                    lineHeight = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.1.em,
                                    maxLines = 1,
                                )
                                Text(
                                    shownTitle,
                                    color = p.ink,
                                    fontSize = 17.sp,
                                    lineHeight = 21.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            Text(
                                shownTitle,
                                Modifier.fillMaxWidth(),
                                color = p.ink,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(
                        Modifier.widthIn(min = 34.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        content = trailing,
                    )
                }
                HorizontalDivider(color = p.line)
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
                    .navigationBarsPadding().imePadding()
                    .padding(start = 15.dp, end = 15.dp, top = 12.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
        // 左缘 28dp 交互式右滑跟手返回热区（与系统返回键和顶栏返回按钮互不冲突）
        if (swipeEnabled && !reduced) {
            Box(
                Modifier.align(Alignment.CenterStart)
                    .fillMaxHeight()
                    .width(28.dp)
                    .pointerInput(widthPx, edgeWidthPx) {
                        var active = false
                        detectHorizontalDragGestures(
                            onDragStart = { active = true },
                            onDragCancel = {
                                if (active) {
                                    active = false
                                    scope.launch {
                                        swipeOffset.animateTo(0f, snapBackSpec) {
                                            if (widthPx > 0) onSwipeNow((value / widthPx).coerceIn(0f, 1f))
                                        }
                                        onSwipeNow(0f)
                                    }
                                }
                            },
                            onDragEnd = {
                                if (!active) return@detectHorizontalDragGestures
                                active = false
                                val w = widthPx.coerceAtLeast(1).toFloat()
                                val frac = (swipeOffset.value / w).coerceIn(0f, 1f)
                                scope.launch {
                                    if (frac > 0.28f) {
                                        swipeOffset.animateTo(w, exitSlideSpec) {
                                            onSwipeNow((value / w).coerceIn(0f, 1f))
                                        }
                                        onSwipeNow(0f)
                                        onBackNow()
                                        swipeOffset.snapTo(0f)
                                    } else {
                                        swipeOffset.animateTo(0f, snapBackSpec) {
                                            onSwipeNow((value / w).coerceIn(0f, 1f))
                                        }
                                        onSwipeNow(0f)
                                    }
                                }
                            },
                        ) { change, dragAmount ->
                            if (!active) return@detectHorizontalDragGestures
                            val w = widthPx.coerceAtLeast(1).toFloat()
                            val next = (swipeOffset.value + dragAmount).coerceIn(0f, w)
                            if (next > 0f || dragAmount > 0f) {
                                change.consume()
                                scope.launch { swipeOffset.snapTo(next) }
                                onSwipeNow((next / w).coerceIn(0f, 1f))
                            }
                        }
                    }
            )
        }
    }
}

fun Modifier.fusionStagger(index: Int, key: Any = Unit): Modifier = composed {
    val reduced = reducedMotion()
    if (reduced) return@composed this
    val progress = remember(key) { Animatable(0f) }
    val spec = paperTween<Float>(PaperMotion.STAGGER_ITEM, easing = PaperMotion.Ease)
    LaunchedEffect(key, spec) {
        progress.snapTo(0f)
        val wait = (index.coerceIn(0, 7) * PaperMotion.STAGGER.toLong())
        if (wait > 0L) delay(wait)
        progress.animateTo(1f, spec)
    }
    this.graphicsLayer {
        val v = progress.value
        val s = 0.985f + 0.015f * v
        alpha = v
        scaleX = s
        scaleY = s
        translationY = (1f - v) * 14.dp.toPx()
    }
}

fun Modifier.fusionPressScale(interactionSource: MutableInteractionSource, pressedScale: Float = 0.968f): Modifier = composed {
    val down by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) pressedScale else 1f, paperTween(180, easing = PaperMotion.Pop), label = "pressScale")
    this.graphicsLayer { scaleX = scale; scaleY = scale }
}

@Composable fun Page(
    scroll: ScrollState = rememberScrollState(),
    dockClearance: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxSize()
            .padding(bottom = dockClearance ?: 0.dp)
            .verticalScroll(
                state = scroll,
                overscrollEffect = if (dockClearance != null && scroll.maxValue == 0) null else rememberOverscrollEffect(),
            )
            .padding(start = 15.dp, end = 15.dp, top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        content()
        if (dockClearance == null) Spacer(Modifier.height(104.dp))
    }
}

@Composable fun Heading(kicker: String, title: String, subtitle: String? = null) = PageHead(kicker, title, subtitle)
@Composable fun EmptyState(title: String, hint: String) = PaperEmpty(title, hint)

private const val CHEVRON = "chevron"

@Composable fun ChevronText(
    text: String,
    modifier: Modifier = Modifier,
    up: Boolean = false,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    val label = androidx.compose.ui.text.buildAnnotatedString {
        append(text); append("  ")
        appendInlineContent(CHEVRON, if (up) "\u2303" else "\u2304")
    }
    val turn by animateFloatAsState(if (up) 180f else 0f, paperTween(PaperMotion.ROTATE), label = "chevron")
    val icon = androidx.compose.foundation.text.InlineTextContent(
        androidx.compose.ui.text.Placeholder(1.em, 1.em, androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter)
    ) {
        Icon(
            painterResource(R.drawable.ic_fn_chev_down), null,
            Modifier.fillMaxSize().graphicsLayer(rotationZ = turn),
        )
    }
    Text(label, modifier, color = color, fontSize = fontSize, letterSpacing = letterSpacing, inlineContent = mapOf(CHEVRON to icon))
}
