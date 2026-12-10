package local.youyu.xiaozhang.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import local.youyu.xiaozhang.R

@Composable fun PageHead(eyebrow: String, title: String, sub: String? = null, eyebrowEnd: String? = null, modifier: Modifier = Modifier) {
    val p = paperColors
    Column(modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(eyebrow, color = p.ink3, style = PaperType.eyebrow.copy(letterSpacing = 0.14.em), modifier = Modifier.weight(1f, fill = false))
            if (eyebrowEnd != null) Text(eyebrowEnd, color = p.ink3, style = PaperType.eyebrow.copy(letterSpacing = 0.14.em))
        }
        Text(title, color = p.ink, style = PaperType.pageTitle, modifier = Modifier.padding(top = 2.dp))
        if (sub != null) Text(sub, color = p.ink3, fontSize = 12.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable fun RuleTitle(text: String, modifier: Modifier = Modifier, note: String? = null) {
    val p = paperColors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(text, color = p.ink3, style = PaperType.eyebrow)
        if (note != null) Text(note, color = p.ink4, fontSize = 12.sp, lineHeight = 17.sp)
        HorizontalDivider(Modifier.weight(1f), color = p.line)
    }
}

@Composable fun SectionHead(title: String, modifier: Modifier = Modifier, link: String? = null, onLink: (() -> Unit)? = null) {
    val p = paperColors
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(title, color = p.ink3, style = PaperType.eyebrow.copy(fontWeight = FontWeight.SemiBold))
            if (link != null) Text(
                link, color = if (onLink != null) p.cocoa else p.ink4, fontSize = 12.sp, lineHeight = 17.sp,
                modifier = Modifier.heightIn(min = 28.dp).then(if (onLink != null) Modifier.clickable(role = Role.Button, onClick = onLink) else Modifier)
                    .wrapContentHeight(Alignment.CenterVertically),
            )
        }
        HorizontalDivider(color = p.lineStrong)
    }
}

@Composable fun RowButton(
    title: String,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    sub: String? = null,
    value: String? = null,
    divider: Boolean = true,
    iconTint: Color? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val p = paperColors
    val f = fusionColors
    val press = remember { MutableInteractionSource() }
    val pressed by press.collectIsPressedAsState()
    val pressBg by animateColorAsState(
        targetValue = if (onClick != null && pressed) f.accent.copy(alpha = if (f.dark) 0.14f else 0.08f) else Color.Transparent,
        animationSpec = paperTween(150, easing = PaperMotion.Ease),
        label = "rowPressBg",
    )
    val iconScale by animateFloatAsState(
        targetValue = if (onClick != null && pressed) 1.07f else 1f,
        animationSpec = paperTween(180, easing = PaperMotion.Pop),
        label = "rowIconScale",
    )
    val chevShift by animateDpAsState(
        targetValue = if (onClick != null && pressed) 3.5.dp else 0.dp,
        animationSpec = paperTween(180, easing = PaperMotion.Overshoot),
        label = "rowChevShift",
    )
    val chevTint by animateColorAsState(
        targetValue = if (onClick != null && pressed) f.accent else p.ink4,
        animationSpec = paperTween(150),
        label = "rowChevTint",
    )
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .then(
                    if (onClick != null) Modifier.fusionPressScale(press, 0.976f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(pressBg)
                        .clickable(press, null, role = Role.Button, onClick = onClick)
                    else Modifier
                )
                .heightIn(min = PaperSpace.tap).padding(horizontal = 4.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            if (icon != null) {
                Box(Modifier.graphicsLayer { scaleX = iconScale; scaleY = iconScale }) {
                    FusionIconBadge(icon, iconTint ?: f.accent, boxSize = 34.dp, iconSize = 17.dp, radius = 11.dp)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, color = p.ink, style = PaperType.row.copy(fontWeight = FontWeight.Bold))
                if (sub != null) Text(sub, color = p.ink3, style = PaperType.caption)
            }
            if (value != null) Text(value, color = p.ink2, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End)
            trailing?.invoke()
            if (onClick != null && trailing == null) {
                Icon(
                    painterResource(R.drawable.ic_fn_chev_right),
                    null,
                    Modifier.size(16.dp).graphicsLayer { translationX = chevShift.toPx() },
                    tint = chevTint,
                )
            }
        }
        if (divider) HorizontalDivider(color = p.line)
    }
}

