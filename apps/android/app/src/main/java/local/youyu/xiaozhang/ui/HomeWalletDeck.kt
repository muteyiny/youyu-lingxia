package local.youyu.xiaozhang.ui

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.semantics.expand as expandAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import local.youyu.xiaozhang.R
import local.youyu.xiaozhang.store.*
import local.youyu.xiaozhang.store.LedgerDb.Account
import kotlin.math.abs
import kotlin.math.roundToInt

private val FundPresets = listOf(
    CardColorPreset.Glacier,
    CardColorPreset.Cobalt,
    CardColorPreset.Emerald,
    CardColorPreset.Sky,
    CardColorPreset.Obsidian,
)

private val CreditPresets = listOf(
    CardColorPreset.Violet,
    CardColorPreset.Crimson,
    CardColorPreset.Amber,
)

internal fun resolveCardPreset(
    item: Account?,
    index: Int,
    credit: Boolean,
    uiPrefs: UiPreferencesState?,
): CardColorPreset {
    if (item != null) {
        uiPrefs?.accountCardColors?.get(item.id)?.let { return it }
        detectAccountBrand(item.name, item.institution, item.kind)?.let { return it.colorPreset }
    }
    val global = uiPrefs?.defaultCardColor
    if (global != null && global != CardColorPreset.Auto) return global
    return if (credit) CreditPresets[index % CreditPresets.size] else FundPresets[index % FundPresets.size]
}

internal fun resolveCardMaterial(item: Account?, uiPrefs: UiPreferencesState?): CardMaterial =
    item?.id?.let { uiPrefs?.accountCardMaterials?.get(it) } ?: uiPrefs?.cardMaterial ?: CardMaterial.Glass

/** 6 层光学厚玻璃与长虹竖纹（图案、间距与倾角严格保持不变），拖动仅在绘制层改变受光位置。 */
@Composable internal fun WalletCardSurface(
    preset: CardColorPreset,
    material: CardMaterial,
    shape: RoundedCornerShape = RoundedCornerShape(24.dp),
    glareX: Float = 0.28f,
    glareY: Float = 0.16f,
    glareAlpha: Float = 0.16f,
    glareProvider: (() -> Triple<Float, Float, Float>)? = null,
    modifier: Modifier = Modifier,
    interaction: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val surface = if (material == CardMaterial.Glass) {
        Modifier.drawWithCache {
            val width = size.width
            val height = size.height
            val tintHi = lerp(preset.glassColors.last(), Color.White, 0.56f)
            // 1. 深邃冰透基底（保留读数清晰度与静止不透底铁律）
            val base = Brush.linearGradient(
                0f to lerp(preset.glassColors.first(), Color(0xFF0B1220), 0.14f),
                0.52f to lerp(preset.glassColors[1], preset.glassColors.last(), 0.22f),
                1f to lerp(preset.glassColors.last(), Color(0xFFE0F2FE), 0.16f),
                start = Offset.Zero, end = Offset(width, height * 0.42f),
            )
            // 2. 内部冷暖次表面透光（左上天光 + 右下通透背光）
            val bloomTopLeft = Brush.radialGradient(
                0f to tintHi.copy(alpha = 0.30f),
                0.55f to tintHi.copy(alpha = 0.08f),
                1f to Color.Transparent,
                center = Offset(width * 0.16f, height * 0.08f),
                radius = (width * 0.58f).coerceAtLeast(1f),
            )
            val bloomBottomRight = Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.22f),
                0.45f to tintHi.copy(alpha = 0.13f),
                1f to Color.Transparent,
                center = Offset(width * 0.88f, height * 0.92f),
                radius = (width * 0.52f).coerceAtLeast(1f),
            )
            // 3. 32° 菲涅尔斜向镜面扫光幕 + 顶部厚玻璃反光弧檐
            val fresnelSheen = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = 0.16f),
                0.28f to Color.White.copy(alpha = 0.06f),
                0.46f to Color.Transparent,
                0.62f to Color.White.copy(alpha = 0.12f),
                0.76f to Color.Transparent,
                1.00f to Color.White.copy(alpha = 0.07f),
                start = Offset(width * 0.04f, 0f),
                end = Offset(width * 0.72f, height * 0.95f),
            )
            val topLipHeight = 26.dp.toPx().coerceAtMost(height)
            val topLip = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.26f),
                1f to Color.Transparent,
                startY = 0f,
                endY = topLipHeight.coerceAtLeast(1f),
            )
            // 4. 强化柱面折射长虹竖纹（严格保持 bandStart=0.62f, pitch=8.dp, slant=0.14f 图案不变）
            fun ribBrush(color: Color) = Brush.verticalGradient(
                0f to color.copy(alpha = color.alpha * 0.12f),
                0.22f to color,
                0.76f to color,
                1f to color.copy(alpha = color.alpha * 0.14f),
                endY = height.coerceAtLeast(1f),
            )
            val shadow = ribBrush(Color(0x4D000E26))
            val shoulder = ribBrush(tintHi.copy(alpha = 0.24f))
            val glint = ribBrush(Color(0x8CF4FCFF))
            val pitch = 8.dp.toPx()
            val slant = height * 0.14f
            val bandStart = width * 0.62f
            val radius = (width * 0.62f).coerceAtLeast(1f)
            val light = Brush.radialGradient(
                0f to Color.White,
                0.5f to Color.White.copy(alpha = 0.26f),
                1f to Color.Transparent,
                center = Offset.Zero,
                radius = radius,
            )
            // 5. 双层玻璃切割倒角边框（内壁折射厚度线 + 外层方向镜面倒角）
            val cornerPx = 24.dp.toPx()
            val innerInset = 2.dp.toPx()
            val innerStroke = Stroke(0.9.dp.toPx())
            val innerRimBrush = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.22f),
                0.45f to Color(0x2400122D),
                1f to tintHi.copy(alpha = 0.34f),
                start = Offset.Zero,
                end = Offset(width, height),
            )
            val outerInset = 0.75.dp.toPx()
            val outerStroke = Stroke(1.4.dp.toPx())
            val outerRimBrush = Brush.linearGradient(
                0.00f to Color.White.copy(alpha = 0.78f),
                0.32f to Color.White.copy(alpha = 0.34f),
                0.68f to Color.White.copy(alpha = 0.18f),
                1.00f to Color.White.copy(alpha = 0.48f),
                start = Offset.Zero,
                end = Offset(width * 0.90f, height),
            )
            onDrawBehind {
                drawRect(base)
                if (width > 0f && height > 0f) {
                    drawRect(bloomTopLeft)
                    drawRect(bloomBottomRight)
                    drawRect(fresnelSheen)
                    drawRect(topLip, size = Size(width, topLipHeight))
                    val (rx, ry, intensity) = glareProvider?.invoke() ?: Triple(glareX, glareY, glareAlpha)
                    val glintBoost = (0.72f + (rx - 0.28f) * 0.55f).coerceIn(0.55f, 1.0f)
                    var x = bandStart - slant * 0.5f
                    while (x < width + slant * 0.5f) {
                        val strength = ((x - bandStart) / (width * 0.14f)).coerceIn(0f, 1f)
                        val top = Offset(x + slant * 0.5f, 0f)
                        val bottom = Offset(x - slant * 0.5f, height)
                        drawLine(shadow, top, bottom, pitch * 0.42f, alpha = strength)
                        val softEdge = Offset(pitch * 0.46f, 0f)
                        drawLine(shoulder, top + softEdge, bottom + softEdge, pitch * 0.48f, alpha = strength)
                        val brightEdge = Offset(pitch * 0.68f, 0f)
                        drawLine(glint, top + brightEdge, bottom + brightEdge, pitch * 0.16f, alpha = strength * glintBoost)
                        x += pitch
                    }
                    translate(width * rx.coerceIn(0.05f, 0.95f), height * ry.coerceIn(0f, 0.95f)) {
                        drawCircle(light, radius, Offset.Zero, alpha = (intensity * 1.05f).coerceIn(0f, 0.42f))
                    }
                    if (width > innerInset * 2f && height > innerInset * 2f) {
                        drawRoundRect(
                            brush = innerRimBrush,
                            topLeft = Offset(innerInset, innerInset),
                            size = Size(width - innerInset * 2f, height - innerInset * 2f),
                            cornerRadius = CornerRadius((cornerPx - innerInset).coerceAtLeast(0f)),
                            style = innerStroke,
                        )
                    }
                    if (width > outerInset * 2f && height > outerInset * 2f) {
                        drawRoundRect(
                            brush = outerRimBrush,
                            topLeft = Offset(outerInset, outerInset),
                            size = Size(width - outerInset * 2f, height - outerInset * 2f),
                            cornerRadius = CornerRadius((cornerPx - outerInset).coerceAtLeast(0f)),
                            style = outerStroke,
                        )
                    }
                }
            }
        }
    } else {
        Modifier.background(Brush.linearGradient(preset.solidColors, Offset.Zero, Offset(900f, 600f)))
            .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.08f))), shape)
    }
    Box(modifier.clip(shape).then(interaction).then(surface)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            content = content,
        )
    }
}