@Composable fun SetRow(title: String, modifier: Modifier = Modifier, sub: String? = null, divider: Boolean = true, trailing: @Composable () -> Unit) {
    val p = paperColors
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, color = p.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                if (sub != null) Text(sub, color = p.ink3, fontSize = 11.5.sp, lineHeight = 17.sp)
            }
            trailing()
        }
        if (divider) HorizontalDivider(color = p.line)
    }
}

/** 整行可切换开关行：共享 interactionSource 驱动 PaperSwitch 按压横向拉伸，并去除默认灰方波纹。 */
@Composable fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    sub: String? = null,
    icon: Int? = null,
    iconTint: Color? = null,
    enabled: Boolean = true,
    divider: Boolean = true,
) {
    val p = paperColors
    val f = fusionColors
    val press = remember { MutableInteractionSource() }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(checked, interactionSource = press, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
                .heightIn(min = 56.dp).padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            if (icon != null) FusionIconBadge(icon, iconTint ?: f.accent, boxSize = 36.dp, iconSize = 18.dp, radius = 11.dp)
            Column(Modifier.weight(1f)) {
                Text(title, color = p.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                if (sub != null) Text(sub, color = p.ink3, fontSize = 11.5.sp, lineHeight = 17.sp)
            }
            PaperSwitch(checked, null, enabled = enabled, interactionSource = press)
        }
        if (divider) HorizontalDivider(color = p.line)
    }
}

@Composable fun KvList(rows: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val p = paperColors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (key, value) ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(key, color = p.ink3, fontSize = 13.5.sp, lineHeight = 20.sp, modifier = Modifier.width(74.dp))
                Text(value, color = p.ink, fontSize = 13.5.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable fun NoteBox(vararg paragraphs: String, modifier: Modifier = Modifier) {
    val p = paperColors
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Box(Modifier.width(2.dp).fillMaxHeight().background(p.cocoa))
        Column(Modifier.padding(start = 12.dp, top = 2.dp, bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            paragraphs.forEach { Text(it, color = p.ink2, fontSize = 12.5.sp, lineHeight = 21.sp) }
        }
    }
}

@Composable fun InlineNote(text: String, modifier: Modifier = Modifier, attention: Boolean = false) {
    val p = paperColors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(
            painterResource(if (attention) R.drawable.ic_fn_alert else R.drawable.ic_fn_spark), null,
            Modifier.padding(top = 1.dp).size(16.dp), tint = if (attention) p.amber else p.ink3,
        )
        Text(text, color = p.ink3, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

enum class PillTone { Neutral, Refund, Pending, Transfer }

@Composable fun Pill(text: String, tone: PillTone = PillTone.Neutral, modifier: Modifier = Modifier) {
    val p = paperColors
    val (ink, edge, fill) = when (tone) {
        PillTone.Neutral -> Triple(p.ink3, p.lineStrong, Color.Transparent)
        PillTone.Refund -> Triple(p.sageDeep, p.sage.copy(alpha = 0.45f), p.sageWash)
        PillTone.Pending -> Triple(p.amber, p.amber.copy(alpha = 0.4f), Color.Transparent)
        PillTone.Transfer -> Triple(p.cocoa, p.cocoa.copy(alpha = 0.35f), Color.Transparent)
    }
    val shape = RoundedCornerShape(4.dp)
    Text(
        text, color = ink, fontSize = 10.5.sp, lineHeight = 16.sp, letterSpacing = 0.02.em, maxLines = 1,
        modifier = modifier.clip(shape).background(fill).border(1.dp, edge, shape).padding(horizontal = 5.dp),
    )
}

@Composable fun PaperEmpty(title: String, hint: String, modifier: Modifier = Modifier) {
    val p = paperColors
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, color = p.ink2, style = PaperType.dayHead.copy(fontSize = 16.sp, lineHeight = 22.sp), textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 4.dp))
        Text(hint, color = p.ink3, fontSize = 13.sp, lineHeight = 22.sp, textAlign = TextAlign.Center)
    }
}

enum class BarKind(val height: Dp) { Main(8.dp), Thin(4.dp), Mini(3.dp) }

@Composable fun PaperBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    kind: BarKind = BarKind.Main,
    over: Boolean = false,
    color: Color? = null,
    track: Color = paperColors.line,
    shimmer: Boolean = kind == BarKind.Main,
) {
    val p = paperColors
    val f = fusionColors
    val reduced = reducedMotion()
    val animatedFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = paperTween(460, easing = PaperMotion.Ease),
        label = "barFill",
    )
    val shimmerShift = if (shimmer && !reduced && animatedFraction > 0.05f) {
        rememberInfiniteTransition(label = "barShimmer")
            .animateFloat(-0.6f, 1.4f, paperLoop(2800, PaperMotion.Standard, reverse = false), label = "barShimmerX").value
    } else null
    val fill: Brush = when {
        color != null -> Brush.horizontalGradient(listOf(color, color))
        kind == BarKind.Main && over -> Brush.horizontalGradient(listOf(f.expense, Color(0xFFBE123C)))
        kind == BarKind.Main -> Brush.horizontalGradient(listOf(f.accent, f.accent2))
        over -> Brush.horizontalGradient(listOf(f.expense, f.expense))
        kind == BarKind.Thin -> Brush.horizontalGradient(listOf(f.accent, f.accent2))
        else -> Brush.horizontalGradient(listOf(f.accent, f.accent2))
    }
    Box(modifier.fillMaxWidth().height(kind.height).clip(PaperShape.pill).background(track)) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(animatedFraction).clip(PaperShape.pill).background(fill)
                .drawBehind {
                    val sx = shimmerShift ?: return@drawBehind
                    val band = size.width * 0.42f
                    val startX = sx * size.width
                    drawRect(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.36f), Color.Transparent),
                            startX = startX,
                            endX = startX + band,
                        )
                    )
                }
        )
    }
}