@Composable internal fun HomeWalletDeck(
    data: LedgerView,
    credit: Boolean,
    setCredit: (Boolean) -> Unit,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    account: (String) -> Unit,
    addCredit: () -> Unit,
    repay: () -> Unit,
    currentCredit: () -> Boolean = { credit },
    onFrontChanged: (fundPos: Int, fundTotal: Int, creditPos: Int, creditTotal: Int) -> Unit = { _, _, _, _ -> },
) {
    val assets = remember(data.accounts) { data.accounts.filterNot { it.isCredit } }
    val credits = remember(data.accounts) { data.accounts.filter { it.isCredit } }
    val accounts = if (credit) credits else assets
    var frontFund by rememberSaveable { mutableStateOf<String?>(null) }
    var frontCredit by rememberSaveable { mutableStateOf<String?>(null) }
    val frontFundIdx = assets.indexOfFirst { it.id == frontFund } + 1
    val frontCreditIdx = credits.indexOfFirst { it.id == frontCredit } + 1
    val front = if (credit) frontCreditIdx else frontFundIdx
    val funds = remember(data) { data.funds() }
    val missingAssets = remember(assets, data.balances) { assets.count { data.balances[it.id] == null } }
    val missingCredits = remember(credits, data.balances) { credits.count { data.balances[it.id] == null } }

    LaunchedEffect(frontFundIdx, assets.size, frontCreditIdx, credits.size) {
        onFrontChanged(frontFundIdx + 1, assets.size + 1, frontCreditIdx + 1, credits.size + 1)
    }

    WalletStack(
        accounts = accounts,
        front = front,
        expanded = expanded,
        setExpanded = setExpanded,
        credit = credit,
        currentCredit = currentCredit,
        canCycle = { if (currentCredit()) credits.isNotEmpty() else assets.isNotEmpty() },
        setCredit = setCredit,
        select = { selected -> if (credit) frontCredit = selected else frontFund = selected },
        open = account,
    ) { _, item ->
        when {
            item != null -> WalletAccountFace(item, data)
            credit -> DebtFace(funds, credits.size, missingCredits, onAddCredit = addCredit, onRepay = repay)
            else -> NetFace(funds, assets.size, credits.size, missingAssets, missingCredits, onAddAsset = { account("") })
        }
    }
}

@Composable private fun WalletStack(
    accounts: List<Account>,
    front: Int,
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    credit: Boolean,
    currentCredit: () -> Boolean,
    canCycle: () -> Boolean,
    setCredit: (Boolean) -> Unit,
    select: (String?) -> Unit,
    open: (String) -> Unit,
    face: @Composable (Int, Account?) -> Unit,
) {
    val count = accounts.size + 1
    val reduced = reducedMotion()
    val uiPrefs = LocalUiPreferences.current
    val scope = rememberCoroutineScope()

    var openAmount by remember { mutableFloatStateOf(if (expanded) 1f else 0f) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var cardHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val gap = with(density) { 12.dp.roundToPx() }
    val peek = with(density) { 11.dp.toPx() }
    var dragOrigin by remember { mutableFloatStateOf(0f) }
    var dragTravel by remember { mutableFloatStateOf(1f) }
    var lift by remember { mutableFloatStateOf(0f) }
    var groupOffset by remember { mutableFloatStateOf(0f) }
    var groupAlpha by remember { mutableFloatStateOf(1f) }
    var displayedCredit by remember { mutableStateOf(credit) }
    var outgoing by remember { mutableStateOf<Int?>(null) }
    var pendingFront by remember { mutableStateOf<Int?>(null) }
    var animJob by remember { mutableStateOf<Job?>(null) }

    val expandSpring = paperSpring<Float>(1f, 620f)
    val liftFinishSpec = paperTween<Float>(175, easing = PaperMotion.Standard)
    val groupInSpec = paperTween<Float>(210, easing = PaperMotion.Ease)
    val groupFadeInSpec = paperTween<Float>(170, easing = PaperMotion.Ease)
    val snapBackSpec = paperSpring<Float>(0.84f, 520f)

    // 等父层切换到目标卡后，再清空飞出卡与抬升进度。
    LaunchedEffect(front, pendingFront) {
        val target = pendingFront
        if (target != null && front == target) {
            outgoing = null
            pendingFront = null
            lift = 0f
        }
    }

    fun settleExpansion(open: Boolean) {
        settleJob?.cancel()
        val target = if (open) 1f else 0f
        if (reduced || openAmount == target) openAmount = target
        else settleJob = scope.launch {
            animate(openAmount, target, animationSpec = expandSpring) { value, _ -> openAmount = value }
        }
    }
    LaunchedEffect(expanded, reduced) { settleExpansion(expanded) }

    fun startGroup(target: Boolean, direction: Int) {
        animJob?.cancel()
        settleJob?.cancel()
        displayedCredit = target
        outgoing = null
        pendingFront = null
        lift = 0f
        openAmount = 0f
        groupOffset = if (reduced) 0f else direction * 0.22f
        groupAlpha = if (reduced) 1f else 0.65f
        if (!reduced) {
            animJob = scope.launch {
                launch { animate(groupOffset, 0f, animationSpec = groupInSpec) { value, _ -> groupOffset = value } }
                launch { animate(groupAlpha, 1f, animationSpec = groupFadeInSpec) { value, _ -> groupAlpha = value } }
            }
        }
    }

    fun syncGroup() {
        val target = currentCredit()
        if (displayedCredit != target) startGroup(target, if (target) 1 else -1)
    }
    SideEffect { syncGroup() }

    fun switchGroup(direction: Int) {
        val target = !displayedCredit
        startGroup(target, direction)
        setExpanded(false)
        setCredit(target)
    }

    fun takeOverMotion() {
        animJob?.cancel()
        groupOffset = 0f
        groupAlpha = 1f
    }

    fun triggerNext() {
        if (count <= 1) return
        takeOverMotion()
        val prevFront = front
        val nextIndex = (prevFront + 1) % count
        if (reduced) {
            outgoing = null
            pendingFront = null
            select(accounts.getOrNull(nextIndex - 1)?.id)
            lift = 0f
        } else {
            outgoing = prevFront
            pendingFront = nextIndex
            animJob = scope.launch {
                animate(lift, 1f, animationSpec = liftFinishSpec) { value, _ -> lift = value }
                select(accounts.getOrNull(nextIndex - 1)?.id)
            }
        }
    }

    val gestureMod = Modifier.walletDeckGestures(
        expanded = { currentCredit() == credit && expanded },
        canCycle = canCycle,
        onGestureStart = { downY, controlsExpansion ->
            syncGroup()
            takeOverMotion()
            lift = 0f
            if (controlsExpansion) {
                settleJob?.cancel()
                dragOrigin = openAmount
                val stride = cardHeightPx + gap
                val currentStride = peek + (stride - peek) * dragOrigin
                val rank = if (expanded && displayedCredit == credit && count > 1) (downY / currentStride).toInt().coerceIn(1, count - 1) else 1
                dragTravel = rank * stride - rank.coerceAtMost(2) * peek
            }
            outgoing = null
            pendingFront = null
        },
        onDragX = { dx ->
            if (!reduced) groupOffset = dx
        },
        onLiftY = { ly ->
            if (!reduced) lift = ly
        },
        onExpandDrag = { distance -> openAmount = (dragOrigin + distance / dragTravel).coerceIn(0f, 1f) },
        onGestureEnd = { result ->
            when (result) {
                DeckGestureEnd.NextCard -> triggerNext()
                DeckGestureEnd.Expand -> {
                    setExpanded(true)
                    if (expanded) settleExpansion(true)
                }
                DeckGestureEnd.Collapse -> {
                    setExpanded(false)
                    if (!expanded) settleExpansion(false)
                }
                DeckGestureEnd.SwitchLeft -> switchGroup(1)
                DeckGestureEnd.SwitchRight -> switchGroup(-1)
                DeckGestureEnd.Cancel -> {
                    settleExpansion(expanded)
                    animJob = scope.launch {
                        if (groupOffset != 0f) animate(groupOffset, 0f, animationSpec = snapBackSpec) { value, _ -> groupOffset = value }
                        if (lift != 0f) animate(lift, 0f, animationSpec = snapBackSpec) { value, _ -> lift = value }
                    }
                }
            }
        },
    )

    val cardShape = RoundedCornerShape(24.dp)

    Layout(
        modifier = Modifier.fillMaxWidth()
            .semantics {
                if (count > 1) {
                    stateDescription = if (expanded) "已展开，共 $count 张" else "第 ${front + 1} 张，共 $count 张"
                    if (expanded) collapse { setExpanded(false); true }
                    else expandAction { setExpanded(true); true }
                    customActions = listOf(CustomAccessibilityAction("下一张卡片") { triggerNext(); true })
                }
            }
            .then(gestureMod)
            .layout { measurable, constraints ->
                // 只有视口高度跟随拖动；内层固定卡面无需每帧重新查询文字固有高度。
                val stack = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                val height = (stack.height - (count - 1) * gap) / count
                val foldedBottom = (count - 1).coerceAtMost(2) * peek
                val lastY = foldedBottom + (stack.height - height - foldedBottom) * openAmount
                val viewport = (height + maxOf(2f * peek, lastY)).roundToInt()
                layout(stack.width, constraints.constrainHeight(viewport)) { stack.place(0, 0) }
            },
        content = {
            repeat(count) { i ->
                val item = accounts.getOrNull(i - 1)
                val preset = resolveCardPreset(item, i, credit, uiPrefs)
                val cardMaterial = resolveCardMaterial(item, uiPrefs)
                val interaction = when {
                    !expanded && i != front -> Modifier.clearAndSetSemantics { }
                    count == 1 -> Modifier.clickable(role = Role.Button) { item?.let { open(it.id) } }
                    else -> Modifier.clickable(role = Role.Button) {
                        if (expanded) {
                            if (item != null) open(item.id) else setExpanded(false)
                        } else {
                            setExpanded(true)
                        }
                    }
                }
                val isFrontCard = i == (outgoing ?: front)

                WalletCardSurface(
                    preset = preset,
                    material = cardMaterial,
                    shape = cardShape,
                    glareProvider = {
                        if (isFrontCard) {
                            val gx = 0.28f + groupOffset * 0.42f
                            val gy = 0.16f - lift * 0.30f
                            val ga = 0.14f + (abs(groupOffset) + lift).coerceAtMost(1f) * 0.12f
                            Triple(gx, gy, ga)
                        } else {
                            Triple(0.28f, 0.16f, 0.08f)
                        }
                    },
                    modifier = if (i == 0) Modifier.onSizeChanged { cardHeightPx = it.height } else Modifier,
                    interaction = interaction,
                ) {
                    face(i, item)
                }
            }
        },
    ) { cards, bounds ->
        val width = bounds.maxWidth
        val height = maxOf(180.dp.roundToPx(), cards.maxOf { it.minIntrinsicHeight(width) })
        val measured = cards.map { it.measure(Constraints.fixed(width, height)) }
        val stride = height + gap
        layout(width, height + (count - 1) * stride) {
            val first = (outgoing ?: front).coerceIn(0, count - 1)
            val openFrac = openAmount.coerceIn(0f, 1f)
            val closed = 1f - openFrac
            fun rankOf(i: Int) = (i - first + count) % count
            fun top(i: Int): Float {
                val rank = rankOf(i)
                val folded = rank.coerceAtMost(2) * peek
                return folded + (rank * stride - folded) * openFrac
            }
            measured.forEachIndexed { i, card ->
                val rank = rankOf(i)
                card.placeWithLayer(0, top(i).roundToInt(), zIndex = (count - rank).toFloat()) {
                    // 在图层放置阶段读取横拖与上滑进度。
                    val dragX = groupOffset
                    val gAlpha = groupAlpha.coerceIn(0f, 1f)
                    val raised = lift.coerceIn(0f, 1f) * closed
                    transformOrigin = TransformOrigin(0.5f, 0f)

                    if (abs(dragX) > 0.001f || gAlpha < 0.995f) {
                        val vis = rank.coerceAtMost(2)
                        val sc = 1f - vis * 0.042f * closed
                        val factor = if (rank == 0) 1f else if (rank == 1) 0.72f else 0.45f
                        scaleX = sc
                        scaleY = sc
                        translationX = dragX * width * 0.62f * factor
                        translationY = 0f
                        rotationX = 0f
                        rotationZ = dragX * 4.2f * factor
                        renderEffect = null
                        val baseA = if (rank > 2 && openFrac < 0.04f) 0f else (1f - abs(dragX) * 0.35f).coerceIn(0.35f, 1f)
                        alpha = (baseA * gAlpha).coerceIn(0f, 1f)
                    } else if (rank == 0) {
                        val sc = 1f - 0.03f * raised
                        scaleX = sc
                        scaleY = sc
                        translationX = 0f
                        translationY = -(height * 0.92f) * raised
                        rotationX = -12f * raised
                        rotationZ = 0f
                        alpha = ((1f - raised) * gAlpha).coerceIn(0f, 1f)
                        renderEffect = if (Build.VERSION.SDK_INT >= 31 && !reduced && raised > 0.03f) {
                            val blurPx = (raised * 10.dp.toPx()).coerceAtLeast(0.5f)
                            RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
                        } else {
                            null
                        }
                    } else {
                        val baseVis = rank.coerceAtMost(2)
                        val nextVis = (rank - 1).coerceAtMost(2)
                        val baseSc = 1f - baseVis * 0.042f * closed
                        val nextSc = 1f - nextVis * 0.042f * closed
                        val curSc = baseSc + (nextSc - baseSc) * raised
                        scaleX = curSc
                        scaleY = curSc
                        translationX = 0f
                        translationY = (nextVis - baseVis) * peek * raised
                        rotationX = 0f
                        rotationZ = 0f
                        renderEffect = null
                        val baseA = when {
                            rank == 1 -> (0.90f + 0.10f * maxOf(raised, openFrac)).coerceIn(0f, 1f)
                            rank == 2 -> (0.78f + 0.22f * maxOf(raised, openFrac)).coerceIn(0f, 1f)
                            rank == 3 -> maxOf(openFrac, raised * 0.82f).coerceIn(0f, 1f)
                            else -> openFrac.coerceIn(0f, 1f)
                        }
                        alpha = (baseA * gAlpha).coerceIn(0f, 1f)
                    }
                }
            }
        }
    }
}

@Composable private fun CardCircleAction(
    contentDesc: String,
    onClick: () -> Unit,
    iconRes: Int? = null,
    isMinus: Boolean = false,
) {
    val press = remember { MutableInteractionSource() }
    Box(
        Modifier.size(28.dp)
            .fusionPressScale(press, 0.90f)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.22f))
            .border(1.dp, Color.White.copy(alpha = 0.36f), CircleShape)
            .clickable(press, null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = contentDesc },
        contentAlignment = Alignment.Center,
    ) {
        if (iconRes != null) {
            Icon(painterResource(iconRes), null, Modifier.size(14.dp), tint = Color.White)
        } else if (isMinus) {
            Canvas(Modifier.size(12.dp)) {
                val y = size.height / 2f
                drawLine(
                    color = Color.White,
                    start = Offset(1.dp.toPx(), y),
                    end = Offset(size.width - 1.dp.toPx(), y),
                    strokeWidth = 1.9.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable private fun CardChrome(
    title: String,
    badge: String,
    icon: Int,
    amountText: String,
    metaLeftLabel: String,
    metaLeftVal: String,
    metaRightLabel: String,
    metaRightVal: String,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Icon(painterResource(icon), null, Modifier.size(18.dp), tint = Color.White.copy(alpha = 0.96f))
            Text(title, color = Color.White.copy(alpha = 0.96f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.clip(PaperShape.pill).background(Color.White.copy(alpha = 0.18f)).padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(badge, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            actions()
        }
    }
    Text(
        amountText,
        color = Color.White,
        style = PaperType.netNum.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(vertical = 8.dp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = Color.White.copy(alpha = 0.20f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                Text(metaLeftLabel, color = Color.White.copy(alpha = 0.76f), fontSize = 11.5.sp)
                Text(metaLeftVal, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(metaRightLabel, color = Color.White.copy(alpha = 0.76f), fontSize = 11.5.sp)
                Text(metaRightVal, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable private fun NetFace(
    funds: FundsSummary,
    assetCount: Int,
    creditCount: Int,
    missingAssets: Int,
    missingCredits: Int,
    onAddAsset: () -> Unit,
) {
    val missing = missingAssets + missingCredits
    val hasKnownAssets = assetCount > missingAssets
    val hasKnownCredits = creditCount > missingCredits
    val badge = when {
        assetCount == 0 && creditCount == 0 -> "尚未建卡"
        missing > 0 -> "含 $missing 项待完善"
        else -> "全部已知"
    }
    val amountText = funds.net?.let(Money::display) ?: "余额待完善"
    val knownAssetVal = if (!hasKnownAssets && funds.knownAssets == 0L) "待完善" else Money.display(funds.knownAssets)
    val debtVal = when {
        creditCount == 0 -> "无欠款"
        !hasKnownCredits -> "欠款待完善"
        else -> Money.display(funds.knownDebt)
    }
    CardChrome("已知净资产", badge, R.drawable.ic_fn_wallet, amountText, "已知资金", knownAssetVal, "信用欠款", debtVal) {
        CardCircleAction("添加资金账户", onAddAsset, iconRes = R.drawable.ic_fn_plus)
    }
}

@Composable private fun DebtFace(
    funds: FundsSummary,
    creditCount: Int,
    missingCredits: Int,
    onAddCredit: () -> Unit,
    onRepay: () -> Unit,
) {
    val hasKnownCredits = creditCount > missingCredits
    val badge = when {
        creditCount == 0 -> "暂无信用账户"
        missingCredits > 0 -> "含 $missingCredits 项待完善"
        else -> "待还汇总"
    }
    val amount = if (creditCount == 0) Money.display(0L) else if (!hasKnownCredits) "欠款待完善" else Money.display(funds.knownDebt)
    CardChrome("信用总欠款", badge, R.drawable.ic_fn_card, amount, "信用账户", "$creditCount 张", "已知欠款", if (creditCount == 0) "无欠款" else if (!hasKnownCredits) "待完善" else Money.display(funds.knownDebt)) {
        if (creditCount > 0) {
            CardCircleAction("记一笔还款", onRepay, isMinus = true)
        }
        CardCircleAction("添加信用账户", onAddCredit, iconRes = R.drawable.ic_fn_plus)
    }
}

@Composable private fun WalletAccountFace(item: Account, data: LedgerView) {
    val balance = data.balances[item.id]
    val brand = detectAccountBrand(item.name, item.institution, item.kind)
    val badge = item.tail.takeIf { it.isNotBlank() }?.let { "尾号 $it" }
        ?: item.institution.takeIf { it.isNotBlank() }
        ?: if (item.isCredit) "信用账户" else "资金账户"
    val amountText = when {
        balance == null -> if (item.isCredit) "欠款待完善" else "余额待完善"
        item.isCredit && balance < 0L -> "溢缴 ${Money.display(-balance)}"
        else -> Money.display(balance)
    }
    val leftL = if (item.isCredit) "机构" else "所属机构"
    val leftV = item.institution.takeIf { it.isNotBlank() } ?: brand?.defaultInstitution ?: "本地账户"
    val rightL = "备注"
    val rightV = item.note.takeIf { it.isNotBlank() } ?: "点此管理"
    val iconRes = brand?.iconRes ?: if (item.isCredit) R.drawable.ic_fn_card else R.drawable.ic_fn_chip
    CardChrome(item.name, badge, iconRes, amountText, leftL, leftV, rightL, rightV)
}