@Composable fun PaperAvatar(
    glyph: String,
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    image: Painter? = null,
    background: Color = paperColors.cocoaWash,
    glyphColor: Color = paperColors.cocoaDeep,
) {
    val f = fusionColors
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (image == null) Brush.linearGradient(listOf(f.accent, f.accent2)) else Brush.linearGradient(listOf(background, background)))
            .border(2.dp, f.glassStrong, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(glyph.take(1), color = Color.White, style = PaperType.display.copy(fontSize = (size.value * 0.38f).sp, lineHeight = (size.value * 0.5f).sp, fontWeight = FontWeight.ExtraBold))
    }
}

@Composable fun PickCell(label: String, icon: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = paperColors
    val f = fusionColors
    val shape = RoundedCornerShape(12.dp)
    val press = remember { MutableInteractionSource() }
    Column(
        modifier.fusionPressScale(press, 0.95f).heightIn(min = 64.dp).clip(shape)
            .background(if (selected) f.accentSoft else Color.Transparent)
            .border(1.dp, if (selected) f.accent.copy(alpha = 0.45f) else Color.Transparent, shape)
            .selectable(selected, interactionSource = press, indication = null, role = Role.RadioButton, onClick = onClick)
            .padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.size(20.dp), tint = if (selected) f.accent else p.ink2)
        Text(label, color = if (selected) f.accent else p.ink2, fontSize = 11.5.sp, lineHeight = 16.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable fun <T> PickGrid(items: List<T>, modifier: Modifier = Modifier, columns: Int = 4, cell: @Composable (T, Modifier) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { cell(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable fun SheetGrab(modifier: Modifier = Modifier) =
    Box(modifier.padding(top = 8.dp).size(38.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(paperColors.ink3.copy(alpha = 0.32f)))

@Composable fun SheetHeader(title: String, onClose: (() -> Unit)?, modifier: Modifier = Modifier, closeEnabled: Boolean = true) {
    val p = paperColors
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = p.ink, style = PaperType.sheetTitle, modifier = Modifier.weight(1f))
            if (onClose != null) PaperIconButton(R.drawable.ic_fn_close, "关闭", onClose, enabled = closeEnabled)
        }
        HorizontalDivider(color = p.line)
    }
}

@Composable fun SheetFooter(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val p = paperColors
    Column(modifier.fillMaxWidth().background(p.paper)) {
        HorizontalDivider(color = p.line)
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

class ToastAction(val label: String, val enabled: Boolean = true, val onClick: () -> Unit)

class ToastData(val id: Long, val message: String, val sub: String?, val actions: List<ToastAction>, val undo: Boolean, val millis: Long)

@Stable class PaperToastState {
    private var next = 0L
    val items = mutableStateListOf<ToastData>()
    fun show(message: String, sub: String? = null, actions: List<ToastAction> = emptyList(), undo: Boolean = false, millis: Long = 3200) {
        items += ToastData(next++, message, sub, actions, undo, millis)
        while (items.size > 3) items.removeAt(0)
    }
    fun dismiss(id: Long) { items.removeAll { it.id == id } }
}

@Composable fun PaperToastHost(state: PaperToastState, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.items.forEach { data ->
            key(data.id) {
                val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
                AnimatedVisibility(
                    shown,
                    enter = fadeIn(paperTween(260, easing = PaperMotion.Standard)) +
                        scaleIn(paperTween(260, easing = PaperMotion.Overshoot), initialScale = 0.94f) +
                        slideInVertically(paperTween(260, easing = PaperMotion.Overshoot)) { it / 3 },
                ) {
                    val dismiss = { state.dismiss(data.id) }
                    PaperToast(data, onTimeout = { dismiss() }, dismiss = dismiss)
                }
            }
        }
    }
}

@Composable fun PaperToast(data: ToastData, onTimeout: suspend () -> Unit, dismiss: () -> Unit) {
    val p = paperColors
    val f = fusionColors
    val reduced = reducedMotion()
    val shape = RoundedCornerShape(18.dp)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val expire by rememberUpdatedState(onTimeout)
    var remainingMs by remember(data.id, data.millis) { mutableLongStateOf(data.millis) }
    LaunchedEffect(data.id, data.millis, lifecycle, reduced) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (reduced) {
                val deadline = SystemClock.uptimeMillis() + remainingMs
                try { delay(remainingMs) } finally {
                    remainingMs = (deadline - SystemClock.uptimeMillis()).coerceIn(0L, remainingMs)
                }
            } else if (remainingMs > 0) {
                val deadline = withFrameMillis { it } + remainingMs
                while (remainingMs > 0) {
                    withFrameMillis { now -> remainingMs = (deadline - now).coerceAtLeast(0L) }
                }
            }
            remainingMs = 0
            expire()
        }
    }
    Box(
        Modifier.widthIn(max = 360.dp).fillMaxWidth()
            .shadow(8.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(if (data.undo) p.cocoaDeep else Color(0xFF0F172A))
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 15.dp, end = 12.dp, top = 11.dp, bottom = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(data.message, color = Color(0xFFF8FAFC), fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
                if (data.sub != null) Text(data.sub, color = Color(0xFFF8FAFC).copy(alpha = 0.72f), fontSize = 11.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 1.dp))
            }
            data.actions.forEach { action ->
                val small = RoundedCornerShape(9.dp)
                Box(
                    Modifier.heightIn(min = 32.dp).clip(small).border(1.dp, Color.White.copy(alpha = 0.28f), small)
                        .clickable(enabled = action.enabled, role = Role.Button) { action.onClick(); dismiss() }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(action.label, color = Color.White, fontSize = 12.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
        if (!reduced && data.millis > 0) {
            val brush = Brush.horizontalGradient(listOf(f.accent, f.accent2))
            Spacer(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(2.5.dp).drawBehind {
                drawRect(brush, size = Size(size.width * remainingMs / data.millis, size.height))
            })
        }
    }
}

@Composable fun PaperDialog(
    title: String,
    text: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String? = null,
    onDismissButton: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    confirmTone: ButtonTone = ButtonTone.Primary,
) {
    val p = paperColors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.paper,
        shape = RoundedCornerShape(26.dp),
        title = { Text(title, color = p.ink, style = PaperType.sheetTitle.copy(fontSize = 19.sp, lineHeight = 25.sp)) },
        text = { Text(text, color = p.ink2, style = PaperType.body.copy(fontSize = 14.sp, lineHeight = 22.sp)) },
        confirmButton = { PaperButton(confirm, onConfirm, tone = confirmTone, small = true, enabled = confirmEnabled) },
        dismissButton = if (dismiss != null) ({ PaperButton(dismiss, onDismissButton ?: onDismiss, tone = ButtonTone.Ghost, small = true) }) else null,
    )
}

@Composable fun PaperProgressLine(modifier: Modifier = Modifier) {
    val f = fusionColors
    val still = reducedMotion()
    val shift = if (still) null else rememberInfiniteTransition(label = "busy")
        .animateFloat(-0.4f, 1f, paperLoop(1100, LinearEasing), label = "busyShift")
    Box(modifier.fillMaxWidth().height(2.dp).background(f.accentSoft).drawBehind {
        val start = (shift?.value ?: 0.25f) * size.width
        drawRect(f.accent, Offset(start.coerceAtLeast(0f), 0f), Size((size.width * 0.4f).coerceAtMost(size.width - start.coerceAtLeast(0f)), size.height))
    })
}

@Composable fun PaperLoading(message: String, modifier: Modifier = Modifier) {
    val p = paperColors
    Column(modifier.widthIn(max = 220.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(message, color = p.ink3, fontSize = 13.sp, lineHeight = 19.sp)
        PaperProgressLine(Modifier.clip(PaperShape.pill))
    }
}
